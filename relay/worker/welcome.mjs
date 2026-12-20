// A private, read-only connection page. No user content, tokens, contact names or chat history.
export function welcome(es, configured, active, speech) {
  const t = (a, b) => es ? b : a;
  const prompt = t(
    "Connect WearDots to my watch. Subscribe to wrist.message. For each message, reply in my language with reply_to_watch using the same request_id. For voice notes, use read_watch_audio only for that message if available. Ask if the recording is unclear. Confirm with me before taking any outside action. Check watch_status and tell me when you're connected.",
    "Conecta WearDots a mi reloj y suscríbete a wrist.message. Contesta cada mensaje en mi idioma con reply_to_watch y el mismo request_id. Para una nota de voz, usa read_watch_audio solo para ese mensaje si está disponible. Si no se entiende, pregúntame. Pide mi confirmación antes de hacer algo fuera del chat. Consulta watch_status y avísame cuando estés conectado.");
  const nonce = crypto.randomUUID().replaceAll("-", "");
  const headline = !configured ? t("Finish private setup", "Completa la configuración")
    : active ? t("Your dot is listening for messages", "Tu dot ya recibe mensajes")
    : t("Connect your dot", "Conecta tu dot");
  const detail = !configured ? t("Set both secrets in Sites and deploy privately. Keep this Site restricted to its owner.",
      "Configura los dos secretos en Sites y publica en privado. Solo el propietario debe tener acceso.")
    : active ? t("Run the WearDots link step on your computer. Check this Site’s address on the watch, tap Confirm and send a short test message. Already paired? Just open chat.",
        "Ejecuta el paso de vinculación en tu equipo. Revisa la dirección de este sitio en el reloj, toca Confirmar y envía un mensaje corto de prueba. Si ya lo vinculaste, abre el chat.")
    : t("Connect this private plugin in ChatGPT. Send the text below to the dot you want on your watch. Review its permission request, then refresh this page.",
        "Conecta este plugin privado en ChatGPT. Envía este texto al dot que quieras en el reloj. Revisa la solicitud de permiso y actualiza esta página.");
  const html = `<!doctype html>
<html lang="${es ? 'es' : 'en'}"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>WearDots · ${headline}</title>
<style nonce="${nonce}">
*{box-sizing:border-box}body{background:#0b0d11;color:#f3f4f6;font:16px/1.55 system-ui;margin:0}
main{max-width:37rem;margin:auto;padding:clamp(1.35rem,6vw,3.5rem) 1.5rem}
nav{display:flex;justify-content:space-between;align-items:center;margin-bottom:3rem}
b{display:flex;align-items:center;gap:.6em}i{display:block;background:#c6fa69;width:1.7rem;height:1.7rem;border-radius:50%;position:relative}
i:after{content:'';position:absolute;top:37%;left:29%;background:#101115;width:12%;height:27%;border-radius:50%;box-shadow:.5rem 0 #101115}
h1{font-size:clamp(2rem,8vw,3.3rem);letter-spacing:-.045em;line-height:1.08;margin:.4em 0}
p{color:#bfc2ca}a{color:inherit;text-underline-offset:.24em}small{color:#c6fa69}
blockquote{margin:1.35em 0 1.1em;padding:1.15em;border-radius:1.25em;background:#202226;overflow-wrap:anywhere}
button{cursor:pointer;background:#c6fa69;color:#101115;font:600 1rem system-ui;padding:.8em 1.2em;border:0;border-radius:4em;margin:0 1em 1em 0}
</style>
<main><nav><b><i></i>WearDots</b><a href="/?lang=${es?'en':'es'}">${es?'English':'Español'}</a></nav>
<small>${speech?t("Text + voice notes","Texto y notas de voz"):t("Text + dictation","Texto y dictado")}</small>
<h1>${headline}</h1><p>${detail}</p>
${configured && !active ? `<blockquote id="prompt">${prompt}</blockquote>
<button id="copy">${t("Copy message","Copiar mensaje")}</button>` : ""}
<a href="/?lang=${es?'es':'en'}">${t("Refresh status","Actualizar estado")}</a>
</main>
<script nonce="${nonce}">
document.getElementById('copy')?.addEventListener('click', async function(){
  const text=document.getElementById('prompt');
  try{await navigator.clipboard.writeText(text.textContent);this.textContent='${t("Copied","Copiado")}'}
  catch{const r=document.createRange();r.selectNodeContents(text);const s=window.getSelection();s.removeAllRanges();s.addRange(r);this.textContent='${t("Copy selected text","Copia el texto seleccionado")}'}
})
</script></html>`;
  return new Response(html, {headers: {
    "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store, private",
    "X-Content-Type-Options": "nosniff", "Referrer-Policy": "no-referrer",
    "Content-Security-Policy": `default-src 'none'; style-src 'nonce-${nonce}'; script-src 'nonce-${nonce}'; base-uri 'none'; form-action 'none'`
  }});
}
