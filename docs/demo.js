// This preview has no transport, microphone, audio output or persistent storage.
"use strict";
const $ = (id) => document.getElementById(id);
const face = $("face");
const translations = {
  source: ["Source code", "Código"],
  myOwn: ["My own", "El mío"],
  studioSection: ["My picture", "Mi imagen"],
  studioTitle: ["Bring your own", "Usa el tuyo"],
  studioHelp: [
    "Use your Dot’s picture, a screenshot, a photo or an exported pet sheet. Crop it here on your device.",
    "Elige una imagen de tu dot, una captura de pantalla, una foto o la hoja de tu mascota. Recórtala aquí sin subirla.",
  ],
  pickFile: ["Choose a picture", "Elegir imagen"],
  dropHint: ["Or drop or paste it here", "O arrástrala o pégala aquí"],
  usePet: ["Use my current pet with Codex", "Usar mi mascota con Codex"],
  petHelp: [
    "For a ChatGPT Work pet or a pet installed in Codex. You’ll confirm the picture on your watch.",
    "Para una mascota de ChatGPT Work o de Codex. Confirma la imagen en el reloj.",
  ],
  replace: ["Change file", "Otra foto"],
  circleCrop: ["Circle crop", "Círculo"],
  cutout: ["Remove plain background", "Quitar fondo liso"],
  savePreview: ["Save crop & preview", "Guardar y probar"],
  saveHelp: [
    "Saves only the visible crop to your downloads. Keep it there for setup.",
    "Solo el recorte visible se guardará en Descargas. Déjalo ahí para la instalación.",
  ],
  by: ["A watch experiment by @takove", "Un experimento de @takove"],
  on: ["on", "en"],
  story: [
    "I wanted to talk to my dot from my Galaxy Watch4. So I built this.",
    "Quería hablar con mi dot desde el Galaxy Watch4. Así que hice esto.",
  ],
  install: ["Set up with Codex", "Usar Codex"],
  download: ["Download kit", "Descargar kit"],
  scope: [
    "Wear OS 3+ · Private Site for messages · Mac for calls",
    "Wear OS 3+ · Sitio privado para mensajes · Mac para llamadas",
  ],
  independent: [
    "Independent project. No affiliation with OpenAI or Google.",
    "Proyecto independiente, sin afiliación con OpenAI ni Google.",
  ],
  included: ["What works on the watch?", "¿Qué funciona en el reloj?"],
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
  inbox:
    '<rect x="4" y="3.5" width="16" height="17" rx="3"/><path d="M8 8h8M8 12h8M8 16h4"/>',
  cancel: '<path d="m6 6 12 12M6 18 18 6"/>',
  save: '<path d="m4 12 6 6 10-12"/>',
  back: '<path d="M4 12h16M11 5l-7 7 7 7"/>',
  play: '<path d="M7 3 20 12 7 21Z"/>',
  stop: '<rect x="5" y="5" width="14" height="14" rx="2"/>',
  sound:
    '<path d="M3 9h4l5-4v14l-5-4H3Zm13-2a6 6 0 0 1 0 10m3-13a10 10 0 0 1 0 16"/>',
  delete: '<path d="M5 6h14m-9-3h4M7 6v12q0 2 2 2h6q2 0 2-2V6m-5 4v6"/>',
  gear: '<path d="m9.5 2-.6 2.3-1.7 1L5 4.7 2.5 9l1.7 1.7v2.6L2.5 15 5 19.3l2.2-.6 1.7 1 .6 2.3h5l.6-2.3 1.7-1 2.2.6 2.5-4.3-1.7-1.7v-2.6L21.5 9 19 4.7l-2.2.6-1.7-1-.6-2.3Z" stroke="none" fill="currentColor" fill-rule="evenodd"/><circle r="3.9" cx="12" cy="12" stroke="none" fill="#313135"/>',
  phone:
    '<path fill="currentColor" stroke="none" d="M6.6 10.8A15.9 15.9 0 0 0 13.2 17l2.3-2.3a1.1 1.1 0 0 1 1.3-.2 12 12 0 0 0 3.6.8A1.5 1.5 0 0 1 22 17v3a2 2 0 0 1-2 2C10 22 2 14 2 4a2 2 0 0 1 2-2h3.5A1.5 1.5 0 0 1 9 3.6c.1 1.3.4 2.5.8 3.6.2.5.1.9-.3 1.3Z"/>',
  chat: '<path fill="currentColor" stroke="none" fill-rule="evenodd" d="M3.9 17.2A10 10 0 1 1 8 21l-6 1.5 1.9-5.3ZM7 9h10v2H7Zm0 4h7v2H7Z"/>',
  up: '<path d="M12 21V4M4 12l8-8 8 8" stroke-width="2.7"/>',
  hang: '<path d="M2 15V11Q12 3 22 11V15H17L16 12Q12 10 8 12L7 15Z" fill="currentColor"/>',
  minus: '<path d="M5 12h14"/>',
  plus: '<path d="M5 12h14M12 5v14"/>',
  mute: '<path d="M2 2l20 20M9 9v2a3 3 0 0 0 3 3h1m2-6V6a3 3 0 0 0-5-2M5 11a7 7 0 0 0 11 6m3-6v2m-7 5v3"/>',
};
function icon(name) {
  return (
    '<svg viewBox="0 0 24 24" aria-hidden="true">' + names[name] + "</svg>"
  );
}
const repo = "https://github.com/takove/dots-on-wear-os";
const version = "0.4.0";

const packaged = document.documentElement.dataset.delivery === "local";
const guidePath = (path) =>
  packaged ? path : repo + "/blob/v" + version + "/" + path;
const originals = ["lime", "pearl", "tide", "bloom", "ember", "nova", "pip"];
const colors = [
  "#c6fa69",
  "#f0e8fe",
  "#83d6ff",
  "#ffa3ce",
  "#ffcd69",
  "#c7b2ff",
  "#8ae9dd",
  "#77c9ff",
  "#f1f0ea",
  "#ff91e8",
  "#d1fa62",
  "#ffd752",
  "#ffa5e9",
  "#b8e6f1",
];
const assets = Object.fromEntries(
  originals.map((look) => [look, "looks/" + look + ".webp"]),
);
const rigs = Object.fromEntries(
  originals.map((look) => [look, "rigs/rig_" + look + ".webp?v=0.4.0"]),
);
const params = new URLSearchParams(location.search);
const imported = Object.keys(dotSources);
const portraits = [...originals, ...imported, "mine"];
const mine = portraits.length - 1;
const firstDot = originals.length;
const remote = (i) => i >= firstDot && i < mine;
const deepLink = params.get("look");
const requestedLook = portraits.indexOf(deepLink);
let index = requestedLook < 0 || requestedLook === mine ? 0 : requestedLook;
let lastOriginal = index < firstDot ? index : 0,
  lastDot = remote(index) ? index : firstDot;
let personal = null,
  currentPet = false,
  unavailable = false;
let muted = false,
  volume = 4,
  hear = false,
  desktop = false;
const lookName = (i) =>
  i === mine
    ? t("My picture", "Mi imagen")
    : portraits[i].charAt(0).toUpperCase() + portraits[i].slice(1);
function art(i = index) {
  const element = document.createElement("img");
  if (remote(i)) {
    element.crossOrigin = "anonymous";
    element.referrerPolicy = "no-referrer";
    element.dataset.source = "dots";
    element.onerror = () => {
      if (!element.isConnected || !remote(index)) return;
      unavailable = true;
      if ($("guide").open) $("guide").close();
      choose(lastOriginal);
    };
    element.src = dotSources[portraits[i]].url;
  } else if (i === mine && personal) {
    element.src = personal.url;
    element.dataset.source = "user";
  } else element.src = assets[portraits[i]];
  element.alt = "";
  element.draggable = false;
  return element;
}
function updateLink() {
  if (!["https:", "http:"].includes(location.protocol)) return;
  const next = new URL(location.href);
  next.searchParams.set("lang", language);
  if (index === mine) next.searchParams.delete("look");
  else next.searchParams.set("look", portraits[index]);
  history.replaceState(null, "", next);
}
function group(i = index) {
  return i === mine ? "own" : remote(i) ? "dots" : "originals";
}
function choices() {
  return portraits.map((_, i) => i).filter((i) => group(i) === group());
}
function step(direction) {
  let list = choices();
  if (index === mine) list = [...originals.map((_, i) => i), mine];
  choose(list[(list.indexOf(index) + direction + list.length) % list.length]);
}
function choose(i) {
  const changed = group(i) !== group();
  currentPet = false;
  index = i;
  if (remote(i)) lastDot = i;
  if (i < firstDot) lastOriginal = i;
  if (changed) lookButtons();
  else paint();
  updateLink();
  if (state.started != null && !unavailable) live(false);
  else home();
}
function download() {
  if (!personal) return;
  const a = document.createElement("a");
  a.href = personal.file || personal.url;
  a.download = personal.name;
  document.body.append(a);
  a.click();
  a.remove();
}
function paint() {
  for (const button of $("looks").querySelectorAll(".option"))
    button.setAttribute(
      "aria-pressed",
      String(+button.dataset.index === index),
    );
  for (const id of ["originals", "dots", "own"])
    $(id).setAttribute("aria-pressed", String(group() === id));
  document.documentElement.style.setProperty("--accent", colors[index]);
  const note = $("sourceNote");
  note.replaceChildren();
  note.hidden = !unavailable && !remote(index) && index !== mine;
  if (unavailable) {
    note.textContent = t(
      "Dots didn’t load. Check your connection or use your own picture.",
      "No se cargaron los Dots. Revisa tu conexión o elige una foto.",
    );
  } else if (remote(index)) {
    note.append(lookName(index) + " · ");
    const credit = element(
      "a",
      "",
      t("Artwork from OpenAI", "Ilustración de OpenAI"),
      note,
    );
    credit.href = "https://chatgpt.com/dots/";
    credit.target = "_blank";
    credit.rel = "noreferrer noopener";
  } else if (index === mine) {
    note.textContent = personal.sheet
      ? t(
          "Your pet’s frames are in Downloads. Try a call to see it react.",
          "Las poses están en Descargas. Prueba una llamada para ver las reacciones.",
        )
      : t(
          "Only your crop was saved. Keep it in Downloads.",
          "Solo se guardó tu recorte. Déjalo en Descargas.",
        );
  }
}
function lookButtons() {
  const bar = $("looks");
  bar.replaceChildren();
  for (const i of choices()) {
    const b = button(
      null,
      () => (i === mine ? studio.show() : choose(i)),
      "option",
      bar,
    );
    b.dataset.index = i;
    b.setAttribute("aria-label", lookName(i));
    b.title = lookName(i);
    b.append(art(i));
  }
  if (index === mine) {
    button(t("Change", "Cambiar"), studio.show, "fileAction", bar);
    button(t("Save PNG", "Guardar PNG"), download, "fileAction", bar);
    button(
      t("Remove", "Quitar"),
      () => {
        personal = null;
        choose(lastOriginal);
        $("originals").focus();
      },
      "fileAction",
      bar,
    );
  }
  paint();
}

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
    button(
      null,
      action,
      "disc " + color + " " + name + (x === 50 ? " mid" : ""),
    ),
    x === 50 ? 78.9 : 73.5,
    x,
  );
  b.innerHTML = icon(name);
  b.setAttribute("aria-label", text);
  b.title = text;
  return b;
}
let reaction;
function animate(el) {
  reaction?.close();
  reaction = WearMotion.mount(
    el,
    index,
    rigs[portraits[index]],
    index === mine ? personal?.sheet : null,
    reduce,
  );
  return el;
}
function mascot(y, width) {
  const el = label("", y, "friend");
  el.style.width = width + "%";
  el.append(art());
  el.setAttribute("aria-hidden", "true");
  return animate(el);
}
function stopTimers() {
  reaction?.close();
  reaction = null;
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
  $("shortcuts").hidden = page !== home;
  $("try").hidden = page === home;
  $("try").innerHTML = icon(symbol);
  if (symbol === "stop" || symbol === "play")
    $("try").firstElementChild.classList.add("solid");
  element("span", "", next, $("try"));
  if (focused) face.focus({ preventScroll: true });
}
function around(name, title, action, x, y, css = "") {
  const el = disc(name, title, action, x, css);
  el.style.top = y + "%";
  return el;
}
function clock() {
  return new Date().toLocaleTimeString(language === "es" ? "es-CO" : "en-US", {
    hour: "numeric",
    minute: "2-digit",
    hour12: false,
  });
}
function scene(title, action, x, y, css, i = index) {
  const el = place(button(null, action, css), y, x);
  el.append(art(i));
  el.setAttribute("aria-label", title);
  return el;
}
function home() {
  state.started = null;
  const looks = t("Choose a look", "Elige un aspecto");
  begin(
    home,
    homeLabel(),
    t(
      "Silent demo. No mic or sign-in.",
      "Demo sin sonido. No pide micrófono ni cuenta.",
    ),
    looks,
    picker,
  );
  const hero = scene(
    t("Read sample chat", "Leer chat de ejemplo"),
    chat,
    50,
    66.9,
    "hero",
  );
  if (index >= firstDot) {
    const [top, size] = [
      [79, 348],
      [62, 390],
      [75, 326],
      [87, 330],
      [78, 306],
      [38, 406],
      [82, 294],
    ][index - firstDot];
    hero.style.top = (top + size / 2) / 3.96 + "%";
    hero.style.width = hero.style.height = size / 3.96 + "%";
  }
  animate(hero);
  let first = null;
  hero.onpointerdown = (e) => {
    first = [e.clientX, e.clientY];
    hero.setPointerCapture(e.pointerId);
  };
  hero.onpointercancel = () => {
    first = null;
  };
  hero.onpointerup = (e) => {
    if (!first) return;
    const dx = e.clientX - first[0],
      dy = e.clientY - first[1];
    first = null;
    if (Math.abs(dx) > 36 && Math.abs(dx) > Math.abs(dy)) {
      hero.onclick = null;
      step(dx < 0 ? 1 : -1);
    } else if (dy < -38) {
      hero.onclick = null;
      picker();
    }
  };
  place(button(clock(), picker, "clock"), 13.4).setAttribute(
    "aria-label",
    looks,
  );
  around("gear", t("Settings", "Ajustes"), menu, 20.8, 24.3, "corner");
  around(
    "phone",
    t("Call options", "Opciones de llamada"),
    call,
    79.2,
    24.3,
    "corner",
  );
  around("chat", t("Messages", "Mensajes"), chat, 22.5, 76.2, "glass");
  around(
    "mic",
    t("Record a voice note", "Grabar una nota de voz"),
    record,
    77.5,
    76.2,
    "glass",
  );
}
function picker() {
  begin(
    picker,
    t("Choose a look", "Elige un aspecto"),
    t("Tap a face to use it.", "Toca una cara para usarla."),
    homeLabel(),
    home,
    "back",
  );
  const list = choices();
  label(
    index === mine
      ? lookName(index)
      : remote(index)
        ? "Dots"
        : t("Your dot", "Tu dot"),
    11,
    "meta",
  );
  list.forEach((i, n) => {
    const x =
      list.length === 1 || (list.length === 6 && n === 5)
        ? 50
        : [36.4, 63.6, 23.2, 50, 76.8, 36.4, 63.6][n];
    const y = list.length === 1 ? 53 : n < 2 ? 29.2 : n < 5 ? 54.8 : 80.4;
    const el = scene(lookName(i), () => choose(i), x, y, "pick", i);
    if (list.length === 1) el.style.width = "58%";
    el.setAttribute("aria-pressed", String(i === index));
  });
}
function routes() {
  begin(
    routes,
    t("Open chat", "Abrir chat"),
    t(
      "The two conversations have separate histories.",
      "Los chats tienen historiales separados.",
    ),
    back(),
    chat,
    "back",
  );
  label(t("Open chat", "Abrir chat"), 14, "meta");
  const route = (mac, title, detail, y) => {
    const b = place(
      button(
        "",
        () => {
          desktop = mac;
          chat();
        },
        "route" + (mac === desktop ? " blue" : ""),
      ),
      y,
    );
    b.innerHTML = icon(mac ? "keyboard" : "mic");
    const lines = element("span", "", null, b);
    element("strong", "", title, lines);
    element("small", "", detail, lines);
    if (mac === desktop) b.insertAdjacentHTML("beforeend", icon("save"));
  };
  route(false, t("Watch", "Reloj"), t("No Mac", "Sin la Mac"), 35);
  route(true, "ChatGPT", t("Via Mac", "Con la Mac"), 61.5);
  label(t("Separate chats", "Chats separados"), 81, "tiny");
}
function chat() {
  begin(
    chat,
    t("Sample chat", "Chat de ejemplo"),
    t(
      "Tap the reply to read along.",
      "Toca la respuesta para seguir la lectura.",
    ),
    t("Read reply", "Leer respuesta"),
    () => reader({ text: reply, sample: true }, false),
    "sound",
  );
  const clockButton = place(
    button(clock(), routes, "clock route-switch"),
    14,
    45,
  );
  clockButton.setAttribute("aria-label", t("Switch chats", "Cambiar de chat"));
  around(
    "phone",
    t("Call options", "Opciones de llamada"),
    call,
    76,
    16,
    "tiny-phone",
  );
  const row = place(element("div", "bubbles"), 45.5);
  const ask = desktop
    ? t("Do we have a plan?", "¿Qué hacemos hoy?")
    : t("When is coffee?", "¿A qué hora es el café?");
  const reply = desktop
    ? t("Coffee in Bogotá. See you at five!", "Café en Bogotá. ¡A las cinco!")
    : t("At five. See you there!", "A las cinco. ¡Nos vemos!");
  button(
    ask,
    () => reader({ text: ask, sample: true }, false),
    "bubble mine",
    row,
  );
  button(
    reply,
    () => reader({ text: reply, sample: true }, false),
    "bubble",
    row,
  );
  around("keyboard", editLabel(), edit, 25, 78.2, "round");
  scene(homeLabel(), home, 50, 81, "mini");
  around("mic", noteLabel(), record, 75, 78.2, "round");
}
function menu() {
  const title = t("Settings", "Ajustes");
  begin(
    menu,
    title,
    t("Swipe up to see more.", "Desliza hacia arriba para ver más."),
    homeLabel(),
    home,
    "back",
  );
  const list = place(element("div", "scroll"), 50);
  element("div", "text", title, list);
  const add = (en, es, fn) => button(t(en, es), fn, "pill", list);
  add("Connections", "Conexiones", () => showGuide(true));
  add("Notes & inbox", "Notas y bandeja", inbox);
  add("Sound & alerts", "Sonido y avisos", sound);
  add("Choose a look", "Aspecto de tu dot", picker);
  add("Write a note", "Escribir una nota", edit);
  add("Record locally", "Grabar aquí", () => record(true));
  button(homeLabel(), home, "pill", list);
}
function sound() {
  begin(
    sound,
    t("Sound", "Sonido"),
    t("Volume preview only. No audio.", "Volumen simulado. Sin sonido."),
    back(),
    menu,
    "back",
  );
  label(t("Call volume", "Volumen"), 23, "meta");
  const meter = label(volume + " / 15", 41);
  const adjust = (n) => {
    volume = Math.min(15, Math.max(1, volume + n));
    meter.textContent = volume + " / 15";
  };
  around("minus", t("Quieter", "Bajar"), () => adjust(-1), 32, 64);
  around("plus", t("Louder", "Subir"), () => adjust(1), 68, 64);
  pill(back(), menu, 84, "short");
}
function call() {
  muted = false;
  const start = t("Try a call", "Probar una llamada");
  begin(
    call,
    t("Call options", "Opciones de llamada"),
    t(
      "Simulated call. Live calls need a Mac.",
      "Simulación. Para llamar necesitas una Mac.",
    ),
    start,
    () => live(false),
    "phone",
  );
  label("Dot", 11.5, "meta");
  mascot(36, 40);
  label(t("Call via Mac", "Llamar vía Mac"), 61, "meta ready");
  around("chat", t("Messages", "Mensajes"), chat, 35.5, 79.4);
  around("phone", start, () => live(false), 64.5, 79.4, "green");
}
function live(adjusting = false) {
  const hang = t("Hang up", "Colgar");
  begin(
    () => live(adjusting),
    t("Simulated call", "Llamada simulada"),
    t(
      "Silent demo. Green is your voice. Purple is your dot.",
      "Demo sin sonido. Verde cuando hablas tú. Morado cuando habla tu dot.",
    ),
    hang,
    ended,
    "hang",
  );
  const clockLabel = label("0:00", 13, "meta ready");
  clockLabel.style.left = "35%";
  const hour = label(clock(), 13, "meta");
  hour.style.left = "65%";
  const dot = mascot(37.2, 37.2);
  const status = label("", 60, "meta");
  const low = t("Lower volume", "Bajar volumen"),
    high = t("Raise volume", "Subir volumen");
  if (adjusting) {
    dot.hidden = status.hidden = true;
    const level = label(volume + " / 15", 31, "meta");
    const shift = (delta) => {
      volume = Math.min(15, Math.max(1, volume + delta));
      level.textContent = volume + " / 15";
    };
    around("minus", low, () => shift(-1), 33, 51);
    around("plus", high, () => shift(1), 67, 51);
  }
  const mic = around(
    muted ? "mute" : "mic",
    muted ? t("Unmute", "Activar voz") : t("Mute", "Silenciar"),
    () => {
      muted = !muted;
      live(adjusting);
    },
    25,
    77.6,
    muted ? "lit" : "",
  );
  mic.setAttribute("aria-pressed", String(muted));
  around(
    "sound",
    adjusting ? back() : t("Call volume", "Volumen de la llamada"),
    () => live(!adjusting),
    50,
    81.3,
    adjusting ? "lit" : "",
  );
  around("hang", hang, ended, 75, 77.6, "hangup");
  const lastAction = performance.now();
  if (state.started == null) state.started = lastAction;
  const tick = () => {
    const elapsed = Math.floor((performance.now() - state.started) / 1000);
    clockLabel.textContent = pad(Math.max(0, elapsed - 1));
    const speak = elapsed > 0 && (elapsed - 1) % 6 >= 3;
    if (!adjusting)
      reaction.show(
        elapsed === 0 ? "wait" : speak ? "talk" : muted ? "idle" : "listen",
      );
    status.style.color =
      elapsed === 0 || (!speak && muted) ? "" : speak ? "#c8adff" : "#63edba";
    status.textContent =
      elapsed === 0
        ? t("Connecting…", "Conectando…")
        : speak
          ? t("Speaking", "Hablando")
          : muted
            ? t("Mic muted", "Micrófono apagado")
            : t("Listening", "Escuchando");
    // Leave room to compare characters. Hang up after 90 seconds without interaction.
    if (performance.now() - lastAction >= 90000) ended();
  };
  tick();
  state.interval = setInterval(tick, 300);
}
function ended() {
  state.started = null;
  begin(
    ended,
    t("Call ended", "Llamada terminada"),
    t(
      "Demo complete. No call was placed.",
      "Fin de la demo. No se hizo ninguna llamada.",
    ),
    homeLabel(),
    home,
    "back",
  );
  mascot(34, 42);
  label(t("Call ended", "Llamada terminada"), 60, "meta");
  around("back", homeLabel(), home, 50, 79);
}

const pad = (n) => Math.floor(n / 60) + ":" + String(n % 60).padStart(2, "0");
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
        Math.pow(Math.abs(Math.sin(k * 0.38)), 1.25) *
          (47 + 30 * Math.abs(Math.sin(k * 0.8))) +
        "%";
      bar.classList.toggle("lit", !motion && i < progress * 32);
    });
  };
}
function timeline(ms, update, done) {
  const from = performance.now();
  update(0);
  state.interval = setInterval(
    () => update(Math.min(1, (performance.now() - from) / ms)),
    85,
  );
  state.timer = setTimeout(done, ms);
}
function record(local = false) {
  local = local === true;
  hear = false;
  const started = performance.now();
  const finish = () => {
    state.seconds = Math.min(
      4,
      Math.max(1, Math.ceil((performance.now() - started) / 1000)),
    );
    playView(null, false, local);
  };
  begin(
    () => record(local),
    t("Simulated recording", "Grabación simulada"),
    t("Tap stop or wait four seconds.", "Toca parar o espera cuatro segundos."),
    t("Stop recording", "Parar grabación"),
    finish,
    "stop",
  );
  const progress = place(element("div", "progress"), 50);
  progress.innerHTML =
    '<svg viewBox="0 0 100 100" aria-hidden="true"><circle pathLength="100" cx="50" cy="50" r="48.5"/></svg>';
  const circle = progress.querySelector("circle");
  const timer = label("0:00", 9.8, "meta ready");
  const dot = mascot(27, 30);
  reaction.show("listen");
  label(t("Recording", "Grabando"), 49.5, "meta");
  const draw = wave(60.5, 51);
  around("cancel", discard(), home, 25, 77);
  label("20 s", 81, "small");
  around("stop", stopLabel(), finish, 75, 77, "blue");
  timeline(
    4000,
    (p) => {
      timer.textContent = pad(Math.floor(p * 4));
      circle.style.strokeDasharray = p * 20 + " 100";
      draw(p, true);
    },
    finish,
  );
}
function playView(item, playing, local = false) {
  const seconds = item ? item.seconds : state.seconds;
  const next = item ? inbox : local ? () => save({ seconds }) : sent;
  const toggle = () => playView(item, !playing, local);
  const send = t("Preview send", "Simular envío");
  begin(
    () => playView(item, false, local),
    noteLabel(),
    playing
      ? t("Silent playback preview.", "Vista previa sin sonido.")
      : item
        ? t("Replay or delete your sample.", "Reproduce o elimina el ejemplo.")
        : local
          ? t(
              "Tap ✓ to save in this tab.",
              "Toca ✓ para guardar en esta pestaña.",
            )
          : t(
              "Tap ↑ to simulate sending. Nothing leaves this tab.",
              "Toca ↑ para simular el envío. Todo queda aquí.",
            ),
    item ? inboxLabel() : local ? saveLabel() : send,
    next,
    item ? "inbox" : local ? "save" : "up",
  );
  label(pad(seconds), 9.7, "meta");
  mascot(23, 19);
  if (playing) reaction.show("talk");
  if (!item && !local && !playing) {
    const title = t("Hear reply", "Oír respuesta");
    const opt = place(
      button(
        null,
        () => {
          hear = !hear;
          opt.setAttribute("aria-pressed", String(hear));
        },
        "hear",
      ),
      44.8,
    );
    opt.innerHTML = icon("sound");
    element("span", "", title, opt);
    element("i", "", null, opt);
    opt.setAttribute("aria-pressed", String(hear));
  } else label(playing ? t("Playing", "Escuchando") : noteLabel(), 43, "meta");
  const draw = wave(61, 50);
  draw();
  around(
    item ? "back" : "cancel",
    item ? back() : discard(),
    item ? inbox : home,
    25,
    77,
  );
  around(
    playing ? "stop" : "play",
    playing ? stopLabel() : t("Preview waveform", "Ver la onda"),
    toggle,
    50,
    81,
    playing ? "red" : "",
  );
  around(
    item ? "delete" : local ? "save" : "up",
    item ? deleteLabel() : local ? saveLabel() : send,
    item ? () => confirmDelete(item) : next,
    75,
    77,
    item ? "" : local ? "lime" : "blue",
  );
  if (playing)
    timeline(seconds * 1000, draw, () => playView(item, false, local));
}
function sent() {
  const reply = () => reader(null, hear);
  begin(
    sent,
    noteLabel(),
    t("A sample reply is on its way.", "Preparando una respuesta de ejemplo."),
    t("See reply", "Ver respuesta"),
    reply,
    "chat",
  );
  const status = label(t("Sending…", "Enviando…"), 21, "meta");
  mascot(46, 36);
  reaction.show("wait");
  around("chat", t("See reply", "Ver respuesta"), reply, 50, 76, "blue");
  timeline(
    1700,
    (p) => {
      if (p > 0.46) status.textContent = t("Sent", "Enviado");
    },
    reply,
  );
}

function edit() {
  const saveDraft = () => {
    const text = field.value.trim();
    if (!text) {
      field.focus();
      $("hint").textContent = t(
        "Type something first.",
        "Escribe algo primero.",
      );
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
  field.value =
    state.draft ??
    t("Pick up coffee on the way home.", "Comprar café de regreso a casa.");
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
    t(
      "Only in this tab. Refresh to clear.",
      "Solo en esta pestaña. Recarga para borrar.",
    ),
    t("Open inbox", "Abrir bandeja"),
    inbox,
    "inbox",
  );
  mascot(29.5, 32);
  label(t("Saved here", "Guardado"), 51.9, "success");
  disc("back", homeLabel(), home, 31);
  disc(
    "inbox",
    t("Open saved note", "Abrir nota guardada"),
    () => detail(item),
    69,
    "lime",
  );
}
function detail(item) {
  if (item.seconds) playView(item, false);
  else reader(item, false);
}
function sample() {
  reader(null, false);
}
function reader(item, playing) {
  const savedItem = item && !item.sample;
  const menuTitle = savedItem
    ? t("My note", "Mi nota")
    : t("Sample", "Ejemplo");
  const toggle = () => reader(item, !playing);
  const read = t("Preview read-aloud", "Probar lectura");
  const hint = playing
    ? t("Words light up. Audio is off here.", "El texto se ilumina sin sonido.")
    : t(
        "Tap the speaker to follow the words.",
        "Toca el altavoz para seguir el texto.",
      );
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
    t("Reading language", "Idioma de lectura") +
      " · " +
      ["Auto", "ES", "EN"][state.voice],
  );
  if (playing) {
    const avatar = mascot(13, 13.5);
    avatar.style.left = "31%";
    avatar.classList.add("narrator");
    title.classList.add("narrating");
    reaction.show("talk");
  }
  const body = label("", 41.7, "body");
  const parts = item
    ? [item.text]
    : ["Meet me in Bogotá. ", "Nos vemos a las cinco."];
  const spans = parts.map((p) => element("span", "", p, body));
  disc("back", back(), savedItem ? inbox : chat, 22.5);
  disc(
    playing ? "stop" : "sound",
    playing ? stopLabel() : read,
    toggle,
    50,
    playing ? "red" : "lime",
  );
  disc(
    savedItem ? "delete" : "keyboard",
    savedItem ? deleteLabel() : editLabel(),
    savedItem ? () => confirmDelete(item) : edit,
    77.5,
  );
  if (playing)
    timeline(
      1750 * parts.length,
      (p) => {
        const active = Math.min(spans.length - 1, Math.floor(p * spans.length));
        spans.forEach((span, i) =>
          span.classList.toggle("selected", i === active),
        );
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
    element(
      "div",
      "tiny",
      t("Your notes will appear here.", "Aquí aparecerán tus notas."),
      list,
    );
  for (const item of state.items) {
    const b = button("", () => detail(item), "pill", list);
    element(
      "span",
      "",
      item.seconds ? noteLabel() + " · " + pad(item.seconds) : item.text,
      b,
    );
  }
  button(sampleLabel(), sample, "pill", list);
  button(homeLabel(), home, "pill short", list);
}
function installPrompt(mode, languageChoice) {
  const repoUrl = repo + "/tree/v" + version;
  const options = {
    picture: t(
      "Only update the picture on my existing watch. Keep my accounts, connections, name and voice settings as they are.",
      "Cambia solo la imagen en mi reloj. Conserva las cuentas, conexiones, nombre y ajustes de voz.",
    ),
    watch: t(
      "Prioritize messaging without a Mac. Include private voice notes if supported.",
      "Prioriza los mensajes sin Mac. Incluye notas de voz privadas si son compatibles.",
    ),
    both: t(
      "I want watch-only messages and voice notes, plus recent chat and live calls through my Mac.",
      "Quiero mensajes y audios sin Mac, además del chat reciente y llamadas desde mi Mac.",
    ),
    calls: t(
      "I want recent chat and live calls through my Mac. Skip Sites.",
      "Quiero el chat reciente y llamadas con mi Mac. No uses Sites.",
    ),
    mac: t(
      "Use only the optional Chrome bridge on my Mac for recent chat. Ask before adding calls.",
      "Usa solo el puente de Chrome en mi Mac para el chat reciente. Pregunta antes de añadir llamadas.",
    ),
    local: t(
      "Install only the offline app and compatible face. Don't connect any accounts.",
      "Instala solo la app sin conexión y la esfera compatible. No conectes ninguna cuenta.",
    ),
  };
  const selection = currentPet
    ? "--avatar -"
    : index === mine
      ? "--avatar " + personal.name
      : "--look " + portraits[index];
  const start =
    "python3 setup.py start " + selection + " --language " + languageChoice;
  const update = "python3 setup.py personalize " + selection;
  return [
    t(
      "Help me set up WearDots on my own Wear OS watch from " + repoUrl + ".",
      "Ayúdame a configurar WearDots en mi reloj Wear OS desde " +
        repoUrl +
        ".",
    ),
    t(
      "Use the tagged release, read SETUP.md and AGENTS.md, and start with python3 setup.py doctor --json.",
      "Usa esa versión, lee SETUP.md y AGENTS.md y empieza con python3 setup.py doctor --json.",
    ),
    options[mode],
    currentPet
      ? t(
          "Use my current pet. If available, resolve the active ChatGPT Work pet using its official pets tools and use its permitted sprite export. Otherwise offer local IDs from `python3 setup.py pets`. Ask if ambiguous. Use --pet ID for a local pet or pipe only the selected sheet into --avatar -. Keep any download link private. Do not change my active pet.",
          "Usa mi mascota actual. Si puedes, busca la mascota activa de ChatGPT Work con sus herramientas oficiales y usa su hoja exportada si está permitido. Si no, ofrece los ID locales de `python3 setup.py pets`. Si hay dudas, pregúntame. Usa --pet ID para una mascota local o envía solo su hoja a --avatar - por entrada estándar. Mantén privado el enlace. No cambies mi mascota activa.",
        )
      : index === mine
        ? t(
            (personal.sheet
              ? "Use the pet frames in "
              : "Use only my saved crop ") +
              personal.name +
              " from Downloads. Ask for its location if needed. Never upload my picture.",
            (personal.sheet
              ? "Usa las poses de mi mascota de "
              : "Usa solo mi recorte ") +
              personal.name +
              " de Descargas. Pregunta su ubicación si hace falta. No subas mi foto.",
          )
        : t(
            "Use " +
              lookName(index) +
              "." +
              (remote(index)
                ? " Download the six verified portraits from OpenAI’s public image host for this watch."
                : ""),
            "Usa " +
              lookName(index) +
              "." +
              (remote(index)
                ? " Descarga los seis retratos verificados del servidor público de OpenAI para este reloj."
                : ""),
          ),
    mode === "picture"
      ? t(
          "If needed, update the signed app in place with `python3 setup.py install`. Run `" +
            update +
            "` for my watch. I’ll confirm on the watch. Verify that it saved.",
          "Si hace falta, actualiza la app firmada sin desinstalarla con `python3 setup.py install`. Ejecuta `" +
            update +
            "` en mi reloj. Yo confirmo en el reloj. Verifica que se guardó.",
        )
      : t(
          "Run `" +
            start +
            "` or adapt it to my computer. " +
            (index >= firstDot || currentPet
              ? "If it keeps an existing profile, use `" +
                update +
                "` to update only the picture. "
              : "") +
            "Leave confirmation to me on the watch. Verify the result.",
          "Ejecuta `" +
            start +
            "` o adáptalo a mi equipo. " +
            (index >= firstDot || currentPet
              ? "Si conserva el perfil actual, usa `" +
                update +
                "` para cambiar solo la imagen. "
              : "") +
            "Yo confirmo en el reloj. Verifica el resultado.",
        ),
    mode === "local" || mode === "picture"
      ? t(
          "Keep pairing codes in my own terminal.",
          "Deja el código de enlace en mi terminal.",
        )
      : t(
          "Keep secrets out of chat. Check with me before creating a private Site, changing audio settings or sending anything.",
          "No pidas secretos por chat. Consulta antes de crear un sitio privado, cambiar el audio o enviar algo.",
        ),
  ].join(" ");
}
let mode = "watch",
  dictation = "auto";
function showGuide(install) {
  const guide = $("guide"),
    box = $("instructions"),
    actions = $("guide-actions");
  if (!guide.open) guide.showModal();
  $("modalTitle").textContent = tr(install ? "install" : "included");
  box.replaceChildren();
  actions.replaceChildren();
  const link = (label, href, style = "more", parent = actions) => {
    const a = element("a", style, label, parent);
    a.href = href;
    return a;
  };
  const para = (en, es) => element("p", "", t(en, es), box);
  const path = guidePath(language === "es" ? "README.es.md" : "SETUP.md");
  if (install) {
    const avatar = element("div", "custom", null, box);
    if (currentPet) {
      const paw = element("span", "petIcon", "", avatar);
      paw.append($("currentPet").querySelector("svg").cloneNode(true));
      element("strong", "", t("My current pet", "Mi mascota actual"), avatar);
      element(
        "small",
        "",
        t("Confirm on watch", "Confirma en el reloj"),
        avatar,
      );
    } else {
      avatar.append(art());
      element("strong", "", lookName(index), avatar);
      element(
        "small",
        "",
        index === mine && personal.sheet
          ? t("Animated pet", "Mascota animada")
          : t("Your watch look", "Diseño para el reloj"),
        avatar,
      );
    }
    if (currentPet)
      para(
        "Codex will check for your active ChatGPT Work pet or a local pet. You’ll pick if there’s more than one match.",
        "Codex buscará tu mascota activa de ChatGPT Work o una local. Si hay varias, tú eliges.",
      );
    else if (index === mine)
      para(
        "Keep " +
          personal.name +
          " in Downloads on the computer you use for setup. Only that filename goes into the prompt.",
        "Deja " +
          personal.name +
          " en Descargas del equipo que usarás. La instrucción solo incluye ese nombre.",
      );
    else if (remote(index))
      para(
        "The installer gets all six portraits from OpenAI’s image host once. Switch between them offline by holding your Dot.",
        "El instalador descarga los seis retratos de OpenAI una vez. Mantén pulsado tu dot para cambiarlos sin conexión.",
      );
    const fields = element("div", "fields", null, box);
    const select = (name, items, start) => {
      const label = element("label", "", name, fields);
      const menu = element("select", "", null, label);
      for (const [value, title] of Object.entries(items))
        element("option", "", title, menu).value = value;
      menu.value = start;
      return menu;
    };
    const canUpdate = index >= firstDot || currentPet;
    if (!canUpdate && mode === "picture") mode = "watch";
    const route = select(
      t("What do you want?", "¿Qué quieres usar?"),
      {
        watch: t("Watch messages & voice notes", "Mensajes y audios sin Mac"),
        both: t(
          "Messages + Mac chat & calls",
          "Mensajes, chat y llamadas con Mac",
        ),
        calls: t("Mac chat & calls", "Chat y llamadas con Mac"),
        mac: t("Mac chat only", "Solo chat con Mac"),
        local: t("Offline notes only", "Solo notas locales"),
        ...(canUpdate
          ? { picture: t("Just change my picture", "Solo cambiar mi imagen") }
          : {}),
      },
      mode,
    );
    const lang = select(
      t("Dictation", "Dictado"),
      { auto: "EN + ES", en: "English", es: "Español" },
      dictation,
    );
    const explain = para("", "");
    const details = element("details", "", null, box);
    element(
      "summary",
      "",
      t("Review the prompt", "Ver la instrucción"),
      details,
    );
    const prompt = element("textarea", "prompt", null, details);
    prompt.readOnly = true;
    prompt.setAttribute(
      "aria-label",
      t("Codex prompt", "Instrucción para Codex"),
    );
    const info = element(
      "p",
      "friction",
      t(
        "Copy this into Codex on the computer you’ll use to pair your watch.",
        "Pega la instrucción en Codex en el equipo que usarás para vincular el reloj.",
      ),
      box,
    );
    info.setAttribute("role", "status");
    const cta = button(
      "",
      async () => {
        try {
          await navigator.clipboard.writeText(prompt.value);
          cta.textContent = t("Copied ✓", "Copiado ✓");
          info.textContent = t(
            "Paste into Codex. Keep pairing codes and passwords on your devices.",
            "Pégala en Codex. No compartas códigos ni contraseñas en el chat.",
          );
        } catch {
          details.open = true;
          prompt.focus();
          prompt.select();
          prompt.setSelectionRange(0, prompt.value.length);
          info.textContent = t(
            "Copy the selected text into Codex.",
            "Copia el texto seleccionado y pégalo en Codex.",
          );
        }
      },
      "try",
      actions,
    );
    function refresh() {
      mode = route.value;
      dictation = lang.value;
      lang.parentElement.hidden = mode === "picture";
      fields.classList.toggle("single", mode === "picture");
      prompt.value = installPrompt(mode, dictation);
      explain.textContent = {
        picture: t(
          "Updates your installed WearDots. Your chat and voice settings stay the same.",
          "Actualiza WearDots en el reloj. Se conservan el chat y los ajustes de voz.",
        ),
        local: t(
          "No account needed. Works offline after installation.",
          "No necesitas cuenta. Puedes guardar notas sin conexión.",
        ),
        watch: t(
          "Needs your own dot and a private ChatGPT Site with plugin access. Your computer can be off after setup.",
          "Necesitas un dot y un sitio privado de ChatGPT con acceso a plugins. Después puedes apagar tu equipo.",
        ),
        calls: t(
          "Needs Chrome, an awake Mac on the same Wi-Fi and BlackHole 2ch. Calls temporarily switch the Mac microphone.",
          "Necesitas Chrome, una Mac activa en la misma red Wi-Fi y BlackHole 2ch. Al llamar se cambia temporalmente el micrófono de la Mac.",
        ),
        mac: t(
          "Your Mac must stay awake with one Chrome tab open on your dot.",
          "Mantén la Mac activa con una sola pestaña de Chrome abierta en tu dot.",
        ),
        both: t(
          "Watch messages use your private Site. ChatGPT history and calls need Chrome on a Mac on the same Wi-Fi. Calls temporarily switch the Mac microphone.",
          "Los mensajes usan tu sitio privado. Para ver el chat reciente y llamar necesitas Chrome y una Mac en la misma red Wi-Fi. Las llamadas cambian el micrófono de la Mac por un momento.",
        ),
      }[mode];
      cta.textContent = t("Copy prompt", "Copiar instrucción");
      info.textContent = t(
        "Paste this into Codex on the computer you’ll use to pair your watch.",
        "Pégala en Codex en el equipo que usarás para vincular el reloj.",
      );
    }
    route.onchange = lang.onchange = refresh;
    refresh();
    link(t("Manual setup", "Guía manual"), path);
  } else {
    para(
      "WearDots includes seven looks. Choose Dots to import six portraits from OpenAI, or add a picture or pet. You can keep 12 text or audio notes on your watch, dictate, and hear replies in English or Spanish with installed voices.",
      "WearDots incluye siete diseños. Elige Dots para importar seis retratos de OpenAI o añade tu foto o mascota. Puedes guardar 12 notas de texto o audio en el reloj, dictar y escuchar respuestas en español o inglés con las voces instaladas.",
    );
    para(
      "Your private ChatGPT Site can carry messages and voice notes up to 20 seconds to your dot. This requires access to Sites, a private plugin and a subscription in your dot.",
      "Tu sitio privado de ChatGPT puede enviar mensajes y audios de hasta 20 segundos a tu dot. Necesitas acceso a Sites, un plugin privado y la suscripción de tu dot.",
    );
    para(
      "Watch messages have their own history. To see recent messages from your ChatGPT conversation or make live calls, add the optional Mac bridge. It needs Chrome on the same Wi-Fi. Calls use BlackHole 2ch and temporarily switch the Mac input.",
      "Los mensajes del reloj tienen su propio historial. Para ver el chat reciente de ChatGPT o llamar, añade el puente para Mac. Necesitas Chrome y la misma red Wi-Fi. Las llamadas usan BlackHole 2ch y cambian el micrófono de la Mac mientras hablas.",
    );
    link(t("Setup guide", "Guía de instalación"), path, "try");
    link(
      t("APKs and checksums", "APK y verificación"),
      packaged ? "SHA256SUMS" : repo + "/releases/tag/v" + version,
    );
  }
  $("flip").textContent = tr(install ? "included" : "install");
  $("flip").onclick = () => showGuide(!install);
  guide.scrollTop = 0;
}
function localize() {
  document.documentElement.lang = language;
  for (const el of document.querySelectorAll("[data-t]"))
    el.textContent = tr(el.dataset.t);
  for (const id of ["en", "es"])
    $(id).setAttribute("aria-pressed", String(id === language));
  $("close").setAttribute("aria-label", tr("close"));
  $("collections").setAttribute(
    "aria-label",
    t("Portrait sets", "Colecciones"),
  );
  $("dots").title = t(
    "Load six public portraits from OpenAI’s image host",
    "Cargar seis retratos públicos desde el servidor de OpenAI",
  );
  studio.localize();
  lookButtons();
  $("looks").setAttribute("aria-label", t("Choose a look", "Elige un aspecto"));
  for (const [id, symbol, label] of [
    ["chat", "chat", t("Chat", "Chat")],
    ["mic", "mic", noteLabel()],
    ["call", "phone", t("Call", "Llamada")],
  ]) {
    $(id).innerHTML = icon(symbol);
    element("span", "", label, $(id));
  }
  if (packaged) {
    $("source").href = guidePath(
      language === "es" ? "README.es.md" : "README.md",
    );
    $("kit").href = "Guide.txt";
    $("kit").querySelector("span").textContent = t(
      "Quick guide",
      "Guía rápida",
    );
  }
  document.title = t(
    "Dots on Wear OS · WearDots",
    "Dots en Wear OS · WearDots",
  );
  home();
}
function reset() {
  Object.assign(state, { draft: null, voice: 0, items: [], started: null });
  hear = muted = desktop = false;
  volume = 4;
  home();
}
for (const id of ["en", "es"])
  $(id).onclick = () => {
    language = id;
    updateLink();
    localize();
  };
$("chat").onclick = chat;
$("mic").onclick = () => record();
$("call").onclick = call;
$("reset").onclick = reset;
$("try").onclick = () => state.action();
$("close").onclick = () => $("guide").close();
$("install").onclick = () => {
  currentPet = false;
  showGuide(true);
};
$("features").onclick = () => showGuide(false);
document.addEventListener("keydown", (e) => {
  if ($("guide").open || $("studio").open) return;
  if (e.key === "Escape") {
    state.draft = null;
    home();
  }
  if (
    state.page === home &&
    (e.key === "ArrowRight" || e.key === "ArrowLeft")
  ) {
    e.preventDefault();
    const focus = $("looks").contains(document.activeElement);
    step(e.key === "ArrowRight" ? 1 : -1);
    if (focus) $("looks").querySelector('[aria-pressed="true"]')?.focus();
  }
});
const studio = setupStudio({
  $,
  t,
  onPicture(file) {
    personal = file;
    unavailable = false;
    download();
    if (index === mine) lookButtons();
    choose(mine);
    if (matchMedia("(max-width: 900px)").matches)
      face.scrollIntoView({ block: "center" });
  },
  onPet() {
    currentPet = true;
    showGuide(true);
  },
});
$("originals").onclick = () => {
  unavailable = false;
  choose(lastOriginal);
};
$("dots").onclick = () => {
  unavailable = false;
  choose(lastDot);
};
$("own").onclick = () => {
  if (personal && index !== mine) choose(mine);
  else studio.show();
};
localize();
if (deepLink === "mine") studio.show();
else if (params.get("demo") === "call") {
  live(false);
  if (matchMedia("(max-width: 900px)").matches)
    face.scrollIntoView({ block: "center" });
}
