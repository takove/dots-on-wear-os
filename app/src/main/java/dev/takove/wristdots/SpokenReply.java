package dev.takove.wristdots;

import static dev.takove.wristdots.Ui.*;

import android.app.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.json.*;

/** One explicitly selected reply on a visible wrist. Never persisted or re-armed. */
final class SpokenReply extends FrameLayout {
  private static final long LIMIT = 45000;
  private final String request;
  private final long until = SystemClock.elapsedRealtime() + LIMIT;
  private final Runnable stop;
  private final TextView status;

  SpokenReply(Activity a, String key, Runnable cancel) {
    super(a);
    request = key;
    stop = cancel;
    setBackgroundColor(BG);
    setClickable(true);
    setKeepScreenOn(true);
    setSoundEffectsEnabled(false);
    setAccessibilityPaneTitle(Words.say("Read reply aloud", "Respuesta en voz alta"));
    PetScene dot = new PetScene(a);
    dot.place(.32f, .33f);
    dot.waiting();
    addView(dot, new LayoutParams(-1, -1));
    ChatHeading.Dots wait = new ChatHeading.Dots(a);
    status = text(a, Words.say("Sending note…", "Enviando nota…"), 14, WHITE);
    status.setMaxLines(1);
    autosize(status, 10, 15);
    status.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
    TextView label = text(a, Words.say("Reply will play", "Oirás la respuesta"), 12, LILAC);
    label.setMaxLines(1);
    autosize(label, 10, 12);
    TextView quiet = text(a, Words.say("Text only", "Solo texto"), 13, WHITE);
    quiet.setContentDescription(
        Words.say("Text only. Cancel reading aloud", "Solo texto. Cancelar lectura en voz alta"));
    quiet.setBackground(surface(a, DARK, 2));
    quiet.setOnClickListener(v -> cancel.run());
    quiet.setPadding(dp(a, 7), 0, dp(a, 7), 0);
    quiet.setMaxLines(1);
    autosize(quiet, 10, 13);
    quiet.setFocusable(true);
    for (View view : new View[] {wait, status, label, quiet}) addView(view);
    addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or_, ob) -> {
          int w = r - l, h = b - t;
          if (w == or_ - ol && h == ob - ot) return;
          position(wait, w, h, .50f, .096f, .137f, .076f);
          position(status, w, h, .50f, .550f, .835f, .117f);
          position(label, w, h, .50f, .644f, .79f, .094f);
          position(quiet, w, h, .5f, .815f, .520f, .202f);
        });
  }

  @Override
  protected void onAttachedToWindow() {
    super.onAttachedToWindow();
    postDelayed(stop, Math.max(0L, until - SystemClock.elapsedRealtime()));
  }

  @Override
  protected void onDetachedFromWindow() {
    removeCallbacks(stop);
    setKeepScreenOn(false);
    super.onDetachedFromWindow();
  }

  void sent() {
    status.setText(Words.say("Waiting for your dot", "Esperando a tu dot"));
  }

  String match(JSONArray rows) {
    if (rows == null || request.isEmpty()) return "";
    for (int i = rows.length() - 1; i >= 0; i--) {
      JSONObject row = rows.optJSONObject(i);
      if (row != null && Boolean.FALSE.equals(row.opt("me")) && request.equals(row.optString("id")))
        return row.optString("text", "").trim();
    }
    return "";
  }

  boolean allowed() {
    return isAttachedToWindow()
        && isShown()
        && hasWindowFocus()
        && SystemClock.elapsedRealtime() < until
        && !getContext().getSystemService(KeyguardManager.class).isDeviceLocked()
        && getContext().getSystemService(PowerManager.class).isInteractive()
        && !CallService.view().active();
  }
}
