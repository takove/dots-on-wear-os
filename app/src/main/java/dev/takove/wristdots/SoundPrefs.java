package dev.takove.wristdots;

import android.content.Context;
import android.content.SharedPreferences;

/** Only WearDots preferences. A timed override never changes saved levels or OS settings. */
final class SoundPrefs {
  static final String STORE = "wearDots.volume", CALL = "chosen";
  private static final String READING = "reading", NIGHT = "nightUntil";
  static final int STEPS = 5;
  private static final long HOUR = 3600_000L;
  private static final float[] GAIN = {0f, .0631f, .1585f, .3548f, .6310f, 1f};

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences(STORE, Context.MODE_PRIVATE);
  }

  private static long number(Context c, String field, long fallback) {
    try {
      return Long.parseLong(prefs(c).getString(field, ""));
    } catch (NumberFormatException | ClassCastException e) {
      return fallback;
    }
  }

  static int reading(Context c) {
    long value = number(c, READING, 3);
    return value >= 1 && value <= STEPS ? (int) value : 3;
  }

  static void setReading(Context c, int level) {
    if (level >= 1 && level <= STEPS)
      prefs(c).edit().putString(READING, Integer.toString(level)).apply();
  }

  static int calls(Context c, int min, int max) {
    int normal = Math.max(min, Math.min(max, 5));
    long value = number(c, CALL, normal);
    return value >= min && value <= max ? (int) value : normal;
  }

  static void setCalls(Context c, int level, int min, int max) {
    if (level >= min && level <= max)
      prefs(c).edit().putString(CALL, Integer.toString(level)).apply();
  }

  static void night(Context c, boolean active) {
    SharedPreferences.Editor e = prefs(c).edit();
    if (active) e.putString(NIGHT, Long.toString(System.currentTimeMillis() + HOUR));
    else e.remove(NIGHT);
    e.apply();
  }

  static long left(Context c) {
    long until = number(c, NIGHT, 0), now = System.currentTimeMillis();
    if (until <= now || until > now + HOUR) return 0;
    return until - now;
  }

  static boolean night(Context c) {
    return left(c) > 0;
  }

  // Per-track gain multiplies the user's media volume. No system-volume writes.
  static float gain(Context c) {
    return GAIN[night(c) ? 1 : reading(c)];
  }

  private SoundPrefs() {}
}
