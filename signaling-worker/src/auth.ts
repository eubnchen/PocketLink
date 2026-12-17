import type { AuthParams, PeerRole } from "./types.js";

const encoder = new TextEncoder();

export const MAX_CLOCK_SKEW_SEC = 300;
export const MIN_NONCE_LENGTH = 16;
const ROOM_ID_REGEX = /^[0-9a-f]{32}$/;

export function isValidRoomId(roomId: string): boolean {
  return ROOM_ID_REGEX.test(roomId);
}

export function base64UrlEncode(bytes: Uint8Array): string {
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]!);
  }
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

export function base64UrlDecode(input: string): Uint8Array | null {
  if (!input || !/^[A-Za-z0-9_-]+$/.test(input)) {
    return null;
  }
  const normalized = input.replace(/-/g, "+").replace(/_/g, "/");
  const padLen = (4 - (normalized.length % 4)) % 4;
  const padded = normalized + "=".repeat(padLen);
  try {
    const binary = atob(padded);
    const out = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i++) {
      out[i] = binary.charCodeAt(i);
    }
    return out;
  } catch {
    return null;
  }
}

export function hexEncode(bytes: Uint8Array): string {
  let out = "";
  for (let i = 0; i < bytes.length; i++) {
    out += bytes[i]!.toString(16).padStart(2, "0");
  }
  return out;
}

export function constantTimeEqual(a: Uint8Array, b: Uint8Array): boolean {
  if (a.length !== b.length) {
    return false;
  }
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a[i]! ^ b[i]!;
  }
  return diff === 0;
}

export function constantTimeEqualStrings(a: string, b: string): boolean {
  const aBytes = encoder.encode(a);
  const bBytes = encoder.encode(b);
  if (aBytes.length !== bBytes.length) {
    // Compare against self to keep loop shape uniform, then return false
    constantTimeEqual(aBytes, aBytes);
    return false;
  }
  return constantTimeEqual(aBytes, bBytes);
}

export async function hmacSha256(keyBytes: Uint8Array, message: Uint8Array): Promise<Uint8Array> {
  const key = await crypto.subtle.importKey(
    "raw",
    keyBytes,
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const sig = await crypto.subtle.sign("HMAC", key, message);
  return new Uint8Array(sig);
}

/**
 * Single-block RFC 5869 HKDF-SHA256 (32-byte output).
 * Matches Kotlin (javax.crypto) and Swift (CryptoKit) implementations byte-for-byte.
 */
export async function hkdfDerive32(
  ikm: Uint8Array,
  saltUtf8: string,
  infoUtf8: string
): Promise<Uint8Array> {
  const saltBytes = encoder.encode(saltUtf8);
  const prk = await hmacSha256(saltBytes, ikm);
  const infoBytes = encoder.encode(infoUtf8);
  const expandInput = new Uint8Array(infoBytes.length + 1);
  expandInput.set(infoBytes, 0);
  expandInput[infoBytes.length] = 0x01;
  return hmacSha256(prk, expandInput);
}

export interface DerivedPairKeys {
  roomId: string;
  workerToken: Uint8Array;
  workerTokenB64Url: string;
  sigE2eeKey: Uint8Array;
  dcAuthKey: Uint8Array;
}

export async function derivePairKeys(
  pairSecretB64Url: string,
  deviceIdHex: string
): Promise<DerivedPairKeys> {
  const ikm = base64UrlDecode(pairSecretB64Url);
  if (!ikm || ikm.length !== 32) {
    throw new Error("pairSecret must decode to 32 bytes");
  }
  const [roomRaw, workerToken, sigE2eeKey, dcAuthKey] = await Promise.all([
    hkdfDerive32(ikm, deviceIdHex, "pl:v1:room-id"),
    hkdfDerive32(ikm, deviceIdHex, "pl:v1:worker-auth"),
    hkdfDerive32(ikm, deviceIdHex, "pl:v1:sig-e2ee"),
    hkdfDerive32(ikm, deviceIdHex, "pl:v1:dc-auth"),
  ]);
  return {
    roomId: hexEncode(roomRaw.subarray(0, 16)),
    workerToken,
    workerTokenB64Url: base64UrlEncode(workerToken),
    sigE2eeKey,
    dcAuthKey,
  };
}

export async function signWorkerRequest(
  workerToken: Uint8Array,
  action: "ws" | "ice",
  roomId: string,
  role: PeerRole,
  ts: number,
  nonce: string
): Promise<string> {
  const payload = `${action}|${roomId}|${role}|${ts}|${nonce}`;
  const mac = await hmacSha256(workerToken, encoder.encode(payload));
  return base64UrlEncode(mac);
}

export function extractAuthParams(request: Request): AuthParams | { error: string } {
  const url = new URL(request.url);
  const read = (header: string, query: string): string | undefined => {
    const h = request.headers.get(header);
    if (h !== null && h.length > 0) return h;
    const q = url.searchParams.get(query);
    if (q !== null && q.length > 0) return q;
    return undefined;
  };

  const roleRaw = read("X-PL-Role", "role");
  if (roleRaw !== "host" && roleRaw !== "client") {
    return { error: "Invalid or missing role (must be host or client)" };
  }

  const tsRaw = read("X-PL-Ts", "ts");
  if (!tsRaw || !/^\d+$/.test(tsRaw)) {
    return { error: "Invalid or missing timestamp" };
  }
  const ts = Number.parseInt(tsRaw, 10);
  if (!Number.isSafeInteger(ts)) {
    return { error: "Timestamp out of range" };
  }

  const nonce = read("X-PL-Nonce", "nonce");
  if (!nonce || nonce.length < MIN_NONCE_LENGTH || nonce.length > 128) {
    return { error: "Invalid or missing nonce" };
  }

  const sig = read("X-PL-Sig", "sig");
  if (!sig) {
    return { error: "Missing signature" };
  }

  return {
    role: roleRaw,
    ts,
    nonce,
    sig,
    bind: read("X-PL-Bind", "bind"),
    pass: read("X-PL-Pass", "pass"),
  };
}

export function verifyAccessPasscode(
  provided: string | undefined,
  expected: string | undefined
): boolean {
  if (!expected || expected.length === 0) {
    return true;
  }
  if (!provided) {
    return false;
  }
  return constantTimeEqualStrings(provided, expected);
}

export async function verifyRequestSignature(
  action: "ws" | "ice",
  roomId: string,
  params: AuthParams,
  workerTokenBytes: Uint8Array,
  nowSec: number = Math.floor(Date.now() / 1000)
): Promise<{ ok: true } | { ok: false; reason: string }> {
  if (Math.abs(nowSec - params.ts) > MAX_CLOCK_SKEW_SEC) {
    return { ok: false, reason: "Timestamp outside allowed clock skew window" };
  }
  const providedSig = base64UrlDecode(params.sig);
  if (!providedSig || providedSig.length !== 32) {
    return { ok: false, reason: "Malformed signature" };
  }
  const payload = `${action}|${roomId}|${params.role}|${params.ts}|${params.nonce}`;
  const expectedSig = await hmacSha256(workerTokenBytes, encoder.encode(payload));
  if (!constantTimeEqual(providedSig, expectedSig)) {
    return { ok: false, reason: "Signature mismatch" };
  }
  return { ok: true };
}
