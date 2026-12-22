package dev.takove.wristdots;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;
import org.json.JSONObject;

/** Personalization is local. A display name or appearance cannot redirect a message. */
public final class Profile extends Application {
  private static volatile String name = "Dot";
  private static volatile int revision;

  public void onCreate() {
    super.onCreate();
    name = getSharedPreferences("appearance", 0).getString("name", "Dot");
  }

  static String name() {
    return name;
  }

  static int revision() {
    return revision;
  }

  static void changed(Context c) {
    revision++;
    new android.os.Handler(android.os.Looper.getMainLooper())
        .post(
            () -> {
              if (!MacLink.paired(c)) MessageAlert.clear(c, MessageAlert.MAC);
              if (!WristLink.paired(c)) MessageAlert.clear(c, MessageAlert.WATCH);
            });
  }

  static boolean validName(String value) {
    return value.matches("[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N} ._'-]{0,17}");
  }

  static void validate(JSONObject o) throws Exception {
    if (o.length() != 4
        || !"profile".equals(o.getString("kind"))
        || !validName(o.getString("name"))
        || !o.getString("language").matches("en|es|auto")
        || o.getInt("look") < 0
        || o.getInt("look") >= DotStyle.ART.length) throw new IOException();
  }

  static void apply(Context c, JSONObject o) throws Exception {
    validate(o);
    save(
        c,
        c.getSharedPreferences("appearance", 0).edit(),
        o.getString("name"),
        o.getString("language"),
        o.getInt("look"));
  }

  static synchronized void save(
      Context c, SharedPreferences.Editor editor, String requestedName, String lang, int look)
      throws IOException {
    if (!lang.isEmpty()
        && !c.getSharedPreferences("wearDotsChat", 0)
            .edit()
            .putString(
                "voiceLanguage", "es".equals(lang) ? "es-CO" : "en".equals(lang) ? "en-US" : "auto")
            .commit()) throw new IOException();
    if (!requestedName.isEmpty()) editor.putString("name", requestedName);
    if (!editor.putInt("style", look).putLong("updated", System.currentTimeMillis()).commit())
      throw new IOException();
    if (!requestedName.isEmpty()) name = requestedName;
    DotStyle.forgetImports();
    changed(c);
    PortraitComplication.refresh(c);
  }
}
