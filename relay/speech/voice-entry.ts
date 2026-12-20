// prepare.py rewrites imports for the optional private speech build.
import { serve, type Env } from "../worker/channel";
import { hear } from "../worker/hearing";
import dsp from "../worker/voice.wasm";
export default {
  fetch(request: Request, env: Env & { ASSETS: Fetcher }) {
    return serve(request, {
      DB: env.DB,
      WRIST_DEVICE: env.WRIST_DEVICE,
      WRIST_VAULT: env.WRIST_VAULT,
      speech: (bytes, lang) => hear(env.ASSETS, dsp, bytes, lang, new URL(request.url).origin),
    });
  },
};
