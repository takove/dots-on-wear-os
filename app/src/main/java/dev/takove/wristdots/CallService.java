package dev.takove.wristdots;

import android.app.*;
import android.content.*;
import android.os.*;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

public class CallService extends Service {
  private static final String STOP = "dev.takove.wristdots.HANGUP";
  private static final String ATTEMPT = "attempt";
  private static final String TARGET = "target";
  // One audio route per process, even when a new Service replaces the old one.
  private static final Executor CALLS =
      Executors.newSingleThreadExecutor(r -> new Thread(r, "wearDots-call"));
  private static final CallAttempt.Clock CLOCK =
      new CallAttempt.Clock() {
        public long now() {
          return SystemClock.elapsedRealtime();
        }

        public void sleep(long ms) {
          SystemClock.sleep(ms);
        }
      };

  // Android delivers starts, destruction and the posted completion on the main thread.
  private static int nextId;
  private static CallAttempt current;
  private CallAttempt owned;
  private int lastStartId;
  private static volatile CallVolume volume;

  private static CallVolume volumeForCall() {
    CallVolume v = volume;
    CallAttempt.View call = view();
    return v != null && call.id == v.id && call.phase == CallAttempt.Phase.LIVE ? v : null;
  }

  static int callLevel() {
    CallVolume v = volumeForCall();
    return v == null ? 0 : v.level();
  }

  static int maxLevel() {
    CallVolume v = volumeForCall();
    return v == null ? 0 : v.max;
  }

  static int savedLevel() {
    CallVolume v = volumeForCall();
    return v == null ? 0 : v.savedLevel();
  }

  static void changeLevel(int direction) {
    CallVolume v = volumeForCall();
    if (v != null) v.step(direction);
  }

  static void saveLevel() {
    CallVolume v = volumeForCall();
    if (v != null) v.remember();
  }

  static void recoverVolume(Context context) {
    if (!view().active() && volume == null) CallVolume.recover(context);
  }

  static CallAttempt.View view() {
    return current == null ? CallAttempt.View.IDLE : current.view();
  }

  static float output(long now) {
    return current == null ? 0 : current.output(now);
  }

  static float level() {
    return current == null ? 0 : current.level();
  }

  static boolean muted() {
    return current != null && current.muted();
  }

  static long liveSeconds() {
    return current == null ? 0 : current.elapsedSeconds(CLOCK.now());
  }

  static void toggleMute() {
    if (current != null && current.view().phase == CallAttempt.Phase.LIVE)
      current.mute(!current.muted());
  }

  static Intent hangup(Context context, int id) {
    return new Intent(context, CallService.class).setAction(STOP).putExtra(ATTEMPT, id);
  }

  static Intent begin(Context context, Preflight.Offer chosen) {
    if (!chosen.canStart())
      throw new IllegalArgumentException(
          Words.say("No action available", "Falta una operación disponible"));
    return new Intent(context, CallService.class).putExtra(TARGET, chosen.target);
  }

  @Override
  public IBinder onBind(Intent i) {
    return null;
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    lastStartId = startId;
    if (intent != null && STOP.equals(intent.getAction())) {
      if (owned == null) stopSelfResult(startId);
      else if (owned.view().id == intent.getIntExtra(ATTEMPT, 0)) owned.cancel();
      return START_NOT_STICKY;
    }
    if (owned != null && !owned.closing()) return START_NOT_STICKY;
    String target = intent == null ? null : intent.getStringExtra(TARGET);
    if (target == null) {
      if (owned == null) stopSelfResult(startId);
      return START_NOT_STICKY;
    }
    CallAttempt call = new CallAttempt(++nextId);
    startForeground(1, notification(call.view().id, Preflight.Offer.LOCAL.equals(target)));
    current = owned = call;
    CALLS.execute(() -> runCall(call, target));
    return START_NOT_STICKY;
  }

  private Notification notification(int id, boolean test) {
    NotificationManager nm = getSystemService(NotificationManager.class);
    NotificationChannel lane =
        new NotificationChannel(
            "wearDots-call-quiet",
            Words.say("Calls", "Llamadas"),
            NotificationManager.IMPORTANCE_LOW);
    lane.setSound(null, null);
    lane.enableVibration(false);
    lane.enableLights(false);
    lane.setShowBadge(false);
    nm.createNotificationChannel(lane);
    int opts = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
    PendingIntent open =
        PendingIntent.getActivity(this, 0, new Intent(this, WatchActivity.class), opts);
    PendingIntent hang = PendingIntent.getService(this, id, hangup(this, id), opts);
    return new Notification.Builder(this, "wearDots-call-quiet")
        .setOnlyAlertOnce(true)
        .setLocalOnly(true)
        .setSmallIcon(android.R.drawable.sym_action_call)
        .setContentTitle(
            test
                ? Words.say("Local sound test", "Prueba de audio local")
                : Words.say("Call with your dot", "Llamada con tu dot"))
        .setOngoing(true)
        .setContentIntent(open)
        .addAction(
            new Notification.Action.Builder(null, Words.say("Hang up", "Colgar"), hang).build())
        .build();
  }

  private void runCall(CallAttempt call, String target) {
    PowerManager.WakeLock wake =
        getSystemService(PowerManager.class)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WearDots:Call");
    try {
      call.run(
          () -> {
            wake.acquire(2L * 60L * 60L * 1000L);
            return new Gateway(this, target);
          },
          () -> {
            volume =
                Preflight.Offer.LOCAL.equals(target) ? null : new CallVolume(this, call.view().id);
            return new WatchAudio(this, call::closing, volume);
          },
          CLOCK);
    } finally {
      volume = null;
      if (wake.isHeld()) wake.release();
      android.util.Log.i("WearDotsWatch", call.totals());
      new Handler(Looper.getMainLooper())
          .post(
              () -> {
                if (owned != call || current != call) return;
                owned = null;
                if (stopSelfResult(lastStartId)) stopForeground(STOP_FOREGROUND_REMOVE);
              });
    }
  }

  @Override
  public void onDestroy() {
    if (owned != null) owned.cancel();
    owned = null;
    super.onDestroy();
  }
}
