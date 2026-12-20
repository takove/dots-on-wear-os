package dev.takove.wristdots;

import static dev.takove.wristdots.Pad.*;
import static dev.takove.wristdots.Words.say;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.os.*;
import android.text.*;
import android.text.style.ForegroundColorSpan;
import android.util.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

public final class WristActivity extends DialActivity implements PairProvider.Target {
  static final String INBOX = "dev.takove.wristdots.INBOX";
  static volatile boolean inFront;
  private static final ExecutorService store = Executors.newSingleThreadExecutor();
  private static final ExecutorService network = Executors.newSingleThreadExecutor();
  private NoteAudio note;
  private VoiceClip clip;
  private LocalReading speech;
  private String pendingId, readingId, screen = "", offered;
  private boolean requestMic;
  private String voice = "auto";
  private Inbox db;
  private static final String SAMPLE = "Meet me in Bogotá. Nos vemos a las cinco.";
  // In-process invalidation only. The receipt is already stored when this runs.
  private static java.lang.ref.WeakReference<WristActivity> foreground =
      new java.lang.ref.WeakReference<>(null);

  static void receiptChanged() {
    WristActivity activity = foreground.get();
    if (activity != null) activity.refresh();
  }

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    db = Inbox.of(this);
    if (INBOX.equals(getIntent().getAction())) inbox();
    else home();
  }

  @Override
  public void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    if (INBOX.equals(intent.getAction()) && !busy()) {
      release();
      inbox();
    }
  }

  private boolean busy() {
    return note != null || clip != null || screen.equals("editor") || screen.equals("saving");
  }

  @Override
  protected void onResume() {
    super.onResume();
    inFront = true;
    foreground = new java.lang.ref.WeakReference<>(this);
    if (requestMic) {
      requestMic = false;
      main.post(this::recordReady);
    } else if (screen.equals("waiting") || screen.equals("inbox")) refresh();
  }

  @Override
  protected void onPause() {
    if (foreground.get() == this) {
      foreground.clear();
      inFront = false;
    }
    PairProvider.close(this);
    offered = null;
    if (screen.equals("pair") || screen.equals("confirm")) settings();
    if (screen.equals("capture") || screen.equals("review")) {
      release();
      home();
    } else if (speech != null) {
      stopSpeech();
      if (readingId == null) sample();
      else item(readingId);
    } else if (note != null) {
      release();
      if (readingId != null) item(readingId);
    }
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    serial++;
    release();
    PairProvider.close(this);
    main.removeCallbacksAndMessages(null);
    super.onDestroy();
  }

  private void refresh() {
    if (!visible) return;
    if (screen.equals("waiting") && pendingId != null) item(pendingId);
    else if (screen.equals("inbox")) inbox();
  }

  private void release() {
    if (note != null) {
      note.cancel();
      note = null;
    }
    if (clip != null) {
      clip.erase();
      clip = null;
    }
    stopSpeech();
  }

  private void stopSpeech() {
    if (speech != null) {
      speech.stop();
      speech = null;
    }
  }

  @Override
  void clear(Runnable prev) {
    if (screen.equals("pair")) PairProvider.close(this);
    screen = "page";
    super.clear(prev);
  }

  private void error(String body, Runnable after) {
    release();
    dialog("WearDots", body, say("Back", "Volver"), null, after);
  }

  private void home() {
    release();
    offered = null;
    clear(null);
    screen = "home";
    readingId = null;
    boolean paired = WristLink.paired(this);
    String status = getString(paired ? R.string.paired_title : R.string.local_title);
    TextView head = label(status + "  ⚙", .135, .624, .218, 13, SOFT);
    on(head, say("Settings", "Ajustes") + ". " + status, this::settings);
    Pad dot = new Pad(this);
    dot.animated = true;
    put(dot, .5, .384, .471, .371);
    on(dot, say("Try a sample reply", "Probar una respuesta"), this::sample);
    TextView hint = label(say("Sample reply", "Ver ejemplo"), .608, .48, .079, 11, SOFT);
    hint.setSoundEffectsEnabled(false);
    hint.setOnClickListener(v -> sample());
    hint.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    icon("edit", say("Write a note", "Escribir una nota"), .225, GRAPHITE, () -> compose(""));
    icon("mic", say("Record a voice note", "Grabar nota de voz"), .5, LIME, this::record);
    icon("list", say("Inbox", "Bandeja"), .775, GRAPHITE, this::inbox);
  }

  private void settings() {
    release();
    offered = null;
    clear(this::home);
    LinearLayout m = menu(say("Settings", "Ajustes"));
    if (!WristLink.paired(this)) {
      row(m, say("Connect my dot", "Conectar mi dot"), LIME, this::pair);
      explain(
          m,
          say(
              "Local mode. Notes stay on your watch.",
              "Modo local. Tus notas se quedan en el reloj."));
    } else {
      row(m, say("Check link", "Revisar enlace"), LIME, this::status);
      row(m, say("Reply alerts", "Avisos"), WHITE, this::alerts);
      row(
          m,
          say("Disconnect", "Desconectar"),
          RED,
          () ->
              dialog(
                  say("Disconnect?", "¿Desconectar?"),
                  say(
                      "Keep local notes. Stop checking for replies.",
                      "Conserva las notas. Deja de buscar respuestas."),
                  say("Unlink", "Quitar"),
                  this::disconnect,
                  this::settings));
    }
    row(m, say("Sample reply", "Ejemplo"), ICE, this::sample);
    row(
        m,
        say("Clear notes", "Borrar notas"),
        RED,
        () ->
            dialog(
                say("Delete all?", "¿Borrar todo?"),
                say(
                    "Remove all notes and replies on this watch.",
                    "Borra las notas y respuestas del reloj."),
                say("Delete", "Borrar"),
                () -> {
                  stopService(new Intent(this, ReplyService.class));
                  getSystemService(NotificationManager.class).cancelAll();
                  store.execute(db::clear);
                  home();
                },
                this::settings));
    explain(
        m,
        say(
            "Keeps 12 items. Saved notes never send automatically.",
            "Guarda 12 notas. No se envían solas."));
    explain(m, "WearDots 0.1.0\n" + say("Community project", "Proyecto independiente"));
    row(m, say("Done", "Listo"), WHITE, this::home);
  }

  private void alerts() {
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        && !getPreferences(0).getBoolean("asked", false)) {
      getPreferences(0).edit().putBoolean("asked", true).apply();
      requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 9);
      return;
    }
    try {
      startActivity(
          new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
              .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName()));
    } catch (Exception ignored) {
      error(say("Open system notifications", "Abre los avisos del sistema"), this::settings);
    }
  }

  private void disconnect() {
    stopService(new Intent(this, ReplyService.class));
    getSystemService(NotificationManager.class).cancelAll();
    loading(say("Disconnecting", "Desconectando"), this::settings);
    int token = serial;
    store.execute(
        () -> {
          boolean ok = WristLink.disconnect(this);
          db.endSession();
          deliver(
              token,
              () -> {
                if (ok) home();
                else error(say("Couldn’t unlink", "No se pudo quitar"), this::settings);
              });
        });
  }

  private void pair() {
    clear(this::settings);
    screen = "pair";
    label(say("Connect", "Conectar"), .163, .64, .14, 16, ICE);
    caption(
        say(
            "Run tools/pair.py on your computer. Keep this screen open.",
            "Ejecuta tools/pair.py en tu equipo. Deja esta pantalla abierta."),
        .423,
        .81,
        .34,
        14,
        WHITE);
    action(say("Cancel", "Cancelar"), .748, .57, GRAPHITE, this::settings);
    face.setKeepScreenOn(true);
    PairProvider.listen(this);
    int turn = serial;
    main.postDelayed(
        () -> {
          if (turn == serial) settings();
        },
        120000);
  }

  @Override
  public void offer(String data) {
    if (!visible
        || !"pair".equals(screen)
        || !hasWindowFocus()
        || getSystemService(KeyguardManager.class).isDeviceLocked()) return;
    try {
      String domain = WristLink.validate(data);
      if (domain.length() > 85) throw new IllegalArgumentException();
      offered = data;
      dialog(
          say("Your Site?", "¿Es tu sitio?"),
          domain,
          say("Connect", "Vincular"),
          () -> {
            String info = offered;
            offered = null;
            if (info != null) probe(info);
          },
          this::settings);
      screen = "confirm";
    } catch (Exception bad) {
      error(say("Check your pairing data", "Revisa los datos"), this::settings);
    }
  }

  private void probe(String data) {
    loading(say("Connecting", "Conectando"), this::settings);
    int turn = serial;
    network.execute(
        () -> {
          try {
            JSONObject status = WristLink.probe(data);
            String result = status.getString("state");
            if (!result.equals("ready")) {
              deliver(
                  turn,
                  () ->
                      error(
                          say("Subscribe your dot first", "Primero conecta tu dot"),
                          this::settings));
              return;
            }
            deliver(
                turn,
                () -> {
                  if (!visible || !hasWindowFocus()) return;
                  store.execute(
                      () -> {
                        try {
                          WristLink.save(this, data, status.optBoolean("audio", false));
                          deliver(
                              turn,
                              () ->
                                  dialog(
                                      say("Connected", "Conectado"),
                                      say(
                                          "Enable private reply alerts?",
                                          "¿Activar avisos privados?"),
                                      say("Allow", "Activar"),
                                      () -> {
                                        home();
                                        alerts();
                                      },
                                      this::home));
                        } catch (Exception issue) {
                          failed(turn);
                        }
                      });
                });
          } catch (Exception ex) {
            deliver(
                turn,
                () -> error(say("Couldn’t verify your Site", "Revisa tu sitio"), this::settings));
          }
        });
  }

  private void status() {
    loading(say("Checking…", "Revisando…"), this::settings);
    int turn = serial;
    network.execute(
        () -> {
          boolean ready;
          try {
            ready = "ready".equals(WristLink.status(this));
          } catch (Exception e) {
            ready = false;
          }
          String msg =
              ready
                  ? say("Your dot is connected", "Tu dot está conectado")
                  : say("Check your Site and subscription", "Revisa tu sitio y suscripción");
          deliver(turn, () -> dialog("WearDots", msg, say("Done", "Listo"), null, this::settings));
        });
  }

  private void loading(String title, Runnable previous) {
    clear(previous);
    Pad pad = new Pad(this);
    pad.animated = true;
    put(pad, .5, .36, .42, .35);
    label(title, .612, .75, .154, 15, WHITE);
    if (previous != null) action(say("Back", "Volver"), .79, .5, GRAPHITE, previous);
  }

  private void deliver(int turn, Runnable callback) {
    main.post(
        () -> {
          if (turn == serial && !isDestroyed() && !isFinishing()) callback.run();
        });
  }

  private void failed(int turn) {
    deliver(
        turn, () -> error(say("Can’t open local storage", "Revisa el almacenamiento"), this::home));
  }

  private void compose(String initial) {
    release();
    clear(this::home);
    screen = "editor";
    label(say("New note", "Nueva nota"), .147, .62, .13, 15, SOFT);
    EditText entry = new EditText(this);
    entry.setSaveEnabled(false);
    entry.setTextSize(15);
    entry.setTextColor(WHITE);
    entry.setHintTextColor(SOFT);
    entry.setBackground(pill(GRAPHITE));
    entry.setHint(say("Tap to write", "Toca para escribir"));
    entry.setGravity(Gravity.CENTER);
    entry.setPadding(dp(10), dp(3), dp(10), dp(3));
    entry.setInputType(
        InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
    entry.setMaxLines(3);
    entry.setHorizontallyScrolling(false);
    entry.setImeOptions(
        EditorInfo.IME_ACTION_DONE
            | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
    entry.setFilters(new InputFilter[] {new InputFilter.LengthFilter(1200)});
    entry.setText(initial);
    entry.setSelection(initial.length());
    put(entry, .5, .407, .818, .33);
    Runnable review =
        () -> {
          getSystemService(InputMethodManager.class)
              .hideSoftInputFromWindow(entry.getWindowToken(), 0);
          String message = entry.getText().toString().trim();
          if (message.isEmpty()) {
            entry.setError(say("Enter text", "Escribe algo"));
            return;
          }
          if (!WristLink.paired(this)) {
            save(message, false);
            return;
          }
          delivery(message, false);
        };
    entry.setOnEditorActionListener(
        (v, action, e) -> {
          if (action == EditorInfo.IME_ACTION_DONE) {
            getSystemService(InputMethodManager.class)
                .hideSoftInputFromWindow(v.getWindowToken(), 0);
            return true;
          }
          return false;
        });
    icon("close", say("Discard", "Descartar"), .308, GRAPHITE, this::home);
    icon(
        "save",
        WristLink.paired(this) ? say("Review", "Revisar") : say("Save locally", "Guardar aquí"),
        .692,
        LIME,
        review);
  }

  private void record() {
    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
        != PackageManager.PERMISSION_GRANTED) {
      requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 1);
      return;
    }
    recordReady();
  }

  @Override
  public void onRequestPermissionsResult(int request, String[] permissions, int[] result) {
    super.onRequestPermissionsResult(request, permissions, result);
    if (request != 1) return;
    if (result.length > 0 && result[0] == PackageManager.PERMISSION_GRANTED) {
      requestMic = true;
      if (visible) {
        requestMic = false;
        main.post(this::recordReady);
      }
    } else
      dialog(
          say("Mic is off", "Sin micrófono"),
          say("You can still type or try the sample.", "Puedes escribir o ver el ejemplo."),
          say("Got it", "Listo"),
          null,
          this::home);
  }

  private void recordReady() {
    if (!visible || !screen.equals("home")) return;
    if (!hasWindowFocus()) {
      requestMic = true;
      return;
    }
    release();
    clear(this::home);
    screen = "capture";
    face.setKeepScreenOn(true);
    TextView timer = label("0:00", .122, .44, .152, 16, ICE);
    Pad pad = put(new Pad(this), .5, .341, .34, .271);
    TextView state = label(say("Opening mic", "Abriendo micro"), .526, .754, .12, 15, WHITE);
    Pad level = put(new Pad(this), .5, .608, .425, .074);
    float[] samples = new float[24];
    level.wave(samples, 0);
    icon("close", say("Discard", "Descartar"), .213, GRAPHITE, this::home);
    label("20 s", .795, .29, .15, 13, SOFT);
    Symbol stop =
        icon(
            "stop",
            say("Stop recording", "Parar grabación"),
            .787,
            RED,
            () -> {
              if (note != null) note.finish();
            });
    stop.setEnabled(false);
    stop.setAlpha(.5f);
    final int turn = serial;
    note =
        new NoteAudio(
            this,
            new NoteAudio.Events() {
              public void recording() {
                if (turn != serial) return;
                state.setText(say("Recording", "Grabando"));
                stop.setEnabled(true);
                stop.setAlpha(1f);
                pad.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
              }

              public void level(int ms, float value) {
                if (turn != serial) return;
                timer.setText(VoiceClip.time(ms));
                pad.recording(value);
                System.arraycopy(samples, 1, samples, 0, samples.length - 1);
                samples[samples.length - 1] = value;
                level.wave(samples, 0);
              }

              public void stopped(VoiceClip recording, String problem) {
                if (turn != serial || !visible) {
                  if (recording != null) recording.erase();
                  return;
                }
                if (recording == null) {
                  if (!hasWindowFocus()
                      || !getSystemService(PowerManager.class).isInteractive()
                      || getSystemService(KeyguardManager.class).isDeviceLocked()) {
                    home();
                    return;
                  }
                  error(problem, WristActivity.this::home);
                  return;
                }
                clip = recording;
                review();
              }

              public void progress(int ms) {}

              public void played(boolean ok) {}
            });
    note.start();
    main.postDelayed(
        () -> {
          if (turn == serial) error(say("Stopped", "Detenida"), this::home);
        },
        23500);
  }

  @Override
  public void onWindowFocusChanged(boolean focus) {
    super.onWindowFocusChanged(focus);
    if (focus && visible && requestMic) {
      requestMic = false;
      main.post(this::recordReady);
    }
    if (!focus && screen.equals("capture") && note != null) {
      release();
      home();
    }
  }

  private void review() {
    if (note != null) {
      note.cancel();
      note = null;
    }
    clear(this::home);
    screen = "review";
    face.setKeepScreenOn(true);
    label(VoiceClip.time(clip.ms()), .128, .41, .132, 15, WHITE);
    put(new Pad(this), .5, .312, .304, .227);
    TextView s = label(say("Voice note", "Nota de voz"), .485, .77, .13, 16, WHITE);
    Pad wave = put(new Pad(this), .5, .576, .502, .082);
    wave.wave(clip.bars(32), 0);
    icon("close", say("Discard", "Descartar"), .222, GRAPHITE, this::home);
    previewControl(wave, s, this::review);
    icon(
        "save",
        WristLink.paired(this) ? say("Review", "Revisar") : say("Save locally", "Guardar aquí"),
        .778,
        LIME,
        () -> {
          if (note != null) {
            note.cancel();
            note = null;
          }
          if (WristLink.paired(this)) delivery("", true);
          else save("", false);
        });
    int turn = serial;
    main.postDelayed(
        () -> {
          if (turn == serial) home();
        },
        60000);
  }

  private void previewControl(Pad wave, TextView state, Runnable reset) {
    final int turn = serial;
    Symbol play = icon("play", say("Play", "Escuchar"), .5, GRAPHITE, () -> {});
    on(
        play,
        say("Play", "Escuchar"),
        () -> {
          face.removeView(play);
          icon(
              "stop",
              say("Stop", "Parar"),
              .5,
              RED,
              () -> {
                if (note != null) note.cancel();
                reset.run();
              });
          state.setText(say("Playing", "Escuchando"));
          float[] bars = clip.bars(32);
          int length = clip.ms();
          note =
              new NoteAudio(
                  this,
                  new NoteAudio.Events() {
                    public void recording() {}

                    public void level(int ms, float level) {}

                    public void stopped(VoiceClip value, String issue) {}

                    public void progress(int ms) {
                      if (serial == turn) wave.wave(bars, (float) ms / length);
                    }

                    public void played(boolean ok) {
                      if (turn != serial) return;
                      if (ok) reset.run();
                      else
                        dialog(
                            say("Audio paused", "Audio en pausa"),
                            say(
                                "Check media volume or other audio.",
                                "Revisa el volumen multimedia."),
                            say("Back", "Volver"),
                            null,
                            reset);
                    }
                  });
          note.preview(clip);
        });
  }

  private void delivery(String text, boolean audio) {
    Runnable cancel = audio ? this::review : () -> compose(text);
    clear(cancel);
    screen = audio ? "review" : "editor";
    label(say("Choose", "Elige"), .123, .62, .15, 14, SOFT);
    action(say("Save here", "Guardar aquí"), .32, .72, GRAPHITE, () -> save(text, false));
    if (!audio || WristLink.speechEnabled(this)) {
      action(say("Send to dot", "Enviar a mi dot"), .572, .75, LIME, () -> save(text, true));
    } else
      caption(
          say(
              "Voice stays local. Send text with the keyboard.",
              "Audio solo local. Usa el teclado para enviar."),
          .58,
          .765,
          .245,
          13,
          ICE);
    action(say("Back", "Volver"), .803, .46, GRAPHITE, cancel);
  }

  private void save(String message, boolean send) {
    if (send && !WristLink.paired(this)) {
      error(say("Connect first", "Conecta primero"), this::home);
      return;
    }
    byte[] wav = clip == null ? null : clip.wav();
    int ms = clip == null ? 0 : clip.ms();
    release();
    loading(send ? say("Sending…", "Enviando…") : say("Saving…", "Guardando…"), this::home);
    screen = "saving";
    int turn = serial;
    store.execute(
        () -> {
          try {
            String id = db.create(message, wav, ms, send);
            if (!send) {
              if (wav != null) Arrays.fill(wav, (byte) 0);
              deliver(
                  turn,
                  () -> {
                    face.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                    saved(id);
                  });
              return;
            }
            String ownerLink = WristLink.credentials(this);
            network.execute(() -> sendOne(id, message, wav, ownerLink));
            deliver(
                turn,
                () -> {
                  try {
                    startForegroundService(new Intent(this, ReplyService.class));
                  } catch (RuntimeException ignored) {
                  }
                  item(id);
                });
          } catch (Exception bad) {
            if (wav != null) Arrays.fill(wav, (byte) 0);
            failed(turn);
          }
        });
  }

  private void sendOne(String id, String text, byte[] wav, String session) {
    try {
      if (!WristLink.paired(this)
          || !session.equals(WristLink.credentials(this))
          || db.get(id) == null) return;
      JSONObject response =
          wav != null
              ? WristLink.voice(session, id, wav, "auto", "")
              : WristLink.send(session, id, text);
      String state = response.getString("state");
      if (db.receipt(id, state, response.optString("text", "")) && "answered".equals(state)) {
        ReplyService.alertIfBackground(this);
      }
    } catch (Exception lost) {
      try {
        db.receipt(id, "unknown", "");
      } catch (Exception ignored) {
      }
    } finally {
      if (wav != null) Arrays.fill(wav, (byte) 0);
    }
    main.post(
        () -> {
          if (!isDestroyed()) refresh();
        });
  }

  private void saved(String id) {
    clear(this::home);
    Pad pad = put(new Pad(this), .5, .295, .364, .277);
    label(say("Saved here", "Guardado"), .519, .76, .164, 18, LIME);
    icon("back", say("Home", "Inicio"), .31, GRAPHITE, this::home);
    icon("list", say("Open saved note", "Abrir nota guardada"), .69, LIME, () -> item(id));
  }

  private void inbox() {
    release();
    clear(this::home);
    screen = "inbox";
    int turn = serial;
    LinearLayout m = menu(say("Inbox", "Bandeja"));
    getSystemService(NotificationManager.class).cancel(101);
    store.execute(
        () -> {
          try {
            List<Inbox.Entry> rows = db.list(null);
            deliver(
                turn,
                () -> {
                  if (rows.isEmpty())
                    explain(m, say("Your notes will appear here.", "Aquí aparecerán tus notas."));
                  for (Inbox.Entry e : rows) {
                    String subject = e.answer.isEmpty() ? e.title() : e.answer;
                    TextView b = row(m, subject, e.saved() ? WHITE : ICE, () -> item(e.id));
                    String date =
                        android.text.format.DateUtils.getRelativeTimeSpanString(
                                e.created, System.currentTimeMillis(), 60000)
                            .toString();
                    b.setContentDescription(subject + ". " + date);
                  }
                  row(m, say("Sample reply", "Ver ejemplo"), LIME, this::sample);
                  row(m, say("Home", "Inicio"), WHITE, this::home);
                });
          } catch (Exception e) {
            failed(turn);
          }
        });
  }

  private void item(String id) {
    release();
    readingId = id;
    pendingId = id;
    clear(this::inbox);
    screen = "waiting";
    int turn = serial;
    store.execute(
        () -> {
          try {
            Inbox.Entry e = db.get(id);
            VoiceClip recording = e != null && e.answer.isEmpty() && e.ms > 0 ? db.audio(id) : null;
            main.post(
                () -> {
                  if (serial != turn || isDestroyed() || isFinishing()) {
                    if (recording != null) recording.erase();
                    return;
                  }
                  if (e == null) {
                    inbox();
                    return;
                  }
                  clip = recording;
                  if (!e.answer.isEmpty()) reader(e.answer, say("Your dot", "Tu dot"), id);
                  else if (e.saved() && e.ms == 0) reader(e.text, say("My note", "Mi nota"), id);
                  else showEntry(e);
                });
          } catch (Exception failure) {
            failed(turn);
          }
        });
  }

  private String statusLabel(Inbox.Entry e) {
    if (e.saved()) return say("My note", "Mi nota");
    if ("rejected".equals(e.state)) return say("Not sent", "No enviado");
    if (!e.waiting()) return say("Expired", "Venció");
    if ("accepted".equals(e.state)) return say("Sent", "Enviado");
    if ("sending".equals(e.state) && System.currentTimeMillis() - e.created < 12000)
      return say("Sending…", "Enviando…");
    return say("Unconfirmed", "Sin confirmar");
  }

  private void showEntry(Inbox.Entry e) {
    clear(this::inbox);
    screen = e.waiting() ? "waiting" : "detail";
    pendingId = e.id;
    TextView heading = label(statusLabel(e), .136, .622, .16, 15, e.saved() ? ICE : LIME);
    if (e.ms > 0) {
      label(VoiceClip.time(e.ms), .334, .61, .156, 18, WHITE);
      Pad wave = put(new Pad(this), .5, .492, .672, .164);
      wave.wave(clip.bars(32), 0);
      previewControl(wave, heading, () -> item(e.id));
    } else {
      caption(e.text, .389, .792, .333, 15, WHITE);
    }
    returnIcon(this::inbox);
    if (e.waiting() && WristLink.paired(this)) {
      icon("sync", say("Check reply", "Revisar respuesta"), .775, LIME, () -> check(e.id));
      if (e.ms == 0) icon("delete", say("Delete", "Borrar"), .5, GRAPHITE, () -> remove(e.id));
    } else icon("delete", say("Delete", "Borrar"), .775, GRAPHITE, () -> remove(e.id));
  }

  private void check(String id) {
    release();
    loading(say("Checking…", "Revisando…"), this::inbox);
    int turn = serial;
    network.execute(
        () -> {
          try {
            JSONObject r = WristLink.read(this, id);
            db.receipt(id, r.getString("state"), r.optString("text", ""));
            deliver(turn, () -> item(id));
          } catch (Exception e) {
            deliver(
                turn, () -> error(say("Check your connection", "Revisa tu red"), () -> item(id)));
          }
        });
  }

  private void remove(String id) {
    release();
    dialog(
        say("Delete?", "¿Borrar?"),
        say("Remove this item from this watch.", "Quitar la nota de este reloj."),
        say("Delete", "Borrar"),
        () -> {
          store.execute(() -> db.remove(id));
          inbox();
        },
        () -> item(id));
  }

  private void sample() {
    reader(SAMPLE, say("Sample", "Ejemplo"), null);
  }

  private void reader(String body, String header, String id) {
    release();
    readingId = id;
    Runnable exit = id == null ? this::home : this::inbox;
    Runnable stop =
        () -> {
          release();
          exit.run();
        };
    clear(stop);
    screen = "reader";
    TextView title =
        label(
            header + " · " + (voice.equals("auto") ? "Auto" : voice.toUpperCase(Locale.ROOT)),
            .14,
            .64,
            .18,
            14,
            ICE);
    on(
        title,
        say("Change reading language", "Cambiar idioma"),
        () -> {
          voice = voice.equals("auto") ? "es" : voice.equals("es") ? "en" : "auto";
          reader(body, header, id);
        });
    TextView content = line(body, WHITE, 16);
    content.setLineSpacing(dp(2), 1);
    ScrollView viewport = put(new ScrollView(this), .5, .417, .806, .363);
    viewport.setFillViewport(true);
    viewport.setVerticalScrollBarEnabled(false);
    viewport.addView(content, new ScrollView.LayoutParams(-1, -2));
    returnIcon(stop);
    if (id != null) icon("delete", say("Delete", "Borrar"), .775, GRAPHITE, () -> remove(id));
    else icon("edit", say("Write a note", "Escribir una nota"), .775, GRAPHITE, () -> compose(""));
    Symbol listen = icon("listen", say("Read aloud", "Leer en voz alta"), .5, LIME, () -> {});
    int turn = serial;
    on(
        listen,
        say("Read aloud", "Leer en voz alta"),
        () -> {
          face.removeView(listen);
          Symbol quiet =
              icon(
                  "stop",
                  say("Stop reading", "Parar lectura"),
                  .5,
                  RED,
                  () -> reader(body, header, id));
          speech =
              new LocalReading(
                  this,
                  new LocalReading.Listener() {
                    public void state(String label, boolean active) {
                      if (turn != serial) return;
                      title.setText(label.isEmpty() ? header : label);
                      if (!active) {
                        face.removeView(quiet);
                        face.addView(listen);
                        content.setText(body);
                        speech = null;
                      }
                    }

                    public void missingVoice(String lang) {
                      state(say("Install ", "Instala ") + lang.toUpperCase(Locale.ROOT), false);
                    }

                    public void phrase(ReadingText.Part p) {
                      if (turn != serial) return;
                      SpannableString rich = new SpannableString(body);
                      rich.setSpan(
                          new ForegroundColorSpan(ICE),
                          p.start,
                          p.end,
                          Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                      content.setText(rich);
                      content.post(
                          () -> {
                            Layout l = content.getLayout();
                            if (l != null && turn == serial)
                              viewport.smoothScrollTo(0, l.getLineTop(l.getLineForOffset(p.start)));
                          });
                    }
                  });
          speech.start(body, voice);
        });
  }
}
