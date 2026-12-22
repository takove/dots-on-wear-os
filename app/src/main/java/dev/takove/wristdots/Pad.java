package dev.takove.wristdots;

import android.content.*;
import android.graphics.*;
import android.view.*;

/** Recording and playback waveforms for local notes. */
final class Pad extends View {
  static final int LIME = 0xffc6fa69,
      INK = 0xff101508,
      ICE = 0xffa0d5ff,
      SOFT = 0xffabb2b5,
      GRAPHITE = 0xff242628,
      WHITE = 0xfff7f7f2,
      RED = 0xffff8069;
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  private float phase;
  private float[] bars;

  Pad(Context c) {
    super(c);
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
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
    }
  }
}
