package dev.takove.wristdots;

import android.media.AudioManager;
import android.media.AudioTrack;

/** A diagnostic tone must never change the watch's volume. */
final class QuietAudio {
  private QuietAudio() {}

  static boolean dictation(AudioManager audio) {
    return audio != null && audio.getMode() == AudioManager.MODE_NORMAL;
  }

  static boolean limit(AudioManager audio, AudioTrack track) {
    return !audio.isStreamMute(AudioManager.STREAM_VOICE_CALL)
        && track.setVolume(.12f) == AudioTrack.SUCCESS;
  }
}
