import type { Env, IceConfigResponse, IceServerEntry } from "./types.js";

export const DEFAULT_STUN_ENTRY: IceServerEntry = {
  urls: [
    "stun:stun.cloudflare.com:3478",
    "stun:stun.l.google.com:19302",
  ],
};

interface CloudflareTurnResponse {
  iceServers?:
    | IceServerEntry
    | IceServerEntry[];
}

function normalizeIceEntries(raw: CloudflareTurnResponse["iceServers"]): IceServerEntry[] {
  if (!raw) return [];
  const list = Array.isArray(raw) ? raw : [raw];
  const normalized: IceServerEntry[] = [];
  for (const item of list) {
    if (!item) continue;
    const urls = Array.isArray(item.urls)
      ? item.urls.filter((u): u is string => typeof u === "string" && u.length > 0)
      : typeof (item as unknown as { urls?: unknown }).urls === "string"
        ? [String((item as unknown as { urls: string }).urls)]
        : [];
    if (urls.length === 0) continue;
    const entry: IceServerEntry = { urls };
    if (typeof item.username === "string" && item.username.length > 0) {
      entry.username = item.username;
    }
    if (typeof item.credential === "string" && item.credential.length > 0) {
      entry.credential = item.credential;
    }
    normalized.push(entry);
  }
  return normalized;
}

export async function fetchIceServers(
  env: Pick<Env, "CF_TURN_KEY_ID" | "CF_TURN_API_TOKEN" | "TURN_TTL_SECONDS">,
  fetchImpl: typeof fetch = fetch
): Promise<IceConfigResponse> {
  const parsedTtl = Number.parseInt(env.TURN_TTL_SECONDS ?? "3600", 10);
  const ttl = Number.isFinite(parsedTtl) ? Math.min(86400, Math.max(60, parsedTtl)) : 3600;

  if (!env.CF_TURN_KEY_ID || !env.CF_TURN_API_TOKEN) {
    return {
      turnEnabled: false,
      ttl,
      iceServers: [DEFAULT_STUN_ENTRY],
      fallbackReason: "CF_TURN_NOT_CONFIGURED",
    };
  }

  const endpoint = `https://rtc.live.cloudflare.com/v1/turn/keys/${encodeURIComponent(
    env.CF_TURN_KEY_ID
  )}/credentials/generate-ice-servers`;

  try {
    const resp = await fetchImpl(endpoint, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${env.CF_TURN_API_TOKEN}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ ttl }),
    });

    if (!resp.ok) {
      return {
        turnEnabled: false,
        ttl,
        iceServers: [DEFAULT_STUN_ENTRY],
        fallbackReason: `CF_TURN_HTTP_${resp.status}`,
      };
    }

    const body = (await resp.json()) as CloudflareTurnResponse;
    const entries = normalizeIceEntries(body.iceServers);
    if (entries.length === 0) {
      return {
        turnEnabled: false,
        ttl,
        iceServers: [DEFAULT_STUN_ENTRY],
        fallbackReason: "CF_TURN_EMPTY_SERVERS",
      };
    }

    const hasStun = entries.some((entry) =>
      entry.urls.some((u) => u.startsWith("stun:"))
    );
    const hasTurn = entries.some((entry) =>
      entry.urls.some((u) => u.startsWith("turn:") || u.startsWith("turns:"))
    );

    return {
      turnEnabled: hasTurn,
      ttl,
      iceServers: hasStun ? entries : [DEFAULT_STUN_ENTRY, ...entries],
    };
  } catch {
    return {
      turnEnabled: false,
      ttl,
      iceServers: [DEFAULT_STUN_ENTRY],
      fallbackReason: "CF_TURN_NETWORK_ERROR",
    };
  }
}
