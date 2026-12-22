package dev.takove.wristdots;

/** Clock-driven, allocation-free pose. Coordinates refer to the 400 unit master drawing. */
final class Reaction {
  static final int IDLE = 0, LISTEN = 1, SPEAK = 2, WAIT = 3;
  private static final long PERIOD = 4920;
  private long born = -1, previous = -1, entered;
  private float attention, accent;
  private int state = -1;
  float level, tilt, rise, eyesX, eyesY, eyeScale, detail;
  int eye, mouth, row, frame;
  final float[] history = new float[5];
  private long sampled, voiced;

  void reset() {
    born = previous = -1;
    state = -1;
  }

  private static float sine(double v) {
    return (float) Math.sin(v);
  }

  private static float follow(float value, float desired, long dt, int time) {
    return desired + (value - desired) * (float) Math.exp(-dt / (double) time);
  }

  private static float blink(long ms) {
    if (ms < 0 || ms > 188) return 0;
    return ms < 78 ? ms / 78f : (188 - ms) / 110f;
  }

  // Pause between idle gestures. A held pose needs no redraws at all.
  long delay(long now, boolean sheet) {
    if (state == SPEAK || state == LISTEN) return 34;
    if (state == WAIT) return 65;
    long t = (now - born) % PERIOD;
    if (t < 1100 || now - entered < 550) return 48;
    if (sheet && t < 1880) return 100;
    return PERIOD - t;
  }

  void update(long now, int next, float sample, boolean enabled) {
    if (born < 0) born = now;
    long dt = previous < 0 ? 45 : Math.min(220, Math.max(0, now - previous));
    previous = now;
    if (state != next) {
      state = next;
      entered = now;
      level = 0;
      accent = 0;
      java.util.Arrays.fill(history, 0);
      sampled = now - 60;
      voiced = now - 400;
    }
    long age = now - entered, t = now - born, beat = t % PERIOD;
    boolean listen = state == LISTEN, talk = state == SPEAK, wait = state == WAIT;
    float input = (listen || talk) && Float.isFinite(sample) ? Math.max(0, Math.min(1, sample)) : 0;
    if (!enabled) {
      level = tilt = rise = eyesX = eyesY = detail = attention = accent = 0;
      eye = mouth = row = frame = 0;
      eyeScale = 1;
      java.util.Arrays.fill(history, 0);
      return;
    }
    if (input > level + .18f) accent = Math.max(accent, input - level);
    level = follow(level, input, dt, input > level ? 25 : 67);
    if (level < .012f) level = 0;
    if (now - sampled >= 55) {
      System.arraycopy(history, 0, history, 1, history.length - 1);
      sampled = now;
    }
    history[0] = level;
    accent = follow(accent, 0, dt, 152);
    attention = follow(attention, listen ? 1 : 0, dt, 121);
    float turn = beat < 1080 ? sine(beat * Math.PI / 1080) : 0;
    float sign = (t / PERIOD) % 2 == 0 ? -1 : 1;
    float inhale = sine(age * .0036);
    float speech = talk ? level : 0;
    float focus = attention * (.81f + .19f * inhale);
    float fidget = state == IDLE ? turn * turn : 0;
    float nod = listen ? level + accent : speech * .88f;
    tilt =
        sign * fidget * 3.25f
            + focus * (-8.5f + 3.55f * nod)
            + speech * (2.7f * sine(age * .009))
            + (wait ? 4 * sine(age * .003) : 0);
    rise =
        -5 * fidget
            - 7 * attention
            - (listen || talk ? 2.9f * inhale : 0)
            + (listen ? 9 * nod : -11 * speech - 4 * accent)
            + (wait ? 3 * sine(age * .005) : 0);
    eyesX = sign * fidget * 6.8f + focus * 6.5f + (wait ? 10 * sine(age * .003) : 0);
    eyesY = -3 * fidget - focus * 6 + nod * 3 + (wait ? -7 : 0);
    detail =
        4.8f * fidget
            + attention * 5
            + nod * 7
            + speech * 5
            + accent * 6
            - (wait ? 4 * sine(age * .004) : 0);
    long lid = t % PERIOD;
    float close = blink(lid - 686);
    if ((t / PERIOD) % 3 == 2) close = Math.max(close, blink(lid - 931));
    if (listen && age < 600) close = 0;
    eye = close > .52f ? 2 : (wait || listen || talk ? 1 : 0);
    eyeScale = eye == 2 ? 1 : (1 + focus * .12f + accent * .06f) * Math.max(.5f, 1 - close * .89f);
    mouth = wait ? 3 : listen ? 1 : talk ? 2 : 0;
    if (talk && speech > .087f) {
      voiced = now;
      // The envelope determines how far the jaw opens. Alternate broad and rounded
      // vowels inside voiced segments only. This is amplitude animation, not phoneme recognition.
      boolean round = sine(age * .017) + .61f * sine(age * .0073) < -.15f;
      mouth = (round ? 10 : 4) + Math.min(5, (int) (speech * 6.15f));
    }
    // Imported pets retain their own authored timing and expressions.
    row = listen ? 1 : talk && now - voiced < 190 ? 2 : wait ? 3 : 0;
    frame =
        switch (row) {
          case 1 -> (int) ((age / 185) % 6);
          case 2 -> (int) ((age / 122) % 6);
          case 3 -> (int) ((age / 175) % 6);
          default -> beat < 1750 ? (int) (beat / 292) : 0;
        };
  }
}
