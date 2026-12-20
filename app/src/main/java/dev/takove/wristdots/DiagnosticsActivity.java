package dev.takove.wristdots;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.*;
import android.widget.*;

/** Read-only transport check and a separate, user-initiated local speaker check. */
public final class DiagnosticsActivity extends Activity {
  private static String languageLabel(SharedPreferences p) {
    String lang = p.getString("voiceLanguage", "auto");
    return Words.say("Language · ", "Idioma · ")
        + ("en-US".equals(lang) ? "English" : "es-CO".equals(lang) ? "Español" : "ES + EN");
  }

  private static String tapLabel(SharedPreferences p) {
    return Words.say("Watch · ", "Reloj · ")
        + (p.getBoolean("voiceNoteFirst", true) ? "Audio" : Words.say("Dictate", "Dictar"));
  }

  private static String quickLabel(SharedPreferences p) {
    return p.getBoolean("fastNote", false)
        ? Words.say("Mic · Watch", "Atajo · Sin Mac")
        : Words.say("Mic · Follow chat", "Atajo · Según chat");
  }

  private static final int TEXT = Ui.WHITE, SOFT = Ui.SOFT, ACCENT = Ui.LILAC, OK = Ui.MINT;
  private final Handler main = new Handler(Looper.getMainLooper());
  private LinearLayout list, preferences, calls;
  private boolean details;
  private ScrollView scroll;
  private TextView wifi, bridge, chrome, mic, speaker;
  private Button retry, settings, play, yes, no, bind;
  private TextView standalone;
  private boolean linking;

  private void inspectDirect(boolean pair) {
    if (linking || DiagnosticHost.active() || DiagnosticHost.DEMO) return;
    Context app = getApplicationContext();
    boolean linked = WatchChannel.installed(app);
    if (!pair && !linked) {
      standalone.setText(Words.say("Not linked", "Sin vincular"));
      bind.setText(Words.say("Link watch", "Vincular reloj"));
      return;
    }
    linking = true;
    bind.setEnabled(false);
    standalone.setText(
        pair ? Words.say("Linking…", "Vinculando…") : Words.say("Checking…", "Comprobando…"));
    new Thread(
            () -> {
              String result;
              try {
                result = WatchChannel.status(app);
              } catch (Exception offline) {
                result = "offline";
              }
              String state = result;
              main.post(
                  () -> {
                    linking = false;
                    if (isDestroyed()) return;
                    boolean ready = "ready".equals(state);
                    boolean linkedNow = WatchChannel.installed(app);
                    standalone.setText(
                        ready
                            ? Words.say("Ready · no Mac", "Listo · sin Mac")
                            : "unlinked".equals(state)
                                ? Words.say("Connect your dot", "Falta conectar tu dot")
                                : "unauthorized".equals(state)
                                    ? Words.say("Renew the link", "Renueva el enlace")
                                    : pair
                                        ? Words.say("Couldn’t link", "No se pudo vincular")
                                        : Words.say("Offline", "Sin conexión"));
                    standalone.setTextColor(ready ? OK : SOFT);
                    bind.setEnabled(true);
                    bind.setText(
                        ready
                            ? Words.say("Open watch chat", "Abrir chat directo")
                            : linkedNow && !"unauthorized".equals(state)
                                ? Words.say("Check link", "Revisar enlace")
                                : Words.say("Link watch", "Vincular reloj"));
                  });
            },
            "wearDots-standalone")
        .start();
  }

  private int epoch;
  private Thread network, playback;
  private ToneCheck.Result sound = ToneCheck.Result.IDLE;
  private final Runnable expire = () -> showLink(Preflight.Link.EXPIRED);

  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    DisplayMetrics dm = getResources().getDisplayMetrics();
    scroll = new ScrollView(this);
    scroll.setBackgroundColor(Ui.BG);
    scroll.setVerticalFadingEdgeEnabled(true);
    scroll.setFadingEdgeLength(dp(18));
    scroll.setSoundEffectsEnabled(false);
    scroll.setFocusable(true);
    scroll.setOnGenericMotionListener(
        (v, e) -> {
          if (e.getAction() != MotionEvent.ACTION_SCROLL) return false;
          float d = e.getAxisValue(MotionEvent.AXIS_SCROLL);
          if (d == 0) d = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
          if (d == 0) return false;
          scroll.smoothScrollBy(0, Math.round(-d * dp(38)));
          return true;
        });
    FrameLayout pages = new FrameLayout(this);
    scroll.addView(pages, new ScrollView.LayoutParams(-1, -2));
    preferences = page(pages, dm);
    calls = page(pages, dm);
    list = preferences;
    if (!DiagnosticHost.DEMO) {
      label(Words.say("Settings", "Ajustes"), 17, TEXT, true);
      button(
          Words.say("Connections", "Conexiones"),
          v -> startActivity(new Intent(this, ConnectActivity.class)));
      button(
          Words.say("Notes & inbox", "Notas y bandeja"),
          v -> startActivity(new Intent(this, WristActivity.class)));
      button(
          Words.say("Sound & alerts", "Sonido y avisos"),
          v -> startActivity(new Intent(this, SoundActivity.class)));
      button(
          Words.say("Choose a look", "Aspecto de tu dot"),
          v ->
              startActivity(
                  new Intent(this, HomeActivity.class)
                      .putExtra("looks", true)
                      .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)));
      standalone = label(Words.say("Watch · checking…", "Reloj · comprobando…"), 12, SOFT, false);
      bind =
          button(
              Words.say("Link watch", "Vincular reloj"),
              v -> {
                String action = bind.getText().toString();
                if (Words.say("Open watch chat", "Abrir chat directo").equals(action)) {
                  WatchChannel.select(this, true);
                  startActivity(MessageAlert.chat(this, MessageAlert.WATCH));
                  return;
                }
                if (!WatchChannel.installed(this))
                  startActivity(new Intent(this, ConnectActivity.class));
                else inspectDirect(false);
              });
      bind.setBackground(Ui.surface(this, Ui.BUBBLE, 0));
      SharedPreferences prefs = getSharedPreferences("wearDotsChat", MODE_PRIVATE);
      Button language =
          button(
              languageLabel(prefs),
              v -> {
                String current = prefs.getString("voiceLanguage", "auto");
                String next =
                    "auto".equals(current) ? "es-CO" : "es-CO".equals(current) ? "en-US" : "auto";
                prefs.edit().putString("voiceLanguage", next).apply();
                ((Button) v).setText(languageLabel(prefs));
              });
      language.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
      Button mode =
          button(
              tapLabel(prefs),
              v -> {
                prefs
                    .edit()
                    .putBoolean("voiceNoteFirst", !prefs.getBoolean("voiceNoteFirst", true))
                    .apply();
                ((Button) v).setText(tapLabel(prefs));
              });
      mode.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
      label(
          Words.say(
              "In Watch chat, hold the mic for the other option.",
              "En Reloj, mantén pulsado el micrófono para usar la otra opción."),
          11,
          SOFT,
          false);
      Button quick =
          button(
              quickLabel(prefs),
              v -> {
                prefs.edit().putBoolean("fastNote", !prefs.getBoolean("fastNote", false)).apply();
                ((Button) v).setText(quickLabel(prefs));
              });
      quick.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
      label(
          Words.say(
              "Set the home and watch face mic to Watch to always start a voice note.",
              "El atajo es el micrófono de la esfera y de Inicio. Elige Sin Mac para grabar siempre"
                  + " una nota."),
          11,
          SOFT,
          false);
      label(
          Words.say(
              "Your Site can transcribe up to 20 seconds per note.",
              "Tu sitio puede transcribir audios de hasta 20 s."),
          11,
          SOFT,
          false);
      button(Words.say("Calls & audio", "Llamadas y audio"), v -> openPage(true));
    }
    list = calls;
    label(
        DiagnosticHost.DEMO
            ? Words.say("Test WearDots", "Prueba WearDots")
            : Words.say("Calls", "Llamadas"),
        17,
        TEXT,
        true);
    label(
        DiagnosticHost.DEMO
            ? Words.say("No Mac or mic access", "Sin acceso al Mac ni grabación")
            : Words.say("Via Mac · no recording", "Vía Mac · sin grabar"),
        11,
        SOFT,
        false);
    retry = button(Words.say("Check", "Revisar"), v -> check());
    wifi = row("Wi-Fi");
    bridge = row(Words.say("Mac bridge", "Puente del Mac"));
    chrome = row("Chrome");
    mic =
        row(
            DiagnosticHost.DEMO
                ? Words.say("WearDots mic", "Micrófono de WearDots")
                : Words.say("Microphone", "Micrófono"));
    settings =
        button(
            Words.say("Open settings", "Abrir ajustes"),
            v -> {
              try {
                startActivity(
                    new Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
              } catch (ActivityNotFoundException e) {
                mic.setText(
                    Words.say(
                        "Open Settings and check WearDots permissions.",
                        "Abre Ajustes y busca los permisos de WearDots."));
              }
            });
    speaker = row(Words.say("Speaker", "Altavoz"));
    play = button(Words.say("Test tones", "Probar tonos"), v -> testSound());
    yes = button(Words.say("Heard both", "Oí los dos"), v -> showSound(sound.confirm(true)));
    no = button(Words.say("Missed a tone", "Faltó sonido"), v -> showSound(sound.confirm(false)));
    label(
        Words.say(
            "This tests the watch speaker. Test voice and Chrome audio on a call.",
            "Solo prueba el altavoz del reloj. La voz y el audio de Chrome se comprueban en una"
                + " llamada."),
        11,
        SOFT,
        false);
    button(Words.say("Back", "Volver"), v -> backFromSettings());
    list = preferences;
    if (!DiagnosticHost.DEMO) {
      label(Words.say("History", "Historial"), 13, ACCENT, true);
      label(
          Words.say(
              "Up to 20 messages per chat for 24 hours. Drafts stay separate.",
              "20 mensajes por canal durante 24 h. Los borradores se guardan aparte."),
          11,
          SOFT,
          false);
      Button clear =
          button(
              Words.say("Clear local copy", "Borrar copia local"),
              v -> {
                Button chosen = (Button) v;
                if (Words.say("Confirm deletion", "Confirmar borrado")
                    .contentEquals(chosen.getText())) {
                  LocalHistory.clear(getApplicationContext());
                  ThreadBook.clear(getApplicationContext());
                  MessageAlert.clear(this, MessageAlert.MAC);
                  ReplyWait.cancelNotice(this);
                  chosen.setText(Words.say("Copy cleared", "Copia borrada"));
                  chosen.setEnabled(false);
                } else {
                  chosen.setText(Words.say("Confirm deletion", "Confirmar borrado"));
                  main.postDelayed(
                      () -> {
                        if (chosen.isEnabled())
                          chosen.setText(Words.say("Clear local copy", "Borrar copia local"));
                      },
                      4500);
                }
              });
      clear.setTextColor(0xffff8786);
    }
    button(Words.say("Back", "Volver"), v -> finish());
    setContentView(scroll);
    Ui.back(this, this::backFromSettings);
    details =
        DiagnosticHost.DEMO
            || (state != null
                ? state.getBoolean("details")
                : getIntent().getBooleanExtra("details", false));
    showPage();
  }

  private LinearLayout page(FrameLayout pages, DisplayMetrics dm) {
    LinearLayout p = new LinearLayout(this);
    p.setOrientation(LinearLayout.VERTICAL);
    p.setGravity(Gravity.CENTER_HORIZONTAL);
    int side = Math.round(dm.widthPixels * .128f);
    p.setPadding(
        side, Math.round(dm.heightPixels * .07f), side, Math.round(dm.heightPixels * .21f));
    pages.addView(p, new FrameLayout.LayoutParams(-1, -2));
    return p;
  }

  @Override
  public void onSaveInstanceState(Bundle out) {
    out.putBoolean("details", details);
    super.onSaveInstanceState(out);
  }

  // Only used below API 33. Ui.back handles predictive gestures.
  @android.annotation.SuppressLint("GestureBackNavigation")
  @Override
  public void onBackPressed() {
    backFromSettings();
  }

  private void backFromSettings() {
    if (!details || DiagnosticHost.DEMO || getIntent().getBooleanExtra("details", false)) finish();
    else openPage(false);
  }

  private int savedScroll;

  private void showPage() {
    calls.setVisibility(details ? View.VISIBLE : View.GONE);
    preferences.setVisibility(details ? View.GONE : View.VISIBLE);
    list = details ? calls : preferences;
    scroll.post(
        () -> {
          scroll.requestFocus();
          scroll.scrollTo(0, details ? 0 : savedScroll);
        });
  }

  private void openPage(boolean detail) {
    if (detail) savedScroll = scroll.getScrollY();
    details = detail;
    showPage();
    Ui.appear(list);
    if (detail) {
      showSound(ToneCheck.Result.IDLE);
      check();
    } else {
      epoch++;
      main.removeCallbacks(expire);
      if (network != null) network.interrupt();
      if (playback != null) playback.interrupt();
      network = playback = null;
      inspectDirect(false);
    }
  }

  private TextView label(String text, int size, int color, boolean bold) {
    TextView t = new TextView(this);
    t.setGravity(Gravity.CENTER);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setText(text);
    t.setIncludeFontPadding(false);
    t.setPadding(0, dp(bold ? 10 : 4), 0, dp(3));
    if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
    list.addView(t, new LinearLayout.LayoutParams(-1, -2));
    return t;
  }

  private TextView row(String title) {
    label(title, 13, ACCENT, true);
    TextView t = label(Preflight.UNKNOWN, 12, SOFT, false);
    t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    return t;
  }

  private Button button(String text, View.OnClickListener listener) {
    Button button = new Button(this);
    button.setSoundEffectsEnabled(false);
    button.setAllCaps(false);
    button.setText(text);
    button.setTextSize(13);
    button.setTextColor(TEXT);
    button.setPadding(dp(6), dp(6), dp(6), dp(6));
    button.setMinHeight(dp(43));
    button.setMinimumHeight(dp(43));
    button.setHapticFeedbackEnabled(false);
    button.setStateListAnimator(null);
    button.setBackground(Ui.surface(this, Ui.DARK, 0));
    button.setOnClickListener(listener);
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
    params.topMargin = dp(5);
    list.addView(button, params);
    return button;
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (DiagnosticHost.active()) {
      finish();
      return;
    }
    epoch++;
    showSound(ToneCheck.Result.IDLE);
    if (details) check();
    else inspectDirect(false);
  }

  @Override
  protected void onPause() {
    epoch++;
    main.removeCallbacks(expire);
    if (network != null) network.interrupt();
    if (playback != null) playback.interrupt();
    network = playback = null;
    super.onPause();
  }

  private void showLink(Preflight.Link status) {
    retry.setEnabled(status != Preflight.Link.CHECKING);
    retry.setText(
        retry.isEnabled()
            ? Words.say("Check again", "Revisar de nuevo")
            : Words.say("Checking…", "Revisando…"));
    wifi.setText(status.wifi.text);
    wifi.setTextColor(status.wifi == Preflight.Wifi.AVAILABLE ? OK : SOFT);
    bridge.setText(status.bridge);
    bridge.setTextColor(status.verifiedBridge() ? OK : SOFT);
    chrome.setText(status.chrome);
    chrome.setTextColor(status == Preflight.Link.READY ? OK : SOFT);
    if (status == Preflight.Link.EXPIRED) {
      mic.setText(Preflight.UNKNOWN);
      settings.setVisibility(View.GONE);
    }
  }

  private Preflight.Mic microphone() {
    try {
      if (DiagnosticHost.DEMO) {
        PackageManager pm = getPackageManager();
        pm.getPackageInfo(getPackageName(), 0);
        // This APK has no recording permission, so it reports the target grant only.
        return pm.checkPermission(Manifest.permission.RECORD_AUDIO, getPackageName())
                == PackageManager.PERMISSION_GRANTED
            ? Preflight.Mic.ALLOWED
            : Preflight.Mic.DENIED;
      } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
          != PackageManager.PERMISSION_GRANTED) {
        return Preflight.Mic.DENIED;
      }
      AudioManager audio = getSystemService(AudioManager.class);
      boolean builtin = false;
      for (AudioDeviceInfo info : audio.getDevices(AudioManager.GET_DEVICES_INPUTS))
        if (info.getType() == AudioDeviceInfo.TYPE_BUILTIN_MIC) builtin = true;
      return Preflight.Mic.assess(true, audio.isMicrophoneMute(), builtin);
    } catch (PackageManager.NameNotFoundException e) {
      return Preflight.Mic.NO_APP;
    } catch (RuntimeException e) {
      return Preflight.Mic.UNKNOWN;
    }
  }

  private void check() {
    if (network != null || DiagnosticHost.active()) return;
    int request = epoch;
    main.removeCallbacks(expire);
    showLink(Preflight.Link.CHECKING);
    Preflight.Mic permission = microphone();
    mic.setText(permission.text);
    settings.setVisibility(permission == Preflight.Mic.DENIED ? View.VISIBLE : View.GONE);
    Context app = getApplicationContext();
    network =
        new Thread(
            () -> {
              Preflight.Link status = DiagnosticHost.inspect(app);
              main.post(
                  () -> {
                    if (request != epoch) return;
                    network = null;
                    showLink(status);
                    main.postDelayed(expire, Preflight.FRESH_MS);
                  });
            },
            "wearDots-diagnostics");
    network.start();
  }

  private void showSound(ToneCheck.Result result) {
    sound = result;
    speaker.setText(result.text);
    speaker.setTextColor(result == ToneCheck.Result.HEARD ? OK : SOFT);
    int asking = result == ToneCheck.Result.ASK ? View.VISIBLE : View.GONE;
    yes.setVisibility(asking);
    no.setVisibility(asking);
    play.setVisibility(asking == View.VISIBLE ? View.GONE : View.VISIBLE);
    play.setEnabled(result != ToneCheck.Result.PLAYING);
    play.setText(
        result == ToneCheck.Result.IDLE
            ? Words.say("Test tones", "Probar tonos")
            : Words.say("Replay tones", "Repetir tonos"));
  }

  private void testSound() {
    if (playback != null || DiagnosticHost.active()) return;
    int request = epoch;
    Context app = getApplicationContext();
    showSound(ToneCheck.Result.PLAYING);
    playback =
        new Thread(
            () -> {
              ToneCheck.Result result = LocalSpeaker.test(app);
              main.post(
                  () -> {
                    if (request != epoch) return;
                    playback = null;
                    showSound(result);
                    scroll.post(
                        () -> {
                          if (request == epoch)
                            scroll.smoothScrollTo(0, Math.max(0, speaker.getTop() - dp(34)));
                        });
                  });
            },
            "wearDots-local-tones");
    playback.start();
  }
}
