"use strict";

// No browser, operating-system clock, socket, media API, real tab or real messages.
// Real probe AND step in isolated JS contexts. Only the DOM is synthetic.
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const extension = path.resolve(__dirname, "../chrome-extension");
const read = (file) => fs.readFileSync(file, "utf8");
const locale = (lang) =>
  JSON.parse(read(path.join(extension, "_locales", lang, "messages.json")));
const TARGET = "https://chatgpt.com/dots/fixture";
const OTHER = "https://chatgpt.com/dots/other-fixture";
const settle = () => new Promise((resolve) => setImmediate(resolve));

function event() {
  const listeners = [];
  return {
    addListener(listener) {
      listeners.push(listener);
    },
    emit(...args) {
      for (const listener of listeners) listener(...args);
    },
  };
}

function gate() {
  let resolve;
  const promise = new Promise((done) => {
    resolve = done;
  });
  return { promise, resolve };
}

function fixture({
  selected = TARGET,
  lang = "es",
  connectError = false,
} = {}) {
  const dir = extension;
  const source = read(path.join(dir, "worker.js"));
  const page = read(path.join(dir, "page.js"));
  const en = locale("en");
  const messages = locale(lang);
  const i18n = {
    getMessage: (key) => messages[key]?.message ?? en[key]?.message ?? "",
  };
  const timers = new Map();
  let timer = 0,
    sequence = 0,
    now = 100000;
  const date = { now: () => now };
  const f = {
    tabs: [],
    ports: [],
    trace: [],
    warnings: [],
    updates: [],
    jobs: [],
    clicks: [],
    edits: [],
    injections: [],
    invocations: [],
    views: 0,
    badge: "",
    title: "",
    connectError,
    get now() {
      return now;
    },
    get current() {
      return f.ports.at(-1);
    },
    get last() {
      return f.trace.at(-1);
    },
    get timers() {
      return timers.size;
    },
    async advance(ms) {
      const end = now + ms;
      for (let count = 0; count < 100; ++count) {
        const next = [...timers.entries()].sort(
          (a, b) => a[1].due - b[1].due,
        )[0];
        if (!next || next[1].due > end) {
          now = end;
          await settle();
          return;
        }
        const [id, { due, fn }] = next;
        timers.delete(id);
        now = due;
        fn();
        await settle();
      }
      throw Error("Bucle de temporizadores");
    },
    async start() {
      await settle();
      f.current.onMessage.emit({ online: true });
      await settle();
      return f.last;
    },
    async poll(job = null) {
      f.current.onMessage.emit({ job });
      await f.advance(job ? 225 : 500);
      return f.last;
    },
    async disconnect(port = f.current) {
      port.closed = true;
      port.onDisconnect.emit();
      await settle();
    },
    async command(op, external = false) {
      let answer;
      chrome.runtime.onMessage.emit(
        { op },
        {
          id: chrome.runtime.id,
          url: chrome.runtime.getURL(
            external ? "not-panel.html" : "panel.html",
          ),
        },
        (response) => {
          answer = response;
        },
      );
      await settle();
      return answer;
    },
    add(id = 1, url = TARGET, ui = "editor") {
      const tab = {
        id,
        url,
        active: true,
        status: "complete",
        discarded: false,
        ui,
        rows: [],
      };
      f.tabs.push(tab);
      f.reload(tab);
      return tab;
    },
    reload(tab) {
      tab.documentId = "document-" + ++sequence;
      const labels = {
        dial: "Start call",
        hangup: "Hang up",
        editor: "Message",
        send: "Send",
      };
      class Element {
        constructor(spec) {
          Object.assign(
            this,
            { isConnected: true, textContent: "", value: "" },
            typeof spec === "string" ? { kind: spec } : spec,
          );
        }
        get value() {
          return this.content;
        }
        set value(value) {
          this.content = value;
        }
        getAttribute(key) {
          return key === "aria-label"
            ? (this.label ?? labels[this.kind])
            : null;
        }
        getClientRects() {
          return this.isConnected && !this.hidden ? [1] : [];
        }
        closest() {
          return this.inert ? this : null;
        }
        matches(selector) {
          return !!(
            (this.disabled && selector.includes(":disabled")) ||
            (this.readonly && selector.includes("[readonly]"))
          );
        }
        focus() {
          tab.onFocus?.(this);
        }
        dispatchEvent(event) {
          assert.equal(event.type, "input");
          f.edits.push(this.value);
          tab.onInput?.(this);
        }
        click() {
          f.clicks.push({
            tabId: tab.id,
            documentId: tab.documentId,
            action: this.kind,
          });
          tab.onClick?.(this.kind);
        }
      }
      const initial = tab.ui;
      let ui;
      Object.defineProperty(tab, "ui", {
        configurable: true,
        get: () => ui,
        set(spec) {
          for (const item of tab.items ?? []) item.isConnected = false;
          ui = spec;
          tab.items =
            spec === "none"
              ? []
              : [spec].flat().map((item) => new Element(item));
          tab.editor = tab.items.find((item) => item.kind === "editor");
        },
      });
      tab.ui = initial;
      const group = ({ id, text, outgoing }) => {
        const actions = new Element({ label: "Message actions" });
        const row = new Element({});
        row.cloneNode = () => ({
          textContent: text,
          querySelectorAll: () => [],
        });
        row.closest = (selector) =>
          selector === "[data-message-id]" ? { getAttribute: () => id } : null;
        actions.parentElement = row;
        actions.querySelector = () =>
          new Element({ label: outgoing ? "Reply" : "Copy" });
        return actions;
      };
      const document = {
        readyState: "complete",
        querySelectorAll(selector) {
          if (selector === "[aria-label],[title]") {
            ++f.views;
            return tab.rows.map(group);
          }
          if (selector.startsWith("textarea"))
            return tab.items.filter((item) => item.kind === "editor");
          if (selector.startsWith("button"))
            return tab.items.filter((item) => item.kind !== "editor");
          throw Error("Selector sin simular");
        },
      };
      tab.context = vm.createContext({
        document,
        location: { href: tab.url },
        Date: date,
        chrome: { i18n },
        getComputedStyle: () => ({ visibility: "visible" }),
        InputEvent: class {
          constructor(type) {
            this.type = type;
          }
        },
      });
    },
  };

  const chrome = {
    i18n,
    storage: {
      local: {
        get: async () => ({ dot: selected }),
        set: async ({ dot }) => {
          selected = dot;
        },
        remove: async (key) => {
          assert.equal(key, "dot");
          selected = undefined;
        },
      },
    },
    runtime: {
      id: "sandbox",
      getURL: (name) => "chrome-extension://sandbox/" + name,
      onMessage: event(),
      onStartup: event(),
      onInstalled: event(),
      connectNative(host) {
        assert.equal(host, "dev.takove.weardots");
        if (f.connectError) throw Error("fallo de conexión sintético");
        const port = {
          closed: false,
          onMessage: event(),
          onDisconnect: event(),
          disconnect() {
            port.closed = true;
          },
          postMessage(message) {
            assert(!port.closed, "No publicar desde un puerto cerrado");
            f.trace.push(
              JSON.parse(
                JSON.stringify({
                  at: now / 1000,
                  ...message,
                  badge: f.badge,
                  title: f.title,
                }),
              ),
            );
          },
        };
        f.ports.push(port);
        return port;
      },
    },
    action: {
      onClicked: event(),
      async setBadgeText({ text }) {
        f.badge = text;
      },
      async setTitle({ title }) {
        f.title = title;
      },
    },
    tabs: {
      async query({ url, active, currentWindow }) {
        if (active && currentWindow) return f.tabs.filter((t) => t.active);
        assert.equal(url, TARGET);
        if (f.queryGate) await f.queryGate.promise;
        if (f.queryError) throw Error("consulta denegada " + OTHER);
        return f.tabs.map(({ id, url, active, status, discarded, frozen }) => ({
          id,
          url,
          active,
          status,
          discarded,
          frozen,
        }));
      },
      async update(id, opts) {
        assert.equal(opts.active, true);
        f.updates.push(id);
        if (f.updateGate) await f.updateGate.promise;
      },
    },
    scripting: {
      async executeScript({ target, files, func, args, world }) {
        const tab = f.tabs.find((t) => t.id === target.tabId);
        if (!tab) throw Error("Pestaña ausente");
        if (world === "MAIN") {
          const documentId = tab.documentId;
          assert.deepEqual([...target.documentIds], [documentId]);
          const result = await f.inputStep?.({ tab, func, args });
          return [{ documentId, result }];
        }
        if (files) {
          f.injections.push(tab.id);
          assert.equal(files.length, 1);
          assert.equal(files[0], "page.js");
          if (f.injectionGate) await f.injectionGate.promise;
          if (f.injectError) throw Error("acceso denegado " + OTHER);
          if (f.emptyExecution) return [];
          vm.runInContext(page, tab.context, { filename: "page.js" });
          const id = tab.documentId;
          if (f.reloadOnAttach) {
            f.reloadOnAttach = false;
            f.reload(tab);
          }
          return [{ documentId: id }];
        }
        const job = typeof args[1] === "object" ? args[1] : undefined;
        const pending = job === undefined ? f.probeGate : f.invokeGate;
        if (pending) await pending.promise;
        if (f.probeError && job === undefined)
          throw Error("fallo de ejecución " + OTHER);
        if (
          target.documentIds?.length !== 1 ||
          target.documentIds[0] !== tab.documentId
        ) {
          throw Error("El documento ya cambió");
        }
        f.invocations.push(tab.documentId);
        if (job)
          f.jobs.push({
            tabId: tab.id,
            documentId: tab.documentId,
            action: job.action,
          });
        tab.context.params = JSON.parse(JSON.stringify(args));
        const documentId = tab.documentId;
        const result = vm.runInContext(
          "(" + func.toString() + ")(...params)",
          tab.context,
        );
        if (job && f.resultGate) await f.resultGate.promise;
        return [
          {
            documentId: f.mismatchedId ? "wrong" : documentId,
            result: JSON.parse(JSON.stringify(result)),
          },
        ];
      },
    },
  };
  vm.runInNewContext(
    source,
    {
      chrome,
      Date: date,
      console: { warn: (...items) => f.warnings.push(items.join(" ")) },
      setTimeout(fn, ms) {
        const id = ++timer;
        timers.set(id, { fn, due: now + ms });
        return id;
      },
      clearTimeout(id) {
        timers.delete(id);
      },
    },
    { filename: "worker.js" },
  );
  return f;
}

module.exports = { fixture, gate, settle, TARGET, OTHER, extension, locale };
