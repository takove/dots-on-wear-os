import { serve, target } from "../worker/channel.ts";
import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import { randomBytes, createHmac } from "node:crypto";
import { test } from "node:test";
const key = () => randomBytes(32).toString("base64");
const sql = new DatabaseSync(":memory:");
const migrations = new URL("../drizzle/", import.meta.url);
for (const name of readdirSync(migrations)
  .filter((v) => v.endsWith(".sql"))
  .sort())
  sql.exec(readFileSync(new URL(name, migrations), "utf8"));
const DB = {
  prepare(query) {
    const s = sql.prepare(query);
    let vals = [];
    return {
      bind(...args) {
        vals = args;
        return this;
      },
      async first() {
        return s.get(...vals) ?? null;
      },
      async all() {
        return { results: s.all(...vals) };
      },
      async run() {
        return { meta: s.run(...vals) };
      },
    };
  },
  batch(args) {
    return Promise.all(args.map((s) => s.run()));
  },
};
const e = { DB, WRIST_VAULT: key(), WRIST_DEVICE: key(), speech: async () => "" };
const base = "https://example.test/";
const call = async (path, b, h = {}) =>
  await serve(
    new Request(base + path, {
      method: "POST",
      headers: { "content-type": "application/json", ...h },
      body: JSON.stringify(b),
    }),
    e,
  );
const rpc = async (method, params = {}, user = "owner") =>
  (
    await call(
      "mcp",
      { jsonrpc: "2.0", id: 1, method, params },
      user ? { "oai-authenticated-user-id": user } : {},
    )
  ).json();
const hmac = (k, s) => createHmac("sha256", Buffer.from(k, "base64")).update(s).digest("base64");
const wrist = async (b, k = e.WRIST_DEVICE, ts = Math.floor(Date.now() / 1000), other = {}) =>
  (
    await call("wrist/watch", b, {
      "x-wrist-time": String(ts),
      "x-wrist-signature": hmac(k, "v1." + ts + "." + JSON.stringify(b)),
      ...other,
    })
  ).json();
const attempt = {
  name: "wrist.message",
  arguments: {},
  delivery: {
    mode: "webhook",
    url: "https://chatgpt.com/callback/artificial",
    secret: "whsec_" + key(),
  },
  cursor: null,
};
const content = "¿Prueba local? ⌚";
const answer = "Respuesta de prueba";
const msg = { action: "send", request_id: crypto.randomUUID(), text: content };
const read = { action: "read", request_id: msg.request_id };
const reply = { name: "reply_to_watch", arguments: { request_id: msg.request_id, text: answer } };
const sent = [];
let mode = "success",
  challenges = 0;
const originalFetch = globalThis.fetch;
globalThis.fetch = async (url, opt) => {
  assert.equal(url, attempt.delivery.url);
  assert.equal(opt.redirect, "manual");
  const b = JSON.parse(opt.body),
    h = opt.headers,
    id = h["webhook-id"];
  assert(h["X-MCP-Subscription-Id"].startsWith("w_"));
  const expected = hmac(
    attempt.delivery.secret.slice(6),
    id + "." + h["webhook-timestamp"] + "." + opt.body,
  );
  assert.equal(h["webhook-signature"].split(" ")[0], "v1," + expected);
  if (b.type === "verification") {
    challenges++;
    return Response.json({ challenge: mode === "bad" ? "invalid" : b.challenge });
  }
  assert.equal(id, b.eventId);
  assert.equal(b.name, "wrist.message");
  assert.deepEqual(Object.keys(b.data).sort(), ["request_id", "text"]);
  sent.push(b);
  if (mode === "drop") throw Error();
  if (mode === "gone") return new Response(null, { status: 410 });
  return new Response(null, { status: 202 });
};
test("Wrist channel with no network or live credentials", async (t) => {
  await t.test("advertises tools, one opt-in event and both MCP protocols", async () => {
    const audio = e.speech;
    delete e.speech;
    assert.deepEqual(
      (await rpc("tools/list")).result.tools.map((t) => t.name),
      ["watch_status", "reply_to_watch"],
    );
    assert.equal((await wrist({ action: "status" })).audio, false);
    e.speech = audio;
    assert.equal((await wrist({ action: "status" })).audio, true);
    assert.deepEqual((await rpc("server/discover")).result.capabilities.events, {});
    assert.equal(
      (await rpc("initialize", { protocolVersion: "2025-03-26" })).result.protocolVersion,
      "2025-03-26",
    );
    assert.equal((await rpc("tools/list")).result.tools.length, 3);
    assert.ok(
      (await rpc("tools/list")).result.tools.find((t) => t.name === "read_watch_audio").annotations
        .readOnlyHint,
    );
    assert.equal((await rpc("events/list")).result.events[0].name, attempt.name);
  });
  await t.test("rejects unknown, local, insecure and spoofed callback URLs", async () => {
    for (const u of [
      "http://chatgpt.com/a",
      "https://[::1]/a",
      "https://127.0.0.1/a",
      "https://x@chatgpt.com/a",
      "https://chatgpt.com.affair.test/a",
      "https://chatgpt.com:999/a",
      "https://chatgpt.com/a#frag",
      "https://chatgpt.com\\@insecure.test/cb",
      "https://chatgpt.com@another.test/a",
      "https://localhost/a",
    ])
      assert.equal(target(u), false);
    for (const url of [
      "https://events.openai.com/webhook",
      "https://sub.chatgpt.com:443/callback?x=1",
      "https://openai.com/a",
      "https://sub.sub.chatgpt.com/a",
    ])
      assert.equal(target(url), true);
    for (const url of [
      "https://notopenai.com/a",
      "https://evil.chatgpt.com.example.com/a",
      "https://chatgpt.com@evil.test/b",
      "https://chatgpt.com:8080/",
      "https://chatgpt.site/a",
    ])
      assert.equal(target(url), false);
    assert.equal((await rpc("events/subscribe", attempt, "")).error.code, -32001);
    assert.equal(
      (await rpc("events/subscribe", { ...attempt, arguments: { x: 1 } })).error.code,
      -32602,
    );
    assert.equal(
      (
        await rpc("events/subscribe", {
          ...attempt,
          delivery: { ...attempt.delivery, secret: "whsec_a" },
        })
      ).error.code,
      -32602,
    );
    assert.equal(
      (
        await call(
          "mcp",
          { id: 1, jsonrpc: "2.0", method: "events/list" },
          { origin: "https://example.xyz" },
        )
      ).status,
      403,
    );
    assert.equal(challenges, 0);
  });
  await t.test("no signing key, stale time or browser request can send", async () => {
    assert.equal((await wrist(msg, key())).state, "unauthorized");
    assert.equal((await wrist(msg, undefined, 1234567890)).state, "unauthorized");
    assert.equal((await wrist(msg, undefined, undefined, { origin: base })).state, "unauthorized");
    assert.equal((await wrist(msg)).state, "unlinked");
    assert.equal((await wrist({ action: "status" })).state, "unlinked");
    assert.equal(sent.length, 0);
  });
  await t.test("must echo challenge, renew idempotently, refuse takeover", async () => {
    mode = "bad";
    assert.equal((await rpc("events/subscribe", attempt)).error.code, -32015);
    assert.equal((await wrist(msg)).state, "unlinked");
    mode = "success";
    const a = (await rpc("events/subscribe", attempt)).result;
    assert.equal((await rpc("events/subscribe", attempt)).result.id, a.id);
    assert.equal(challenges, 2);
    assert.equal((await rpc("events/subscribe", attempt, "other")).error.code, -32001);
    assert.equal(
      (
        await rpc("events/subscribe", {
          ...attempt,
          delivery: { ...attempt.delivery, url: "https://chatgpt.com/other" },
        })
      ).error.code,
      -32001,
    );
    assert.equal((await wrist({ action: "status" })).state, "ready");
    assert.equal((await rpc("tools/call", reply)).result.isError, true);
  });
  await t.test("simultaneous sends deliver once and bind ID to text", async () => {
    const both = await Promise.all([wrist(msg), wrist(msg)]);
    assert(both.some((v) => v.state === "accepted"));
    assert.equal(sent.length, 1);
    assert.equal(sent[0].data.text, content);
    assert.equal((await wrist(msg)).state, "accepted");
    assert.equal((await wrist({ ...msg, text: "different" })).state, "conflict");
    assert.equal((await wrist(read)).state, "accepted");
    assert.equal(sent.length, 1);
  });
  await t.test("reply is isolated, immutable, readable only on the paired device", async () => {
    assert.equal((await rpc("tools/call", reply, "other")).error.code, -32001);
    assert.equal((await rpc("tools/call", reply)).result.isError, false);
    assert.equal((await rpc("tools/call", reply)).result.isError, false);
    assert.equal(
      (await rpc("tools/call", { ...reply, arguments: { ...reply.arguments, text: "Replacement" } }))
        .result.isError,
      true,
    );
    assert.equal((await wrist(read)).text, answer);
    assert.equal((await wrist(read, key())).state, "unauthorized");
    for (const t of ["receipts", "link", "counters"]) {
      const rows = JSON.stringify(sql.prepare("SELECT * FROM " + t).all());
      for (const v of [
        answer,
        content,
        attempt.delivery.url,
        attempt.delivery.secret,
        "owner#personal",
      ])
        assert(!rows.includes(v));
    }
    assert.equal(sent.length, 1);
  });
  await t.test("lost acknowledgement never resends, stale answers are unavailable", async () => {
    mode = "drop";
    const lost = { ...msg, request_id: crypto.randomUUID() };
    assert.equal((await wrist(lost)).state, "unknown");
    assert.equal((await wrist(lost)).state, "unknown");
    assert.equal(sent.length, 2);
    sql.exec("UPDATE receipts SET issued=issued-3601000");
    assert.equal((await wrist(read)).state, "expired");
    assert.equal((await rpc("tools/call", reply)).result.isError, true);
    assert.equal(sql.prepare("SELECT count(*) AS n FROM receipts WHERE sealed IS NOT NULL").get().n, 0);
  });
  await t.test("expired, rotated, gone and unsubscribed channels", async () => {
    sql.exec("UPDATE link SET expires=1");
    assert.equal((await wrist({ ...msg, request_id: crypto.randomUUID() })).state, "unlinked");
    mode = "success";
    await rpc("events/subscribe", attempt);
    attempt.delivery.secret = "whsec_" + key();
    await rpc("events/subscribe", attempt);
    mode = "gone";
    assert.equal((await wrist({ ...msg, request_id: crypto.randomUUID() })).state, "rejected");
    assert.equal((await wrist({ action: "status" })).state, "unlinked");
    await rpc("events/subscribe", attempt);
    for (let i = 0; i < 2; i++) assert.deepEqual((await rpc("events/unsubscribe", attempt)).result, {});
    assert.equal((await wrist({ action: "status" })).state, "unlinked");
    assert.equal(sent.length, 3);
  });
  await t.test(
    "private voice notes require signed explicit sends and a matching active receipt",
    async () => {
      mode = "success";
      await rpc("events/subscribe", attempt);
      const note = (duration = 1, rate = 16000) => {
        const size = duration * rate * 2;
        const w = Buffer.alloc(size + 44);
        w.write("RIFF");
        w.writeUInt32LE(size + 36, 4);
        w.write("WAVEfmt ", 8);
        w.writeUInt32LE(16, 16);
        w.writeUInt16LE(1, 20);
        w.writeUInt16LE(1, 22);
        w.writeUInt32LE(rate, 24);
        w.writeUInt32LE(2 * rate, 28);
        w.writeUInt16LE(2, 32);
        w.writeUInt16LE(16, 34);
        w.write("data", 36);
        w.writeUInt32LE(size, 40);
        randomBytes(size).copy(w, 44);
        return {
          action: "voice",
          language: "es",
          request_id: crypto.randomUUID(),
          text: "",
          audio: w.toString("base64"),
        };
      };
      const send = (p) =>
        wrist(p, e.WRIST_DEVICE, Math.floor(Date.now() / 1000), { "X-Wrist-Voice": "1" });
      const clip = note(20),
        request_id = clip.request_id;
      const view = (id = request_id, user = "owner") =>
        rpc("tools/call", { name: "read_watch_audio", arguments: { request_id: id } }, user);
      assert.equal((await view()).result.isError, true);
      assert.equal((await send({ ...clip, audio: "not-a-wave" })).state, "invalid");
      assert.equal((await send(note(0.1))).state, "invalid");
      assert.equal((await send(note(1, 22050))).state, "invalid");
      assert.equal((await send(note(21, 8000))).state, "invalid");
      assert.equal((await send({ ...clip, extra: true })).state, "invalid");
      assert.equal((await send({ ...clip, language: "xx" })).state, "invalid");
      assert.equal((await send({ ...clip, language: undefined })).state, "invalid");
      const before = sent.length;
      assert.equal((await send(clip)).state, "accepted");
      assert.equal((await send(clip)).state, "accepted");
      assert.equal((await send({ ...clip, language: "en" })).state, "conflict");
      assert.equal(sent.length, before + 1);
      assert.equal((await send({ ...clip, text: "changed" })).state, "conflict");
      assert.equal((await send({ ...note(), request_id })).state, "conflict");
      assert(!JSON.stringify(sent).includes(clip.audio.slice(50, 160)));
      assert(sent.at(-1).data.text.includes("read_watch_audio"));
      const stored = sql.prepare("SELECT sealed FROM receipts WHERE id=?").get(request_id).sealed;
      assert(stored.startsWith("audio.") && !stored.includes(clip.audio.slice(50, 160)));
      assert(stored.length < 1800000);
      assert.equal((await view(request_id, "other")).error.code, -32001);
      assert.equal((await view(request_id, "")).error.code, -32001);
      assert.equal((await view(msg.request_id)).result.isError, true);
      assert.equal((await view(crypto.randomUUID())).result.isError, true);
      let seen, lang;
      e.speech = async (bytes, l) => {
        seen = bytes;
        lang = l;
        return "Texto generado de prueba";
      };
      const received = (await view()).result.content;
      assert.equal(lang, "es");
      assert.equal(seen.length, 640044);
      assert(seen.every((v) => v === 0));
      assert(received[0].text.includes("Texto generado de prueba"));
      assert(
        !JSON.stringify(sql.prepare("SELECT * FROM receipts").all()).includes(
          "Texto generado de prueba",
        ),
      );
      e.speech = async () => {
        throw Error("offline");
      };
      assert((await view()).result.content[0].text.includes("Do not guess"));
      assert.deepEqual(received[1], {
        type: "resource",
        resource: {
          uri: "wrist://private/" + request_id + "/voice.wav",
          mimeType: "audio/wav",
          blob: clip.audio,
        },
      });
      const got = await wrist({ action: "read", request_id });
      assert.deepEqual(Object.keys(got).sort(), ["request_id", "state"]);
      const response = await rpc("tools/call", {
        name: "reply_to_watch",
        arguments: { request_id, text: answer },
      });
      assert.equal(response.result.isError, false);
      assert.equal((await view()).result.isError, true);
      assert(
        !sql
          .prepare("SELECT sealed FROM receipts WHERE id=?")
          .get(request_id)
          .sealed.startsWith("audio."),
      );
      assert.equal((await wrist({ action: "read", request_id })).text, answer);
      const both = { ...note(1, 16000), language: "auto" };
      assert.equal((await send(both)).state, "accepted");
      e.speech = async (bytes, l) => {
        lang = l;
        return "[es] mañana [en] at noon";
      };
      const mix = (await view(both.request_id)).result;
      assert.equal(lang, "auto");
      assert(mix.content[0].text.includes("[es] mañana [en] at noon"));
      assert.equal(mix.content[1].resource.blob, both.audio);
      e.speech = async () => {
        await rpc("tools/call", {
          name: "reply_to_watch",
          arguments: { request_id: both.request_id, text: "Done" },
        });
        return "late output";
      };
      assert.equal((await view(both.request_id)).result.isError, true);
      const late = note(1, 8000);
      assert.equal((await send(late)).state, "accepted");
      sql.prepare("UPDATE receipts SET issued=issued-300001 WHERE id=?").run(late.request_id);
      assert.equal((await view(late.request_id)).result.isError, true);
      assert.equal(
        sql.prepare("SELECT sealed FROM receipts WHERE id=?").get(late.request_id).sealed,
        null,
      );
      const gone = note(1);
      mode = "gone";
      assert.equal((await send(gone)).state, "rejected");
      assert.equal(
        sql.prepare("SELECT sealed FROM receipts WHERE id=?").get(gone.request_id).sealed,
        null,
      );
    },
  );
  // A paired device is never required. The emulator runner emits four synthetic,
  // already-serialized Android requests and supplies them to this test over stdin.
  if (process.env.WEARDOTS_ANDROID_FIXTURE === "1")
    await t.test("accepts Android's actual signed text, read and full-length WAV", async () => {
      const fixtures = readFileSync(0, "utf8")
        .trim()
        .split("\n")
        .map((line) => JSON.parse(line));
      assert.equal(fixtures.length, 4);
      const [probe, send, read, note] = fixtures;
      sql.exec("DELETE FROM receipts; DELETE FROM link;");
      e.WRIST_DEVICE = Buffer.from(Array.from({ length: 32 }, (_, i) => i)).toString("base64");
      mode = "success";
      await rpc("events/subscribe", attempt);
      const deliver = async (row) => {
        const headers = {
          "content-type": "application/json",
          "X-Wrist-Time": row.time,
          "X-Wrist-Signature": row.signature,
        };
        if (row.voice) headers["X-Wrist-Voice"] = "1";
        const r = await serve(
          new Request(new URL(row.path, base), { method: "POST", headers, body: row.body }),
          e,
        );
        assert.equal(r.status, 200);
        return r.json();
      };
      const status = await deliver(probe);
      assert.equal(status.state, "ready");
      assert.equal(status.audio, true);
      assert.equal((await deliver(send)).state, "accepted");
      assert.equal(sent.at(-1).data.text, "¿Vienes? Meet me at 5 / Bogotá ⌚");
      const id = sent.at(-1).data.request_id;
      const answered = await rpc("tools/call", {
        name: "reply_to_watch",
        arguments: { request_id: id, text: "Aquí estoy." },
      });
      assert.equal(answered.result.isError, false);
      assert.equal((await deliver(read)).text, "Aquí estoy.");
      assert.equal((await deliver(note)).state, "accepted");
      const request_id = sent.at(-1).data.request_id;
      e.speech = async () => ""; // the waveform is a test signal, never a human recording
      const result = await rpc("tools/call", { name: "read_watch_audio", arguments: { request_id } });
      const blob = result.result.content[1].resource.blob;
      assert.ok(blob === JSON.parse(note.body).audio, "No audio changes in transit");
      assert.equal(Buffer.from(blob, "base64").length, 640044);
    });
  globalThis.fetch = originalFetch;
});
