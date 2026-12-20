package dev.takove.wristdots;

import android.content.*;
import android.util.Base64;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** A paired installation talks to one owner-controlled Site. There is no default server. */
final class WristLink {
  private static final String SLOT = "link.v1";
  private static volatile int generation;

  static int generation() {
    return generation;
  }

  static synchronized String session(Context c, int expected) throws Exception {
    if (expected != generation || !paired(c)) throw new IOException();
    return credentials(c);
  }

  static String subscription(Context c) {
    return prefs(c).getString("subscription", "unknown");
  }

  static long checkedAt(Context c) {
    return prefs(c).getLong("checkedAt", 0);
  }

  static boolean validStatus(JSONObject result) {
    String status = result.optString("state");
    return ("ready".equals(status) || "unlinked".equals(status))
        && result.opt("audio") instanceof Boolean;
  }

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("private", Context.MODE_PRIVATE);
  }

  static boolean paired(Context c) {
    return prefs(c).contains(SLOT);
  }

  static synchronized String credentials(Context c) throws Exception {
    byte[] raw = Vault.open(SLOT, Base64.decode(prefs(c).getString(SLOT, ""), Base64.NO_WRAP));
    try {
      return new String(raw, StandardCharsets.UTF_8);
    } finally {
      Arrays.fill(raw, (byte) 0);
    }
  }

  static synchronized boolean disconnect(Context c) {
    generation++;
    return prefs(c)
        .edit()
        .remove(SLOT)
        .remove("speech")
        .remove("subscription")
        .remove("checkedAt")
        .commit();
  }

  static String validate(String data) throws Exception {
    JSONObject obj = new JSONObject(data);
    if (obj.length() != 3) throw new IOException();
    String host = obj.getString("origin"),
        key = obj.getString("device"),
        service = obj.getString("service");
    if (host.length() > 93
        || !host.matches(
            "https://[a-z0-9][a-z0-9-]{0,62}([.][a-z0-9][a-z0-9-]{0,62})*[.]chatgpt[.]site")
        || service.length() < 22
        || service.length() > 8192
        || !service.matches("[!-~]+")
        || !key.matches("[a-zA-Z0-9+/]{43}=")
        || Base64.decode(key, Base64.NO_WRAP).length != 32) throw new IOException();
    return host.substring(8);
  }

  static boolean speechEnabled(Context c) {
    return paired(c) && prefs(c).getBoolean("speech", false);
  }

  static JSONObject probe(String data) throws Exception {
    validate(data);
    return post(data, new JSONObject().put("action", "status"));
  }

  static synchronized void save(Context c, String data, boolean voice) throws Exception {
    save(c, data, voice, "unknown");
  }

  static synchronized void save(Context c, String data, boolean voice, String subscription)
      throws Exception {
    validate(data);
    if (paired(c)) throw new IOException();
    byte[] raw = data.getBytes(StandardCharsets.UTF_8);
    try {
      String sealed = Base64.encodeToString(Vault.seal(SLOT, raw), Base64.NO_WRAP);
      generation++;
      if (!prefs(c)
          .edit()
          .putString(SLOT, sealed)
          .putBoolean("speech", voice)
          .putString("subscription", subscription)
          .putLong("checkedAt", System.currentTimeMillis())
          .commit()) throw new IOException();
    } finally {
      Arrays.fill(raw, (byte) 0);
    }
  }

  static String status(Context c) throws Exception {
    String original = credentials(c);
    JSONObject result = post(original, new JSONObject().put("action", "status"));
    synchronized (WristLink.class) {
      if (!paired(c) || !original.equals(credentials(c))) throw new IOException();
      if (validStatus(result)) {
        prefs(c)
            .edit()
            .putBoolean("speech", result.getBoolean("audio"))
            .putString("subscription", result.getString("state"))
            .putLong("checkedAt", System.currentTimeMillis())
            .apply();
      } else {
        prefs(c)
            .edit()
            .putString("subscription", "error")
            .putLong("checkedAt", System.currentTimeMillis())
            .apply();
        if ("unauthorized".equals(result.optString("state"))) return "unauthorized";
        throw new IOException();
      }
    }
    return result.getString("state");
  }

  static JSONObject send(String session, String id, String value) throws Exception {
    JSONObject request =
        new JSONObject().put("action", "send").put("request_id", id).put("text", value);
    return bound(post(session, request), id);
  }

  static JSONObject voice(String session, String id, byte[] wav, String lang, String caption)
      throws Exception {
    if (wav == null
        || wav.length < 6444
        || wav.length > 640044
        || !("auto".equals(lang) || "es".equals(lang) || "en".equals(lang)))
      throw new IOException();
    JSONObject request =
        new JSONObject()
            .put("action", "voice")
            .put("request_id", id)
            .put("text", caption)
            .put("language", lang)
            .put("audio", Base64.encodeToString(wav, Base64.NO_WRAP));
    return bound(post(session, request), id);
  }

  static JSONObject read(Context c, String id) throws Exception {
    return bound(
        post(credentials(c), new JSONObject().put("action", "read").put("request_id", id)), id);
  }

  private static JSONObject bound(JSONObject data, String id) throws Exception {
    String state = data.getString("state");
    if ((data.has("request_id")
            || "answered".equals(state)
            || "accepted".equals(state)
            || "sending".equals(state))
        && !id.equals(data.optString("request_id"))) throw new IOException();
    if ("answered".equals(state)
        && (data.getString("text").trim().isEmpty() || data.getString("text").length() > 4000))
      throw new IOException();
    return data;
  }

  private static JSONObject post(String payload, JSONObject body) throws Exception {
    JSONObject cfg = new JSONObject(payload);
    String t = Long.toString(System.currentTimeMillis() / 1000);
    // Android JSON can escape slashes in Base64. Normalise those optional
    // escapes before signing so even a 20 s upload fits the request limit.
    boolean voice = "voice".equals(body.getString("action"));
    String serialized = body.toString();
    if (voice) serialized = serialized.replace("\\/", "/");
    byte[] raw = serialized.getBytes(StandardCharsets.UTF_8);
    Mac h = Mac.getInstance("HmacSHA256");
    byte[] key = Base64.decode(cfg.getString("device"), Base64.NO_WRAP);
    try {
      h.init(new SecretKeySpec(key, "HmacSHA256"));
    } finally {
      Arrays.fill(key, (byte) 0);
    }
    h.update(("v1." + t + ".").getBytes(StandardCharsets.UTF_8));
    String sig = Base64.encodeToString(h.doFinal(raw), Base64.NO_WRAP);
    HttpsURLConnection conn =
        (HttpsURLConnection) new URL(cfg.getString("origin") + "/wrist/watch").openConnection();
    try {
      conn.setUseCaches(false);
      conn.setInstanceFollowRedirects(false);
      conn.setConnectTimeout(4500);
      if (voice) conn.setRequestProperty("X-Wrist-Voice", "1");
      conn.setReadTimeout(voice ? 18000 : "send".equals(body.getString("action")) ? 11500 : 5500);
      conn.setRequestMethod("POST");
      conn.setRequestProperty("OAI-Sites-Authorization", "Bearer " + cfg.getString("service"));
      conn.setRequestProperty("X-Wrist-Time", t);
      conn.setRequestProperty("X-Wrist-Signature", sig);
      conn.setRequestProperty("Content-Type", "application/json");
      conn.setRequestProperty("Accept", "application/json");
      conn.setDoOutput(true);
      conn.setFixedLengthStreamingMode(raw.length);
      try (OutputStream os = conn.getOutputStream()) {
        os.write(raw);
      }
      int code = conn.getResponseCode();
      if (code == 401 || code == 403) return new JSONObject().put("state", "unauthorized");
      if (code == 409) return new JSONObject().put("state", "rejected");
      if (code == 429) return new JSONObject().put("state", "busy");
      if (code == 400) return new JSONObject().put("state", "invalid");
      if (code != 200
          || conn.getContentType() == null
          || !conn.getContentType().startsWith("application/json")) throw new IOException();
      try (InputStream in = conn.getInputStream()) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[2048];
        int n;
        while ((n = in.read(buf)) != -1) {
          if (out.size() + n > 28000) throw new IOException();
          out.write(buf, 0, n);
        }
        return new JSONObject(out.toString("UTF-8"));
      }
    } finally {
      Arrays.fill(raw, (byte) 0);
      conn.disconnect();
    }
  }
}
