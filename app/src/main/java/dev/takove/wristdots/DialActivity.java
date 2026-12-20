package dev.takove.wristdots;

import static dev.takove.wristdots.Pad.*;
import static dev.takove.wristdots.Words.say;

import android.app.Activity;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.*;
import android.util.*;
import android.view.*;
import android.widget.*;

/** Relative placement on a round display. The hit area is larger than the colored discs. */
abstract class DialActivity extends Activity {
  final Handler main = new Handler(Looper.getMainLooper());
  FrameLayout face;
  int diameter, serial;
  Runnable back;
  boolean visible;

  int dp(float units) {
    return Math.round(units * getResources().getDisplayMetrics().density);
  }

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    Rect bounds = getWindowManager().getCurrentWindowMetrics().getBounds();
    diameter = Math.min(bounds.width(), bounds.height());
    face = new FrameLayout(this);
    face.setBackgroundColor(Color.BLACK);
    setContentView(face);
    Ui.back(this, this::goBack);
    getWindow().setDecorFitsSystemWindows(false);
  }

  @Override
  protected void onResume() {
    super.onResume();
    visible = true;
  }

  @Override
  protected void onPause() {
    visible = false;
    super.onPause();
  }

  // Legacy Back is still required on Wear OS 3. API 33+ uses Ui.back.
  @android.annotation.SuppressLint("GestureBackNavigation")
  @Override
  public void onBackPressed() {
    goBack();
  }

  private void goBack() {
    if (back != null) back.run();
    else finish();
  }

  void clear(Runnable previous) {
    serial++;
    back = previous;
    face.setKeepScreenOn(false);
    face.removeAllViews();
  }

  void on(View v, String label, Runnable r) {
    v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
    v.setFocusable(true);
    v.setClickable(true);
    v.setSoundEffectsEnabled(false);
    v.setContentDescription(label);
    v.setOnClickListener(
        ignored -> {
          if (visible) r.run();
        });
  }

  <V extends View> V put(V v, double x, double y, double w, double h) {
    FrameLayout.LayoutParams a =
        new FrameLayout.LayoutParams(
            (int) Math.round(w * diameter), (int) Math.round(h * diameter));
    a.gravity = Gravity.CENTER;
    a.leftMargin = (int) Math.round((x - .5) * diameter);
    a.topMargin = (int) Math.round((y - .5) * diameter);
    face.addView(v, a);
    return v;
  }

  TextView line(String s, int color, int sp) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextColor(color);
    t.setGravity(Gravity.CENTER);
    t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
    t.setIncludeFontPadding(false);
    t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    return t;
  }

  TextView label(String s, double y, double w, double h, int sp, int color) {
    TextView v = line(s, color, sp);
    v.setSingleLine(true);
    v.setAutoSizeTextTypeUniformWithConfiguration(10, sp, 1, TypedValue.COMPLEX_UNIT_SP);
    return put(v, .5, y, w, h);
  }

  TextView caption(String s, double y, double w, double h, int sp, int color) {
    TextView t = line(s, color, sp);
    t.setAutoSizeTextTypeUniformWithConfiguration(11, sp, 1, TypedValue.COMPLEX_UNIT_SP);
    return put(t, .5, y, w, h);
  }

  GradientDrawable pill(int color) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(color);
    g.setCornerRadius(dp(80));
    return g;
  }

  TextView action(String text, double y, double w, int color, Runnable r) {
    TextView v = label(text, y, w, .215, 14, color == GRAPHITE ? WHITE : INK);
    v.setBackground(pill(color));
    v.setPadding(dp(6), 0, dp(6), 0);
    on(v, text, r);
    return v;
  }

  Symbol icon(String glyph, String desc, double x, int color, Runnable r) {
    double size = x == .5 ? .278 : .246;
    Symbol b = new Symbol(this, glyph, desc, color, color == GRAPHITE ? WHITE : INK);
    on(b, desc, r);
    return put(b, x, x == .5 ? .789 : .735, size, size);
  }

  void returnIcon(Runnable r) {
    icon("back", say("Back", "Volver"), .225, GRAPHITE, r);
  }

  LinearLayout menu(String title) {
    ScrollView scroll = new ScrollView(this);
    scroll.setVerticalScrollBarEnabled(false);
    LinearLayout col = new LinearLayout(this);
    col.setOrientation(LinearLayout.VERTICAL);
    int inset = (int) (diameter * .122f);
    col.setPadding(inset, (int) (diameter * .125), inset, (int) (diameter * .21));
    scroll.addView(col, new ScrollView.LayoutParams(-1, -2));
    put(scroll, .5, .5, 1, 1);
    TextView h = line(title, WHITE, 17);
    h.setPadding(0, dp(5), 0, dp(10));
    h.setAccessibilityHeading(true);
    col.addView(h, new LinearLayout.LayoutParams(-1, -2));
    return col;
  }

  TextView row(LinearLayout col, String s, int color, Runnable r) {
    TextView v = line(s, color, 14);
    v.setBackground(pill(GRAPHITE));
    v.setMaxLines(2);
    v.setEllipsize(TextUtils.TruncateAt.END);
    v.setMinHeight(dp(45));
    v.setPadding(dp(13), dp(5), dp(13), dp(5));
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
    p.bottomMargin = dp(5);
    col.addView(v, p);
    on(v, s, r);
    return v;
  }

  void explain(LinearLayout col, String s) {
    TextView t = line(s, SOFT, 12);
    t.setPadding(dp(7), dp(3), dp(7), dp(10));
    col.addView(t, new LinearLayout.LayoutParams(-1, -2));
  }

  void dialog(String title, String body, String choice, Runnable ok, Runnable cancel) {
    clear(cancel);
    label(title, .155, .62, .16, 15, ICE);
    caption(body, .404, .785, .319, 15, WHITE);
    if (ok == null) action(choice, .74, .6, LIME, cancel);
    else {
      icon("close", say("Cancel", "Cancelar"), .267, GRAPHITE, cancel);
      TextView button = line(choice, INK, 14);
      button.setBackground(pill(LIME));
      button.setSingleLine(true);
      button.setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, TypedValue.COMPLEX_UNIT_SP);
      button.setPadding(dp(7), 0, dp(7), 0);
      put(button, .595, .735, .414, .211);
      on(button, choice, ok);
    }
  }
}
