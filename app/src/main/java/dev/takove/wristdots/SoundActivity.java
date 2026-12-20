package dev.takove.wristdots;

import static dev.takove.wristdots.Ui.*;

import android.app.Activity;
import android.content.*;
import android.media.AudioManager;
import android.os.Bundle;
import android.provider.Settings;
import android.view.*;
import android.widget.*;

/** Per-app levels and a temporary night setting. No sound is played on this page. */
public final class SoundActivity extends Activity {
  private LinearLayout column;
  private TextView night, alerts, description;
  private Levels voice, calls;
  private int minCall, maxCall;
  private final Runnable tick = this::refresh;

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    ReplyWait.prepare(this);
    AudioManager audio = getSystemService(AudioManager.class);
    minCall = Math.max(1, audio.getStreamMinVolume(AudioManager.STREAM_VOICE_CALL));
    maxCall = audio.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL);
    ScrollView scroll = new ScrollView(this);
    scroll.setBackgroundColor(BG);
    scroll.setSoundEffectsEnabled(false);
    scroll.setFocusable(true);
    scroll.setVerticalFadingEdgeEnabled(true);
    scroll.setFadingEdgeLength(dp(this, 12));
    scroll.setOnGenericMotionListener(
        (v, e) -> {
          if (e.getAction() != MotionEvent.ACTION_SCROLL) return false;
          float amount = e.getAxisValue(MotionEvent.AXIS_SCROLL);
          if (amount == 0) amount = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
          if (amount == 0) return false;
          scroll.smoothScrollBy(0, Math.round(-amount * dp(this, 39)));
          return true;
        });
    column = new LinearLayout(this);
    column.setOrientation(LinearLayout.VERTICAL);
    int w = getResources().getDisplayMetrics().widthPixels;
    int x = Math.round(w * .115f), y = Math.round(w * .145f);
    column.setPadding(x, y, x, y);
    scroll.addView(column, new ScrollView.LayoutParams(-1, -2));
    title(Words.say("Sound", "Sonido"), 17, WHITE, 0);
    night =
        option(
            Words.say("Night mode · 1 h", "Modo noche · 1 h"),
            v -> {
              boolean enable = !SoundPrefs.night(this);
              SoundPrefs.night(this, enable);
              refresh();
              night.announceForAccessibility(
                  enable
                      ? Words.say("Night mode on for one hour", "Modo noche durante una hora")
                      : Words.say("Night mode off", "Modo noche desactivado"));
            });
    alerts =
        option(
            Words.say("Alerts", "Avisos"),
            v -> {
              if (!ReplyWait.available(this)) {
                openSystem();
                return;
              }
              ReplyWait.setEnabled(this, !ReplyWait.enabled(this));
              refresh();
            });
    description = title("", 11, SOFT, 5);
    voice = new Levels(Words.say("Reading & notes", "Lectura y notas"), 1, SoundPrefs.STEPS);
    calls = new Levels(Words.say("Calls", "Llamadas"), minCall, maxCall);
    title(
        Words.say(
            "Night mode silences alerts and lowers the volume for an hour. Your levels return"
                + " automatically.",
            "El modo noche silencia los avisos y baja la voz por una hora. Después vuelven tus"
                + " niveles."),
        11,
        SOFT,
        9);
    option(Words.say("Watch settings", "Ajustes del reloj"), v -> openSystem());
    option(Words.say("Back", "Volver"), v -> finish());
    setContentView(scroll);
    Ui.back(this, this::finish);
    scroll.requestFocus();
  }

  private void openSystem() {
    try {
      startActivity(
          new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
              .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
    } catch (ActivityNotFoundException e) {
      alerts.setText(Words.say("Check alerts", "Revisa los avisos"));
    }
  }

  private void add(View v, int height, int top) {
    LinearLayout.LayoutParams p =
        new LinearLayout.LayoutParams(-1, height < 0 ? height : dp(this, height));
    p.topMargin = dp(this, top);
    column.addView(v, p);
  }

  private TextView title(String s, int size, int ink, int gap) {
    TextView t = text(this, s, size, ink);
    t.setLineSpacing(dp(this, 1), 1);
    add(t, -2, gap);
    return t;
  }

  private TextView option(String name, View.OnClickListener action) {
    TextView t = text(this, name, 14, WHITE);
    t.setSingleLine(true);
    autosize(t, 10, 14);
    t.setPadding(dp(this, 7), 0, dp(this, 7), 0);
    t.setFocusable(true);
    t.setBackground(surface(this, DARK, 0));
    t.setOnClickListener(action);
    t.setHapticFeedbackEnabled(false);
    t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    add(t, 43, 6);
    return t;
  }

  private final class Levels {
    final TextView number;
    final ImageButton minus, plus;
    final int min, max;
    final String name;
    int value;

    Levels(String label, int low, int high) {
      min = low;
      max = high;
      name = label;
      SoundActivity a = SoundActivity.this;
      title(label, 13, LILAC, 11);
      LinearLayout row = new LinearLayout(a);
      row.setOrientation(LinearLayout.HORIZONTAL);
      row.setGravity(Gravity.CENTER_VERTICAL);
      int side = dp(a, 46);
      minus =
          button(
              a,
              R.drawable.ic_decrease,
              DARK,
              WHITE,
              Words.say("Decrease · ", "Bajar · ") + label,
              v -> change(-1));
      plus =
          button(
              a,
              R.drawable.ic_increase,
              DARK,
              WHITE,
              Words.say("Increase · ", "Subir · ") + label,
              v -> change(1));
      size(minus, 2, 12);
      size(plus, 2, 12);
      number = text(a, "", 18, WHITE);
      number.setSingleLine(true);
      number.setFontFeatureSettings("tnum");
      number.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
      autosize(number, 12, 18);
      row.addView(minus, new LinearLayout.LayoutParams(side, side));
      row.addView(number, new LinearLayout.LayoutParams(0, side, 1));
      row.addView(plus, new LinearLayout.LayoutParams(side, side));
      add(row, 48, 0);
    }

    void change(int delta) {
      int next = Math.min(max, Math.max(min, value + delta));
      if (this == voice) SoundPrefs.setReading(SoundActivity.this, next);
      else SoundPrefs.setCalls(SoundActivity.this, next, min, max);
      refresh();
    }

    void show(int v) {
      value = v;
      number.setText(v + " / " + max);
      number.setContentDescription(name + " " + v + " de " + max);
      minus.setEnabled(v > min);
      plus.setEnabled(v < max);
      minus.setAlpha(v > min ? 1f : .35f);
      plus.setAlpha(v < max ? 1f : .35f);
    }
  }

  private void refresh() {
    night.removeCallbacks(tick);
    long left = SoundPrefs.left(this);
    boolean on = left > 0;
    night.setText(
        on
            ? Words.say("Stop · ", "Terminar · ") + ((left + 59999) / 60000) + " min"
            : Words.say("Night mode · 1 h", "Modo noche · 1 h"));
    night.setBackground(surface(this, on ? BUBBLE : DARK, 0));
    night.setSelected(on);
    night.setContentDescription(
        on
            ? Words.say("Stop night mode. Remaining ", "Terminar modo noche. Quedan ")
                + ((left + 59999) / 60000)
                + " minutos"
            : Words.say("Night mode on for one hour", "Modo noche durante una hora"));
    boolean available = ReplyWait.available(this), enabled = ReplyWait.enabled(this);
    alerts.setText(
        !available
            ? Words.say("Enable alerts", "Activar avisos")
            : !enabled
                ? Words.say("Alerts · off", "Avisos · no")
                : on
                    ? Words.say("Alerts · silent", "Avisos · silencio")
                    : Words.say("Alerts · watch", "Avisos · reloj"));
    alerts.setTextColor(enabled ? MINT : WHITE);
    alerts.setContentDescription(
        !available
            ? Words.say("Set up alerts", "Configurar avisos")
            : enabled
                ? Words.say("Disable alerts", "Desactivar avisos")
                : Words.say("Enable alerts", "Activar avisos"));
    description.setText(
        on
            ? Words.say(
                "Quiet voice until night mode ends.", "Voz baja hasta que termine el modo noche.")
            : enabled
                ? Words.say(
                    "Uses the watch sound and vibration settings.",
                    "Sonido y vibración según el reloj.")
                : Words.say("WearDots alerts off.", "Sin avisos de WearDots."));
    voice.show(SoundPrefs.reading(this));
    calls.show(SoundPrefs.calls(this, minCall, maxCall));
    if (on) night.postDelayed(tick, Math.min(60000L, (left - 1) % 60000L + 1));
  }

  @Override
  protected void onResume() {
    super.onResume();
    refresh();
    MacInbox.ensure(this);
  }

  @Override
  protected void onPause() {
    night.removeCallbacks(tick);
    super.onPause();
  }
}
