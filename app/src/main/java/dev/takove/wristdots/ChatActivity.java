package dev.takove.wristdots;

import static dev.takove.wristdots.Ui.*;

import android.app.Activity;
import android.content.*;
import android.os.*;
import android.speech.RecognizerIntent;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** Native reader. A draft can be created away from the bridge. Only Send submits. */
public final class ChatActivity extends Activity {
  private static final int SPEECH = 7;
  // A sluggish optional Mac lookup must never hold up watch-only messages.
  private static final ExecutorService MAC = Executors.newSingleThreadExecutor();
  private static final ExecutorService DIRECT = Executors.newSingleThreadExecutor();

  private ExecutorService transport() {
    return direct ? DIRECT : MAC;
  }

  private static final ExecutorService LOCAL = Executors.newSingleThreadExecutor();
  private final Handler main = new Handler(Looper.getMainLooper());
  private FrameLayout root;
  private ListView scroll;
  private final Bubbles rows = new Bubbles();
  private boolean hasHistory;
  private JSONArray unseenWindow;
  private final Runnable confirmVisible =
      () -> {
        if (unseenWindow != null && MessageAlert.cached(this, unseenWindow)) unseenWindow = null;
      };

  private void confirmRows() {
    if (unseenWindow != null) {
      main.removeCallbacks(confirmVisible);
      main.postDelayed(confirmVisible, 115);
    }
  }

  private int sessionRevision, linkGeneration;

  private boolean currentLink() {
    return linkGeneration == (direct ? WristLink.generation() : MacLink.generation());
  }

  private boolean direct, picking, manualRead;
  private FrameLayout choices;
  private long directActiveUntil;
  private int pendingIndex;
  private final String down = " ▾";
  private ChatHeading title;
  private TextView solo;
  private boolean macSlow;
  private final Runnable offerSolo =
      () -> {
        if (!direct && this.refreshing && !this.canWrite) {
          macSlow = true;
          refreshMiddle();
        }
      };
  private VoiceSheet voiceSheet;
  private NoteSheet noteSheet;
  private int pendingNoteMs;
  private ReadingSheet reading;
  private SpokenReply waiting;

  private void textOnly() {
    if (waiting == null) return;
    SpokenReply old = waiting;
    waiting = null;
    root.removeView(old);
    readerAccessibility(true);
    refreshMiddle();
  }

  private void hearAnswer(JSONArray data) {
    SpokenReply requested = waiting;
    if (requested == null || !direct || sending || !visible || isDestroyed() || isFinishing())
      return;
    String reply = requested.match(data);
    if (reply.isEmpty()) return;
    boolean ready =
        requested.allowed()
            && reading == null
            && voiceSheet == null
            && noteSheet == null
            && !picking
            && !composing;
    textOnly();
    if (!ready) return;
    ReadingSheet page =
        new ReadingSheet(
            this,
            reply,
            false,
            this::closeReading,
            () -> {
              closeReading();
              root.post(
                  () -> {
                    if (visible && !isDestroyed() && !isFinishing() && hasWindowFocus())
                      recordNote();
                  });
            });
    reading = page;
    readerAccessibility(false);
    root.addView(page, new FrameLayout.LayoutParams(-1, -1));
    appear(page);
    // All three operations are on the UI thread, so a background transition,
    // missed focus, second reply or page replacement cannot revive this request.
    if (page.isAttachedToWindow() && page.hasWindowFocus()) page.listen();
  }

  private ImageButton middle;
  private ImageButton dock, call;
  private int style, lookRevision = -1;

  private void updateLook() {
    int next = DotStyle.current(this);
    if (style != next || lookRevision != Profile.revision()) {
      lookRevision = Profile.revision();
      style = next;
      dock.setImageBitmap(DotStyle.bitmap(this, DotStyle.compact(next)));
      if (composing) updateSubmit();
      if (scroll != null) rows.notifyDataSetChanged();
    }
  }

  private void openFromHome() {
    if (!getIntent().getBooleanExtra("from_home", false)) return;
    getIntent().removeExtra("from_home");
    if (composing
        || sending
        || voiceSheet != null
        || noteSheet != null
        || reading != null
        || !android.animation.ValueAnimator.areAnimatorsEnabled()) return;
    final PetScene cover = new PetScene(this);
    cover.portrait();
    cover.setBackgroundColor(BG);
    cover.setClickable(false);
    root.addView(cover, new FrameLayout.LayoutParams(-1, -1));
    root.postOnAnimation(
        () -> {
          if (isDestroyed() || isFinishing() || cover.getParent() != root) {
            root.removeView(cover);
            return;
          }
          float d = Math.min(root.getWidth(), root.getHeight());
          cover.setPivotX(root.getWidth() * .5f);
          cover.setPivotY(root.getHeight() * .586f);
          cover
              .animate()
              .scaleX(.185f)
              .scaleY(.185f)
              .translationY(d * .227f)
              .alpha(0f)
              .setInterpolator(new android.view.animation.PathInterpolator(.32f, 0, .15f, 1))
              .setDuration(335)
              .withEndAction(() -> root.removeView(cover))
              .start();
        });
  }

  private boolean queuedVoice, voiceWhenReady, newest, unreadBelow;
  private int answerVersion;
  private static final int NO_INPUT = 0, DEFAULT_INPUT = 1, NOTE = 2, DICTATE = 3;
  private int inputMode;
  private long inputDeadline;

  // A notification belongs to the thread that produced it. It must not change
  // the user's normal thread. The selector alone changes that preference.
  private boolean desired(Intent i) {
    String cls = i.getComponent().getClassName();
    if (cls.endsWith(".MacReply")) return false;
    if (cls.endsWith(".Respuesta")) return WatchChannel.installed(this);
    return WatchChannel.preferred(this);
  }

  private int request(Intent i) {
    String cls = i.getComponent().getClassName();
    if (MessageAlert.replyByVoice(this, i)) return DICTATE;
    if (cls.endsWith(".MacReply") && i.getBooleanExtra("reader_dictation", false)) {
      i.removeExtra("reader_dictation");
      return DICTATE;
    }
    if (cls.endsWith(".Respuesta")
        && WatchChannel.installed(this)
        && i.getBooleanExtra("watch_note", false)) {
      i.removeExtra("watch_note");
      return NOTE;
    }
    return cls.endsWith(".Dictate") || i.getBooleanExtra("voice", false) ? DEFAULT_INPUT : NO_INPUT;
  }

  private static final class Handoff {
    final Intent intent;
    final int mode;
    final long deadline;

    Handoff(Intent dest, int input) {
      intent = dest;
      mode = input;
      deadline = SystemClock.elapsedRealtime() + 5200;
    }
  }

  private Handoff handoff;

  @Override
  public Object onRetainNonConfigurationInstance() {
    return handoff;
  }

  private void change(Intent dest, int mode) {
    if (composing) saveDraft();
    clearUndo();
    ready = false;
    queuedVoice = voiceWhenReady = false;
    main.removeCallbacks(refresh);
    handoff = new Handoff(dest, mode);
    setIntent(dest);
    recreate();
  }

  @Override
  public void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putBoolean("watchThread", direct);
  }

  private boolean macReply() {
    return getIntent().getComponent().getClassName().endsWith(".MacReply");
  }

  private boolean openingReply() {
    return getIntent().getComponent().getClassName().endsWith(".Respuesta")
        && WatchChannel.installed(this);
  }

  private String undo = "";
  private long undoUntil;
  private final Runnable undoExpiry =
      () -> {
        undo = "";
        refreshMiddle();
      };
  private final Runnable statusExpiry = this::restoreStatus;

  private void restoreStatus() {
    if (!visible || picking || sending || voiceSheet != null || noteSheet != null || !ready) return;
    noteUntil = 0;
    if (composing) title.setText(composerTitle());
    else if (direct) title.setText(lastHeading.isEmpty() ? routeTitle() : lastHeading);
    else if (canWrite) title.setText(routeTitle());
  }

  private String lastHeading = "";
  private ImageButton left, right;
  private EditText draft;
  private ChatHeading.Dots loading;
  // Encrypted local rows and typing can start immediately. Defer TLS, the signing
  // key and notification channels until the display has its first submitted buffer.
  private boolean firstFrame, reported;
  private final Runnable initialFrame = this::afterFirstFrame;

  private void afterFirstFrame() {
    if (firstFrame || isDestroyed() || isFinishing()) return;
    firstFrame = true;
    main.removeCallbacks(initialFrame);
    if (direct) {
      Context app = getApplicationContext();
      LOCAL.execute(() -> ReplyWait.prepare(app));
    }
    if (ready && visible && id.isEmpty()) fetch();
  }

  private void loaded() {
    if (loading == null) return;
    root.removeView(loading);
    loading = null;
    // Report once the cache, editor or initial state can be read and used.
    root.post(
        () -> {
          if (isDestroyed() || isFinishing() || !visible || !root.isAttachedToWindow()) return;
          Runnable report =
              () -> {
                if (!reported && visible && ready && !isDestroyed() && !isFinishing()) {
                  reported = true;
                  reportFullyDrawn();
                }
              };
          if (root.isHardwareAccelerated()) {
            root.getViewTreeObserver().registerFrameCommitCallback(report);
            root.invalidate();
          } else root.postOnAnimation(() -> root.post(report));
        });
  }

  private boolean hasDraft() {
    return draft != null && draft.length() > 0;
  }

  // Delay editor, spelling and input-method setup until there is text to edit.
  private void ensureEditor() {
    if (draft != null) return;
    draft = new EditText(this);
    draft.setHint(Words.say("Write here", "Escribe aquí"));
    draft.setHintTextColor(SOFT);
    draft.setTextSize(15);
    draft.setTextColor(WHITE);
    draft.setGravity(Gravity.CENTER);
    draft.setBackground(pill(DARK, dp(this, 15)));
    draft.setPadding(dp(this, 8), dp(this, 4), dp(this, 8), dp(this, 4));
    draft.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
    draft.setSingleLine(false);
    draft.setMaxLines(5);
    draft.setHorizontallyScrolling(false);
    draft.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
    draft.setOnEditorActionListener(
        (v, a, e) -> {
          hideKeys();
          return true;
        });
    draft.setSaveEnabled(false);
    draft.setSoundEffectsEnabled(false);
    draft.setHapticFeedbackEnabled(false);
    draft.addTextChangedListener(
        new TextWatcher() {
          public void onTextChanged(CharSequence text, int start, int before, int count) {}

          public void beforeTextChanged(CharSequence text, int start, int count, int after) {}

          public void afterTextChanged(Editable value) {
            main.removeCallbacks(persist);
            if (ready && composing && !sending) {
              main.postDelayed(persist, 380);
              updateSubmit();
            }
          }
        });
    draft.setVisibility(View.GONE);
    if (laidWidth > 0) position(draft, laidWidth, laidHeight, .5f, .408f, .755f, .409f);
    root.addView(draft, 2);
  }

  private boolean visible, composing, sending, refreshing, autoVoice;
  private String target = "", note = "", id = "";
  private long noteUntil, fastUntil;
  private String version = "", lastSave = "";
  private int idlePolls;
  private boolean ready, canWrite;
  private Future<?> macRead;
  private int macGeneration;

  // Cancels only the read-only Wi-Fi acquisition. Sends and receipt lookups
  // retain their own lifetimes, including after the wrist is lowered.
  private void stopMacRead() {
    main.removeCallbacks(offerSolo);
    if (macRead == null) return;
    macGeneration++;
    macRead.cancel(true);
    macRead = null;
    refreshing = false;
  }

  private boolean savingByTouch;
  private final Runnable persist = this::saveDraft;
  private int w;
  private static final String STORE = "wearDotsChat";
  private SharedPreferences prefs;
  private final Runnable refresh = this::fetch;

  @Override
  public void onCreate(Bundle saved) {
    super.onCreate(saved);
    getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
    sessionRevision = Profile.revision();
    setRecentsScreenshotEnabledCompat();
    Handoff next = (Handoff) getLastNonConfigurationInstance();
    if (next != null) setIntent(next.intent);
    else if (saved == null) setIntent(MessageAlert.destination(this, getIntent()));
    direct =
        next == null && saved != null
            ? saved.getBoolean("watchThread", desired(getIntent()))
            : desired(getIntent());
    linkGeneration = direct ? WristLink.generation() : MacLink.generation();
    inputMode = next != null ? next.mode : saved == null ? request(getIntent()) : NO_INPUT;
    inputDeadline = next == null ? SystemClock.elapsedRealtime() + 5200 : next.deadline;
    prefs = getSharedPreferences(direct ? WatchChannel.DRAFT : STORE, MODE_PRIVATE);
    w = getResources().getDisplayMetrics().widthPixels;
    root = new FrameLayout(this);
    root.setBackgroundColor(BG);
    title = new ChatHeading(this);
    title.setText(routeTitle());
    title.setOnClickListener(
        v -> {
          if (sending) return;
          if (composing) minimize();
          else chooseChannel();
        });
    title.setOnLongClickListener(
        v -> {
          if (sending || composing) return false;
          latest();
          idlePolls = 0;
          directActiveUntil = 0;
          manualRead = true;
          fetch();
          return true;
        });
    scroll = new ListView(this, null, 0);
    scroll.setFocusable(true);
    // The background is permanently opaque. Let Android composite the edge fades against it
    // directly.
    scroll.setCacheColorHint(BG);
    scroll.setVerticalScrollBarEnabled(false);
    scroll.setVerticalFadingEdgeEnabled(true);
    scroll.setFadingEdgeLength(dp(this, 6));
    scroll.setStackFromBottom(true);
    scroll.setDivider(null);
    scroll.setDividerHeight(dp(this, 4));
    scroll.setPadding(0, dp(this, 3), 0, dp(this, 2));
    scroll.setSelector(new android.graphics.drawable.ColorDrawable(0));
    scroll.setSoundEffectsEnabled(false);
    scroll.setAdapter(rows);
    scroll.setOnItemClickListener(
        (list, view, pos, rowId) -> {
          if (!composing && !picking && !sending && hasHistory && pos >= 0 && pos < rows.getCount())
            expand(rows.getItem(pos));
        });
    scroll.setOnScrollListener(
        new AbsListView.OnScrollListener() {
          public void onScrollStateChanged(AbsListView l, int state) {}

          public void onScroll(AbsListView l, int first, int visible, int count) {
            if (middle == null || composing || picking) return;
            boolean older = hasHistory && count > 1 && scroll.canScrollVertically(1);
            if (older != newest) {
              newest = older;
              if (!older) unreadBelow = false;
              refreshMiddle();
            }
            if (visible > 0) confirmRows();
          }
        });
    scroll.setHapticFeedbackEnabled(false);
    scroll.setOnGenericMotionListener(
        (v, e) -> {
          if (e.getAction() != MotionEvent.ACTION_SCROLL) return false;
          float delta = e.getAxisValue(MotionEvent.AXIS_SCROLL);
          if (delta == 0f) delta = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
          scroll.smoothScrollBy(Math.round(-delta * dp(this, 36)), 120);
          return true;
        });
    left =
        button(
            this,
            R.drawable.ic_keyboard,
            DARK,
            WHITE,
            Words.say("Type", "Escribir"),
            v -> {
              if (sending || !ready) return;
              if (composing) {
                undo = draft.getText().toString();
                undoUntil = SystemClock.elapsedRealtime() + 6000;
                main.removeCallbacks(undoExpiry);
                draft.setText("");
                saveDraft();
                hideKeys();
                showEditor(false);
                readCache();
                fetch();
                if (!undo.isEmpty()) {
                  notice(Words.say("Discarded", "Descartado"));
                  main.postDelayed(undoExpiry, 6000);
                  refreshMiddle();
                }
              } else {
                clearUndo();
                boolean review = hasDraft();
                showEditor(true);
                // A round keyboard covers Send. Tap the draft itself to continue editing.
                if (review) hideKeys();
                else showKeys();
              }
            });
    right =
        button(
            this,
            R.drawable.ic_mic,
            DARK,
            WHITE,
            Words.say("Dictate", "Dictar"),
            v -> {
              if (!composing) microphone(false);
              else if (!savingByTouch && canWrite && !target.isEmpty()) send();
              else minimize();
              savingByTouch = false;
            });
    right.setOnLongClickListener(
        v -> {
          if (composing || !ready || sending || !WatchChannel.installed(this) || !hasWindowFocus())
            return false;
          if (direct) microphone(true);
          else if (!CallService.view().active()) change(MessageAlert.note(this), NOTE);
          return true;
        });
    // A connection returning between finger down and up must never turn
    // a bookmark tap into an outbound message.
    right.setOnTouchListener(
        (v, event) -> {
          if (event.getActionMasked() == MotionEvent.ACTION_DOWN)
            savingByTouch = composing && (!canWrite || target.isEmpty());
          else if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) savingByTouch = false;
          return false;
        });
    middle =
        button(
            this,
            R.drawable.ic_mic,
            DARK,
            WHITE,
            Words.say("Add dictation", "Añadir dictado"),
            v -> {
              if (sending || !ready) return;
              if (composing) speak();
              else if (!undo.isEmpty() && SystemClock.elapsedRealtime() < undoUntil) {
                String copy = undo;
                clearUndo();
                draft.setText(copy);
                draft.setSelection(copy.length());
                showEditor(true);
                saveDraft();
              } else {
                latest();
                manualRead = true;
                fetch();
              }
            });
    // Keep the bottom controls fixed, including when the unread marker comes and goes.
    middle.setVisibility(View.INVISIBLE);
    size(middle, 5, 12);
    size(left, 5, 13);
    size(right, 5, 13);
    style = -1;
    dock = new ImageButton(this, null, 0);
    dock.setScaleType(ImageView.ScaleType.FIT_CENTER);
    dock.setBackgroundColor(0);
    dock.setPadding(10, 10, 10, 10);
    dock.setContentDescription(Words.say("Back to my dot", "Volver a mi dot"));
    dock.setSoundEffectsEnabled(false);
    dock.setHapticFeedbackEnabled(false);
    dock.setOnClickListener(
        v -> {
          if (!sending && !picking && !composing) {
            startActivity(
                new Intent(this, HomeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            finish();
          }
        });
    call =
        button(
            this,
            R.drawable.ic_phone,
            DotStyle.BUTTON,
            WHITE,
            Words.say("Open call", "Abrir llamada"),
            v -> {
              if (!composing && !sending && !picking)
                startActivity(new Intent(this, WatchActivity.class));
            });
    size(call, 11, 16);
    updateLook();
    loading = new ChatHeading.Dots(this);
    solo = text(this, Words.say("Use watch", "Usar Reloj"), 12, WHITE);
    solo.setContentDescription(
        Words.say(
            "Open your separate watch chat without the Mac.",
            "Usar Reloj sin la Mac. Abrir el chat separado."));
    solo.setBackground(surface(this, BUBBLE, 3));
    solo.setPadding(dp(this, 8), 0, dp(this, 8), 0);
    solo.setMaxLines(1);
    autosize(solo, 9, 12);
    solo.setVisibility(View.GONE);
    solo.setOnClickListener(
        v -> {
          if (visible
              && hasWindowFocus()
              && !direct
              && ready
              && macSlow
              && !sending
              && !picking
              && !composing
              && reading == null
              && voiceSheet == null
              && noteSheet == null
              && WatchChannel.installed(this))
            change(MessageAlert.chat(this, MessageAlert.WATCH), NO_INPUT);
        });
    solo.setOnLongClickListener(
        v -> {
          if (!sending && !composing && ready) chooseChannel();
          return true;
        });
    for (View child : new View[] {title, scroll, left, right, middle, dock, call, loading, solo})
      root.addView(child);
    layoutChat(w, getResources().getDisplayMetrics().heightPixels);
    root.addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or_, ob) -> {
          if (r - l != laidWidth || b - t != laidHeight) layoutChat(r - l, b - t);
        });
    setContentView(root);
    if (saved == null) openFromHome();
    root.post(
        () -> {
          if (isDestroyed() || isFinishing() || !root.isAttachedToWindow()) return;
          if (root.isHardwareAccelerated()) {
            root.getViewTreeObserver().registerFrameCommitCallback(initialFrame);
            // Some Watch4 transitions replace the surface before a commit callback.
            main.postDelayed(initialFrame, 950);
          } else root.postOnAnimation(() -> root.post(initialFrame));
        });
    Ui.back(this, this::backFromChat);
    voiceWhenReady = inputMode != NO_INPUT;
    left.setEnabled(false);
    right.setEnabled(false);
    LOCAL.execute(
        () -> {
          String text;
          try {
            text =
                LocalHistory.open(
                    direct ? "standalone.draft" : "draft", prefs.getString("protectedDraft", ""));
            if (text.isEmpty() && prefs.contains("draft")) {
              text = prefs.getString("draft", "");
              store(text, null);
            }
          } catch (Exception ex) {
            text = "";
          }
          String pending = prefs.getString("pending", "");
          int noteMs = direct && !pending.isEmpty() ? prefs.getInt("pendingNoteMs", 0) : 0;
          String savedText = text;
          main.post(
              () -> {
                if (isDestroyed() || isFinishing()) return;
                id = pending;
                pendingNoteMs = noteMs;
                ready = true;
                left.setEnabled(true);
                right.setEnabled(true);
                lastSave = savedText;
                boolean recover = !id.isEmpty();
                if (recover || !savedText.isEmpty()) {
                  ensureEditor();
                  draft.setText(savedText);
                  draft.setSelection(draft.length());
                }
                boolean resumeDraft = inputMode == DICTATE && voiceWhenReady && hasDraft();
                autoVoice = !recover && voiceWhenReady && !resumeDraft;
                voiceWhenReady = false;
                showEditor(
                    (recover && noteMs == 0)
                        || (!recover
                            && !autoVoice
                            && hasDraft()
                            && (resumeDraft || (!openingReply() && !macReply()))));
                if (resumeDraft) notice(Words.say("Draft ready", "Hay un borrador"));
                if (recover) checkReceipt(id);
                else if (autoVoice) {
                  queuedVoice = true;
                  tryVoice();
                  fetch();
                } else {
                  if (!composing) readCache();
                  fetch();
                }
              });
        });
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    if (sending || handoff != null || voiceSheet != null || noteSheet != null) return;
    intent = MessageAlert.destination(this, intent);
    textOnly();
    int mode = request(intent);
    if (desired(intent) != direct) {
      change(intent, mode);
      return;
    }
    setIntent(intent);
    closeReading();
    if (picking) closeChoices();
    updateLook();
    inputMode = mode;
    inputDeadline = SystemClock.elapsedRealtime() + 5200;
    queuedVoice = voiceWhenReady = false;
    if (mode != NO_INPUT) {
      if (!ready) {
        voiceWhenReady = true;
        return;
      }
      if (mode == DICTATE && hasDraft()) {
        showEditor(true);
        notice(Words.say("Draft ready", "Hay un borrador"));
        return;
      }
      autoVoice = true;
      queuedVoice = true;
      root.post(this::tryVoice);
      return;
    }
    openFromHome();
    if (macReply() || openingReply()) {
      if (direct) ReplyWait.cancelNotice(this);
      if (composing) minimize();
    }
    if (ready && !composing) {
      latest();
      manualRead = true;
      fetch();
    }
  }

  @Override
  public void onWindowFocusChanged(boolean focus) {
    super.onWindowFocusChanged(focus);
    if (focus) confirmRows();
    if (!focus) textOnly();
    if (focus && queuedVoice && ready) tryVoice();
    if (!focus && noteSheet != null && visible) {
      endNote();
      autoVoice = false;
      showEditor(false);
      fetch();
    }
    if (!focus && voiceSheet != null && visible) {
      endVoice();
      autoVoice = false;
      showEditor(hasDraft());
    }
  }

  private void tryVoice() {
    if (visible
        && hasWindowFocus()
        && ready
        && queuedVoice
        && !sending
        && voiceSheet == null
        && noteSheet == null) {
      queuedVoice = false;
      int mode = inputMode;
      inputMode = NO_INPUT;
      if (mode == NO_INPUT
          || SystemClock.elapsedRealtime() > inputDeadline
          || getSystemService(android.app.KeyguardManager.class).isDeviceLocked()
          || !getSystemService(PowerManager.class).isInteractive()
          || CallService.view().active()) {
        autoVoice = false;
        readCache();
        fetch();
        return;
      }
      if (mode == NOTE) recordNote();
      else if (mode == DICTATE) speak();
      else microphone(false);
    }
  }

  private void readerAccessibility(boolean allow) {
    int mode =
        allow
            ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS;
    for (View child : new View[] {scroll, draft, middle, left, right, dock, call, solo})
      if (child != null) child.setImportantForAccessibility(mode);
    title.setImportantForAccessibility(allow ? View.IMPORTANT_FOR_ACCESSIBILITY_YES : mode);
  }

  private void expand(Message message) {
    if (reading != null || voiceSheet != null || noteSheet != null) return;
    reading =
        new ReadingSheet(
            this,
            message.text,
            message.me,
            this::closeReading,
            message.me || sending ? null : this::replyFromReader,
            direct
                ? Words.say("Reply by voice note", "Responder con una nota")
                : Words.say("Dictate reply", "Dictar respuesta"));
    readerAccessibility(false);
    root.addView(reading, new FrameLayout.LayoutParams(-1, -1));
    appear(reading);
  }

  private void replyFromReader() {
    if (!visible
        || isFinishing()
        || isDestroyed()
        || !hasWindowFocus()
        || sending
        || getSystemService(android.app.KeyguardManager.class).isDeviceLocked()
        || !getSystemService(PowerManager.class).isInteractive()) return;
    closeReading();
    if (direct) recordNote();
    else if (hasDraft()) {
      showEditor(true);
      notice(Words.say("Draft ready", "Hay un borrador"));
    } else speak();
  }

  private void closeReading() {
    if (reading == null) return;
    reading.stopReading();
    root.removeView(reading);
    reading = null;
    readerAccessibility(true);
    scroll.requestFocus();
    refreshMiddle();
  }

  private void clearUndo() {
    main.removeCallbacks(undoExpiry);
    undo = "";
    refreshMiddle();
  }

  private void refreshMiddle() {
    if (middle == null || root == null) return;
    boolean restore = !undo.isEmpty() && SystemClock.elapsedRealtime() < undoUntil;
    boolean show = !sending && (composing || restore || newest);
    int visibility = show ? View.VISIBLE : View.INVISIBLE;
    if (middle.getVisibility() != visibility) middle.setVisibility(visibility);
    dock.setVisibility(show || composing || sending ? View.INVISIBLE : View.VISIBLE);
    call.setVisibility(composing || sending || picking ? View.INVISIBLE : View.VISIBLE);
    if (laidWidth > 0) placeHeading(laidWidth, laidHeight);
    if (solo != null) {
      boolean offer =
          macSlow
              && ready
              && !composing
              && !sending
              && !picking
              && !direct
              && WatchChannel.installed(this);
      solo.setVisibility(offer ? View.VISIBLE : View.GONE);
      title.setVisibility(offer ? View.INVISIBLE : View.VISIBLE);
    }
    if (!show) return;
    tint(
        middle,
        composing ? R.drawable.ic_mic : restore ? R.drawable.ic_undo : R.drawable.ic_latest,
        !composing && !restore && unreadBelow ? BUBBLE : DARK,
        restore && !composing ? LILAC : WHITE,
        composing
            ? Words.say("Add dictation", "Añadir dictado")
            : restore
                ? Words.say("Undo discard", "Deshacer descarte")
                : unreadBelow
                    ? Words.say("Read new reply", "Leer respuesta nueva")
                    : Words.say("Latest message", "Ir al último mensaje"));
  }

  private void setRecentsScreenshotEnabledCompat() {
    if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false);
  }

  private void showKeys() {
    draft.requestFocus();
    draft.post(
        () ->
            getSystemService(InputMethodManager.class)
                .showSoftInput(draft, InputMethodManager.SHOW_IMPLICIT));
  }

  private void hideKeys() {
    if (draft == null || !draft.isAttachedToWindow()) return;
    getSystemService(InputMethodManager.class).hideSoftInputFromWindow(draft.getWindowToken(), 0);
    draft.clearFocus();
  }

  private boolean store(String text, String pending) {
    // The same short lock guards disconnect. A background draft cannot reappear for a new owner.
    synchronized (direct ? WristLink.class : MacLink.class) {
      if (!currentLink()) return false;
      return storeCurrent(text, pending);
    }
  }

  private boolean storeCurrent(String text, String pending) {
    try {
      SharedPreferences.Editor edit =
          prefs
              .edit()
              .remove("draft")
              .putString(
                  "protectedDraft", LocalHistory.seal(direct ? "standalone.draft" : "draft", text));
      if (pending != null)
        edit.remove("pendingNoteMs")
            .putString("pending", pending)
            .putLong("pendingAt", System.currentTimeMillis());
      return edit.commit();
    } catch (Exception failed) {
      return false;
    }
  }

  private void saveDraft() {
    main.removeCallbacks(persist);
    String value = draft.getText().toString();
    if (!ready || sending || lastSave.equals(value)) return;
    lastSave = value;
    LOCAL.execute(
        () -> {
          if (!store(value, null))
            main.post(
                () -> {
                  lastSave = "";
                  if (!isDestroyed()) notice(Words.say("Couldn’t save", "No se guardó"));
                });
        });
  }

  private void minimize() {
    saveDraft();
    hideKeys();
    showEditor(false);
    readCache();
    fetch();
    if (hasDraft()) {
      String expected = draft.getText().toString();
      LOCAL.execute(
          () ->
              main.post(
                  () -> {
                    if (!isDestroyed() && !composing && !sending && lastSave.equals(expected))
                      notice(Words.say("Draft saved", "Borrador guardado"));
                  }));
    }
  }

  private void updateSubmit() {
    if (!composing || sending) return;
    boolean empty = draft.getText().toString().trim().isEmpty();
    right.setEnabled(!empty);
    right.setAlpha(empty ? .48f : 1f);
    if (canWrite && !target.isEmpty())
      tint(
          right,
          R.drawable.ic_send,
          DotStyle.PALETTE[style],
          DotStyle.actionText(style),
          Words.say("Send to dot", "Enviar a tu dot"));
    else
      tint(
          right,
          R.drawable.ic_save,
          DARK,
          LILAC,
          Words.say("Save draft locally", "Guardar borrador en el reloj"));
  }

  private void showEditor(boolean on) {
    composing = on;
    if (on) {
      ensureEditor();
      loaded();
    }
    if (!on) {
      right.setEnabled(ready && !sending);
      right.setAlpha(sending ? .5f : 1);
    }
    refreshMiddle();
    scroll.setVisibility(on ? View.GONE : View.VISIBLE);
    if (draft != null) draft.setVisibility(on ? View.VISIBLE : View.GONE);
    if (on) {
      tint(left, R.drawable.ic_close, DARK, WHITE, Words.say("Discard", "Descartar"));
      updateSubmit();
      title.setText(composerTitle());
    } else {
      boolean hasDraft = hasDraft();
      tint(
          left,
          hasDraft ? R.drawable.ic_edit : R.drawable.ic_keyboard,
          hasDraft ? DotStyle.PALETTE[style] : DARK,
          hasDraft ? DotStyle.actionText(style) : WHITE,
          hasDraft
              ? Words.say("Continue draft", "Continuar borrador")
              : Words.say("Type", "Escribir"));
      tint(
          right,
          R.drawable.ic_mic,
          DARK,
          WHITE,
          noteFirst()
              ? Words.say("Record a voice note", "Grabar nota de voz")
              : Words.say("Dictate", "Dictar"));
      right.setLongClickable(WatchChannel.installed(this));
      right.setTooltipText(null);
      title.setText(routeTitle());
      scroll.requestFocus();
    }
  }

  private String language() {
    return getSharedPreferences(STORE, MODE_PRIVATE).getString("voiceLanguage", "auto");
  }

  private boolean noteFirst() {
    return direct && getSharedPreferences(STORE, MODE_PRIVATE).getBoolean("voiceNoteFirst", true);
  }

  private void microphone(boolean alternate) {
    if (direct && WristLink.speechEnabled(this) && (noteFirst() != alternate)) recordNote();
    else speak();
  }

  private void recordNote() {
    if (!WristLink.speechEnabled(this)) {
      speak();
      return;
    }
    if (!direct
        || sending
        || !ready
        || voiceSheet != null
        || noteSheet != null
        || !visible
        || reading != null
        || picking
        || !hasWindowFocus()) return;
    if (CallService.view().active()) {
      notice(Words.say("Call in progress", "Llamada activa"));
      return;
    }
    if (composing) saveDraft();
    hideKeys();
    loaded();
    clearUndo();
    NoteSheet overlay =
        new NoteSheet(
            this,
            new NoteSheet.Feedback() {
              public void cancel() {
                boolean close = autoVoice && !hasDraft();
                endNote();
                autoVoice = false;
                if (close) finish();
                else {
                  showEditor(false);
                  readCache();
                  fetch();
                  notice(Words.say("Recording discarded", "Audio descartado"));
                }
              }

              public void retry() {
                endNote();
                root.post(ChatActivity.this::recordNote);
              }

              public boolean ready() {
                return canWrite && "standalone".equals(target) && visible && !sending;
              }

              public void reconnect() {
                directActiveUntil = 0;
                fetch();
              }

              public void send(byte[] wav, int ms, boolean hear) {
                endNote();
                autoVoice = false;
                sendNote(wav, ms, hear);
              }
            });
    noteSheet = overlay;
    readerAccessibility(false);
    root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
    overlay.post(
        () -> {
          if (noteSheet == overlay && visible) overlay.start();
        });
    if (!canWrite) fetch();
  }

  private void endNote() {
    NoteSheet previous = noteSheet;
    noteSheet = null;
    if (previous != null) {
      previous.release();
      root.removeView(previous);
      readerAccessibility(true);
    }
  }

  private void sendNote(byte[] wav, int ms, boolean hear) {
    if (!direct || sending || !visible || !hasWindowFocus() || CallService.view().active()) {
      Arrays.fill(wav, (byte) 0);
      showEditor(false);
      notice(Words.say("Not sent", "No enviado"));
      return;
    }
    main.removeCallbacks(persist);
    final String selected = language();
    final String lang = "en-US".equals(selected) ? "en" : "es-CO".equals(selected) ? "es" : "auto";
    String key = UUID.randomUUID().toString();
    id = key;
    pendingNoteMs = ms;
    showEditor(false);
    busy(true);
    title.setText(Words.say("Sending…", "Enviando…"));
    if (hear) {
      waiting = new SpokenReply(this, key, this::textOnly);
      readerAccessibility(false);
      root.addView(waiting, new FrameLayout.LayoutParams(-1, -1));
      appear(waiting);
    }
    ReplyWait.begin(this, key);
    Context c = getApplicationContext();
    LOCAL.execute(
        () -> {
          // Save only the lookup ID and duration. Never replace an existing text draft.
          boolean staged;
          synchronized (WristLink.class) {
            staged = currentLink() && ThreadBook.stageNote(c, key, ms);
          }
          if (!staged) {
            Arrays.fill(wav, (byte) 0);
            ReplyWait.discard(key);
            main.post(() -> directComplete("blocked"));
            return;
          }
          DIRECT.execute(
              () -> {
                JSONObject receipt = new JSONObject();
                try {
                  receipt = WatchChannel.voice(c, linkGeneration, key, wav, lang, "");
                } catch (Exception uncertain) {
                  if (currentLink())
                    try {
                      receipt = WatchChannel.read(c, key);
                    } catch (Exception offline) {
                    }
                } finally {
                  Arrays.fill(wav, (byte) 0);
                }
                finishReceipt(c, key, VoiceClip.label(ms), receipt);
              });
        });
  }

  private void speak() {
    if (sending
        || !ready
        || voiceSheet != null
        || noteSheet != null
        || !visible
        || picking
        || !hasWindowFocus()) return;
    if (CallService.view().active()) {
      notice(Words.say("Call in progress", "Llamada activa"));
      return;
    }
    if (!QuietAudio.dictation(getSystemService(android.media.AudioManager.class))) {
      showEditor(true);
      notice(Words.say("Audio busy", "Audio ocupado"));
      return;
    }
    hideKeys();
    clearUndo();
    if (!VoiceSheet.available(this)) {
      systemInput();
      return;
    }
    loaded();
    VoiceSheet overlay =
        new VoiceSheet(
            this,
            new VoiceSheet.Feedback() {
              public void transcript(String value) {
                endVoice();
                acceptWords(value);
              }

              public void cancelled() {
                endVoice();
                cancelWords();
              }

              public void keyboard() {
                endVoice();
                autoVoice = false;
                showEditor(true);
                showKeys();
              }

              public void systemInput() {
                endVoice();
                ChatActivity.this.systemInput();
              }

              public void retry() {
                endVoice();
                root.post(ChatActivity.this::speak);
              }
            });
    voiceSheet = overlay;
    readerAccessibility(false);
    root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
    overlay.post(
        () -> {
          if (voiceSheet == overlay && visible) overlay.start(language());
        });
  }

  private void endVoice() {
    VoiceSheet previous = voiceSheet;
    voiceSheet = null;
    if (previous != null) {
      previous.release();
      root.removeView(previous);
      readerAccessibility(true);
    }
  }

  private void acceptWords(String text) {
    if (sending || !ready || text.isEmpty()) return;
    ensureEditor();
    String old = draft.getText().toString().trim();
    draft.setText((old.isEmpty() ? "" : old + " ") + text);
    draft.setSelection(draft.length());
    autoVoice = false;
    showEditor(true);
    saveDraft();
    appear(draft);
    fetch();
  }

  private void cancelWords() {
    boolean close = autoVoice && !hasDraft();
    autoVoice = false;
    if (close) finish();
    else if (hasDraft()) showEditor(true);
    else {
      showEditor(false);
      readCache();
      fetch();
      notice(Words.say("Canceled", "Cancelado"));
    }
  }

  private void systemInput() {
    if (!visible || sending || CallService.view().active()) return;
    Intent i = VoiceSheet.input(language()).setPackage("com.google.android.tts");
    try {
      startActivityForResult(i, SPEECH);
    } catch (ActivityNotFoundException | SecurityException ex) {
      try {
        startActivityForResult(i.setPackage(null), SPEECH);
      } catch (Exception ignored) {
        autoVoice = false;
        showEditor(true);
        showKeys();
        notice(Words.say("Use the keyboard", "Usa el teclado"));
      }
    }
  }

  @Override
  public void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request != SPEECH) return;
    ArrayList<String> words =
        result == RESULT_OK && data != null
            ? data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            : null;
    if (words != null && !words.isEmpty() && words.get(0) != null && !words.get(0).trim().isEmpty())
      acceptWords(words.get(0).trim());
    else cancelWords();
  }

  private void notice(String value) {
    note = value;
    noteUntil = SystemClock.elapsedRealtime() + 2600;
    title.setText(value);
    main.removeCallbacks(statusExpiry);
    main.postDelayed(statusExpiry, 2650);
  }

  private void readCache() {
    LOCAL.execute(
        () -> {
          JSONArray saved = direct ? ThreadBook.display(this) : LocalHistory.read(this);
          if (saved != null && saved.length() > 0)
            main.post(
                () -> {
                  if (!isDestroyed() && !hasHistory && !composing && !sending) {
                    showRows(saved);
                    if (!canWrite)
                      title.setText(
                          direct
                              ? Words.say("Watch · offline", "Reloj · local") + down
                              : Words.say("Saved", "Guardado")
                                  + (WatchChannel.installed(this) ? down : ""));
                    if (!direct) {
                      unseenWindow = saved;
                      confirmRows();
                    }
                  }
                });
        });
  }

  @Override
  public void onResume() {
    super.onResume();
    if (!currentLink()) {
      finish();
      return;
    }
    if (sessionRevision != Profile.revision()) {
      if ((direct && !WatchChannel.installed(this)) || (!direct && !MacLink.paired(this))) {
        finish();
        return;
      }
      recreate();
      return;
    }
    visible = true;
    manualRead = true;
    updateLook();
    if (ready && queuedVoice) root.post(this::tryVoice);
    refreshMiddle();
    MacInbox.ensure(this);
    if (direct) {
      ReplyWait.foreground(this, true);
    } else MessageAlert.watchChat(this, true);
    main.post(refresh);
  }

  boolean showingReply(String text) {
    if (!visible
        || !ready
        || direct
        || isDestroyed()
        || isFinishing()
        || !hasWindowFocus()
        || sending
        || composing
        || picking
        || voiceSheet != null
        || noteSheet != null
        || reading != null
        || !hasHistory
        || !getSystemService(PowerManager.class).isInteractive()) return false;
    for (int i = scroll.getFirstVisiblePosition();
        i <= scroll.getLastVisiblePosition() && i < rows.getCount();
        i++) if (i >= 0 && !rows.getItem(i).me && text.equals(rows.getItem(i).text)) return true;
    return false;
  }

  boolean onWristAnswer(JSONArray data) {
    if (!visible
        || !direct
        || !ready
        || isDestroyed()
        || isFinishing()
        || !hasWindowFocus()
        || sending
        || composing
        || picking
        || voiceSheet != null
        || noteSheet != null
        || reading != null
        || data.length() == 0
        || !getSystemService(PowerManager.class).isInteractive()) return false;
    if (waiting != null && waiting.match(data).isEmpty()) return false;
    answerVersion++;
    lastHeading = routeTitle();
    incoming(data);
    return true;
  }

  private void incoming(JSONArray data) {
    boolean above = hasHistory && scroll.canScrollVertically(1);
    showRows(data);
    if (above) {
      unreadBelow = true;
      refreshMiddle();
    } else
      scroll.post(
          () -> {
            if (visible && !composing && scroll.getChildCount() > 0) {
              View last = scroll.getChildAt(scroll.getChildCount() - 1);
              if (last.getTag() instanceof Message && !((Message) last.getTag()).me) appear(last);
            }
          });
    notice(Words.say("Your dot replied", "Tu dot respondió"));
  }

  @Override
  public void onDestroy() {
    main.removeCallbacksAndMessages(null);
    endNote();
    endVoice();
    super.onDestroy();
  }

  @Override
  public void onPause() {
    visible = false;
    queuedVoice = voiceWhenReady = false;
    textOnly();
    if (noteSheet != null) {
      endNote();
      autoVoice = false;
      showEditor(false);
    }
    if (voiceSheet != null) {
      endVoice();
      autoVoice = false;
      showEditor(hasDraft());
    }
    if (!direct) {
      stopMacRead();
      MessageAlert.watchChat(this, false);
    }
    if (direct) {
      ReplyWait.foreground(this, false);
      if (canWrite)
        directActiveUntil = Math.min(directActiveUntil, SystemClock.elapsedRealtime() + 12000);
    }
    main.removeCallbacks(refresh);
    if (composing && !sending) saveDraft();
    if (reading != null) reading.stopReading();
    super.onPause();
  }

  private void fetch() {
    main.removeCallbacks(refresh);
    if (!visible || !ready || !firstFrame || refreshing || sending || picking) return;
    if (direct) {
      fetchDirect();
      return;
    }
    refreshing = true;
    String previous = version;
    if (!canWrite && !macSlow) main.postDelayed(offerSolo, 1350);
    long ticket = LocalHistory.ticket();
    final int generation = ++macGeneration;
    macRead =
        MAC.submit(
            () -> {
              JSONObject data = null;
              try (Gateway g = new Gateway(this, null)) {
                if (Thread.currentThread().isInterrupted()) return;
                data = g.history(previous);
                if (!Thread.currentThread().isInterrupted()
                    && "ok".equals(data.optString("state"))
                    && data.has("rows")) {
                  JSONArray messages = data.getJSONArray("rows");
                  if (messages.length() > 0) LocalHistory.save(this, messages, ticket);
                }
              } catch (Exception ignored) {
              }
              JSONObject result = data;
              main.post(
                  () -> {
                    if (generation != macGeneration) return;
                    macRead = null;
                    refreshing = false;
                    main.removeCallbacks(offerSolo);
                    if (isDestroyed() || !visible) return;
                    boolean online = result != null && "ok".equals(result.optString("state"));
                    macSlow = !online;
                    refreshMiddle();
                    target = online ? result.optString("target") : "";
                    boolean next = online && result.optBoolean("writable") && !target.isEmpty();
                    if (canWrite != next) {
                      canWrite = next;
                      updateSubmit();
                    }
                    if (!sending) {
                      boolean recent = SystemClock.elapsedRealtime() < noteUntil;
                      if (online && !composing && result.has("rows")) {
                        boolean userReading =
                            reading != null
                                || picking
                                || voiceSheet != null
                                || noteSheet != null
                                || (hasHistory && scroll.canScrollVertically(1));
                        showRows(result.optJSONArray("rows"));
                        if (!userReading
                            && hasWindowFocus()
                            && getSystemService(PowerManager.class).isInteractive())
                          MessageAlert.viewed(this, result.optJSONArray("rows"));
                        version = result.optString("version", "");
                        idlePolls = 0;
                      } else if (online) idlePolls++;
                      if (!online && !hasHistory && !composing && rows.getCount() == 0)
                        rows.placeholder(
                            WatchChannel.installed(this)
                                ? Words.say(
                                    "Mac offline. Switch to Watch to keep chatting.",
                                    "Sin conexión con la Mac. Puedes seguir en Reloj.")
                                : Words.say(
                                    "Offline. You can save a draft.",
                                    "Sin conexión. Puedes guardar un borrador."));
                      title.setText(
                          recent
                              ? note
                              : composing
                                  ? composerTitle()
                                  : online
                                      ? routeTitle()
                                      : (Words.say("Offline", "Sin conexión")
                                          + (WatchChannel.installed(this) ? down : "")));
                    }
                    long delay =
                        !online || composing
                            ? 13000
                            : SystemClock.elapsedRealtime() < fastUntil
                                ? 1800
                                : idlePolls < 3 ? 4300 : idlePolls < 8 ? 8000 : 15000;
                    if (visible && !sending) main.postDelayed(refresh, delay);
                  });
            });
  }

  private String routeTitle() {
    return direct ? Profile.name() + " · " + Words.say("Watch", "Reloj") + down : "ChatGPT" + down;
  }

  private String composerTitle() {
    return !canWrite
        ? Words.say("Local draft", "Borrador local")
        : direct
            ? Words.say("Send · Watch", "Enviar · Reloj")
            : WatchChannel.installed(this)
                ? Words.say("To ChatGPT", "A ChatGPT")
                : Words.say("To my dot", "Para mi dot");
  }

  private void choice(
      String name,
      String detail,
      int icon,
      float cy,
      boolean selected,
      View.OnClickListener click) {
    LinearLayout row = new LinearLayout(this);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(dp(this, 11), 0, dp(this, 10), 0);
    row.setSoundEffectsEnabled(false);
    row.setOnClickListener(click);
    row.setSelected(selected);
    row.setBackground(surface(this, selected ? BUBBLE : DARK, 0));
    row.setContentDescription(
        name + ", " + detail + (selected ? Words.say(", selected", ", seleccionado") : ""));
    ImageView glyph = new ImageView(this);
    glyph.setImageResource(icon);
    glyph.setColorFilter(WHITE);
    row.addView(glyph, new LinearLayout.LayoutParams(dp(this, 18), dp(this, 18)));
    LinearLayout words = new LinearLayout(this);
    words.setOrientation(LinearLayout.VERTICAL);
    words.setGravity(Gravity.CENTER_VERTICAL);
    words.setPadding(dp(this, 6), dp(this, 3), 0, dp(this, 3));
    TextView option = text(this, name, 14, WHITE);
    option.setMaxLines(1);
    autosize(option, 11, 14);
    option.setGravity(Gravity.START | Gravity.BOTTOM);
    TextView sub = text(this, detail, 11, selected ? 0xffe4f2ff : 0xffc8cbd2);
    sub.setMaxLines(1);
    autosize(sub, 9, 11);
    sub.setGravity(Gravity.START | Gravity.TOP);
    words.addView(option, new LinearLayout.LayoutParams(-1, 0, 1.16f));
    words.addView(sub, new LinearLayout.LayoutParams(-1, 0, 1f));
    words.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    row.addView(words, new LinearLayout.LayoutParams(0, -1, 1));
    ImageView check = new ImageView(this);
    check.setImageResource(R.drawable.ic_check);
    check.setColorFilter(WHITE);
    check.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
    row.addView(check, new LinearLayout.LayoutParams(dp(this, 14), dp(this, 14)));
    for (View part : new View[] {option, glyph, check})
      part.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    choices.addView(row);
    position(row, root.getWidth(), root.getHeight(), .5f, cy, .776f, .236f);
  }

  private void closeChoices() {
    picking = false;
    readerAccessibility(true);
    root.removeView(choices);
    choices = null;
    scroll.requestFocus();
    refreshMiddle();
  }

  private void pick(boolean route) {
    if ((route && !WatchChannel.installed(this)) || (!route && !MacLink.paired(this))) {
      closeChoices();
      startActivity(
          new Intent(this, ConnectActivity.class).putExtra("route", route ? "watch" : "mac"));
      return;
    }
    if (!picking || sending || composing) return;
    closeChoices();
    WatchChannel.select(this, route);
    if (direct == route) {
      directActiveUntil = 0;
      manualRead = true;
      fetch();
      return;
    }
    change(new Intent(this, ChatActivity.class), NO_INPUT);
  }

  private void chooseChannel() {
    if (!ready || sending || picking || composing) return;
    picking = true;
    readerAccessibility(false);
    main.removeCallbacks(refresh);
    choices = new FrameLayout(this);
    choices.setBackgroundColor(BG);
    choices.setClickable(true);
    TextView heading = text(this, Words.say("Open chat", "Abrir chat"), 14, WHITE);
    choices.addView(heading);
    position(heading, w, root.getHeight(), .50f, .142f, .60f, .155f);
    choice(
        Words.say("Watch", "Reloj"),
        WatchChannel.installed(this)
            ? Words.say("No Mac", "Sin la Mac")
            : Words.say("Connect", "Conectar"),
        R.drawable.ic_watch,
        .356f,
        direct,
        v -> pick(true));
    choice(
        "ChatGPT",
        MacLink.paired(this)
            ? Words.say("Via Mac", "Con la Mac")
            : Words.say("Pair Mac", "Vincular Mac"),
        R.drawable.ic_laptop,
        .614f,
        !direct,
        v -> pick(false));
    TextView foot = text(this, Words.say("Separate chats", "Chats separados"), 10, SOFT);
    choices.addView(foot);
    position(foot, w, root.getHeight(), .5f, .809f, .69f, .13f);
    foot.setMaxLines(2);
    autosize(foot, 8, 11);
    root.addView(choices, new FrameLayout.LayoutParams(-1, -1));
    appear(choices);
  }

  private void fetchDirect() {
    refreshing = true;
    boolean check = SystemClock.elapsedRealtime() >= directActiveUntil;
    int index = pendingIndex++, observed = answerVersion;
    boolean explicit = manualRead;
    manualRead = false;
    boolean freshRows = hasHistory && !composing && !explicit && !check;
    Context c = getApplicationContext();
    transport()
        .execute(
            () -> {
              String status = "ready";
              long age = -1;
              boolean ok = true, answered = false, unchanged = false;
              try {
                List<String> pending = ThreadBook.pending(c);
                if (check) status = WatchChannel.status(c);
                if (!pending.isEmpty()) {
                  String key = pending.get(Math.floorMod(index, pending.size()));
                  age = ThreadBook.age(c, key);
                  if (ReplyWait.owns(key)) {
                    // The foreground service delivers new rows to onWristAnswer.
                    unchanged = freshRows && age < 90000;
                  } else if (age < 90000 || explicit) {
                    JSONObject data = WatchChannel.read(c, key);
                    if ("unauthorized".equals(data.optString("state"))) status = "unauthorized";
                    answered = ThreadBook.apply(c, key, data);
                    if (answered) age = pending.size() > 1 ? 1 : -1;
                  }
                }
              } catch (Exception noNetwork) {
                ok = false;
              }
              boolean reuse = unchanged;
              JSONArray saved = reuse ? null : ThreadBook.display(c);
              String finalState = status;
              boolean online = ok, received = answered;
              long waitAge = age;
              main.post(
                  () -> {
                    refreshing = false;
                    if (isDestroyed() || !visible || !ready || sending || picking) return;
                    if (observed != answerVersion) {
                      main.postDelayed(refresh, 1450);
                      return;
                    }
                    if (online && check && "ready".equals(finalState))
                      directActiveUntil = SystemClock.elapsedRealtime() + 45000;
                    if (!online || !"ready".equals(finalState)) directActiveUntil = 0;
                    canWrite = online && "ready".equals(finalState) && (saved != null || reuse);
                    target = canWrite ? "standalone" : "";
                    if (noteSheet != null) noteSheet.updateAction();
                    updateSubmit();
                    boolean recent = SystemClock.elapsedRealtime() < noteUntil;
                    if (!composing) {
                      if (saved != null && saved.length() > 0) {
                        if (received) incoming(saved);
                        else showRows(saved);
                      } else if (!hasHistory)
                        rows.placeholder(
                            !online
                                ? Words.say(
                                    "Offline. You can write a draft.",
                                    "Sin conexión. Puedes escribir un borrador.")
                                : "unlinked".equals(finalState)
                                    ? Words.say(
                                        "Open your private Site. Send its setup message to your"
                                            + " dot.",
                                        "Abre tu sitio privado y envía el mensaje de conexión a tu"
                                            + " dot.")
                                    : !canWrite
                                        ? Words.say(
                                            "Check the watch link.", "Revisa el enlace del reloj.")
                                        : Words.say(
                                            "Type or dictate a message. This chat works without a"
                                                + " Mac.",
                                            "Escribe o dicta un mensaje. Este chat usa internet sin"
                                                + " el Mac."));
                    }
                    String heading =
                        !online
                            ? Words.say("Offline", "Sin conexión") + down
                            : !canWrite
                                ? Words.say("Check link", "Revisar enlace") + down
                                : waitAge >= 90000
                                    ? Words.say("Refresh", "Actualizar") + down
                                    : waitAge >= 0
                                        ? Words.say("Waiting", "Esperando") + down
                                        : routeTitle();
                    lastHeading = received ? routeTitle() : heading;
                    if (!received || composing)
                      title.setText(recent ? note : composing ? composerTitle() : heading);
                    long delay =
                        !online
                            ? 12000
                            : waitAge >= 0 && waitAge < 90000
                                ? WristReceipt.retryAfter(waitAge)
                                : canWrite ? 46000 : 12000;
                    main.postDelayed(refresh, delay);
                  });
            });
  }

  private void directReceipt(String key, String value, boolean submit) {
    Context c = getApplicationContext();
    JSONObject receipt = new JSONObject();
    try {
      if (currentLink())
        receipt =
            submit ? WatchChannel.send(c, linkGeneration, key, value) : WatchChannel.read(c, key);
    } catch (Exception lost) {
      /* Receipt lookup is safe. Sending a second time is not. */
    }
    finishReceipt(c, key, value, receipt);
  }

  private void finishReceipt(Context c, String key, String value, JSONObject receipt) {
    String result = ThreadBook.finish(c, key, value, receipt);
    if (WristReceipt.knownFailure(result)
        || "storage".equals(result)
        || "answered".equals(receipt.optString("state"))) ReplyWait.discard(key);
    main.post(() -> directComplete(result));
  }

  private void directComplete(String state) {
    if (isDestroyed() || isFinishing()) return;
    boolean confirmed = "sent".equals(state);
    if (waiting != null) {
      if (confirmed) waiting.sent();
      else textOnly();
    }
    boolean kept = confirmed || "unconfirmed".equals(state);
    if ("storage".equals(state) || "stale".equals(state)) {
      notice(Words.say("Reopen chat", "Reabre el chat"));
      main.postDelayed(this::finish, 3100);
      return;
    }
    boolean audio = pendingNoteMs > 0;
    pendingNoteMs = 0;
    if (kept) {
      if (!audio) {
        draft.setText("");
        lastSave = "";
      }
      hasHistory = false;
    } else {
      canWrite = false;
      target = "";
    }
    lastHeading = confirmed ? Words.say("Waiting", "Esperando") + down : routeTitle();
    id = "";
    directActiveUntil = confirmed ? SystemClock.elapsedRealtime() + 45000 : 0;
    busy(false);
    showEditor(!kept && !audio);
    if (kept) {
      readCache();
      latest();
    }
    notice(
        confirmed
            ? Words.say("Sent", "Enviado")
            : "unconfirmed".equals(state)
                ? Words.say("Unconfirmed", "Sin confirmar")
                : "unlinked".equals(state)
                    ? Words.say("Connect your dot", "Vincula tu dot")
                    : "busy".equals(state)
                        ? Words.say("Try again soon", "Espera un poco")
                        : Words.say("Not sent", "No enviado"));
    fetch();
  }

  private int laidWidth, laidHeight;

  private void placeHeading(int x, int y) {
    boolean phone = !composing && !sending;
    title.besidePhone(phone);
    position(title, x, y, phone ? .444f : .50f, .136f, phone ? .406f : .57f, .206f);
  }

  private void layoutChat(int x, int y) {
    laidWidth = x;
    laidHeight = y;
    placeHeading(x, y);
    position(scroll, x, y, .5f, .444f, .807f, .468f);
    if (loading != null) position(loading, x, y, .5f, .42f, .138f, .087f);
    position(dock, x, y, .5f, .813f, .24f, .24f);
    position(call, x, y, .763f, .161f, .230f, .230f);
    position(solo, x, y, .444f, .142f, .407f, .193f);
    if (draft != null) position(draft, x, y, .5f, .408f, .755f, .409f);
    position(left, x, y, .249f, .782f, .242f, .242f);
    position(middle, x, y, .50f, .813f, .242f, .242f);
    position(right, x, y, .751f, .782f, .242f, .242f);
  }

  // Only lay out bubbles currently in the viewport. Measuring 20 long text
  // blocks at once can occupy the Watch4 UI thread for several hundred ms.
  private static final class Message {
    final boolean me;
    final String text;

    Message(boolean me, String text) {
      this.me = me;
      this.text = text;
    }

    boolean same(Message other) {
      return other != null && me == other.me && text.equals(other.text);
    }
  }

  private final class Bubbles extends BaseAdapter {
    private final ArrayList<Message> messages = new ArrayList<>();

    public int getCount() {
      return messages.size();
    }

    public Message getItem(int pos) {
      return messages.get(pos);
    }

    public long getItemId(int pos) {
      return pos;
    }

    public int getViewTypeCount() {
      return 2;
    }

    public int getItemViewType(int pos) {
      return getItem(pos).me ? 1 : 0;
    }

    public boolean areAllItemsEnabled() {
      return true;
    }

    public boolean isEnabled(int pos) {
      return true;
    }

    public View getView(int pos, View recycled, ViewGroup parent) {
      Message msg = getItem(pos);
      FrameLayout holder = (FrameLayout) recycled;
      TextView line;
      if (holder == null) {
        holder = new FrameLayout(ChatActivity.this);
        holder.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
        holder.setSoundEffectsEnabled(false);
        line = text(ChatActivity.this, "", 13, WHITE);
        line.setGravity(Gravity.START);
        line.setLineSpacing(dp(ChatActivity.this, 1), 1f);
        float r = dp(ChatActivity.this, 14), small = dp(ChatActivity.this, 9);
        android.graphics.drawable.GradientDrawable bubble =
            pill(msg.me ? DotStyle.bubble(style) : 0xff303033, r);
        bubble.setCornerRadii(
            msg.me
                ? new float[] {r, r, r, r, small, small, r, r}
                : new float[] {r, r, r, r, r, r, small, small});
        line.setBackground(bubble);
        line.setTypeface(
            android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL));
        line.setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE);
        line.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        int h = dp(ChatActivity.this, 9), v = dp(ChatActivity.this, 5);
        line.setPadding(h, v, h, v);
        line.setMaxWidth(Math.round(w * .743f));
        holder.addView(
            line, new FrameLayout.LayoutParams(-2, -2, msg.me ? Gravity.END : Gravity.START));
      } else line = (TextView) holder.getChildAt(0);
      if (msg.me) {
        ((android.graphics.drawable.GradientDrawable) line.getBackground())
            .setColor(DotStyle.bubble(style));
        line.setTextColor(DotStyle.actionText(style));
      }
      if (!msg.same((Message) holder.getTag())) {
        if (recycled != null) {
          holder.animate().cancel();
          holder.setAlpha(1f);
          holder.setTranslationY(0);
        }
        line.setText(msg.text);
        line.setContentDescription(
            (msg.me ? Words.say("You. ", "Tú. ") : Words.say("Your dot. ", "Tu dot. ")) + msg.text);
        holder.setTag(msg);
      }
      return holder;
    }

    void placeholder(String text) {
      loaded();
      messages.clear();
      messages.add(new Message(false, text));
      notifyDataSetChanged();
    }
  }

  private void latest() {
    if (rows.getCount() > 0) scroll.setSelectionFromTop(rows.getCount() - 1, 0);
  }

  private void showRows(JSONArray list) {
    if (list == null) return;
    if (waiting != null) hearAnswer(list);
    loaded();
    ArrayList<Message> next = new ArrayList<>(20);
    for (int i = Math.max(0, list.length() - 20); i < list.length(); i++) {
      JSONObject row = list.optJSONObject(i);
      if (row != null) next.add(new Message(row.optBoolean("me"), row.optString("text")));
    }
    if (next.isEmpty())
      next.add(
          new Message(
              false,
              Words.say(
                  "Type or dictate your first message.", "Escribe o dicta tu primer mensaje.")));
    boolean same = hasHistory && next.size() == rows.getCount();
    for (int i = 0; same && i < next.size(); i++) same = next.get(i).same(rows.getItem(i));
    if (same) return;
    int first = scroll.getFirstVisiblePosition();
    View child = scroll.getChildAt(0);
    boolean follow = !hasHistory || child == null || !scroll.canScrollVertically(1);
    int offset = child == null ? 0 : child.getTop() - scroll.getPaddingTop();
    Message anchor = child == null ? null : (Message) child.getTag();
    hasHistory = true;
    rows.messages.clear();
    rows.messages.addAll(next);
    rows.notifyDataSetChanged();
    if (follow) {
      latest();
      return;
    }
    int closest = Math.min(Math.max(0, first), next.size() - 1);
    int distance = Integer.MAX_VALUE;
    for (int i = 0; i < next.size(); i++) {
      if (next.get(i).same(anchor) && Math.abs(first - i) < distance) {
        closest = i;
        distance = Math.abs(first - i);
      }
    }
    scroll.setSelectionFromTop(closest, offset);
  }

  private void busy(boolean on) {
    sending = on;
    refreshMiddle();
    left.setEnabled(!on);
    right.setEnabled(!on);
    if (draft != null) draft.setEnabled(!on);
    right.setAlpha(on ? .4f : 1f);
    left.setAlpha(on ? .4f : 1f);
  }

  private void send() {
    if (sending || !currentLink()) return;
    hideKeys();
    String text = draft.getText().toString().trim();
    if (text.isEmpty()) {
      notice(Words.say("Write a message", "Escribe algo"));
      return;
    }
    if (text.getBytes(StandardCharsets.UTF_8).length > 1800) {
      notice(Words.say("Shorten the text", "Acorta el texto"));
      return;
    }
    if (target.isEmpty()) {
      saveDraft();
      notice(Words.say("Local draft", "Borrador local"));
      fetch();
      return;
    }
    if (!canWrite) {
      saveDraft();
      notice(
          direct
              ? Words.say("Check the link", "Revisa el enlace")
              : Words.say("Check the Mac", "Revisa el Mac"));
      fetch();
      return;
    }
    main.removeCallbacks(persist);
    id = UUID.randomUUID().toString();
    String key = id, dest = target;
    clearUndo();
    busy(true);
    title.setText(Words.say("Sending…", "Enviando…"));
    if (direct) ReplyWait.begin(this, key);
    LOCAL.execute(
        () -> {
          if (!store(text, key)) {
            if (direct) ReplyWait.discard(key);
            main.post(
                () -> {
                  if (direct) directComplete("blocked");
                  else complete("blocked");
                });
            return;
          }
          transport().execute(() -> sendSaved(text, key, dest));
        });
  }

  private void sendSaved(String text, String key, String dest) {
    if (direct) {
      directReceipt(key, text, true);
      return;
    }
    String state = "unknown";
    try (Gateway g = new Gateway(this, null, null, MacLink.session(this, linkGeneration))) {
      state = g.send(text, key, dest);
    } catch (Exception ignored) {
    }
    String answer = state;
    main.post(
        () -> {
          if ("sending".equals(answer) || "unknown".equals(answer)) checkReceipt(key);
          else complete(answer);
        });
  }

  private void checkReceipt(String key) {
    busy(true);
    title.setText(Words.say("Confirming…", "Confirmando…"));
    if (direct) {
      String value =
          pendingNoteMs > 0 ? VoiceClip.label(pendingNoteMs) : draft.getText().toString();
      transport().execute(() -> directReceipt(key, value, false));
      return;
    }
    transport()
        .execute(
            () -> {
              String state = "unknown";
              long until = SystemClock.elapsedRealtime() + 15500;
              try (Gateway g =
                  new Gateway(this, null, null, MacLink.session(this, linkGeneration))) {
                do {
                  SystemClock.sleep(480);
                  state = g.receipt(key);
                } while ("sending".equals(state) && SystemClock.elapsedRealtime() < until);
              } catch (Exception ignored) {
              }
              String answer = state;
              main.post(() -> complete(answer));
            });
  }

  private void complete(String state) {
    if (isDestroyed()) return;
    boolean confirmed = "sent".equals(state);
    boolean blocked = "blocked".equals(state) || "changed".equals(state);
    if (confirmed) {
      draft.setText("");
    }
    if (blocked) canWrite = false;
    id = "";
    lastSave = draft.getText().toString();
    SharedPreferences.Editor edit =
        prefs.edit().remove("pending").remove("pendingAt").remove("draft");
    if (confirmed) edit.remove("protectedDraft");
    edit.apply();
    busy(false);
    showEditor(blocked);
    if (confirmed) {
      fastUntil = SystemClock.elapsedRealtime() + 30000;
      version = "";
    }
    notice(
        confirmed
            ? Words.say("Sent", "Enviado")
            : blocked
                ? Words.say("Check Chrome", "Revisa Chrome")
                : Words.say("Unconfirmed", "Sin confirmar"));
    if (!blocked) {
      latest();
      readCache();
    }
    fetch();
  }

  // Only used below API 33. Ui.back handles predictive gestures.
  @android.annotation.SuppressLint("GestureBackNavigation")
  @Override
  public void onBackPressed() {
    backFromChat();
  }

  private void backFromChat() {
    if (waiting != null) {
      textOnly();
      return;
    }
    if (noteSheet != null) {
      noteSheet.dismiss();
      return;
    }
    if (voiceSheet != null) {
      voiceSheet.dismiss();
      return;
    }
    if (reading != null) {
      closeReading();
      return;
    }
    if (picking) {
      // Back dismisses the overlay. Keep the reading position, including the unread marker.
      closeChoices();
      fetch();
      return;
    }
    if (composing && !sending) minimize();
    else finish();
  }
}
