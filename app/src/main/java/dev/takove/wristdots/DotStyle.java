package dev.takove.wristdots;

import static dev.takove.wristdots.Ui.*;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;

/** The choice is local. It never changes which assistant receives a message. */
final class DotStyle {
  static final int CAT = 6;
  static final int[] ART = {
    R.drawable.lime,
    R.drawable.pearl,
    R.drawable.tide,
    R.drawable.bloom,
    R.drawable.ember,
    R.drawable.nova,
    R.drawable.pip
  };
  static final String[] NAME = {"Lime", "Pearl", "Tide", "Bloom", "Ember", "Nova", "Pip"};
  static final int[] PALETTE = {
    0xffc6fa69, 0xfff0e8fe, 0xff83d6ff, 0xffffa3ce, 0xffffcd69, 0xffc7b2ff, 0xff8ae9dd
  };
  static final int[] HERO = {-4, 63, 404, 404};
  static final int GLASS_OVER = 0x58160e1a;
  static final int BUTTON = 0xd32b2c30;

  static int current(Context c) {
    int i = c.getSharedPreferences("appearance", Context.MODE_PRIVATE).getInt("style", 0);
    return i >= 0 && i < ART.length ? i : 0;
  }

  static void set(Context c, int i) {
    if (i < 0 || i >= ART.length) return;
    c.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().putInt("style", i).apply();
  }

  static int actionText(int i) {
    return i == CAT ? WHITE : 0xff101115;
  }

  static int bubble(int i) {
    return i == CAT ? BUBBLE : PALETTE[i];
  }

  static int compact(int i) {
    return ART[i];
  }

  private static final android.util.LruCache<Integer, Bitmap> assets =
      new android.util.LruCache<Integer, Bitmap>(2400) {
        protected int sizeOf(Integer k, Bitmap b) {
          return Math.max(1, b.getByteCount() / 1024);
        }
      };

  static Bitmap bitmap(Context c, int res) {
    Bitmap b = assets.get(res);
    if (b == null) {
      b = BitmapFactory.decodeResource(c.getResources(), res);
      if (b != null) assets.put(res, b);
    }
    return b;
  }

  static final class Picker extends FrameLayout {
    final TextView label;
    final ImageButton[] items = new ImageButton[ART.length];

    Picker(Context c, java.util.function.IntConsumer listener) {
      super(c);
      setBackgroundColor(BG);
      setClickable(true);
      setSoundEffectsEnabled(false);
      setAccessibilityPaneTitle(Words.say("Choose a look", "Aspecto de tu dot"));
      label = text(c, Words.say("Your dot", "Tu dot"), 15, WHITE);
      addView(label);
      final int chosen = current(c);
      for (int i = 0; i < items.length; i++) {
        int ix = i;
        ImageButton v = new ImageButton(c, null, 0);
        items[i] = v;
        addView(v);
        v.setContentDescription(
            NAME[i] + (i == chosen ? Words.say(", selected", ", seleccionado") : ""));
        v.setSelected(i == chosen);
        v.setFocusable(true);
        v.setSoundEffectsEnabled(false);
        v.setHapticFeedbackEnabled(false);
        v.setOnClickListener(b -> listener.accept(ix));
        v.setImageBitmap(bitmap(c, compact(i)));
        GradientDrawable back = pill(0xff1d1e21, 999);
        if (chosen == i) back.setStroke(dp(c, 1.7f), PALETTE[i]);
        v.setBackground(back);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pad = dp(c, i == 0 ? 6 : 4);
        v.setPadding(pad, pad, pad, pad);
      }
      addOnLayoutChangeListener(
          (v, l, t, r, b, ol, ot, or, ob) -> {
            int w = r - l, h = b - t;
            if (w == or - ol && h == ob - ot) return;
            position(label, w, h, .50f, .112f, .49f, .104f);
            // Honeycomb layout stays away from the clipped corners of round screens.
            for (int i = 0; i < items.length; i++) {
              int row = i < 2 ? 0 : i < 5 ? 1 : 2;
              float cx =
                  row == 1 ? .5f + (i - 3) * .268f : .5f + ((i < 2 ? i : i - 5) - .5f) * .272f;
              position(items[i], w, h, cx, .292f + row * .256f, .246f, .246f);
            }
          });
    }
  }
}
