package dev.takove.wristdots;

import static dev.takove.wristdots.Ui.*;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.*;
import android.view.*;
import android.widget.*;

/** No network work on this screen. The dial's three shortcuts remain separate actions. */
public final class HomeActivity extends Activity {
  private boolean opening;
  private FrameLayout root;
  private PetScene scene;
  private DotStyle.Picker picker;
  private float x0, y0;
  private boolean moved;
  private ImageButton chat, listen, mic;
  private View marker;
  private MessageAlert.Latest unread;
  private boolean resumed;
  private int revision;
  private final Runnable update = this::updateInbox;
  private final SharedPreferences.OnSharedPreferenceChangeListener alerts =
      (prefs, key) -> {
        if (resumed && (key == null || key.endsWith(".handle"))) {
          // Give NotificationManager a chance to publish or remove the one-shot action.
          root.removeCallbacks(update);
          root.postDelayed(update, 120);
        }
      };

  private void updateInbox() {
    if (!resumed) return;
    int version = ++revision;
    MessageAlert.latest(
        this,
        next -> {
          if (!resumed || version != revision || isDestroyed() || isFinishing()) return;
          boolean reveal = next != null && unread == null;
          unread = next;
          chat.setContentDescription(
              next == null
                  ? (linked()
                      ? Words.say("Messages", "Mensajes")
                      : Words.say("Local notes", "Notas locales"))
                  : next.route == MessageAlert.MAC
                      ? Words.say("Read ChatGPT message", "Leer mensaje de ChatGPT")
                      : Words.say("Read watch reply", "Leer respuesta de Reloj"));
          marker.setVisibility(next == null ? View.INVISIBLE : View.VISIBLE);
          listen.setVisibility(next == null ? View.INVISIBLE : View.VISIBLE);
          if (reveal) {
            appear(marker);
            appear(listen);
          }
          if (next != null) {
            root.removeCallbacks(update);
            root.postDelayed(
                update, Math.max(100, next.at + 3600100L - System.currentTimeMillis()));
          }
        });
  }

  private MessageAlert.Latest pressed;
  private boolean touching;

  private void hear() {
    MessageAlert.Latest pick = touching ? pressed : unread;
    touching = false;
    pressed = null;
    if (pick == null
        || unread == null
        || !unread.listen.equals(pick.listen)
        || !resumed
        || opening
        || picker != null
        || !hasWindowFocus()
        || getSystemService(KeyguardManager.class).isDeviceLocked()) return;
    opening = true;
    try {
      pick.listen.send();
    } catch (PendingIntent.CanceledException ignored) {
      updateInbox();
    }
    root.postDelayed(() -> opening = false, 700);
  }

  private boolean linked() {
    return WatchChannel.installed(this) || MacLink.paired(this);
  }

  private boolean note() {
    if (!WatchChannel.installed(this)
        || !resumed
        || picker != null
        || opening
        || !hasWindowFocus()
        || isFinishing()
        || CallService.view().active()) return false;
    opening = true;
    startActivity(MessageAlert.note(this));
    root.postDelayed(() -> opening = false, 700);
    return true;
  }

  private void open(Class<?> cls, boolean mic) {
    if (opening || !hasWindowFocus() || isFinishing() || picker != null) return;
    opening = true;
    if (cls == ChatActivity.class && !WatchChannel.installed(this) && !MacLink.paired(this)) {
      startActivity(new Intent(this, WristActivity.class).putExtra("record", mic));
      root.postDelayed(() -> opening = false, 700);
      return;
    }
    Intent i =
        new Intent(this, cls)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    if (mic) i.putExtra("voice", true);
    if (cls == ChatActivity.class && !mic) {
      if (unread != null) i = MessageAlert.chat(this, unread.route);
      i.putExtra("from_home", true);
      startActivity(i, ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle());
    } else startActivity(i);
    root.postDelayed(() -> opening = false, 700);
  }

  void choose(int index) {
    DotStyle.set(this, index);
    closePicker();
    scene.refresh();
    scene.announceForAccessibility(DotStyle.NAME[index]);
  }

  private void closePicker() {
    if (picker == null) return;
    root.removeView(picker);
    picker = null;
    for (int i = 0; i < root.getChildCount(); i++)
      root.getChildAt(i).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    scene.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
  }

  void looks() {
    if (picker != null) return;
    for (int i = 0; i < root.getChildCount(); i++)
      root.getChildAt(i)
          .setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    picker = new DotStyle.Picker(this, this::choose);
    root.addView(picker, new FrameLayout.LayoutParams(-1, -1));
    appear(picker);
  }

  private void back() {
    if (picker != null) closePicker();
    else finish();
  }

  // Only used below API 33. Ui.back handles predictive gestures.
  @android.annotation.SuppressLint("GestureBackNavigation")
  @Override
  public void onBackPressed() {
    back();
  }

  @Override
  protected void onCreate(Bundle b) {
    super.onCreate(b);
    root = new FrameLayout(this);
    root.setBackgroundColor(BG);
    scene = new PetScene(this);
    scene.portrait();
    scene.setContentDescription(
        Words.say(
            "Open chat. Hold to change the look.",
            "Abrir chat. Mantén pulsado para cambiar el aspecto."));
    scene.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
    scene.setOnClickListener(
        v -> open(linked() ? ChatActivity.class : ConnectActivity.class, false));
    scene.setOnLongClickListener(
        v -> {
          looks();
          return true;
        });
    scene.setOnTouchListener(
        (v, e) -> {
          int a = e.getActionMasked();
          if (a == MotionEvent.ACTION_DOWN) {
            x0 = e.getX();
            y0 = e.getY();
            moved = false;
          }
          float dx = e.getX() - x0, dy = e.getY() - y0;
          if (a == MotionEvent.ACTION_MOVE && Math.hypot(dx, dy) > dp(this, 10)) {
            moved = true;
            v.cancelLongPress();
            v.setPressed(false);
          }
          if (a == MotionEvent.ACTION_UP && moved) {
            v.setPressed(false);
            if (picker == null && Math.max(Math.abs(dx), Math.abs(dy)) > dp(this, 27)) {
              if (Math.abs(dx) > Math.abs(dy)) {
                int count = DotStyle.ART.length;
                int now = DotStyle.current(this);
                choose((now + (dx < 0 ? 1 : -1) + count) % count);
              } else if (dy < 0) looks();
            }
            return true;
          }
          return false;
        });
    root.addView(scene, new FrameLayout.LayoutParams(-1, -1));
    TextClock clock = clock(this, 20);
    ImageButton phone =
        button(
            this,
            R.drawable.ic_phone,
            DotStyle.BUTTON,
            WHITE,
            Words.say("Call your dot", "Llamar a tu dot"),
            v -> open(WatchActivity.class, false));
    ImageButton settings =
        button(
            this,
            R.drawable.ic_settings,
            DotStyle.BUTTON,
            WHITE,
            Words.say("WearDots settings", "Ajustes de WearDots"),
            v -> open(DiagnosticsActivity.class, false));
    size(phone, 8, 15);
    size(settings, 8, 15);
    chat =
        button(
            this,
            R.drawable.ic_chat,
            DotStyle.GLASS_OVER,
            WHITE,
            Words.say("Messages", "Mensajes"),
            v -> open(ChatActivity.class, false));
    mic =
        button(
            this,
            R.drawable.ic_mic,
            DotStyle.GLASS_OVER,
            WHITE,
            Words.say("Voice message", "Mensaje de voz"),
            v -> open(ChatActivity.class, true));
    listen =
        button(
            this,
            R.drawable.ic_speaker,
            BUBBLE,
            WHITE,
            Words.say("Listen to new reply", "Escuchar respuesta nueva"),
            v -> hear());
    listen.setOnTouchListener(
        (v, e) -> {
          if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            touching = true;
            pressed = unread;
          } else if (e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            touching = false;
            pressed = null;
          }
          return false;
        });
    size(listen, 5, 12);
    listen.setVisibility(View.INVISIBLE);
    marker = new View(this);
    android.graphics.drawable.GradientDrawable badge = pill(BUBBLE, 999);
    badge.setStroke(dp(this, 1.6f), WHITE);
    marker.setBackground(badge);
    marker.setVisibility(View.INVISIBLE);
    marker.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    size(chat, 5, 13);
    size(mic, 5, 13);
    for (View v : new View[] {clock, phone, settings, chat, mic, marker, listen}) root.addView(v);
    root.addOnLayoutChangeListener(
        (v, l, t, r, bot, oldL, oldT, oldR, oldB) -> {
          int w = r - l, h = bot - t;
          if (w == oldR - oldL && h == oldB - oldT) return;
          position(clock, w, h, .5f, .134f, .38f, .15f);
          position(settings, w, h, .207f, .242f, .243f, .243f);
          position(phone, w, h, .793f, .242f, .243f, .243f);
          position(chat, w, h, .225f, .762f, .243f, .243f);
          position(mic, w, h, .775f, .762f, .243f, .243f);
          position(marker, w, h, .158f, .695f, .062f, .062f);
          position(listen, w, h, .5f, .812f, .245f, .245f);
        });
    setContentView(root);
    Ui.back(this, this::back);
  }

  @Override
  protected void onNewIntent(Intent i) {
    super.onNewIntent(i);
    setIntent(i);
  }

  @Override
  public void onResume() {
    super.onResume();
    MacInbox.ensure(this);
    CallService.recoverVolume(this);
    opening = false;
    scene.refresh();
    if (CallService.view().active()) {
      startActivity(new Intent(this, WatchActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
      return;
    }
    resumed = true;
    MessageAlert.prefs(this).registerOnSharedPreferenceChangeListener(alerts);
    updateInbox();
    scene.setContentDescription(
        linked()
            ? Words.say(
                "Open chat. Hold to change the look.",
                "Abrir chat. Mantén pulsado para cambiar el aspecto.")
            : Words.say(
                "Connect my dot. Hold to change the look.",
                "Conectar mi dot. Mantén pulsado para cambiar el aspecto."));
    mic.setOnLongClickListener(null);
    mic.setContentDescription(Words.say("Dictate", "Dictar"));
    if (!WatchChannel.installed(this) && !MacLink.paired(this)) {
      chat.setContentDescription(Words.say("Local notes", "Notas locales"));
      mic.setContentDescription(Words.say("Record locally", "Grabar aquí"));
    }
    if (WristLink.speechEnabled(this)) {
      mic.setContentDescription(
          MessageAlert.fastNote(this)
              ? Words.say("Record without a Mac", "Grabar nota sin la Mac")
              : Words.say(
                  "Voice message. Hold to record without a Mac.",
                  "Mensaje de voz. Mantén pulsado para grabar sin la Mac."));
      mic.setOnLongClickListener(v -> note());
    }
    if (getIntent().getBooleanExtra("looks", false)) {
      getIntent().removeExtra("looks");
      looks();
    }
  }

  @Override
  public void onPause() {
    resumed = false;
    revision++;
    touching = false;
    pressed = null;
    root.removeCallbacks(update);
    MessageAlert.prefs(this).unregisterOnSharedPreferenceChangeListener(alerts);
    super.onPause();
  }
}
