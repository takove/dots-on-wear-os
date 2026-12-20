package dev.takove.wristdots;

import android.app.*;
import android.content.*;
import android.os.*;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** A bounded receipt reader. It has no send operation, microphone or scheduled wakeups. */
public final class ReplyWait extends Service {
  private static final String NOTICES = MessageAlert.ALERTS,
      WORK = MessageAlert.SERVICE,
      QUIET = MessageAlert.QUIET;
  private static final int REPLY = 53, WORKING = 52;
  private static final long LIMIT = 90000L;
  private static final Set<String> active = ConcurrentHashMap.newKeySet();
  private static WeakReference<ChatActivity> viewing = new WeakReference<>(null);
  private final Handler ui = new Handler(Looper.getMainLooper());
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private final Map<String, Long> requests = new LinkedHashMap<>();
  private volatile boolean ended;
  private PowerManager.WakeLock lock;
  private int lastStart;
  private boolean reading;
  private final Runnable check = this::next;
  private final Runnable timeout = this::expire;

  private static NotificationChannel silentChannel(String id, String name, int importance) {
    NotificationChannel ch = new NotificationChannel(id, name, importance);
    ch.setSound(null, null);
    ch.enableVibration(false);
    ch.enableLights(false);
    ch.setShowBadge(false);
    ch.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
    return ch;
  }

  private static volatile boolean created;

  static synchronized void prepare(Context c) {
    if (created) return;
    NotificationManager manager = c.getSystemService(NotificationManager.class);
    NotificationChannel old = manager.getNotificationChannel(QUIET);
    // An explicitly blocked legacy reply channel stays opted out on upgrade.
    if (manager.getNotificationChannel(NOTICES) == null
        && old != null
        && old.getImportance() == NotificationManager.IMPORTANCE_NONE)
      c.getSharedPreferences(WatchChannel.STORE, MODE_PRIVATE)
          .edit()
          .putBoolean("alerts", false)
          .apply();
    NotificationChannel messages =
        new NotificationChannel(
            NOTICES,
            Words.say("WearDots messages", "Mensajes de WearDots"),
            NotificationManager.IMPORTANCE_DEFAULT);
    messages.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
    messages.enableVibration(true);
    manager.createNotificationChannels(
        Arrays.asList(
            messages,
            silentChannel(
                QUIET, Words.say("Night mode", "Modo noche"), NotificationManager.IMPORTANCE_LOW),
            silentChannel(
                WORK,
                Words.say("Connection status", "Estado de conexión"),
                NotificationManager.IMPORTANCE_MIN)));
    created = true;
    MessageAlert.expire(c);
  }

  private static boolean silent(NotificationChannel ch) {
    return ch != null
        && ch.getSound() == null
        && !ch.shouldVibrate()
        && !ch.shouldShowLights()
        && ch.getImportance() <= NotificationManager.IMPORTANCE_LOW;
  }

  static boolean available(Context c) {
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    if (!nm.areNotificationsEnabled()) return false;
    NotificationChannel normal = nm.getNotificationChannel(NOTICES);
    // A changed ringtone or vibration preference on the message channel is valid.
    return normal != null
        && normal.getImportance() != NotificationManager.IMPORTANCE_NONE
        && silent(nm.getNotificationChannel(WORK));
  }

  static boolean mayPost(Context c) {
    return enabled(c)
        && (!SoundPrefs.night(c)
            || silent(c.getSystemService(NotificationManager.class).getNotificationChannel(QUIET)));
  }

  static boolean enabled(Context c) {
    return available(c)
        && c.getSharedPreferences(WatchChannel.STORE, MODE_PRIVATE).getBoolean("alerts", true);
  }

  static void setEnabled(Context c, boolean yes) {
    c.getSharedPreferences(WatchChannel.STORE, MODE_PRIVATE)
        .edit()
        .putBoolean("alerts", yes)
        .apply();
    MacInbox.enable(c, yes);
    if (!yes) {
      c.stopService(new Intent(c, ReplyWait.class));
      cancelNotice(c);
    }
  }

  static void cancelNotice(Context c) {
    MessageAlert.clear(c, REPLY);
  }

  static void foreground(ChatActivity who, boolean shown) {
    if (shown) {
      viewing = new WeakReference<>(who);
      cancelNotice(who);
    } else if (viewing.get() == who) viewing.clear();
  }

  static boolean owns(String id) {
    return active.contains(id);
  }

  static void begin(Context c, String id) {
    prepare(c);
    if (!enabled(c) || !active.add(id)) return;
    try {
      Intent i =
          new Intent(c, ReplyWait.class)
              .putExtra("receipt", id)
              .putExtra("since", SystemClock.elapsedRealtime());
      if (c.startForegroundService(i) == null) active.remove(id);
    } catch (RuntimeException unavailable) {
      active.remove(id);
    }
  }

  static void discard(String id) {
    active.remove(id);
  }

  @Override
  public IBinder onBind(Intent i) {
    return null;
  }

  private static Notification notice(Context c, boolean pending) {
    Intent open =
        new Intent()
            .setClassName(c, ChatActivity.class.getPackage().getName() + ".Respuesta")
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    PendingIntent action =
        PendingIntent.getActivity(
            c, 53, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    Notification.Builder b =
        new Notification.Builder(c, pending ? WORK : MessageAlert.channel(c))
            .setSmallIcon(R.drawable.ic_chat)
            .setContentTitle(
                pending
                    ? Words.say("Waiting for your dot", "Esperando a tu dot")
                    : Words.say("Your dot replied", "Tu dot respondió"))
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setOnlyAlertOnce(true)
            .setLocalOnly(true)
            .setContentIntent(action)
            .setAutoCancel(!pending)
            .setOngoing(pending);
    if (pending && Build.VERSION.SDK_INT >= 31)
      b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_DEFERRED);
    return b.build();
  }

  private void alert(JSONArray delivered, String id) {
    ChatActivity viewer = viewing.get();
    if (viewer != null && delivered != null && viewer.onWristAnswer(delivered)) return;
    if (!enabled(this)) return;
    MessageAlert.watchReply(this, delivered, id);
  }

  @Override
  public int onStartCommand(Intent i, int flags, int startId) {
    lastStart = startId;
    long now = SystemClock.elapsedRealtime();
    String id = i == null ? null : i.getStringExtra("receipt");
    long since = i == null ? 0 : i.getLongExtra("since", 0);
    if (id == null
        || !active.contains(id)
        || since <= 0
        || since > now
        || now - since >= LIMIT
        || !enabled(this)) {
      if (id != null) active.remove(id);
      if (requests.isEmpty()) stopSelfResult(startId);
      return START_NOT_STICKY;
    }
    requests.put(id, since);
    try {
      startForeground(WORKING, notice(this, true));
      if (lock == null) {
        lock =
            getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WearDots:Reply");
        lock.setReferenceCounted(false);
      }
      lock.acquire(LIMIT - (now - since));
      arm();
      if (!reading) {
        ui.removeCallbacks(check);
        ui.postDelayed(check, 1400);
      }
    } catch (RuntimeException denied) {
      stopSelfResult(startId);
    }
    return START_NOT_STICKY;
  }

  private void arm() {
    ui.removeCallbacks(timeout);
    if (requests.isEmpty()) return;
    long start = Collections.min(requests.values());
    ui.postDelayed(timeout, Math.max(1, start + LIMIT - SystemClock.elapsedRealtime()));
  }

  private void expire() {
    long now = SystemClock.elapsedRealtime();
    for (String id : new ArrayList<>(requests.keySet())) {
      if (!active.contains(id) || now - requests.get(id) >= LIMIT) {
        requests.remove(id);
        active.remove(id);
      }
    }
    if (requests.isEmpty()) stopSelfResult(lastStart);
    else arm();
  }

  private void next() {
    if (ended || reading) return;
    expire();
    if (requests.isEmpty() || !enabled(this)) {
      stopSelfResult(lastStart);
      return;
    }
    String id = requests.keySet().iterator().next();
    long created = requests.get(id);
    // Rotate to give multiple user-initiated messages a fair turn.
    requests.remove(id);
    requests.put(id, created);
    reading = true;
    io.execute(
        () -> {
          boolean arrived = false, waiting = true;
          long age = SystemClock.elapsedRealtime() - created;
          try {
            if (ThreadBook.pending(this).contains(id) && !ended && age < LIMIT) {
              JSONObject data = WatchChannel.read(this, id);
              if (!ended
                  && SystemClock.elapsedRealtime() - created < LIMIT
                  && active.contains(id)) {
                arrived = ThreadBook.apply(this, id, data);
                waiting = !arrived && ThreadBook.pending(this).contains(id);
              }
            } else waiting = age < 18500 && active.contains(id);
          } catch (Exception ignored) {
            /* A failed read can be checked again without resending. */
          }
          // Resolve the actual rows off-thread. Only suppress a quiet notification
          // if the foreground screen can consume the reply right now.
          JSONArray delivered = arrived ? ThreadBook.display(this) : null;
          boolean got = arrived, more = waiting;
          ui.post(
              () -> {
                reading = false;
                if (ended) return;
                if (got && requests.containsKey(id) && active.contains(id)) alert(delivered, id);
                if (!more) {
                  active.remove(id);
                  requests.remove(id);
                }
                expire();
                if (!requests.isEmpty()) {
                  long elapsed = SystemClock.elapsedRealtime() - created;
                  ui.removeCallbacks(check);
                  ui.postDelayed(
                      check, requests.size() > 1 ? 1400 : WristReceipt.retryAfter(elapsed));
                }
              });
        });
  }

  @Override
  public void onTimeout(int startId) {
    stopSelf();
  }

  @Override
  public void onTimeout(int startId, int type) {
    stopSelf();
  }

  @Override
  public void onDestroy() {
    ended = true;
    for (String key : requests.keySet()) active.remove(key);
    requests.clear();
    ui.removeCallbacksAndMessages(null);
    io.shutdownNow();
    if (lock != null && lock.isHeld()) lock.release();
    stopForeground(STOP_FOREGROUND_REMOVE);
    super.onDestroy();
  }
}
