package dev.takove.wristdots;

import java.io.IOException;
import java.util.Arrays;

/** Standalone JVM tests. No microphone, network or Android runtime required. */
public final class VoiceTurnTest {
  private static final int FRAME = 640;

  private static byte[] frame(int value) {
    byte[] pcm = new byte[FRAME];
    Arrays.fill(pcm, (byte) value);
    return pcm;
  }

  private static void check(boolean passed, String message) {
    if (!passed) throw new AssertionError(message);
  }

  private static void delayedReply(int millis) throws IOException {
    VoiceTurn turn = new VoiceTurn();
    long before = turn.beginFrame();
    turn.capture(before, frame(10));
    int samples = millis * 16;
    // After reconnect the same HTTP reply can contain both speaking and listening.
    turn.queuePlayback(samples);
    check(turn.update(false, 0, 0), "announced listening before playback");
    long during = turn.beginFrame();
    turn.capture(during, frame(11));
    check(turn.outgoing().length == 0, "sent speech over the reply");
    check(turn.update(false, samples - 1, millis), "unmuted one sample early");
    check(!turn.update(false, samples, millis + 1), "never unmuted");
    turn.capture(during, frame(12)); // partial mic read straddles the last sample
    turn.capture(before, frame(13));
    turn.capture(turn.beginFrame(), frame(14));
    check(Arrays.equals(turn.outgoing(), frame(14)), "echo escaped or fresh speech was lost");
    check(turn.outgoing().length == 0, "resent voice");
  }

  private static void splitReply() throws IOException {
    VoiceTurn turn = new VoiceTurn();
    check(turn.update(true, 0, 10), "did not honor speaking");
    turn.queuePlayback(320);
    check(turn.update(true, 320, 100), "opened during a pause in the remote turn");
    turn.queuePlayback(640);
    check(turn.update(false, 400, 120), "missed queued tail");
    check(!turn.update(false, 960, 180), "did not resume");
    check(turn.status(false) == VoiceTurn.Status.LISTENING, "incorrect listening status");
    check(turn.status(true) == VoiceTurn.Status.TEST, "incorrect local test status");
  }

  private static void reconnect() throws IOException {
    VoiceTurn turn = new VoiceTurn();
    long interrupted = turn.beginFrame();
    turn.capture(interrupted, frame(1));
    turn.discardCapture();
    turn.capture(interrupted, frame(2));
    turn.capture(turn.beginFrame(), frame(3));
    check(Arrays.equals(turn.outgoing(), frame(3)), "pre-recovery audio leaked");
    turn.queuePlayback(320);
    turn.update(false, 0, 0);
    turn.discardCapture();
    check(turn.status(false) == VoiceTurn.Status.SPEAKING, "recovery announced listening");
    check(turn.status(true) == VoiceTurn.Status.TONE, "incorrect tone status");
    check(!turn.update(false, 320, 7900), "recovery lost playback progress");
  }

  private static void stalledPlayback() throws IOException {
    VoiceTurn turn = new VoiceTurn();
    turn.queuePlayback(3200);
    turn.update(false, 0, 0);
    turn.update(false, 20, 2000);
    turn.update(false, 20, 4000);
    try {
      turn.update(false, 20, 5000);
      throw new AssertionError("speaker stuck without an error");
    } catch (IOException expected) {
      check(
          expected.getMessage().contains(Words.say("speaker", "altavoz")),
          "unhelpful speaker error");
    }
  }

  private static void counterWrapAndReset() throws IOException {
    VoiceTurn turn = new VoiceTurn();
    int head = 0;
    for (int i = 0; i < 3; i++) {
      turn.queuePlayback(1_600_000_000);
      head += 1_600_000_000; // Cross both the sign bit and the unsigned wrap.
      check(!turn.update(false, head, i), "playback counter did not wrap correctly");
    }
    turn.queuePlayback(320);
    try {
      turn.update(false, 0, 4);
      throw new AssertionError("unexpected device reset was ignored");
    } catch (IOException expected) {
      check(
          expected.getMessage().contains(Words.say("lost sync", "sincronía")),
          "wrong reset diagnostic");
    }
  }

  private static void boundedCapture() {
    VoiceTurn turn = new VoiceTurn();
    for (int i = 0; i < 50; i++) turn.capture(turn.beginFrame(), frame(i));
    byte[] first = turn.outgoing(), second = turn.outgoing();
    check(first.length == 25 * FRAME && second.length == 15 * FRAME, "wrong batch limit");
    check(first[0] == 10 && second[second.length - 1] == 49, "wrong frame order");
  }

  private static void feedback() {
    VoiceTurn levels = new VoiceTurn();
    check(levels.level() == 0f, "no level before input");
    long ticket = levels.beginFrame();
    levels.capture(ticket, frame(120));
    check(levels.level() == 1f, "large samples limited");
    levels.capture(ticket, frame(0));
    check(levels.level() > 0f && levels.level() < 1f, "decaying envelope");
    levels.mute(true);
    levels.capture(levels.beginFrame(), frame(100));
    check(levels.level() == 0, "mute resets level");
    levels.mute(false);
    levels.capture(ticket, frame(44));
    check(levels.level() == 0, "late samples must not relight the microphone");
    levels.capture(levels.beginFrame(), frame(8));
    check(levels.level() > 0, "valid samples reflected");
    levels.queuePlayback(320);
    check(levels.level() == 0, "no input meter during playback");
  }

  public static void main(String[] args) throws Exception {
    VoiceTurn muted = new VoiceTurn();
    long preroll = muted.beginFrame();
    muted.capture(preroll, frame(1));
    muted.mute(true);
    long whileMuted = muted.beginFrame();
    muted.capture(whileMuted, frame(2));
    check(muted.muted() && muted.outgoing().length == 0, "mute leaked buffered speech");
    muted.queuePlayback(320);
    muted.update(false, 320, 1);
    check(muted.muted(), "reply cancelled mute");
    muted.mute(false);
    muted.capture(preroll, frame(3));
    muted.capture(whileMuted, frame(4));
    muted.capture(muted.beginFrame(), frame(5));
    check(Arrays.equals(muted.outgoing(), frame(5)), "mute boundary was not respected");
    delayedReply(20);
    delayedReply(7800);
    splitReply();
    reconnect();
    stalledPlayback();
    boundedCapture();
    counterWrapAndReset();
    feedback();
    System.out.println("VoiceTurn: 9 scenarios passed");
  }
}
