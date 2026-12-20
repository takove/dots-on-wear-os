package dev.takove.wristdots;

import android.content.Context;
import android.content.Intent;
import java.io.IOException;
import org.json.JSONObject;

/** Conversation and library use one owner's encrypted Site profile. */
final class WatchChannel {
  static final String STORE = "notifications";
  static final String DRAFT = "watchConversation";

  private WatchChannel() {}

  static boolean installed(Context c) {
    return WristLink.paired(c);
  }

  static boolean preferred(Context c) {
    return installed(c)
        && (!MacLink.paired(c) || c.getSharedPreferences("routes", 0).getBoolean("watch", true));
  }

  static void select(Context c, boolean watch) {
    c.getSharedPreferences("routes", 0).edit().putBoolean("watch", watch).apply();
  }

  static String status(Context c) throws Exception {
    return WristLink.status(c);
  }

  static JSONObject read(Context c, String id) throws Exception {
    return WristLink.read(c, id);
  }

  static JSONObject send(Context c, int generation, String id, String text) throws Exception {
    return WristLink.send(WristLink.session(c, generation), id, text);
  }

  static JSONObject voice(
      Context c, int generation, String id, byte[] audio, String language, String caption)
      throws Exception {
    if (!WristLink.speechEnabled(c)) throw new IOException("Voice relay unavailable");
    return WristLink.voice(WristLink.session(c, generation), id, audio, language, caption);
  }

  static boolean forget(Context c) {
    if (!WristLink.disconnect(c)) return false;
    c.stopService(new Intent(c, ReplyService.class));
    c.stopService(new Intent(c, ReplyWait.class));
    Inbox.of(c).endSession();
    ThreadBook.clear(c);
    c.getSharedPreferences(DRAFT, 0).edit().clear().commit();
    Profile.changed(c);
    return true;
  }
}
