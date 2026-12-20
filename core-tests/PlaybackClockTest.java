package dev.takove.wristdots;

import java.io.IOException;
import java.util.Random;

public final class PlaybackClockTest {
  private static void check(boolean ok) {
    if (!ok) throw new AssertionError();
  }

  public static void main(String[] args) throws Exception {
    PlaybackClock clock = new PlaybackClock();
    VoiceTurn turn = new VoiceTurn();
    clock.wrote(2576, false);
    check(!turn.update(false, clock.advance(1200), 0));
    turn.queuePlayback(new byte[640]); // silence from Chrome is part of the reply
    clock.wrote(160, true);
    clock.wrote(160, true);
    clock.wrote(320, false);
    check(turn.update(false, clock.advance(2576), 80));
    check(turn.update(false, clock.advance(2895), 100));
    check(!turn.update(false, clock.advance(2896), 101));
    check(clock.advance(3216) == 320 && clock.pending() == 0);
    try {
      clock.advance(3217);
      throw new AssertionError("accepted extra samples");
    } catch (IOException expected) {
    }
    clock = new PlaybackClock(-40);
    clock.wrote(120, true);
    check(clock.advance(80) == 120 && clock.pending() == 0);
    Random random = new Random(1734);
    clock = new PlaybackClock();
    int raw = 0, wanted = 0;
    for (int i = 0; i < 5000; i++) {
      int idle = random.nextInt(3000), reply = random.nextInt(3000);
      clock.wrote(idle, false);
      clock.wrote(reply, true);
      int part = random.nextInt(idle + reply + 1);
      check(clock.advance(raw + part) == wanted + Math.max(0, part - idle));
      raw += idle + reply;
      wanted += reply;
      check(clock.advance(raw) == wanted && clock.pending() == 0);
    }
    System.out.println(
        "PlaybackClock pass: 5000 mixed writes, rollover, padding, silence and mic release");
  }
}
