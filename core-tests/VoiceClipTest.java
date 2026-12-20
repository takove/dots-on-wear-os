package dev.takove.wristdots;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** Synthetic PCM only. Exercise the exact in-memory encoder used on the watch. */
public final class VoiceClipTest {
  private static int checks;

  private static void check(boolean condition, String name) {
    if (!condition) throw new AssertionError(name);
    checks++;
  }

  private static void expectFailure(Class<? extends RuntimeException> kind, Runnable action) {
    try {
      action.run();
    } catch (RuntimeException problem) {
      check(kind.isInstance(problem), problem.toString());
      return;
    }
    throw new AssertionError("unexpected success");
  }

  public static void main(String[] args) {
    VoiceClip clip = new VoiceClip();
    check(!clip.valid() && clip.ms() == 0, "empty");
    expectFailure(IllegalStateException.class, clip::preview);
    expectFailure(IllegalStateException.class, clip::wav);
    short[] block = new short[967];
    expectFailure(IllegalArgumentException.class, () -> clip.append(block, -1));
    expectFailure(IllegalArgumentException.class, () -> clip.append(block, block.length + 1));
    for (int i = 0; i < 20; ++i) clip.append(block, VoiceClip.FRAME);
    check(!clip.valid(), "silence");
    Arrays.fill(block, (short) -2600);
    clip.append(block, VoiceClip.FRAME);
    check(!clip.valid(), "single impulse");
    clip.append(block, VoiceClip.FRAME);
    check(clip.valid(), "two active frames");
    clip.erase();
    check(!clip.valid() && clip.size() == 0, "erase");
    expectFailure(IllegalStateException.class, clip::wav);
    expectFailure(IllegalStateException.class, clip::preview);
    expectFailure(IllegalArgumentException.class, () -> clip.append(block, 1));
    VoiceClip voice = new VoiceClip();
    while (voice.size() < VoiceClip.MIN - 1)
      voice.append(block, Math.min(block.length, VoiceClip.MIN - 1 - voice.size()));
    check(!voice.valid(), "below 400ms");
    voice.append(block, 1);
    check(voice.valid() && voice.ms() == 400, "400ms");
    short[] copy = voice.preview();
    check(copy.length == 6400 && copy[0] == -2600, "signed samples");
    Arrays.fill(copy, (short) 0);
    check(voice.preview()[0] == -2600, "preview is a copy");
    Arrays.fill(block, Short.MIN_VALUE);
    while (!voice.full()) voice.append(block, block.length);
    check(voice.size() == 320000 && voice.ms() == 20000, "20s cap even for an unaligned read");
    check(voice.append(block, 967) == 0 && voice.size() == 320000, "no overrun");
    float[] peaks = voice.bars(31);
    check(peaks.length == 31 && peaks[0] > 0 && peaks[30] == 1, "meter bounds and no overflow");
    byte[] wav = voice.wav();
    ByteBuffer b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
    check(
        wav.length == 640044 && b.getInt(4) == wav.length - 8 && b.getInt(40) == 640000,
        "max WAV length");
    check(
        b.getInt(0) == 0x46464952
            && b.getInt(8) == 0x45564157
            && b.getInt(12) == 0x20746d66
            && b.getInt(36) == 0x61746164,
        "RIFF WAVE");
    check(
        b.getInt(16) == 16
            && b.getShort(20) == 1
            && b.getShort(22) == 1
            && b.getInt(24) == 16000
            && b.getInt(28) == 32000
            && b.getShort(32) == 2
            && b.getShort(34) == 16,
        "PCM16 mono");
    check(
        b.getShort(44) == -2600 && b.getShort(wav.length - 2) == Short.MIN_VALUE,
        "PCM little endian");
    java.util.Locale.setDefault(java.util.Locale.forLanguageTag("es"));
    check(VoiceClip.label(400).equals("Nota de voz · 0:01"), "Spanish label");
    java.util.Locale.setDefault(java.util.Locale.ENGLISH);
    VoiceClip saved = new VoiceClip();
    short[] samples = new short[VoiceClip.RATE];
    Arrays.fill(samples, (short) 658);
    saved.append(samples, samples.length);
    VoiceClip restored = VoiceClip.restore(saved.wav());
    check(Arrays.equals(saved.preview(), restored.preview()), "saved audio round trip");
    expectFailure(IllegalArgumentException.class, () -> VoiceClip.restore(new byte[64]));
    saved.erase();
    restored.erase();
    check(
        VoiceClip.label(400).equals("Voice note · 0:01") && VoiceClip.time(20000).equals("0:20"),
        "display");
    voice.erase();
    check(!voice.full() && voice.bars(31)[30] == 0, "erase meter");
    System.out.println("VoiceClip: " + checks + " checks");
  }
}
