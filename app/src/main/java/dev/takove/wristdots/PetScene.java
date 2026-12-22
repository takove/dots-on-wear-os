package dev.takove.wristdots;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.view.View;
import java.io.*;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Foreground-only reactions. The always-on watch face continues to use one still. */
final class PetScene extends View {
  private static final ExecutorService decoder = Executors.newSingleThreadExecutor();
  private static final Handler ui = new Handler(Looper.getMainLooper());
  // Keep just one decoded atlas warm, on the loader thread.
  private static int cachedStyle = -1, cachedRevision = -1;
  private static Bitmap cached;

  private final RectF dst = new RectF();
  private final PosePainter painter = new PosePainter();
  private final Reaction pose = new Reaction();
  private final SpeechMeter input = new SpeechMeter();
  private final Runnable redraw = this::invalidate;
  private int style = -1, revision = -1, token, state = Reaction.IDLE;
  private int lastDrawn = -1;
  private boolean home, call, visible, preview;
  private float base = .38f, extent = .433f;
  private Bitmap art, layers;
  private SpeechMeter reading;

  PetScene(Context c) {
    super(c);
    setSoundEffectsEnabled(false);
    setHapticFeedbackEnabled(false);
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
  }

  void portrait() {
    home = true;
    refresh();
  }

  void place(float center, float span) {
    home = false;
    base = center;
    extent = span;
    refresh();
    invalidate();
  }

  void preview(Portraits.Offer offer) {
    preview = true;
    art = offer.preview;
    layers = offer.frames;
    style = Portraits.MY;
    base = .5f;
    extent = .96f;
    invalidate();
  }

  void refresh() {
    if (preview) return;
    int i = DotStyle.current(getContext());
    if (style == i && revision == Profile.revision() && art != null) return;
    style = i;
    revision = Profile.revision();
    art = DotStyle.bitmap(getContext(), DotStyle.compact(i));
    layers = null;
    token++;
    pose.reset();
    if (isAttachedToWindow()) load();
    invalidate();
  }

  private static Bitmap read(Context c, int i, int version) {
    if (cachedStyle == i && version == cachedRevision) return cached;
    cachedStyle = i;
    cachedRevision = version;
    cached = null;
    if (i == Portraits.MY) return cached = Portraits.frames(c);
    try (InputStream stream =
        c.getAssets().open("rig_" + DotStyle.NAME[i].toLowerCase(Locale.ROOT) + ".webp")) {
      Bitmap b = BitmapFactory.decodeStream(stream);
      if (b != null && b.getWidth() == 800 && b.getHeight() == 800) cached = b;
    } catch (IOException ignored) {
      /* A still also works on its own. */
    }
    return cached;
  }

  static void forget() {
    decoder.execute(
        () -> {
          cachedStyle = -1;
          cached = null;
        });
  }

  private void load() {
    if (preview
        || layers != null
        || style < 0
        || (style >= DotStyle.ART.length
            && (style != Portraits.MY || !Portraits.animated(getContext())))) return;
    final int selected = style, version = revision, ticket = ++token;
    Context app = getContext().getApplicationContext();
    decoder.execute(
        () -> {
          Bitmap b = read(app, selected, version);
          ui.post(
              () -> {
                if (ticket != token || version != Profile.revision() || !isAttachedToWindow())
                  return;
                layers = b;
                invalidate();
              });
        });
  }

  @Override
  protected void onAttachedToWindow() {
    super.onAttachedToWindow();
    int before = token;
    refresh();
    if (before == token) load();
  }

  @Override
  public void onVisibilityAggregated(boolean shown) {
    super.onVisibilityAggregated(shown);
    visible = shown;
    removeCallbacks(redraw);
    if (shown) {
      refresh();
      pose.reset();
      invalidate();
    }
  }

  @Override
  public void onWindowFocusChanged(boolean focused) {
    super.onWindowFocusChanged(focused);
    removeCallbacks(redraw);
    if (focused) {
      pose.reset();
      invalidate();
    }
  }

  @Override
  protected void onDetachedFromWindow() {
    removeCallbacks(redraw);
    token++;
    if (!preview) layers = null;
    super.onDetachedFromWindow();
  }

  private void select(int mode, float value) {
    input.set(value, SystemClock.uptimeMillis());
    if (state != mode) {
      state = mode;
      pose.reset();
      invalidate();
    }
  }

  void listening(boolean on, float n) {
    select(on ? Reaction.LISTEN : Reaction.IDLE, n);
  }

  void playback(float n) {
    select(Reaction.SPEAK, n);
  }

  void waiting() {
    select(Reaction.WAIT, 0);
  }

  void idle() {
    reading = null;
    select(Reaction.IDLE, 0);
  }

  void readAloud(SpeechMeter source) {
    reading = source;
    select(Reaction.SPEAK, 0);
  }

  void followCall(boolean live, boolean connecting) {
    if (call != live) {
      call = live;
      pose.reset();
      invalidate();
    }
    select(connecting ? Reaction.WAIT : Reaction.IDLE, 0);
    if (live && lastDrawn != callState()) invalidate();
  }

  private int callState() {
    CallAttempt.View view = CallService.view();
    if (view.phase != CallAttempt.Phase.LIVE) return Reaction.IDLE;
    if (view.turn == VoiceTurn.Status.SPEAKING) return Reaction.SPEAK;
    return view.turn == VoiceTurn.Status.LISTENING && !CallService.muted()
        ? Reaction.LISTEN
        : Reaction.IDLE;
  }

  @Override
  protected void onDraw(Canvas c) {
    if (art == null) return;
    int w = getWidth(), h = getHeight();
    float u = Math.min(w, h);
    if (home) {
      int[] a = DotStyle.hero(style);
      float unit = u / 396;
      float x = (w - u) * .5f + a[0] * unit, y = (h - u) * .5f + a[1] * unit;
      dst.set(x, y, x + a[2] * unit, y + a[3] * unit);
    } else {
      float center = h * base, span = u * extent;
      float pw = span * art.getWidth() / art.getHeight();
      dst.set(w * .5f - pw / 2, center - span / 2, w * .5f + pw / 2, center + span / 2);
    }
    long now = SystemClock.uptimeMillis();
    int mode = call ? callState() : state;
    lastDrawn = mode;
    float sample =
        call
            ? (mode == Reaction.SPEAK ? CallService.output(now) : CallService.level())
            : (reading == null ? input : reading).at(now);
    boolean animate =
        visible && isAttachedToWindow() && hasWindowFocus() && ValueAnimator.areAnimatorsEnabled();
    pose.update(now, mode, sample, animate);
    painter.draw(c, art, animate ? layers : null, style, pose, mode, dst, reading != null);
    removeCallbacks(redraw);
    if (!animate) return;
    if (call && mode == Reaction.IDLE) postOnAnimationDelayed(redraw, 94);
    else if (layers != null || mode == Reaction.LISTEN || mode == Reaction.SPEAK)
      postOnAnimationDelayed(redraw, pose.delay(now, style == Portraits.MY));
  }
}
