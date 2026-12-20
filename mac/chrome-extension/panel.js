"use strict";
const language = chrome.i18n.getUILanguage().startsWith("es") ? "es" : "en";
const t = (en, es) => (language === "es" ? es : en);
const byId = (id) => document.getElementById(id);
document.documentElement.lang = language;
const message = {
  tab: t(
    "Open the exact Dot conversation in this tab first.",
    "Primero abre la conversación de tu dot en esta pestaña.",
  ),
  bound: t(
    "Another dot is already selected. Pause the bridge and reset pairing to switch.",
    "Ya elegiste otro dot. Pausa el puente y vuelve a vincular para cambiar.",
  ),
  call: t("Hang up first.", "Primero termina la llamada."),
  unavailable: t(
    "Finish Mac setup and retry.",
    "Termina de configurar la Mac e inténtalo de nuevo.",
  ),
};
async function command(op) {
  byId("choose").disabled = byId("pause").disabled = true;
  try {
    const answer = await chrome.runtime.sendMessage({ op });
    if (answer.error) {
      byId("status").textContent = message[answer.error] || message.unavailable;
      return;
    }
    const linked = !!answer.linked;
    byId("heading").textContent = linked
      ? t("One dot selected", "Un dot elegido")
      : t("Choose this dot?", "¿Elegir este dot?");
    byId("copy").textContent = linked
      ? t(
          "Leave one copy of this conversation open. Pausing stops the Mac connection.",
          "Deja abierta una sola pestaña con el chat. Pausar detiene la conexión con la Mac.",
        )
      : t(
          "Only this conversation will be used for watch messages, recent history and optional calls. The Mac must stay awake.",
          "Solo se usará este chat para mensajes, historial reciente y llamadas opcionales. La Mac debe estar activa.",
        );
    byId("status").textContent = linked
      ? chrome.i18n.getMessage("bridge_" + (answer.state || "loading")) ||
        message.unavailable
      : answer.paused
        ? t("Mac paused.", "Mac en pausa.")
        : "";
    byId("choose").hidden = linked;
    byId("pause").hidden = !linked;
    byId("choose").textContent = t("Use this dot", "Usar este dot");
    byId("pause").textContent = t("Pause Mac bridge", "Pausar el puente");
    if (op === "bind") setTimeout(() => command("status"), 1500);
  } catch {
    byId("status").textContent = message.unavailable;
  } finally {
    byId("choose").disabled = byId("pause").disabled = false;
  }
}
byId("choose").onclick = () => command("bind");
byId("pause").onclick = () => command("pause");
command("status");
