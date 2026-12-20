package dev.takove.wristdots;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Local history for the watch-only conversation. Never combines it with the web transcript. */
final class ThreadBook {
  private static final String AAD = "standalone.rows.v1";

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences(WatchChannel.DRAFT, 0);
  }

  // Polling only needs IDs and timestamps. Never cache a decrypted transcript.
  // Invalidate this index whenever the encrypted preference changes.
  private static final class Receipt {
    final String state;
    final long when;

    Receipt(String value, long at) {
      state = value;
      when = at;
    }
  }

  private static String indexed;
  private static final java.util.LinkedHashMap<String, Receipt> receipts =
      new java.util.LinkedHashMap<>();

  private static void index(String sealed, JSONArray rows) {
    receipts.clear();
    for (int i = 0; i < rows.length(); i++) {
      JSONObject o = rows.optJSONObject(i);
      if (o == null || !o.optBoolean("me")) continue;
      String state = o.optString("state", "");
      if ("accepted".equals(state) || "unknown".equals(state) || "sending".equals(state))
        receipts.put(o.optString("id", ""), new Receipt(state, o.optLong("at")));
    }
    indexed = sealed;
  }

  private static void ensureIndex(Context c) throws Exception {
    if (!prefs(c).getString("book", "").equals(indexed)) load(c);
  }

  private static JSONArray load(Context c) throws Exception {
    String wrapped = prefs(c).getString("book", "");
    if (wrapped.isEmpty()) {
      JSONArray empty = new JSONArray();
      index("", empty);
      return empty;
    }
    JSONArray all = new JSONArray(LocalHistory.open(AAD, wrapped));
    JSONArray rows = new JSONArray();
    long now = System.currentTimeMillis();
    for (int i = Math.max(0, all.length() - 20); i < all.length(); i++) {
      JSONObject item = all.getJSONObject(i);
      if (WristReceipt.keep(now, item.getLong("at"))) rows.put(item);
    }
    if (rows.length() != all.length()) save(c, rows, false);
    else index(wrapped, rows);
    return rows;
  }

  private static void save(Context c, JSONArray all, boolean finish) throws Exception {
    JSONArray rows = new JSONArray();
    for (int i = Math.max(0, all.length() - 20); i < all.length(); i++)
      rows.put(all.getJSONObject(i));
    SharedPreferences.Editor e = prefs(c).edit();
    String sealed = rows.length() > 0 ? LocalHistory.seal(AAD, rows.toString()) : "";
    if (rows.length() > 0) e.putString("book", sealed);
    else e.remove("book");
    if (finish) {
      if (!prefs(c).contains("pendingNoteMs")) e.remove("protectedDraft").remove("draft");
      e.remove("pendingNoteMs").remove("pending").remove("pendingAt");
    }
    if (!e.commit()) throw new java.io.IOException();
    index(sealed, rows);
  }

  static synchronized void clear(Context c) {
    receipts.clear();
    indexed = null;
    prefs(c).edit().remove("book").apply();
  }

  static synchronized JSONArray display(Context c) {
    try {
      JSONArray list = load(c);
      long now = System.currentTimeMillis();
      for (int i = 0; i < list.length(); i++) {
        JSONObject m = list.getJSONObject(i);
        if (!m.getBoolean("me")) continue;
        String s = m.optString("state");
        String detail = "";
        if ("unknown".equals(s) || "sending".equals(s))
          detail = Words.say("Unconfirmed", "Sin confirmar");
        if ("rejected".equals(s)) detail = Words.say("Not delivered", "No entregado");
        if ("expired".equals(s)
            || ("accepted".equals(s) && now - m.getLong("at") >= WristReceipt.HOUR))
          detail = Words.say("No reply", "Sin respuesta");
        if (!detail.isEmpty()) m.put("text", m.getString("text") + "\n· " + detail);
      }
      return list;
    } catch (Exception failed) {
      return null;
    }
  }

  static synchronized List<String> pending(Context c) {
    ArrayList<String> out = new ArrayList<>();
    try {
      ensureIndex(c);
      long now = System.currentTimeMillis();
      for (java.util.Map.Entry<String, Receipt> entry : receipts.entrySet()) {
        Receipt r = entry.getValue();
        if (WristReceipt.waiting(r.state, now, r.when)) out.add(entry.getKey());
      }
    } catch (Exception ignored) {
    }
    return out;
  }

  static synchronized long age(Context c, String id) {
    try {
      ensureIndex(c);
      Receipt r = receipts.get(id);
      if (r != null) return System.currentTimeMillis() - r.when;
    } catch (Exception ignored) {
    }
    return WristReceipt.DAY;
  }

  static synchronized boolean stageNote(Context c, String key, int ms) {
    SharedPreferences p = prefs(c);
    if (ms < 400 || ms > 20000 || p.contains("pending") || key.isEmpty()) return false;
    return p.edit()
        .putString("pending", key)
        .putLong("pendingAt", System.currentTimeMillis())
        .putInt("pendingNoteMs", ms)
        .commit();
  }

  static synchronized String finish(Context c, String id, String value, JSONObject response) {
    // The pre-send write is durable. A crashed process recovers by receipt only.
    String state = response.optString("state", "unknown");
    SharedPreferences p = prefs(c);
    if (!id.equals(p.getString("pending", ""))) return "stale";
    if (WristReceipt.knownFailure(state)) {
      p.edit().remove("pending").remove("pendingAt").remove("pendingNoteMs").commit();
      return state;
    }
    try {
      long at = p.getLong("pendingAt", System.currentTimeMillis());
      JSONArray list = load(c);
      boolean existed = false;
      for (int i = 0; i < list.length(); i++)
        if (id.equals(list.getJSONObject(i).getString("id"))) existed = true;
      if (!existed) {
        String s = WristReceipt.transition("", state);
        if (System.currentTimeMillis() - at >= WristReceipt.HOUR && !"answered".equals(s))
          s = "expired";
        list.put(
            new JSONObject()
                .put("me", true)
                .put("text", value)
                .put("id", id)
                .put("state", s)
                .put("at", at));
        if ("answered".equals(s)) list.put(answer(id, response));
      }
      save(c, list, true);
      return WristReceipt.confirmed(state) ? "sent" : "unconfirmed";
    } catch (Exception failed) {
      return "storage";
    }
  }

  private static JSONObject answer(String id, JSONObject response) throws Exception {
    if (!id.equals(response.getString("request_id"))) throw new java.io.IOException();
    return new JSONObject()
        .put("me", false)
        .put("id", id)
        .put("text", response.getString("text"))
        .put("at", System.currentTimeMillis());
  }

  static synchronized boolean apply(Context c, String id, JSONObject result) throws Exception {
    ensureIndex(c);
    Receipt before = receipts.get(id);
    if (before == null
        || before.state.equals(WristReceipt.transition(before.state, result.optString("state"))))
      return false;
    JSONArray list = load(c), next = new JSONArray();
    boolean changed = false, received = false;
    for (int i = 0; i < list.length(); i++) {
      JSONObject item = list.getJSONObject(i);
      next.put(item);
      if (!item.getBoolean("me") || !id.equals(item.getString("id"))) continue;
      String old = item.getString("state");
      String state = WristReceipt.transition(old, result.optString("state"));
      if (old.equals(state)) continue;
      item.put("state", state);
      changed = true;
      if ("answered".equals(state)) {
        next.put(answer(id, result));
        received = true;
      }
    }
    if (changed) save(c, next, false);
    return received;
  }
}
