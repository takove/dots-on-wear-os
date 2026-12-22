package dev.takove.wristdots;

import android.content.Context;
import android.graphics.*;
import java.io.*;
import java.util.Locale;

/** Exercise the exact production drawing code with deterministic, offline samples. */
final class ReactionChecks {
  private int count;

  private void check(boolean ok, String message) {
    if (!ok) throw new AssertionError(message);
    count++;
  }

  int run(Context context) throws Exception {
    PosePainter painter = new PosePainter();
    RectF dst = new RectF(92, 92, 304, 304);
    for (int i = 0; i < DotStyle.ART.length; i++) {
      String name = DotStyle.NAME[i].toLowerCase(Locale.ROOT);
      Bitmap still = DotStyle.bitmap(context, DotStyle.ART[i]);
      try (InputStream in = context.getAssets().open("rig_" + name + ".webp")) {
        Bitmap rig = BitmapFactory.decodeStream(in);
        check(
            rig != null && rig.getWidth() == 800 && rig.getHeight() == 800,
            "Load layers for " + name);
        Reaction p = new Reaction();
        Bitmap strip = Bitmap.createBitmap(396 * 4, 396, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(strip);
        canvas.drawColor(Color.BLACK);
        int col = 0;
        for (int mode : new int[] {Reaction.IDLE, Reaction.LISTEN, Reaction.SPEAK, Reaction.WAIT}) {
          for (int time = 0; time <= 380; time += 38) p.update(col * 458 + time, mode, .82f, true);
          canvas.save();
          canvas.translate(396 * col, 0);
          painter.draw(canvas, still, rig, i, p, mode, dst, false);
          canvas.restore();
          col++;
        }
        int difference = 0;
        for (int x = 118; x < 278; x++)
          for (int y = 132; y < 245; y++) {
            if (strip.getPixel(396 + x, y) != strip.getPixel(792 + x, y)) difference++;
          }
        check(difference > 350, "Expression changed inside portrait for " + name);
        try (OutputStream file =
            context.openFileOutput("reaction-" + name + ".png", Context.MODE_PRIVATE)) {
          strip.compress(Bitmap.CompressFormat.PNG, 100, file);
        }
        strip.recycle();
        rig.recycle();
      }
    }
    return count;
  }
}
