package dev.takove.wristdots;

import java.io.IOException;
import java.util.ArrayDeque;

/**
 * AudioTrack counts every mono sample. VoiceTurn should see only the samples sent by the relay. In
 * particular the zeros in a reply DO count. Only the local padding between packets is excluded. All
 * access is under one lock.
 */
final class PlaybackClock {
  private static final class Span {
    final boolean reply;
    int samples;

    Span(boolean reply) {
      this.reply = reply;
    }
  }

  private final ArrayDeque<Span> spans = new ArrayDeque<>();
  private int pending, raw, played;

  PlaybackClock() {}

  PlaybackClock(int initial) {
    raw = initial;
  }

  void wrote(int samples, boolean reply) {
    if (samples == 0) return;
    Span tail = spans.peekLast();
    if (tail == null || tail.reply != reply) {
      tail = new Span(reply);
      spans.addLast(tail);
    }
    tail.samples += samples;
    pending += samples;
  }

  int advance(int head) throws IOException {
    long delta = Integer.toUnsignedLong(head - raw);
    if (delta > pending)
      throw new IOException(
          Words.say("Watch speaker lost sync", "El altavoz del reloj perdió la sincronía"));
    raw = head;
    pending -= (int) delta;
    while (delta != 0) {
      Span span = spans.getFirst();
      int n = (int) Math.min(delta, span.samples);
      if (span.reply) played += n;
      delta -= n;
      span.samples -= n;
      if (span.samples == 0) spans.removeFirst();
    }
    return played;
  }

  int pending() {
    return pending;
  }

  int played() {
    return played;
  }
}
