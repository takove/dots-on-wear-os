package dev.takove.wristdots;

/** Two short local tones. Confirm the route and playback head before asking the listener. */
final class ToneCheck {
  static final int RATE = 16000;
  private static final int STALL_MS = 1500, LIMIT_MS = 4000;

  enum Result {
    IDLE(Words.say("Play two test tones.", "Prueba dos tonos locales.")),
    PLAYING(Words.say("Playing…", "Reproduciendo…")),
    ASK(Words.say("Did you hear both tones?", "¿Oíste los dos tonos en el reloj?")),
    HEARD(Words.say("Both tones confirmed.", "Confirmaste los dos tonos.")),
    MISSED(
        Words.say("Check the volume and audio output.", "Revisa el volumen y la salida de audio.")),
    BUSY(
        Words.say(
            "Audio busy. End the call and try again.",
            "El audio está ocupado. Termina la llamada y vuelve a probar.")),
    MUTED(Words.say("Call volume is zero.", "El volumen de llamada está en cero.")),
    ROUTE(
        Words.say(
            "Check the watch speaker and headphones.",
            "No se confirmó el altavoz del reloj. Revisa los auriculares.")),
    STALLED(
        Words.say("Playback stopped. Try again.", "La reproducción se detuvo. Vuelve a probar.")),
    CANCELLED(Words.say("Test interrupted.", "Prueba interrumpida.")),
    ERROR(Words.say("Couldn’t play audio.", "No se pudo reproducir el audio."));
    final String text;

    Result(String text) {
      this.text = text;
    }

    Result confirm(boolean heard) {
      if (this != ASK) return this;
      return heard ? HEARD : MISSED;
    }
  }

  enum Route {
    UNKNOWN,
    BUILTIN,
    OTHER
  }

  interface Output {
    int bufferFrames();

    int write(short[] samples, int offset, int length);

    Route route();

    int position();

    long now();

    void waitForProgress() throws InterruptedException;

    boolean cancelled();
  }

  static short[] samples() {
    int note = RATE * 160 / 1000, gap = RATE * 100 / 1000, ramp = RATE / 100;
    short[] pcm = new short[note * 2 + gap];
    for (int k = 0; k < 2; k++) {
      int hz = k == 0 ? 523 : 784;
      for (int i = 0; i < note; i++) {
        double envelope = Math.min(1, Math.min(i, note - 1 - i) / (double) ramp);
        pcm[k * (note + gap) + i] =
            (short) Math.round(3600 * envelope * Math.sin(2 * Math.PI * hz * i / RATE));
      }
    }
    return pcm;
  }

  static Result play(Output out) throws InterruptedException {
    int buffer = out.bufferFrames();
    if (buffer <= 0 || buffer > RATE) return Result.ERROR;
    // Fill with silence first. No tone is written until the watch speaker is verified.
    short[] silence = new short[Math.max(RATE / 5, buffer)];
    short[] tones = samples();
    long start = out.now(), lastProgress = start;
    int sent = 0, previous = 0;
    boolean routed = false;
    while (true) {
      if (out.cancelled()) return Result.CANCELLED;
      Route current = out.route();
      if (current == Route.OTHER || (routed && current != Route.BUILTIN)) return Result.ROUTE;
      int head = out.position();
      if (head < previous || head > sent) return Result.ERROR;
      long now = out.now();
      if (head > previous) lastProgress = now;
      previous = head;
      if (now - start >= LIMIT_MS || now - lastProgress >= STALL_MS)
        return current == Route.UNKNOWN ? Result.ROUTE : Result.STALLED;
      if (!routed && sent == silence.length && head > 0 && current == Route.BUILTIN) routed = true;
      if (routed && head == silence.length + tones.length) return Result.ASK;
      short[] source = routed ? tones : silence;
      int offset = routed ? sent - silence.length : sent;
      int left = Math.min(source.length - offset, RATE / 50);
      if (left > 0) {
        int accepted = out.write(source, offset, left);
        if (accepted < 0 || accepted > left) return Result.ERROR;
        sent += accepted;
      }
      out.waitForProgress();
    }
  }

  private ToneCheck() {}
}
