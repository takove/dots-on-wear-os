package dev.takove.wristdots;

import static dev.takove.wristdots.Preflight.Link.*;
import static dev.takove.wristdots.ToneCheck.Result.*;

import java.io.IOException;
import java.net.SocketTimeoutException;
import javax.net.ssl.SSLHandshakeException;

public final class PreflightTest {
  static int tests;

  static void expect(boolean condition, String why) {
    if (!condition) throw new AssertionError(why);
  }

  static void network() {
    Preflight.Offer chat = Preflight.Offer.read("chrome", false, null, "audio_off");
    expect(
        chat.link == CHAT_ONLY && chat.link.verifiedBridge() && !chat.canStart(),
        "chat can pair without calls");
    expect(
        Preflight.parse("chrome", true, null, "audio_off") == INVALID,
        "chat rejects a contradictory test flag");
    String target = "a".repeat(64);
    expect(Preflight.parse("ready", false, target, null) == READY, "document offer");
    expect(Preflight.parse("ready", true, "test", null) == TEST, "local test");
    expect(Preflight.parse("ready", true, null, null) == LEGACY, "unsigned test intent");
    expect(Preflight.parse("chrome", false, null, null) == CHROME, "missing extension");
    expect(
        Preflight.parse("busy", true, null, null) == Preflight.Link.BUSY
            && Preflight.parse("busy", false, null, null) == Preflight.Link.BUSY,
        "busy");
    expect(Preflight.parse("ready", false, null, null) == LEGACY, "heartbeat only");
    expect(Preflight.parse("chrome", false, null, "blocked") == BLOCKED, "cannot start");
    expect(
        Preflight.parse("chrome", false, null, "input_update") == Preflight.Link.INPUT_UPDATE,
        "needs browser update");
    expect(Preflight.parse("chrome", false, null, "unknown") == UNPROVEN, "insufficient evidence");
    for (Preflight.Link status : Preflight.Link.values()) {
      if (status != READY && status != TEST)
        expect(!Preflight.Offer.unavailable(status).canStart(), "unexpected dial " + status);
      if (!status.verifiedBridge() || status == TEST || status == Preflight.Link.BUSY)
        expect(status.chrome.equals(Preflight.UNKNOWN), "invented Chrome evidence " + status);
    }
    tests += 9;
    Preflight.Offer live = Preflight.Offer.read("ready", false, target, null);
    Preflight.Offer test = Preflight.Offer.read("ready", true, "test", null);
    expect(
        live.canStart()
            && live.button().equals(Words.say("Call", "Llamar"))
            && live.target.equals(target),
        "offered call");
    expect(
        test.canStart()
            && test.button().equals(Words.say("Test", "Probar"))
            && test.target.equals("test"),
        "offered test");
    expect(
        Preflight.Offer.read("ready", false, null, null)
            .button()
            .equals(Words.say("Retry", "Reintentar")),
        "no target");
    tests += 3;
    for (Object[] row :
        new Object[][] {
          {"ready", false, true, null}, {"ready", false, "f".repeat(63), null},
          {"busy", false, target, null}, {"ready", true, target, null},
          {"chrome", false, target, "unknown"}, {"chrome", false, null, "start"},
          {"ready", false, target, "blocked"}, {"chrome", false, null, 1}
        }) {
      expect(
          Preflight.parse(row[0], row[1], row[2], row[3]) == INVALID,
          "contradictory offer accepted");
      tests++;
    }
    for (Object[] malformed :
        new Object[][] {
          {null, false},
          {"ready", null},
          {"ready", "false"},
          {"ready", 0},
          {"test", false},
          {"unknown", false},
          {"chrome", true},
          {17, false}
        }) {
      expect(
          Preflight.parse(malformed[0], malformed[1], null, null) == INVALID,
          "invalid readiness accepted");
    }
    tests++;
    Exception[] failures = {
      new SSLHandshakeException("host-secret"),
      new Preflight.Rejected(),
      new Preflight.BadReply(),
      new SocketTimeoutException("host-secret"),
      new IOException("host-secret"),
      new IllegalArgumentException("host-secret")
    };
    Preflight.Link[] expected = {TLS, AUTH, INVALID, UNREACHABLE, UNREACHABLE, INVALID};
    for (int i = 0; i < failures.length; i++) {
      Preflight.Link link = Preflight.failure(failures[i], true);
      expect(link == expected[i] && !link.verifiedBridge(), "transport failure " + i);
      expect(
          !(link.summary + link.bridge + link.chrome).contains("host-secret"), "leaked exception");
      expect(Preflight.failure(failures[i], false) == WIFI_CHANGED, "ignored Wi-Fi change");
    }
    tests += 2;
  }

  static void mic() {
    expect(Preflight.Mic.assess(false, false, true) == Preflight.Mic.DENIED, "permission");
    expect(Preflight.Mic.assess(true, true, true) == Preflight.Mic.MUTED, "microphone mute");
    expect(Preflight.Mic.assess(true, false, false) == Preflight.Mic.MISSING, "mic route");
    expect(Preflight.Mic.assess(true, null, true) == Preflight.Mic.UNKNOWN, "unknown mute");
    expect(Preflight.Mic.assess(true, false, null) == Preflight.Mic.UNKNOWN, "unknown route");
    expect(Preflight.Mic.assess(true, false, true) == Preflight.Mic.ALLOWED, "permission only");
    tests += 6;
  }

  static class Fake implements ToneCheck.Output {
    String fault;
    int head, written, nonzero, firstSound = -1;
    long time;

    Fake(String fault) {
      this.fault = fault;
    }

    public int bufferFrames() {
      return fault.equals("buffer") ? 0 : 2560;
    }

    public int write(short[] samples, int offset, int length) {
      if (fault.equals("write")) return -1;
      if (fault.equals("blocked")) return 0;
      ToneCheck.Route beforeWrite = route();
      int n = Math.min(length, 147);
      for (int i = 0; i < n; i++)
        if (samples[offset + i] != 0) {
          expect(
              beforeWrite == ToneCheck.Route.BUILTIN && head > 0, "tone before confirmed speaker");
          if (firstSound == -1) firstSound = written + i;
          nonzero++;
        }
      written += n;
      return n;
    }

    public ToneCheck.Route route() {
      if (fault.equals("other") || (fault.equals("switch") && nonzero > 0))
        return ToneCheck.Route.OTHER;
      if (fault.equals("unknown") || time < 16) return ToneCheck.Route.UNKNOWN;
      if (fault.equals("lost") && nonzero > 0) return ToneCheck.Route.UNKNOWN;
      return ToneCheck.Route.BUILTIN;
    }

    public int position() {
      if (fault.equals("jump")) return written + 1;
      if (fault.equals("reset") && nonzero > 0) return 0;
      return head;
    }

    public long now() {
      return time;
    }

    public void waitForProgress() {
      time += 8;
      if (fault.equals("frozen") || (fault.equals("partial") && nonzero > 0)) return;
      head = Math.min(written, head + (fault.equals("slow") ? 1 : 128));
    }

    public boolean cancelled() {
      return fault.equals("cancelled") && time > 24;
    }
  }

  static void tones() throws Exception {
    Fake working = new Fake("ok");
    expect(ToneCheck.play(working) == ASK, "technical success requires confirmation");
    expect(working.firstSound >= 3200 && working.nonzero > 4700, "tone sequence");
    expect(
        working.head == working.written && working.written == 3200 + ToneCheck.samples().length,
        "unplayed tail");
    expect(ASK.confirm(false) == MISSED && ASK.confirm(true) == HEARD, "confirmation");
    for (ToneCheck.Result status : ToneCheck.Result.values()) {
      if (status != ASK) expect(status.confirm(true) == status, "confirmation bypass " + status);
    }
    tests += 2;
    String[] faults = {
      "buffer",
      "write",
      "blocked",
      "other",
      "unknown",
      "switch",
      "lost",
      "jump",
      "reset",
      "frozen",
      "partial",
      "slow",
      "cancelled"
    };
    ToneCheck.Result[] results = {
      ERROR, ERROR, STALLED, ROUTE, ROUTE, ROUTE, ROUTE, ERROR, ERROR, STALLED, STALLED, STALLED,
      CANCELLED
    };
    for (int i = 0; i < faults.length; i++) {
      Fake fake = new Fake(faults[i]);
      ToneCheck.Result result = ToneCheck.play(fake);
      expect(result == results[i], faults[i] + " returned " + result);
      expect(fake.time <= 4010, "unbounded wait");
      if (faults[i].equals("unknown") || faults[i].equals("other") || faults[i].equals("frozen"))
        expect(fake.nonzero == 0, "sound on unconfirmed output");
      tests++;
    }
  }

  public static void main(String[] args) throws Exception {
    network();
    mic();
    tones();
    System.out.println("Preflight: " + tests + " scenarios passed");
  }
}
