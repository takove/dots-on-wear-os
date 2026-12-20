package dev.takove.wristdots;

import static dev.takove.wristdots.Ui.*;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.*;

/** Single-pass header. A waiting indicator represents a receipt, never an inferred typing state. */
final class ChatHeading extends View {
  private long minute = -1;
  private String reading = "";

  private void syncTime() {
    long now = System.currentTimeMillis();
    if (now / 60000 == minute) return;
    minute = now / 60000;
    reading =
        new java.text.SimpleDateFormat(
                android.text.format.DateFormat.is24HourFormat(getContext()) ? "HH:mm" : "h:mm",
                java.util.Locale.getDefault())
            .format(new java.util.Date(now));
  }

  private final Runnable refreshClock =
      new Runnable() {
        public void run() {
          if (!isAttachedToWindow() || getWindowVisibility() != VISIBLE || !main) return;
          syncTime();
          fit(getWidth(), getHeight());
          invalidate();
          scheduleClock();
        }
      };

  private void scheduleClock() {
    removeCallbacks(refreshClock);
    if (main && isAttachedToWindow() && getWindowVisibility() == VISIBLE)
      postDelayed(refreshClock, 60070 - System.currentTimeMillis() % 60000);
  }

  @Override
  protected void onWindowVisibilityChanged(int value) {
    super.onWindowVisibilityChanged(value);
    minute = -1;
    if (value == VISIBLE && main) {
      syncTime();
      fit(getWidth(), getHeight());
      invalidate();
    }
    scheduleClock();
  }

  @Override
  protected void onDetachedFromWindow() {
    removeCallbacks(refreshClock);
    super.onDetachedFromWindow();
  }

  private final TextPaint type = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
  private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
  private final Path arrow = new Path();
  private final float gap, indicator, dropSize;
  private String label = "", base = "", caption = "";
  private boolean main, menu, pending, ok;
  private boolean phone = true;

  void besidePhone(boolean yes) {
    if (phone == yes) return;
    phone = yes;
    fit(getWidth(), getHeight());
    invalidate();
  }

  private float start, left, baseline;

  ChatHeading(Context c) {
    super(c);
    setClickable(true);
    setFocusable(true);
    setSoundEffectsEnabled(false);
    setHapticFeedbackEnabled(false);
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
    type.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    gap = dp(c, 2);
    indicator = dp(c, 13);
    dropSize = dp(c, 12);
    ink.setStrokeWidth(Math.max(1, dp(c, 1.2f)));
    ink.setStrokeJoin(Paint.Join.ROUND);
    ink.setStrokeCap(Paint.Cap.ROUND);
    setText(Profile.name());
  }

  @Override
  public void setPressed(boolean pressed) {
    super.setPressed(pressed);
    invalidate();
  }

  @Override
  public CharSequence getAccessibilityClassName() {
    return "android.widget.Button";
  }

  void setText(String value) {
    if (value == null || value.equals(label)) return;
    label = value;
    base = value.replace(" ▾", "");
    main = base.startsWith(Profile.name() + " · ") || base.equals(Profile.name());
    if (main) syncTime();
    scheduleClock();
    pending =
        base.equals(Words.say("Waiting", "Esperando"))
            || base.equals(Words.say("Sending…", "Enviando…"))
            || base.equals(Words.say("Confirming…", "Confirmando…"));
    menu = value.endsWith(" ▾");
    ok =
        base.equals(Words.say("Sent", "Enviado"))
            || base.equals(Words.say("Draft saved", "Borrador guardado"));
    type.setColor(
        base.startsWith(Words.say("No ", "Sin "))
                || base.contains(Words.say("Not sent", "No enviado"))
            ? 0xffffc479
            : ok ? MINT : WHITE);
    setContentDescription(
        base
            + (menu
                ? Words.say(
                    ". Switch chats. Hold to refresh.",
                    ". Cambiar chat. Mantén pulsado para actualizar.")
                : ""));
    fit(getWidth(), getHeight());
    invalidate();
  }

  private float sp(float n) {
    return TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, n, getResources().getDisplayMetrics());
  }

  @Override
  protected void onSizeChanged(int w, int h, int ow, int oh) {
    fit(w, h);
  }

  private void fit(int w, int h) {
    if (w <= 1 || h <= 1) return;
    float before = pending || ok ? indicator + gap : 0;
    float after = menu ? dropSize : 0;
    // Keep the full tap target. Fit the status and chevron inside the upper chord.
    float safe = phone ? w * .978f : w * .88f;
    float available = Math.max(1, safe - before - after - 1);
    type.setTextSize(sp(main ? 17 : 13));
    String shown =
        main
            ? reading
            : base.equals(Words.say("Draft saved", "Borrador guardado"))
                ? Words.say("Saved", "Guardado")
                : base.equals(Words.say("Your dot replied", "Tu dot respondió"))
                    ? (type.measureText(Words.say("Replied", "Respondió")) < available - 5
                        ? Words.say("Replied", "Respondió")
                        : Words.say("New", "Nuevo"))
                    : base;
    float width = type.measureText(shown);
    if (width > available || type.descent() - type.ascent() > h * .76f) {
      float scale =
          Math.min(
              Math.max(1, available - 2) / Math.max(1, width),
              h * .76f / (type.descent() - type.ascent()));
      type.setTextSize(Math.max(sp(9.5f), type.getTextSize() * scale));
    }
    for (int i = 0;
        i < 3 && type.measureText(shown) > available - 1 && type.getTextSize() > sp(9.5f);
        i++) type.setTextSize(Math.max(sp(9.5f), type.getTextSize() - 1.2f));
    caption = TextUtils.ellipsize(shown, type, available, TextUtils.TruncateAt.END).toString();
    width = type.measureText(caption);
    float used = before + after + width;
    // Keep the clock centred on the dial. Longer statuses can move left
    // into the free area without painting under the phone's touch target.
    float centerShift =
        !phone
            ? 0
            : Math.min(
                getResources().getDisplayMetrics().widthPixels * .056f,
                Math.max(0, (safe - used) * .5f));
    start = (w - used) * .5f + centerShift;
    left = start + before;
    baseline = (h - type.ascent() - type.descent()) * .5f;
    float x = left + width + dropSize * .57f,
        y = h * .5f,
        dx = dropSize * .19f,
        dy = dropSize * .092f;
    arrow.rewind();
    if (menu) {
      arrow.moveTo(x - dx, y - dy);
      arrow.lineTo(x, y + dy);
      arrow.lineTo(x + dx, y - dy);
    } else if (ok) {
      arrow.moveTo(start + indicator * .17f, y);
      arrow.lineTo(start + indicator * .4f, y + indicator * .2f);
      arrow.lineTo(start + indicator * .84f, y - indicator * .24f);
    }
  }

  @Override
  protected void onDraw(Canvas c) {
    ink.setStyle(Paint.Style.FILL);
    ink.setAlpha(isPressed() ? 160 : 255);
    if (pending) drawWait(this, ink, c, start, indicator, getHeight() * .5f);
    type.setAlpha(isPressed() ? 170 : 255);
    c.drawText(caption, left, baseline, type);
    if (menu || ok) {
      ink.setStyle(Paint.Style.STROKE);
      ink.setColor(ok ? MINT : SOFT);
      c.drawPath(arrow, ink);
    }
  }

  private static void drawWait(View v, Paint p, Canvas c, float left, float w, float y) {
    boolean motion = ValueAnimator.areAnimatorsEnabled();
    int k = motion ? (int) (SystemClock.uptimeMillis() / 300 % 3) : 1;
    p.setColor(LILAC);
    for (int i = 0; i < 3; i++) {
      p.setAlpha(i == k ? 250 : 110);
      c.drawCircle(left + (i + .5f) * w / 3, y, w * .09f, p);
    }
    if (v.isShown() && motion && v.getWindowVisibility() == VISIBLE) v.postInvalidateDelayed(295);
  }

  static final class Dots extends View {
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);

    Dots(Context c) {
      super(c);
      setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override
    protected void onDraw(Canvas c) {
      drawWait(this, ink, c, 0, getWidth(), getHeight() * .5f);
    }
  }
}
