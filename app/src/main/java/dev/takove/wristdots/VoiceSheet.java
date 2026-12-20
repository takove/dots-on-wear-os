package dev.takove.wristdots;

import static dev.takove.wristdots.Ui.*;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.media.AudioManager;
import android.os.*;
import android.speech.*;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;

/**
 * One user-initiated utterance. The system recognition service owns the mic. Neither the level
 * meter nor this sheet has access to a raw voice recording.
 */
final class VoiceSheet extends FrameLayout implements RecognitionListener {
  interface Feedback {
    void transcript(String words);

    void cancelled();

    void keyboard();

    void retry();

    void systemInput();
  }

  private static final int CONNECT = 0, HEAR = 1, FINISH = 2, FAILED = 3, DONE = 4;
  private final Activity host;
  private final Feedback receiver;
  private final PetScene pet;
  private final TextView words;
  private final ImageButton stop, cancel, alternative;
  private int pressStage = -1;
  private final Wave level;
  private String partial = "";
  private SpeechRecognizer recognizer;
  private boolean ready, begun;
  private int stage = CONNECT;
  private long lastRms;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final Runnable timeout =
      () -> {
        if (stage == CONNECT) error(Words.say("System dictation", "Dictado del sistema"), true);
        else if (stage == HEAR) finishSpeech();
        else if (stage == FINISH) error(Words.say("Didn’t catch that", "No pude entender"), false);
      };
  private boolean offerSystem;

  VoiceSheet(Activity host, Feedback feedback) {
    super(host);
    this.host = host;
    receiver = feedback;
    setBackgroundColor(BG);
    setClickable(true);
    setSoundEffectsEnabled(false);
    setAccessibilityPaneTitle(Words.say("Dictate to your dot", "Dictado para tu dot"));
    pet = new PetScene(host);
    pet.place(.303f, .342f);
    addView(pet, new LayoutParams(-1, -1));
    TextClock time = clock(host, 13);
    words = text(host, Words.say("Preparing…", "Preparando…"), 13, SOFT);
    words.setMaxLines(2);
    autosize(words, 11, 14);
    words.setEllipsize(android.text.TextUtils.TruncateAt.END);
    cancel =
        button(
            host,
            R.drawable.ic_close,
            DARK,
            WHITE,
            Words.say("Cancel dictation", "Cancelar dictado"),
            v -> dismiss());
    alternative =
        button(
            host,
            R.drawable.ic_keyboard,
            DARK,
            WHITE,
            Words.say("Write a message", "Escribir mensaje"),
            v -> {
              if (stage != FAILED) return;
              boolean again = !partial.isEmpty();
              release();
              if (again) receiver.retry();
              else receiver.keyboard();
            });
    alternative.setVisibility(INVISIBLE);
    size(alternative, 5, 12);
    stop =
        button(
            host,
            R.drawable.ic_stop,
            BLUE,
            WHITE,
            Words.say("Finish and review", "Terminar y revisar"),
            v -> {
              int from = pressStage;
              pressStage = -1;
              if (from != -1 && from != stage) return;
              if (stage == FAILED) {
                String fragment = partial;
                boolean system = offerSystem;
                release();
                if (!fragment.isEmpty()) receiver.transcript(fragment);
                else if (system) receiver.systemInput();
                else receiver.retry();
              } else finishSpeech();
            });
    // A failure while the finger is down may change the primary action.
    // A tap intended to stop listening must never reopen the microphone.
    stop.setOnTouchListener(
        (v, e) -> {
          if (e.getActionMasked() == MotionEvent.ACTION_DOWN) pressStage = stage;
          if (e.getActionMasked() == MotionEvent.ACTION_CANCEL) pressStage = -1;
          return false;
        });
    size(cancel, 5, 14);
    size(stop, 5, 13);
    stop.setEnabled(false);
    stop.setAlpha(.55f);
    level = new Wave(host);
    for (View v : new View[] {time, words, cancel, level, alternative, stop}) addView(v);
    addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or_, ob) -> {
          int w = r - l, h = b - t;
          if (w == or_ - ol && h == ob - ot) return;
          position(time, w, h, .5f, .087f, .43f, .1f);
          position(words, w, h, .5f, .554f, .79f, .162f);
          position(cancel, w, h, .257f, .76f, .243f, .243f);
          position(stop, w, h, .743f, .76f, .243f, .243f);
          position(level, w, h, .5f, .762f, .243f, .147f);
          position(alternative, w, h, .5f, .813f, .242f, .242f);
        });
  }

  static Intent input(String language) {
    boolean both = "auto".equals(language);
    Intent command =
        new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(
                RecognizerIntent.EXTRA_LANGUAGE,
                both
                    ? (java.util.Locale.getDefault().getLanguage().equals("es") ? "es-CO" : "en-US")
                    : language)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(
                RecognizerIntent.EXTRA_PROMPT,
                Words.say("Message for your dot", "Mensaje para tu dot"))
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
    if (both && Build.VERSION.SDK_INT >= 34) {
      ArrayList<String> options = new ArrayList<>();
      options.add("es-CO");
      options.add("es-ES");
      options.add("es-US");
      options.add("en-US");
      command.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true);
      command.putExtra(
          RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED);
      command.putStringArrayListExtra(
          RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, options);
      command.putStringArrayListExtra(
          RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, options);
    }
    return command;
  }

  static boolean available(Activity a) {
    return a.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED
        && SpeechRecognizer.isRecognitionAvailable(a);
  }

  private boolean running() {
    return stage < DONE && stage != FAILED;
  }

  void start(String language) {
    if (stage != CONNECT || host.isDestroyed() || host.isFinishing() || !isAttachedToWindow())
      return;
    if (!host.hasWindowFocus()
        || !host.getSystemService(PowerManager.class).isInteractive()
        || host.getSystemService(android.app.KeyguardManager.class).isDeviceLocked()) {
      dismiss();
      return;
    }
    if (CallService.view().active()
        || !QuietAudio.dictation(host.getSystemService(AudioManager.class))) {
      error(Words.say("Use the keyboard", "Usa el teclado"), false);
      return;
    }
    try {
      Intent find =
          new Intent(RecognitionService.SERVICE_INTERFACE).setPackage("com.google.android.tts");
      android.content.pm.ResolveInfo known = host.getPackageManager().resolveService(find, 0);
      if (known == null || known.serviceInfo == null || !known.serviceInfo.exported) {
        release();
        receiver.systemInput();
        return;
      }
      ComponentName service =
          new ComponentName(known.serviceInfo.packageName, known.serviceInfo.name);
      recognizer = SpeechRecognizer.createSpeechRecognizer(host, service);
      recognizer.setRecognitionListener(this);
      recognizer.startListening(input(language));
      arm(6500);
    } catch (RuntimeException failed) {
      error(Words.say("Use system dictation", "Usa dictado del sistema"), true);
    }
  }

  private void arm(long ms) {
    main.removeCallbacks(timeout);
    main.postDelayed(timeout, ms);
  }

  private void finishSpeech() {
    if (stage != HEAR || recognizer == null) return;
    try {
      finishing();
      recognizer.stopListening();
    } catch (RuntimeException failure) {
      error(Words.say("Write your message", "Escribe el mensaje"), false);
    }
  }

  private void finishing() {
    if (stage != HEAR && stage != CONNECT) return;
    stage = FINISH;
    stop.setEnabled(false);
    stop.setAlpha(.48f);
    pet.listening(false, 0);
    words.setText(Words.say("Transcribing…", "Transcribiendo…"));
    words.setTextColor(SOFT);
    level.waiting(true);
    arm(8500);
  }

  private void stopEngine() {
    main.removeCallbacksAndMessages(null);
    pet.listening(false, 0);
    if (recognizer != null) {
      SpeechRecognizer old = recognizer;
      recognizer = null;
      try {
        old.cancel();
      } catch (RuntimeException ignored) {
      }
      try {
        old.destroy();
      } catch (RuntimeException ignored) {
      }
    }
  }

  void release() {
    stage = DONE;
    stopEngine();
    setKeepScreenOn(false);
  }

  void dismiss() {
    if (stage == DONE) return;
    release();
    receiver.cancelled();
  }

  @Override
  protected void onDetachedFromWindow() {
    release();
    super.onDetachedFromWindow();
  }

  private void error(String message, boolean system) {
    if (!running()) return;
    stage = FAILED;
    stopEngine();
    offerSystem = system;
    boolean recover = !partial.isEmpty();
    words.setText(
        recover ? Words.say("Partial text\n", "Texto parcial\n") + tail(partial, 20) : message);
    words.setTextColor(WHITE);
    if (recover)
      words.setContentDescription(
          Words.say(
              "Partial text. Tap the check to review it.",
              "Texto parcial disponible. Toca la marca para revisarlo."));
    words.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
    level.setVisibility(INVISIBLE);
    stop.setEnabled(true);
    stop.setAlpha(1f);
    alternative.setVisibility(VISIBLE);
    if (recover) {
      tint(
          alternative,
          R.drawable.ic_mic,
          DARK,
          WHITE,
          Words.say("Dictate again", "Dictar de nuevo"));
      tint(
          stop,
          R.drawable.ic_check,
          BLUE,
          WHITE,
          Words.say("Review partial text", "Revisar texto parcial"));
    } else {
      tint(
          stop,
          R.drawable.ic_mic,
          BLUE,
          WHITE,
          system
              ? Words.say("Use system dictation", "Usar dictado del sistema")
              : Words.say("Dictate again", "Dictar de nuevo"));
    }
    setKeepScreenOn(false);
  }

  private void listening() {
    if (stage != CONNECT) return;
    ready = true;
    stage = HEAR;
    setKeepScreenOn(true);
    words.setText(Words.say("Go ahead", "Te escucho"));
    words.setTextColor(WHITE);
    stop.setAlpha(1f);
    stop.setEnabled(true);
    level.waiting(false);
    pet.listening(true, 0);
    arm(30000);
    android.util.Log.i("WearDotsUX", "recognizer ready");
  }

  public void onReadyForSpeech(Bundle b) {
    listening();
  }

  public void onBeginningOfSpeech() {
    listening();
    if (stage != HEAR) return;
    begun = true;
    if (partial.isEmpty()) words.setText(Words.say("Listening…", "Escuchando…"));
  }

  public void onRmsChanged(float rms) {
    long time = SystemClock.elapsedRealtime();
    if (stage != HEAR || time - lastRms < 54 || !Float.isFinite(rms)) return;
    lastRms = time;
    if (!level.measured) android.util.Log.i("WearDotsUX", "recognizer levels available");
    float n = Math.max(0, Math.min(1, (rms + 2f) / 13f));
    level.sample(n);
    pet.listening(true, n);
  }

  public void onBufferReceived(byte[] ignored) {}

  public void onEndOfSpeech() {
    finishing();
  }

  public void onEvent(int type, Bundle params) {}

  public void onError(int code) {
    if (!running()) return;
    android.util.Log.i(
        "WearDotsUX", "recognizer ended " + code + " ready=" + ready + " levels=" + level.measured);
    if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
      error(
          begun
              ? Words.say("Didn’t catch that. Try again.", "No entendí. Prueba otra vez.")
              : Words.say("No speech detected", "No oí tu voz"),
          false);
    else if (code == SpeechRecognizer.ERROR_NETWORK
        || code == SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
      error(Words.say("Offline dictation unavailable", "Sin conexión para dictar"), false);
    else error(Words.say("Use system dictation", "Usa dictado del sistema"), true);
  }

  private static String best(Bundle b) {
    ArrayList<String> a =
        b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
    return a == null || a.isEmpty() || a.get(0) == null ? "" : a.get(0).trim();
  }

  public void onPartialResults(Bundle b) {
    String value = best(b);
    if (value.isEmpty() || stage == FINISH || !running()) return;
    listening();
    if (value.equals(partial)) return;
    partial = value;
    words.setText(tail(value, 35));
  }

  private static String tail(String value, int limit) {
    int count = value.codePointCount(0, value.length());
    if (count <= limit) return value;
    int start = value.offsetByCodePoints(0, count - limit + 1);
    int space = value.indexOf(' ', start);
    if (start > 0 && value.charAt(start - 1) != ' ' && space >= start && space - start < 6)
      start = space + 1;
    return "…" + value.substring(start).trim();
  }

  public void onResults(Bundle b) {
    if (!running()) return;
    String value = best(b);
    if (value.isEmpty()) {
      error(Words.say("Try again", "Intenta de nuevo"), false);
      return;
    }
    android.util.Log.i("WearDotsUX", "recognizer completed levels=" + level.measured);
    release();
    receiver.transcript(value);
  }

  /** Level history comes exclusively from onRmsChanged. Waiting dots are separate. */
  private static final class Wave extends View {
    final float[] bars = new float[15];
    int next;
    boolean wait = true, measured;
    final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);

    Wave(Context c) {
      super(c);
      setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
      ink.setColor(WHITE);
    }

    void waiting(boolean v) {
      wait = v;
      invalidate();
    }

    void sample(float n) {
      measured = true;
      bars[next] = n;
      next = (next + 1) % bars.length;
      invalidate();
    }

    protected void onDraw(Canvas c) {
      float w = getWidth(), h = getHeight();
      if (wait) {
        boolean motion = android.animation.ValueAnimator.areAnimatorsEnabled();
        int phase = motion ? (int) (SystemClock.uptimeMillis() / 270 % 3) : 1;
        for (int i = 0; i < 3; i++) {
          ink.setAlpha(i == phase ? 255 : 105);
          c.drawCircle(w * (.32f + i * .18f), h * .5f, w * .041f, ink);
        }
        if (isShown() && motion) postInvalidateDelayed(260);
        return;
      }
      ink.setAlpha(245);
      float space = w / bars.length, r = space * .318f;
      for (int i = 0; i < bars.length; i++) {
        float v = bars[(i + next) % bars.length], x = space * (i + .5f), y = r + v * h * .40f;
        c.drawRoundRect(x - r, h / 2 - y, x + r, h / 2 + y, r, r, ink);
      }
    }
  }
}
