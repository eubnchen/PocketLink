import { DurableObject } from "cloudflare:workers";
import { SignalingRoomCore, type RoomRuntime, type SocketHandle } from "./roomCore.js";
import type { Env, PeerRole } from "./types.js";

export class SignalingRoom extends DurableObject<Env> {
  private readonly core: SignalingRoomCore;

  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);

    // Respond to "ping" with "pong" at the edge without waking this DO or billing duration
    this.ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair("ping", "pong"));

    this.ctx.blockConcurrencyWhile(async () => {
      this.ctx.storage.sql.exec(`
        CREATE TABLE IF NOT EXISTS room_auth (
          id INTEGER PRIMARY KEY CHECK (id = 1),
          worker_token_b64 TEXT NOT NULL,
          bound_at INTEGER NOT NULL
        );
      `);
    });

    const runtime: RoomRuntime = {
      getBoundTokenB64: () => {
        const rows = this.ctx.storage.sql
          .exec<{ worker_token_b64: string }>(
            "SELECT worker_token_b64 FROM room_auth WHERE id = 1"
          )
          .toArray();
        return rows[0]?.worker_token_b64 ?? null;
      },
      setBoundTokenB64: (tokenB64: string, boundAtSec: number) => {
        this.ctx.storage.sql.exec(
          "INSERT INTO room_auth (id, worker_token_b64, bound_at) VALUES (1, ?, ?)",
          tokenB64,
          boundAtSec
        );
      },
      getSocketsByRole: (role: PeerRole): SocketHandle[] => {
        return this.ctx.getWebSockets(role) as unknown as SocketHandle[];
      },
      getRoleForSocket: (ws: SocketHandle): PeerRole | null => {
        const tags = this.ctx.getTags(ws as unknown as WebSocket);
        if (tags.includes("host")) return "host";
        if (tags.includes("client")) return "client";
        return null;
      },
      acceptRoleSocket: (role: PeerRole) => {
        const pair = new WebSocketPair();
        const clientWs = pair[0];
        const serverWs = pair[1];
        this.ctx.acceptWebSocket(serverWs, [role]);
        return {
          response: new Response(null, { status: 101, webSocket: clientWs }),
          serverSocket: serverWs as unknown as SocketHandle,
        };
      },
    };

    this.core = new SignalingRoomCore(runtime, env);
  }

  override async fetch(request: Request): Promise<Response> {
    return this.core.handleFetch(request);
  }

  override async webSocketMessage(ws: WebSocket, message: string | ArrayBuffer): Promise<void> {
    this.core.handleWebSocketMessage(ws as unknown as SocketHandle, message);
  }

  override async webSocketClose(ws: WebSocket): Promise<void> {
    this.core.handleWebSocketDisconnect(ws as unknown as SocketHandle);
  }

  override async webSocketError(ws: WebSocket): Promise<void> {
    this.core.handleWebSocketDisconnect(ws as unknown as SocketHandle);
  }
}
