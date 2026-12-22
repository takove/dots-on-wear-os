package dev.takove.wristdots;

import android.graphics.*;

/** Re-composite the authored body, secondary detail, lids and jaw without allocating per frame. */
final class PosePainter {
  static final int PLAYBACK = 0xffc8adff, MICROPHONE = 0xff63edba;
  private static final int[] LIP = {201, 201, 210, 198, 223, 201, 226};
  private final Paint bitmap = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Rect cell = new Rect();
  private final RectF dest = new RectF();

  private void layer(Canvas c, Bitmap rig, int sx, int sy, int w, int h, float x, float y) {
    cell.set(sx, sy, sx + w, sy + h);
    dest.set(x, y, x + w, y + h);
    c.drawBitmap(rig, cell, dest, bitmap);
  }

  private void detail(Canvas c, Bitmap rig, int style, Reaction p) {
    c.save();
    if (style == 0) c.rotate(-p.detail * .55f, 200, 88);
    if (style == 1) c.translate(0, -p.detail * 1.8f);
    if (style == 2) c.rotate(p.detail * .66f, 200, 205);
    if (style == 3) c.translate(p.eyesX * .54f, p.eyesY * .7f);
    if (style == 4) c.translate(0, -p.detail * .75f);
    if (style == 5) c.rotate(-p.detail * .32f, 200, 226);
    if (style == 6) c.translate(p.eyesX * .7f, p.eyesY * .6f - p.detail * .35f);
    layer(c, rig, 400, 0, 400, 400, 0, 0);
    c.restore();
  }

  private void character(Canvas c, Bitmap rig, int style, Reaction p) {
    c.translate(0, p.rise);
    c.rotate(p.tilt, 200, 258);
    boolean behind = style == 0 || style == 2 || style == 4;
    if (behind) detail(c, rig, style, p);
    layer(c, rig, 0, 0, 400, 400, 0, 0);
    if (!behind && style != 5) detail(c, rig, style, p);
    c.save();
    c.translate(p.eyesX, p.eyesY);
    c.scale(1, p.eyeScale, 200, 165);
    layer(c, rig, 0, 400 + 132 * p.eye, 400, 132, 0, 99);
    c.restore();
    layer(
        c,
        rig,
        400 + 100 * (p.mouth % 4),
        400 + 100 * (p.mouth / 4),
        100,
        100,
        150 + p.eyesX * .56f,
        LIP[style] - 40 + p.eyesY * .5f);
    if (style == 5) detail(c, rig, style, p);
  }

  // Inward mint bars when the wearer speaks. Outward lilac bars on playback.
  private void meter(Canvas c, Reaction p, boolean speaker, boolean compact) {
    paint.setColor(speaker ? PLAYBACK : MICROPHONE);
    paint.setAlpha(24);
    c.drawCircle(200, 200, 192 + p.level * 18, paint);
    paint.setAlpha(15);
    c.drawCircle(200, 200, 211 + p.level * 16, paint);
    if (compact) {
      // Preserve the space around the adjacent read-aloud label.
      paint.setStyle(Paint.Style.STROKE);
      paint.setStrokeWidth(12);
      paint.setAlpha(72 + (int) (p.level * 165));
      c.drawCircle(200, 200, 199 + p.level * 16, paint);
      paint.setStyle(Paint.Style.FILL);
      return;
    }
    for (int k = 0; k < 4; k++) {
      float value = p.history[speaker ? k : 3 - k];
      float x = 244 + 32 * k, h = 10 + (k == 1 ? 81 : k == 2 ? 55 : k == 0 ? 44 : 33) * value;
      paint.setAlpha((int) (116 + 111 * value) - k * 12);
      for (int side = -1; side <= 1; side += 2)
        c.drawRoundRect(200 + side * x - 9, 200 - h, 200 + side * x + 9, 200 + h, 10, 10, paint);
    }
  }

  void draw(
      Canvas c,
      Bitmap still,
      Bitmap layers,
      int style,
      Reaction p,
      int mode,
      RectF box,
      boolean compact) {
    c.save();
    c.translate(box.left, box.top);
    c.scale(box.width() / 400f, box.height() / 400f);
    if (mode == Reaction.LISTEN || mode == Reaction.SPEAK)
      meter(c, p, mode == Reaction.SPEAK, compact);
    if (layers != null && style < DotStyle.ART.length) character(c, layers, style, p);
    else if (layers != null && style == Portraits.MY) {
      c.translate(0, p.rise * .77f);
      c.rotate(p.tilt * .65f, 200, 290);
      int n = PetFrames.SIDE;
      cell.set(p.frame * n, p.row * n, (p.frame + 1) * n, (p.row + 1) * n);
      dest.set(0, 0, 400, 400);
      c.drawBitmap(layers, cell, dest, bitmap);
    } else {
      // Linked portraits and single-frame photographs always stay still.
      dest.set(0, 0, 400, 400);
      c.drawBitmap(still, null, dest, bitmap);
    }
    c.restore();
  }
}
