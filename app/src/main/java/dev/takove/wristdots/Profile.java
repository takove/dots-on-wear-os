package dev.takove.wristdots;

import android.app.Application;
import android.content.Context;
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

  static void validate(JSONObject o) throws Exception {
    if (o.length() != 4
        || !"profile".equals(o.getString("kind"))
        || !o.getString("name").matches("[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N} ._'-]{0,17}")
        || !o.getString("language").matches("en|es|auto")
        || o.getInt("look") < 0
        || o.getInt("look") >= DotStyle.ART.length) throw new IOException();
  }

  static void apply(Context c, JSONObject o) throws Exception {
    validate(o);
    String lang = o.getString("language");
    if (!c.getSharedPreferences("wearDotsChat", 0)
        .edit()
        .putString(
            "voiceLanguage", "es".equals(lang) ? "es-CO" : "en".equals(lang) ? "en-US" : "auto")
        .commit()) throw new IOException();
    if (!c.getSharedPreferences("appearance", 0)
        .edit()
        .putInt("style", o.getInt("look"))
        .putString("name", o.getString("name"))
        .putLong("updated", System.currentTimeMillis())
        .commit()) throw new IOException();
    name = o.getString("name");
    changed(c);
  }
}
