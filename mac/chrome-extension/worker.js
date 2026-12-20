if (typeof importScripts === "function") importScripts("solo.js");
const isolate = typeof dotAudio === "undefined" ? null : dotAudio;
const HOST = "dev.takove.weardots";
const TTL = 3; // seconds, same clock as job.expires
const actions = ["dial", "hangup", "text"];
let connection,
  badge,
  owner,
  reconnect,
  retries = 0,
  selection = 0;

function show(state, observation) {
  const dial = observation?.can.dial;
  const key = typeof dial === "boolean" ? (dial ? "dial" : "blocked") : state;
  if (badge === key) return;
  badge = key;
  const text = {
    off: chrome.i18n.getMessage("badge_off"),
    idle: chrome.i18n.getMessage("badge_idle"),
    duplicate: "DUP",
    loading: "WAIT",
    controls: "UI",
    changed: "TAB",
    unavailable: "ERR",
    ready: "ON",
  }[state];
  chrome.action.setBadgeText({ text });
  chrome.action.setTitle({ title: chrome.i18n.getMessage("bridge_" + key) });
}

async function page(target, preferred) {
  const matches = (await chrome.tabs.query({ url: target })).filter(
    (tab) => tab.url === target && !tab.discarded,
  );
  if (preferred === undefined && matches.length > 1)
    return { state: "duplicate" };
  const tab =
    preferred === undefined
      ? matches[0]
      : matches.find((tab) => tab.id === preferred);
  if (!tab) return { state: preferred === undefined ? "idle" : "changed" };
  if (tab.status === "loading" || tab.frozen) return { state: "loading" };
  return { tabId: tab.id };
}

// Only bound read-only checks. Never time out and replay a user action here.
async function bounded(read) {
  let timer;
  try {
    return await Promise.race([
      read,
      new Promise((_, reject) => {
        timer = setTimeout(() => reject(new Error("Chrome timeout")), 1200);
      }),
    ]);
  } finally {
    clearTimeout(timer);
  }
}

// Runs only for a paired watch dial, in a single, already verified Dot document.
// The site still requests its own microphone and handles the normal permissions.
// No device identifiers or media streams cross into the extension or native host.
async function preferWatchMic(url, deadline) {
  const match = () =>
    location.href === url &&
    /^https:\/\/chatgpt\.com\/dots\/[a-zA-Z0-9~-]+$/.test(url) &&
    document.readyState === "complete" &&
    Date.now() < deadline;
  if (!match()) return false;
  const devices = navigator.mediaDevices;
  if (!devices?.enumerateDevices || !devices.getUserMedia) return false;
  const choices = (await devices.enumerateDevices()).filter(
    (d) =>
      d.kind === "audioinput" &&
      d.deviceId &&
      d.deviceId !== "default" &&
      d.deviceId !== "communications" &&
      /^BlackHole 2ch(?: \([^)]*\))?$/i.test(d.label.trim()),
  );
  if (choices.length !== 1 || !match()) return false;
  const stop = "weardots-watch-disarm";
  document.dispatchEvent(new Event(stop));
  const descriptor = Object.getOwnPropertyDescriptor(devices, "getUserMedia");
  const original = devices.getUserMedia;
  let timer;
  function restore() {
    clearTimeout(timer);
    window.removeEventListener("pagehide", restore);
    document.removeEventListener(stop, restore);
    if (devices.getUserMedia !== selectInput) return;
    if (descriptor) Object.defineProperty(devices, "getUserMedia", descriptor);
    else delete devices.getUserMedia;
  }
  function selectInput(options) {
    if (!match()) restore();
    if (!match() || !options?.audio || options.video)
      return Reflect.apply(original, this, arguments);
    restore();
    const audio = {
      ...(options.audio === true ? {} : options.audio),
      deviceId: { exact: choices[0].deviceId },
    };
    return Reflect.apply(original, this, [{ ...options, audio }]);
  }
  Object.defineProperty(devices, "getUserMedia", {
    value: selectInput,
    configurable: true,
    writable: true,
  });
  window.addEventListener("pagehide", restore, { once: true });
  document.addEventListener(stop, restore, { once: true });
  timer = setTimeout(restore, Math.max(0, deadline - Date.now()));
  return true;
}

async function watchInput(ref, target, arm) {
  const [exec] = await chrome.scripting.executeScript({
    world: "MAIN",
    target: { tabId: ref.tabId, documentIds: [ref.documentId] },
    func: arm
      ? preferWatchMic
      : () => {
          document.dispatchEvent(new Event("weardots-watch-disarm"));
        },
    args: arm ? [target, Date.now() + 9000] : [],
  });
  return exec?.documentId === ref.documentId && exec.result === true;
}

async function attach(tabId) {
  const [execution] = await bounded(
    chrome.scripting.executeScript({
      target: { tabId },
      files: ["page.js"],
    }),
  );
  if (!execution?.documentId) throw new Error("Missing document");
  return execution.documentId;
}

function fresh(sample) {
  const now = Date.now() / 1000;
  return (
    Number.isFinite(sample?.at) &&
    sample.at >= 0 &&
    sample.at <= now &&
    now < sample.at + TTL
  );
}

// Only the worker can bind the reading to Chrome's actual execution result.
function reading({ tabId, documentId }, [execution]) {
  if (execution?.documentId !== documentId) throw new Error("Document changed");
  const { state, at, can, observed, result } = execution.result;
  if (["changed", "loading", "controls"].includes(state))
    return { state, result };
  const observation = { v: 1, at, tabId, documentId, can };
  if (
    state !== "ready" ||
    !fresh(observation) ||
    !can ||
    Object.keys(can).length !== actions.length ||
    !actions.every((key) => [true, false, null].includes(can?.[key]))
  ) {
    return { state: "unavailable", result };
  }
  return { state, observation, observed, result };
}

async function probe(ref, target, scan) {
  return reading(
    ref,
    await bounded(
      chrome.scripting.executeScript({
        target: { tabId: ref.tabId, documentIds: [ref.documentId] },
        func: (target, scan) => globalThis.wearDotsPage.probe(target, scan),
        args: [target, scan],
      }),
    ),
  );
}

async function invoke(ref, target, job, sample) {
  const execution = await chrome.scripting.executeScript({
    target: { tabId: ref.tabId, documentIds: [ref.documentId] },
    func: (target, job, at, ttl) => {
      const page = globalThis.wearDotsPage;
      if (!job) return page.step(target, null);
      const now = Date.now() / 1000;
      if (now < at || now >= at + ttl) return { state: "unavailable" };
      const result = page.step(target, job);
      // The receipt survives a failed post-click read. Never re-date the
      // evidence used before a side effect or repeat it to get another read.
      try {
        return { ...page.probe(target, false), result };
      } catch {
        return { state: "unavailable", result };
      }
    },
    args: [target, job, sample?.at ?? null, TTL],
  });
  if (job) return reading(ref, execution);
}

function retry() {
  clearTimeout(reconnect);
  if (retries < 4) reconnect = setTimeout(connect, 2000 * 2 ** retries++);
}
async function connect() {
  const expected = selection;
  const { dot: selected } = await chrome.storage.local.get("dot");
  if (selection !== expected) return;
  if (!isDot(selected)) {
    show("idle");
    return;
  }
  if (connection) return;
  clearTimeout(reconnect);
  let port;
  try {
    port = chrome.runtime.connectNative(HOST);
  } catch {
    show("off");
    retry();
    return;
  }
  connection = port;
  show("loading");
  const target = selected;
  port.postMessage({ bind: target });
  let timer,
    running,
    last,
    previous,
    failed = false;
  let scanAt = 0;

  port.onDisconnect.addListener(() => {
    void chrome.runtime.lastError;
    if (connection !== port) return;
    isolate?.finish(-1);
    connection = undefined;
    clearTimeout(timer);
    show("off");
    if (!failed) retry();
  });

  async function inspect(job) {
    if (running && running.id !== job?.id) {
      if (running.action === "text") {
        await invoke(running, target, null).catch(() => {});
        if (connection !== port) return;
      }
      running = undefined;
    }
    // Ownership is a route for cancellation. It is never evidence of a call.
    const route = owner?.target === target ? owner : undefined;
    const closing = job?.action === "hangup";
    const pinned = running ?? (closing ? (route ?? job) : undefined);
    const preferred = job ? pinned : route;
    const { state, tabId } = await bounded(page(target, preferred?.tabId));
    if (connection !== port) return;
    if (state) {
      if (!job && state === "changed") owner = undefined;
      return { state };
    }

    const pin = pinned ?? previous;
    if (
      job &&
      (!actions.includes(job.action) ||
        (running && running.action !== job.action) ||
        pin?.tabId !== tabId ||
        !pin?.documentId ||
        (job.tabId !== undefined && job.tabId !== tabId) ||
        (job.documentId !== undefined && job.documentId !== pin.documentId))
    ) {
      return { state: "changed" };
    }
    const scan = !job && (previous?.tabId !== tabId || Date.now() >= scanAt);
    const documentId = job
      ? pin.documentId
      : scan
        ? await attach(tabId)
        : previous.documentId;
    if (connection !== port) return;
    if (!job && route && route.documentId !== documentId) {
      owner = undefined;
      return { state: "changed" };
    }
    const ref = { tabId, documentId };
    const check = await probe(
      ref,
      target,
      scan || (job?.action === "text" && !running),
    );
    if (connection !== port) return;
    const sample = check.observation;
    if (scan && sample) scanAt = Date.now() + 1000;
    // The remote side can end a call without a watch hangup. Wait for both
    // an observed connected state and the return of the dial control.
    if (!job && owner && sample?.can.hangup === true) owner.active = true;
    if (
      !job &&
      owner?.active &&
      sample?.can.dial === true &&
      sample.can.hangup === false
    )
      owner = undefined;
    if (!job || last?.id === job.id) return check;
    if (!sample) {
      check.pending = check.state === "controls" && (!!running || closing);
      return check;
    }

    // Admission of a new turn is separate from continuing a draft or waiting
    // for its reply. A pinned cancellation may wait for the end control.
    if (!(Date.now() / 1000 < job.expires)) return { state: "unavailable" };
    if (closing && sample.can.hangup !== true) return check;
    if (!running) {
      if (
        !closing &&
        (!fresh(previous) ||
          previous.can[job.action] !== true ||
          sample.can[job.action] !== true)
      ) {
        return {
          ...check,
          result: {
            ok: false,
            message: chrome.i18n.getMessage("bridge_denied"),
          },
        };
      }
      await chrome.tabs.update(tabId, { active: true });
      if (connection !== port) return;
      running = { id: job.id, action: job.action, ...ref };
    }
    const routing = job.action === "dial" && job.watch === true;
    let after;
    const solo = routing && job.tabAudio === true;
    try {
      if (
        solo &&
        (!isolate || !(await isolate.prepare(ref, target, job, port)))
      ) {
        return {
          ...check,
          result: { ok: false, message: chrome.i18n.getMessage("cannot_dial") },
        };
      }
      if (
        routing &&
        (!(await watchInput(ref, target, true)) ||
          connection !== port ||
          !fresh(sample) ||
          Date.now() / 1000 >= job.expires)
      ) {
        return {
          ...check,
          result: { ok: false, message: chrome.i18n.getMessage("cannot_dial") },
        };
      }
      if (closing) await watchInput(ref, target, false).catch(() => {});
      after = await invoke(ref, target, job, sample);
      if (solo && after?.result?.effect === "clicked") isolate.commit(job.id);
    } finally {
      if (routing && after?.result?.effect !== "clicked") {
        if (solo) isolate?.finish(0);
        await watchInput(ref, target, false).catch(() => {});
      }
    }
    if (connection !== port) return;
    if (after.result?.effect === "clicked") {
      owner = closing ? undefined : { target, ...ref };
      Object.assign(after.result, ref);
    }
    return {
      ...after,
      observed: after.observation ? check.observed : undefined,
    };
  }

  async function poll(job) {
    if (connection !== port) return;
    const check = await inspect(job).catch(() => ({ state: "unavailable" }));
    if (connection !== port) return;
    previous = check.observation;
    isolate?.beat(previous);
    if (!previous) scanAt = 0;
    let result = job && last?.id === job.id ? last : check.result;
    if (job && !previous && !result && !check.pending) {
      result = {
        ok: false,
        message: chrome.i18n.getMessage("bridge_" + check.state),
      };
    }
    if (job && result) {
      result = { ...result, id: job.id };
      if (!result.partial) last = result;
    }
    show(check.state, previous);
    port.postMessage({
      available: check.state === "ready",
      observation: previous,
      result,
      observed: check.observed,
      watchInput: true,
      ...(isolate ? { tabAudio: true } : {}),
    });
  }

  port.onMessage.addListener((message) => {
    if (connection !== port) return;
    if (message.online === true) {
      retries = 0;
      poll(null);
    } else if (message.error) {
      failed = true;
      show("off");
    } else if (target) {
      timer = setTimeout(() => poll(message.job), message.job ? 225 : 500);
    }
  });
}

chrome.runtime.onStartup.addListener(connect);
chrome.runtime.onInstalled.addListener(connect);
// Only our own popup may select the current tab. Never discover a destination by scanning tabs.
function isDot(url) {
  return (
    typeof url === "string" &&
    /^https:\/\/chatgpt\.com\/dots\/[a-zA-Z0-9~-]{1,160}$/.test(url)
  );
}
chrome.runtime.onMessage.addListener((message, sender, answer) => {
  if (
    sender.id !== chrome.runtime.id ||
    sender.url !== chrome.runtime.getURL("panel.html")
  )
    return;
  const choose = async () => {
    const stored = await chrome.storage.local.get("dot");
    if (message.op === "status") {
      if (isDot(stored.dot) && !connection) {
        retries = 0;
        await connect();
      }
      return { state: badge, linked: isDot(stored.dot) };
    }
    if (message.op === "pause") {
      if (owner) return { error: "call" };
      await chrome.storage.local.remove("dot");
      selection++;
      clearTimeout(reconnect);
      isolate?.finish(-1);
      connection?.disconnect();
      connection = undefined;
      show("idle");
      return { paused: true };
    }
    if (message.op !== "bind") return { error: "invalid" };
    const [tab] = await chrome.tabs.query({
      active: true,
      currentWindow: true,
    });
    if (!tab || tab.incognito || !isDot(tab.url)) return { error: "tab" };
    if (stored.dot && stored.dot !== tab.url) return { error: "bound" };
    retries = 0;
    await chrome.storage.local.set({ dot: tab.url });
    selection++;
    await connect();
    return { linked: true, state: badge };
  };
  choose().then(answer, () => answer({ error: "unavailable" }));
  return true;
});
connect();
