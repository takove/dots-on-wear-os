package dev.takove.wristdots;

import static dev.takove.wristdots.Words.say;

import android.app.*;
import android.content.*;
import android.os.*;
import java.util.concurrent.*;
import org.json.JSONObject;

/** A user-initiated, time-limited receipt check. Has no API for sending notes. */
public final class ReplyService extends Service {
  static final String WAIT = "checking", ALERT = "replies";
  private static final int RUNNING = 100, ANSWER = 101;
  private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
  private volatile boolean closed;
  private long deadline;
  private int last;
  private ScheduledFuture<?> job;

  static void channels(Context c) {
    NotificationManager m = c.getSystemService(NotificationManager.class);
    NotificationChannel quiet =
        new NotificationChannel(
            WAIT, say("Waiting", "En espera"), NotificationManager.IMPORTANCE_LOW);
    quiet.setSound(null, null);
    quiet.enableVibration(false);
    m.createNotificationChannel(quiet);
    NotificationChannel replies =
        new NotificationChannel(
            ALERT, say("Replies", "Respuestas"), NotificationManager.IMPORTANCE_DEFAULT);
    replies.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
    m.createNotificationChannel(replies);
  }

  static void alertIfBackground(Context context) {
    if (WristActivity.inFront || !WristLink.paired(context)) return;
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    if (!nm.areNotificationsEnabled()) return;
    channels(context);
    nm.notify(ANSWER, notification(context, true));
  }

  private static Notification notification(Context context, boolean answer) {
    Intent i =
        new Intent(context, WristActivity.class)
            .setAction(WristActivity.INBOX)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
    PendingIntent open =
        PendingIntent.getActivity(
            context, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    return new Notification.Builder(context, answer ? ALERT : WAIT)
        .setSmallIcon(R.drawable.ping)
        .setContentTitle(
            answer
                ? say("Your dot replied", "Tu dot respondió")
                : say("Waiting for a reply", "Esperando respuesta"))
        .setContentIntent(open)
        .setOngoing(!answer)
        .setAutoCancel(answer)
        .setLocalOnly(true)
        .setVisibility(Notification.VISIBILITY_SECRET)
        .setOnlyAlertOnce(!answer)
        .setTimeoutAfter(answer ? 3600000 : 96000)
        .build();
  }

  @Override
  public void onCreate() {
    super.onCreate();
    channels(this);
    deadline = SystemClock.elapsedRealtime() + 90000;
  }

  @Override
  public IBinder onBind(Intent i) {
    return null;
  }

  @Override
  public synchronized int onStartCommand(Intent intent, int flags, int id) {
    last = id;
    startForeground(RUNNING, notification(this, false));
    if (job == null) job = timer.schedule(this::read, 1, TimeUnit.SECONDS);
    return START_NOT_STICKY;
  }

  private void read() {
    int trigger;
    synchronized (this) {
      trigger = last;
    }
    boolean waiting = false;
    long delay = 8000;
    try {
      Inbox inbox = Inbox.of(this);
      if (WristLink.paired(this)) {
        for (Inbox.Entry row : inbox.list(null)) {
          if (closed || SystemClock.elapsedRealtime() >= deadline) break;
          long age = System.currentTimeMillis() - row.created;
          if (age >= 90000 || !row.waiting()) continue;
          try {
            JSONObject r = WristLink.read(this, row.id);
            if (closed || !WristLink.paired(this)) break;
            String state = r.getString("state");
            if (inbox.receipt(row.id, state, r.optString("text", ""))) {
              getMainExecutor().execute(WristActivity::receiptChanged);
              if ("answered".equals(state)) alertIfBackground(this);
            }
            Inbox.Entry current = inbox.get(row.id);
            if (current == null || !current.waiting()) continue;
          } catch (Exception transientFailure) {
            /* Never convert a transport error into a new Send. */
          }
          waiting = true;
          delay = Math.min(delay, WristReceipt.retryAfter(age));
        }
      }
    } catch (Exception ignored) {
      /* A future tap can check an outstanding receipt. */
    }
    synchronized (this) {
      if (closed) return;
      if ((waiting || trigger != last) && SystemClock.elapsedRealtime() + delay < deadline) {
        job = timer.schedule(this::read, delay, TimeUnit.MILLISECONDS);
      } else {
        job = null;
        stopSelf(last);
      }
    }
  }

  @Override
  public synchronized void onDestroy() {
    closed = true;
    timer.shutdownNow();
    stopForeground(STOP_FOREGROUND_REMOVE);
    super.onDestroy();
  }
}
