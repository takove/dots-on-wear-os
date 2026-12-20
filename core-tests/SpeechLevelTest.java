package dev.takove.wristdots;

import java.util.Arrays;
import java.util.Random;

public final class SpeechLevelTest {
  private static final double TAU = 2 * Math.PI;

  private static void check(boolean ok, String why) {
    if (!ok) throw new AssertionError(why);
  }

  private static void put(byte[] buf, int i, int s) {
    buf[i * 2] = (byte) s;
    buf[i * 2 + 1] = (byte) (s >> 8);
  }

  private static int get(byte[] buf, int i) {
    return (short) ((buf[i * 2] & 255) | (buf[i * 2 + 1] << 8));
  }

  private static double rms(byte[] buf) {
    double sum = 0;
    for (int i = 0; i < buf.length / 2; i++) sum += Math.pow(get(buf, i), 2);
    return Math.sqrt(sum / (buf.length / 2));
  }

  private static int peak(byte[] buf) {
    int p = 0;
    for (int i = 0; i < buf.length / 2; i++) p = Math.max(p, Math.abs(get(buf, i)));
    return p;
  }

  private static double db(byte[] a, byte[] b) {
    return 20 * Math.log10(rms(b) / rms(a));
  }

  private static byte[] phrase() {
    // Synthetic harmonics only. Match the count, RMS and peak of the Watch4 trial.
    byte[] data = new byte[97 * 640];
    for (int i = 640; i < 71 * 320; i++) {
      double t = i / 16000.0;
      double a = .12 + .88 * Math.pow(Math.sin(TAU * 2.8 * t), 2);
      double f = TAU * 179 * t + 1.8 * Math.sin(TAU * 3 * t);
      double tone =
          Math.sin(f) + .61 * Math.sin(2 * f) + .40 * Math.sin(7 * f) + .22 * Math.sin(11 * f);
      put(data, i, (int) (2600 * a * tone));
    }
    double ratio = 1010 / rms(data);
    for (int i = 0; i < data.length / 2; i++) put(data, i, (int) Math.round(get(data, i) * ratio));
    put(data, 5600, 10146);
    return data;
  }

  public static void main(String[] args) {
    byte[] before = phrase(), copy = before.clone();
    byte[] after = new SpeechLevel().apply(before);
    System.out.printf(
        "Synthetic reply, RMS %.0f to %.0f, peak %d to %d, %.1f dB%n",
        rms(before), rms(after), peak(before), peak(after), db(before, after));
    check(
        Arrays.equals(copy, before) && before.length == after.length, "changed source or duration");
    check(
        db(before, after) > 10 && db(before, after) < 16,
        "quiet words still too low or boost excessive");
    check(peak(after) < 27000, "unsafe peak");
    SpeechLevel level = new SpeechLevel();
    byte[] sliced = new byte[before.length];
    for (int i = 0; i < before.length; i += 640)
      System.arraycopy(level.apply(Arrays.copyOfRange(before, i, i + 640)), 0, sliced, i, 640);
    check(Arrays.equals(sliced, after), "changed gain across Wi-Fi boundaries");
    byte[] zero = new byte[640];
    check(Arrays.equals(zero, level.apply(zero)), "padding produced sound");
    Random random = new Random(952);
    byte[] hiss = new byte[640];
    for (int i = 0; i < 320; i++) put(hiss, i, random.nextInt(100) - 50);
    check(Arrays.equals(hiss, level.apply(hiss)), "amplified background hiss");
    byte[] loud = new byte[640];
    for (int i = 0; i < 320; i++) put(loud, i, (i % 2 == 0) ? -32768 : 32767);
    check(peak(level.apply(loud)) <= 27000, "saturation");
    for (int step = 0; step < 250; step++) {
      byte[] sweep = new byte[(1 + random.nextInt(1300)) * 2];
      random.nextBytes(sweep);
      byte[] result = level.apply(sweep);
      check(peak(result) <= 27000, "peak guard");
      for (int i = 0; i < sweep.length / 2; i++) {
        check(
            Integer.signum(get(sweep, i)) == Integer.signum(get(result, i)),
            "wrap or polarity change");
      }
    }
    System.out.println(
        "SpeechLevel: intact timing, silence and low noise, bounded peaks, 250 irregular packets");
  }
}
