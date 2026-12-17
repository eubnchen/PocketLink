import { describe, expect, it } from "vitest";
import {
  base64UrlEncode,
  derivePairKeys,
  hexEncode,
  signWorkerRequest,
} from "../src/auth.js";
import {
  MAX_WS_PAYLOAD_BYTES,
  SignalingRoomCore,
  type RoomRuntime,
  type SocketHandle,
} from "../src/roomCore.js";
import { routeRequest } from "../src/router.js";
import type { Env, PeerRole } from "../src/types.js";

class MockSocket implements SocketHandle {
  public readonly sent: string[] = [];
  public closedCode?: number;
  public closedReason?: string;
  public closed = false;

  send(data: string): void {
    if (this.closed) {
      throw new Error("Socket already closed");
    }
    this.sent.push(data);
  }

  close(code?: number, reason?: string): void {
    this.closed = true;
    this.closedCode = code;
    this.closedReason = reason;
  }
}

class InMemoryRoomHarness {
  public boundTokenB64: string | null = null;
  public boundAtSec: number | null = null;
  public readonly sockets = new Map<MockSocket, PeerRole>();
  public readonly core: SignalingRoomCore;
  public now = 1_760_000_000;

  constructor(
    env: Pick<Env, "CF_TURN_KEY_ID" | "CF_TURN_API_TOKEN" | "TURN_TTL_SECONDS"> = {},
    fetchImpl?: typeof fetch
  ) {
    const runtime: RoomRuntime = {
      getBoundTokenB64: () => this.boundTokenB64,
      setBoundTokenB64: (tokenB64, boundAtSec) => {
        this.boundTokenB64 = tokenB64;
        this.boundAtSec = boundAtSec;
      },
      getSocketsByRole: (role) => {
        const out: SocketHandle[] = [];
        for (const [sock, r] of this.sockets.entries()) {
          if (r === role && !sock.closed) out.push(sock);
        }
        return out;
      },
      getRoleForSocket: (ws) => this.sockets.get(ws as MockSocket) ?? null,
      acceptRoleSocket: (role) => {
        const sock = new MockSocket();
        this.sockets.set(sock, role);
        // Node fetch Response does not allow status 101 directly; use 200 with marker header in unit harness
        const response = new Response(null, {
          status: 200,
          headers: { "X-Mock-Upgraded": "101" },
        });
        return { response, serverSocket: sock };
      },
      nowSec: () => this.now,
      fetchImpl,
    };
    this.core = new SignalingRoomCore(runtime, env);
  }

  getLatestSocket(role: PeerRole): MockSocket {
    const list = [...this.sockets.entries()]
      .filter(([s, r]) => r === role && !s.closed)
      .map(([s]) => s);
    const last = list[list.length - 1];
    if (!last) throw new Error(`No open socket for ${role}`);
    return last;
  }
}

function makeMockEnv(
  rooms: Map<string, InMemoryRoomHarness>,
  extra: Partial<Omit<Env, "SIGNALING_ROOM">> = {},
  fetchImpl?: typeof fetch
): Env {
  const ns = {
    idFromName(name: string) {
      return name as unknown as DurableObjectId;
    },
    get(id: DurableObjectId) {
      const name = String(id);
      return {
        fetch: async (req: Request) => {
          let room = rooms.get(name);
          if (!room) {
            room = new InMemoryRoomHarness(extra, fetchImpl);
            rooms.set(name, room);
          }
          return room.core.handleFetch(req);
        },
      } as unknown as DurableObjectStub;
    },
  } as unknown as DurableObjectNamespace;

  return {
    SIGNALING_ROOM: ns,
    ...extra,
  };
}

async function buildSignedHeaders(opts: {
  workerToken: Uint8Array;
  action: "ws" | "ice";
  roomId: string;
  role: PeerRole;
  ts: number;
  nonce?: string;
  bind?: string;
  pass?: string;
  upgradeWs?: boolean;
}): Promise<Headers> {
  const nonce = opts.nonce ?? "0123456789abcdef0123456789abcdef";
  const sig = await signWorkerRequest(
    opts.workerToken,
    opts.action,
    opts.roomId,
    opts.role,
    opts.ts,
    nonce
  );
  const headers = new Headers();
  headers.set("X-PL-Role", opts.role);
  headers.set("X-PL-Ts", String(opts.ts));
  headers.set("X-PL-Nonce", nonce);
  headers.set("X-PL-Sig", sig);
  if (opts.bind) headers.set("X-PL-Bind", opts.bind);
  if (opts.pass) headers.set("X-PL-Pass", opts.pass);
  if (opts.upgradeWs) headers.set("Upgrade", "websocket");
  return headers;
}

describe("PocketLink Signaling Worker", () => {
  const TEST_DEVICE_ID = "00112233445566778899aabbccddeeff";
  const TEST_SECRET_BYTES = Uint8Array.from({ length: 32 }, (_, i) => i);
  const TEST_SECRET_B64URL = base64UrlEncode(TEST_SECRET_BYTES);

  it("derives deterministic cross-platform HKDF-SHA256 keys", async () => {
    expect(TEST_SECRET_B64URL).toBe("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8");
    const keys = await derivePairKeys(TEST_SECRET_B64URL, TEST_DEVICE_ID);

    expect(keys.roomId).toMatch(/^[0-9a-f]{32}$/);
    expect(keys.workerToken).toHaveLength(32);
    expect(keys.sigE2eeKey).toHaveLength(32);
    expect(keys.dcAuthKey).toHaveLength(32);

    // Distinct domain separation
    expect(hexEncode(keys.workerToken)).not.toBe(hexEncode(keys.sigE2eeKey));
    expect(hexEncode(keys.sigE2eeKey)).not.toBe(hexEncode(keys.dcAuthKey));

    // Cross-platform golden vectors (verified against OpenSSL RFC 5869 HKDF-SHA256)
    expect(keys.roomId).toBe("876abb16aaa46eb42b9f93f06fd15650");
    expect(hexEncode(keys.workerToken)).toBe(
      "aca31e5f29ba2cea43363177675da7f8a54228cd29648ce84186201068843c48"
    );
    expect(hexEncode(keys.sigE2eeKey)).toBe(
      "d905192f04a5877e4fb4af727eebd7a79e83f701397fdc2733ef2f8725a6b507"
    );
    expect(hexEncode(keys.dcAuthKey)).toBe(
      "6a7b4cbf52a8f0e48cc99f3a973fd26e01f99f2ff1a3120b798dc04a21d3f587"
    );
    expect(keys.workerTokenB64Url).toBe(
      "rKMeXym6LOpDNjF3Z12n-KVCKM0pZIzoQYYgEGiEPEg"
    );
  });

  it("responds to /health without authentication", async () => {
    const rooms = new Map<string, InMemoryRoomHarness>();
    const env = makeMockEnv(rooms, { ACCESS_PASSCODE: "my-secret" });
    const resp = await routeRequest(new Request("https://example.workers.dev/health"), env);
    expect(resp.status).toBe(200);
    const body = (await resp.json()) as Record<string, unknown>;
    expect(body).toEqual({
      ok: true,
      service: "pocketlink-signaling",
      version: 1,
      passcodeRequired: true,
      turnConfigured: false,
    });
  });

  it("enforces ACCESS_PASSCODE and TOFU room binding and blocks hijack attempts", async () => {
    const keys = await derivePairKeys(TEST_SECRET_B64URL, TEST_DEVICE_ID);
    const attackerKeys = await derivePairKeys(
      base64UrlEncode(Uint8Array.from({ length: 32 }, (_, i) => 255 - i)),
      TEST_DEVICE_ID
    );
    const rooms = new Map<string, InMemoryRoomHarness>();
    const env = makeMockEnv(rooms, { ACCESS_PASSCODE: "k90-pass" });
    const now = 1_760_000_000;

    // Wrong passcode -> 403
    const wrongPassHeaders = await buildSignedHeaders({
      workerToken: keys.workerToken,
      action: "ws",
      roomId: keys.roomId,
      role: "host",
      ts: now,
      bind: keys.workerTokenB64Url,
      pass: "wrong",
      upgradeWs: true,
    });
    const wrongPassResp = await routeRequest(
      new Request(`https://example.workers.dev/ws/${keys.roomId}`, { headers: wrongPassHeaders }),
      env
    );
    expect(wrongPassResp.status).toBe(403);

    // Client before host binds room -> 404 ROOM_NOT_BOUND
    const earlyClientHeaders = await buildSignedHeaders({
      workerToken: keys.workerToken,
      action: "ws",
      roomId: keys.roomId,
      role: "client",
      ts: now,
      pass: "k90-pass",
      upgradeWs: true,
    });
    const earlyClientResp = await routeRequest(
      new Request(`https://example.workers.dev/ws/${keys.roomId}`, { headers: earlyClientHeaders }),
      env
    );
    expect(earlyClientResp.status).toBe(404);

    // Host binds room (TOFU) -> 200 (101 upgraded)
    const hostHeaders = await buildSignedHeaders({
      workerToken: keys.workerToken,
      action: "ws",
      roomId: keys.roomId,
      role: "host",
      ts: now,
      bind: keys.workerTokenB64Url,
      pass: "k90-pass",
      upgradeWs: true,
    });
    const hostResp = await routeRequest(
      new Request(`https://example.workers.dev/ws/${keys.roomId}`, { headers: hostHeaders }),
      env
    );
    expect(hostResp.headers.get("X-Mock-Upgraded")).toBe("101");

    // Attacker tries to overwrite room with different workerToken even knowing passcode -> 401
    const hijackHeaders = await buildSignedHeaders({
      workerToken: attackerKeys.workerToken,
      action: "ws",
      roomId: keys.roomId,
      role: "host",
      ts: now,
      bind: attackerKeys.workerTokenB64Url,
      pass: "k90-pass",
      upgradeWs: true,
    });
    const hijackResp = await routeRequest(
      new Request(`https://example.workers.dev/ws/${keys.roomId}`, { headers: hijackHeaders }),
      env
    );
    expect(hijackResp.status).toBe(401);

    // Expired timestamp (>300s skew) -> 401
    const staleHeaders = await buildSignedHeaders({
      workerToken: keys.workerToken,
      action: "ws",
      roomId: keys.roomId,
      role: "client",
      ts: now - 600,
      pass: "k90-pass",
      upgradeWs: true,
    });
    const staleResp = await routeRequest(
      new Request(`https://example.workers.dev/ws/${keys.roomId}`, { headers: staleHeaders }),
      env
    );
    expect(staleResp.status).toBe(401);
  });

  it("relays session_request, session_ready, and E2EE envelopes and evicts stale role sockets", async () => {
    const keys = await derivePairKeys(TEST_SECRET_B64URL, TEST_DEVICE_ID);
    const rooms = new Map<string, InMemoryRoomHarness>();
    const env = makeMockEnv(rooms);
    const now = 1_760_000_000;

    // 1. Host connects
    const hostResp = await routeRequest(
      new Request(`https://example.workers.dev/ws/${keys.roomId}`, {
        headers: await buildSignedHeaders({
          workerToken: keys.workerToken,
          action: "ws",
          roomId: keys.roomId,
          role: "host",
          ts: now,
          bind: keys.workerTokenB64Url,
          upgradeWs: true,
        }),
      }),
      env
    );
    expect(hostResp.headers.get("X-Mock-Upgraded")).toBe("101");
    const room = rooms.get(keys.roomId)!;
    const hostWs1 = room.getLatestSocket("host");
    expect(JSON.parse(hostWs1.sent[0]!)).toEqual({
      type: "peer_state",
      hostOnline: true,
      clientOnline: false,
    });

    // 2. Host reconnects (e.g. Wi-Fi -> 5G) -> old socket closed with 4001
    await routeRequest(
      new Request(`https://example.workers.dev/ws/${keys.roomId}`, {
        headers: await buildSignedHeaders({
          workerToken: keys.workerToken,
          action: "ws",
          roomId: keys.roomId,
          role: "host",
          ts: now,
          upgradeWs: true,
        }),
      }),
      env
    );
    expect(hostWs1.closed).toBe(true);
    expect(hostWs1.closedCode).toBe(4001);
    const hostWs = room.getLatestSocket("host");

    // 3. Client connects -> both receive peer_state(true, true)
    await routeRequest(
      new Request(`https://example.workers.dev/ws/${keys.roomId}`, {
        headers: await buildSignedHeaders({
          workerToken: keys.workerToken,
          action: "ws",
          roomId: keys.roomId,
          role: "client",
          ts: now,
          upgradeWs: true,
        }),
      }),
      env
    );
    const clientWs = room.getLatestSocket("client");
    expect(JSON.parse(clientWs.sent.at(-1)!)).toEqual({
      type: "peer_state",
      hostOnline: true,
      clientOnline: true,
    });
    expect(JSON.parse(hostWs.sent.at(-1)!)).toEqual({
      type: "peer_state",
      hostOnline: true,
      clientOnline: true,
    });

    // 4. ping -> pong
    room.core.handleWebSocketMessage(hostWs, "ping");
    expect(hostWs.sent.at(-1)).toBe("pong");

    // 5. Client -> Host session_request + E2EE offer
    const reqMsg = JSON.stringify({
      type: "session_request",
      sessionId: "sess-1",
      video: { maxSize: 1080, bitrate: 4_000_000, maxFps: 60 },
    });
    room.core.handleWebSocketMessage(clientWs, reqMsg);
    expect(hostWs.sent.at(-1)).toBe(reqMsg);

    const readyMsg = JSON.stringify({
      type: "session_ready",
      sessionId: "sess-1",
      deviceName: "Redmi K90",
    });
    room.core.handleWebSocketMessage(hostWs, readyMsg);
    expect(clientWs.sent.at(-1)).toBe(readyMsg);

    const e2eeMsg = JSON.stringify({
      type: "e2ee",
      sessionId: "sess-1",
      iv: "AAAAAAAAAAAAAAAA",
      ct: "Y2lwaGVydGV4dA",
    });
    room.core.handleWebSocketMessage(clientWs, e2eeMsg);
    expect(hostWs.sent.at(-1)).toBe(e2eeMsg);

    // 6. Oversized payload rejected
    const huge = "x".repeat(MAX_WS_PAYLOAD_BYTES + 10);
    room.core.handleWebSocketMessage(clientWs, huge);
    expect(JSON.parse(clientWs.sent.at(-1)!)).toMatchObject({
      type: "error",
      code: "PAYLOAD_TOO_LARGE",
    });

    // 7. Host disconnects -> client notified + sending returns HOST_OFFLINE
    hostWs.close();
    room.core.handleWebSocketDisconnect(hostWs);
    expect(JSON.parse(clientWs.sent.at(-1)!)).toEqual({
      type: "peer_state",
      hostOnline: false,
      clientOnline: true,
    });
    room.core.handleWebSocketMessage(clientWs, e2eeMsg);
    expect(JSON.parse(clientWs.sent.at(-1)!)).toMatchObject({
      type: "error",
      code: "HOST_OFFLINE",
    });
  });

  it("issues Cloudflare TURN credentials when configured and falls back to STUN gracefully", async () => {
    const keys = await derivePairKeys(TEST_SECRET_B64URL, TEST_DEVICE_ID);
    const now = 1_760_000_000;

    // Case A: TURN not configured -> STUN fallback
    const roomsA = new Map<string, InMemoryRoomHarness>();
    const envA = makeMockEnv(roomsA);
    await routeRequest(
      new Request(`https://example.workers.dev/ws/${keys.roomId}`, {
        headers: await buildSignedHeaders({
          workerToken: keys.workerToken,
          action: "ws",
          roomId: keys.roomId,
          role: "host",
          ts: now,
          bind: keys.workerTokenB64Url,
          upgradeWs: true,
        }),
      }),
      envA
    );
    const iceFallbackResp = await routeRequest(
      new Request(`https://example.workers.dev/api/ice/${keys.roomId}`, {
        method: "POST",
        headers: await buildSignedHeaders({
          workerToken: keys.workerToken,
          action: "ice",
          roomId: keys.roomId,
          role: "client",
          ts: now,
        }),
      }),
      envA
    );
    expect(iceFallbackResp.status).toBe(200);
    const fallbackBody = (await iceFallbackResp.json()) as {
      turnEnabled: boolean;
      iceServers: { urls: string[] }[];
    };
    expect(fallbackBody.turnEnabled).toBe(false);
    expect(fallbackBody.iceServers[0]?.urls).toContain("stun:stun.cloudflare.com:3478");

    // Case B: Cloudflare TURN returns single-object iceServers shape -> normalized with STUN
    const mockTurnFetch: typeof fetch = async (input) => {
      expect(String(input)).toContain("/v1/turn/keys/turn-key-123/credentials/generate-ice-servers");
      return new Response(
        JSON.stringify({
          iceServers: {
            urls: [
              "turn:turn.cloudflare.com:3478?transport=udp",
              "turns:turn.cloudflare.com:443?transport=tcp",
            ],
            username: "u-temp",
            credential: "c-temp",
          },
        }),
        { status: 200, headers: { "Content-Type": "application/json" } }
      );
    };

    const roomsB = new Map<string, InMemoryRoomHarness>();
    const envB = makeMockEnv(
      roomsB,
      {
        CF_TURN_KEY_ID: "turn-key-123",
        CF_TURN_API_TOKEN: "secret-token",
        TURN_TTL_SECONDS: "1800",
      },
      mockTurnFetch
    );
    await routeRequest(
      new Request(`https://example.workers.dev/ws/${keys.roomId}`, {
        headers: await buildSignedHeaders({
          workerToken: keys.workerToken,
          action: "ws",
          roomId: keys.roomId,
          role: "host",
          ts: now,
          bind: keys.workerTokenB64Url,
          upgradeWs: true,
        }),
      }),
      envB
    );
    const iceTurnResp = await routeRequest(
      new Request(`https://example.workers.dev/api/ice/${keys.roomId}`, {
        method: "POST",
        headers: await buildSignedHeaders({
          workerToken: keys.workerToken,
          action: "ice",
          roomId: keys.roomId,
          role: "client",
          ts: now,
        }),
      }),
      envB
    );
    expect(iceTurnResp.status).toBe(200);
    const turnBody = (await iceTurnResp.json()) as {
      turnEnabled: boolean;
      ttl: number;
      iceServers: { urls: string[]; username?: string; credential?: string }[];
    };
    expect(turnBody.turnEnabled).toBe(true);
    expect(turnBody.ttl).toBe(1800);
    expect(turnBody.iceServers).toHaveLength(2);
    expect(turnBody.iceServers[1]?.username).toBe("u-temp");
    expect(turnBody.iceServers[1]?.urls).toContain("turns:turn.cloudflare.com:443?transport=tcp");
  });
});
