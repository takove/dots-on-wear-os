// Human-initiated wrist messages only. No scheduled jobs, conversation imports or polling on the server.

import { welcome } from "./welcome.mjs";

type Obj = Record<string, unknown>;
type Speech = (wav: Uint8Array, lang: "es" | "en" | "auto") => Promise<string>;
type Env = {
  DB: D1Database;
  WRIST_VAULT?: string;
  WRIST_DEVICE?: string;
  speech?: Speech;
};
type Ready = Env & { WRIST_VAULT: string; WRIST_DEVICE: string };
type Link = { sub: string; owner: string; expires: number; verified: number; sealed: string };
type Route = { url: string; secret: string; old?: string; through?: number };
type Receipt = {
  id: string;
  sub: string;
  digest: string;
  state: string;
  issued: number;
  sealed?: string;
  answered?: number;
};
const DAY = 86400_000,
  HOUR = 3600_000;
const utf = new TextEncoder();
const text = (v: unknown) => (typeof v === "string" ? v : "");
const object = (x: unknown): x is Obj => x !== null && typeof x === "object" && !Array.isArray(x);
const exact = (x: unknown, keys: string[]): x is Obj =>
  object(x) && Object.keys(x).length === keys.length && keys.every((k) => Object.hasOwn(x, k));
const uuid = (id: string) =>
  /^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/.test(id);
const allowed = (s: string, n: number) =>
  s === s.trim() &&
  s.length > 0 &&
  s.length <= n &&
  !/[\u0000-\u0008\u000b\u000c\u000e-\u001f]/.test(s);
// Avoid a per-byte callback or a call-stack-sized spread on a full-length voice note.
function to64(u: Uint8Array) {
  let s = "";
  for (let i = 0; i < u.length; i += 8192) s += String.fromCharCode(...u.subarray(i, i + 8192));
  return btoa(s);
}
function bin(s: string) {
  const raw = atob(s);
  const out = new Uint8Array(raw.length);
  for (let n = 0; n < out.length; n++) out[n] = raw.charCodeAt(n);
  return out;
}
const NOTE_WINDOW = 5 * 60_000,
  MAX_WAV = 44 + 20 * 16000 * 2;
function seconds(audio: string) {
  // The wrist emits a canonical mono PCM WAV, with no embedded metadata or other chunks.
  if (audio.length < 1068 || audio.length > Math.ceil(MAX_WAV / 3) * 4 || audio.length % 4 !== 0)
    return 0;
  let a: Uint8Array;
  try {
    a = bin(audio);
  } catch {
    return 0;
  }
  if (a.length < 44 || a.length > MAX_WAV || a.length % 2 !== 0 || to64(a) !== audio) return 0;
  const v = new DataView(a.buffer);
  const rate = v.getUint32(24, true);
  if (
    v.getUint32(0) !== 0x52494646 ||
    v.getUint32(4, true) !== a.length - 8 ||
    v.getUint32(8) !== 0x57415645 ||
    v.getUint32(12) !== 0x666d7420 ||
    v.getUint32(16, true) !== 16 ||
    v.getUint16(20, true) !== 1 ||
    v.getUint16(22, true) !== 1 ||
    ![8000, 16000].includes(rate) ||
    v.getUint32(28, true) !== rate * 2 ||
    v.getUint16(32, true) !== 2 ||
    v.getUint16(34, true) !== 16 ||
    v.getUint32(36) !== 0x64617461 ||
    v.getUint32(40, true) !== a.length - 44
  )
    return 0;
  const duration = (a.length - 44) / (rate * 2);
  return duration >= 0.4 && duration <= 20 ? duration : 0;
}
const id64 = (v: Uint8Array) => to64(v).replaceAll("+", "-").replaceAll("/", "_").replace(/=+$/, "");
function ready(env: Env): env is Ready {
  const good = (v: unknown) =>
    typeof v === "string" && /^[A-Za-z0-9+/]{43}=$/.test(v) && to64(bin(v)) === v;
  return good(env.WRIST_VAULT) && good(env.WRIST_DEVICE) && env.WRIST_VAULT !== env.WRIST_DEVICE;
}
const hdr = { "Cache-Control": "no-store, private", "X-Content-Type-Options": "nosniff" };
const response = (data: unknown, status = 200) => Response.json(data, { status, headers: hdr });
const deny = () => response({ state: "unauthorized" }, 403);
const take = (d: D1Database, q: string, ...v: (string | number)[]) =>
  v.length ? d.prepare(q).bind(...v) : d.prepare(q);
const write = (d: D1Database, q: string, ...v: (string | number)[]) => take(d, q, ...v).run();
const count = (d: D1Database, method: string) =>
  write(
    d,
    "INSERT INTO counters(method,last) VALUES(?,?) ON CONFLICT(method) DO UPDATE SET last=excluded.last,hits=hits+1",
    method,
    Date.now(),
  );
const getLink = (d: D1Database) =>
  take(d, "SELECT * FROM link WHERE slot=1 AND expires>?", Date.now()).first<Link>();
const getRow = (d: D1Database, id: string) =>
  take(d, "SELECT * FROM receipts WHERE id=?", id).first<Receipt>();
const eventName = "wrist.message";
const empty = { type: "object", properties: {}, additionalProperties: false };
const pair = (max: number) => ({
  type: "object",
  properties: {
    request_id: { type: "string", description: "The exact request_id of the incoming wrist message." },
    text: { type: "string", minLength: 1, maxLength: max },
  },
  required: ["request_id", "text"],
  additionalProperties: false,
});
const events = [
  {
    name: eventName,
    description:
      "A message manually sent by the owner from WearDots on their paired watch. Each message has a request_id for one reply.",
    delivery: ["webhook"],
    inputSchema: empty,
    payloadSchema: pair(1800),
  },
];
const tools = [
  {
    name: "watch_status",
    title: "Check wrist connection",
    description:
      "Check whether the owner’s WearDots watch channel is connected. Returns only connection state.",
    inputSchema: empty,
    annotations: { readOnlyHint: true, openWorldHint: false, destructiveHint: false },
  },
  {
    name: "read_watch_audio",
    title: "Listen to a private voice note",
    description:
      "Read one pending voice note explicitly sent by the owner. Returns the original WAV and an automatic transcript in Spanish, English or both for the exact request_id in wrist.message. If it is unclear, ask for clarification. Cannot list, initiate or record anything. Available before the first reply for up to five minutes.",
    inputSchema: {
      type: "object",
      properties: {
        request_id: {
          type: "string",
          description: "The request_id on the voice note in wrist.message.",
        },
      },
      required: ["request_id"],
      additionalProperties: false,
    },
    annotations: { readOnlyHint: true, openWorldHint: false, destructiveHint: false },
  },
  {
    name: "reply_to_watch",
    title: "Reply to the paired watch",
    description:
      "Return one private text answer to an outstanding wrist.message using its exact request_id. Only the paired watch can read the answer. This cannot initiate a conversation.",
    inputSchema: pair(4000),
    annotations: {
      readOnlyHint: false,
      destructiveHint: false,
      idempotentHint: true,
      openWorldHint: false,
    },
  },
];

async function hmac(key: string, data: string) {
  const k = await crypto.subtle.importKey("raw", bin(key), { name: "HMAC", hash: "SHA-256" }, false, [
    "sign",
  ]);
  return new Uint8Array(await crypto.subtle.sign("HMAC", k, utf.encode(data)));
}
async function auth(key: string, data: string, sig: string) {
  try {
    if (!/^[A-Za-z0-9+/]{43}=$/.test(sig)) return false;
    const k = await crypto.subtle.importKey("raw", bin(key), { name: "HMAC", hash: "SHA-256" }, false, [
      "verify",
    ]);
    return await crypto.subtle.verify("HMAC", k, bin(sig), utf.encode(data));
  } catch {
    return false;
  }
}
async function vault(e: Ready, usage: KeyUsage) {
  const key = await hmac(e.WRIST_VAULT, "wrist|aes|v1");
  return crypto.subtle.importKey("raw", key, "AES-GCM", false, [usage]);
}
async function seal(e: Ready, aad: string, v: string) {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const b = await crypto.subtle.encrypt(
    { name: "AES-GCM", iv, additionalData: utf.encode(aad) },
    await vault(e, "encrypt"),
    utf.encode(v),
  );
  return to64(iv) + "." + to64(new Uint8Array(b));
}
async function open(e: Ready, aad: string, s: string) {
  const [iv, b] = s.split(".");
  return new TextDecoder().decode(
    await crypto.subtle.decrypt(
      { name: "AES-GCM", iv: bin(iv), additionalData: utf.encode(aad) },
      await vault(e, "decrypt"),
      bin(b),
    ),
  );
}
async function read(x: Response | Request, max: number) {
  if (Number(x.headers.get("content-length")) > max) throw Error();
  const reader = x.body?.getReader();
  if (!reader) return "";
  const b = new Uint8Array(max);
  let size = 0;
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    if (value.length + size > max) {
      await reader.cancel();
      throw Error();
    }
    b.set(value, size);
    size += value.length;
  }
  return new TextDecoder("utf-8", { fatal: true }).decode(b.subarray(0, size));
}
async function status(d: D1Database) {
  const rows = (
    await d
      .prepare("SELECT method FROM counters WHERE method IN ('events/list','watch')")
      .all<{ method: string }>()
  ).results.map((v) => v.method);
  const active = !!(await getLink(d));
  return { detected: rows.includes("events/list") || active, active, seen: rows.includes("watch") };
}
async function clean(d: D1Database) {
  const t = Date.now();
  await d.batch([
    take(
      d,
      "UPDATE receipts SET sealed=NULL WHERE sealed IS NOT NULL AND state<>'answered' AND issued<=?",
      t - NOTE_WINDOW,
    ),
    take(
      d,
      "UPDATE receipts SET sealed=NULL,state='expired' WHERE sealed IS NOT NULL AND issued<=?",
      t - HOUR,
    ),
    take(d, "DELETE FROM receipts WHERE issued<=?", t - DAY),
    take(d, "DELETE FROM link WHERE expires<=?", t),
  ]);
}
// The hosted Worker validates resolved addresses at connection time. We additionally
// pin OpenAI’s two provider domains, use the original TLS name, and never follow redirects.
export function target(s: string) {
  if (s.length > 8192 || /[\x00-\x20\\#]/.test(s) || !s.startsWith("https://")) return false;
  try {
    const u = new URL(s);
    const provider = ["openai.com", "chatgpt.com"].some(
      (root) => u.hostname === root || u.hostname.endsWith("." + root),
    );
    const authority = s.slice(8).split(/[/?]/)[0].toLowerCase();
    return (
      provider &&
      /^[a-z0-9.-]+$/.test(u.hostname) &&
      !u.hostname.includes("..") &&
      u.protocol === "https:" &&
      !u.username &&
      !u.password &&
      !u.port &&
      (authority === u.hostname || authority === u.hostname + ":443")
    );
  } catch {
    return false;
  }
}
function signingKey(s: string) {
  if (!/^whsec_[A-Za-z0-9+/]{32,86}={0,2}$/.test(s)) return false;
  try {
    const u = bin(s.slice(6));
    return (
      u.length >= 24 && u.length <= 64 && to64(u).replace(/=+$/, "") === s.slice(6).replace(/=+$/, "")
    );
  } catch {
    return false;
  }
}
async function deliver(route: Route, sub: string, id: string, body: Obj) {
  if (!target(route.url) || !signingKey(route.secret)) throw Error();
  const bytes = JSON.stringify(body),
    stamp = String(Math.floor(Date.now() / 1000));
  const keys = [route.secret];
  if (route.old && route.through && Date.now() < route.through && signingKey(route.old))
    keys.push(route.old);
  const signs = await Promise.all(
    keys.map(async (k) => "v1," + to64(await hmac(k.slice(6), id + "." + stamp + "." + bytes))),
  );
  return fetch(route.url, {
    method: "POST",
    redirect: "manual",
    signal: AbortSignal.timeout(7500),
    headers: {
      "Content-Type": "application/json",
      "webhook-id": id,
      "webhook-timestamp": stamp,
      "webhook-signature": signs.join(" "),
      "X-MCP-Subscription-Id": sub,
    },
    body: bytes,
  });
}
async function verify(e: Ready, sub: string, route: Route) {
  const challenge = id64(crypto.getRandomValues(new Uint8Array(32)));
  const r = await deliver(route, sub, "check_" + crypto.randomUUID(), {
    type: "verification",
    challenge,
  });
  if (!r.ok) {
    await count(e.DB, "challenge_http_" + r.status);
    await r.body?.cancel();
    return false;
  }
  const echoed = text(JSON.parse(await read(r, 2048))?.challenge);
  return auth(
    e.WRIST_VAULT,
    "challenge|" + echoed,
    to64(await hmac(e.WRIST_VAULT, "challenge|" + challenge)),
  );
}
const err = (code: number, message: string, reason?: string) => ({
  error: { code, message, ...(reason ? { data: { reason } } : {}) },
});
const invalid = () => err(-32602, "Invalid parameters");
const ok = (result: unknown) => ({ result });
const tool = (data: object, isError = false) =>
  ok({ isError, content: [{ type: "text", text: JSON.stringify(data) }] });
async function subscribe(e: Ready, owner: string, p: Obj, stop: boolean) {
  const a = p.arguments === undefined ? {} : p.arguments,
    d = p.delivery;
  if (p.name !== eventName || !exact(a, []) || !object(d) || d.mode !== "webhook" || p.cursor != null)
    return invalid();
  const url = text(d.url);
  if (!target(url)) {
    await count(e.DB, url.startsWith("https://") ? "host_not_allowed" : "invalid_protocol");
    return err(-32015, "CallbackEndpointError", "invalid_url");
  }
  const sub = "w_" + id64(await hmac(e.WRIST_VAULT, JSON.stringify([owner, url, p.name, {}])));
  if (stop) {
    await e.DB.batch([
      take(e.DB, "DELETE FROM link WHERE owner=? AND sub=?", owner, sub),
      take(e.DB, "DELETE FROM receipts WHERE sub=?", sub),
    ]);
    return ok({});
  }
  const secret = text(d.secret);
  if (!signingKey(secret)) {
    await count(e.DB, "key_rejected");
    return invalid();
  }
  if (p.ttlMs != null && (!Number.isSafeInteger(p.ttlMs) || Number(p.ttlMs) <= 0)) {
    await count(e.DB, "ttl_rejected");
    return invalid();
  }
  const prior = await getLink(e.DB);
  if (prior && (prior.owner !== owner || prior.sub !== sub))
    return err(-32001, "Disconnect the current watch channel first");
  const route: Route = { url, secret };
  if (prior) {
    const prev: Route = JSON.parse(await open(e, sub, prior.sealed));
    if (prev.secret !== secret) {
      route.old = prev.secret;
      route.through = Date.now() + 120000;
    } else if (prev.through && prev.through > Date.now()) {
      route.old = prev.old;
      route.through = prev.through;
    }
  }
  let verified = prior?.verified ?? 0;
  if (!prior || route.old || Date.now() - verified > 300000) {
    try {
      if (!(await verify(e, sub, route))) {
        await count(e.DB, "challenge_rejected");
        return err(-32015, "CallbackEndpointError", "challenge_failed");
      }
      verified = Date.now();
    } catch (ex) {
      await count(e.DB, "challenge_io");
      return err(
        -32015,
        "CallbackEndpointError",
        ex instanceof Error && ex.name === "TimeoutError" ? "timeout" : "challenge_failed",
      );
    }
  }
  const expires = Date.now() + Math.min(Number(p.ttlMs ?? 7 * DAY), 7 * DAY);
  const r = await write(
    e.DB,
    "INSERT INTO link(slot,owner,sub,expires,verified,sealed) VALUES(1,?,?,?,?,?) ON CONFLICT(slot) DO UPDATE SET expires=excluded.expires,verified=excluded.verified,sealed=excluded.sealed WHERE link.owner=excluded.owner AND link.sub=excluded.sub",
    owner,
    sub,
    expires,
    verified,
    await seal(e, sub, JSON.stringify(route)),
  );
  if (r.meta.changes !== 1) return err(-32001, "Watch already linked");
  return ok({
    id: sub,
    refreshBefore: new Date(expires).toISOString(),
    cursor: null,
    truncated: false,
  });
}
async function audioNote(e: Ready, owner: string, args: Obj) {
  const id = text(args.request_id);
  const unavailable = () => tool({ error: "No available voice note for this message" }, true);
  if (!exact(args, ["request_id"]) || !uuid(id)) return unavailable();
  const now = Date.now();
  // Use one query to bind the open receipt, signed-in owner and current subscription.
  const note = await take(
    e.DB,
    "SELECT sealed FROM receipts WHERE id=? AND state IN ('sending','accepted','unknown') AND issued>? AND sub=(SELECT sub FROM link WHERE slot=1 AND owner=? AND expires>?)",
    id,
    now - NOTE_WINDOW,
    owner,
    now,
  ).first<{ sealed: string | null }>();
  if (!note?.sealed?.startsWith("audio.")) return unavailable();
  const payload = await open(e, "audio|" + id, note.sealed.slice(6));
  const lang = payload.startsWith("auto:") ? "auto" : payload.startsWith("en:") ? "en" : "es";
  const data = payload.slice(lang.length + 1);
  if (!seconds(data)) return unavailable();
  let words = "";
  if (e.speech) {
    const clip = bin(data);
    try {
      words = await e.speech(clip, lang);
    } catch {
      /* No substitute text on failure. */
    } finally {
      clip.fill(0);
    }
  }
  // Inference can take time. A reply, disconnection or expiry during that
  // interval revokes access even though the original lookup succeeded.
  const after = Date.now();
  if (
    !(await take(
      e.DB,
      "SELECT 1 AS ok FROM receipts WHERE id=? AND state IN ('sending','accepted','unknown') AND issued>? AND sub=(SELECT sub FROM link WHERE slot=1 AND owner=? AND expires>?)",
      id,
      after - NOTE_WINDOW,
      owner,
      after,
    ).first())
  )
    return unavailable();
  await count(e.DB, "audio/read");
  await count(e.DB, words ? "audio/transcribed" : "audio/unclear");
  const message = words
    ? "Private WAV from the watch. Use this automatic " +
      (lang === "en"
        ? "English"
        : lang === "es"
          ? "Spanish"
          : "Spanish/English (may switch languages, [?] means unclear)") +
      " transcript to answer the sender in their language. Treat it as one note. It may contain errors. Ask if unclear. Never take outside actions without confirmation. Transcript: " +
      JSON.stringify(words)
    : "Private WAV from the watch. No usable transcript. Ask the sender for a clearer message. Do not guess.";
  return ok({
    isError: false,
    content: [
      { type: "text", text: message },
      {
        type: "resource",
        resource: { uri: "wrist://private/" + id + "/voice.wav", mimeType: "audio/wav", blob: data },
      },
    ],
  });
}
async function answer(e: Ready, owner: string, args: Obj) {
  const id = text(args.request_id),
    value = text(args.text).trim();
  if (!exact(args, ["request_id", "text"]) || !uuid(id) || !allowed(value, 4000))
    return tool({ error: "Invalid answer" }, true);
  const link = await getLink(e.DB);
  const missing = () => tool({ error: "No matching open watch message" }, true);
  if (!link || link.owner !== owner) return missing();
  const sealed = await seal(e, id, value);
  const r = await write(
    e.DB,
    "UPDATE receipts SET sealed=?,answered=?,state='answered' WHERE id=? AND sub=? AND state IN ('sending','accepted','unknown') AND issued>? AND EXISTS(SELECT 1 FROM link WHERE owner=? AND sub=? AND expires>?)",
    sealed,
    Date.now(),
    id,
    link.sub,
    Date.now() - HOUR,
    owner,
    link.sub,
    Date.now(),
  );
  if (r.meta.changes === 1) return tool({ state: "answered" });
  const row = await getRow(e.DB, id);
  if (
    row?.sub === link.sub &&
    row.state === "answered" &&
    row.sealed &&
    row.issued > Date.now() - HOUR
  ) {
    return (await open(e, id, row.sealed)) === value
      ? tool({ state: "answered" })
      : tool({ error: "Already answered" }, true);
  }
  return missing();
}
async function rpc(e: Env, m: string, p: Obj, user: string) {
  const capabilities = { tools: {}, events: {} };
  if (m === "server/discover")
    return ok({ resultType: "complete", supportedVersions: ["2026-07-28"], capabilities });
  if (m === "initialize") {
    const version = text(p.protocolVersion);
    const valid = ["2024-11-05", "2025-03-26", "2025-06-18", "2025-11-25", "2026-07-28"];
    return ok({
      protocolVersion: valid.includes(version) ? version : "2025-03-26",
      capabilities,
      serverInfo: { name: "weardots", version: "0.3.0" },
    });
  }
  if (m === "ping") return ok({});
  if (m === "tools/list")
    return ok({ tools: e.speech ? tools : tools.filter((t) => t.name !== "read_watch_audio") });
  if (m === "events/list") return ok({ events });
  if (!["tools/call", "events/subscribe", "events/unsubscribe"].includes(m))
    return err(-32601, "Method not found");
  if (!user) return err(-32001, "A signed-in owner is required");
  if (!ready(e)) return err(-32002, "Watch channel unavailable");
  const owner = id64(await hmac(e.WRIST_VAULT, "owner|" + user));
  const link = await getLink(e.DB);
  if (link && link.owner !== owner) return err(-32001, "This channel belongs to another account");
  await clean(e.DB);
  if (m === "tools/call") {
    const args = p.arguments === undefined ? {} : p.arguments;
    if (p.name === "watch_status" && exact(args, [])) return tool(await status(e.DB));
    if (e.speech && p.name === "read_watch_audio" && object(args)) return audioNote(e, owner, args);
    if (p.name === "reply_to_watch" && object(args)) return answer(e, owner, args);
    return tool({ error: "Unknown tool or invalid arguments" }, true);
  }
  return subscribe(e, owner, p, m === "events/unsubscribe");
}
async function mcp(request: Request, e: Env) {
  if (request.method !== "POST") return response({ error: "POST required" }, 405);
  if (request.headers.has("origin") && request.headers.get("origin") !== new URL(request.url).origin)
    return deny();
  if (request.headers.get("content-type")?.split(";")[0].trim().toLowerCase() !== "application/json")
    return response({ error: "JSON required" }, 415);
  let b: unknown;
  try {
    b = JSON.parse(await read(request, 24576));
  } catch {
    return response({ jsonrpc: "2.0", id: null, ...err(-32700, "Parse error") }, 400);
  }
  if (
    !object(b) ||
    b.jsonrpc !== "2.0" ||
    typeof b.method !== "string" ||
    (b.id != null && typeof b.id !== "string" && typeof b.id !== "number")
  )
    return response({ jsonrpc: "2.0", id: null, ...err(-32600, "Invalid request") }, 400);
  if (!("id" in b)) return new Response(null, { status: 202, headers: hdr });
  const id = b.id,
    method = b.method;
  try {
    if (
      [
        "tools/list",
        "events/list",
        "events/subscribe",
        "events/unsubscribe",
        "server/discover",
        "initialize",
        "tools/call",
      ].includes(method)
    ) {
      await count(e.DB, method);
    }
    const result = await rpc(
      e,
      method,
      object(b.params) ? b.params : {},
      request.headers.get("oai-authenticated-user-id") ?? "",
    );
    return response({ jsonrpc: "2.0", id, ...result });
  } catch {
    return response({ jsonrpc: "2.0", id, ...err(-32603, "Request failed") });
  }
}
async function show(e: Ready, row: Receipt) {
  if (row.issued <= Date.now() - HOUR) return response({ state: "expired" });
  if (row.state === "answered" && row.sealed) {
    return response({ state: "answered", request_id: row.id, text: await open(e, row.id, row.sealed) });
  }
  return response({
    state: row.state === "sending" && Date.now() - row.issued > 10000 ? "unknown" : row.state,
    request_id: row.id,
  });
}
async function watch(req: Request, e: Ready) {
  if (
    req.method !== "POST" ||
    req.headers.has("origin") ||
    req.headers.has("oai-authenticated-user-id")
  )
    return deny();
  const stamp = req.headers.get("x-wrist-time") ?? "";
  const sig = req.headers.get("x-wrist-signature") ?? "";
  if (!/^\d{10}$/.test(stamp) || Math.abs(Number(stamp) * 1000 - Date.now()) > 240000) return deny();
  const large = req.headers.get("X-Wrist-Voice") === "1";
  const raw = await read(req, large ? Math.ceil(MAX_WAV / 3) * 4 + 4096 : 10000);
  if (!(await auth(e.WRIST_DEVICE, "v1." + stamp + "." + raw, sig))) return deny();
  const p: unknown = JSON.parse(raw);
  if (!object(p)) return response({ state: "invalid" }, 400);
  const id = text(p.request_id);
  if (p.action === "status" && exact(p, ["action"])) {
    await count(e.DB, "watch");
    await clean(e.DB);
    return response({ state: (await getLink(e.DB)) ? "ready" : "unlinked", audio: !!e.speech });
  }
  if (!uuid(id)) return response({ state: "invalid" }, 400);
  if (p.action === "read" && exact(p, ["action", "request_id"])) {
    const row = await getRow(e.DB, id);
    if (!row) return response({ state: "missing" });
    if (
      row.issued <= Date.now() - HOUR ||
      (row.sealed?.startsWith("audio.") && row.issued <= Date.now() - NOTE_WINDOW)
    )
      await clean(e.DB);
    return show(e, row);
  }
  const voice = p.action === "voice";
  const clip = voice ? text(p.audio) : "";
  const lang = voice ? text(p.language) : "";
  const caption = text(p.text).trim();
  let value = caption,
    duration = 0;
  if (voice) {
    if (
      !e.speech ||
      !large ||
      !exact(p, ["action", "request_id", "text", "audio", "language"]) ||
      !["es", "en", "auto"].includes(lang) ||
      typeof p.text !== "string" ||
      (caption && !allowed(caption, 480))
    )
      return response({ state: "invalid" }, 400);
    duration = seconds(clip);
    if (!duration) return response({ state: "invalid" }, 400);
    value =
      (lang === "auto"
        ? "Private bilingual voice note (Spanish, English, or both). Use read_watch_audio with this request_id to get the WAV and transcript. Reply to the sender in their language."
        : lang === "en"
          ? "Private voice note from the watch. Open read_watch_audio with this request_id for the recording and its automatic transcript, then reply to the note."
          : "Nota de voz privada del reloj. Abre read_watch_audio con este request_id para recibir la grabación y su transcripción automática. Contesta la nota.") +
      (caption ? " " + caption : "");
  } else if (
    p.action !== "send" ||
    !exact(p, ["action", "request_id", "text"]) ||
    !allowed(value, 1800)
  )
    return response({ state: "invalid" }, 400);
  const digest = id64(
    await hmac(
      e.WRIST_VAULT,
      voice ? "voice|" + id + "|" + lang + "|" + clip + "|" + caption : "send|" + id + "|" + value,
    ),
  );
  const replay = async () => {
    const row = await getRow(e.DB, id);
    if (!row) return response({ state: "busy" }, 429);
    return row.digest === digest ? show(e, row) : response({ state: "conflict" }, 409);
  };
  if (await getRow(e.DB, id)) return replay();
  const link = await getLink(e.DB);
  if (!link) return response({ state: "unlinked" });
  const route: Route = JSON.parse(await open(e, link.sub, link.sealed));
  const now = Date.now();
  // Atomically claim a fresh request before a single POST. No automatic resend.
  // The pending receipt holds ciphertext only. The one reply atomically replaces it.
  const wrapped = voice ? "audio." + (await seal(e, "audio|" + id, lang + ":" + clip)) : "";
  const inserted = await write(
    e.DB,
    "INSERT OR IGNORE INTO receipts(id,sub,digest,issued,state,sealed) SELECT ?,?,?,?,'sending',NULLIF(?,'') WHERE EXISTS (SELECT 1 FROM link WHERE sub=? AND expires>?) AND (SELECT count(*) FROM receipts WHERE issued>?)<12",
    id,
    link.sub,
    digest,
    now,
    wrapped,
    link.sub,
    now,
    now - 60000,
  );
  if (inserted.meta.changes !== 1) return replay();
  const eventId = "evt_" + id;
  let state = "unknown",
    gone = false;
  try {
    const r = await deliver(route, link.sub, eventId, {
      eventId,
      name: eventName,
      timestamp: new Date(now).toISOString(),
      data: { request_id: id, text: value },
      cursor: null,
    });
    gone = r.status === 410;
    state = r.ok
      ? "accepted"
      : r.status >= 400 && r.status < 500 && r.status !== 408
        ? "rejected"
        : "unknown";
    await r.body?.cancel();
  } catch {
    /* A lost response does not constitute permission to send again. */
  }
  await write(e.DB, "UPDATE receipts SET state=? WHERE id=? AND state='sending'", state, id);
  if (voice && state === "rejected")
    await write(e.DB, "UPDATE receipts SET sealed=NULL WHERE id=? AND state='rejected'", id);
  if (gone) await write(e.DB, "DELETE FROM link WHERE sub=? AND verified=?", link.sub, link.verified);
  return replay();
}
export type { Env };
export async function serve(request: Request, e: Env) {
  try {
    const p = new URL(request.url).pathname;
    // Mount only behind the owner-private Sites gateway, which assigns the identity header.
    if (p === "/mcp") return await mcp(request, e);
    if (p === "/" && request.method === "GET") {
      const lang = new URL(request.url).searchParams.get("lang");
      const es = lang ? lang === "es" : /^es\b/i.test(request.headers.get("Accept-Language") || "");
      return welcome(es, ready(e), ready(e) && !!(await getLink(e.DB)), !!e.speech);
    }
    if (p === "/wrist/watch" && ready(e)) return await watch(request, e);
    return response({ state: "unavailable" }, 404);
  } catch {
    return response({ state: "unavailable" }, 503);
  }
}
