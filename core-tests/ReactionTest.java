package dev.takove.wristdots;

import java.util.Arrays;
import java.util.Random;

/** No Android runtime, microphone, audio playback or model needed. */
public final class ReactionTest {
  static int count;

  private static void check(boolean ok, String what) {
    if (!ok) throw new AssertionError(what);
    count++;
  }

  public static void main(String[] args) {
    SpeechMeter meter = new SpeechMeter();
    meter.set(.67f, 88);
    check(meter.at(227) == .67f && meter.at(228) == 0, "expire stale levels");
    byte[] loud = new byte[640];
    for (int i = 1; i < 640; i += 2) loud[i] = (byte) (i % 4 == 1 ? -70 : 70);
    byte[] quiet = new byte[640];
    check(SpeechMeter.reading(loud, 0, 16000) == 0, "nothing played");
    check(SpeechMeter.reading(loud, 320, 16000) > .8, "reading energy");
    check(SpeechMeter.reading(quiet, 320, 16000) == 0, "silent TTS");
    SpeechMeter.Output output = new SpeechMeter.Output();
    output.wrote(loud, 0, 640, false);
    output.wrote(loud, 0, 8, true);
    output.wrote(loud, 8, 632, true);
    output.wrote(quiet, 0, 640, true);
    check(output.at(0) == 0 && output.at(320) == 0, "priming and future audio");
    check(output.at(400) > .8f && output.at(640) > .8f, "partial writes");
    check(output.at(960) == 0 && output.at(961) == 0, "zeros and unknown position");
    Random random = new Random(113);
    for (int i = 0; i < 10000; i++) {
      boolean reply = random.nextBoolean(), silence = random.nextBoolean();
      byte[] block = silence ? quiet : loud;
      for (int offset = 0; offset < 640; ) {
        int part = Math.min(640 - offset, 2 * (1 + random.nextInt(115)));
        output.wrote(block, offset, part, reply);
        offset += part;
      }
      check(
          (output.at(960 + (i + 1) * 320) > .8) == (reply && !silence),
          "circular meter and padding");
    }
    check(output.at(640) == 0, "stale buffer");
    VoiceClip clip = new VoiceClip();
    short[] fragment = new short[VoiceClip.FRAME];
    clip.append(fragment, fragment.length);
    Arrays.fill(fragment, (short) -19000);
    clip.append(fragment, fragment.length);
    check(
        clip.levelAt(0) == 0
            && clip.levelAt(38) == 0
            && clip.levelAt(41) > .7f
            && clip.levelAt(80) == 0,
        "note timing");
    clip.erase();
    check(clip.levelAt(41) == 0, "erase");
    Reaction p = new Reaction();
    p.update(0, Reaction.IDLE, 1, true);
    check(p.mouth == 0 && p.level == 0, "resting");
    p.update(775, Reaction.IDLE, 0, true);
    check(p.eye == 2, "blink");
    p.update(2050, Reaction.IDLE, 0, true);
    check(p.delay(2050, false) > 2000 && p.eye == 0 && p.tilt == 0, "idle pauses");
    p.update(2200, Reaction.LISTEN, .91f, true);
    check(p.eye == 1 && p.tilt < -2 && p.level > .6f && p.mouth == 1 && p.row == 1, "attention");
    p.update(2250, Reaction.SPEAK, 0, true);
    check(p.mouth == 2 && p.level == 0 && p.history[1] == 0, "do not talk on turn change");
    int vowels = 0;
    for (int t = 2300; t < 3800; t += 40) {
      p.update(t, Reaction.SPEAK, ((t / 40) % 4 + 1) * .25f, true);
      check(p.mouth >= 4 && p.mouth <= 15 && p.row == 2, "voiced only");
      vowels |= 1 << p.mouth;
    }
    check(Integer.bitCount(vowels) >= 5, "varied openings");
    for (int t = 3800; t < 4100; t += 40) p.update(t, Reaction.SPEAK, 0, true);
    check(p.mouth == 2 && p.level < .02, "jaw closes on pauses");
    p.update(4150, Reaction.WAIT, 1, true);
    check(p.mouth == 3 && p.row == 3 && p.level == 0, "waiting is not capture");
    p.update(4200, Reaction.SPEAK, .98f, false);
    check(
        p.frame == 0 && p.row == 0 && p.mouth == 0 && p.eye == 0 && p.tilt == 0 && p.level == 0,
        "animations disabled");
    p.reset();
    for (int t = 0; t < 70000; t += 31) {
      p.update(t, (t / 2950) % 4, (t % 7 == 0) ? Float.NaN : random.nextFloat() * 2, true);
      check(
          p.frame >= 0
              && p.frame < 6
              && p.row >= 0
              && p.row < 4
              && p.eye <= 2
              && p.eye >= 0
              && p.mouth >= 0
              && p.mouth < 16
              && Float.isFinite(p.tilt)
              && p.delay(t, true) > 0
              && p.level >= 0
              && p.level <= 1,
          "bounded");
    }
    System.out.println(
        "Reactions: " + count + " checks, partial PCM, silence, rest, speech and reduced motion");
  }
}
