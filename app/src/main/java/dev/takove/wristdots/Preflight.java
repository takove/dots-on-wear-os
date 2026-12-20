package dev.takove.wristdots;

import java.io.IOException;
import javax.net.ssl.SSLException;

/** Evidence for one read-only check. Never promote network readiness to a voice test. */
final class Preflight {
  static final int FRESH_MS = 20000;
  static final String UNKNOWN = Words.say("Not checked", "Sin comprobar");

  enum Wifi {
    NONE(Words.say("Join the same Wi-Fi as the Mac.", "Conecta el reloj al Wi-Fi del Mac.")),
    NOT_SEEN(Words.say("No active Wi-Fi.", "No se ve una red Wi-Fi activa.")),
    VISIBLE(
        Words.say(
            "Wi-Fi visible. Mac not checked.", "Red Wi-Fi visible. Acceso al Mac sin comprobar.")),
    AVAILABLE(Words.say("Watch on Wi-Fi.", "El reloj tiene Wi-Fi.")),
    LOST(Words.say("Network changed. Check again.", "La red cambió. Vuelve a comprobar.")),
    UNKNOWN(Words.say("Not checked", "Sin comprobar"));

    final String text;

    Wifi(String text) {
      this.text = text;
    }
  }

  enum Link {
    CHECKING(
        Words.say("Finding Mac…", "Buscando el Mac…"),
        Wifi.UNKNOWN,
        Words.say("Checking…", "Consultando…"),
        UNKNOWN),
    DEMO_WIFI(
        Words.say("Local test", "Prueba local"),
        Wifi.VISIBLE,
        Words.say("Not checked. Run the Mac check.", "Sin comprobar. Usa el comprobador del Mac."),
        UNKNOWN),
    DEMO_NONE(
        Words.say("Local test", "Prueba local"),
        Wifi.NOT_SEEN,
        Words.say("Not checked. Run the Mac check.", "Sin comprobar. Usa el comprobador del Mac."),
        UNKNOWN),
    DEMO_UNKNOWN(
        Words.say("Local test", "Prueba local"),
        Wifi.UNKNOWN,
        Words.say("Not checked. Run the Mac check.", "Sin comprobar. Usa el comprobador del Mac."),
        UNKNOWN),
    EXPIRED(
        Words.say("Check connection", "Revisa la conexión"),
        Wifi.UNKNOWN,
        Words.say("Result expired.", "Resultado vencido."),
        UNKNOWN),
    WIFI_MISSING(Words.say("Connect to Wi-Fi", "Conecta el Wi-Fi"), Wifi.NONE, UNKNOWN, UNKNOWN),
    WIFI_CHANGED(Words.say("Wi-Fi changed", "Cambió el Wi-Fi"), Wifi.LOST, UNKNOWN, UNKNOWN),
    SETUP(
        Words.say("Check pairing", "Revisa el emparejamiento"),
        Wifi.UNKNOWN,
        Words.say("Couldn’t start a secure check.", "No se pudo iniciar la consulta segura."),
        UNKNOWN),
    UNREACHABLE(
        Words.say("Mac not responding", "El Mac no responde"),
        Wifi.AVAILABLE,
        Words.say(
            "Check Wi-Fi, the Mac and the bridge.", "Revisa la misma red, el Mac y el puente."),
        UNKNOWN),
    TLS(
        Words.say("Check certificate", "Revisa el certificado"),
        Wifi.AVAILABLE,
        Words.say(
            "Couldn’t verify the secure connection.", "No se pudo verificar la conexión segura."),
        UNKNOWN),
    AUTH(
        Words.say("Check pairing", "Revisa el emparejamiento"),
        Wifi.AVAILABLE,
        Words.say("Mac rejected this watch.", "El Mac rechazó la credencial del reloj."),
        UNKNOWN),
    INVALID(
        Words.say("Check bridge", "Revisa el puente"),
        Wifi.AVAILABLE,
        Words.say("Unexpected reply. Check the bridge.", "Respuesta inesperada. Revisa el puente."),
        UNKNOWN),
    BUSY(
        Words.say("Mac busy", "El Mac está ocupado"),
        Wifi.AVAILABLE,
        Words.say("Connected. Another session is active.", "Conectado. Hay otra sesión."),
        UNKNOWN),
    TEST(
        Words.say("Local sound test", "Prueba de audio local"),
        Wifi.AVAILABLE,
        Words.say("Test mode.", "Está en modo de prueba."),
        UNKNOWN),
    CHROME(
        Words.say("Enable WearDots in Chrome", "Activa WearDots en Chrome"),
        Wifi.AVAILABLE,
        Words.say("Secure connection verified.", "Conexión segura verificada."),
        Words.say("Open your dot and enable the extension.", "Abre tu dot y activa la extensión.")),
    LEGACY(
        Words.say("Update bridge", "Actualiza el puente"),
        Wifi.AVAILABLE,
        Words.say("Secure connection verified.", "Conexión segura verificada."),
        Words.say(
            "The bridge cannot identify the selected action.",
            "Esta versión del Mac no identifica la operación elegida.")),
    CHAT_ONLY(
        Words.say("Mac · Chat only", "Mac · Solo chat"),
        Wifi.AVAILABLE,
        Words.say("Secure connection verified.", "Conexión segura verificada."),
        Words.say(
            "To call, enable calls in Mac setup.", "Para llamar, activa las llamadas en el Mac.")),
    INPUT_UPDATE(
        Words.say("Reload WearDots in Chrome", "Recarga WearDots en Chrome"),
        Wifi.AVAILABLE,
        Words.say("Secure connection verified.", "Conexión segura verificada."),
        Words.say(
            "Reload the extension to use your watch mic. Messaging still works.",
            "Recarga la extensión para usar el micrófono del reloj. Puedes seguir enviando"
                + " mensajes.")),
    UNPROVEN(
        Words.say("Check Call in Chrome", "Revisa Llamar en Chrome"),
        Wifi.AVAILABLE,
        Words.say("Secure connection verified.", "Conexión segura verificada."),
        Words.say(
            "Chrome replied. Waiting for the Call button.",
            "Chrome respondió. Falta una lectura reciente y clara de Llamar.")),
    BLOCKED(
        Words.say("Call unavailable", "Llamar no disponible"),
        Wifi.AVAILABLE,
        Words.say("Secure connection verified.", "Conexión segura verificada."),
        Words.say(
            "Call disabled. Check for Hang up in Chrome.",
            "Llamar está bloqueado. Revisa si ya aparece Colgar en Chrome.")),
    READY(
        Words.say("Ready to call", "Puedes solicitar la llamada"),
        Wifi.AVAILABLE,
        Words.say("Secure connection verified.", "Conexión segura verificada."),
        Words.say(
            "Found Call. Voice still needs testing.",
            "Se detectó Llamar. La conexión de voz sigue sin comprobarse."));
    final String summary, bridge, chrome;
    final Wifi wifi;

    Link(String summary, Wifi wifi, String bridge, String chrome) {
      this.summary = summary;
      this.wifi = wifi;
      this.bridge = bridge;
      this.chrome = chrome;
    }

    boolean verifiedBridge() {
      return this == READY
          || this == TEST
          || this == CHROME
          || this == BUSY
          || this == CHAT_ONLY
          || this == LEGACY
          || this == INPUT_UPDATE
          || this == UNPROVEN
          || this == BLOCKED;
    }
  }

  /** What the user could select on this screen. A fresh GET must still match at launch. */
  static final class Offer {
    static final String LOCAL = "test";
    final Link link;
    final String target;

    private Offer(Link link, String target) {
      this.link = link;
      this.target = target;
    }

    boolean canStart() {
      return target != null;
    }

    String button() {
      if (!canStart()) return Words.say("Retry", "Reintentar");
      return LOCAL.equals(target) ? Words.say("Test", "Probar") : Words.say("Call", "Llamar");
    }

    static Offer unavailable(Link reason) {
      return new Offer(reason, null);
    }

    static Offer read(Object state, Object test, Object target, Object reason) {
      Link link = parse(state, test, target, reason);
      if (link == Link.READY || link == Link.TEST) return new Offer(link, (String) target);
      return unavailable(link);
    }
  }

  static Link parse(Object state, Object test, Object target, Object reason) {
    if (!(test instanceof Boolean) || !(state instanceof String)) return Link.INVALID;
    if ("busy".equals(state) && target == null && reason == null) return Link.BUSY;
    if ("ready".equals(state) && reason == null) {
      if (target == null) return Link.LEGACY;
      if ((Boolean) test) return Offer.LOCAL.equals(target) ? Link.TEST : Link.INVALID;
      if (target instanceof String && ((String) target).matches("[0-9a-f]{64}")) return Link.READY;
    }
    if ("chrome".equals(state) && !(Boolean) test && target == null) {
      if (reason == null) return Link.CHROME;
      if ("audio_off".equals(reason)) return Link.CHAT_ONLY;
      if ("unknown".equals(reason)) return Link.UNPROVEN;
      if ("blocked".equals(reason)) return Link.BLOCKED;
      if ("input_update".equals(reason)) return Link.INPUT_UPDATE;
    }
    return Link.INVALID;
  }

  static Link failure(Exception error, boolean sameWifi) {
    if (!sameWifi) return Link.WIFI_CHANGED;
    if (error instanceof SSLException) return Link.TLS;
    if (error instanceof Rejected) return Link.AUTH;
    if (error instanceof BadReply || !(error instanceof IOException)) return Link.INVALID;
    return Link.UNREACHABLE;
  }

  static class Rejected extends IOException {
    Rejected() {
      super(Words.say("Check Mac pairing", "Revisa el emparejamiento con el Mac"));
    }
  }

  static class BadReply extends IOException {
    BadReply() {
      super(Words.say("Check the Mac bridge", "Revisa el puente del Mac"));
    }
  }

  enum Mic {
    NO_APP(
        Words.say(
            "Couldn’t find WearDots on this watch.", "No se encontró WearDots en este reloj.")),
    DENIED(
        Words.say("Enable microphone access in Settings.", "Falta permiso. Actívalo en Ajustes.")),
    MUTED(Words.say("Allowed. Mic muted.", "Permiso concedido. Micrófono silenciado.")),
    MISSING(
        Words.say(
            "Allowed. No built-in mic detected.",
            "Permiso concedido. Sin micrófono integrado visible.")),
    UNKNOWN(Words.say("Not checked. Open Settings.", "Sin comprobar. Revisa Ajustes.")),
    ALLOWED(Words.say("Allowed. Voice untested.", "Permiso concedido. Voz sin probar."));

    final String text;

    Mic(String text) {
      this.text = text;
    }

    static Mic assess(boolean permission, Boolean muted, Boolean builtin) {
      if (!permission) return DENIED;
      if (Boolean.TRUE.equals(muted)) return MUTED;
      if (Boolean.FALSE.equals(builtin)) return MISSING;
      if (muted == null || builtin == null) return UNKNOWN;
      return ALLOWED;
    }
  }

  private Preflight() {}
}
