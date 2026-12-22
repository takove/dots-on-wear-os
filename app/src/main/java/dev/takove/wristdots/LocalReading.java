package dev.takove.wristdots;

import android.app.KeyguardManager;
import android.content.Context;
import android.media.*;
import android.os.*;
import android.speech.tts.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * User-initiated reading only. The engine synthesizes to an unlinked descriptor, never to its
 * speaker.
 */
final class LocalReading {
  interface Listener {
    void state(String label, boolean active);

    default void phrase(ReadingText.Part part) {}

    default void missingVoice(String lang) {
      state(Words.say("Voice missing", "Sin voz local"), false);
    }
  }

  interface Sink {
    void render(byte[] pcm, int rate) throws Exception;
  }

  private static final ExecutorService worker = Executors.newSingleThreadExecutor();
  private static final Handler main = new Handler(Looper.getMainLooper());
  private final Context app;
  private final AudioManager audio;
  private final Listener listener;
  private final Sink test;
  final SpeechMeter meter = new SpeechMeter();
  private volatile boolean cancelled;
  private Future<?> job;
  private AudioFocusRequest focus;
  private static final int MEDIA = AudioManager.STREAM_MUSIC;
  private static final AudioAttributes ATTR =
      new AudioAttributes.Builder()
          .setUsage(AudioAttributes.USAGE_MEDIA)
          .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
          .build();

  LocalReading(Context c, Listener listener) {
    this(c, listener, null);
  }

  LocalReading(Context c, Listener listener, Sink sink) {
    app = c.getApplicationContext();
    audio = app.getSystemService(AudioManager.class);
    this.listener = listener;
    test = sink;
  }

  void start(String text, String selection) {
    if (job != null || cancelled) return;
    listener.state(Words.say("Preparing…", "Preparando…"), true);
    job = worker.submit(() -> run(text, selection));
  }

  void stop() {
    cancelled = true;
    if (job != null) job.cancel(true);
  }

  private void state(String s, boolean live) {
    main.post(
        () -> {
          if (!cancelled) listener.state(s, live);
        });
  }

  private void check() throws InterruptedException {
    if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedException();
  }

  private static final class Refused extends Exception {
    Refused(String reason) {
      super(reason);
    }
  }

  private static final class MissingVoice extends Exception {}

  private void allowed() throws Exception {
    check();
    if (test != null) return;
    if (audio.getMode() != AudioManager.MODE_NORMAL || (focus == null && audio.isMusicActive()))
      throw new Refused(Words.say("Audio busy", "Audio ocupado"));
    if (!app.getSystemService(PowerManager.class).isInteractive()
        || app.getSystemService(KeyguardManager.class).isDeviceLocked())
      throw new Refused(Words.say("Unlock first", "Desbloquea"));
    if (audio.isStreamMute(MEDIA) || audio.getStreamVolume(MEDIA) < 1)
      throw new Refused(Words.say("Muted", "En silencio"));
  }

  private void run(String text, String selection) {
    String outcome = "", missing = "";
    Map<String, TextToSpeech> engines = new HashMap<>();
    Set<String> unavailable = new HashSet<>();
    try {
      allowed();
      gain = SoundPrefs.gain(app);
      List<ReadingText.Part> parts = ReadingText.split(text, selection);
      if (parts.isEmpty()) throw new Refused(Words.say("No text", "Sin texto"));
      for (ReadingText.Part part : parts) {
        check();
        Chunk clip = null;
        boolean noVoice = false;
        for (String pkg : new String[] {"com.samsung.SMT", "com.google.android.tts"}) {
          if (unavailable.contains(pkg + part.lang)) continue;
          try {
            TextToSpeech engine = engines.get(pkg);
            if (engine == null) {
              CountDownLatch init = new CountDownLatch(1);
              int[] status = {-1};
              engine =
                  new TextToSpeech(
                      app,
                      code -> {
                        status[0] = code;
                        init.countDown();
                      },
                      pkg);
              engines.put(pkg, engine);
              if (!init.await(6, TimeUnit.SECONDS) || status[0] != TextToSpeech.SUCCESS)
                throw new IOException();
            }
            clip = create(engine, part);
            break;
          } catch (InterruptedException stopped) {
            throw stopped;
          } catch (Exception failed) {
            if (failed instanceof MissingVoice) noVoice = true;
            unavailable.add(pkg + part.lang);
            TextToSpeech previous = engines.remove(pkg);
            release(previous);
          }
        }
        if (clip == null) {
          if (noVoice) {
            missing = part.lang;
            break;
          }
          throw new Refused(Words.say("Voice unavailable", "No se pudo leer"));
        }
        byte[] data = clip.data();
        try {
          allowed();
          main.post(
              () -> {
                if (cancelled) return;
                listener.state(
                    Words.say("Reading · ", "Leyendo · ") + part.lang.toUpperCase(Locale.ROOT),
                    true);
                listener.phrase(part);
              });
          if (test != null) test.render(data, clip.rate);
          else play(data, clip.rate);
        } finally {
          Arrays.fill(data, (byte) 0);
          clip.wipe();
        }
      }
    } catch (Refused e) {
      outcome = e.getMessage();
    } catch (InterruptedException cancelled) {
      Thread.currentThread().interrupt();
    } catch (Exception failed) {
      outcome = Words.say("Voice unavailable", "No se pudo leer");
    } finally {
      for (TextToSpeech e : engines.values()) release(e);
      if (focus != null)
        try {
          audio.abandonAudioFocusRequest(focus);
        } catch (RuntimeException ignored) {
        }
      if (missing.isEmpty()) state(outcome, false);
      else {
        String lang = missing;
        main.post(
            () -> {
              if (!cancelled) listener.missingVoice(lang);
            });
      }
    }
  }

  private static void release(TextToSpeech e) {
    if (e != null) {
      try {
        e.stop();
      } catch (Exception ignored) {
      }
      try {
        e.shutdown();
      } catch (Exception ignored) {
      }
    }
  }

  private static boolean local(Voice voice, String lang) {
    if (voice == null
        || voice.isNetworkConnectionRequired()
        || voice.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED))
      return false;
    String l = voice.getLocale().getLanguage();
    return l.equals(lang) || l.equals("en".equals(lang) ? "eng" : "spa");
  }

  private static int rank(Voice voice) {
    String country = voice.getLocale().getCountry();
    int region =
        ("US".equals(country) || "USA".equals(country) || "MX".equals(country)) ? 10000 : 0;
    return region + voice.getQuality() + (voice.getName().endsWith("-language") ? 5 : 0);
  }

  private Chunk create(TextToSpeech tts, ReadingText.Part part) throws Exception {
    check();
    Voice best = null;
    for (Voice v : tts.getVoices())
      if (local(v, part.lang) && (best == null || rank(v) > rank(best))) best = v;
    if (best == null) throw new MissingVoice();
    if (tts.setVoice(best) != TextToSpeech.SUCCESS || !local(tts.getVoice(), part.lang))
      throw new IOException();
    Chunk out = new Chunk();
    tts.setOnUtteranceProgressListener(out);
    File temp = File.createTempFile("speech-", ".tmp", app.getCacheDir());
    try (ParcelFileDescriptor fd =
        ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_WRITE)) {
      if (!temp.delete()) throw new IOException();
      check();
      if (tts.synthesizeToFile(part.text, new Bundle(), fd, out.id) != TextToSpeech.SUCCESS
          || !out.end.await(12, TimeUnit.SECONDS)
          || !out.valid()) throw new IOException();
      return out;
    } catch (Exception e) {
      out.wipe();
      throw e;
    }
  }

  private static final class Chunk extends UtteranceProgressListener {
    final String id = UUID.randomUUID().toString();
    final CountDownLatch end = new CountDownLatch(1);

    private static final class Data extends ByteArrayOutputStream {
      void wipe() {
        Arrays.fill(buf, (byte) 0);
        reset();
      }
    }

    final Data pcm = new Data();
    int rate;
    boolean ok, bad;

    public void onStart(String s) {}

    public void onBeginSynthesis(String s, int sr, int format, int channels) {
      if (id.equals(s)
          && format == AudioFormat.ENCODING_PCM_16BIT
          && channels == 1
          && sr >= 8000
          && sr <= 48000) rate = sr;
    }

    public synchronized void onAudioAvailable(String s, byte[] b) {
      if (!id.equals(s) || bad) return;
      if (pcm.size() + b.length > 4 * 1024 * 1024) {
        bad = true;
        end.countDown();
        return;
      }
      pcm.write(b, 0, b.length);
    }

    public void onDone(String s) {
      if (id.equals(s)) {
        ok = true;
        end.countDown();
      }
    }

    public void onError(String s) {
      if (id.equals(s)) end.countDown();
    }

    public void onStop(String s, boolean interrupted) {
      onError(s);
    }

    synchronized boolean valid() {
      return ok && !bad && rate > 0 && pcm.size() > 100 && pcm.size() % 2 == 0;
    }

    synchronized byte[] data() {
      return pcm.toByteArray();
    }

    synchronized void wipe() {
      bad = true;
      pcm.wipe();
    }
  }

  private volatile boolean lost;
  private int route = -1;
  private float gain;

  private void play(byte[] data, int rate) throws Exception {
    if (focus == null) {
      focus =
          new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
              .setAudioAttributes(ATTR)
              .setOnAudioFocusChangeListener(
                  change -> {
                    if (change < 0) lost = true;
                  },
                  main)
              .build();
      if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        throw new Refused(Words.say("Audio busy", "Audio ocupado"));
    }
    allowed();
    if (lost) throw new Refused(Words.say("Paused", "En pausa"));
    int enc = AudioFormat.ENCODING_PCM_16BIT, mono = AudioFormat.CHANNEL_OUT_MONO;
    int size = AudioTrack.getMinBufferSize(rate, mono, enc);
    if (size <= 0) throw new IOException();
    AudioTrack out =
        new AudioTrack.Builder()
            .setAudioAttributes(ATTR)
            .setAudioFormat(
                new AudioFormat.Builder()
                    .setChannelMask(mono)
                    .setSampleRate(rate)
                    .setEncoding(enc)
                    .build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(Math.max(size, rate / 5))
            .build();
    try {
      if (out.getState() != AudioTrack.STATE_INITIALIZED
          || out.setVolume(gain) != AudioTrack.SUCCESS) throw new IOException();
      if (out.getAudioAttributes().getVolumeControlStream() != MEDIA)
        throw new Refused(Words.say("Check audio", "Revisa audio"));
      allowed();
      out.play();
      int written = 0;
      long limit = SystemClock.elapsedRealtime() + data.length * 500L / rate + 3500;
      long next = 0, nextLevel = 0;
      int head, lastHead = 0;
      while ((head = out.getPlaybackHeadPosition()) < data.length / 2) {
        long tick = SystemClock.uptimeMillis();
        if (tick >= nextLevel) {
          if (head != lastHead) {
            meter.set(SpeechMeter.reading(data, head, rate), tick);
            lastHead = head;
          }
          nextLevel = tick + 28;
        }
        check();
        if (lost) throw new Refused(Words.say("Paused", "En pausa"));
        long now = SystemClock.elapsedRealtime();
        if (now > limit) throw new IOException();
        if (now >= next) {
          allowed();
          next = now + 95;
          AudioDeviceInfo device = out.getRoutedDevice();
          if (device != null) {
            if (route != -1 && route != device.getId())
              throw new Refused(Words.say("Output changed", "Cambió la salida"));
            route = device.getId();
          }
        }
        if (written < data.length) {
          int n =
              out.write(
                  data,
                  written,
                  Math.min(data.length - written, rate / 25 * 2),
                  AudioTrack.WRITE_NON_BLOCKING);
          if (n < 0) throw new IOException();
          written += n;
          if (n > 0) continue;
        }
        Thread.sleep(12);
      }
    } finally {
      meter.set(0, SystemClock.uptimeMillis());
      try {
        out.pause();
        out.flush();
      } catch (Exception ignored) {
      }
      out.release();
    }
  }
}
