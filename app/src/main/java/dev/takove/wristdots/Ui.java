package dev.takove.wristdots;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;

/** Wear OS controls use large hit areas with smaller visible discs. No click sounds or haptics. */
final class Ui {
  static final int BG = 0xff000000,
      WHITE = 0xfffafafa,
      SOFT = 0xffb7bbc3,
      DARK = 0xff27282c,
      MINT = 0xff48e18a,
      LILAC = 0xff83bdff,
      RED = 0xffff423c,
      INK = 0xff08131e,
      BLUE = 0xff0977fa,
      BUBBLE = 0xff075fcc,
      DIM = 0xff91949d,
      GLASS = 0xe928292e;
  private static final DecelerateInterpolator EASE = new DecelerateInterpolator(1.65f);

  static int dp(Context c, float dp) {
    return Math.round(c.getResources().getDisplayMetrics().density * dp);
  }

  static TextView text(Context c, String value, int sp, int color) {
    TextView t = new TextView(c);
    t.setTextSize(sp);
    t.setTextColor(color);
    t.setText(value);
    t.setGravity(Gravity.CENTER);
    t.setIncludeFontPadding(false);
    t.setSoundEffectsEnabled(false);
    t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    return t;
  }

  static TextClock clock(Context c, int sp) {
    TextClock v = new TextClock(c);
    v.setFormat12Hour("h:mm");
    v.setFormat24Hour("HH:mm");
    v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    v.setFontFeatureSettings("tnum");
    v.setTextColor(WHITE);
    v.setTextSize(sp);
    v.setGravity(Gravity.CENTER);
    v.setIncludeFontPadding(false);
    v.setSingleLine(true);
    autosize(v, 10, sp);
    return v;
  }

  static GradientDrawable pill(int color, float radius) {
    GradientDrawable shape = new GradientDrawable();
    shape.setCornerRadius(radius);
    shape.setColor(color);
    return shape;
  }

  static Drawable surface(Context c, int color, int inset) {
    boolean neutral = color == DARK || color == GLASS;
    GradientDrawable g =
        neutral
            ? new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0xf13b3c41, 0xef242528})
            : pill(color, 999);
    g.setCornerRadius(999);
    g.setStroke(Math.max(1, dp(c, .55f)), neutral ? 0x36ffffff : 0x26ffffff);
    RippleDrawable r = new RippleDrawable(ColorStateList.valueOf(0x44ffffff), g, null);
    return inset > 0 ? new InsetDrawable(r, dp(c, inset)) : r;
  }

  static void tint(ImageButton v, int icon, int fill, int ink, String desc) {
    if (v instanceof Disc) {
      Disc d = (Disc) v;
      if (d.icon == icon && d.fill == fill && d.ink == ink && desc.contentEquals(d.description))
        return;
      d.icon = icon;
      d.fill = fill;
      d.ink = ink;
      d.description = desc;
    }
    v.setImageResource(icon);
    v.setImageTintList(ColorStateList.valueOf(ink));
    int p = v.getPaddingLeft();
    v.setBackground(surface(v.getContext(), fill, v instanceof Disc ? ((Disc) v).inset : 0));
    v.setPadding(p, p, p, p);
    v.setContentDescription(desc);
  }

  private static final class Disc extends ImageButton {
    int icon, fill, ink, inset = 3;
    String description = "";

    Disc(Context c) {
      super(c, null, 0);
      setFocusable(true);
    }

    @Override
    public void setPressed(boolean pressed) {
      boolean changed = isPressed() != pressed;
      super.setPressed(pressed);
      if (!changed || !isEnabled() || !isShown() || !ValueAnimator.areAnimatorsEnabled()) return;
      float s = pressed ? .9f : 1f;
      animate().scaleX(s).scaleY(s).setInterpolator(EASE).setDuration(pressed ? 68 : 140).start();
    }

    @Override
    public void setEnabled(boolean enabled) {
      super.setEnabled(enabled);
      if (!enabled) {
        animate().cancel();
        setScaleX(1);
        setScaleY(1);
      }
    }
  }

  static void size(ImageButton b, int inset, int padding) {
    Disc d = (Disc) b;
    d.inset = inset;
    d.setBackground(surface(d.getContext(), d.fill, inset));
    int p = dp(b.getContext(), padding);
    b.setPadding(p, p, p, p);
  }

  static ImageButton button(
      Context c, int icon, int fill, int ink, String name, View.OnClickListener tap) {
    Disc b = new Disc(c);
    b.setSoundEffectsEnabled(false);
    b.setHapticFeedbackEnabled(false);
    b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
    int pad = dp(c, 12);
    b.setPadding(pad, pad, pad, pad);
    b.setStateListAnimator(null);
    tint(b, icon, fill, ink, name);
    b.setOnClickListener(tap);
    return b;
  }

  static void position(View v, int w, int h, float cx, float cy, float width, float height) {
    int x = Math.round(w * width), y = Math.round(h * height);
    int l = Math.round(w * cx - x / 2f), t = Math.round(h * cy - y / 2f);
    if (v.getLayoutParams() instanceof FrameLayout.LayoutParams) {
      FrameLayout.LayoutParams prev = (FrameLayout.LayoutParams) v.getLayoutParams();
      if (prev.width == x && prev.height == y && prev.leftMargin == l && prev.topMargin == t)
        return;
    }
    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(x, y);
    lp.leftMargin = l;
    lp.topMargin = t;
    v.setLayoutParams(lp);
  }

  static void autosize(TextView t, int min, int max) {
    t.setAutoSizeTextTypeUniformWithConfiguration(
        min, max, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
  }

  /** On Android 13+ system Back can bypass the legacy Activity callback. */
  static void back(android.app.Activity host, Runnable handle) {
    if (android.os.Build.VERSION.SDK_INT >= 33) {
      host.getOnBackInvokedDispatcher()
          .registerOnBackInvokedCallback(
              android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, handle::run);
    }
  }

  static void appear(View v) {
    if (!ValueAnimator.areAnimatorsEnabled() || !v.isAttachedToWindow()) return;
    v.animate().cancel();
    v.setAlpha(.36f);
    v.setTranslationY(dp(v.getContext(), 4));
    v.animate().alpha(1f).translationY(0).setDuration(155).setInterpolator(EASE).start();
  }
}
