// The owner-private Sites gateway provides identity for /mcp. Do not expose this Worker directly.
import { serve, type Env } from "./channel";
export default {
  fetch(request: Request, env: Env) {
    return serve(request, { DB: env.DB, WRIST_DEVICE: env.WRIST_DEVICE, WRIST_VAULT: env.WRIST_VAULT });
  },
};
