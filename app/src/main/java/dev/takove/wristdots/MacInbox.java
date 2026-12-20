package dev.takove.wristdots;

import android.app.*;
import android.content.*;
import android.net.*;
import android.os.*;
import java.util.concurrent.*;
import org.json.JSONObject;

/**
 * Continuity between this watch and the paired desktop. Only listens on Wi-Fi already provided by
 * Wear OS. Does not force Wi-Fi on or use recurring alarms or wake locks.
 */
public final class MacInbox extends Service {
  private static final int STATUS = 56;
  private static volatile boolean running;
  private final Handler ui = new Handler(Looper.getMainLooper());
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private ConnectivityManager connectivity;
  private volatile Network active;
  private volatile Gateway connection;
  private volatile boolean closed;
  private boolean waiting;
  private int failures;
  private String label = "";
  private final Runnable retry = this::connect;
  private final ConnectivityManager.NetworkCallback changes =
      new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(Network n) {
          if (closed) return;
          active = n;
          failures = 0;
          ui.removeCallbacks(retry);
          connect();
        }

        @Override
        public void onLost(Network n) {
          if (!n.equals(active) || closed) return;
          active = null;
          ui.removeCallbacks(retry);
          interrupt();
          status(Words.say("Waiting for Wi-Fi", "Esperando Wi-Fi"));
        }
      };

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("macInbox", 0);
  }

  static void enable(Context c, boolean yes) {
    if (!yes) {
      c.stopService(new Intent(c, MacInbox.class));
      MessageAlert.clear(c, MessageAlert.MAC);
      prefs(c).edit().remove("cursor").apply();
    } else ensure(c);
  }

  static void ensure(Context c) {
    MessageAlert.expire(c);
    if (running || !MacLink.paired(c)) return;
    try {
      ReplyWait.prepare(c);
      if (ReplyWait.enabled(c)) c.startForegroundService(new Intent(c, MacInbox.class));
    } catch (RuntimeException unavailable) {
      /* Retry when next opened. */
    }
  }

  private Notification note(String title) {
    Intent open = MessageAlert.chat(this, MessageAlert.MAC);
    PendingIntent action =
        PendingIntent.getActivity(
            this, STATUS, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    Notification.Builder b =
        new Notification.Builder(this, MessageAlert.SERVICE)
            .setSmallIcon(R.drawable.ic_chat)
            .setContentTitle(title)
            .setContentIntent(action)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setLocalOnly(true);
    if (Build.VERSION.SDK_INT >= 31)
      b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_DEFERRED);
    return b.build();
  }

  private void status(String s) {
    if (closed || label.equals(s)) return;
    label = s;
    try {
      getSystemService(NotificationManager.class).notify(STATUS, note(s));
    } catch (SecurityException ignored) {
    }
  }

  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }

  @Override
  public int onStartCommand(Intent unused, int flags, int id) {
    if (running) return START_STICKY;
    ReplyWait.prepare(this);
    if (!MacLink.paired(this) || !ReplyWait.enabled(this)) {
      stopSelf();
      return START_NOT_STICKY;
    }
    try {
      label = Words.say("Waiting for Wi-Fi", "Esperando Wi-Fi");
      startForeground(STATUS, note(label));
      running = true;
      connectivity = getSystemService(ConnectivityManager.class);
      NetworkRequest req =
          new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build();
      connectivity.registerNetworkCallback(req, changes, ui);
      return START_STICKY;
    } catch (RuntimeException blocked) {
      stopSelf();
      return START_NOT_STICKY;
    }
  }

  private void interrupt() {
    Gateway g = connection;
    if (g != null) new Thread(g::cancelWait, "WearDotsCancel").start();
  }

  private void connect() {
    if (closed || active == null || waiting) return;
    if (!MacLink.paired(this) || !ReplyWait.enabled(this)) {
      stopSelf();
      return;
    }
    waiting = true;
    final Network n = active;
    final String cursor = prefs(this).getString("cursor", "");
    io.execute(
        () -> {
          JSONObject result = null;
          try (Gateway g = new Gateway(this, null, n)) {
            connection = g;
            if (!closed && n.equals(active)) result = g.incoming(cursor);
          } catch (Exception unavailable) {
            /* One backed-off read, never a send. */
          } finally {
            connection = null;
          }
          JSONObject answer = result;
          ui.post(() -> received(n, cursor, answer));
        });
  }

  private void received(Network n, String prior, JSONObject answer) {
    waiting = false;
    if (closed) return;
    if (!MacLink.paired(this) || !ReplyWait.enabled(this)) {
      stopSelf();
      return;
    }
    if (!n.equals(active)) {
      connect();
      return;
    }
    String next = answer == null ? "" : answer.optString("cursor", "");
    if (answer != null && "ok".equals(answer.optString("state")) && next.matches("[0-9a-f]{32}")) {
      if (!prior.equals(next)) {
        prefs(this).edit().putString("cursor", next).apply();
        String body = answer.optString("text", "");
        if (!prior.isEmpty()
            && !body.trim().isEmpty()
            && body.codePointCount(0, body.length()) <= 6000)
          MessageAlert.incoming(this, body, answer.optJSONArray("rows"));
      }
      failures = 0;
      status(Words.say("WearDots · Mac connected", "WearDots · Mac conectado"));
      ui.postDelayed(retry, 250);
    } else {
      status(Words.say("WearDots · Waiting for Mac", "WearDots · Esperando la Mac"));
      failures = Math.min(6, failures + 1);
      ui.postDelayed(retry, Math.min(180000L, 3000L << failures));
    }
  }

  @Override
  public void onDestroy() {
    closed = true;
    running = false;
    ui.removeCallbacksAndMessages(null);
    if (connectivity != null)
      try {
        connectivity.unregisterNetworkCallback(changes);
      } catch (Exception ignored) {
      }
    interrupt();
    io.shutdownNow();
    stopForeground(STOP_FOREGROUND_REMOVE);
    super.onDestroy();
  }

  public static final class Reboot extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
      if (Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())
          || Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())) ensure(c);
    }
  }
}
