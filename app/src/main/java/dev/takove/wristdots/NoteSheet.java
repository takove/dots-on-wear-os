package dev.takove.wristdots;

import static dev.takove.wristdots.Ui.*;

import android.app.Activity;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;

/** Audio has one path off the device, a deliberate press of Send after review. */
final class NoteSheet extends FrameLayout implements NoteAudio.Events {
  interface Feedback {
    void cancel();

    void reconnect();

    boolean ready();

    void send(byte[] wav, int ms, boolean hearReply);

    void retry();
  }

  private static final int OPEN = 0,
      RECORD = 1,
      ENDING = 2,
      REVIEW = 3,
      PREVIEW = 4,
      ERROR = 5,
      CLOSED = 6;
  private final Activity host;
  private final Feedback action;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final NoteAudio audio;
  private final PetScene pet;
  private final Strip strip;
  private final ImageButton cancel, center, primary;
  private final TextView time, label, limit;
  private final LinearLayout choice;
  private final TextView caption;
  private final ImageView ear, check;
  private boolean hearReply;
  private final Ring arc;
  private final Runnable watchdog = this::timeout;
  private final Runnable enable = this::enableSend;
  private VoiceClip clip;
  private int stage = OPEN, lastTime = -1, pressedStage = -1;
  private boolean downConnected;
  private long arm;

  NoteSheet(Activity host, Feedback action) {
    super(host);
    this.host = host;
    this.action = action;
    audio = new NoteAudio(host, this);
    setClickable(true);
    setBackgroundColor(BG);
    setSoundEffectsEnabled(false);
    setKeepScreenOn(true);
    setAccessibilityPaneTitle(Words.say("Voice note to your dot", "Nota de voz para tu dot"));
    arc = new Ring(host);
    addView(arc, new LayoutParams(-1, -1));
    pet = new PetScene(host);
    pet.place(.289f, .292f);
    addView(pet, new LayoutParams(-1, -1));
    time = text(host, "0:00", 14, SOFT);
    time.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    time.setFontFeatureSettings("tnum");
    label = text(host, Words.say("Preparing…", "Preparando…"), 14, WHITE);
    label.setMaxLines(1);
    autosize(label, 11, 14);
    label.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
    limit = text(host, "20 s", 11, SOFT);
    limit.setMaxLines(1);
    autosize(limit, 9, 12);
    strip = new Strip(host);
    choice = new LinearLayout(host);
    choice.setOrientation(LinearLayout.HORIZONTAL);
    choice.setGravity(Gravity.CENTER);
    choice.setSoundEffectsEnabled(false);
    choice.setVisibility(GONE);
    choice.setFocusable(true);
    choice.setPadding(dp(host, 9), 0, dp(host, 9), 0);
    ear = new ImageView(host);
    ear.setImageResource(R.drawable.ic_speaker);
    check = new ImageView(host);
    caption = text(host, Words.say("Hear reply", "Oír respuesta"), 12, WHITE);
    caption.setMaxLines(1);
    caption.setHorizontallyScrolling(false);
    caption.setPadding(dp(host, 3), 0, dp(host, 3), 0);
    autosize(caption, 9, 12);
    for (View part : new View[] {ear, caption, check}) {
      part.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
      choice.addView(
          part,
          part == caption
              ? new LinearLayout.LayoutParams(0, dp(host, 28), 1)
              : new LinearLayout.LayoutParams(dp(host, 15), dp(host, 15)));
    }
    choice.setOnClickListener(
        v -> {
          if (stage != REVIEW) return;
          hearReply = !hearReply;
          updateChoice();
        });
    updateChoice();
    cancel =
        button(
            host,
            R.drawable.ic_close,
            DARK,
            WHITE,
            Words.say("Discard audio", "Descartar audio"),
            v -> dismiss());
    primary =
        button(
            host,
            R.drawable.ic_stop,
            BLUE,
            WHITE,
            Words.say("Stop recording", "Detener grabación"),
            v -> activate());
    center =
        button(
            host,
            R.drawable.ic_play,
            DARK,
            WHITE,
            Words.say("Play recording", "Escuchar nota"),
            v -> listen());
    // Reject a release on a different state, e.g. automatic stop at 20 s,
    // network recovery, or an interrupted preview during the press.
    primary.setOnTouchListener(
        (v, event) -> {
          if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            pressedStage = stage;
            downConnected = action.ready();
          } else if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) pressedStage = -1;
          return false;
        });
    center.setVisibility(GONE);
    allow(false);
    size(cancel, 4, 13);
    size(center, 5, 13);
    size(primary, 4, 12);
    for (View child : new View[] {time, label, strip, limit, cancel, center, primary, choice})
      addView(child);
    addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or, ob) -> {
          int w = r - l, h = b - t;
          if (w == or - ol && h == ob - ot) return;
          position(time, w, h, .5f, .097f, .42f, .112f);
          position(label, w, h, .5f, .497f, .79f, .12f);
          position(strip, w, h, .50f, .609f, .512f, .101f);
          position(cancel, w, h, .249f, .77f, .242f, .242f);
          position(primary, w, h, .751f, .77f, .242f, .242f);
          position(center, w, h, .50f, .812f, .242f, .242f);
          position(limit, w, h, .50f, .810f, .23f, .12f);
          position(choice, w, h, .5f, .450f, .72f, .213f);
        });
  }

  private void updateChoice() {
    choice.setSelected(hearReply);
    choice.setBackground(surface(host, hearReply ? BUBBLE : DARK, 3));
    choice.setPadding(dp(host, 13), 0, dp(host, 13), 0);
    choice.setContentDescription(
        hearReply
            ? Words.say(
                "Read aloud on. Only for this note", "Oír respuesta, activado. Solo para esta nota")
            : Words.say(
                "Read aloud off. Only for this note",
                "Oír respuesta, desactivado. Solo para esta nota"));
    ear.setColorFilter(hearReply ? WHITE : SOFT);
    check.setImageResource(hearReply ? R.drawable.ic_check : 0);
    check.setColorFilter(WHITE);
    android.graphics.drawable.GradientDrawable ring =
        pill(hearReply ? 0x35ffffff : 0x00000000, 999);
    ring.setStroke(dp(host, 1), hearReply ? WHITE : SOFT);
    check.setBackground(ring);
    int p = dp(host, 2);
    check.setPadding(p, p, p, p);
  }

  private void offerChoice(boolean on) {
    choice.setVisibility(on ? VISIBLE : GONE);
    label.setVisibility(on ? INVISIBLE : VISIBLE);
    pet.place(on ? .239f : .289f, on ? .197f : .292f);
    pet.invalidate();
  }

  void start() {
    if (stage != OPEN || host.isDestroyed() || host.isFinishing() || !isAttachedToWindow()) return;
    if (!host.hasWindowFocus()
        || !host.getSystemService(PowerManager.class).isInteractive()
        || host.getSystemService(android.app.KeyguardManager.class).isDeviceLocked()) {
      dismiss();
      return;
    }
    if (CallService.view().active()) {
      failed(Words.say("Call in progress", "Llamada activa"));
      return;
    }
    armWatchdog(4000);
    audio.start();
  }

  private void armWatchdog(int ms) {
    main.removeCallbacks(watchdog);
    main.postDelayed(watchdog, ms);
  }

  private void timeout() {
    if (stage == RECORD) stopRecording();
    else if (stage == OPEN || stage == ENDING)
      failed(Words.say("Couldn’t record", "No pude grabar"));
    else dismiss();
  }

  private void allow(boolean on) {
    primary.setEnabled(on);
    primary.setAlpha(on ? 1 : .46f);
  }

  public void recording() {
    if (stage != OPEN) return;
    stage = RECORD;
    label.setText(Words.say("Recording", "Grabando"));
    time.setTextColor(MINT);
    pet.listening(true, 0);
    strip.start();
    allow(true);
    armWatchdog(21000);
  }

  private void elapsed(int ms) {
    int sec = ms / 1000;
    if (sec == lastTime) return;
    lastTime = sec;
    time.setText(VoiceClip.time(sec * 1000));
  }

  public void level(int ms, float level) {
    if (stage != RECORD) return;
    elapsed(ms);
    pet.listening(true, level);
    strip.push(level);
    arc.show(ms / 20000f, ms >= 17000 ? 0xffffaf46 : MINT);
    if (ms >= 17000 && time.getCurrentTextColor() == MINT) {
      time.setTextColor(0xffffaf46);
      label.setText(Words.say("Almost done", "Queda poco"));
    }
  }

  private void stopRecording() {
    if (stage != RECORD) return;
    stage = ENDING;
    allow(false);
    audio.finish();
    armWatchdog(1800);
    label.setText(Words.say("One second…", "Un segundo…"));
    pet.listening(false, 0);
  }

  private void activate() {
    int down = pressedStage;
    pressedStage = -1;
    if (down != -1 && down != stage) return;
    if (stage == RECORD) {
      stopRecording();
      return;
    }
    if (stage == ERROR) {
      release();
      action.retry();
      return;
    }
    if (stage != REVIEW || clip == null || SystemClock.uptimeMillis() < arm) return;
    if (!action.ready() || (down != -1 && !downConnected)) {
      offerChoice(false);
      label.setText(Words.say("Checking…", "Comprobando…"));
      allow(false);
      arm = SystemClock.uptimeMillis() + 650;
      action.reconnect();
      main.postDelayed(enable, 680);
      return;
    }
    int ms = clip.ms();
    byte[] bytes = clip.wav();
    release();
    action.send(bytes, ms, hearReply);
  }

  public void stopped(VoiceClip data, String problem) {
    if (stage != RECORD && stage != ENDING) {
      if (data != null) data.erase();
      return;
    }
    if (data == null || !data.valid()) {
      if (data != null) data.erase();
      failed(problem == null ? Words.say("Try again", "Intenta de nuevo") : problem);
      return;
    }
    clip = data;
    review(490);
  }

  private void review(int guard) {
    stage = REVIEW;
    setKeepScreenOn(false);
    armWatchdog(90000);
    pet.listening(false, 0);
    pet.idle();
    time.setTextColor(WHITE);
    time.setText(VoiceClip.time(Math.max(1000, clip.ms())));
    lastTime = -1;
    strip.snapshot(clip.bars(31));
    arc.show(0, BLUE);
    limit.setVisibility(GONE);
    center.setVisibility(VISIBLE);
    tint(center, R.drawable.ic_play, DARK, WHITE, Words.say("Play recording", "Escuchar nota"));
    pressedStage = -1;
    arm = SystemClock.uptimeMillis() + guard;
    updateAction();
    allow(false);
    main.removeCallbacks(enable);
    main.postDelayed(enable, guard);
  }

  private void enableSend() {
    if (stage == REVIEW) {
      updateAction();
      allow(true);
    }
  }

  void updateAction() {
    if (stage != REVIEW) return;
    boolean ready = action.ready();
    label.setText(
        ready ? Words.say("Voice note", "Nota de voz") : Words.say("Offline", "Sin conexión"));
    offerChoice(ready);
    tint(
        primary,
        ready ? R.drawable.ic_send : R.drawable.ic_refresh,
        ready ? BLUE : DARK,
        WHITE,
        ready
            ? Words.say("Send audio to your dot", "Enviar audio a tu dot")
            : Words.say("Check connection", "Comprobar conexión"));
  }

  private void listen() {
    if (stage == PREVIEW) {
      audio.stopPreview();
      review(310);
    } else if (stage == REVIEW && clip != null) {
      stage = PREVIEW;
      setKeepScreenOn(true);
      allow(false);
      armWatchdog(23000);
      offerChoice(false);
      time.setTextColor(LILAC);
      label.setText(Words.say("Listening", "Escuchando"));
      tint(
          center, R.drawable.ic_stop, DARK, WHITE, Words.say("Stop preview", "Parar vista previa"));
      pet.playback(0);
      strip.playing(0);
      elapsed(0);
      audio.preview(clip);
    }
  }

  public void progress(int ms) {
    if (stage == PREVIEW && clip != null) {
      elapsed(ms);
      pet.playback(clip.levelAt(ms));
      strip.playing(ms / (float) Math.max(1, clip.ms()));
    }
  }

  public void played(boolean ok) {
    if (stage != PREVIEW) return;
    review(330);
    if (!ok)
      main.postDelayed(
          () -> {
            if (stage == REVIEW) {
              offerChoice(false);
              label.setText(Words.say("Audio muted", "Audio silenciado"));
              main.postDelayed(this::updateAction, 1350);
            }
          },
          360);
  }

  private void failed(String message) {
    if (stage == CLOSED) return;
    stage = ERROR;
    setKeepScreenOn(false);
    armWatchdog(50000);
    audio.cancel();
    pet.listening(false, 0);
    arc.show(0, BLUE);
    strip.setVisibility(INVISIBLE);
    limit.setVisibility(INVISIBLE);
    time.setText("Audio");
    time.setTextColor(SOFT);
    label.setText(message);
    tint(primary, R.drawable.ic_refresh, BLUE, WHITE, Words.say("Record again", "Grabar de nuevo"));
    allow(true);
  }

  void dismiss() {
    if (stage != CLOSED) {
      release();
      action.cancel();
    }
  }

  void release() {
    stage = CLOSED;
    audio.cancel();
    main.removeCallbacksAndMessages(null);
    setKeepScreenOn(false);
    if (clip != null) {
      clip.erase();
      clip = null;
    }
  }

  @Override
  protected void onDetachedFromWindow() {
    release();
    super.onDetachedFromWindow();
  }

  private static final class Ring extends View {
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    float at;

    Ring(Activity c) {
      super(c);
      setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
      ink.setStyle(Paint.Style.STROKE);
      ink.setStrokeCap(Paint.Cap.ROUND);
      ink.setStrokeWidth(dp(c, 2));
    }

    void show(float v, int color) {
      at = v;
      ink.setColor(color);
      invalidate();
    }

    protected void onDraw(Canvas c) {
      if (at <= 0) return;
      float r = Math.min(getWidth(), getHeight()) * .017f;
      c.drawArc(r, r, getWidth() - r, getHeight() - r, -90, 360 * Math.min(1, at), false, ink);
    }
  }

  private static final class Strip extends View {
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float[] levels = new float[31];
    private int next;
    private float played = -1;
    private boolean tracking;

    Strip(Activity c) {
      super(c);
      setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void start() {
      tracking = true;
      invalidate();
    }

    void push(float v) {
      levels[next] = v;
      next = (next + 1) % levels.length;
      invalidate();
    }

    void snapshot(float[] v) {
      levels = v;
      tracking = false;
      played = -1;
      next = 0;
      invalidate();
    }

    void playing(float v) {
      played = v;
      invalidate();
    }

    protected void onDraw(Canvas c) {
      float dy = getHeight() * .5f, dx = getWidth() / (float) levels.length, half = dx * .32f;
      for (int i = 0; i < levels.length; i++) {
        float value = levels[(next + i) % levels.length], x = dx * (i + .5f);
        float y = half + value * (dy - half);
        ink.setColor(
            tracking ? WHITE : played < 0 ? LILAC : (i <= played * levels.length ? BLUE : SOFT));
        c.drawRoundRect(x - half, dy - y, x + half, dy + y, half, half, ink);
      }
    }
  }
}
