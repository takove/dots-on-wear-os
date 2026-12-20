package dev.takove.wristdots;

import android.content.*;
import android.graphics.*;
import android.view.*;

/** The same view draws the launcher companion, the review waveform and recording progress. */
final class Pad extends View {
  static final int LIME = 0xffc6fa69,
      INK = 0xff101508,
      ICE = 0xffa0d5ff,
      SOFT = 0xffabb2b5,
      GRAPHITE = 0xff242628,
      WHITE = 0xfff7f7f2,
      RED = 0xffff8069;
  private static final String[] SHAPE = {
    "..+.......+..", "...+..+..+...", "....+++++....", "..+++++++++..",
    ".+++++++++++.", ".+++++++++++.", "+++++++++++++", "+++++++++++++",
    "+++.+++++.+++", "..++.....++.."
  };
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  float intensity, phase;
  float[] bars;
  boolean animated;
  private final long start = android.os.SystemClock.uptimeMillis();

  Pad(Context c) {
    super(c);
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
  }

  private void disc(Canvas c, float x, float y, float r, int color) {
    p.setColor(color);
    c.drawCircle(x, y, r, p);
  }

  void recording(float value) {
    intensity = value;
    invalidate();
  }

  void wave(float[] values, float progress) {
    bars = values;
    phase = progress;
    invalidate();
  }

  @Override
  protected void onDraw(Canvas c) {
    int w = getWidth(), h = getHeight();
    if (bars != null) {
      float span = (float) w / bars.length;
      for (int i = 0; i < bars.length; i++) {
        float v = Math.max(.09f, bars[i]) * .46f * h;
        p.setColor(i < phase * bars.length ? WHITE : ICE);
        c.drawRoundRect(
            (i + .16f) * span, h / 2f - v, (i + .84f) * span, h / 2f + v, span / 2, span / 2, p);
      }
      return;
    }
    boolean motion = animated && android.animation.ValueAnimator.areAnimatorsEnabled();
    long ms = motion ? android.os.SystemClock.uptimeMillis() - start : 0;
    float k = Math.min(w / 14f, h / 11.2f);
    float unit = k * (1 + intensity * .055f);
    c.translate(w * .5f, h * .505f + (float) Math.sin(ms * .0025) * k * .18f);
    for (int y = 0; y < SHAPE.length; y++)
      for (int x = 0; x < 13; x++) {
        if (SHAPE[y].charAt(x) == '.') continue;
        int color = y <= 1 ? ICE : y == 6 && (x == 1 || x == 11) ? 0xffffa080 : LIME;
        float radius = (y == 0 ? .36f : .475f) * unit;
        disc(c, (x - 6) * unit, (y - 4.5f) * unit, radius, color);
      }
    p.setColor(INK);
    float height = ms % 3970 > 3800 ? .23f : 1.37f;
    for (int x = -2; x <= 2; x += 4)
      c.drawRoundRect(
          (x - .62f) * unit,
          (.6f - height) * unit,
          (x + .62f) * unit,
          (.6f + height) * unit,
          unit,
          unit,
          p);
    if (motion && isShown() && getWindowVisibility() == VISIBLE) postInvalidateDelayed(95);
  }

  @Override
  protected void onVisibilityChanged(View changed, int visibility) {
    super.onVisibilityChanged(changed, visibility);
    if (visibility == VISIBLE && animated) invalidate();
  }
}
