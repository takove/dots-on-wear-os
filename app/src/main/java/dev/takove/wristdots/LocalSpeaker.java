package dev.takove.wristdots;

import android.content.Context;
import android.media.*;
import android.os.SystemClock;

/** A temporary, output-only track. Limits only the diagnostic tone. */
final class LocalSpeaker implements ToneCheck.Output {
  private final AudioTrack track;
  private final int deviceId;

  private LocalSpeaker(AudioTrack track, int deviceId) {
    this.track = track;
    this.deviceId = deviceId;
  }

  static ToneCheck.Result test(Context context) {
    AudioTrack output = null;
    try {
      if (DiagnosticHost.active() || Thread.currentThread().isInterrupted())
        return ToneCheck.Result.CANCELLED;
      AudioManager manager = context.getSystemService(AudioManager.class);
      if (manager.getMode() != AudioManager.MODE_NORMAL) return ToneCheck.Result.BUSY;
      if (manager.getStreamVolume(AudioManager.STREAM_VOICE_CALL) == 0)
        return ToneCheck.Result.MUTED;
      AudioDeviceInfo speaker = null;
      for (AudioDeviceInfo device : manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
        if (device.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
          speaker = device;
          break;
        }
      }
      if (speaker == null) return ToneCheck.Result.ROUTE;
      int channel = AudioFormat.CHANNEL_OUT_MONO, pcm = AudioFormat.ENCODING_PCM_16BIT;
      int size = AudioTrack.getMinBufferSize(ToneCheck.RATE, channel, pcm);
      if (size <= 0) return ToneCheck.Result.ERROR;
      output =
          new AudioTrack.Builder()
              .setAudioAttributes(
                  new AudioAttributes.Builder()
                      .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                      .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                      .build())
              .setAudioFormat(
                  new AudioFormat.Builder()
                      .setChannelMask(channel)
                      .setEncoding(pcm)
                      .setSampleRate(ToneCheck.RATE)
                      .build())
              .setBufferSizeInBytes(Math.max(size, 8 * 640))
              .setTransferMode(AudioTrack.MODE_STREAM)
              .build();
      if (output.getState() != AudioTrack.STATE_INITIALIZED) return ToneCheck.Result.ERROR;
      if (!output.setPreferredDevice(speaker)) return ToneCheck.Result.ROUTE;
      if (!QuietAudio.limit(manager, output)) return ToneCheck.Result.ERROR;
      output.play();
      return ToneCheck.play(new LocalSpeaker(output, speaker.getId()));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return ToneCheck.Result.CANCELLED;
    } catch (RuntimeException e) {
      return ToneCheck.Result.ERROR;
    } finally {
      if (output != null) output.release();
    }
  }

  public int bufferFrames() {
    return track.getBufferSizeInFrames();
  }

  public int write(short[] data, int offset, int count) {
    return track.write(data, offset, count, AudioTrack.WRITE_NON_BLOCKING);
  }

  public int position() {
    return track.getPlaybackHeadPosition();
  }

  public ToneCheck.Route route() {
    AudioDeviceInfo device = track.getRoutedDevice();
    if (device == null) return ToneCheck.Route.UNKNOWN;
    return device.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER && device.getId() == deviceId
        ? ToneCheck.Route.BUILTIN
        : ToneCheck.Route.OTHER;
  }

  public long now() {
    return SystemClock.elapsedRealtime();
  }

  public void waitForProgress() throws InterruptedException {
    Thread.sleep(8);
  }

  public boolean cancelled() {
    return Thread.currentThread().isInterrupted() || DiagnosticHost.active();
  }
}
