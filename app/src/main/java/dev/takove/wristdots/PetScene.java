package dev.takove.wristdots;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;

/** Draws one static portrait. Movement belongs to the screen transition and the level meter. */
final class PetScene extends View {
  private final Paint bitmap = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
  private final Paint accent = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF dst = new RectF();
  private int style = -1, revision = -1;
  private boolean home, talking, hearing;
  private float base = .38f, extent = .433f, power;
  private Bitmap art;
  private final long born = SystemClock.uptimeMillis();

  PetScene(Context c) {
    super(c);
    setSoundEffectsEnabled(false);
    setHapticFeedbackEnabled(false);
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
  }

  void portrait() {
    home = true;
    load(DotStyle.current(getContext()));
  }

  void place(float center, float span) {
    home = false;
    base = center;
    extent = span;
    load(DotStyle.current(getContext()));
  }

  void refresh() {
    int i = DotStyle.current(getContext());
    if (style != i || revision != Profile.revision() || art == null) load(i);
  }

  private void load(int i) {
    style = i;
    revision = Profile.revision();
    int resource = DotStyle.compact(i);
    art = DotStyle.bitmap(getContext(), resource);
    invalidate();
  }

  @Override
  protected void onAttachedToWindow() {
    super.onAttachedToWindow();
    refresh();
  }

  @Override
  protected void onWindowVisibilityChanged(int visibility) {
    super.onWindowVisibilityChanged(visibility);
    if (visibility == VISIBLE) refresh();
  }

  void speaking(boolean on) {
    if (talking != on) {
      talking = on;
      invalidate();
    }
  }

  void listening(boolean on, float n) {
    float p = Math.max(0, Math.min(1, n));
    if (on != hearing || Math.abs(p - power) > .03f) {
      power = p;
      hearing = on;
      invalidate();
    }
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
      if (talking || hearing) {
        boolean motion = ValueAnimator.areAnimatorsEnabled();
        float p =
            talking
                ? (motion
                    ? .5f + .5f * (float) Math.sin((SystemClock.uptimeMillis() - born) * .007)
                    : .5f)
                : power;
        float radius = span * (.447f + .064f * p);
        accent.setColor(DotStyle.PALETTE[style]);
        for (int band = 2; band >= 0; band--) {
          accent.setAlpha((int) (17 + 15 * p + band * 2));
          c.drawCircle(w / 2f, center, radius + u * .024f * band, accent);
        }
        if (talking && motion && getWindowVisibility() == VISIBLE && isShown())
          postInvalidateDelayed(90);
      }
      float pw = span * art.getWidth() / art.getHeight();
      dst.set(w * .5f - pw / 2, center - span / 2, w * .5f + pw / 2, center + span / 2);
    }
    c.drawBitmap(art, null, dst, bitmap);
  }
}
