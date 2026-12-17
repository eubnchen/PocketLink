import {
  base64UrlDecode,
  extractAuthParams,
  verifyRequestSignature,
} from "./auth.js";
import { fetchIceServers } from "./turn.js";
import type {
  Env,
  ErrorMessage,
  PeerRole,
  PeerStateMessage,
  RelayableEnvelope,
} from "./types.js";

export const MAX_WS_PAYLOAD_BYTES = 64 * 1024;
const ALLOWED_RELAY_TYPES = new Set([
  "session_request",
  "session_ready",
  "e2ee",
  "bye",
]);

export interface SocketHandle {
  send(data: string): void;
  close(code?: number, reason?: string): void;
}

export interface RoomRuntime {
  getBoundTokenB64(): string | null;
  setBoundTokenB64(tokenB64: string, boundAtSec: number): void;
  getSocketsByRole(role: PeerRole): SocketHandle[];
  getRoleForSocket(ws: SocketHandle): PeerRole | null;
  acceptRoleSocket(role: PeerRole): { response: Response; serverSocket: SocketHandle };
  nowSec?(): number;
  fetchImpl?: typeof fetch;
}

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
    },
  });
}

function safeSend(ws: SocketHandle, payload: string): void {
  try {
    ws.send(payload);
  } catch {
    // Socket may already be closing; ignore send failure
  }
}

export class SignalingRoomCore {
  constructor(
    private readonly runtime: RoomRuntime,
    private readonly env: Pick<Env, "CF_TURN_KEY_ID" | "CF_TURN_API_TOKEN" | "TURN_TTL_SECONDS">
  ) {}

  private nowSec(): number {
    return this.runtime.nowSec ? this.runtime.nowSec() : Math.floor(Date.now() / 1000);
  }

  private async authenticate(
    request: Request,
    roomId: string,
    action: "ws" | "ice"
  ): Promise<
    | { ok: true; role: PeerRole }
    | { ok: false; response: Response }
  > {
    const parsed = extractAuthParams(request);
    if ("error" in parsed) {
      return { ok: false, response: jsonResponse({ error: "BAD_AUTH_PARAMS", message: parsed.error }, 400) };
    }

    const storedTokenB64 = this.runtime.getBoundTokenB64();
    const now = this.nowSec();

    if (!storedTokenB64) {
      // TOFU room binding: only Host with valid 32-byte X-PL-Bind + matching HMAC may claim a room
      if (action === "ws" && parsed.role === "host" && parsed.bind) {
        const candidateBytes = base64UrlDecode(parsed.bind);
        if (!candidateBytes || candidateBytes.length !== 32) {
          return {
            ok: false,
            response: jsonResponse({ error: "INVALID_BIND_TOKEN", message: "Bind token must be 32 bytes" }, 400),
          };
        }
        const sigCheck = await verifyRequestSignature(action, roomId, parsed, candidateBytes, now);
        if (!sigCheck.ok) {
          return {
            ok: false,
            response: jsonResponse({ error: "UNAUTHORIZED", message: sigCheck.reason }, 401),
          };
        }
        this.runtime.setBoundTokenB64(parsed.bind, now);
        return { ok: true, role: parsed.role };
      }

      return {
        ok: false,
        response: jsonResponse(
          { error: "ROOM_NOT_BOUND", message: "Host has not registered this room yet" },
          404
        ),
      };
    }

    const boundBytes = base64UrlDecode(storedTokenB64);
    if (!boundBytes || boundBytes.length !== 32) {
      return {
        ok: false,
        response: jsonResponse({ error: "INTERNAL_AUTH_STATE", message: "Corrupt room token" }, 500),
      };
    }

    const sigCheck = await verifyRequestSignature(action, roomId, parsed, boundBytes, now);
    if (!sigCheck.ok) {
      return {
        ok: false,
        response: jsonResponse({ error: "UNAUTHORIZED", message: sigCheck.reason }, 401),
      };
    }

    return { ok: true, role: parsed.role };
  }

  async handleFetch(request: Request): Promise<Response> {
    const url = new URL(request.url);
    const roomId = request.headers.get("X-PL-Internal-Room") ?? "";
    if (!roomId) {
      return jsonResponse({ error: "MISSING_ROOM" }, 400);
    }

    if (url.pathname === "/internal/ice" && request.method === "POST") {
      const auth = await this.authenticate(request, roomId, "ice");
      if (!auth.ok) return auth.response;
      const ice = await fetchIceServers(this.env, this.runtime.fetchImpl);
      return jsonResponse(ice, 200);
    }

    if (url.pathname === "/internal/ws" && request.method === "GET") {
      const auth = await this.authenticate(request, roomId, "ws");
      if (!auth.ok) return auth.response;

      // Evict stale sockets of the same role (e.g. Wi-Fi -> 5G switch without clean FIN)
      const existing = this.runtime.getSocketsByRole(auth.role);
      for (const oldWs of existing) {
        try {
          oldWs.close(4001, "replaced");
        } catch {
          // Ignore already closed socket
        }
      }

      const { response, serverSocket } = this.runtime.acceptRoleSocket(auth.role);
      this.broadcastPeerState(undefined, { socket: serverSocket, role: auth.role });
      return response;
    }

    return jsonResponse({ error: "NOT_FOUND" }, 404);
  }

  broadcastPeerState(
    exclude?: SocketHandle,
    justJoined?: { socket: SocketHandle; role: PeerRole }
  ): void {
    const hostSockets = this.runtime
      .getSocketsByRole("host")
      .filter((ws) => ws !== exclude);
    const clientSockets = this.runtime
      .getSocketsByRole("client")
      .filter((ws) => ws !== exclude);

    if (justJoined) {
      if (justJoined.role === "host" && !hostSockets.includes(justJoined.socket)) {
        hostSockets.push(justJoined.socket);
      }
      if (justJoined.role === "client" && !clientSockets.includes(justJoined.socket)) {
        clientSockets.push(justJoined.socket);
      }
    }

    const state: PeerStateMessage = {
      type: "peer_state",
      hostOnline: hostSockets.length > 0,
      clientOnline: clientSockets.length > 0,
    };
    const serialized = JSON.stringify(state);

    for (const ws of hostSockets) {
      safeSend(ws, serialized);
    }
    for (const ws of clientSockets) {
      safeSend(ws, serialized);
    }
  }

  handleWebSocketMessage(ws: SocketHandle, message: string | ArrayBuffer): void {
    if (typeof message !== "string") {
      this.sendError(ws, "INVALID_MESSAGE", "Signaling messages must be UTF-8 text");
      return;
    }

    if (message === "ping") {
      safeSend(ws, "pong");
      return;
    }

    if (new TextEncoder().encode(message).byteLength > MAX_WS_PAYLOAD_BYTES) {
      this.sendError(ws, "PAYLOAD_TOO_LARGE", "Signaling message exceeds 64 KiB limit");
      return;
    }

    const senderRole = this.runtime.getRoleForSocket(ws);
    if (!senderRole) {
      this.sendError(ws, "UNKNOWN_ROLE", "Socket has no assigned role");
      return;
    }

    let parsed: RelayableEnvelope;
    try {
      parsed = JSON.parse(message) as RelayableEnvelope;
    } catch {
      this.sendError(ws, "INVALID_MESSAGE", "Malformed JSON");
      return;
    }

    if (!parsed || typeof parsed !== "object" || !ALLOWED_RELAY_TYPES.has(parsed.type)) {
      this.sendError(ws, "INVALID_MESSAGE", "Unsupported message type");
      return;
    }

    if (parsed.type === "session_request" && senderRole !== "client") {
      this.sendError(ws, "INVALID_DIRECTION", "Only client may send session_request");
      return;
    }
    if (parsed.type === "session_ready" && senderRole !== "host") {
      this.sendError(ws, "INVALID_DIRECTION", "Only host may send session_ready");
      return;
    }
    if (parsed.type === "e2ee") {
      if (
        typeof parsed.sessionId !== "string" ||
        typeof parsed.iv !== "string" ||
        typeof parsed.ct !== "string" ||
        parsed.sessionId.length === 0 ||
        parsed.iv.length === 0 ||
        parsed.ct.length === 0
      ) {
        this.sendError(ws, "INVALID_MESSAGE", "e2ee envelope requires sessionId, iv, and ct");
        return;
      }
    }

    const targetRole: PeerRole = senderRole === "host" ? "client" : "host";
    const targets = this.runtime.getSocketsByRole(targetRole);
    if (targets.length === 0) {
      this.sendError(
        ws,
        targetRole === "host" ? "HOST_OFFLINE" : "CLIENT_OFFLINE",
        `${targetRole} is currently offline`
      );
      return;
    }

    for (const target of targets) {
      safeSend(target, message);
    }
  }

  handleWebSocketDisconnect(ws: SocketHandle): void {
    this.broadcastPeerState(ws);
  }

  private sendError(ws: SocketHandle, code: string, message: string): void {
    const err: ErrorMessage = { type: "error", code, message };
    safeSend(ws, JSON.stringify(err));
  }
}
