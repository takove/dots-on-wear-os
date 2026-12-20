package dev.takove.wristdots;

import static dev.takove.wristdots.Ui.*;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.widget.*;

/** Replaces the portrait temporarily. Mute and hang-up never move while adjusting. */
final class VolumePanel extends FrameLayout {
  private final ImageButton minus, plus;
  private final TextView number, remember;
  private final Meter meter;
  private final Runnable refresh, dismiss;
  private int owner, value, ceiling, saved;

  private final class Meter extends View {
    final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);

    Meter(Context context) {
      super(context);
    }

    @Override
    protected void onDraw(Canvas c) {
      if (ceiling == 0) return;
      float step = getWidth() / (float) ceiling;
      float radius = getHeight() * .33f;
      for (int i = 0; i < ceiling; i++) {
        ink.setColor(i < value ? MINT : 0xff393a40);
        c.drawRoundRect(
            step * i + 1.3f, 0, step * (i + 1) - 1.3f, getHeight(), radius, radius, ink);
      }
    }
  }

  VolumePanel(Context context, Runnable refresh) {
    super(context);
    this.refresh = refresh;
    dismiss =
        () -> {
          hidePanel();
          refresh.run();
        };
    minus =
        button(
            context,
            R.drawable.ic_decrease,
            DARK,
            WHITE,
            Words.say("Volume down", "Bajar volumen"),
            v -> step(-1));
    plus =
        button(
            context,
            R.drawable.ic_increase,
            DARK,
            WHITE,
            Words.say("Volume up", "Subir volumen"),
            v -> step(1));
    number = text(context, "", 22, WHITE);
    number.setFontFeatureSettings("tnum");
    number.setSingleLine(true);
    autosize(number, 16, 22);
    number.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
    meter = new Meter(context);
    remember = text(context, "", 13, WHITE);
    remember.setSingleLine(true);
    autosize(remember, 10, 13);
    remember.setClickable(true);
    remember.setFocusable(true);
    remember.setHapticFeedbackEnabled(false);
    remember.setContentDescription(Words.say("Remember volume", "Recordar volumen"));
    remember.setOnClickListener(
        v -> {
          if (owner != CallService.view().id) return;
          CallService.saveLevel();
          update();
          scheduleHide();
        });
    for (View child : new View[] {minus, plus, number, meter, remember}) addView(child);
    addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or_, ob) -> {
          if (r - l == or_ - ol && b - t == ob - ot) return;
          int w = r - l, h = b - t;
          position(minus, w, h, .205f, .338f, .24f, .24f);
          position(plus, w, h, .795f, .338f, .24f, .24f);
          position(number, w, h, .5f, .314f, .345f, .148f);
          position(meter, w, h, .5f, .411f, .345f, .026f);
          position(remember, w, h, .5f, .554f, .546f, .17f);
        });
    setVisibility(GONE);
  }

  boolean showing() {
    return getVisibility() == VISIBLE;
  }

  void hidePanel() {
    removeCallbacks(dismiss);
    setVisibility(GONE);
    owner = 0;
  }

  private void scheduleHide() {
    removeCallbacks(dismiss);
    android.view.accessibility.AccessibilityManager am =
        getContext().getSystemService(android.view.accessibility.AccessibilityManager.class);
    int flags =
        android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS
            | android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT;
    postDelayed(dismiss, am.getRecommendedTimeoutMillis(5800, flags));
  }

  void toggle() {
    if (showing()) {
      hidePanel();
      refresh.run();
      return;
    }
    if (CallService.callLevel() < 1) return;
    owner = CallService.view().id;
    setVisibility(VISIBLE);
    update();
    scheduleHide();
    refresh.run();
    appear(this);
  }

  void step(int direction) {
    if (!showing()) toggle();
    if (!showing() || owner != CallService.view().id) return;
    CallService.changeLevel(direction);
    update();
    scheduleHide();
  }

  void update() {
    if (!showing()) return;
    int current = CallService.callLevel(),
        max = CallService.maxLevel(),
        chosen = CallService.savedLevel();
    if (owner != CallService.view().id || current < 1 || max < 1) {
      hidePanel();
      return;
    }
    if (value == current && ceiling == max && saved == chosen) return;
    value = current;
    ceiling = max;
    saved = chosen;
    number.setText(value + " / " + ceiling);
    number.setContentDescription(Words.say("Volume ", "Volumen ") + value + " de " + ceiling);
    minus.setEnabled(value > 1);
    minus.setAlpha(value > 1 ? 1f : .38f);
    plus.setEnabled(value < ceiling);
    plus.setAlpha(value < ceiling ? 1f : .38f);
    meter.invalidate();
    boolean selected = value == saved;
    remember.setText(
        selected
            ? Words.say("✓ Saved", "✓ Guardado")
            : Words.say("Remember ", "Recordar ") + value);
    remember.setTextColor(selected ? MINT : WHITE);
    remember.setBackground(surface(getContext(), selected ? 0xff102b20 : DARK, 0));
    remember.setEnabled(!selected);
  }
}
