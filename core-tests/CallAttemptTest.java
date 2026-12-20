package dev.takove.wristdots;

import static dev.takove.wristdots.CallAttempt.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Contrato del intento. Se compila sin android.jar, JSON, hilos ni reloj de pared. */
public final class CallAttemptTest {
  static void check(boolean ok, String why) {
    if (!ok) throw new AssertionError(why);
  }

  static final class Scenario implements Clock {
    final CallAttempt call = new CallAttempt(17);
    final List<String> order = new ArrayList<>();
    long ms;
    int tick;
    VoiceTurn voice;
    boolean failStart;

    @Override
    public long now() {
      return ms;
    }

    @Override
    public void sleep(long delay) {
      ms += delay;
    }

    void phase(Phase expected) {
      View v = call.view();
      check(v.id == 17 && v.phase == expected, "estado: " + v.phase + ", se esperaba " + expected);
    }

    final Transport link =
        new Transport() {
          public void checkReady() {
            phase(Phase.CONNECTING);
            order.add("check");
          }

          public void dial() {
            order.add("dial");
          }

          public Reply exchange(byte[] up) throws IOException {
            switch (tick++) {
              case 0:
                phase(Phase.PENDING);
                check(up.length == 0, "captura antes de conectar");
                return new Reply(Signal.REQUESTED, List.of(), List.of(new byte[640]));
              case 1:
                phase(Phase.RINGING);
                check(call.elapsedSeconds(9999) == 0, "cronómetro antes de conectar");
                check(up.length == 0 && voice == null, "clic convertido en audio");
                return new Reply(Signal.CONNECTED, List.of(), List.of());
              case 2:
                phase(Phase.LIVE);
                check(call.view().turn == VoiceTurn.Status.LISTENING, "turno inicial");
                check(
                    call.elapsedSeconds(1099) == 0 && call.elapsedSeconds(1100) == 1,
                    "el cronómetro debe excluir la marcación");
                voice.capture(voice.beginFrame(), new byte[640]);
                throw new Retryable(new IOException());
              case 3:
                phase(Phase.RECOVERING);
                check(ms == 350, "espera no determinista");
                return new Reply(
                    Signal.REQUESTED, List.of(VoiceTurn.Event.SPEAKING), List.of(new byte[640]));
              default:
                phase(Phase.LIVE);
                check(call.view().turn == VoiceTurn.Status.SPEAKING, "turno al recuperar");
                call.cancel();
                call.cancel();
                phase(Phase.CLOSING);
                return new Reply(Signal.CONNECTED, List.of(), List.of(new byte[640]));
            }
          }

          public void close() {
            phase(Phase.CLOSING);
            order.add("close/link");
          }
        };
    final Audio audio =
        new Audio() {
          public void start(VoiceTurn capture) throws IOException {
            voice = capture;
            order.add("start");
            if (failStart) throw new IOException("Audio ocupado");
          }

          public int playbackHead() {
            return 0;
          }

          public void play(byte[] bytes) {
            order.add("down/" + bytes.length);
          }

          public void close() {
            phase(Phase.CLOSING);
            order.add("close/audio");
          }
        };
  }

  public static void main(String[] args) {
    Scenario s = new Scenario();
    View first = s.call.view();
    s.call.run(() -> s.link, () -> s.audio, s);
    s.phase(Phase.ENDED);
    check(first.active() && !s.call.view().active(), "la vista anterior cambió");
    check(
        s.order.equals(List.of("check", "dial", "start", "down/640", "close/audio", "close/link")),
        "propiedad: " + s.order);
    s.call.cancel();
    s.phase(Phase.ENDED);
    s.call.run(
        () -> {
          throw new AssertionError("intento reutilizado");
        },
        () -> {
          throw new AssertionError("audio reabierto");
        },
        s);

    Scenario partial = new Scenario();
    partial.failStart = true;
    partial.call.run(() -> partial.link, () -> partial.audio, partial);
    partial.phase(Phase.ENDED);
    check(partial.call.view().text.equals("Audio ocupado"), "se perdió la causa de salida");
    check(
        partial.order.equals(List.of("check", "dial", "start", "close/audio", "close/link")),
        "cierre de apertura parcial: " + partial.order);

    Scenario skipped = new Scenario();
    skipped.call.cancel();
    skipped.call.run(
        () -> {
          throw new AssertionError("transporte abierto");
        },
        () -> {
          throw new AssertionError("audio abierto");
        },
        skipped);
    skipped.phase(Phase.ENDED);
    System.out.println(
        "OK intento único, recuperación, apertura parcial, cancelación y vista inmutable");
  }
}
