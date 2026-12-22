package dev.takove.wristdots;

import static dev.takove.wristdots.Pad.*;
import static dev.takove.wristdots.Words.say;

import android.Manifest;
import android.app.KeyguardManager;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * Site, desktop and local personalization are separate offers. The helper opens this screen and
 * leaves approval to the wearer.
 */
public final class ConnectActivity extends DialActivity implements PairProvider.Target {
  private static final ExecutorService worker = Executors.newSingleThreadExecutor();
  private String route = "", offered;
  private boolean prompt, waiting, started;
  private String initial;

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    initial = state == null ? getIntent().getStringExtra("route") : null;
    overview();
  }

  @Override
  public void onResume() {
    super.onResume();
    if (!started) {
      started = true;
      String value = initial;
      initial = null;
      if ("check_site".equals(value) && WristLink.paired(this)) {
        route = "watch";
        check(true);
      } else if ("watch".equals(value) || "mac".equals(value) || "profile".equals(value))
        begin(value);
    }
  }

  @Override
  public void onPause() {
    PairProvider.close(this);
    offered = null;
    if (prompt || waiting) overview();
    super.onPause();
  }

  @Override
  public void onDestroy() {
    PairProvider.close(this);
    serial++;
    offered = null;
    main.removeCallbacksAndMessages(null);
    super.onDestroy();
  }

  @Override
  void clear(Runnable previous) {
    PairProvider.close(this);
    offered = null;
    prompt = waiting = false;
    super.clear(previous);
  }

  private boolean unlocked() {
    return visible
        && !isFinishing()
        && !isDestroyed()
        && hasWindowFocus()
        && !getSystemService(KeyguardManager.class).isDeviceLocked();
  }

  private void overview() {
    clear(null);
    LinearLayout page = menu(say("Connections", "Conexiones"));
    row(
        page,
        WristLink.paired(this)
            ? ("unlinked".equals(WristLink.subscription(this))
                ? say("Activate dot", "Activar dot")
                : say("Watch · linked", "Reloj · vinculado"))
            : say("Connect my dot", "Conectar mi dot"),
        LIME,
        () -> begin("watch"));
    explain(
        page,
        say(
            "Messages anywhere with your private Site.",
            "Mensajes por internet con tu sitio privado."));
    row(
        page,
        MacLink.paired(this)
            ? say("Mac · linked", "Mac · vinculada")
            : say("Pair Mac", "Vincular Mac"),
        ICE,
        () -> begin("mac"));
    explain(
        page,
        say("Live calls and your Chrome chat over Wi-Fi.", "Llamadas y chat de Chrome por Wi-Fi."));
    row(page, say("Personalize", "Personalizar"), WHITE, () -> begin("profile"));
    row(
        page,
        say("Pictures & pets", "Fotos y mascotas"),
        WHITE,
        () -> startActivity(new Intent(this, PortraitActivity.class)));
    row(
        page,
        say("Local notes", "Notas locales"),
        WHITE,
        () -> startActivity(new Intent(this, WristActivity.class)));
    explain(
        page,
        say(
            "On your computer, open the WearDots kit and run setup.py.",
            "En tu equipo, abre el kit WearDots y ejecuta setup.py."));
    row(page, say("Done", "Listo"), WHITE, this::finish);
  }

  private String title() {
    if ("watch".equals(route)) return say("Watch", "Reloj");
    if ("mac".equals(route)) return "Mac";
    return say("My dot", "Mi dot");
  }

  private void begin(String value) {
    route = value;
    if (CallService.view().active()) {
      error(say("End your call first", "Termina la llamada"));
      return;
    }
    boolean site = "watch".equals(route);
    if (site && WristLink.paired(this) || "mac".equals(route) && MacLink.paired(this)) {
      clear(this::overview);
      LinearLayout m = menu(title());
      if (site && "unlinked".equals(WristLink.subscription(this)))
        explain(
            m,
            say(
                "Open your private Site and copy its message to your dot. Then check the"
                    + " connection.",
                "Abre tu sitio privado y copia el mensaje a tu dot. Luego revisa la conexión."));
      row(
          m,
          say("Open chat", "Abrir chat"),
          LIME,
          () -> {
            startActivity(MessageAlert.chat(this, site ? MessageAlert.WATCH : MessageAlert.MAC));
            finish();
          });
      row(m, say("Check connection", "Revisar conexión"), WHITE, () -> check(site));
      row(
          m,
          say("Disconnect", "Desconectar"),
          RED,
          () ->
              dialog(
                  say("Disconnect?", "¿Desconectar?"),
                  say(
                      "Remove this link, its recent chat and draft. Keep saved notes.",
                      "Quita el enlace, chat reciente y borrador. Conserva las notas."),
                  say("Unlink", "Quitar"),
                  () -> unlink(site),
                  this::overview));
      row(m, say("Back", "Volver"), WHITE, this::overview);
      return;
    }
    clear(this::overview);
    label(title(), .158, .61, .137, 16, ICE);
    caption(
        say(
            "Run WearDots setup on your computer. Keep this open for up to 2 min.",
            "Ejecuta el asistente en tu equipo. Deja esta pantalla abierta hasta 2 min."),
        .428,
        .81,
        .365,
        14,
        WHITE);
    action(say("Cancel", "Cancelar"), .752, .57, GRAPHITE, this::overview);
    waiting = true;
    face.setKeepScreenOn(true);
    PairProvider.listen(this);
    int turn = serial;
    main.postDelayed(
        () -> {
          if (turn == serial) overview();
        },
        120000);
  }

  static String validate(String data) throws Exception {
    JSONObject o = new JSONObject(data);
    String kind = o.optString("kind", "watch");
    switch (kind) {
      case "mac":
        new MacLink(data);
        break;
      case "profile":
        Profile.validate(o);
        break;
      case "watch":
        WristLink.validate(data);
        break;
      default:
        throw new IOException();
    }
    return kind;
  }

  @Override
  public void offer(String data) {
    if (!waiting || !unlocked()) return;
    try {
      if (!route.equals(validate(data))) throw new IOException();
      String heading, body;
      if ("watch".equals(route)) {
        heading = say("Your Site?", "¿Tu sitio?");
        body = WristLink.validate(data);
      } else if ("mac".equals(route)) {
        heading = say("Your Mac?", "¿Tu Mac?");
        body = new MacLink(data).label();
      } else {
        heading = say("Apply style?", "¿Aplicar?");
        JSONObject info = new JSONObject(data);
        body =
            info.getString("name")
                + "\n"
                + DotStyle.NAME[info.getInt("look")]
                + " · "
                + info.getString("language").toUpperCase(java.util.Locale.ROOT);
      }
      if (body.length() > 43) {
        // Never truncate a security-sensitive hostname to fit a round screen.
        clear(this::overview);
        LinearLayout m = menu(heading);
        explain(m, body);
        row(m, say("Confirm", "Confirmar"), LIME, this::confirm);
        row(m, say("Cancel", "Cancelar"), WHITE, this::overview);
      } else dialog(heading, body, say("Confirm", "Confirmar"), this::confirm, this::overview);
      offered = data;
      prompt = true;
      int turn = serial;
      main.postDelayed(
          () -> {
            if (serial == turn) overview();
          },
          60000);
    } catch (Exception error) {
      error(say("Check the setup type and try again.", "Revisa el tipo de enlace y reintenta."));
    }
  }

  private void error(String body) {
    dialog("WearDots", body, say("Back", "Volver"), null, this::overview);
  }

  private int busy() {
    clear(this::overview);
    label(say("Checking…", "Revisando…"), .45, .76, .2, 16, LIME);
    face.setKeepScreenOn(true);
    return serial;
  }

  private void check(boolean site) {
    boolean activating = site && "unlinked".equals(WristLink.subscription(this));
    int turn = busy();
    worker.execute(
        () -> {
          String status;
          try {
            if (site) {
              status =
                  "ready".equals(WristLink.status(this))
                      ? (WristLink.speechEnabled(this)
                          ? say("Text + voice notes", "Texto y notas de voz")
                          : say("Text and dictation", "Texto y dictado"))
                      : say("Check your subscription", "Revisa la suscripción");
            } else status = Gateway.offer(this).link.summary;
          } catch (Exception ex) {
            status = say("Check the link", "Revisa el enlace");
          }
          String text = status;
          main.post(
              () -> {
                if (serial != turn || !unlocked()) return;
                if (activating && "ready".equals(WristLink.subscription(this)))
                  dialog(
                      title(),
                      text,
                      say("Continue", "Seguir"),
                      () -> saved("watch"),
                      this::overview);
                else dialog(title(), text, say("Done", "Listo"), null, this::overview);
              });
        });
  }

  private void unlink(boolean site) {
    if (!unlocked() || CallService.view().active()) return;
    int turn = busy();
    if (!site) MacInbox.enable(this, false);
    worker.execute(
        () -> {
          boolean ok = site ? WatchChannel.forget(this) : MacLink.forget(this);
          main.post(
              () -> {
                if (turn != serial) return;
                if (ok) overview();
                else error(say("Could not disconnect", "No se pudo desconectar"));
              });
        });
  }

  private void confirm() {
    if (!unlocked() || offered == null || !prompt || CallService.view().active()) return;
    final String data = offered, kind = route;
    int turn = busy();
    worker.execute(
        () -> {
          try {
            boolean voice = false;
            String state = "unknown";
            if ("watch".equals(kind)) {
              JSONObject r = WristLink.probe(data);
              if (!WristLink.validStatus(r)) {
                fail(turn, say("Site verification failed", "No pude verificar el sitio"));
                return;
              }
              state = r.getString("state");
              voice = r.getBoolean("audio");
            } else if ("mac".equals(kind)) {
              try (Gateway g = new Gateway(this, null, null, new MacLink(data))) {
                Preflight.Link link = g.checkLink().link;
                if (!link.verifiedBridge()) {
                  fail(turn, link.summary);
                  return;
                }
              }
            }
            boolean speech = voice;
            final String subscription = state;
            main.post(
                () -> {
                  if (serial != turn || !unlocked()) return;
                  // Recheck visibility after the network round trip, then commit off the UI thread.
                  worker.execute(
                      () -> {
                        try {
                          if (kind.equals("mac")) MacLink.save(this, data);
                          else if (kind.equals("watch")) {
                            WristLink.save(this, data, speech, subscription);
                            Profile.changed(this);
                          } else Profile.apply(this, new JSONObject(data));
                          main.post(
                              () -> {
                                if (kind.equals("mac")) MacInbox.ensure(this);
                                if (serial == turn && unlocked()) saved(kind);
                              });
                        } catch (Exception err) {
                          fail(turn, say("Could not save. Try again.", "No se guardó. Reintenta."));
                        }
                      });
                });
          } catch (Exception e) {
            fail(
                turn,
                "mac".equals(kind)
                    ? say("Check the Mac bridge and Wi-Fi.", "Revisa el puente y el Wi-Fi.")
                    : say("Check your Site and credentials.", "Revisa tu sitio y el enlace."));
          }
        });
  }

  private void fail(int turn, String text) {
    main.post(
        () -> {
          if (turn == serial && unlocked()) error(text);
        });
  }

  private void saved(String kind) {
    if ("profile".equals(kind)) {
      dialog(
          Profile.name(),
          say("Look and dictation updated", "Aspecto y dictado actualizados"),
          say("Done", "Listo"),
          null,
          this::finish);
      return;
    }
    ReplyWait.prepare(this);
    if ("watch".equals(kind) && "unlinked".equals(WristLink.subscription(this))) {
      dialog(
          say("Site linked", "Sitio listo"),
          say(
              "Copy the setup message from your Site to your dot.",
              "Copia el mensaje del sitio y envíalo a tu dot."),
          say("Check", "Revisar"),
          () -> check(true),
          this::overview);
      return;
    }
    String label = say("Connected", "Conectado");
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) {
      dialog(
          label,
          say(
              "Get private reply alerts? Messages stay hidden.",
              "¿Activar avisos privados? No muestran el mensaje."),
          say("Allow", "Activar"),
          () -> {
            overview();
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 13);
          },
          this::overview);
    } else
      dialog(
          label,
          say("Open this conversation?", "¿Abrir el chat?"),
          say("Open", "Abrir"),
          () -> {
            startActivity(
                MessageAlert.chat(
                    this, "mac".equals(kind) ? MessageAlert.MAC : MessageAlert.WATCH));
            finish();
          },
          this::overview);
  }

  @Override
  public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(request, permissions, results);
    if (request == 13 && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED)
      ReplyWait.setEnabled(this, true);
  }
}
