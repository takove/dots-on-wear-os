package dev.takove.wristdots;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.*;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Raw foreground capture. No recognizer, network, file, notification or system tone. */
final class NoteAudio {
  interface Events {
    void recording();

    void level(int ms, float level);

    void stopped(VoiceClip clip, String problem);

    void progress(int ms);

    void played(boolean ok);
  }

  private static final ExecutorService IO = Executors.newSingleThreadExecutor();
  private final Handler main = new Handler(Looper.getMainLooper());
  private final Context app;
  private final AudioManager manager;
  private final Events receiver;
  private volatile boolean end, closed;
  private volatile int playback;

  NoteAudio(Context c, Events listener) {
    app = c.getApplicationContext();
    manager = app.getSystemService(AudioManager.class);
    receiver = listener;
  }

  void start() {
    IO.execute(this::record);
  }

  void finish() {
    end = true;
  }

  void cancel() {
    closed = true;
    end = true;
    stopPreview();
  }

  private boolean allowed() {
    return !closed
        && app.getSystemService(android.os.PowerManager.class).isInteractive()
        && !app.getSystemService(android.app.KeyguardManager.class).isDeviceLocked();
  }

  private AudioDeviceInfo localMic() {
    for (AudioDeviceInfo d : manager.getDevices(AudioManager.GET_DEVICES_INPUTS))
      if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_MIC) return d;
    return null;
  }

  private void record() {
    VoiceClip data = new VoiceClip();
    short[] block = new short[VoiceClip.FRAME];
    AudioRecord mic = null;
    String problem = null;
    try {
      if (!allowed() || end) throw new IllegalStateException();
      if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
          != PackageManager.PERMISSION_GRANTED) throw new SecurityException();
      AudioDeviceInfo input = localMic();
      if (input == null
          || manager.isMicrophoneMute()
          || manager.getMode() != AudioManager.MODE_NORMAL) throw new IllegalStateException();
      int mono = AudioFormat.CHANNEL_IN_MONO, pcm = AudioFormat.ENCODING_PCM_16BIT;
      int min = AudioRecord.getMinBufferSize(VoiceClip.RATE, mono, pcm);
      if (min < 1) throw new IllegalStateException();
      mic =
          new AudioRecord(
              MediaRecorder.AudioSource.VOICE_RECOGNITION,
              VoiceClip.RATE,
              mono,
              pcm,
              Math.max(min * 2, 8 * VoiceClip.FRAME));
      if (mic.getState() != AudioRecord.STATE_INITIALIZED || !allowed() || end)
        throw new IllegalStateException();
      mic.setPreferredDevice(input);
      mic.startRecording();
      if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
        throw new IllegalStateException();
      main.post(
          () -> {
            if (!closed && !end) receiver.recording();
          });
      long born = SystemClock.elapsedRealtime(), last = born, check = 0;
      int reported = 0;
      while (!closed && !end && !data.full()) {
        long now = SystemClock.elapsedRealtime();
        if (now - last > 1400 || now - born > 21000) throw new IllegalStateException();
        if (now >= check) {
          check = now + 250;
          AudioDeviceInfo route = mic.getRoutedDevice();
          if (!allowed()
              || manager.isMicrophoneMute()
              || manager.getMode() != AudioManager.MODE_NORMAL
              || (route != null && route.getType() != AudioDeviceInfo.TYPE_BUILTIN_MIC))
            throw new IllegalStateException();
        }
        int count = mic.read(block, 0, block.length, AudioRecord.READ_NON_BLOCKING);
        if (count < 0) throw new IllegalStateException();
        if (count == 0) {
          SystemClock.sleep(12);
          continue;
        }
        last = now;
        float v = data.append(block, count);
        int ms = data.ms();
        if (ms - reported >= 55) {
          reported = ms;
          main.post(
              () -> {
                if (!closed && !end) receiver.level(ms, v);
              });
        }
      }
      if (!data.valid())
        problem =
            data.size() < VoiceClip.MIN
                ? Words.say("Too short", "Nota muy corta")
                : Words.say("No voice heard", "No oí tu voz");
    } catch (SecurityException denied) {
      problem = Words.say("Mic disabled", "Activa el micrófono");
    } catch (RuntimeException failure) {
      problem = Words.say("Mic busy", "Micrófono ocupado");
    } finally {
      if (mic != null) {
        try {
          mic.stop();
        } catch (RuntimeException ignored) {
        }
        try {
          mic.release();
        } catch (RuntimeException ignored) {
        }
      }
      Arrays.fill(block, (short) 0);
    }
    String issue = problem;
    if (closed || issue != null) data.erase();
    main.post(
        () -> {
          if (closed) {
            data.erase();
            return;
          }
          receiver.stopped(issue == null ? data : null, issue);
        });
  }

  // Never play automatically. Only the review screen's Play button starts this.
  void preview(VoiceClip clip) {
    int run = ++playback;
    short[] copy = clip.preview();
    IO.execute(() -> play(run, copy));
  }

  void stopPreview() {
    playback++;
  }

  private void play(int run, short[] samples) {
    AudioTrack track = null;
    AudioFocusRequest focus = null;
    java.util.concurrent.atomic.AtomicBoolean lost =
        new java.util.concurrent.atomic.AtomicBoolean();
    boolean ok = false;
    try {
      if (playback != run
          || !allowed()
          || manager.getMode() != AudioManager.MODE_NORMAL
          || manager.isMusicActive()
          || manager.isStreamMute(AudioManager.STREAM_MUSIC)
          || manager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0)
        throw new IllegalStateException();
      int enc = AudioFormat.ENCODING_PCM_16BIT, mono = AudioFormat.CHANNEL_OUT_MONO;
      int buffer = AudioTrack.getMinBufferSize(VoiceClip.RATE, mono, enc);
      if (buffer <= 0) throw new IllegalStateException();
      AudioAttributes attr =
          new AudioAttributes.Builder()
              .setUsage(AudioAttributes.USAGE_MEDIA)
              .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
              .build();
      focus =
          new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
              .setAudioAttributes(attr)
              .setOnAudioFocusChangeListener(
                  change -> {
                    if (change < 0) lost.set(true);
                  },
                  main)
              .build();
      if (manager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        throw new IllegalStateException();
      track =
          new AudioTrack.Builder()
              .setAudioAttributes(attr)
              .setAudioFormat(
                  new AudioFormat.Builder()
                      .setChannelMask(mono)
                      .setSampleRate(VoiceClip.RATE)
                      .setEncoding(enc)
                      .build())
              .setTransferMode(AudioTrack.MODE_STREAM)
              .setBufferSizeInBytes(Math.max(buffer, 6400))
              .build();
      if (track.getState() != AudioTrack.STATE_INITIALIZED
          || track.setVolume(SoundPrefs.gain(app)) != AudioTrack.SUCCESS
          || playback != run
          || !allowed()) throw new IllegalStateException();
      track.play();
      int sent = 0, last = 0, route = -1;
      long started = SystemClock.elapsedRealtime(), check = 0;
      while (playback == run && !closed) {
        long now = SystemClock.elapsedRealtime();
        if (lost.get() || now - started > 22000) throw new IllegalStateException();
        if (now >= check) {
          if (!allowed()
              || manager.getMode() != AudioManager.MODE_NORMAL
              || manager.isStreamMute(AudioManager.STREAM_MUSIC)
              || manager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0)
            throw new IllegalStateException();
          AudioDeviceInfo output = track.getRoutedDevice();
          if (output != null) {
            if (route != -1 && route != output.getId()) throw new IllegalStateException();
            route = output.getId();
          }
          check = now + 140;
        }
        if (sent < samples.length) {
          int n =
              track.write(
                  samples,
                  sent,
                  Math.min(VoiceClip.FRAME, samples.length - sent),
                  AudioTrack.WRITE_NON_BLOCKING);
          if (n < 0) throw new IllegalStateException();
          sent += n;
        }
        int heard = track.getPlaybackHeadPosition();
        if (heard >= samples.length) {
          ok = true;
          break;
        }
        if (heard - last > 1000) {
          last = heard;
          main.post(
              () -> {
                if (!closed && playback == run) receiver.progress(heard * 1000 / VoiceClip.RATE);
              });
        }
        if (sent - heard > 1200 || sent == samples.length) SystemClock.sleep(12);
        else SystemClock.sleep(3);
      }
    } catch (RuntimeException ignored) {
    } finally {
      if (track != null) {
        try {
          track.pause();
          track.flush();
        } catch (RuntimeException ignored) {
        }
        try {
          track.release();
        } catch (RuntimeException ignored) {
        }
      }
      if (focus != null)
        try {
          manager.abandonAudioFocusRequest(focus);
        } catch (RuntimeException ignored) {
        }
      Arrays.fill(samples, (short) 0);
    }
    boolean done = ok;
    main.post(
        () -> {
          if (!closed && playback == run) receiver.played(done);
        });
  }
}
