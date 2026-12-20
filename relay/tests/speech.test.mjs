import { test } from "node:test";
import { readFileSync, existsSync } from "node:fs";
import assert from "node:assert/strict";
import { join, choose, phrases } from "../worker/bilingual.mjs";
import { hear } from "../worker/hearing.ts";

const binary = new URL("../worker/voice.wasm", import.meta.url);
const dsp = existsSync(binary) ? new WebAssembly.Module(readFileSync(binary)) : null;
const optional = { skip: dsp ? false : "Prepare a --speech overlay to run the engine tests" };
const input = (hz = 16000, ms = 500) => {
  const n = (hz * ms) / 1000,
    b = Buffer.alloc(44 + 2 * n);
  b.writeUInt32LE(hz, 24);
  for (let j = 0; j < n; j++) b.writeInt16LE(500 * Math.sin(j / 8), 44 + 2 * j);
  return b;
};
test(
  "recognition uses only four pinned, same-site files and keeps the original note intact",
  optional,
  async () => {
    assert.deepEqual(WebAssembly.Module.imports(dsp), []);
    const files = [];
    const assets = {
      fetch: async (url, opts) => {
        const u = new URL(url);
        assert.equal(u.origin, "https://assets.invalid");
        assert.deepEqual(opts, { redirect: "manual" });
        assert.match(u.pathname, /^\/oido\/(en|es)(-words)?\.bin$/);
        assert(!u.search);
        files.push(u.pathname);
        return new Response(readFileSync(new URL("../public" + u.pathname, import.meta.url)));
      },
    };
    const data = input(),
      copy = Buffer.from(data);
    try {
      await hear(assets, dsp, data, "auto");
    } catch (e) {
      assert.equal(e.message, "unrecognized");
    }
    assert.equal(new Set(files).size, 4);
    assert.deepEqual(data, copy);
  },
);
test(
  "rejects silence, missing and incorrect weights, bad language, and out-of-range data",
  optional,
  async () => {
    const no = { fetch: async () => new Response(null, { status: 404 }) };
    const altered = { fetch: async () => new Response(new Uint8Array([1])) };
    const quiet = input();
    quiet.fill(0, 44);
    await assert.rejects(hear(no, dsp, quiet, "auto"), /silence/);
    await assert.rejects(hear(no, dsp, input(), "es"), /asset/);
    await assert.rejects(hear(altered, dsp, input(8000), "en"), /integrity/);
    await assert.rejects(hear(no, dsp, input(), "other"), /language/);
    await assert.rejects(hear(no, dsp, input(8000, 20010), "auto"), /duration/);
  },
);
test("two changes in one note and no guess on silence", () => {
  const item = (lang, t, c) => ({
    lang,
    frames: 120,
    cost: new Array(120).fill(c),
    words: [{ word: t, at: 39, end: 45, n: 1, loss: c }],
  });
  const es = item("es", "mañana", 0.02),
    en = item("en", "at", 0.01),
    low = item("es", "?", 1);
  assert.deepEqual(
    join([choose(es, low), choose(low, en), choose(es, low)]).map((x) => x.lang),
    ["es", "en", "es"],
  );
  assert.deepEqual(choose(null, null), []);
  assert.deepEqual(choose(low, low), []);
  const v = new Int16Array(16000 * 5);
  v.fill(3000);
  v.fill(0, 28000, 37800);
  const parts = phrases(v);
  assert.equal(parts.length, 2);
  assert.equal(
    parts.reduce((n, c) => n + c.length, 0),
    v.length,
  );
});
