package dev.takove.wristdots;

import static dev.takove.wristdots.Words.say;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/** Offline emulator checks. Does not request mic access or connect to a network. */
public class WatchChecks extends Instrumentation {
  private WristActivity a;
  private int checks;
  private String language;

  @Override
  public void onCreate(Bundle args) {
    super.onCreate(args);
    language = args == null ? null : args.getString("language");
    start();
  }

  private void require(boolean ok, String msg) {
    if (!ok) throw new AssertionError(msg);
    checks++;
  }

  private View find(View root, String label) {
    if (label.contentEquals(
        root.getContentDescription() == null ? "" : root.getContentDescription())) return root;
    if (root instanceof TextView && ((TextView) root).getText().toString().equals(label))
      return root;
    if (root instanceof ViewGroup) {
      ViewGroup vg = (ViewGroup) root;
      for (int i = 0; i < vg.getChildCount(); i++) {
        View match = find(vg.getChildAt(i), label);
        if (match != null) return match;
      }
    }
    return null;
  }

  private void until(String name, BooleanSupplier ready) {
    for (int i = 0; i < 75; i++) {
      final boolean[] r = {false};
      runOnMainSync(() -> r[0] = ready.getAsBoolean());
      if (r[0]) {
        checks++;
        return;
      }
      SystemClock.sleep(80);
    }
    throw new AssertionError(name);
  }

  private void await(String text) {
    until("Missing " + text, () -> find(a.face, text) != null);
  }

  private void tap(String label) {
    await(label);
    runOnMainSync(() -> find(a.face, label).performClick());
    waitForIdleSync();
  }

  private void snap(String name) throws Exception {
    SystemClock.sleep(240);
    AtomicReference<Bitmap> capture = new AtomicReference<>();
    runOnMainSync(
        () -> {
          Bitmap img =
              Bitmap.createBitmap(a.face.getWidth(), a.face.getHeight(), Bitmap.Config.ARGB_8888);
          Canvas canvas = new Canvas(img);
          Path mask = new Path();
          float r = img.getWidth() / 2f;
          mask.addCircle(r, r, r, Path.Direction.CW);
          canvas.clipPath(mask);
          a.face.draw(canvas);
          capture.set(img);
        });
    try (OutputStream out = a.openFileOutput(name + ".png", Context.MODE_PRIVATE)) {
      capture.get().compress(Bitmap.CompressFormat.PNG, 100, out);
    }
    capture.get().recycle();
  }

  private void back() {
    runOnMainSync(a::onBackPressed);
    waitForIdleSync();
  }

  private void fixture() {
    runOnMainSync(
        () -> {
          VoiceClip clip = new VoiceClip();
          short[] block = new short[640];
          for (int i = 0; i < 105; i++) {
            double gain =
                Math.pow(Math.sin(i / 9.0), 6) * 7400 + Math.pow(Math.sin(i / 2.0), 8) * 220 + 52;
            for (int n = 0; n < block.length; n++) block[n] = (short) (Math.sin(n / 10.0) * gain);
            clip.append(block, block.length);
          }
          try {
            var f = WristActivity.class.getDeclaredField("clip");
            f.setAccessible(true);
            f.set(a, clip);
            var m = WristActivity.class.getDeclaredMethod("review");
            m.setAccessible(true);
            m.invoke(a);
          } catch (Exception e) {
            throw new IllegalStateException(e);
          }
        });
  }

  @Override
  public void onStart() {
    Bundle result = new Bundle();
    try {
      Context c = getTargetContext();
      require(c.getPackageName().equals("dev.takove.wristdots.dev"), "Debug package only");
      require(
          Build.FINGERPRINT.contains("generic")
              || Build.MODEL.contains("sdk")
              || Build.HARDWARE.startsWith("ranchu")
              || Build.MODEL.contains("Android SDK"),
          "Emulator only");
      require(!WristLink.paired(c), "Needs a clean unpaired emulator");
      require(
          c.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
              != android.content.pm.PackageManager.PERMISSION_GRANTED,
          "Revoke debug mic permission first");
      Inbox db = Inbox.of(c);
      require(db.list(null).isEmpty(), "Use a disposable emulator with an empty inbox");
      Intent launch =
          new Intent(c, WristActivity.class)
              .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
      a = (WristActivity) startActivitySync(launch);
      until("Focus", () -> a.hasWindowFocus());
      if (language != null) {
        require(
            Locale.getDefault().getLanguage().equals(language),
            "Test language mismatch, got " + Locale.getDefault().getLanguage());
        await(language.equals("es") ? "Ajustes. En el reloj" : "Settings. On watch");
      }
      result.putString("language", Locale.getDefault().getLanguage());
      String home = say("Try a sample reply", "Probar una respuesta");
      String example = "Meet me in Bogotá. Nos vemos a las cinco.";
      String keyboard = say("Write a note", "Escribir una nota");
      String save = say("Save locally", "Guardar aquí");
      await(home);
      snap("home");
      tap(home);
      await(example);
      snap("reader");
      tap(say("Change reading language", "Cambiar idioma"));
      await(say("Sample · ES", "Ejemplo · ES"));
      back();
      tap(keyboard);
      await(save);
      String phrase = say("Pick up coffee on the way home.", "Comprar café de regreso a casa.");
      runOnMainSync(
          () -> {
            for (int j = 0; j < a.face.getChildCount(); j++)
              if (a.face.getChildAt(j) instanceof EditText field) field.setText(phrase);
          });
      snap("keyboard");
      tap(save);
      await(say("Saved here", "Guardado"));
      snap("saved");
      require(db.list(null).size() == 1 && db.list(null).get(0).text.equals(phrase), "Typed note");
      tap(say("Open saved note", "Abrir nota guardada"));
      await(phrase);
      back();
      await(say("Inbox", "Bandeja"));
      back();
      await(home);
      fixture();
      await(save);
      snap("review");
      tap(say("Discard", "Descartar"));
      require(db.list(null).size() == 1, "Discard");
      fixture();
      tap(save);
      await(say("Saved here", "Guardado"));
      back();
      await(home);
      tap(say("Inbox", "Bandeja"));
      await(VoiceClip.label(4200));
      snap("inbox");
      String id = db.list(null).get(0).id;
      require(db.audio(id).ms() == 4200, "WAV round trip");
      tap(VoiceClip.label(4200));
      await(say("My note", "Mi nota"));
      snap("detail");
      tap(say("Delete", "Borrar"));
      tap(say("Cancel", "Cancelar"));
      await(say("My note", "Mi nota"));
      tap(say("Delete", "Borrar"));
      tap(say("Delete", "Borrar"));
      await(phrase);
      require(db.get(id) == null, "Item removed");
      back();
      await(home);
      tap(say("Settings. On watch", "Ajustes. En el reloj"));
      await(say("Connect my dot", "Conectar mi dot"));
      snap("settings");
      ActivityMonitor monitor = addMonitor(ConnectActivity.class.getName(), null, false);
      tap(say("Connect my dot", "Conectar mi dot"));
      ConnectActivity connect = (ConnectActivity) waitForMonitorWithTimeout(monitor, 3000);
      removeMonitor(monitor);
      require(connect != null, "Shared setup screen");
      until("Setup window", () -> PairProvider.available() && connect.hasWindowFocus());
      runOnMainSync(() -> find(connect.face, say("Cancel", "Cancelar")).performClick());
      require(!PairProvider.available() && !WristLink.paired(a), "Setup closed");
      runOnMainSync(connect::finish);
      until("Returned to notes", a::hasWindowFocus);
      await(home);
      for (int i = 0; i < 14; i++) db.create("Item " + i, null, 0, false);
      require(db.list(null).size() == 12, "Storage cap");
      String local = db.list(null).get(0).id;
      require(!db.receipt(local, "answered", "wrong"), "Local never becomes remote");
      String sent = db.create("Sample", null, 0, true);
      require(db.receipt(sent, "accepted", ""), "Accepted");
      require(db.receipt(sent, "answered", example), "Reply stored");
      require(!db.receipt(sent, "answered", "wrong"), "Answer immutable");
      require(db.get(sent).answer.equals(example), "Exact reply");
      db.clear();
      require(db.list(null).isEmpty(), "Cleared");
      byte[] fake = new byte[32];
      new java.security.SecureRandom().nextBytes(fake);
      String host = "example.sandbox.chatgpt.site";
      var profile =
          new org.json.JSONObject()
              .put("origin", "https://" + host)
              .put("device", android.util.Base64.encodeToString(fake, android.util.Base64.NO_WRAP))
              .put("service", java.util.UUID.randomUUID().toString());
      String offer = profile.toString();
      require(host.equals(WristLink.validate(offer)), "Private Site address");
      for (String invalid :
          new String[] {
            "http://" + host,
            "https://" + host + "/extra",
            "https://" + host + ".example.org",
            "https://localhost",
            "https://a@" + host
          }) {
        boolean accepted = true;
        try {
          WristLink.validate(profile.put("origin", invalid).toString());
        } catch (Exception expected) {
          accepted = false;
        }
        require(!accepted, "Rejected wrong destination");
      }
      try {
        WristLink.save(a, offer, false);
        require(WristLink.paired(a) && !WristLink.speechEnabled(a), "Text-only connection");
        require(WristLink.credentials(a).equals(offer), "Profile round trip");
        String disk = a.getSharedPreferences("private", 0).getAll().toString();
        require(
            !disk.contains(host)
                && !disk.contains(profile.getString("device"))
                && !disk.contains(profile.getString("service")),
            "No readable profile data");
        boolean overwrite = false;
        try {
          WristLink.save(a, offer, true);
          overwrite = true;
        } catch (Exception expected) {
        }
        require(!overwrite, "Connection cannot be replaced");
        String pending = db.create("Pending", null, 0, true);
        db.endSession();
        require(
            "expired".equals(db.get(pending).state) && !db.receipt(pending, "answered", example),
            "Stale reply ignored");
        db.clear();
      } finally {
        WristLink.disconnect(a);
      }
      require(
          !WristLink.paired(a) && !WristLink.speechEnabled(a), "No credentials after disconnect");
      String link = new WireCheck().check(a);
      require(!WristLink.paired(a), "Offline transport and cleanup");
      runOnMainSync(a::finish);
      waitForIdleSync();
      checks += new CompanionChecks(this).exercise(link);
      checks += new PortraitChecks().run(getTargetContext());
      checks += new ReactionChecks().run(getTargetContext());
      result.putInt("checks", checks);
      result.putString("screens", "home,reader,review,inbox,detail,saved,settings,keyboard");
      finish(Activity.RESULT_OK, result);
    } catch (Throwable e) {
      result.putString("failed", e.toString());
      android.util.Log.e("WatchChecks", "Offline check failed", e);
      finish(Activity.RESULT_CANCELED, result);
    }
  }
}
