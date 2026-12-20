package dev.takove.wristdots;

import android.content.*;
import android.database.*;
import android.database.sqlite.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Twelve local items. Clear metadata is limited to random IDs, age, delivery state and clip length.
 */
final class Inbox extends SQLiteOpenHelper {
  private static Inbox instance;

  static synchronized Inbox of(Context c) {
    if (instance == null) instance = new Inbox(c.getApplicationContext());
    return instance;
  }

  private Inbox(Context c) {
    super(c, "inbox.db", null, 1);
  }

  public void onCreate(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE item(id TEXT PRIMARY KEY,created INTEGER NOT NULL,state TEXT NOT NULL,ms"
            + " INTEGER NOT NULL,body BLOB,wav BLOB,reply BLOB)");
  }

  public void onUpgrade(SQLiteDatabase db, int old, int next) {
    throw new IllegalStateException("Missing migration");
  }

  static final class Entry {
    final String id, state, text, answer;
    final int ms;
    final long created;

    Entry(Cursor row) throws Exception {
      id = row.getString(0);
      created = row.getLong(1);
      state = row.getString(2);
      ms = row.getInt(3);
      text = unpack(row, 4, "body");
      answer = unpack(row, 5, "reply");
    }

    String unpack(Cursor row, int col, String field) throws Exception {
      if (row.isNull(col)) return "";
      byte[] raw = Vault.open(id + ":" + field, row.getBlob(col));
      try {
        return new String(raw, StandardCharsets.UTF_8);
      } finally {
        Arrays.fill(raw, (byte) 0);
      }
    }

    boolean waiting() {
      return WristReceipt.waiting(state, System.currentTimeMillis(), created);
    }

    boolean saved() {
      return state.equals("local");
    }

    String title() {
      return ms > 0 ? VoiceClip.label(ms) : text;
    }
  }

  synchronized String create(String text, byte[] wav, int ms, boolean send) throws Exception {
    String id = UUID.randomUUID().toString();
    ContentValues row = new ContentValues();
    row.put("id", id);
    row.put("created", System.currentTimeMillis());
    row.put("ms", ms);
    row.put("state", send ? "sending" : "local");
    if (ms > 0) row.put("wav", Vault.seal(id + ":wav", wav));
    else row.put("body", Vault.seal(id + ":body", text.getBytes(StandardCharsets.UTF_8)));
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      db.insertOrThrow("item", null, row);
      db.execSQL(
          "DELETE FROM item WHERE rowid NOT IN (SELECT rowid FROM item ORDER BY rowid DESC LIMIT"
              + " 12)");
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    return id;
  }

  synchronized List<Entry> list(String id) throws Exception {
    ArrayList<Entry> entries = new ArrayList<>();
    try (Cursor c =
        getReadableDatabase()
            .query(
                "item",
                new String[] {"id", "created", "state", "ms", "body", "reply"},
                id == null ? null : "id=?",
                id == null ? null : new String[] {id},
                null,
                null,
                "rowid DESC")) {
      while (c.moveToNext()) entries.add(new Entry(c));
    }
    return entries;
  }

  synchronized Entry get(String id) throws Exception {
    if (id == null) return null;
    List<Entry> rows = list(id);
    return rows.isEmpty() ? null : rows.get(0);
  }

  synchronized VoiceClip audio(String id) throws Exception {
    try (Cursor c =
        getReadableDatabase().rawQuery("SELECT wav FROM item WHERE id=?", new String[] {id})) {
      if (!c.moveToFirst() || c.isNull(0)) throw new IllegalStateException();
      byte[] bytes = Vault.open(id + ":wav", c.getBlob(0));
      try {
        return VoiceClip.restore(bytes);
      } finally {
        Arrays.fill(bytes, (byte) 0);
      }
    }
  }

  synchronized boolean receipt(String id, String state, String reply) throws Exception {
    Entry row = get(id);
    if (row == null
        || row.saved()
        || row.state.equals("answered")
        || row.state.equals("rejected")
        || row.state.equals("expired")) return false;
    String next =
        WristReceipt.knownFailure(state) ? "rejected" : WristReceipt.transition(row.state, state);
    if (row.state.equals(next)) return false;
    ContentValues delta = new ContentValues();
    delta.put("state", next);
    if (next.equals("answered")) {
      if (reply == null || reply.trim().isEmpty() || reply.length() > 4000)
        throw new IllegalArgumentException();
      delta.put("reply", Vault.seal(id + ":reply", reply.getBytes(StandardCharsets.UTF_8)));
    }
    return getWritableDatabase().update("item", delta, "id=?", new String[] {id}) == 1;
  }

  synchronized void remove(String id) {
    getWritableDatabase().delete("item", "id=?", new String[] {id});
  }

  synchronized void clear() {
    getWritableDatabase().delete("item", null, null);
  }

  synchronized void endSession() {
    getWritableDatabase()
        .execSQL("UPDATE item SET state='expired' WHERE state IN ('sending','accepted','unknown')");
  }
}
