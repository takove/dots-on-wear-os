package dev.takove.wristdots;

/**
 * Level quiet remote speech before the watch's call-volume curve. Short attack and slow recovery
 * across 20 ms packets. Never applied to the microphone, notifications, voice notes, test tones or
 * local padding.
 */
final class SpeechLevel {
  private static final int PACKET = 640, KNEE = 18000, HEADROOM = 9000;
  private static final float MAX_GAIN = 6f, RMS_TARGET = 6400f;
  private float gain = MAX_GAIN;
  private long inputPower;
  private int inputPeak, samples;

  private static int read(byte[] b, int i) {
    return (short) ((b[i] & 255) | (b[i + 1] << 8));
  }

  byte[] apply(byte[] pcm) {
    byte[] out = new byte[pcm.length];
    for (int start = 0; start < pcm.length; start += PACKET) {
      int end = Math.min(pcm.length, start + PACKET);
      long sum = 0, power = 0;
      int peak = 0, count = (end - start) / 2;
      for (int i = start; i < end; i += 2) {
        int s = read(pcm, i);
        sum += s;
        power += (long) s * s;
        peak = Math.max(peak, Math.abs(s));
      }
      inputPower += power;
      inputPeak = Math.max(inputPeak, peak);
      samples += count;
      // Ignore DC offset and low-level noise when estimating speech.
      double mean = sum / (double) count;
      float rms = (float) Math.sqrt(Math.max(0, power / (double) count - mean * mean));
      float target = Math.max(1f, Math.min(MAX_GAIN, RMS_TARGET / Math.max(1f, rms)));
      float next = target < gain ? target : gain + .09f * (target - gain);
      boolean voiced = rms > 130f;
      float startGain = Math.min(gain, next * 1.15f);
      for (int i = start; i < end; i += 2) {
        int s = read(pcm, i);
        float g = voiced ? startGain + (next - startGain) * (i - start + 2) / (end - start) : 1f;
        float magnitude = Math.abs(s) * g;
        if (magnitude > KNEE) {
          float excess = magnitude - KNEE;
          magnitude = KNEE + excess / (1f + excess / HEADROOM);
        }
        int value = (s < 0 ? -1 : 1) * Math.round(magnitude);
        out[i] = (byte) value;
        out[i + 1] = (byte) (value >> 8);
      }
      gain = next;
    }
    return out;
  }

  int peak() {
    return inputPeak;
  }

  int rms() {
    return (int) Math.sqrt(inputPower / Math.max(1, samples));
  }
}
