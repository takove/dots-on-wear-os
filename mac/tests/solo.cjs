"use strict";
const vm = require("node:vm"),
  fs = require("node:fs"),
  path = require("node:path");
const assert = require("node:assert/strict");
const src = fs.readFileSync(
  path.resolve(__dirname, "../chrome-extension/solo.js"),
  "utf8",
);
const url = "https://chatgpt.com/dots/local-fixture",
  ref = { tabId: 7, documentId: "d4" };
const listener = () => ({
  all: [],
  addListener(f) {
    this.all.push(f);
  },
  emit(...v) {
    for (const f of this.all) f(...v);
  },
});
async function test(mode) {
  const tab = {
    url,
    mutedInfo: { muted: mode === "already" },
    audible: mode === "busy",
  };
  const changes = [],
    frames = [],
    portEvents = [],
    callbacks = new Map();
  const native = { postMessage: (v) => frames.push(v) },
    id = "extension1";
  const runtime = { id, onConnect: listener() };
  let p;
  const chrome = {
    runtime,
    tabs: {
      get: async (k) => {
        assert.equal(k, 7);
        return { ...tab };
      },
      update: async (k, u) => {
        assert.equal(k, 7);
        changes.push(u.muted);
        if (mode !== "blocked")
          tab.mutedInfo = {
            muted: u.muted,
            reason: "extension",
            extensionId: id,
          };
        return tab;
      },
      onUpdated: listener(),
    },
    scripting: {
      executeScript: async ({ target, func, world, args }) => {
        assert.equal(target.documentIds[0], "d4");
        assert.equal(target.tabId, 7);
        assert.equal(tab.mutedInfo.muted, true);
        if (world === "ISOLATED") {
          assert.equal(func.name, "connectDotAudio");
          p = {
            name: args[1],
            sender: {
              tab: { id: 7 },
              id,
              url,
              frameId: 0,
              documentId: mode === "wrong" ? "other" : "d4",
            },
            onDisconnect: listener(),
            onMessage: listener(),
            postMessage: (s) => portEvents.push(s),
            disconnect() {
              this.onDisconnect.emit();
            },
          };
          runtime.onConnect.emit(p);
        } else {
          assert.equal(world, "MAIN");
          assert.equal(func.name, "listenForDot");
        }
        return [{ documentId: "d4", result: mode !== "foreign" }];
      },
    },
  };
  const ctx = vm.createContext({
    chrome,
    Date,
    crypto: require("node:crypto").webcrypto,
    setTimeout(cb, ms) {
      if (ms === 20) {
        queueMicrotask(cb);
        return;
      }
      const k = Symbol();
      callbacks.set(k, { ms, cb });
      return k;
    },
    clearTimeout(k) {
      callbacks.delete(k);
    },
  });
  const a = vm.runInContext(src + "\ndotAudio", ctx);
  const flush = async () => {
    for (const [k, t] of callbacks)
      if (t.ms < 1600) {
        callbacks.delete(k);
        t.cb();
      }
    await new Promise((r) => setImmediate(r));
  };
  const job = { id: "verified", expires: Date.now() / 1000 + 10 };
  assert.equal(
    await a.prepare(ref, "https://elsewhere.example/", job, native),
    false,
  );
  const ok = await a.prepare(ref, url, job, native);
  if (["busy", "wrong", "blocked", "foreign"].includes(mode)) {
    assert.equal(ok, false);
    assert.equal(a.working(), false);
    await flush();
    assert.equal(tab.mutedInfo.muted, false);
    assert.equal(frames.length, 0);
    return;
  }
  assert.equal(ok, true);
  const data = "rtc:" + Buffer.alloc(1024).toString("base64");
  p.onMessage.emit(data);
  assert.equal(frames.length, 0);
  a.commit("other");
  p.onMessage.emit(data);
  assert.equal(frames.length, 0);
  a.commit("verified");
  a.beat({ ...ref, can: { hangup: true, dial: false } });
  assert(a.working());
  p.onMessage.emit("mic:" + data.slice(4));
  p.onMessage.emit("web:" + data.slice(4, 1000));
  assert.equal(frames.length, 0);
  p.onMessage.emit(data);
  assert.equal(frames.length, 1);
  assert.equal(frames[0].documentId, ref.documentId);
  if (mode === "manual") tab.mutedInfo = { muted: true, reason: "user" };
  a.beat({ ...ref, can: { hangup: false, dial: true } });
  await flush();
  assert(!a.working());
  p.onMessage.emit(data);
  assert.equal(frames.length, 1);
  assert.equal(tab.mutedInfo.muted, ["already", "manual"].includes(mode));
  assert.deepEqual(
    changes,
    mode === "already" ? [] : mode === "manual" ? [true] : [true, false],
  );
}
(async () => {
  for (const m of [
    "ok",
    "already",
    "manual",
    "blocked",
    "busy",
    "wrong",
    "foreign",
  ])
    await test(m);
  console.log(
    "OK • 7 delivery scenarios, exact document, one click, rate/shape gate, controlled mute and manual override",
  );
})().catch((err) => {
  console.error(err);
  process.exitCode = 1;
});
