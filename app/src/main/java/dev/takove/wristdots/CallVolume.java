package dev.takove.wristdots;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;

/**
 * One watch speaker session. The system call stream is borrowed, never unmuted. UI taps change the
 * desired index. Only the call control worker writes the stream. Saving a WearDots preference is an
 * independent, explicit action.
 */
final class CallVolume {
  private static final int STREAM = AudioManager.STREAM_VOICE_CALL;
  private static final String PREFS = SoundPrefs.STORE,
      SAVED = SoundPrefs.CALL,
      RECOVER = "restore";
  final int id, min, max;
  private final AudioManager audio;
  private final SharedPreferences prefs;
  private int original = -1, applied = -1;
  private volatile int desired, saved;
  private volatile boolean open;

  CallVolume(Context context, int id) {
    this.id = id;
    audio = context.getSystemService(AudioManager.class);
    prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    min = Math.max(1, audio.getStreamMinVolume(STREAM));
    max = audio.getStreamMaxVolume(STREAM);
    saved = SoundPrefs.calls(context, min, max);
    desired = SoundPrefs.night(context) ? min : saved;
  }

  private boolean local() {
    if (Build.VERSION.SDK_INT < 31) return true;
    AudioDeviceInfo d = audio.getCommunicationDevice();
    return d != null && d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
  }

  int level() {
    return open ? desired : 0;
  }

  int savedLevel() {
    return saved;
  }

  boolean changed() {
    return desired != applied;
  }

  // Called only by the UI and only for this attempt.
  void step(int direction) {
    if (open) desired = Math.max(min, Math.min(max, desired + Integer.signum(direction)));
  }

  void remember() {
    if (!open) return;
    int value = desired;
    prefs.edit().putString(SAVED, Integer.toString(value)).apply();
    saved = value;
  }

  boolean start() {
    try {
      if (max < min || audio.isStreamMute(STREAM)) return false;
      original = audio.getStreamVolume(STREAM);
      if (original < min || original > max) return false;
      // Never elevate the volume until the hardware confirms the output.
      if (desired > min) {
        for (int i = 0; i < 16 && !local(); i++) android.os.SystemClock.sleep(20);
        if (!local()) return false;
      }
      open = true;
      return sync();
    } catch (RuntimeException e) {
      return false;
    }
  }

  boolean sync() {
    if (!open) return false;
    try {
      int value = desired;
      if (audio.isStreamMute(STREAM)) return false;
      int previous = audio.getStreamVolume(STREAM);
      if (previous < min || previous > max) return false;
      if (applied >= min && previous != applied) {
        // An independent adjustment on the watch takes precedence. Never undo it on hangup.
        if (!local()) return false;
        original = previous;
        prefs.edit().remove(RECOVER).apply();
        if (value == applied) value = desired = previous;
      }
      if (value != previous) {
        if (value > min && !local()) return false;
        // Save a recovery record before a temporary system change.
        if (!prefs.edit().putString(RECOVER, original + "/" + value).commit()) return false;
        // Keep the attempted index for cleanup even if the post-write
        // read fails. Restore only if Android accepted this exact value.
        applied = value;
        audio.setStreamVolume(STREAM, value, 0);
        if (audio.getStreamVolume(STREAM) != value) return false;
      }
      applied = value;
      return true;
    } catch (RuntimeException e) {
      return false;
    }
  }

  void close() {
    if (!open) return;
    open = false;
    try {
      if (applied >= min
          && applied != original
          && !audio.isStreamMute(STREAM)
          && audio.getStreamVolume(STREAM) == applied) {
        if (!local()) return;
        audio.setStreamVolume(STREAM, original, 0);
        if (audio.getStreamVolume(STREAM) != original) return;
      }
      prefs.edit().remove(RECOVER).apply();
    } catch (RuntimeException ignored) {
      /* retry on next idle launch */
    }
  }

  /**
   * If the process was killed, restore only our last change to the same speaker. Never raise an
   * idle device or interfere with another call.
   */
  static void recover(Context context) {
    try {
      SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
      String pending = prefs.getString(RECOVER, "");
      if (pending.isEmpty()) return;
      AudioManager audio = context.getSystemService(AudioManager.class);
      if (audio.getMode() != AudioManager.MODE_NORMAL) return;
      String[] parts = pending.split("/");
      if (parts.length == 2) {
        int from = Integer.parseInt(parts[0]), to = Integer.parseInt(parts[1]);
        if (from >= 1
            && from < to
            && audio.getStreamVolume(STREAM) == to
            && !audio.isStreamMute(STREAM)
            && Build.VERSION.SDK_INT >= 31) {
          AudioDeviceInfo d = audio.getCommunicationDevice();
          if (d == null || d.getType() != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return;
          audio.setStreamVolume(STREAM, from, 0);
          if (audio.getStreamVolume(STREAM) != from) return;
        }
      }
      prefs.edit().remove(RECOVER).apply();
    } catch (RuntimeException ignored) {
    }
  }
}
