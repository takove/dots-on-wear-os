package dev.takove.wristdots;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** All glyphs are drawn on a 24-unit grid. */
@android.annotation.SuppressLint(
    "ViewConstructor") // Programmatic glyph only. Never inflated from XML.
final class Symbol extends View {
  private final Path a = new Path();
  private final String name;
  private final int bg, fg;
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

  Symbol(Context c, String symbol, String label, int bg, int fg) {
    super(c);
    name = symbol;
    this.bg = bg;
    this.fg = fg;
    setContentDescription(label);
    setFocusable(true);
    setSoundEffectsEnabled(false);
    setAccessibilityDelegate(
        new AccessibilityDelegate() {
          @Override
          public void onInitializeAccessibilityNodeInfo(
              View v, android.view.accessibility.AccessibilityNodeInfo n) {
            super.onInitializeAccessibilityNodeInfo(v, n);
            n.setClassName("android.widget.Button");
          }
        });
  }

  @Override
  protected void drawableStateChanged() {
    super.drawableStateChanged();
    invalidate();
  }

  private void line(Canvas c, float a, float b, float x, float y) {
    c.drawLine(a, b, x, y, p);
  }

  @Override
  protected void onDraw(Canvas c) {
    float w = getWidth(), h = getHeight(), size = Math.min(w, h);
    c.translate(w / 2, h / 2);
    p.setStyle(Paint.Style.FILL);
    p.setColor(bg);
    c.drawCircle(0, 0, size * (isPressed() ? .39f : .435f), p);
    if (isFocused() && !isInTouchMode()) {
      p.setStyle(Paint.Style.STROKE);
      p.setColor(Pad.ICE);
      p.setStrokeWidth(3);
      c.drawCircle(0, 0, size * .48f, p);
    }
    float scale = size / (isPressed() ? 51 : 47);
    c.scale(scale, scale);
    c.translate(-12, -12);
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(1.95f);
    p.setColor(fg);
    p.setStrokeCap(Paint.Cap.ROUND);
    p.setStrokeJoin(Paint.Join.ROUND);
    a.rewind();
    switch (name) {
      case "mic":
        c.drawRoundRect(9, 3, 15, 14, 3, 3, p);
        c.drawArc(5, 4, 19, 18, 0, 180, false, p);
        line(c, 12, 18, 12, 21);
        break;
      case "edit":
        c.drawRoundRect(2, 5, 22, 19, 2, 2, p);
        for (int x = 6; x < 21; x += 4) {
          c.drawPoint(x, 9, p);
          c.drawPoint(x, 12, p);
        }
        line(c, 8, 15.5f, 16, 15.5f);
        break;
      case "list":
        c.drawRoundRect(4, 3.5f, 20, 20.5f, 3, 3, p);
        line(c, 8, 8, 16, 8);
        line(c, 8, 12, 16, 12);
        line(c, 8, 16, 12, 16);
        break;
      case "close":
        line(c, 6, 6, 18, 18);
        line(c, 6, 18, 18, 6);
        break;
      case "save":
        line(c, 4, 12, 10, 18);
        line(c, 10, 18, 20, 6);
        break;
      case "send":
        line(c, 12, 4, 12, 20);
        line(c, 4, 12, 12, 4);
        line(c, 20, 12, 12, 4);
        break;
      case "back":
        line(c, 4, 12, 20, 12);
        line(c, 11, 5, 4, 12);
        line(c, 11, 19, 4, 12);
        break;
      case "play":
        p.setStyle(Paint.Style.FILL);
        a.moveTo(7, 3);
        a.lineTo(20, 12);
        a.lineTo(7, 21);
        a.close();
        c.drawPath(a, p);
        break;
      case "stop":
        p.setStyle(Paint.Style.FILL);
        c.drawRoundRect(5, 5, 19, 19, 2, 2, p);
        break;
      case "listen":
        a.moveTo(3, 9);
        a.lineTo(7, 9);
        a.lineTo(12, 5);
        a.lineTo(12, 19);
        a.lineTo(7, 15);
        a.lineTo(3, 15);
        a.close();
        c.drawPath(a, p);
        c.drawArc(10, 8, 17, 16, -54, 108, false, p);
        c.drawArc(6, 4, 21, 20, -47, 94, false, p);
        break;
      case "delete":
        line(c, 5, 6, 19, 6);
        line(c, 10, 3, 14, 3);
        c.drawRoundRect(7, 6, 17, 20, 1.8f, 1.8f, p);
        line(c, 12, 10, 12, 16);
        break;
      case "sync":
        c.drawArc(4, 4, 20, 20, -80, 298, false, p);
        line(c, 5.5f, 7.3f, 5.5f, 3);
        line(c, 5.5f, 7.3f, 10, 7.3f);
        break;
    }
  }
}
