package dev.takove.wristdots;

import android.app.*;
import android.content.*;
import android.graphics.drawable.Icon;
import android.os.*;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** One private notification per channel. Never put a message in the notification or intent. */
final class MessageAlert {
  static final int MAC = 57, WATCH = 53;
  static final String ALERTS = "wearDots-messages",
      QUIET = "wearDots-reply-quiet",
      SERVICE = "wearDots-wait-quiet";

  static String channel(Context c) {
    return SoundPrefs.night(c) ? QUIET : ALERTS;
  }

  private static final long TTL = 3600_000;
  private static final Handler ui = new Handler(Looper.getMainLooper());
  private static final ExecutorService io = Executors.newSingleThreadExecutor();
  private static final int[] revision = {0, 0};
  private static final Map<String, Long> seen = new LinkedHashMap<>();
  private static WeakReference<ChatActivity> viewer = new WeakReference<>(null);
  private static String currentMac = "";

  static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("privateAlerts", 0);
  }

  private static int slot(int id) {
    return id == MAC ? 0 : 1;
  }

  private static String field(int id) {
    return "v1." + id;
  }

  private static boolean current(Context c, int id, String key) {
    return key != null
        && (id == MAC || id == WATCH)
        && hash(key).equals(prefs(c).getString(field(id) + ".handle", ""));
  }

  public static final class Dismiss extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
      int id = i.getIntExtra("channel", 0);
      if (current(c, id, i.getIdentifier())) clearStored(c, id);
    }
  }

  private static void clearStored(Context c, int id) {
    String name = field(id);
    if (id == MAC) currentMac = "";
    prefs(c).edit().remove(name).remove(name + ".at").remove(name + ".handle").apply();
  }

  static void expire(Context c) {
    for (int id : new int[] {MAC, WATCH}) {
      String name = field(id);
      if (!prefs(c).contains(name)) continue;
      long age = System.currentTimeMillis() - prefs(c).getLong(name + ".at", 0L);
      if (age < 0 || age >= TTL) clear(c, id);
    }
  }

  static void clear(Context c, int id) {
    revision[slot(id)]++;
    c.getSystemService(NotificationManager.class).cancel(id);
    clearStored(c, id);
  }

  static void watchChat(ChatActivity a, boolean visible) {
    if (visible) viewer = new WeakReference<>(a);
    else if (viewer.get() == a) viewer.clear();
  }

  private static String hash(String t) {
    try {
      return android.util.Base64.encodeToString(
          MessageDigest.getInstance("SHA-256").digest(t.getBytes(StandardCharsets.UTF_8)),
          android.util.Base64.NO_WRAP);
    } catch (Exception impossible) {
      throw new AssertionError();
    }
  }

  static void viewed(Context c, JSONArray rows) {
    if (rows == null || rows.length() == 0) return;
    long now = SystemClock.elapsedRealtime();
    for (int i = Math.max(0, rows.length() - 4); i < rows.length(); i++) {
      JSONObject r = rows.optJSONObject(i);
      if (r != null && !r.optBoolean("me")) seen.put(hash(r.optString("text")), now);
    }
    while (seen.size() > 12) seen.remove(seen.keySet().iterator().next());
    if (currentMac.isEmpty() || Objects.equals(seen.get(currentMac), Long.valueOf(now)))
      clear(c, MAC);
  }

  static boolean cached(ChatActivity a, JSONArray rows) {
    if (currentMac.isEmpty() || rows == null) return true;
    for (int i = rows.length() - 1; i >= Math.max(0, rows.length() - 4); i--) {
      JSONObject row = rows.optJSONObject(i);
      if (row != null
          && !row.optBoolean("me")
          && currentMac.equals(hash(row.optString("text")))
          && a.showingReply(row.optString("text"))) {
        viewed(a, rows);
        return true;
      }
    }
    return false;
  }

  private static boolean visible(String text) {
    ChatActivity a = viewer.get();
    if (a != null && a.showingReply(text)) return true;
    Long at = seen.get(hash(text));
    return at != null && SystemClock.elapsedRealtime() - at < 6500;
  }

  static void watchReply(Context c, JSONArray delivered, String id) {
    String text = "";
    if (delivered != null)
      for (int i = delivered.length() - 1; i >= 0; i--) {
        JSONObject row = delivered.optJSONObject(i);
        if (row != null && !row.optBoolean("me") && id.equals(row.optString("id"))) {
          text = row.optString("text", "");
          break;
        }
      }
    post(c, WATCH, text);
  }

  static void post(Context context, int id, String text) {
    post(context, id, text, null, 0);
  }

  static void incoming(Context c, String body, JSONArray window) {
    // Only accept the paired relay's bounded history containing this exact
    // settled reply. Never manufacture a partial conversation from an alert.
    boolean match = false;
    if (window != null && window.length() <= 20) {
      for (int i = window.length() - 1; i >= 0; i--) {
        JSONObject row = window.optJSONObject(i);
        if (row == null
            || !(row.opt("me") instanceof Boolean)
            || !(row.opt("text") instanceof String)
            || row.optString("text").length() > 12000) {
          match = false;
          break;
        }
        if (!row.optBoolean("me") && body.equals(row.optString("text"))) match = true;
      }
    }
    post(c, MAC, body, match ? window : null, match ? LocalHistory.ticket() : 0);
  }

  private static void post(Context context, int id, String text, JSONArray window, long ticket) {
    Context c = context.getApplicationContext();
    if (!ReplyWait.mayPost(c) || (id == MAC && visible(text))) return;
    String key = UUID.randomUUID().toString();
    int expected = ++revision[slot(id)];
    if (id == MAC) currentMac = hash(text);
    io.execute(
        () -> {
          if (window != null && ReplyWait.enabled(c)) LocalHistory.save(c, window, ticket);
          String encrypted = "";
          try {
            if (!text.trim().isEmpty())
              encrypted =
                  LocalHistory.seal(
                      field(id) + "#" + key,
                      new JSONObject()
                          .put("at", System.currentTimeMillis())
                          .put("text", text)
                          .toString());
          } catch (Exception ignored) {
          }
          String blob = encrypted;
          ui.post(
              () -> {
                if (revision[slot(id)] != expected
                    || !ReplyWait.mayPost(c)
                    || (id == MAC && visible(text))) return;
                if (!blob.isEmpty()) {
                  String name = field(id);
                  prefs(c)
                      .edit()
                      .putString(name, blob)
                      .putString(name + ".handle", hash(key))
                      .putLong(name + ".at", System.currentTimeMillis())
                      .apply();
                  ui.postDelayed(
                      () -> {
                        if (current(c, id, key)) clear(c, id);
                      },
                      TTL);
                } else clearStored(c, id);
                NotificationManager nm = c.getSystemService(NotificationManager.class);
                try {
                  nm.notify(id, build(c, id, blob.isEmpty() ? null : key));
                } catch (SecurityException revoked) {
                  clear(c, id);
                }
              });
        });
  }

  static Intent chat(Context c, int id) {
    return new Intent()
        .setClassName(
            c, ChatActivity.class.getPackage().getName() + (id == MAC ? ".MacReply" : ".Respuesta"))
        .addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
  }

  static Intent note(Context c) {
    return chat(c, WATCH).putExtra("watch_note", true);
  }

  static boolean fastNote(Context c) {
    return WatchChannel.installed(c)
        && c.getSharedPreferences("wearDotsChat", 0).getBoolean("fastNote", false);
  }

  // The static watch face forwards a chat intent. Use only local
  // delivery metadata for routing. Do not wake the radio or read a body here.
  static Intent destination(Context c, Intent explicit) {
    String name = explicit.getComponent().getClassName();
    if (name.endsWith(".Dictate")
        || name.endsWith(".ChatActivity") && explicit.getBooleanExtra("voice", false))
      return fastNote(c) ? note(c) : explicit;
    if (!name.endsWith(".ChatActivity") || explicit.getBooleanExtra("from_home", false))
      return explicit;
    SharedPreferences p = prefs(c);
    int route = 0;
    long newest = 0, now = System.currentTimeMillis();
    for (int id : new int[] {MAC, WATCH}) {
      long at = p.getLong(field(id) + ".at", 0);
      if (at > newest
          && now >= at
          && now - at < TTL
          && p.contains(field(id))
          && (id == MAC || WatchChannel.installed(c))) {
        newest = at;
        route = id;
      }
    }
    return route == 0 ? explicit : chat(c, route);
  }

  // Only an immutable, unexpired action created by us can request dictation from a message.
  static boolean replyByVoice(Context c, Intent intent) {
    String name = intent.getComponent().getClassName();
    int id = name.endsWith(".MacReply") ? MAC : name.endsWith(".Respuesta") ? WATCH : 0;
    if (id == 0 || !intent.getBooleanExtra("dictate_reply", false)) return false;
    intent.removeExtra("dictate_reply");
    long age = System.currentTimeMillis() - prefs(c).getLong(field(id) + ".at", 0);
    return age >= 0 && age < TTL && current(c, id, intent.getIdentifier()) && ReplyWait.enabled(c);
  }

  static final class Latest {
    final int route;
    final long at;
    final PendingIntent listen;

    Latest(int id, long when, PendingIntent action) {
      route = id;
      at = when;
      listen = action;
    }
  }

  // Never decrypt chat text on Home. Reuse the system's one-shot action, including
  // after a process restart. No notification listener permission or background polling.
  static void latest(Context c, java.util.function.Consumer<Latest> result) {
    Context app = c.getApplicationContext();
    io.execute(
        () -> {
          Latest newest = null;
          try {
            SharedPreferences p = prefs(app);
            if ((p.contains(field(MAC)) || p.contains(field(WATCH))) && ReplyWait.enabled(app)) {
              long now = System.currentTimeMillis();
              for (android.service.notification.StatusBarNotification s :
                  app.getSystemService(NotificationManager.class).getActiveNotifications()) {
                int id = s.getId();
                if ((id != MAC && id != WATCH) || !app.getPackageName().equals(s.getPackageName()))
                  continue;
                long at = p.getLong(field(id) + ".at", 0);
                if (at <= 0 || now < at || now - at >= TTL || (newest != null && newest.at >= at))
                  continue;
                Notification.Action[] actions = s.getNotification().actions;
                if (actions != null)
                  for (Notification.Action a : actions)
                    if (Words.say("Listen", "Escuchar").contentEquals(a.title)
                        && a.actionIntent != null) newest = new Latest(id, at, a.actionIntent);
              }
            }
          } catch (RuntimeException unavailable) {
            /* Chat and microphone remain available. */
          }
          Latest pick = newest;
          ui.post(() -> result.accept(pick));
        });
  }

  static Notification build(Context c, int id, String key) {
    Intent open = chat(c, id);
    PendingIntent action =
        PendingIntent.getActivity(
            c, id, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    String channel = channel(c);
    Notification.Builder b =
        new Notification.Builder(c, channel)
            .setSmallIcon(R.drawable.ic_chat)
            .setContentTitle(
                id == MAC
                    ? Words.say("Message from your dot", "Mensaje de tu dot")
                    : Words.say("Your dot replied", "Tu dot respondió"))
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setOnlyAlertOnce(QUIET.equals(channel))
            .setLocalOnly(true)
            .setContentIntent(action)
            .setAutoCancel(true)
            .setTimeoutAfter(TTL);
    if (key != null) {
      Intent dismiss = new Intent(c, Dismiss.class).setIdentifier(key).putExtra("channel", id);
      b.setDeleteIntent(
          PendingIntent.getBroadcast(
              c, id, dismiss, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT));
      Intent play =
          new Intent(c, ListenActivity.class)
              .setIdentifier(key)
              .putExtra("channel", id)
              .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
      PendingIntent listen =
          PendingIntent.getActivity(
              c, id + 90, play, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
      Notification.Action.Builder hear =
          new Notification.Action.Builder(
              Icon.createWithResource(c, R.drawable.ic_speaker),
              Words.say("Listen", "Escuchar"),
              listen);
      if (Build.VERSION.SDK_INT >= 31) hear.setAuthenticationRequired(true);
      b.addAction(hear.build());
      Intent voice = chat(c, id).setIdentifier(key).putExtra("dictate_reply", true);
      PendingIntent dictate =
          PendingIntent.getActivity(
              c, id + 190, voice, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
      Notification.Action.Builder answer =
          new Notification.Action.Builder(
              Icon.createWithResource(c, R.drawable.ic_mic),
              Words.say("Dictate", "Dictar"),
              dictate);
      if (Build.VERSION.SDK_INT >= 31) answer.setAuthenticationRequired(true);
      b.addAction(answer.build());
    }
    return b.build();
  }

  static void read(Context c, int id, String key, java.util.function.Consumer<String> callback) {
    io.execute(
        () -> {
          String value = "";
          try {
            String sealed = prefs(c).getString(field(id), "");
            JSONObject row = new JSONObject(LocalHistory.open(field(id) + "#" + key, sealed));
            long age = System.currentTimeMillis() - row.getLong("at");
            if (age >= 0 && age < TTL) value = row.getString("text");
          } catch (Exception stale) {
          }
          String result = value;
          ui.post(
              () -> {
                if (result.isEmpty() || !current(c, id, key)) {
                  callback.accept("");
                  return;
                }
                // The one-shot action consumes this exact notification, never its successor.
                // Leave any successor currently being encrypted alone.
                c.getSystemService(NotificationManager.class).cancel(id);
                clearStored(c, id);
                callback.accept(result);
              });
        });
  }
}
