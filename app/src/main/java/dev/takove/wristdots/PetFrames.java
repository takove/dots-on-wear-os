package dev.takove.wristdots;

import android.graphics.*;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;

/**
 * Keep a small, fixed set of poses from a user-selected transparent 8-column pet sheet. Each cell
 * uses the same origin and scale, including when its silhouette changes.
 */
final class PetFrames {
  static final String KEY = "portrait.motion.v1";
  private static final int[] ROWS = {0, 6, 7, 8};
  static final int SIDE = 192;
  private static final int LIMIT = 512 * 1024;

  static Bitmap extract(Bitmap sheet) {
    Rect[][] boxes = new Rect[4][6];
    Rect bounds = new Rect();
    boolean animated = false;
    for (int r = 0; r < 4; r++) {
      int found = 0;
      for (int f = 0; f < 6; f++) {
        Rect box = Portraits.ink(sheet, f, ROWS[r]);
        if (box == null) continue;
        found++;
        box.offset(-192 * f, -208 * ROWS[r]);
        bounds.union(box);
        boxes[r][f] = box;
      }
      if (r == 0 && boxes[0][0] == null) return null;
      animated |= found > 1;
    }
    if (!animated) return null;
    Bitmap atlas = Bitmap.createBitmap(6 * SIDE, 4 * SIDE, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(atlas);
    Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    float scale = (SIDE - 4f) / Math.max(bounds.width(), bounds.height());
    for (int r = 0; r < 4; r++)
      for (int f = 0; f < 6; f++) {
        int row = boxes[r][0] == null ? 0 : r;
        int col = f;
        while (col > 0 && boxes[row][col] == null) col--;
        Rect box = boxes[row][col];
        float x = f * SIDE + SIDE * .5f - bounds.exactCenterX() * scale;
        float y = r * SIDE + SIDE * .5f - bounds.exactCenterY() * scale;
        RectF dst =
            new RectF(
                x + box.left * scale,
                y + box.top * scale,
                x + box.right * scale,
                y + box.bottom * scale);
        Rect src = new Rect(box);
        src.offset(col * 192, ROWS[row] * 208);
        canvas.drawBitmap(sheet, src, dst, paint);
      }
    return atlas;
  }

  static String encode(Bitmap atlas) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (int quality : new int[] {94, 78, 50}) {
      out.reset();
      if (!atlas.compress(Bitmap.CompressFormat.WEBP_LOSSY, quality, out)) throw new IOException();
      if (out.size() <= LIMIT) {
        byte[] raw = out.toByteArray();
        try {
          return Base64.encodeToString(Vault.seal(KEY, raw), Base64.NO_WRAP);
        } finally {
          Arrays.fill(raw, (byte) 0);
        }
      }
    }
    throw new IOException();
  }

  static Bitmap decode(String sealed) {
    if (sealed == null || sealed.isEmpty() || sealed.length() > 2 * LIMIT) return null;
    try {
      byte[] raw = Vault.open(KEY, Base64.decode(sealed, Base64.NO_WRAP));
      try {
        Bitmap b = BitmapFactory.decodeByteArray(raw, 0, raw.length);
        if (b != null && b.getWidth() == 6 * SIDE && b.getHeight() == 4 * SIDE) return b;
      } finally {
        Arrays.fill(raw, (byte) 0);
      }
    } catch (Exception ignored) {
      /* keep the separately encrypted still usable */
    }
    return null;
  }
}
