package dev.takove.wristdots;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;

/** One half-duplex turn shared by the mic reader and the call loop. */
final class VoiceTurn {
  static final int FRAME = 640;
  private static final int MAX_CAPTURE_FRAMES = 40, MAX_BATCH_FRAMES = 25;
  private static final long STALL_MS = 2500;
  private final ArrayDeque<byte[]> capture = new ArrayDeque<>();
  private long generation;
  // Envelope of accepted 16 kHz PCM frames only. Retain no extra audio samples.
  private volatile float level;
  final SpeechMeter output = new SpeechMeter();

  float level() {
    return level;
  }

  private boolean speaking, muted;

  synchronized boolean muted() {
    return muted;
  }

  synchronized void mute(boolean value) {
    muted = value;
    discardCapture();
  }

  private long pendingSamples, lastProgress = -1;
  private int lastHead;

  // Only the call worker applies remote events. Playback can outlast LISTENING.
  enum Event {
    SPEAKING,
    LISTENING,
    FIXTURE
  }

  private boolean remoteSpeaking, fixture;

  void observe(Event event) {
    switch (event) {
      case SPEAKING:
        remoteSpeaking = true;
        break;
      case LISTENING:
        remoteSpeaking = false;
        break;
      case FIXTURE:
        fixture = true;
        break;
    }
  }

  Status refresh(int head, long now) throws IOException {
    update(remoteSpeaking, head, now);
    return status(fixture);
  }

  void queuePlayback(byte[] pcm) throws IOException {
    if (pcm.length % 2 != 0)
      throw new IOException(Words.say("Mac audio interrupted", "El audio del Mac se interrumpió"));
    queuePlayback(pcm.length / 2);
  }

  // A non-blocking read may span a turn change or Wi-Fi recovery.
  synchronized long beginFrame() {
    return generation;
  }

  synchronized void capture(long started, byte[] frame) {
    if (muted || speaking || started != generation) return;
    if (capture.size() == MAX_CAPTURE_FRAMES) capture.removeFirst();
    capture.addLast(frame);
    int peak = 0;
    for (int i = 0; i + 1 < frame.length; i += 8) {
      int sample = (short) ((frame[i] & 255) | (frame[i + 1] << 8));
      peak = Math.max(peak, Math.abs(sample));
    }
    level = Math.max(level * .80f, Math.min(1f, peak / 6800f));
  }

  synchronized void discardCapture() {
    generation++;
    capture.clear();
    level = 0;
  }

  private void setSpeaking(boolean value) {
    if (speaking == value) return;
    speaking = value;
    discardCapture();
  }

  synchronized void queuePlayback(int samples) {
    pendingSamples += samples;
    setSpeaking(true);
  }

  // The relay can finish speaking before the watch has played any of the reply.
  synchronized boolean update(boolean remoteSpeaking, int head, long now) throws IOException {
    long played = Integer.toUnsignedLong(head - lastHead);
    if (played > pendingSamples)
      throw new IOException(
          Words.say("Watch speaker lost sync", "El altavoz del reloj perdió la sincronía"));
    lastHead = head;
    pendingSamples -= played;
    if (pendingSamples == 0) lastProgress = -1;
    else if (lastProgress < 0 || played > 0) lastProgress = now;
    else if (now - lastProgress >= STALL_MS)
      throw new IOException(
          Words.say("Watch speaker stopped", "El altavoz del reloj dejó de reproducir audio"));
    setSpeaking(remoteSpeaking || pendingSamples > 0);
    return speaking;
  }

  enum Status {
    SPEAKING(Words.say("Your dot is speaking", "Tu dot está hablando")),
    LISTENING(Words.say("Your turn", "Puedes hablar")),
    TONE(Words.say("Silent test", "Prueba silenciosa")),
    TEST(Words.say("Local sound test", "Prueba de audio local"));

    final String text;

    Status(String text) {
      this.text = text;
    }
  }

  synchronized Status status(boolean test) {
    if (test) return speaking ? Status.TONE : Status.TEST;
    return speaking ? Status.SPEAKING : Status.LISTENING;
  }

  synchronized byte[] outgoing() {
    if (muted || speaking || capture.isEmpty()) return new byte[0];
    ByteArrayOutputStream batch = new ByteArrayOutputStream();
    for (int i = 0; i < MAX_BATCH_FRAMES && !capture.isEmpty(); i++) {
      byte[] frame = capture.removeFirst();
      batch.write(frame, 0, frame.length);
    }
    return batch.toByteArray();
  }
}
