"use strict";
// Run the actual worker and its page-level device chooser with synthetic media
// devices. No browser, OS audio input, saved cookies or network connection.
const assert = require("node:assert/strict");
const vm = require("node:vm");
const { fixture, TARGET, OTHER } = require("./simulate.cjs");
const one = {
  kind: "audioinput",
  label: "BlackHole 2ch",
  deviceId: "local-only",
};
const job = {
  id: "one",
  action: "dial",
  watch: true,
  expires: 132,
  tabId: 7,
  documentId: "document-1",
};
async function scenario(list = [one], change = false, request = job) {
  const f = fixture();
  const tab = f.add(7, TARGET, "dial");
  const calls = [];
  const original = function (options) {
    assert.equal(this, media);
    calls.push(options);
    return "native";
  };
  const media = Object.create({ getUserMedia: original });
  media.enumerateDevices = async () => {
    if (change) main.location.href = OTHER;
    return list;
  };
  const document = Object.assign(new EventTarget(), { readyState: "complete" });
  let timer, delay;
  const main = vm.createContext({
    navigator: { mediaDevices: media },
    document,
    Event,
    window: new EventTarget(),
    location: { href: TARGET },
    Date: { now: () => f.now },
    setTimeout: (cb, ms) => {
      timer = cb;
      delay = ms;
      return 1;
    },
    clearTimeout: () => {
      timer = null;
    },
  });
  f.inputStep = ({ func, args }) => {
    main.args = args;
    return vm.runInContext("(" + func.toString() + ")(...args)", main);
  };
  await f.start();
  await f.poll(request);
  assert.ok(!JSON.stringify(f.trace).includes(one.deviceId));
  return {
    f,
    tab,
    media,
    main,
    original,
    calls,
    expire() {
      assert.ok(delay <= 9000);
      timer();
    },
  };
}
(async () => {
  const t = await scenario([{ ...one, deviceId: "default" }, one]);
  assert.equal(t.f.clicks.length, 1);
  assert.equal(t.calls.length, 0);
  const camera = { video: true, audio: true };
  t.media.getUserMedia(camera);
  assert.equal(t.calls[0], camera);
  const opts = {
    audio: { echoCancellation: true, deviceId: { exact: "regular" } },
    video: false,
  };
  assert.equal(t.media.getUserMedia(opts), "native");
  assert.equal(t.calls[1].audio.deviceId.exact, one.deviceId);
  assert.equal(t.calls[1].audio.echoCancellation, true);
  assert.equal(opts.audio.deviceId.exact, "regular");
  assert.equal(t.media.getUserMedia, t.original);
  assert.equal(Object.hasOwn(t.media, "getUserMedia"), false);
  t.media.getUserMedia(opts);
  assert.equal(t.calls[2], opts);
  for (const list of [
    [],
    [one, one],
    [{ ...one, kind: "audiooutput" }],
    [{ ...one, label: "" }],
    [{ ...one, label: "BlackHole 16ch" }],
  ]) {
    const off = await scenario(list);
    assert.equal(off.f.clicks.length, 0);
    assert.equal(off.media.getUserMedia, off.original);
  }
  const changed = await scenario([one], true);
  assert.equal(changed.f.clicks.length, 0);
  const timeout = await scenario();
  timeout.expire();
  assert.equal(timeout.media.getUserMedia, timeout.original);
  const away = await scenario();
  away.main.window.dispatchEvent(new Event("pagehide"));
  assert.equal(away.media.getUserMedia, away.original);
  const noWatch = await scenario([one], false, { ...job, watch: false });
  assert.equal(noWatch.f.clicks.length, 1);
  assert.equal(noWatch.media.getUserMedia, noWatch.original);
  const cancel = await scenario();
  cancel.tab.ui = "hangup";
  await cancel.f.poll({ ...job, id: "two", action: "hangup" });
  assert.equal(cancel.media.getUserMedia, cancel.original);
  assert.equal(cancel.f.clicks.length, 2);
  console.log(
    "OK • exact device, single use, original constraints, video, no ID export, missing/ambiguous device, wrong page, navigation, timeout, hangup, legacy calls",
  );
})().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
