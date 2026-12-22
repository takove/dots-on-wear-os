package dev.takove.wristdots;

import android.content.Context;
import android.media.*;
import android.os.SystemClock;
import android.util.Log;
import java.io.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

final class WatchAudio implements CallAttempt.Audio {
  private static final int RATE = 16000, FRAME = VoiceTurn.FRAME;
  private final Context app;
  private final AudioManager manager;
  private final BooleanSupplier cancelled;
  private final int previousMode;
  private final boolean testTone;
  private final CallVolume volume;
  private final PlaybackClock clock = new PlaybackClock();
  private final byte[] silence = new byte[FRAME];
  private int peak, written;
  private long sumSquares;
  private final SpeechMeter.Output meter = new SpeechMeter.Output();
  private final SpeechLevel level = new SpeechLevel();
  private boolean routing;
  private AudioRecord mic;
  private AudioTrack speaker;
  private final ArrayBlockingQueue<byte[]> playback = new ArrayBlockingQueue<>(32);
  private volatile boolean closed;
  private volatile IOException error;
  private Thread recorder, player;

  WatchAudio(Context context, BooleanSupplier cancelled, CallVolume volume) {
    app = context.getApplicationContext();
    this.volume = volume;
    this.testTone = volume == null;
    this.cancelled = cancelled;
    manager = context.getSystemService(AudioManager.class);
    previousMode = manager.getMode();
  }

  private AudioDeviceInfo builtin(int direction, int type) throws IOException {
    for (AudioDeviceInfo d : manager.getDevices(direction)) if (d.getType() == type) return d;
    throw new IOException(
        Words.say(
            "Built-in watch audio unavailable", "El audio integrado del reloj no está disponible"));
  }

  private boolean stopping() {
    return closed || cancelled.getAsBoolean();
  }

  @Override
  public void start(VoiceTurn turn) throws IOException {
    if (stopping()) return;
    AudioDeviceInfo input =
        builtin(AudioManager.GET_DEVICES_INPUTS, AudioDeviceInfo.TYPE_BUILTIN_MIC);
    AudioDeviceInfo output =
        builtin(AudioManager.GET_DEVICES_OUTPUTS, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER);
    manager.setMode(AudioManager.MODE_IN_COMMUNICATION);
    routing = true;
    if (android.os.Build.VERSION.SDK_INT >= 31)
      for (AudioDeviceInfo d : manager.getAvailableCommunicationDevices())
        if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
          manager.setCommunicationDevice(d);
          break;
        }
    int encoding = AudioFormat.ENCODING_PCM_16BIT;
    int in = AudioFormat.CHANNEL_IN_MONO, out = AudioFormat.CHANNEL_OUT_MONO;
    if (app.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
        != android.content.pm.PackageManager.PERMISSION_GRANTED)
      throw new IOException(Words.say("Allow microphone access", "Activa el micrófono"));
    mic =
        new AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            RATE,
            in,
            encoding,
            Math.max(8 * FRAME, 2 * AudioRecord.getMinBufferSize(RATE, in, encoding)));
    speaker =
        new AudioTrack.Builder()
            .setAudioAttributes(
                new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build())
            .setAudioFormat(
                new AudioFormat.Builder()
                    .setChannelMask(out)
                    .setEncoding(encoding)
                    .setSampleRate(RATE)
                    .build())
            .setBufferSizeInBytes(
                Math.max(10 * FRAME, AudioTrack.getMinBufferSize(RATE, out, encoding)))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build();
    if (mic.getState() != AudioRecord.STATE_INITIALIZED
        || speaker.getState() != AudioTrack.STATE_INITIALIZED)
      throw new IOException(
          Words.say("Couldn’t start watch audio", "No se pudo abrir el audio del reloj"));
    mic.setPreferredDevice(input);
    if (!speaker.setPreferredDevice(output)
        || !(testTone
            ? QuietAudio.limit(manager, speaker)
            : volume.start() && speaker.setVolume(1.0f) == AudioTrack.SUCCESS))
      throw new IOException(
          Words.say("Check watch volume and speaker", "Revisa el volumen y el altavoz del reloj"));
    if (stopping()) return;
    mic.startRecording();
    if (stopping()) return;
    // The hardware initially waits for a full buffer. Prime it once, before
    // starting playback, so even a short greeting starts at the right time.
    byte[] prime = new byte[speaker.getBufferSizeInFrames() * 2];
    write(prime, 0, false);
    if (stopping()) return;
    speaker.play();
    if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
      throw new IOException(Words.say("Mic busy", "Micrófono ocupado"));
    recorder = new Thread(() -> captureAudio(turn), "wearDots-mic");
    player = new Thread(() -> playAudio(turn), "wearDots-speaker");
    recorder.start();
    player.start();
  }

  private boolean localRoute(AudioDeviceInfo route, int expected) {
    return route != null && route.getType() == expected;
  }

  private void captureAudio(VoiceTurn turn) {
    int n = 0, frames = 0;
    byte[] frame = new byte[FRAME];
    long started = 0;
    while (!stopping()) {
      if (n == 0) started = turn.beginFrame();
      int got = mic.read(frame, n, FRAME - n, AudioRecord.READ_NON_BLOCKING);
      if (got < 0) {
        error = new IOException(Words.say("Watch mic lost", "Se perdió el micrófono del reloj"));
        return;
      }
      if (got == 0) {
        SystemClock.sleep(4);
        continue;
      }
      n += got;
      if (n != FRAME) continue;
      if (frames++ % 50 == 0) {
        if (!localRoute(mic.getRoutedDevice(), AudioDeviceInfo.TYPE_BUILTIN_MIC)) {
          error =
              new IOException(
                  Words.say(
                      "Switched away from watch mic", "El micrófono activo no es el del reloj"));
          return;
        }
        if (frames == 1) Log.i("WearDotsWatch", "Capture route: built-in watch microphone");
      }
      turn.capture(started, frame);
      frame = new byte[FRAME];
      n = 0;
    }
  }

  private int write(byte[] bytes, int offset, boolean reply) throws IOException {
    synchronized (clock) {
      int n = speaker.write(bytes, offset, bytes.length - offset, AudioTrack.WRITE_NON_BLOCKING);
      if (n < 0 || (n & 1) != 0)
        throw new IOException(Words.say("Watch speaker lost", "Se perdió el altavoz del reloj"));
      clock.wrote(n / 2, reply);
      meter.wrote(bytes, offset, n, reply);
      return n;
    }
  }

  private void measure(byte[] pcm, int offset, int length) {
    // Aggregate digital level only. Never store or log the waveform.
    for (int i = offset; i < offset + length; i += 2) {
      int sample = (short) ((pcm[i] & 255) | (pcm[i + 1] << 8));
      peak = Math.max(peak, Math.abs(sample));
      sumSquares += (long) sample * sample;
    }
    written += length / 2;
  }

  private void playAudio(VoiceTurn turn) {
    long nextLevel = 0;
    int lastHead = 0;
    boolean logged = false;
    try {
      while (!stopping()) {
        byte[] bytes = playback.poll();
        // A device may report the presentation head well behind its
        // mixer. Let the nonblocking write itself report free space.
        boolean reply = bytes != null;
        if (!reply) bytes = silence;
        int offset = 0;
        while (!stopping() && offset < bytes.length) {
          int n = write(bytes, offset, reply);
          long now = SystemClock.uptimeMillis();
          if (now >= nextLevel) {
            int head = speaker.getPlaybackHeadPosition();
            if (head != lastHead) {
              turn.output.set(meter.at(head), now);
              lastHead = head;
            }
            nextLevel = now + 25;
          }
          if (n == 0) {
            // Never wait on padding while a reply is ready.
            if (!reply) {
              Thread.sleep(10);
              break;
            }
            Thread.sleep(5);
            continue;
          }
          if (reply) {
            measure(bytes, offset, n);
            if (!logged) {
              Log.i("WearDotsWatch", "Playback route: built-in watch speaker");
              logged = true;
            }
          }
          offset += n;
        }
      }
    } catch (IOException e) {
      error = e;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (RuntimeException e) {
      error = new IOException(Words.say("Watch speaker lost", "Se perdió el altavoz del reloj"), e);
    }
  }

  // AudioService IPC can stall for longer than the speaker buffer. Perform it
  // on the call control worker before admitting a batch, never on the writer.
  private long recheckAt;
  private int admitted;

  private void checkOutput(boolean pending) throws IOException {
    long now = SystemClock.elapsedRealtime();
    boolean changed = !testTone && volume.changed();
    if (!changed && (!pending || now < recheckAt)) return;
    if (!localRoute(speaker.getRoutedDevice(), AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)) {
      speaker.setVolume(0f);
      throw new IOException(
          Words.say("Switched away from watch speaker", "El altavoz activo no es el del reloj"));
    }
    if (!testTone && !volume.sync()) {
      speaker.setVolume(0f);
      throw new IOException(
          Words.say("Check watch call volume", "Revisa el volumen de llamadas del reloj"));
    }
    recheckAt = now + 100;
  }

  @Override
  public void play(byte[] data) throws IOException {
    checkOutput(true);
    byte[] samples = testTone ? data : level.apply(data);
    if (!playback.offer(samples))
      throw new IOException(Words.say("Mac audio interrupted", "El audio del Mac se interrumpió"));
    admitted += samples.length / 2;
  }

  @Override
  public int playbackHead() throws IOException {
    if (error != null) throw error;
    boolean pending;
    synchronized (clock) {
      pending = admitted != clock.played();
    }
    checkOutput(pending);
    synchronized (clock) {
      return clock.advance(speaker.getPlaybackHeadPosition());
    }
  }

  @Override
  public void close() {
    closed = true;
    if (player != null) player.interrupt();
    for (Thread t : new Thread[] {recorder, player})
      if (t != null) {
        try {
          t.join();
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
      }
    try {
      // Stop the render clock before the driver blocks on microphone
      // shutdown. AudioRecord.release can exceed the entire buffer.
      if (speaker != null) {
        try {
          if (player != null) {
            int played;
            synchronized (clock) {
              try {
                clock.advance(speaker.getPlaybackHeadPosition());
              } catch (IOException ignored) {
              }
              played = clock.played();
            }
            Log.i(
                "WearDotsWatch",
                "Speaker samples written="
                    + written
                    + " played="
                    + played
                    + " peak="
                    + peak
                    + " rms="
                    + (int) Math.sqrt(sumSquares / Math.max(1, written))
                    + " inPeak="
                    + level.peak()
                    + " inRms="
                    + level.rms()
                    + " underruns="
                    + speaker.getUnderrunCount());
            // Drop the tail before giving the system call volume back.
            speaker.pause();
            speaker.flush();
          }
        } finally {
          speaker.release();
        }
      }
    } finally {
      try {
        if (mic != null) mic.release();
      } finally {
        if (volume != null) volume.close();
        if (routing) {
          if (android.os.Build.VERSION.SDK_INT >= 31) manager.clearCommunicationDevice();
          manager.setMode(previousMode);
        }
      }
    }
  }
}
