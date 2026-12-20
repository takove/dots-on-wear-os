"use strict";

// This code runs only in the exact document that a paired watch has elected to call.
// No display capture, microphone capture, saved recording or contact with unrelated tabs.
async function listenForDot(url, bus) {
  const same = () =>
    location.href === url && document.readyState === "complete";
  if (!same() || !globalThis.AudioContext || !globalThis.RTCPeerConnection)
    return false;
  const clock = () => performance.now();
  let validTo = clock() + 8000;
  let ended = false,
    timer,
    renderer,
    input,
    processor,
    zero,
    source = "",
    preference = 0;
  const undo = [],
    taps = [],
    receivers = new Set(),
    links = new WeakSet();
  const keep = () => {
    if (same()) validTo = clock() + 6500;
  };
  const valid = () => !ended && same() && clock() < validTo;
  const report = (kind, bytes) => {
    if (valid())
      document.dispatchEvent(
        new CustomEvent(bus, { detail: kind + ":" + bytes }),
      );
  };
  function close() {
    if (ended) return;
    ended = true;
    clearInterval(timer);
    document.removeEventListener(bus + "-stop", close);
    document.removeEventListener(bus + "-keep", keep);
    window.removeEventListener("pagehide", close);
    for (const fn of undo.reverse()) {
      try {
        fn();
      } catch {}
    }
    for (const pc of receivers) pc.removeEventListener("track", ontrack);
    receivers.clear();
    for (const [node, out] of taps) {
      try {
        node.disconnect(out);
      } catch {}
      for (const t of out.stream.getTracks()) t.stop();
    }
    if (processor) processor.onaudioprocess = null;
    for (const node of [input, processor, zero]) {
      try {
        node?.disconnect();
      } catch {}
    }
    if (renderer) void renderer.close().catch(() => {});
    document.dispatchEvent(new Event(bus + "-closed"));
  }
  function patch(prototype, name, wrapper) {
    const descriptor = Object.getOwnPropertyDescriptor(prototype, name);
    if (!descriptor?.configurable || typeof descriptor.value !== "function")
      return false;
    const fn = wrapper(descriptor.value);
    Object.defineProperty(prototype, name, { ...descriptor, value: fn });
    undo.push(() => {
      if (prototype[name] === fn)
        Object.defineProperty(prototype, name, descriptor);
    });
    return true;
  }
  function listen(track, kind, rank) {
    if (
      !valid() ||
      track?.kind !== "audio" ||
      track.readyState === "ended" ||
      rank <= preference
    )
      return;
    try {
      const next = renderer.createMediaStreamSource(new MediaStream([track]));
      next.connect(processor);
      input?.disconnect();
      input = next;
      preference = rank;
      source = kind;
      // These are always new remote or output-branch tracks. Never stop the site's track.
      track.addEventListener(
        "ended",
        () => {
          if (input === next) {
            preference = 0;
            source = "";
            next.disconnect();
            input = null;
          }
        },
        { once: true },
      );
      if (renderer.state === "suspended")
        void renderer.resume().catch(() => {});
    } catch {}
  }
  function ontrack(e) {
    if (receivers.has(e.target) && e.receiver?.track === e.track)
      listen(e.track, "rtc", 3);
  }
  try {
    renderer = new AudioContext({
      sampleRate: 16000,
      latencyHint: "interactive",
      sinkId: { type: "none" },
    });
    if (renderer.sampleRate !== 16000) throw Error();
    // The callback can only write silence to a disconnected (none) sink.
    // One 32 ms packet fits in a single Darwin local datagram.
    processor = renderer.createScriptProcessor(512, 1, 1);
    zero = renderer.createGain();
    zero.gain.value = 0;
    processor.connect(zero).connect(renderer.destination);
    processor.onaudioprocess = (e) => {
      e.outputBuffer.getChannelData(0).fill(0);
      if (!valid()) {
        close();
        return;
      }
      if (!input || !source) return;
      const data = e.inputBuffer.getChannelData(0);
      if (data.length !== 512) return;
      const pcm = new Int16Array(512);
      for (let i = 0; i < 512; i++)
        pcm[i] = Math.max(-32768, Math.min(32767, Math.round(data[i] * 32767)));
      report(source, btoa(String.fromCharCode(...new Uint8Array(pcm.buffer))));
    };
    if (renderer.state === "suspended") void renderer.resume().catch(() => {});
    if (
      !patch(
        RTCPeerConnection.prototype,
        "setRemoteDescription",
        (original) =>
          function () {
            if (valid() && !receivers.has(this)) {
              receivers.add(this);
              this.addEventListener("track", ontrack);
            }
            return Reflect.apply(original, this, arguments);
          },
      )
    )
      throw Error();
    // Some call clients render network audio through a Web Audio output node.
    // Mirror only an output added after the user starts this specific call.
    const wire = AudioNode.prototype.connect;
    patch(
      AudioNode.prototype,
      "connect",
      (original) =>
        function (to) {
          const result = Reflect.apply(original, this, arguments);
          if (
            !valid() ||
            this.context === renderer ||
            preference >= 2 ||
            !(to instanceof AudioDestinationNode) ||
            links.has(this) ||
            taps.length >= 2 ||
            this instanceof MediaStreamAudioSourceNode ||
            this instanceof OscillatorNode
          )
            return result;
          try {
            const out = this.context.createMediaStreamDestination();
            Reflect.apply(wire, this, [out]);
            links.add(this);
            taps.push([this, out]);
            listen(out.stream.getAudioTracks()[0], "web", 2);
          } catch {}
          return result;
        },
    );
    document.addEventListener(bus + "-keep", keep);
    document.addEventListener(bus + "-stop", close, { once: true });
    window.addEventListener("pagehide", close, { once: true });
    timer = setInterval(() => {
      if (!valid()) close();
    }, 600);
    return true;
  } catch {
    close();
    return false;
  }
}

// Runs in the extension's isolated world. The port is accepted only for the
// pinned document, sender and live watch job. No audio is sent to page scripts.
function connectDotAudio(url, bus) {
  if (location.href !== url || document.readyState !== "complete") return false;
  const bridge = chrome.runtime.connect({ name: bus });
  let closed = false;
  function done() {
    if (closed) return;
    closed = true;
    document.removeEventListener(bus, forward);
    document.removeEventListener(bus + "-closed", done);
    document.dispatchEvent(new Event(bus + "-stop"));
    try {
      bridge.disconnect();
    } catch {}
  }
  function forward(e) {
    if (location.href !== url) {
      done();
      return;
    }
    if (
      typeof e.detail !== "string" ||
      e.detail.length !== 1372 ||
      !/^(rtc|web):/.test(e.detail)
    )
      return;
    try {
      bridge.postMessage(e.detail);
    } catch {
      done();
    }
  }
  document.addEventListener(bus, forward);
  document.addEventListener(bus + "-closed", done, { once: true });
  bridge.onDisconnect.addListener(done);
  bridge.onMessage.addListener((v) => {
    if (v === "keep" && location.href === url)
      document.dispatchEvent(new Event(bus + "-keep"));
    else done();
  });
  return true;
}

const dotAudio = (() => {
  let live;
  const mine = (tab) =>
    tab?.mutedInfo?.muted === true &&
    tab.mutedInfo.reason === "extension" &&
    tab.mutedInfo.extensionId === chrome.runtime.id;
  async function restore(c) {
    if (!c?.changed || live?.tabId === c.tabId) return;
    const tab = await chrome.tabs.get(c.tabId).catch(() => null);
    if (!mine(tab) || live?.tabId === c.tabId) return;
    if (tab.url !== c.url && tab.url) return;
    await chrome.tabs.update(c.tabId, { muted: false }).catch(() => {});
  }
  function finish(quiet = 1200) {
    const c = live;
    if (!c) return;
    live = undefined;
    clearTimeout(c.timer);
    try {
      c.port?.postMessage("stop");
      c.port?.disconnect();
    } catch {}
    if (quiet >= 0) setTimeout(() => void restore(c), quiet);
  }
  function beat(sample) {
    const c = live;
    if (!c) return;
    if (
      sample &&
      (sample.tabId !== c.tabId || sample.documentId !== c.documentId)
    ) {
      finish(-1);
      return;
    }
    if (!sample) return;
    if (sample.can?.hangup === true) c.connected = true;
    if (
      sample.can?.dial === true &&
      sample.can?.hangup === false &&
      (c.connected || Date.now() >= c.due)
    ) {
      finish();
      return;
    }
    if (!c.connected && Date.now() > c.due) return;
    try {
      c.port?.postMessage("keep");
    } catch {
      finish(-1);
      return;
    }
    clearTimeout(c.timer);
    c.timer = setTimeout(() => finish(-1), 5800);
  }
  chrome.runtime.onConnect.addListener((p) => {
    const c = live,
      s = p.sender;
    if (
      !c ||
      c.port ||
      p.name !== c.bus ||
      s?.id !== chrome.runtime.id ||
      s?.frameId !== 0 ||
      s?.documentId !== c.documentId ||
      s?.tab?.id !== c.tabId ||
      s?.url !== c.url
    ) {
      if (p.name.startsWith("wrist-audio-")) p.disconnect();
      return;
    }
    c.port = p;
    p.onDisconnect.addListener(() => {
      if (live === c) c.port = null;
    });
    p.onMessage.addListener((v) => {
      if (
        live !== c ||
        c.port !== p ||
        !c.clicked ||
        typeof v !== "string" ||
        v.length !== 1372 ||
        !/^(rtc|web):[A-Za-z0-9+/]{1366}==$/.test(v)
      )
        return;
      const now = Date.now();
      if (now - c.start > 1000) {
        c.start = now;
        c.n = 0;
      }
      if (++c.n > 48) return;
      try {
        c.native.postMessage({
          watchPcm: true,
          id: c.id,
          tabId: c.tabId,
          documentId: c.documentId,
          source: v.slice(0, 3),
          data: v.slice(4),
        });
      } catch {
        finish(-1);
      }
    });
  });
  if (chrome.tabs.onUpdated)
    chrome.tabs.onUpdated.addListener((id, info) => {
      if (live?.tabId === id && info.mutedInfo?.muted === false) finish(-1);
    });
  async function prepare(ref, url, job, native) {
    if (live || !/^https:\/\/chatgpt\.com\/dots\/[a-zA-Z0-9~-]+$/.test(url))
      return false;
    const tab = await chrome.tabs.get(ref.tabId);
    if (tab.url !== url || tab.audible || tab.discarded || !tab.mutedInfo)
      return false;
    const c = {
      ...ref,
      id: job.id,
      url,
      native,
      bus: "wrist-audio-" + crypto.randomUUID(),
      changed: !tab.mutedInfo.muted,
      connected: false,
      clicked: false,
      due: Date.now() + 19000,
      n: 0,
      start: Date.now(),
    };
    live = c;
    c.timer = setTimeout(() => finish(-1), 9000);
    try {
      if (c.changed) await chrome.tabs.update(c.tabId, { muted: true });
      const muted = await chrome.tabs.get(c.tabId);
      if (
        muted.url !== url ||
        !muted.mutedInfo?.muted ||
        (c.changed && !mine(muted))
      )
        throw Error();
      const target = { tabId: c.tabId, documentIds: [c.documentId] };
      for (const [world, func] of [
        ["ISOLATED", connectDotAudio],
        ["MAIN", listenForDot],
      ]) {
        const [result] = await chrome.scripting.executeScript({
          world,
          target,
          func,
          args: [url, c.bus],
        });
        if (
          result?.documentId !== c.documentId ||
          result.result !== true ||
          live !== c
        )
          throw Error();
      }
      for (let i = 0; !c.port && i < 8; i++)
        await new Promise((resolve) => setTimeout(resolve, 20));
      const before = await chrome.tabs.get(c.tabId);
      if (
        !c.port ||
        live !== c ||
        !before.mutedInfo?.muted ||
        before.url !== url ||
        Date.now() >= job.expires * 1000
      )
        throw Error();
      return true;
    } catch {
      if (live === c) finish(0);
      return false;
    }
  }
  return {
    prepare,
    beat,
    finish,
    commit(id) {
      if (live?.id === id) live.clicked = true;
    },
    working() {
      return !!live?.port && live.clicked;
    },
  };
})();
