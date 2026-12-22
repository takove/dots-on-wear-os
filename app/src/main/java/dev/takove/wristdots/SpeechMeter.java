package dev.takove.wristdots;

/** Level-only feedback. Never keep PCM, wait for the UI or touch the mixer from a View. */
final class SpeechMeter {
  private volatile float value;
  private volatile long sampled;

  void set(float level, long now) {
    value = level;
    sampled = now;
  }

  float at(long now) {
    return now - sampled >= 140 ? 0 : value;
  }

  // Soft knee keeps a quiet syllable visible. Digital silence closes the mouth.
  private static float normalize(long sum, int count) {
    if (count == 0) return 0;
    double rms = Math.sqrt((double) sum / count);
    return (float) Math.min(1, Math.max(0, (rms - 55) / (rms + 1850) * 1.20));
  }

  static float reading(byte[] samples, int head, int rate) {
    int end = Math.min(samples.length / 2, head);
    int start = Math.max(0, end - rate / 30);
    long sum = 0;
    for (int i = 2 * start; i < end * 2; i += 2) {
      int v = (short) ((samples[i] & 255) | (samples[i + 1] << 8));
      sum += (long) v * v;
    }
    return end <= start ? 0 : normalize(sum, end - start);
  }

  /**
   * Only used on the call audio writer. Bins cover the raw 16 kHz speaker timeline, including
   * priming and padding. A packet arriving early must not open the mouth.
   */
  static final class Output {
    private static final int SIZE = 320; // 20 ms
    private final float[] levels = new float[128];
    private int count;
    private long sum, bins;

    void wrote(byte[] pcm, int offset, int bytes, boolean reply) {
      int end = offset + bytes;
      while (offset < end) {
        int frames = Math.min((end - offset) / 2, SIZE - count);
        if (frames <= 0) return;
        int stop = offset + 2 * frames;
        if (reply)
          for (int j = offset; j < stop; j += 2) {
            int sample = (short) ((pcm[j] & 255) | (pcm[j + 1] << 8));
            sum += (long) sample * sample;
          }
        count += frames;
        if (count == SIZE) {
          levels[(int) (bins++ % levels.length)] = normalize(sum, count);
          count = 0;
          sum = 0;
        }
        offset = stop;
      }
    }

    float at(int rawHead) {
      long end = bins * SIZE + count;
      long cursor = end - Integer.toUnsignedLong((int) end - rawHead);
      if (cursor <= 0) return 0;
      long bin = (cursor - 1) / SIZE;
      if (bin == bins) return normalize(sum, count);
      return bins - bin <= levels.length ? levels[(int) (bin % levels.length)] : 0;
    }
  }
}
