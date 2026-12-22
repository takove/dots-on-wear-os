package dev.takove.wristdots;

import static dev.takove.wristdots.Ui.*;
import static dev.takove.wristdots.Words.say;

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
  static final String[] NAME = {
    "Lime",
    "Pearl",
    "Tide",
    "Bloom",
    "Ember",
    "Nova",
    "Pip",
    "Felipe",
    "Blossie",
    "Iggy",
    "Todd",
    "Alfred",
    "Jojo",
    "My picture"
  };
  static final int[] PALETTE = {
    0xffc6fa69, 0xfff0e8fe, 0xff83d6ff, 0xffffa3ce, 0xffffcd69, 0xffc7b2ff, 0xff8ae9dd,
    0xff77c9ff, 0xfff1f0ea, 0xffff91e8, 0xffd1fa62, 0xffffd752, 0xffffa5e9, 0xffb8e6f1
  };
  private static final int[] HERO = {-4, 63, 404, 404};
  private static final int[][] IMPORTED = {
    {24, 79, 348, 348},
    {3, 62, 390, 390},
    {35, 75, 326, 326},
    {33, 87, 330, 330},
    {45, 78, 306, 306},
    {-5, 38, 406, 406},
    {51, 82, 294, 294}
  };
  static final int GLASS_OVER = 0x9b160e1a;
  static final int BUTTON = 0xd32b2c30;

  static int[] hero(int i) {
    return i < ART.length ? HERO : IMPORTED[i - ART.length];
  }

  static String name(int i) {
    return i == Portraits.MY ? say("My picture", "Mi imagen") : NAME[i];
  }

  static int current(Context c) {
    int i = c.getSharedPreferences("appearance", Context.MODE_PRIVATE).getInt("style", 0);
    return Portraits.installed(c, i) ? i : 0;
  }

  static int next(Context c, int direction) {
    int i = current(c);
    do {
      i = (i + (direction > 0 ? 1 : -1) + NAME.length) % NAME.length;
    } while (!Portraits.installed(c, i));
    return i;
  }

  static void set(Context c, int i) {
    if (!Portraits.installed(c, i)) return;
    c.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        .edit()
        .putInt("style", i)
        .putLong("updated", System.currentTimeMillis())
        .apply();
    PortraitComplication.refresh(c);
  }

  static int actionText(int i) {
    return i == CAT ? WHITE : 0xff101115;
  }

  static int bubble(int i) {
    return i == CAT ? BUBBLE : PALETTE[i];
  }

  static int compact(int i) {
    return i < ART.length ? ART[i] : -i;
  }

  private static final android.util.LruCache<Integer, Bitmap> assets =
      new android.util.LruCache<Integer, Bitmap>(3000) {
        protected int sizeOf(Integer k, Bitmap b) {
          return Math.max(1, b.getByteCount() / 1024);
        }
      };

  static synchronized void forgetImports() {
    PetScene.forget();
    for (int i = ART.length; i < NAME.length; i++) assets.remove(-i);
  }

  static synchronized Bitmap bitmap(Context c, int res) {
    Bitmap b = assets.get(res);
    if (b == null) {
      b = res < 0 ? Portraits.load(c, -res) : BitmapFactory.decodeResource(c.getResources(), res);
      if (b != null) assets.put(res, b);
      else if (res < 0) return bitmap(c, ART[0]);
    }
    return b;
  }

  static final class Picker extends FrameLayout {
    private final TextView label;
    private final ImageButton[] items = new ImageButton[ART.length];
    private final java.util.function.IntConsumer listener;
    private final boolean dots, mine;
    private boolean imported;

    Picker(Context c, java.util.function.IntConsumer listener) {
      super(c);
      this.listener = listener;
      setBackgroundColor(BG);
      setClickable(true);
      setSoundEffectsEnabled(false);
      setAccessibilityPaneTitle(say("Choose a look", "Aspecto de tu dot"));
      dots = Portraits.hasDots(c);
      mine = Portraits.hasMine(c);
      label = text(c, say("Your dot", "Tu dot"), 14, WHITE);
      label.setSingleLine(true);
      label.setAutoSizeTextTypeUniformWithConfiguration(
          10, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
      addView(label);
      if (dots || mine) {
        label.setBackground(pill(0xff26272b, 999));
        label.setFocusable(true);
        label.setOnClickListener(v -> show(!imported));
      }
      for (int i = 0; i < items.length; i++) {
        ImageButton v = new ImageButton(c, null, 0);
        items[i] = v;
        addView(v);
        v.setFocusable(true);
        v.setSoundEffectsEnabled(false);
        v.setHapticFeedbackEnabled(false);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
      }
      show(current(c) >= ART.length);
      addOnLayoutChangeListener(
          (v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) arrange(r - l, b - t);
          });
    }

    private void show(boolean second) {
      Context c = getContext();
      imported = second;
      int chosen = current(c);
      if (dots || mine) {
        String other = second ? "WearDots" : dots ? "Dots" : say("My picture", "Mi imagen");
        label.setText(c.getString(R.string.look_page, other));
        label.setContentDescription(say("Show ", "Mostrar ") + other);
      }
      for (int i = 0; i < items.length; i++) {
        ImageButton v = items[i];
        int ix = i + (second ? ART.length : 0);
        v.setVisibility(!second || Portraits.installed(c, ix) ? VISIBLE : GONE);
        if (v.getVisibility() != VISIBLE) {
          v.setImageDrawable(null);
          v.setOnClickListener(null);
          continue;
        }
        v.setContentDescription(
            name(ix) + (ix == chosen ? say(", selected", ", seleccionado") : ""));
        v.setSelected(ix == chosen);
        v.setOnClickListener(b -> listener.accept(ix));
        v.setImageBitmap(bitmap(c, compact(ix)));
        GradientDrawable back = pill(0xff1d1e21, 999);
        if (chosen == ix) back.setStroke(dp(c, 1.7f), PALETTE[ix]);
        v.setBackground(back);
        int pad = dp(c, ix == 0 ? 6 : 4);
        v.setPadding(pad, pad, pad, pad);
      }
      if (getWidth() > 0) arrange(getWidth(), getHeight());
    }

    private void arrange(int w, int h) {
      position(label, w, h, .50f, .114f, .474f, .134f);
      for (int i = 0; i < items.length; i++) {
        if (items[i].getVisibility() != VISIBLE) continue;
        if (imported && !dots) {
          position(items[i], w, h, .5f, .54f, .595f, .595f);
          continue;
        }
        int row = i < 2 ? 0 : i < 5 ? 1 : 2;
        float cx = row == 1 ? .5f + (i - 3) * .268f : .5f + ((i < 2 ? i : i - 5) - .5f) * .272f;
        if (imported && !mine && row == 2) cx = .5f;
        position(items[i], w, h, cx, .315f + row * .253f, .24f, .24f);
      }
    }
  }
}
