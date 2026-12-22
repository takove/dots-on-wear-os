package dev.takove.wristdots;

import static dev.takove.wristdots.Words.say;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.OutputStream;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.json.*;

/** Extra checks for the daily watch UI. Only called by the offline, emulator-only runner. */
final class CompanionChecks {
  final Instrumentation test;
  final Context c;
  private int count;
  private Activity activity;
  private View root;
  private NoteSheet sheet;

  CompanionChecks(Instrumentation test) {
    this.test = test;
    c = test.getTargetContext();
  }

  private void require(boolean ok, String message) {
    if (!ok) throw new AssertionError(message);
    count++;
  }

  private void main(Runnable action) {
    test.runOnMainSync(action);
  }

  private void waitFor(String what, BooleanSupplier check) {
    boolean[] result = {false};
    for (int i = 0; i < 95; i++) {
      main(() -> result[0] = check.getAsBoolean());
      if (result[0]) {
        count++;
        return;
      }
      SystemClock.sleep(70);
    }
    throw new AssertionError(what);
  }

  private View locate(View v, String name) {
    if (v == null || v.getVisibility() != View.VISIBLE) return null;
    if (name.equals(String.valueOf(v.getContentDescription()))
        || (v instanceof TextView && name.contentEquals(((TextView) v).getText()))) return v;
    if (v instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) v;
      for (int i = 0; i < group.getChildCount(); i++) {
        View found = locate(group.getChildAt(i), name);
        if (found != null) return found;
      }
    }
    return null;
  }

  private void expect(String name) {
    waitFor("Missing " + name, () -> locate(root, name) != null);
  }

  private void ready(String name) {
    waitFor(
        "Control never enabled: " + name,
        () -> {
          View control = locate(root, name);
          return control != null && control.isEnabled();
        });
  }

  private void tap(String name) {
    expect(name);
    main(() -> locate(root, name).performClick());
    test.waitForIdleSync();
  }

  private void close() {
    if (activity != null) {
      main(activity::finish);
      test.waitForIdleSync();
      activity = null;
    }
  }

  private void open(Intent i) {
    close();
    activity =
        test.startActivitySync(
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    root = activity.getWindow().getDecorView();
    waitFor(
        "Focus for " + activity.getClass().getSimpleName(),
        () -> activity.hasWindowFocus() && root.getWidth() > 0);
  }

  private void open(Class<?> cls) {
    open(new Intent(c, cls));
  }

  private void snap(String name) throws Exception {
    SystemClock.sleep(360);
    AtomicReference<Bitmap> captured = new AtomicReference<>();
    main(
        () -> {
          int w = root.getWidth(), h = root.getHeight();
          Bitmap frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
          Canvas canvas = new Canvas(frame);
          Path mask = new Path();
          mask.addCircle(w / 2f, h / 2f, Math.min(w, h) / 2f, Path.Direction.CW);
          canvas.clipPath(mask);
          root.draw(canvas);
          captured.set(frame);
        });
    try (OutputStream out = c.openFileOutput("companion-" + name + ".png", Context.MODE_PRIVATE)) {
      captured.get().compress(Bitmap.CompressFormat.PNG, 100, out);
    }
    captured.get().recycle();
  }

  // Drive only a local call model. No service, recorder, speaker, network or audio permission.
  private void reactions() throws Exception {
    close();
    CallAttempt mock = new CallAttempt(713);
    var current = CallService.class.getDeclaredField("current");
    var input = CallAttempt.class.getDeclaredField("voice");
    var enter =
        CallAttempt.class.getDeclaredMethod(
            "enter", CallAttempt.Phase.class, VoiceTurn.Status.class);
    current.setAccessible(true);
    input.setAccessible(true);
    enter.setAccessible(true);
    VoiceTurn turn = (VoiceTurn) input.get(mock);
    require(current.get(null) == null, "No service owner on test emulator");
    try {
      enter.invoke(mock, CallAttempt.Phase.LIVE, VoiceTurn.Status.LISTENING);
      byte[] block = new byte[VoiceTurn.FRAME];
      for (int j = 1; j < block.length; j += 2) block[j] = 18;
      turn.capture(turn.beginFrame(), block);
      current.set(null, mock);
      open(WatchActivity.class);
      expect(VoiceTurn.Status.LISTENING.text);
      require(CallService.level() > .5f, "Wearer levels reach active scene");
      snap("listen");
      tap(say("Mute", "Silenciar"));
      expect(say("Mic muted", "Micrófono apagado"));
      require(CallService.level() == 0, "Muted input cleared");
      snap("muted");
      enter.invoke(mock, CallAttempt.Phase.LIVE, VoiceTurn.Status.SPEAKING);
      expect(VoiceTurn.Status.SPEAKING.text);
      SpeechMeter.Output meter = new SpeechMeter.Output();
      meter.wrote(block, 0, block.length, true);
      float value = meter.at(block.length / 2);
      turn.output.set(value, SystemClock.uptimeMillis());
      require(
          CallService.muted() && CallService.output(SystemClock.uptimeMillis()) > .6f,
          "Output remains visible on mute");
      final Runnable feed =
          new Runnable() {
            public void run() {
              turn.output.set(value, SystemClock.uptimeMillis());
              root.postDelayed(this, 40);
            }
          };
      main(feed);
      try {
        snap("reply");
      } finally {
        main(() -> root.removeCallbacks(feed));
      }
      snap("pause");
      require(CallService.output(SystemClock.uptimeMillis()) == 0, "Pause clears level");
    } finally {
      close();
      current.set(null, null);
    }
  }

  private void readerCue() throws Exception {
    open(HomeActivity.class);
    final SpeechMeter reading = new SpeechMeter();
    ReadingSheet[] opened = new ReadingSheet[1];
    final Runnable feed =
        new Runnable() {
          public void run() {
            reading.set(.89f, SystemClock.uptimeMillis());
            root.postDelayed(this, 35);
          }
        };
    try {
      main(
          () -> {
            ReadingSheet reader =
                new ReadingSheet(
                    activity,
                    say("See you at five.", "Nos vemos a las cinco."),
                    false,
                    () -> {},
                    () -> {});
            activity.addContentView(reader, new ViewGroup.LayoutParams(-1, -1));
            opened[0] = reader;
          });
      expect(say("Listen to message", "Escuchar mensaje"));
      main(
          () -> {
            opened[0].showReader(reading);
            for (int i = 0; i < opened[0].getChildCount(); i++) {
              View child = opened[0].getChildAt(i);
              if (child instanceof TextView
                  && ((TextView) child).getText().toString().endsWith("Auto"))
                ((TextView) child).setText(say("Reading · EN", "Leyendo · ES"));
            }
            feed.run();
          });
      expect(say("Reading · EN", "Leyendo · ES"));
      snap("narrator");
      main(
          () -> {
            opened[0].showReader(null);
            require(!opened[0].isReading(), "A meter alone cannot start TTS");
          });
    } finally {
      main(() -> root.removeCallbacks(feed));
      close();
    }
  }

  private void note() throws Exception {
    final boolean[] online = {true};
    final int[] sent = {0};
    main(
        () -> {
          sheet =
              new NoteSheet(
                  activity,
                  new NoteSheet.Feedback() {
                    public boolean ready() {
                      return online[0];
                    }

                    public void send(byte[] wav, int ms, boolean hear) {
                      if (ms == 4200 && wav.length == 44 + ms * 32) sent[0]++;
                      java.util.Arrays.fill(wav, (byte) 0);
                    }

                    public void retry() {}

                    public void cancel() {}

                    public void reconnect() {}
                  });
          activity.addContentView(sheet, new ViewGroup.LayoutParams(-1, -1));
          sheet.recording();
          for (int n = 0; n < 45; n++)
            sheet.level(120 * n, .22f + .7f * (float) Math.pow(Math.sin(n * .28), 2));
        });
    expect(say("Recording", "Grabando"));
    snap("recording");
    VoiceClip clip = new VoiceClip();
    short[] block = new short[640];
    for (int i = 0; i < 105; i++) {
      for (int n = 0; n < block.length; n++)
        block[n] = (short) (Math.sin(n * .11) * (290 + Math.pow(Math.sin(i * .23), 4) * 10500));
      clip.append(block, block.length);
    }
    main(() -> sheet.stopped(clip, null));
    expect(say("Play recording", "Escuchar nota"));
    expect(say("Hear reply", "Oír respuesta"));
    ready(say("Send audio to your dot", "Enviar audio a tu dot"));
    snap("voice");
    require(sent[0] == 0, "No automatic voice send");
    main(
        () -> {
          online[0] = false;
          sheet.updateAction();
        });
    tap(say("Check connection", "Comprobar conexión"));
    require(sent[0] == 0, "A retry must not deliver audio");
    main(
        () -> {
          online[0] = true;
          sheet.updateAction();
        });
    ready(say("Send audio to your dot", "Enviar audio a tu dot"));
    require(sent[0] == 0, "Reconnection cannot send a note");
    tap(say("Send audio to your dot", "Enviar audio a tu dot"));
    require(sent[0] == 1, "One explicit audio send");
    main(() -> sheet.release());
  }

  int exercise(String sampleLink) throws Exception {
    require(!MacLink.paired(c) && !WristLink.paired(c), "Empty debug pairing");
    require(c.getSharedPreferences(WatchChannel.DRAFT, 0).getAll().isEmpty(), "Empty debug chat");
    int old = DotStyle.current(c);
    try {
      DotStyle.set(c, 0);
      open(HomeActivity.class);
      expect(say("Local notes", "Notas locales"));
      expect(say("Record locally", "Grabar aquí"));
      expect(say("Call your dot", "Llamar a tu dot"));
      expect(
          say(
              "Connect my dot. Hold to change the look.",
              "Conectar mi dot. Mantén pulsado para cambiar el aspecto."));
      snap("home");
      main(() -> ((HomeActivity) activity).looks());
      for (int i = 0; i < 7; i++)
        expect(DotStyle.NAME[i] + (i == 0 ? say(", selected", ", seleccionado") : ""));
      snap("looks");
      tap("Pip");
      require(DotStyle.current(c) == 6, "Seventh look selected");
      snap("pip");
      DotStyle.set(c, 0);
      open(WatchActivity.class);
      expect(say("Pair Mac", "Vincular Mac"));
      require(!CallService.view().active(), "Opening calls never dials");
      snap("call-offline");
      reactions();
      readerCue();
      open(SoundActivity.class);
      expect(say("Sound", "Sonido"));
      snap("sound");
      open(DiagnosticsActivity.class);
      expect(say("Connections", "Conexiones"));
      snap("settings");
      open(ConnectActivity.class);
      expect(say("Pair Mac", "Vincular Mac"));
      expect(say("Connect my dot", "Conectar mi dot"));
      snap("connect");
      tap(say("Personalize", "Personalizar"));
      require(PairProvider.available(), "Setup is open only on a visible pairing page");
      String payload =
          new JSONObject()
              .put("kind", "profile")
              .put("name", "Lúa")
              .put("language", "auto")
              .put("look", 2)
              .toString();
      require("profile".equals(ConnectActivity.validate(payload)), "Valid local profile");
      main(() -> ((ConnectActivity) activity).offer(payload));
      expect(say("Confirm", "Confirmar"));
      require(DotStyle.current(c) == 0, "Profile awaits owner consent");
      snap("style");
      tap(say("Cancel", "Cancelar"));
      require(
          DotStyle.current(c) == 0 && !PairProvider.available(), "Cancel leaves profile intact");
      for (String bad :
          new String[] {
            "{}",
            "{\"kind\":\"mac\"}",
            payload.replace("Lúa", "untrusted://path"),
            payload.replace("auto", "invalid"),
            payload.replace("Lúa", "two\nlines")
          }) {
        boolean refused = false;
        try {
          ConnectActivity.validate(bad);
        } catch (Exception expected) {
          refused = true;
        }
        require(refused, "Reject malformed offer");
      }
      close();
      require(!PairProvider.available(), "No pairing after leaving setup");
      open(new Intent(c, ConnectActivity.class).putExtra("route", "watch"));
      waitFor("Link listening", PairProvider::available);
      main(() -> ((ConnectActivity) activity).offer(sampleLink));
      expect("example.sandbox.chatgpt.site");
      require(!WristLink.paired(c), "Offer cannot pair silently");
      require(
          !WristLink.validStatus(new JSONObject().put("state", "unauthorized").put("audio", true)),
          "Authentication failure cannot link a watch");
      require(
          !WristLink.validStatus(new JSONObject().put("state", "unlinked")),
          "Incomplete responses cannot link a watch");
      WireCheck.subscribed = false;
      tap(say("Confirm", "Confirmar"));
      waitFor("Site link validated and saved", () -> WristLink.paired(c));
      expect(say("Site linked", "Sitio listo"));
      require(
          "unlinked".equals(WristLink.subscription(c)),
          "Owner can subscribe after private pairing");
      WireCheck.subscribed = true;
      tap(say("Check", "Revisar"));
      waitFor("Subscription check did not update", () -> "ready".equals(WristLink.subscription(c)));
      expect(say("Text + voice notes", "Texto y notas de voz"));
      expect(say("Continue", "Seguir"));
      close();
      require(WatchChannel.preferred(c), "Only paired route is selected");
      require(WristLink.speechEnabled(c), "Audio capability");
      String id = UUID.randomUUID().toString();
      String answer = say("At five. See you there!", "A las cinco. ¡Nos vemos!");
      String message = say("When is coffee?", "¿A qué hora es el café?");
      JSONObject receipt =
          new JSONObject().put("state", "answered").put("request_id", id).put("text", answer);
      require(ThreadBook.stageNote(c, id, 4200), "Stage before delivery");
      require(!ThreadBook.stageNote(c, id, 4200), "Refuse duplicate staging");
      require("sent".equals(ThreadBook.finish(c, id, message, receipt)), "Correlated reply");
      require("stale".equals(ThreadBook.finish(c, id, "other", receipt)), "No replay");
      require(ThreadBook.display(c).length() == 2, "One exchange");
      require(
          !c.getSharedPreferences(WatchChannel.DRAFT, 0).getAll().toString().contains(answer),
          "Conversation encrypted at rest");
      open(ChatActivity.class);
      expect(answer);
      snap("chat");
      main(
          () -> {
            ChatHeading title = (ChatHeading) locateHeading(root);
            if (title != null) title.performClick();
          });
      expect(say("Separate chats", "Chats separados"));
      expect(say("Watch", "Reloj"));
      expect(say("No Mac", "Sin la Mac"));
      snap("routes");
      main(activity::onBackPressed);
      test.waitForIdleSync();
      note();
      close();
      String draft = say("Bring coffee", "Trae café");
      require(
          c.getSharedPreferences(WatchChannel.DRAFT, 0)
              .edit()
              .putString("protectedDraft", LocalHistory.seal("standalone.draft", draft))
              .commit(),
          "Saved text fixture");
      open(ChatActivity.class);
      expect(draft);
      main(activity::onBackPressed);
      test.waitForIdleSync();
      tap(say("Continue draft", "Continuar borrador"));
      expect(draft);
      waitFor(
          "A draft should open for review above the keyboard",
          () -> {
            android.view.WindowInsets insets = root.getRootWindowInsets();
            return insets != null
                && !insets.isVisible(android.view.WindowInsets.Type.ime())
                && !locate(root, draft).hasFocus();
          });
      require(ThreadBook.display(c).length() == 2, "Review alone cannot send a draft");
      close();
      int oldGeneration = WristLink.generation();
      require(WatchChannel.forget(c), "Disconnect Site");
      require(
          "unknown".equals(WristLink.subscription(c)) && WristLink.checkedAt(c) == 0,
          "Clear subscription status");
      WristLink.save(c, sampleLink, true);
      boolean stale = false;
      try {
        WristLink.session(c, oldGeneration);
      } catch (java.io.IOException expected) {
        stale = true;
      }
      require(stale, "A queued send may not cross a disconnect and re-pair");
      require(WatchChannel.forget(c), "Disconnect replacement Site");
      require(!WristLink.paired(c) && !WristLink.speechEnabled(c), "Remove Site and speech state");
      JSONArray after = ThreadBook.display(c);
      require(after == null || after.length() == 0, "No old messages on another connection");
    } finally {
      close();
      if (WristLink.paired(c)) WatchChannel.forget(c);
      DotStyle.set(c, old);
    }
    return count;
  }

  private View locateHeading(View view) {
    if (view instanceof ChatHeading) return view;
    if (view instanceof ViewGroup group)
      for (int i = 0; i < group.getChildCount(); i++) {
        View found = locateHeading(group.getChildAt(i));
        if (found != null) return found;
      }
    return null;
  }
}
