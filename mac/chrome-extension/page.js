(() => {
  if (globalThis.wearDotsPage?.version === 5) return;

  const labels = (element) =>
    [
      element.getAttribute("aria-label"),
      element.getAttribute("title"),
      element.getAttribute("data-tooltip-content"),
    ]
      .filter(Boolean)
      .map((label) => label.trim().toLowerCase());
  const named = (element, names) =>
    labels(element).some((label) => names.includes(label));
  const visible = (element) =>
    element.getClientRects().length > 0 &&
    getComputedStyle(element).visibility === "visible" &&
    !element.closest('[aria-hidden="true"],[inert]');
  const enabled = (element) =>
    !element.matches(
      ':disabled,[aria-disabled="true"],[readonly],[aria-readonly="true"]',
    );
  const editors = () =>
    [
      ...document.querySelectorAll('textarea,input,[contenteditable="true"]'),
    ].filter(
      (element) =>
        visible(element) &&
        (named(element, [
          "消息",
          "message",
          "メッセージ",
          "发送消息",
          "send a message",
          "mensaje",
          "enviar un mensaje",
        ]) ||
          [
            "消息",
            "message",
            "メッセージ",
            "发送消息",
            "send a message",
            "mensaje",
            "enviar un mensaje",
          ].includes(
            element.getAttribute("placeholder")?.trim().toLowerCase(),
          )),
    );
  const value = (editor) => {
    // Only the explicit empty ProseMirror paragraph is a placeholder. Real spaces are drafts.
    if (
      editor.isContentEditable &&
      editor.textContent === "" &&
      editor.childElementCount === 1 &&
      editor.firstElementChild?.matches('p[data-empty-paragraph="true"]') &&
      !editor.querySelector("img,video,audio,[contenteditable=false]")
    )
      return "";
    return editor.value ?? editor.innerText ?? editor.textContent;
  };
  function cleanComposer(editor) {
    if (!editor.closest || !editor.isContentEditable) return true;
    let container = editor;
    for (
      let depth = 0;
      depth < 8 && container;
      depth++, container = container.parentElement
    ) {
      const tools = [...container.querySelectorAll("button")].filter(visible);
      if (
        !tools.some((b) =>
          named(b, [
            "send",
            "send message",
            "enviar",
            "enviar mensaje",
            "发送",
            "メッセージを送信",
          ]),
        )
      )
        continue;
      return (
        !container.querySelector('audio,video,[role="progressbar"]') &&
        !tools.some((b) =>
          labels(b).some((l) =>
            /remove|discard|cancel|eliminar|quitar|descartar|cancelar/.test(l),
          ),
        )
      );
    }
    return true;
  }

  // One reading, shared by the probe and the actual operation. Nodes stay in
  // this document. Missing/ambiguous evidence differs from a visible blocker.
  function controls() {
    const buttons = [
      ...document.querySelectorAll('button,[role="button"]'),
    ].filter(visible);
    const find = (names) =>
      buttons.filter(
        (element) =>
          named(element, names) ||
          names.includes(element.textContent.trim().toLowerCase()),
      );
    const start = find([
      "发起通话",
      "呼叫",
      "start call",
      "通話を開始",
      "start a call",
      "call",
      "iniciar llamada",
      "llamar",
    ]);
    const end = find([
      "挂断",
      "hang up",
      "通話を終了",
      "end call",
      "colgar",
      "finalizar llamada",
      "terminar llamada",
    ]);
    const inputs = editors();
    const usable = (items) => (items.length === 1 ? enabled(items[0]) : null);
    const offersStart = start.some(enabled);
    const writable = end.length
      ? false
      : inputs.length === 1 && !cleanComposer(inputs[0])
        ? false
        : usable(inputs);
    const can = {
      dial: end.length ? false : usable(start),
      hangup: offersStart ? (end.length ? null : false) : usable(end),
      text: writable && value(inputs[0]) === "",
    };
    return {
      // Projection for the old pulse only. Never select a control from it.
      recognized: inputs.length === 1 || offersStart || end.some(enabled),
      can,
      dial: start[0],
      hangup: end[0],
      editor: inputs[0],
      writable: writable === true,
      send: () => {
        const submit = find([
          "发送",
          "send",
          "send message",
          "enviar",
          "enviar mensaje",
          "メッセージを送信",
        ]);
        return usable(submit) && submit[0];
      },
    };
  }

  const sameDraft = (target, ui, editor, text) =>
    location.href === target &&
    document.readyState === "complete" &&
    ui.writable &&
    ui.editor === editor &&
    value(editor) === text;

  function edit(target, editor, expected, text) {
    editor.focus({ preventScroll: true });
    // Focus handlers can restore a draft or replace the input.
    if (!sameDraft(target, controls(), editor, expected)) return false;
    if (editor.isContentEditable) {
      const range = document.createRange();
      range.selectNodeContents(editor);
      const selection = window.getSelection();
      selection.removeAllRanges();
      selection.addRange(range);
      document.execCommand(text ? "insertText" : "delete", false, text);
      return true;
    }
    const set = Object.getOwnPropertyDescriptor(
      Object.getPrototypeOf(editor),
      "value",
    ).set;
    set.call(editor, text);
    editor.dispatchEvent(
      new InputEvent("input", {
        bubbles: true,
        inputType: "insertText",
        data: text,
      }),
    );
    return true;
  }

  function clearTurn(target) {
    if (
      turn?.editor?.isConnected &&
      !turn.sent &&
      value(turn.editor) === turn.text
    ) {
      edit(target, turn.editor, turn.text, "");
    }
    turn = undefined;
  }

  function messages(limit = Infinity) {
    const groups = [
      ...document.querySelectorAll("[aria-label],[title]"),
    ].filter((element) =>
      named(element, [
        "消息操作",
        "message actions",
        "acciones del mensaje",
        "メッセージの操作",
      ]),
    );
    return groups.slice(-limit).flatMap((actions) => {
      const row = actions.parentElement;
      if (!row || !visible(row)) return [];
      // The row also has an accessibility-only sender heading ("You").
      const surface = row.querySelector?.(".message-surface") || row;
      const copy = surface.cloneNode(true);
      for (const element of copy.querySelectorAll(
        '[aria-label],[title],button,[aria-hidden="true"],script',
      )) {
        if (
          named(element, [
            "消息操作",
            "message actions",
            "acciones del mensaje",
            "メッセージの操作",
          ]) ||
          element.matches('button,[aria-hidden="true"],script')
        ) {
          element.remove();
        }
      }
      for (const el of copy.querySelectorAll("p,li,tr,pre,br,h1,h2,h3,h4")) {
        el.append("\n");
      }
      const text = copy.textContent.trim();
      const first = actions.querySelector('button,[role="button"]');
      const id =
        row.closest("[data-message-id]")?.getAttribute("data-message-id") ?? "";
      return text
        ? [
            {
              id,
              text,
              outgoing:
                !!first && named(first, ["回复", "reply", "responder", "返信"]),
            },
          ]
        : [];
    });
  }

  const isProgress = (text) =>
    text.length <= 180 &&
    /^(?:请\s*)?(?:稍等|稍候|等我|(?:我)?正在(?:处理|查询|核对)|我先(?:查|看|核|去)|give me a moment|one moment|working on it)/i.test(
      text,
    ) &&
    text.split(/[。！？!?\n]/).filter((part) => part.trim()).length === 1;

  let turn;
  // Only coarse device availability. Never open a microphone or send a device ID.
  let audioRoute = "unavailable";
  const devices = globalThis.navigator?.mediaDevices;
  const refreshAudio = async () => {
    try {
      if (!devices?.enumerateDevices) return;
      if (document.visibilityState !== "visible") {
        audioRoute = "hidden";
        return;
      }
      const choices = (await devices.enumerateDevices()).filter(
        (d) => d.kind === "audioinput",
      );
      const loop = (d) => /BlackHole 2ch/i.test(d.label);
      const fallback = choices.find((d) => d.deviceId === "default");
      audioRoute = !choices.some((d) => !!d.label)
        ? "unlabeled"
        : !choices.some(loop)
          ? "missing"
          : fallback && loop(fallback)
            ? "loopback"
            : "present";
    } catch {
      audioRoute = "unavailable";
    }
  };
  if (devices?.addEventListener) {
    devices.addEventListener("devicechange", refreshAudio);
    document.addEventListener("visibilitychange", refreshAudio);
    void refreshAudio();
  }

  function snapshot(target, items = null, first = -1, end = -1) {
    if (location.href !== target) return null;
    const rows = items ?? messages(24);
    if (!rows.length && editors().length !== 1) return null;
    const offset = Math.max(0, rows.length - 20);
    return {
      audioRoute,
      rows: rows
        .slice(offset)
        .map(({ id, outgoing, text }) => [id, outgoing, text.slice(0, 6000)]),
      covered: rows
        .slice(offset)
        .flatMap((_, i) =>
          i + offset >= first && i + offset < end ? [i] : [],
        ),
    };
  }

  function probe(target, scan) {
    if (location.href !== target) return { state: "changed" };
    if (document.readyState !== "complete") return { state: "loading" };
    const at = Date.now() / 1000;
    const { recognized, can } = controls();
    if (!recognized) return { state: "controls" };
    return {
      state: "ready",
      at,
      can,
      observed: scan ? snapshot(target) : undefined,
    };
  }

  const reject = (key) => ({ ok: false, message: chrome.i18n.getMessage(key) });

  function step(target, job) {
    if (location.href !== target) return reject("tab_changed");
    if (!job) {
      clearTurn(target);
      return null;
    }
    const now = Date.now() / 1000;
    if (document.readyState !== "complete" || !(now < job.expires))
      return reject("tab_unavailable");
    if (job.action === "dial" || job.action === "hangup") {
      // Re-read synchronously after activation. A click requests a transition.
      const ui = controls();
      if (ui.can[job.action] !== true)
        return job.action === "hangup" ? null : reject("cannot_dial");
      ui[job.action].click();
      return { ok: true, effect: "clicked" };
    }
    if (job.action !== "text") return reject("tab_unavailable");
    if (turn?.id !== job.id) {
      clearTurn(target);
      const ui = controls();
      if (ui.can.text !== true) return reject("draft");
      const existing = messages().filter(
        (item) => item.outgoing && item.text === job.text,
      );
      const baseline = existing.length;
      const known = new Set(existing.map((item) => item.id).filter(Boolean));
      if (!edit(target, ui.editor, "", job.text)) return reject("draft");
      turn = {
        id: job.id,
        text: job.text,
        editor: ui.editor,
        baseline,
        known,
        changed: now,
      };
    }
    if (!turn.sent) {
      // The draft is now ours. Requiring another empty editor would deadlock.
      const ui = controls();
      if (!sameDraft(target, ui, turn.editor, turn.text))
        return reject("draft");
      const submit = ui.send();
      if (submit) {
        submit.click();
        turn.sent = true;
      } else if (now - turn.changed > 5) {
        return { ok: false, message: chrome.i18n.getMessage("cannot_send") };
      }
      return null;
    }
    const items = messages();
    const anchors = items.flatMap((item, index) =>
      item.outgoing && item.text === job.text ? [index] : [],
    );
    if (
      anchors.length <= turn.baseline &&
      !anchors.some((i) => items[i].id && !turn.known.has(items[i].id))
    )
      return null;
    if (job.watch) return { ok: true, snapshot: snapshot(target, items) };
    if (!turn.acknowledged) {
      turn.acknowledged = true;
      return { ok: true, partial: true, submitted: true };
    }
    const first = anchors.at(-1) + 1;
    const replies = [];
    for (const item of items.slice(first)) {
      if (item.outgoing) break;
      replies.push(item.text);
    }
    if (!replies.length) return null;
    const reply = replies.join("\n\n").slice(0, 1800);
    if (reply !== turn.observed) {
      turn.observed = reply;
      turn.changed = now;
    }
    const progress = isProgress(replies.at(-1));
    if (job.expires - now < 1.5 || now - turn.changed >= (progress ? 8 : 0.6)) {
      return {
        ok: true,
        reply,
        snapshot: snapshot(target, items, first, first + replies.length),
      };
    }
    if (reply !== turn.published) {
      turn.published = reply;
      return {
        ok: true,
        partial: true,
        preview: !progress,
        reply,
        snapshot: snapshot(target, items, first, first + replies.length),
      };
    }
    return null;
  }

  globalThis.wearDotsPage = { version: 5, step, probe };
})();
