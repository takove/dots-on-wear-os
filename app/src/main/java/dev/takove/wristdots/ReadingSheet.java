package dev.takove.wristdots;

import static dev.takove.wristdots.Ui.*;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.speech.tts.TextToSpeech;
import android.text.Spannable;
import android.text.style.ForegroundColorSpan;
import android.view.*;
import android.widget.*;

/** Read a long answer from its first line. The thread beneath keeps its exact position. */
final class ReadingSheet extends FrameLayout {
  final ScrollView viewport;
  private final TextView label;
  private final TextView full;
  private final ForegroundColorSpan highlight = new ForegroundColorSpan(0xff97caff);
  private boolean follow, setup;
  private final String body;
  private String language = "auto";
  private ImageButton play;
  private PetScene reader;
  private LocalReading engine;
  private final Runnable reset =
      () -> {
        if (engine == null) caption();
      };

  private void caption() {
    label.setText(
        "auto".equals(language)
            ? Profile.name() + " · Auto"
            : Profile.name() + " · " + language.toUpperCase(java.util.Locale.ROOT));
    label.setContentDescription(
        Words.say("Change reading language. ", "Cambiar idioma de lectura. ") + label.getText());
  }

  void showReader(SpeechMeter meter) {
    if (reader == null) return;
    boolean active = meter != null;
    reader.setVisibility(active ? VISIBLE : GONE);
    if (active) reader.readAloud(meter);
    else reader.idle();
    label.setPadding(active ? Math.round(getWidth() * .207f) : 0, 0, 0, 0);
  }

  private void idle() {
    showReader(null);
    setup = false;
    follow = false;
    if (full.getText() instanceof Spannable) ((Spannable) full.getText()).removeSpan(highlight);
    full.setTextColor(WHITE);
    if (play != null)
      tint(
          play,
          R.drawable.ic_speaker,
          BUBBLE,
          WHITE,
          Words.say("Listen to message", "Escuchar mensaje"));
    setKeepScreenOn(false);
  }

  void stopReading() {
    removeCallbacks(reset);
    if (engine != null) {
      engine.stop();
      engine = null;
      idle();
      caption();
    }
  }

  boolean isReading() {
    return engine != null;
  }

  private void configureVoice() {
    if (!hasWindowFocus() || !setup) return;
    idle();
    caption();
    // Open the installed engine's voice picker only on a tap. Never pass
    // a message and never assume the owner downloaded a voice on return.
    for (String pkg : new String[] {"com.samsung.SMT", "com.google.android.tts"}) {
      try {
        getContext()
            .startActivity(new Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).setPackage(pkg));
        return;
      } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
      }
    }
    try {
      getContext()
          .startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS));
    } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
      label.setText(Words.say("Check voices", "Revisa las voces"));
      label.setContentDescription(
          Words.say("Check voices in Settings", "Revisa las voces en Ajustes"));
      postDelayed(reset, 4200);
    }
  }

  void listen() {
    if (play == null || !isAttachedToWindow() || !hasWindowFocus() || !isShown()) return;
    if (engine != null) {
      stopReading();
      return;
    }
    removeCallbacks(reset);
    setKeepScreenOn(true);
    tint(play, R.drawable.ic_stop, RED, WHITE, Words.say("Stop reading", "Detener lectura"));
    follow = true;
    engine =
        new LocalReading(
            getContext(),
            new LocalReading.Listener() {
              public void state(String text, boolean running) {
                if (!running) {
                  engine = null;
                  idle();
                  if (text.isEmpty()) {
                    caption();
                    return;
                  }
                  postDelayed(reset, 3200);
                }
                label.setText(text);
                label.setContentDescription(
                    text + Words.say(". Change language", ". Cambiar idioma"));
              }

              public void phrase(ReadingText.Part part) {
                mark(part);
              }

              public void missingVoice(String lang) {
                engine = null;
                idle();
                setup = true;
                String name =
                    "es".equals(lang)
                        ? Words.say("Spanish", "español")
                        : Words.say("English", "inglés");
                label.setText(
                    Words.say("Missing voice ", "Falta voz ")
                        + lang.toUpperCase(java.util.Locale.ROOT));
                label.setContentDescription(
                    Words.say("Missing voice for ", "Falta la voz en ")
                        + name
                        + Words.say(". Change language", ". Cambiar idioma"));
                tint(
                    play,
                    R.drawable.ic_settings,
                    BUBBLE,
                    WHITE,
                    Words.say("Install voice for ", "Configurar voz en ") + name);
              }
            });
    engine.start(body, language);
  }

  private void mark(ReadingText.Part part) {
    if (engine == null || part.start < 0 || part.end <= part.start || part.end > body.length())
      return;
    showReader(engine.meter);
    // Highlight the real synthesis chunk. No guessed word timings.
    if (!(full.getText() instanceof Spannable)) full.setText(body, TextView.BufferType.SPANNABLE);
    Spannable text = (Spannable) full.getText();
    text.removeSpan(highlight);
    full.setTextColor(0xffc5c8cf);
    text.setSpan(highlight, part.start, part.end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    if (follow)
      full.post(
          () -> {
            if (engine == null
                || !follow
                || full.getLayout() == null
                || text.getSpanStart(highlight) != part.start) return;
            int line = full.getLayout().getLineForOffset(part.start);
            int y = full.getLayout().getLineTop(line) + full.getPaddingTop();
            int top = viewport.getScrollY();
            if (y < top || y > top + viewport.getHeight() / 2)
              viewport.smoothScrollTo(0, Math.max(0, y - full.getPaddingTop()));
          });
  }

  @Override
  public void onDetachedFromWindow() {
    stopReading();
    super.onDetachedFromWindow();
  }

  @Override
  public void onWindowFocusChanged(boolean has) {
    super.onWindowFocusChanged(has);
    if (!has) stopReading();
  }

  ReadingSheet(Activity a, String copy, boolean me, Runnable onClose) {
    this(a, copy, me, onClose, null);
  }

  ReadingSheet(Activity a, String copy, boolean me, Runnable onClose, Runnable answer) {
    this(a, copy, me, onClose, answer, Words.say("Record another note", "Grabar otra nota"));
  }

  ReadingSheet(
      Activity a, String copy, boolean me, Runnable onClose, Runnable answer, String replyLabel) {
    super(a);
    body = copy;
    setClickable(true);
    setBackgroundColor(BG);
    setSoundEffectsEnabled(false);
    setAccessibilityPaneTitle(
        me
            ? Words.say("Your message", "Tu mensaje")
            : Words.say("Message from your dot", "Mensaje de tu dot"));
    viewport =
        new ScrollView(a) {
          @Override
          public int getSolidColor() {
            return BG;
          }
        };
    viewport.setVerticalScrollBarEnabled(true);
    viewport.setVerticalFadingEdgeEnabled(true);
    viewport.setFadingEdgeLength(dp(a, 6));
    viewport.setClipToPadding(false);
    viewport.setFocusable(true);
    full = text(a, copy, 15, WHITE);
    full.setGravity(Gravity.START);
    full.setLineSpacing(dp(a, 2), 1);
    full.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
    full.setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE);
    full.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
    full.setPadding(dp(a, 3), dp(a, 4), dp(a, 3), dp(a, 5));
    viewport.addView(full, new ScrollView.LayoutParams(-1, -2));
    viewport.setOnTouchListener(
        (v, e) -> {
          if (e.getActionMasked() == MotionEvent.ACTION_DOWN) follow = false;
          return false;
        });
    viewport.setOnGenericMotionListener(
        (v, e) -> {
          if (e.getAction() != MotionEvent.ACTION_SCROLL) return false;
          follow = false;
          float amount = e.getAxisValue(MotionEvent.AXIS_SCROLL);
          if (amount == 0) amount = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
          if (amount == 0) return false;
          viewport.smoothScrollBy(0, Math.round(-amount * dp(a, 38)));
          return true;
        });
    label = text(a, me ? Words.say("You", "Tú") : Profile.name(), 12, me ? LILAC : SOFT);
    label.setClickable(true);
    label.setOnClickListener(v -> onClose.run());
    label.setContentDescription(Words.say("Back to chat", "Volver al chat"));
    TextView done = text(a, Words.say("Back", "Volver"), 13, WHITE);
    done.setBackground(surface(a, DARK, 1));
    done.setOnClickListener(v -> onClose.run());
    for (View v : new View[] {viewport, label, done}) addView(v);
    if (!me) {
      reader = new PetScene(a);
      reader.place(.5f, .82f);
      reader.setVisibility(GONE);
      addView(reader);
      label.setMaxLines(1);
      autosize(label, 9, 12);
      caption();
      label.setOnClickListener(
          v -> {
            boolean again = engine != null;
            stopReading();
            if (setup) idle();
            language = language.equals("auto") ? "es" : language.equals("es") ? "en" : "auto";
            caption();
            if (again) listen();
          });
      label.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
      play =
          button(
              a,
              R.drawable.ic_speaker,
              BUBBLE,
              WHITE,
              Words.say("Listen to message", "Escuchar mensaje"),
              v -> {
                if (setup) configureVoice();
                else listen();
              });
      size(play, 3, 12);
      addView(play);
      done.setContentDescription(Words.say("Back to chat", "Volver al chat"));
    }
    ImageButton back =
        answer == null
            ? null
            : button(
                a,
                R.drawable.ic_back,
                DARK,
                WHITE,
                Words.say("Back to chat", "Volver al chat"),
                v -> onClose.run());
    ImageButton again =
        answer == null
            ? null
            : button(
                a,
                R.drawable.ic_mic,
                BUBBLE,
                WHITE,
                replyLabel,
                v -> {
                  if (!hasWindowFocus()) return;
                  stopReading();
                  againOnce(v, answer);
                });
    if (again != null) {
      removeView(done);
      addView(back);
      addView(again);
      size(back, 4, 12);
      size(again, 4, 12);
    }
    addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or_, ob) -> {
          int w = r - l, h = b - t;
          if (w == or_ - ol && h == ob - ot) return;
          if (reader != null) {
            position(reader, w, h, .31f, .125f, .25f, .164f);
            if (reader.getVisibility() == VISIBLE) label.setPadding(Math.round(w * .207f), 0, 0, 0);
          }
          position(label, w, h, .50f, me ? .09f : .115f, .57f, me ? .163f : .195f);
          position(viewport, w, h, .50f, me ? .455f : .454f, .757f, me ? .577f : .491f);
          if (me) position(done, w, h, .50f, .828f, .473f, .181f);
          else if (again != null) {
            position(viewport, w, h, .50f, .441f, .757f, .455f);
            position(back, w, h, .25f, .777f, .242f, .242f);
            position(play, w, h, .50f, .815f, .242f, .242f);
            position(again, w, h, .75f, .777f, .242f, .242f);
          } else {
            position(done, w, h, .371f, .817f, .337f, .187f);
            position(play, w, h, .67f, .817f, .243f, .243f);
          }
        });
    post(viewport::requestFocus);
  }

  private void againOnce(View button, Runnable launch) {
    if (!button.isEnabled()) return;
    button.setEnabled(false);
    launch.run();
    if (isAttachedToWindow()) button.postDelayed(() -> button.setEnabled(true), 600);
  }
}
