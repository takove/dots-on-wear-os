package dev.takove.wristdots;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

/** One local attempt. One worker owns all I/O. Other threads can read a view or cancel. */
final class CallAttempt {
  enum Phase {
    QUEUED(Words.say("Connecting to Mac…", "Conectando al Mac…")),
    CONNECTING(Words.say("Connecting to Mac…", "Conectando al Mac…")),
    PENDING(Words.say("Joining on Mac…", "Sesión en el Mac…")),
    RINGING(Words.say("Calling…", "Llamada solicitada…")),
    RECOVERING(Words.say("Reconnecting…", "Recuperando Wi-Fi…")),
    LIVE(""),
    CLOSING(Words.say("Hanging up…", "Colgando…")),
    ENDED("");

    final String text;

    Phase(String text) {
      this.text = text;
    }
  }

  static final class View {
    static final View IDLE = new View(0, Phase.ENDED, null, "");
    final int id;
    final Phase phase;
    final VoiceTurn.Status turn;
    final String text;

    private View(int id, Phase phase, VoiceTurn.Status turn, String text) {
      this.id = id;
      this.phase = phase;
      this.turn = turn;
      this.text = text;
    }

    boolean active() {
      return phase != Phase.ENDED;
    }
  }

  // The relay may batch requested and connected. A valid connection dominates a receipt.
  enum Signal {
    NONE,
    REQUESTED,
    CONNECTED
  }

  static final class Reply {
    final Signal signal;
    final List<VoiceTurn.Event> events;
    final List<byte[]> audio;

    Reply(Signal signal, List<VoiceTurn.Event> events, List<byte[]> audio) {
      this.signal = signal;
      this.events = events;
      this.audio = audio;
    }
  }

  static final class Retryable extends IOException {
    Retryable(IOException cause) {
      super(cause);
    }
  }

  static final class Unconfirmed extends IOException {
    Unconfirmed(Exception cause) {
      super(Words.say("Ended on watch. Check Chrome", "Colgado en el reloj. Revisa Chrome"), cause);
    }
  }

  interface Transport extends AutoCloseable {
    void checkReady() throws Exception;

    void dial() throws Exception;

    Reply exchange(byte[] pcm) throws Exception;

    @Override
    void close() throws IOException;
  }

  interface Audio extends AutoCloseable {
    void start(VoiceTurn capture) throws IOException;

    int playbackHead() throws IOException;

    void play(byte[] pcm) throws IOException;

    @Override
    void close();
  }

  interface Clock {
    long now();

    void sleep(long millis);
  }

  private static final String DONE = Words.say("Call ended", "Sesión terminada");
  private volatile View view;
  private final VoiceTurn voice = new VoiceTurn();
  private volatile long joinedAt = -1;

  long elapsedSeconds(long now) {
    long start = joinedAt;
    return start < 0 ? 0 : Math.max(0, now - start) / 1000;
  }

  float output(long now) {
    return voice.output.at(now);
  }

  float level() {
    return voice.level();
  }

  boolean muted() {
    return voice.muted();
  }

  void mute(boolean value) {
    voice.mute(value);
  }

  private long upFrames, downFrames;

  CallAttempt(int id) {
    view = new View(id, Phase.QUEUED, null, Phase.QUEUED.text);
  }

  View view() {
    return view;
  }

  boolean closing() {
    Phase p = view.phase;
    return p == Phase.CLOSING || p == Phase.ENDED;
  }

  String totals() {
    return "Finished PCM frames up=" + upFrames + " down=" + downFrames;
  }

  // Serialize publication with cancellation, never with a blocking operation.
  private synchronized boolean enter(Phase phase, VoiceTurn.Status turn) {
    if (closing()) return false;
    if (view.phase != phase || view.turn != turn)
      view = new View(view.id, phase, turn, turn == null ? phase.text : turn.text);
    return true;
  }

  synchronized void cancel() {
    if (view.phase == Phase.QUEUED) finish(DONE);
    else enter(Phase.CLOSING, null);
  }

  private synchronized void finish(String result) {
    view = new View(view.id, Phase.ENDED, null, result);
  }

  void run(Callable<Transport> open, Supplier<Audio> devices, Clock clock) {
    synchronized (this) {
      if (view.phase != Phase.QUEUED) return;
      enter(Phase.CONNECTING, null);
    }
    String failure = null;
    try (Transport link = open.call()) {
      failure = call(link, devices, clock);
    } catch (Unconfirmed e) {
      failure =
          failure == null
              ? e.getMessage()
              : failure + Words.say(". Check that the call ended", ". Revisa el cierre");
    } catch (Exception e) {
      if (!closing()) failure = message(e);
    } finally {
      finish(failure == null ? DONE : failure);
    }
  }

  private static String message(Exception e) {
    if (e instanceof IOException && e.getMessage() != null && e.getMessage().length() < 85)
      return e.getMessage();
    return Words.say("Couldn’t reach the Mac", "No se pudo conectar al Mac");
  }

  private <T> T retry(Callable<T> send, Clock clock) throws Exception {
    long limit = clock.now() + 7800;
    int delay = 150;
    while (!closing()) {
      try {
        return send.call();
      } catch (Retryable e) {
        if (clock.now() >= limit)
          throw new IOException(
              Words.say("Lost the Mac Wi-Fi link", "Se perdió el Wi-Fi del Mac"), e);
        if (!enter(Phase.RECOVERING, null)) break;
        clock.sleep(delay);
        delay = Math.min(650, delay * 2);
      }
    }
    throw new IOException(Words.say("Call canceled", "Llamada cancelada"));
  }

  // The device scope is nested in the transport scope, including partial starts.
  private String call(Transport link, Supplier<Audio> devices, Clock clock) {
    Audio audio = null;
    try {
      if (closing()) return null;
      link.checkReady();
      retry(
          () -> {
            link.dial();
            return null;
          },
          clock);
      Phase waiting = Phase.PENDING;
      if (!enter(waiting, null)) return null;
      long deadline = clock.now() + 45000;

      while (!closing()) {
        long tick = clock.now();
        if (audio != null) enter(Phase.LIVE, voice.refresh(audio.playbackHead(), tick));
        byte[] up = audio == null ? new byte[0] : voice.outgoing();
        Reply reply = retry(() -> link.exchange(up), clock);
        if (closing()) break;
        upFrames += up.length / VoiceTurn.FRAME;
        if (view.phase == Phase.RECOVERING) {
          voice.discardCapture();
        }
        for (VoiceTurn.Event event : reply.events) voice.observe(event);
        if (audio == null) {
          if (clock.now() >= deadline)
            throw new IOException(
                Words.say("Chrome took too long", "Chrome tardó demasiado en contestar"));
          if (reply.signal == Signal.REQUESTED) waiting = Phase.RINGING;
          if (reply.signal != Signal.CONNECTED) enter(waiting, null);
          else if (!closing()) {
            audio = devices.get();
            if (closing()) return null;
            audio.start(voice);
            if (!closing()) joinedAt = clock.now();
          }
        }
        if (audio != null && !closing()) {
          for (byte[] pcm : reply.audio) {
            if (closing()) return null;
            if (pcm.length == 0) continue;
            voice.queuePlayback(pcm);
            audio.play(pcm);
            downFrames += pcm.length / VoiceTurn.FRAME;
          }
          enter(Phase.LIVE, voice.refresh(audio.playbackHead(), clock.now()));
        }
        if (!closing()) clock.sleep(Math.max(0, 100 - (clock.now() - tick)));
      }
      return null;
    } catch (Exception e) {
      return closing() ? null : message(e);
    } finally {
      cancel();
      if (audio != null) audio.close();
    }
  }
}
