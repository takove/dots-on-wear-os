// This preview has no transport, microphone, audio output or persistent storage.
"use strict";
const $ = (id) => document.getElementById(id);
const face = $("face");
const translations = {
  source: ["Source code", "Código"],
  by: ["A watch experiment by @takove", "Un experimento de @takove"],
  on: ["on", "en"],
  story: [
    "I wanted to talk to my dot from my Galaxy Watch4. So I built this.",
    "Quería hablar con mi dot desde el Galaxy Watch4. Así que hice esto.",
  ],
  install: ["Install on a watch", "Instalar en el reloj"],
  disclosure: [
    "Silent demo. No microphone or sign-in.",
    "Demo sin sonido. No usa tu micrófono ni pide una cuenta.",
  ],
  independent: [
    "Independent project. No affiliation with OpenAI or Google.",
    "Proyecto independiente, sin afiliación con OpenAI ni Google.",
  ],
  included: ["What's in the APK?", "¿Qué incluye el APK?"],
  try: ["Try a voice note", "Probar nota de voz"],
  reset: ["Reset", "Reiniciar"],
  close: ["Close", "Cerrar"],
};
const requestedLanguage = new URLSearchParams(location.search).get("lang");
let language = ["en", "es"].includes(requestedLanguage)
  ? requestedLanguage
  : navigator.language.toLowerCase().startsWith("es")
    ? "es"
    : "en";
const t = (en, es) => (language === "es" ? es : en);
const tr = (key) => t(...translations[key]);
const state = {
  items: [],
  seconds: 4,
  voice: 0,
  draft: null,
  timer: null,
  interval: null,
  action: null,
  page: null,
};
const reduce = matchMedia("(prefers-reduced-motion: reduce)");
const names = {
  mic: '<rect x="9" y="3" width="6" height="11" rx="3"/><path d="M5 11a7 7 0 0 0 14 0M12 18v3"/>',
  keyboard:
    '<rect x="2" y="5" width="20" height="14" rx="2"/><path d="M6 9h.01M10 9h.01M14 9h.01M18 9h.01M6 12h.01M10 12h.01M14 12h.01M18 12h.01M8 15.5h8"/>',
  inbox: '<rect x="4" y="3.5" width="16" height="17" rx="3"/><path d="M8 8h8M8 12h8M8 16h4"/>',
  cancel: '<path d="m6 6 12 12M6 18 18 6"/>',
  save: '<path d="m4 12 6 6 10-12"/>',
  back: '<path d="M4 12h16M11 5l-7 7 7 7"/>',
  play: '<path d="M7 3 20 12 7 21Z"/>',
  stop: '<rect x="5" y="5" width="14" height="14" rx="2"/>',
  sound: '<path d="M3 9h4l5-4v14l-5-4H3Zm13-2a6 6 0 0 1 0 10m3-13a10 10 0 0 1 0 16"/>',
  delete: '<path d="M5 6h14m-9-3h4M7 6v12q0 2 2 2h6q2 0 2-2V6m-5 4v6"/>',
  gear: '<circle cx="12" cy="12" r="8"/><path d="M12 1v3m0 16v3M1 12h3m16 0h3M4 4l2 2m12 12 2 2M4 20l2-2M18 6l2-2M12 12h.01"/>',
};
function icon(name) {
  return '<svg viewBox="0 0 24 24" aria-hidden="true">' + names[name] + "</svg>";
}
function actor() {
  const rows = [
    "..+.......+..",
    "...+..+..+...",
    "....+++++....",
    "..+++++++++..",
    ".+++++++++++.",
    ".+++++++++++.",
    "+++++++++++++",
    "+++++++++++++",
    "+++.+++++.+++",
    "..++.....++..",
  ];
  const points = rows
    .map((row, y) =>
      [...row]
        .map((tick, x) => {
          if (tick !== "+") return "";
          const color = y < 2 ? "#a0d5ff" : y === 6 && (x === 1 || x === 11) ? "#ffa080" : "#c6fa69";
          return (
            '<circle cx="' +
            (x * 10 + 5) +
            '" cy="' +
            (y * 10 + 5) +
            '" r="' +
            (y ? 4.73 : 3.6) +
            '" fill="' +
            color +
            '"/>'
          );
        })
        .join(""),
    )
    .join("");
  return (
    '<svg viewBox="0 0 130 100" aria-hidden="true">' +
    points +
    '<g class="eyes" fill="#101508"><rect x="39" y="42" width="12" height="28" rx="6"/><rect x="79" y="42" width="12" height="28" rx="6"/></g></svg>'
  );
}
const avatar = actor();
function element(tag, css, text, parent = face) {
  const n = document.createElement(tag);
  n.className = css;
  if (text) n.textContent = text;
  parent.append(n);
  return n;
}
function place(node, y, x = 50) {
  node.style.top = y + "%";
  node.style.left = x + "%";
  return node;
}
function label(text, y, css = "text") {
  return place(element("div", css, text), y);
}
function button(text, run, css = "", parent = face) {
  const b = element("button", css, text, parent);
  b.onclick = run;
  return b;
}
function disc(name, text, action, x = 50, color = "") {
  const b = place(
    button(null, action, "disc " + color + " " + name + (x === 50 ? " mid" : "")),
    x === 50 ? 78.9 : 73.5,
    x,
  );
  b.innerHTML = icon(name);
  b.setAttribute("aria-label", text);
  b.title = text;
  return b;
}
function mascot(y, width) {
  const el = label("", y, "friend");
  el.style.width = width + "%";
  el.innerHTML = avatar;
  el.setAttribute("aria-hidden", "true");
  return el;
}
function stopTimers() {
  clearTimeout(state.timer);
  clearInterval(state.interval);
}
function begin(page, title, hint, next, action, symbol = "mic") {
  stopTimers();
  const focused = face.contains(document.activeElement);
  face.replaceChildren();
  face.setAttribute("aria-label", title);
  state.page = page;
  state.action = action;
  $("hint").textContent = hint;
  $("hint").hidden = page === home;
  $("chat").hidden = page !== home;
  $("chat").firstElementChild.textContent = t("See a sample chat", "Ver una conversación");
  $("try").innerHTML = icon(symbol);
  if (symbol === "stop" || symbol === "play") $("try").firstElementChild.classList.add("solid");
  element("span", "", next, $("try"));
  if (focused) face.focus({ preventScroll: true });
}
const pad = (n) => "0:" + String(n).padStart(2, "0");
const back = () => t("Back", "Volver");
const discard = () => t("Discard", "Descartar");
const saveLabel = () => t("Save in demo", "Guardar en la demo");
const inboxLabel = () => t("Inbox", "Bandeja");
const sampleLabel = () => t("Sample reply", "Ver ejemplo");
const noteLabel = () => t("Voice note", "Nota de voz");
const stopLabel = () => t("Stop", "Parar");
const editLabel = () => t("Write a note", "Escribir una nota");
const homeLabel = () => t("Home", "Inicio");
const deleteLabel = () => t("Delete", "Borrar");
function home() {
  begin(
    home,
    homeLabel(),
    t("Tap the character or the mic.", "Toca el personaje o el micrófono."),
    tr("try"),
    record,
  );
  const settings = place(button(t("On watch", "En el reloj"), menu, "title"), 13.6);
  settings.insertAdjacentHTML("beforeend", icon("gear"));
  settings.setAttribute("aria-label", t("Settings", "Ajustes"));
  const dot = place(button(null, sample, "friend idle"), 38.5);
  dot.innerHTML = avatar;
  dot.querySelector("svg").style.width = "81%";
  dot.setAttribute("aria-label", sampleLabel());
  const cue = label(sampleLabel(), 60.7, "small");
  cue.onclick = sample;
  cue.style.cursor = "pointer";
  cue.setAttribute("aria-hidden", "true");
  disc("keyboard", editLabel(), edit, 22.5);
  disc("mic", t("Record a simulated note", "Simular grabación"), record, 50, "lime");
  disc("inbox", inboxLabel(), inbox, 77.5);
}
function wave(y = 57.6, width = 50) {
  const box = label("", y, "wave");
  box.style.width = width + "%";
  box.setAttribute("aria-hidden", "true");
  const bars = Array.from({ length: 32 }, () => element("i", "", null, box));
  return (progress = 0, motion = false) => {
    bars.forEach((bar, i) => {
      const k = i + (motion && !reduce.matches ? Math.floor(progress * 48) : 0);
      bar.style.height =
        16 +
        Math.pow(Math.abs(Math.sin(k * 0.38)), 1.25) * (47 + 30 * Math.abs(Math.sin(k * 0.8))) +
        "%";
      bar.classList.toggle("lit", !motion && i < progress * 32);
    });
  };
}
function timeline(ms, update, done) {
  const from = performance.now();
  update(0);
  state.interval = setInterval(() => update(Math.min(1, (performance.now() - from) / ms)), 85);
  state.timer = setTimeout(done, ms);
}
function record() {
  const started = performance.now();
  const finish = () => {
    state.seconds = Math.min(4, Math.max(1, Math.ceil((performance.now() - started) / 1000)));
    review();
  };
  begin(
    record,
    t("Simulated recording", "Grabación simulada"),
    t("Tap stop or wait four seconds.", "Toca parar o espera cuatro segundos."),
    t("Stop recording", "Parar grabación"),
    finish,
    "stop",
  );
  const timer = label("0:00", 12.3, "meta ice");
  const dot = mascot(34, 30);
  label(t("Recording", "Grabando"), 52.4);
  const draw = wave(60.8, 43);
  disc("cancel", discard(), home, 21.3);
  label("20 s", 79, "small");
  disc("stop", stopLabel(), finish, 78.7, "red");
  timeline(
    4000,
    (p) => {
      timer.textContent = pad(Math.floor(p * 4));
      draw(p, true);
      if (!reduce.matches) dot.style.width = 30 + 1.9 * Math.sin(p * 55) ** 2 + "%";
    },
    finish,
  );
}
function review() {
  playView(null, false);
}
function playView(item, playing) {
  const seconds = item ? item.seconds : state.seconds;
  const next = item ? inbox : () => save({ seconds });
  const toggle = () => playView(item, !playing);
  const goBack = item ? inbox : home;
  begin(
    () => playView(item, false),
    noteLabel(),
    playing
      ? t("Silent playback preview.", "Vista previa sin sonido.")
      : item
        ? t("Replay the waveform or delete it.", "Reproduce la onda o borra la nota.")
        : t("Tap play to preview or ✓ to save.", "Toca reproducir o ✓ para guardar."),
    item ? inboxLabel() : saveLabel(),
    next,
    item ? "inbox" : "save",
  );
  if (item) {
    label(playing ? t("Playing", "Escuchando") : t("My note", "Mi nota"), 13.5, "meta ice");
    label(pad(seconds), 33, "text");
  } else {
    label(pad(seconds), 12.7, "meta");
    mascot(31.3, 26);
    label(playing ? t("Playing", "Escuchando") : noteLabel(), 48.3);
  }
  const draw = item ? wave(49, 68) : wave();
  draw();
  disc(item ? "back" : "cancel", item ? back() : discard(), goBack, 22.2);
  disc(
    playing ? "stop" : "play",
    playing ? stopLabel() : t("Preview waveform", "Ver la onda"),
    toggle,
    50,
    playing ? "red" : "",
  );
  disc(
    item ? "delete" : "save",
    item ? deleteLabel() : saveLabel(),
    item ? () => confirmDelete(item) : next,
    77.8,
    item ? "" : "lime",
  );
  if (playing) timeline(seconds * 1000, draw, () => playView(item, false));
}
function edit() {
  const saveDraft = () => {
    const text = field.value.trim();
    if (!text) {
      field.focus();
      $("hint").textContent = t("Type something first.", "Escribe algo primero.");
      return;
    }
    state.draft = null;
    save({ text });
  };
  begin(
    edit,
    editLabel(),
    t("Edit the example, then tap ✓.", "Edita el ejemplo y toca ✓."),
    saveLabel(),
    saveDraft,
    "save",
  );
  label(t("New note", "Nueva nota"), 14.7, "meta");
  const field = place(element("textarea", ""), 40.7);
  field.setAttribute("aria-label", editLabel());
  field.autocomplete = "off";
  field.spellcheck = false;
  field.maxLength = 240;
  field.value = state.draft ?? t("Pick up coffee on the way home.", "Comprar café de regreso a casa.");
  field.oninput = () => {
    state.draft = field.value;
  };
  disc(
    "cancel",
    discard(),
    () => {
      state.draft = null;
      home();
    },
    30.8,
  );
  disc("save", saveLabel(), saveDraft, 69.2, "lime");
}
function save(item) {
  state.items.unshift(item);
  state.items.length = Math.min(state.items.length, 12);
  saved(item);
}
function saved(item) {
  begin(
    () => saved(item),
    t("Saved here", "Guardado"),
    t("Only in this tab. Refresh to clear.", "Solo en esta pestaña. Recarga para borrar."),
    t("Open inbox", "Abrir bandeja"),
    inbox,
    "inbox",
  );
  mascot(29.5, 32);
  label(t("Saved here", "Guardado"), 51.9, "success");
  disc("back", homeLabel(), home, 31);
  disc("inbox", t("Open saved note", "Abrir nota guardada"), () => detail(item), 69, "lime");
}
function detail(item) {
  if (item.seconds) playView(item, false);
  else reader(item, false);
}
// Predetermined example only. Nothing typed or recorded is used as a prompt.
const question = () => t("What time are we meeting? ¿Y dónde?", "¿Dónde nos vemos? And what time?");
function sampleQuestion() {
  const next = t("Review note", "Revisar nota");
  begin(
    sampleQuestion,
    t("Sample question", "Pregunta de ejemplo"),
    t("Sample chat. Nothing is sent.", "Ejemplo. No se envía nada."),
    next,
    sampleChoice,
    "save",
  );
  label(t("Sample note", "Ejemplo"), 16, "meta ice");
  label(question(), 40, "scripted");
  disc("cancel", discard(), home, 30.8);
  disc("save", next, sampleChoice, 69.2, "lime");
}
function sampleChoice() {
  begin(
    sampleChoice,
    t("Choose", "Elige"),
    t("This is a simulated exchange.", "Esta conversación es simulada."),
    t("Preview send", "Simular envío"),
    sampleSending,
    "save",
  );
  label(t("Choose", "Elige"), 13, "meta");
  pill(t("Save here", "Guardar aquí"), () => save({ text: question() }), 32);
  pill(t("Send to dot", "Enviar a mi dot"), sampleSending, 56, "lime center");
  pill(back(), sampleQuestion, 79, "short");
}
function sampleSending() {
  begin(
    sampleSending,
    t("Sample chat", "Chat de ejemplo"),
    t("Simulating a reply…", "Simulando una respuesta…"),
    t("See reply", "Ver respuesta"),
    sample,
    "inbox",
  );
  const status = label(t("Sending…", "Enviando…"), 16, "meta ice");
  label(question(), 40, "scripted");
  disc("back", back(), sampleQuestion, 22.5);
  disc("inbox", t("See reply", "Ver respuesta"), sample, 77.5, "lime");
  timeline(
    2300,
    (p) => {
      if (p > 0.3) status.textContent = t("Sent", "Enviado");
    },
    sample,
  );
}
function sample() {
  reader(null, false);
}
function reader(item, playing) {
  const menuTitle = item ? t("My note", "Mi nota") : t("Sample", "Ejemplo");
  const toggle = () => reader(item, !playing);
  const read = t("Preview read-aloud", "Probar lectura");
  const hint = playing
    ? t("Words light up. Audio is off here.", "El texto se ilumina sin sonido.")
    : t("Tap the speaker to follow the words.", "Toca el altavoz para seguir el texto.");
  begin(
    () => reader(item, false),
    menuTitle,
    hint,
    playing ? stopLabel() : read,
    toggle,
    playing ? "stop" : "sound",
  );
  const title = place(
    button(
      menuTitle + " · " + ["Auto", "ES", "EN"][state.voice],
      () => {
        state.voice = (state.voice + 1) % 3;
        reader(item, false);
      },
      "title ice",
    ),
    14,
  );
  title.setAttribute(
    "aria-label",
    t("Reading language", "Idioma de lectura") + " · " + ["Auto", "ES", "EN"][state.voice],
  );
  const body = label("", 41.7, "body");
  const parts = item ? [item.text] : ["Meet me in Bogotá. ", "Nos vemos a las cinco."];
  const spans = parts.map((p) => element("span", "", p, body));
  disc("back", back(), item ? inbox : home, 22.5);
  disc(playing ? "stop" : "sound", playing ? stopLabel() : read, toggle, 50, playing ? "red" : "lime");
  disc(
    item ? "delete" : "keyboard",
    item ? deleteLabel() : editLabel(),
    item ? () => confirmDelete(item) : edit,
    77.5,
  );
  if (playing)
    timeline(
      1750 * parts.length,
      (p) => {
        const active = Math.min(spans.length - 1, Math.floor(p * spans.length));
        spans.forEach((span, i) => span.classList.toggle("selected", i === active));
        title.textContent =
          t("Reading", "Leyendo") +
          " · " +
          (state.voice
            ? ["", "ES", "EN"][state.voice]
            : item
              ? language.toUpperCase()
              : active
                ? "ES"
                : "EN");
      },
      () => reader(item, false),
    );
}
function pill(title, action, y, css = "") {
  return place(button(title, action, "pill " + css), y);
}
function confirmDelete(item) {
  const stay = () => detail(item);
  const clear = () => {
    state.items = state.items.filter((x) => x !== item);
    inbox();
  };
  begin(
    () => confirmDelete(item),
    deleteLabel(),
    t("Remove this demo note?", "¿Borrar esta nota de prueba?"),
    t("Cancel", "Cancelar"),
    stay,
    "back",
  );
  label(t("Delete?", "¿Borrar?"), 23);
  pill(deleteLabel(), clear, 46, "warn");
  pill(t("Cancel", "Cancelar"), stay, 72);
}
function inbox() {
  begin(
    inbox,
    inboxLabel(),
    t("Up to 12 notes in this tab.", "Hasta 12 notas en esta pestaña."),
    homeLabel(),
    home,
    "back",
  );
  const list = place(element("div", "scroll"), 50);
  element("div", "text", inboxLabel(), list);
  if (!state.items.length)
    element("div", "tiny", t("Your notes will appear here.", "Aquí aparecerán tus notas."), list);
  for (const item of state.items) {
    const b = button("", () => detail(item), "pill", list);
    element("span", "", item.seconds ? noteLabel() + " · " + pad(item.seconds) : item.text, b);
  }
  button(sampleLabel(), sample, "pill", list);
  button(homeLabel(), home, "pill short", list);
}
function menu() {
  const title = t("Settings", "Ajustes");
  begin(
    menu,
    title,
    t("Pairing is only in the APK.", "El enlace solo funciona en el APK."),
    homeLabel(),
    home,
    "back",
  );
  label(title, 17);
  pill(t("Connect my dot", "Conectar mi dot"), () => showGuide(false), 38, "lime");
  label(
    t("Local mode. Notes stay on your watch.", "Modo local. Tus notas se quedan en el reloj."),
    58.5,
    "tiny",
  );
  pill(homeLabel(), home, 79, "short");
}
const repo = "https://github.com/takove/dots-on-wear-os";
const release = repo + "/releases/tag/v0.1.0";
const apkName = "WearDots-0.1.0.apk";
const packaged = document.documentElement.dataset.delivery === "local";
const published =
  location.hostname === "takove.github.io" || document.documentElement.dataset.delivery === "public";
$("source").href = packaged ? "Dots-on-Wear-OS-0.1.0-source.zip" : published ? repo : "../README.md";
function showGuide(install) {
  stopTimers();
  const guide = $("guide"),
    box = $("instructions");
  if (!guide.open) guide.showModal();
  $("modalTitle").textContent = tr(install ? "install" : "included");
  box.replaceChildren();
  const paragraph = (en, es) => element("p", "", t(en, es), box);
  if (install) {
    paragraph(
      "Use a Wear OS 3 or newer watch and a computer with Android Platform Tools. The APK is a test build. Install it only on your own watch.",
      "Necesitas un reloj con Wear OS 3 o posterior y una computadora con Android Platform Tools. Instala este APK de prueba solo en tu propio reloj.",
    );
    paragraph(
      "Check the download against SHA256SUMS. Pair the watch via wireless debugging, connect with ADB, then replace SERIAL with its device ID.",
      "Verifica la descarga con SHA256SUMS. Vincula el reloj por depuración inalámbrica, conecta con ADB y cambia SERIAL por su identificador.",
    );
    element("code", "", "adb devices -l\nadb -s SERIAL install -r " + apkName, box);
    paragraph(
      "Turn off wireless debugging. Find WearDots on the watch. Tap the character to open a sample in Spanish and English.",
      "Desactiva la depuración inalámbrica. Abre WearDots y toca el personaje para ver un ejemplo en español e inglés.",
    );
  } else {
    paragraph(
      "The watch app records up to 20 seconds, lets you review a note before saving and reads text aloud with installed voices. It starts offline.",
      "La app graba hasta 20 segundos, deja revisar la nota antes de guardarla y lee el texto con las voces instaladas. Empieza sin conexión.",
    );
    paragraph(
      "For real replies you need your own dot, an eligible private ChatGPT Site and a one-time setup from a computer. Voice notes need the optional speech build.",
      "Para recibir respuestas necesitas tu propio dot, un sitio privado compatible de ChatGPT y una configuración inicial desde una computadora. Enviar audios requiere la opción de voz.",
    );
    paragraph(
      "No live calls or chat history sync in this release. The browser preview uses silent examples and forgets everything on reload.",
      "Esta versión no incluye llamadas ni sincroniza el historial de ChatGPT. El navegador usa ejemplos sin sonido y borra todo al recargar.",
    );
  }
  const apk = $("apk");
  apk.href = install
    ? packaged
      ? apkName
      : published
        ? release
        : "../README.md"
    : packaged
      ? "Guide.txt"
      : published
        ? repo + (language === "es" ? "/blob/main/relay/README.es.md" : "/blob/main/relay/README.md")
        : "../README.md";
  apk.textContent = install
    ? packaged
      ? t("Get the test APK", "Descargar APK")
      : published
        ? t("APK and checksums", "APK y sumas de verificación")
        : t("Build guide", "Guía de compilación")
    : t("Read the setup guide", "Ver la guía de conexión");
  $("flip").textContent = tr(install ? "included" : "install");
  $("flip").onclick = () => showGuide(!install);
  guide.scrollTop = 0;
}
function localize() {
  document.documentElement.lang = language;
  for (const el of document.querySelectorAll("[data-t]")) el.textContent = tr(el.dataset.t);
  for (const id of ["en", "es"]) $(id).setAttribute("aria-pressed", String(id === language));
  $("close").setAttribute("aria-label", tr("close"));
  (state.page || home)();
}
function reset() {
  state.draft = null;
  state.voice = 0;
  state.items = [];
  home();
}
for (const id of ["en", "es"])
  $(id).onclick = () => {
    language = id;
    if (published) {
      const link = new URL(location.href);
      link.searchParams.set("lang", language);
      history.replaceState(null, "", link);
    }
    localize();
  };
$("chat").onclick = sampleQuestion;
$("reset").onclick = reset;
$("try").onclick = () => state.action();
$("close").onclick = () => $("guide").close();
$("install").onclick = () => showGuide(true);
$("features").onclick = () => showGuide(false);
$("guide").onclose = () => {
  if (state.page !== menu && state.page !== inbox) {
    if (state.page === record) home();
    else state.page();
  }
};
document.addEventListener("keydown", (e) => {
  if (e.key === "Escape" && !$("guide").open) {
    state.draft = null;
    home();
  }
});
localize();
