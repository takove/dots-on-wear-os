package dev.takove.wristdots;

import static dev.takove.wristdots.Ui.*;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;

public class WatchActivity extends Activity {
  private final Handler main = new Handler(Looper.getMainLooper());
  private TextView title, status;
  private ImageButton action, chat, mute, speaker, note;
  private boolean backup;
  private VolumePanel volume;
  private long lastWheel;
  private TextClock time;
  private boolean guarded;
  private int pressedId;
  private Preflight.Offer pressedOffer;
  private View diagnostics;
  private PetScene scene;
  private boolean visible, checking, wasActive, needsPermissionSettings;
  private long nextCheck, finishedAt;
  private Preflight.Offer offer, awaitingPermission;
  private String diagnostic = Preflight.Link.CHECKING.summary;
  private Thread probe;
  private int generation;
  private String lastButton = "";
  private long lastSecond = -1;
  private boolean busyStart;

  private void begin(Preflight.Offer choice) {
    if (busyStart || !visible || CallService.view().active()) return;
    busyStart = true;
    render();
    try {
      startForegroundService(CallService.begin(this, choice));
    } catch (IllegalStateException | SecurityException error) {
      busyStart = false;
      diagnostic = Words.say("Check microphone", "Revisa el micrófono");
      offer = null;
      render();
      return;
    }
    main.removeCallbacks(frame);
    main.postDelayed(frame, 65);
    main.postDelayed(
        () -> {
          busyStart = false;
          if (visible) render();
        },
        1100);
  }

  private FrameLayout root;

  @Override
  public void onCreate(Bundle saved) {
    super.onCreate(saved);
    root = new FrameLayout(this);
    root.setBackgroundColor(BG);
    scene = new PetScene(this);
    scene.place(.372f, .372f);
    root.addView(scene, new FrameLayout.LayoutParams(-1, -1));
    title = text(this, Profile.name(), 15, WHITE);
    title.setMaxLines(1);
    autosize(title, 10, 15);
    title.setFontFeatureSettings("tnum");
    time = clock(this, 14);
    status = text(this, Words.say("Finding Mac…", "Buscando el Mac…"), 13, SOFT);
    status.setMaxLines(2);
    autosize(status, 10, 13);
    status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    action =
        button(
            this,
            R.drawable.ic_refresh,
            DARK,
            WHITE,
            Words.say("Find Mac", "Buscar el Mac"),
            v -> {
              if (!guarded || (pressedId == CallService.view().id && pressedOffer == offer))
                activate();
              guarded = false;
            });
    // A retry or a hang-up must never turn into a call while a finger is down.
    action.setOnTouchListener(
        (v, e) -> {
          if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            guarded = true;
            pressedId = CallService.view().id;
            pressedOffer = offer;
          } else if (e.getActionMasked() == MotionEvent.ACTION_CANCEL) guarded = false;
          return false;
        });
    chat =
        button(
            this,
            R.drawable.ic_chat,
            DARK,
            WHITE,
            Words.say("Messages", "Mensajes"),
            v -> {
              if (!CallService.view().active())
                startActivity(
                    new Intent(
                        this,
                        WatchChannel.installed(this) || MacLink.paired(this)
                            ? ChatActivity.class
                            : WristActivity.class));
            });
    note =
        button(
            this,
            R.drawable.ic_mic,
            BUBBLE,
            WHITE,
            Words.say("Record without a Mac", "Grabar nota sin la Mac"),
            v -> {
              if (!visible
                  || !hasWindowFocus()
                  || !backup
                  || busyStart
                  || CallService.view().active()
                  || awaitingPermission != null
                  || !WatchChannel.installed(this)) return;
              startActivity(MessageAlert.note(this));
            });
    size(note, 3, 12);
    mute =
        button(
            this,
            R.drawable.ic_mic,
            DARK,
            WHITE,
            Words.say("Mute", "Silenciar"),
            v -> {
              CallService.toggleMute();
              render();
            });
    volume = new VolumePanel(this, this::render);
    speaker =
        button(
            this,
            R.drawable.ic_speaker,
            DARK,
            WHITE,
            Words.say("Call volume", "Volumen de la llamada"),
            v -> volume.toggle());
    size(speaker, 2, 11);
    size(mute, 2, 11);
    root.addView(volume, new FrameLayout.LayoutParams(-1, -1));
    diagnostics = new View(this);
    diagnostics.setContentDescription(Words.say("Call options", "Opciones de llamada"));
    diagnostics.setSoundEffectsEnabled(false);
    diagnostics.setOnClickListener(
        v -> {
          if (!CallService.view().active())
            startActivity(new Intent(this, DiagnosticsActivity.class).putExtra("details", true));
        });
    for (View child :
        new View[] {title, time, status, diagnostics, chat, note, mute, speaker, action})
      root.addView(child);
    root.addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or_, ob) -> {
          if (r - l == or_ - ol && b - t == ob - ot) return;
          int w = r - l, h = b - t;
          position(diagnostics, w, h, .50f, .355f, .41f, .397f);
          position(speaker, w, h, .50f, .776f, .232f, .232f);
          position(time, w, h, .655f, .129f, .295f, .105f);
          placeCall(CallService.view(), w, h);
        });
    setContentView(root);
    Ui.back(this, this::back);
  }

  private void back() {
    if (volume.showing()) volume.toggle();
    else finish();
  }

  // Only used below API 33. Ui.back handles predictive gestures.
  @android.annotation.SuppressLint("GestureBackNavigation")
  @Override
  public void onBackPressed() {
    back();
  }

  @Override
  public boolean dispatchGenericMotionEvent(MotionEvent e) {
    if (e.getAction() == MotionEvent.ACTION_SCROLL
        && e.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
        && visible
        && CallService.callLevel() > 0) {
      float delta = e.getAxisValue(MotionEvent.AXIS_SCROLL);
      if (delta == 0f) delta = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
      long now = e.getEventTime();
      if (delta != 0 && (lastWheel == 0 || now - lastWheel >= 82)) {
        // Use the same forward direction as scrolling through the chat.
        lastWheel = now;
        volume.step(delta < 0 ? 1 : -1);
      }
      return true;
    }
    return super.dispatchGenericMotionEvent(e);
  }

  private void placeCall(CallAttempt.View call, int w, int h) {
    boolean live = call.phase == CallAttempt.Phase.LIVE;
    boolean timer = live || call.active() && lastSecond >= 0;
    position(title, w, h, timer ? .345f : .5f, timer ? .129f : .109f, timer ? .287f : .43f, .113f);
    boolean controls = live && CallService.callLevel() > 0;
    position(status, w, h, .5f, controls ? .603f : .613f, .796f, controls ? .102f : .121f);
    position(chat, w, h, backup ? .25f : .355f, backup ? .771f : .794f, .242f, .242f);
    if (backup) {
      position(note, w, h, .5f, .808f, .246f, .246f);
      position(action, w, h, .75f, .771f, .242f, .242f);
    } else if (controls) {
      position(mute, w, h, .25f, .776f, .232f, .232f);
      position(action, w, h, .75f, .776f, .232f, .232f);
    } else {
      position(mute, w, h, .355f, .794f, .245f, .245f);
      position(action, w, h, call.active() && !live ? .50f : .645f, .794f, .245f, .245f);
    }
  }

  private boolean canStart() {
    return !checking && offer != null && offer.canStart();
  }

  private void activate() {
    if (!MacLink.paired(this) && !CallService.view().active()) {
      startActivity(new Intent(this, ConnectActivity.class).putExtra("route", "mac"));
      return;
    }
    CallAttempt.View call = CallService.view();
    if (call.active()) {
      action.setEnabled(false);
      action.setAlpha(.45f);
      startService(CallService.hangup(this, call.id));
      main.removeCallbacks(frame);
      main.postDelayed(frame, 40);
    } else if (awaitingPermission != null) {
      return;
    } else if (needsPermissionSettings) {
      startActivity(
          new Intent(
              Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
              Uri.parse("package:" + getPackageName())));
    } else if (!canStart()) {
      nextCheck = 0;
      check();
    } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
        == PackageManager.PERMISSION_GRANTED) {
      begin(offer);
    } else {
      awaitingPermission = offer;
      requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 1);
    }
  }

  @Override
  public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
    super.onRequestPermissionsResult(request, permissions, grants);
    if (request != 1) return;
    Preflight.Offer chosen = awaitingPermission;
    awaitingPermission = null;
    if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) {
      if (chosen != null && !CallService.view().active()) begin(chosen);
      else nextCheck = 0;
    } else {
      needsPermissionSettings =
          !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO);
      diagnostic = Words.say("Allow the mic to call", "Permite el micrófono para llamar");
    }
  }

  @Override
  public void onResume() {
    super.onResume();
    CallService.recoverVolume(this);
    visible = true;
    lastSecond = -2;
    scene.refresh();
    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
      needsPermissionSettings = false;
    nextCheck = 0;
    main.removeCallbacks(frame);
    frame.run();
  }

  @Override
  public void onPause() {
    visible = false;
    volume.hidePanel();
    lastWheel = 0;
    generation++;
    if (probe != null) probe.interrupt();
    probe = null;
    checking = false;
    offer = null;
    diagnostic = Preflight.Link.CHECKING.summary;
    main.removeCallbacks(frame);
    super.onPause();
  }

  private final Runnable frame =
      new Runnable() {
        @Override
        public void run() {
          if (!visible) return;
          boolean active = CallService.view().active();
          if (wasActive && !active) {
            nextCheck = 0;
            finishedAt = SystemClock.elapsedRealtime();
          }
          wasActive = active;
          if (!wasActive && SystemClock.elapsedRealtime() >= nextCheck) check();
          render();
          // A waiting screen has no animation loop. A completed probe schedules the next check.
          if (active || busyStart)
            main.postDelayed(
                this, CallService.view().turn == VoiceTurn.Status.LISTENING ? 110 : 206);
          else schedule();
        }
      };

  private void schedule() {
    if (!visible || CallService.view().active() || busyStart) return;
    long now = SystemClock.elapsedRealtime();
    long tick = checking ? Long.MAX_VALUE : Math.max(now + 120, nextCheck);
    if (finishedAt > 0 && now - finishedAt < 4300) tick = Math.min(tick, finishedAt + 4310);
    main.removeCallbacks(frame);
    if (tick != Long.MAX_VALUE) main.postDelayed(frame, tick - now);
  }

  private void check() {
    if (checking || CallService.view().active()) return;
    if (!MacLink.paired(this)) {
      nextCheck = Long.MAX_VALUE;
      return;
    }
    checking = true;
    int request = ++generation;
    if (offer == null || !offer.canStart()) diagnostic = Preflight.Link.CHECKING.summary;
    render();
    probe =
        new Thread(
            () -> {
              Preflight.Offer current = Gateway.offer(getApplicationContext());
              main.post(
                  () -> {
                    if (generation != request || isDestroyed() || !visible) return;
                    probe = null;
                    checking = false;
                    offer = current;
                    diagnostic = current.link.summary;
                    nextCheck =
                        SystemClock.elapsedRealtime() + (canStart() ? Preflight.FRESH_MS : 9000);
                    render();
                    schedule();
                  });
            },
            "wearDots-readiness");
    probe.start();
  }

  private void render() {
    CallAttempt.View call = CallService.view();
    boolean active = call.active();
    backup =
        !active
            && !busyStart
            && awaitingPermission == null
            && !needsPermissionSettings
            && (offer == null || !offer.canStart())
            && WristLink.speechEnabled(this);
    note.setVisibility(backup ? View.VISIBLE : View.GONE);
    diagnostics.setVisibility(active ? View.GONE : View.VISIBLE);
    chat.setVisibility(active ? View.GONE : View.VISIBLE);

    boolean live = call.phase == CallAttempt.Phase.LIVE;
    long elapsed = active && (live || lastSecond >= 0) ? CallService.liveSeconds() : -1;
    if (elapsed != lastSecond) {
      title.setText(
          elapsed < 0
              ? Profile.name()
              : elapsed / 60 + ":" + (elapsed % 60 < 10 ? "0" : "") + elapsed % 60);
      title.setTextColor(elapsed < 0 ? WHITE : MINT);
      lastSecond = elapsed;
    }
    time.setVisibility(elapsed < 0 ? View.GONE : View.VISIBLE);
    mute.setVisibility(live ? View.VISIBLE : View.GONE);
    boolean controls = live && CallService.callLevel() > 0;
    speaker.setVisibility(controls ? View.VISIBLE : View.GONE);
    if (!controls && volume.showing()) volume.hidePanel();
    if (controls) volume.update();
    boolean adjusting = volume.showing();
    scene.setVisibility(adjusting ? View.INVISIBLE : View.VISIBLE);
    status.setVisibility(adjusting ? View.INVISIBLE : View.VISIBLE);
    if (controls)
      tint(
          speaker,
          R.drawable.ic_speaker,
          adjusting ? WHITE : DARK,
          adjusting ? INK : WHITE,
          adjusting
              ? Words.say("Close volume", "Cerrar volumen")
              : Words.say("Call volume", "Volumen de la llamada"));
    boolean quiet = live && CallService.muted();
    boolean finished = finishedAt != 0 && SystemClock.elapsedRealtime() - finishedAt < 4300;
    String detail = (active || finished) && !call.text.isEmpty() ? call.text : diagnostic;
    if (!active && !finished && offer != null && offer.link == Preflight.Link.READY)
      detail = Words.say("Call via Mac", "Llamar vía Mac");
    if (backup
        && !finished
        && offer != null
        && (offer.link == Preflight.Link.WIFI_MISSING || offer.link == Preflight.Link.UNREACHABLE))
      detail = Words.say("No Mac · Record a note", "Sin Mac · Graba una nota");
    if (quiet && call.turn != VoiceTurn.Status.SPEAKING)
      detail = Words.say("Mic muted", "Micrófono apagado");
    if (busyStart && !active && !finished) detail = Words.say("Connecting…", "Conectando…");
    if (needsPermissionSettings && !active)
      detail = Words.say("Enable mic in Settings", "Activa el micrófono en Ajustes");
    if (!active && !MacLink.paired(this))
      detail = Words.say("Pair Mac for calls", "Vincula la Mac para llamar");
    if (!detail.contentEquals(status.getText())) status.setText(detail);
    boolean valid = offer != null && offer.canStart();
    int color =
        live
            ? call.turn == VoiceTurn.Status.SPEAKING
                ? PosePainter.PLAYBACK
                : quiet
                    ? SOFT
                    : call.turn == VoiceTurn.Status.LISTENING ? PosePainter.MICROPHONE : LILAC
            : valid && !active && !finished ? MINT : SOFT;
    if (status.getCurrentTextColor() != color) status.setTextColor(color);
    String button =
        active
            ? Words.say("Hang up", "Colgar")
            : needsPermissionSettings
                ? Words.say("Permissions", "Permisos")
                : checking && !valid
                    ? Words.say("Searching…", "Buscando…")
                    : offer == null ? Words.say("Retry", "Reintentar") : offer.button();
    if (!active && !MacLink.paired(this)) button = Words.say("Pair Mac", "Vincular Mac");
    boolean paused = call.phase == CallAttempt.Phase.CLOSING;
    action.setEnabled(
        !paused
            && (active
                || (awaitingPermission == null
                    && (needsPermissionSettings || !checking && !busyStart))));
    scene.followCall(live, !live && (busyStart || (active && !paused)));
    String code =
        button
            + quiet
            + paused
            + valid
            + live
            + controls
            + (elapsed >= 0)
            + checking
            + busyStart
            + backup;
    if (code.equals(lastButton)) return;
    lastButton = code;
    if (root.getWidth() > 0) placeCall(call, root.getWidth(), root.getHeight());
    if (active) {
      tint(
          mute,
          quiet ? R.drawable.ic_mute : R.drawable.ic_mic,
          quiet ? WHITE : DARK,
          quiet ? INK : WHITE,
          quiet ? Words.say("Unmute", "Activar voz") : Words.say("Mute", "Silenciar"));
    }
    tint(
        action,
        active
            ? R.drawable.ic_call_end
            : needsPermissionSettings
                ? R.drawable.ic_mic
                : valid
                    ? R.drawable.ic_phone
                    : MacLink.paired(this) ? R.drawable.ic_refresh : R.drawable.ic_laptop,
        active ? RED : valid && !needsPermissionSettings ? 0xff23c95a : DARK,
        WHITE,
        button);
    action.setAlpha(action.isEnabled() ? 1f : .47f);
  }
}
