import { routeRequest } from "./router.js";
import type { Env } from "./types.js";

export { SignalingRoom } from "./SignalingRoom.js";

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    return routeRequest(request, env);
  },
} satisfies ExportedHandler<Env>;
