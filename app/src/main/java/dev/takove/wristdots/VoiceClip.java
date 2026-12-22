package dev.takove.wristdots;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** A short mono note. Saved only on an explicit action. */
final class VoiceClip {
  static final int RATE = 16000, LIMIT = 20 * RATE, MIN = RATE * 2 / 5;
  static final int FRAME = RATE / 25;
  private final short[] samples = new short[LIMIT];
  private int used, active;
  private boolean closed;
  private final float[] levels = new float[LIMIT / FRAME];
  private int frames;

  int size() {
    return used;
  }

  int ms() {
    return used * 1000 / RATE;
  }

  boolean full() {
    return used >= LIMIT;
  }

  boolean valid() {
    return !closed && used >= MIN && active >= 2;
  }

  static String time(int ms) {
    int sec = Math.min(20, Math.max(0, ms + 500) / 1000);
    return "0:" + (sec < 10 ? "0" : "") + sec;
  }

  static String label(int ms) {
    return Words.say("Voice note · ", "Nota de voz · ") + time(Math.max(ms, 1000));
  }

  // Called by one capture thread, then transferred to the review screen.
  float append(short[] block, int got) {
    if (got < 0 || got > block.length || closed) throw new IllegalArgumentException();
    int count = Math.min(got, LIMIT - used);
    if (count < 1) return 0;
    System.arraycopy(block, 0, samples, used, count);
    used += count;
    float level = frames == 0 ? 0 : levels[frames - 1];
    while ((frames + 1) * FRAME <= used) {
      long power = 0;
      for (int i = frames * FRAME; i < (frames + 1) * FRAME; i++) {
        int v = samples[i];
        power += (long) v * v;
      }
      double rms = Math.sqrt(power / (double) FRAME);
      if (rms >= 32) active++;
      level = (float) Math.max(0, Math.min(1, (Math.log10(Math.max(1, rms)) - 1.26) / 2.41));
      levels[frames++] = level;
    }
    return level;
  }

  float levelAt(int ms) {
    if (closed || frames == 0 || ms <= 0 || ms >= ms()) return 0;
    return levels[Math.min(frames - 1, (ms - 1) / 40)];
  }

  float[] bars(int count) {
    float[] bars = new float[count];
    for (int i = 0; i < count; i++) {
      int from = frames * i / count,
          to = Math.min(frames, Math.max(from + 1, frames * (i + 1) / count));
      for (int k = from; k < to; k++) bars[i] = Math.max(bars[i], levels[k]);
    }
    return bars;
  }

  short[] preview() {
    if (!valid()) throw new IllegalStateException();
    return Arrays.copyOf(samples, used);
  }

  byte[] wav() {
    if (!valid()) throw new IllegalStateException();
    int bytes = 2 * used;
    ByteBuffer b = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN);
    b.putInt(0x46464952).putInt(36 + bytes).putInt(0x45564157);
    b.putInt(0x20746d66).putInt(16).putShort((short) 1).putShort((short) 1);
    b.putInt(RATE).putInt(2 * RATE).putShort((short) 2).putShort((short) 16);
    b.putInt(0x61746164).putInt(bytes);
    b.asShortBuffer().put(samples, 0, used);
    return b.array();
  }

  static VoiceClip restore(byte[] bytes) {
    if (bytes.length < 44 + 2 * MIN || bytes.length > 44 + 2 * LIMIT || bytes.length % 2 != 0)
      throw new IllegalArgumentException();
    ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    if (b.getInt(0) != 0x46464952
        || b.getInt(8) != 0x45564157
        || b.getInt(24) != RATE
        || b.getInt(40) != bytes.length - 44) throw new IllegalArgumentException();
    short[] block = new short[(bytes.length - 44) / 2];
    try {
      b.position(44);
      b.asShortBuffer().get(block);
      VoiceClip clip = new VoiceClip();
      clip.append(block, block.length);
      if (!clip.valid()) {
        clip.erase();
        throw new IllegalArgumentException();
      }
      return clip;
    } finally {
      Arrays.fill(block, (short) 0);
    }
  }

  void erase() {
    closed = true;
    Arrays.fill(samples, (short) 0);
    Arrays.fill(levels, 0);
    used = active = frames = 0;
  }
}
