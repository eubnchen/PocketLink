import { isValidRoomId, verifyAccessPasscode } from "./auth.js";
import type { Env } from "./types.js";

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
    },
  });
}

function readPasscode(request: Request): string | undefined {
  const header = request.headers.get("X-PL-Pass");
  if (header !== null && header.length > 0) return header;
  const url = new URL(request.url);
  const query = url.searchParams.get("pass");
  return query && query.length > 0 ? query : undefined;
}

export async function routeRequest(
  request: Request,
  env: Env
): Promise<Response> {
  const url = new URL(request.url);

  if (url.pathname === "/health" && request.method === "GET") {
    return jsonResponse({
      ok: true,
      service: "pocketlink-signaling",
      version: 1,
      passcodeRequired: Boolean(env.ACCESS_PASSCODE && env.ACCESS_PASSCODE.length > 0),
      turnConfigured: Boolean(env.CF_TURN_KEY_ID && env.CF_TURN_API_TOKEN),
    });
  }

  const iceMatch = /^\/api\/ice\/([0-9a-f]+)$/.exec(url.pathname);
  if (iceMatch) {
    if (request.method !== "POST") {
      return jsonResponse({ error: "METHOD_NOT_ALLOWED" }, 405);
    }
    const roomId = iceMatch[1]!;
    if (!isValidRoomId(roomId)) {
      return jsonResponse({ error: "INVALID_ROOM_ID" }, 400);
    }
    if (!verifyAccessPasscode(readPasscode(request), env.ACCESS_PASSCODE)) {
      return jsonResponse({ error: "INVALID_PASSCODE" }, 403);
    }

    const headers = new Headers(request.headers);
    headers.set("X-PL-Internal-Room", roomId);
    const internalUrl = new URL(url.toString());
    internalUrl.pathname = "/internal/ice";

    const stub = env.SIGNALING_ROOM.get(env.SIGNALING_ROOM.idFromName(roomId));
    return stub.fetch(
      new Request(internalUrl.toString(), {
        method: "POST",
        headers,
      })
    );
  }

  const wsMatch = /^\/ws\/([0-9a-f]+)$/.exec(url.pathname);
  if (wsMatch) {
    if (request.method !== "GET") {
      return jsonResponse({ error: "METHOD_NOT_ALLOWED" }, 405);
    }
    const upgrade = request.headers.get("Upgrade");
    if (!upgrade || upgrade.toLowerCase() !== "websocket") {
      return jsonResponse({ error: "UPGRADE_REQUIRED", message: "Expected Upgrade: websocket" }, 426);
    }
    const roomId = wsMatch[1]!;
    if (!isValidRoomId(roomId)) {
      return jsonResponse({ error: "INVALID_ROOM_ID" }, 400);
    }
    if (!verifyAccessPasscode(readPasscode(request), env.ACCESS_PASSCODE)) {
      return jsonResponse({ error: "INVALID_PASSCODE" }, 403);
    }

    const headers = new Headers(request.headers);
    headers.set("X-PL-Internal-Room", roomId);
    const internalUrl = new URL(url.toString());
    internalUrl.pathname = "/internal/ws";

    const stub = env.SIGNALING_ROOM.get(env.SIGNALING_ROOM.idFromName(roomId));
    return stub.fetch(
      new Request(internalUrl.toString(), {
        method: "GET",
        headers,
      })
    );
  }

  return jsonResponse({ error: "NOT_FOUND" }, 404);
}
