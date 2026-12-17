export type PeerRole = "host" | "client";

export interface Env {
  SIGNALING_ROOM: DurableObjectNamespace;
  ACCESS_PASSCODE?: string;
  CF_TURN_KEY_ID?: string;
  CF_TURN_API_TOKEN?: string;
  TURN_TTL_SECONDS?: string;
}

export interface AuthParams {
  role: PeerRole;
  ts: number;
  nonce: string;
  sig: string;
  bind?: string;
  pass?: string;
}

export interface IceServerEntry {
  urls: string[];
  username?: string;
  credential?: string;
}

export interface IceConfigResponse {
  turnEnabled: boolean;
  ttl: number;
  iceServers: IceServerEntry[];
  fallbackReason?: string;
}

export interface PeerStateMessage {
  type: "peer_state";
  hostOnline: boolean;
  clientOnline: boolean;
}

export interface ErrorMessage {
  type: "error";
  code: string;
  message: string;
}

export type RelayableEnvelope =
  | {
      type: "session_request";
      sessionId: string;
      video?: {
        maxSize?: number;
        bitrate?: number;
        maxFps?: number;
      };
    }
  | {
      type: "session_ready";
      sessionId: string;
      deviceName?: string;
    }
  | {
      type: "e2ee";
      sessionId: string;
      iv: string;
      ct: string;
    }
  | {
      type: "bye";
      sessionId?: string;
      reason?: string;
    };
