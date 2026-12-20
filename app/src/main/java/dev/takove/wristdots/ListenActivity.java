package dev.takove.wristdots;

import android.app.*;
import android.os.*;
import android.view.*;
import android.widget.*;

/**
 * Only a one-shot notification action opens this private reader. Plain notification taps do not
 * speak.
 */
public final class ListenActivity extends Activity {
  private ReadingSheet sheet;
  private boolean resumed, requested;
  private long until;

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    int id = getIntent().getIntExtra("channel", 0);
    String key = getIntent().getIdentifier();
    if ((id != MessageAlert.MAC && id != MessageAlert.WATCH) || key == null || state != null) {
      finish();
      return;
    }
    Ui.back(this, this::finish);
    TextView wait = Ui.text(this, Words.say("Preparing…", "Preparando…"), 14, Ui.WHITE);
    setContentView(wait);
    requested = true;
    until = SystemClock.elapsedRealtime() + 6000;
    MessageAlert.read(
        getApplicationContext(),
        id,
        key,
        text -> {
          if (isFinishing() || isDestroyed()) return;
          if (text.isEmpty() || !ReplyWait.enabled(this)) {
            wait.setText(Words.say("Open chat", "Abre el chat"));
            wait.postDelayed(this::finish, 1700);
            return;
          }
          boolean note = id == MessageAlert.WATCH;
          sheet =
              new ReadingSheet(
                  this,
                  text,
                  false,
                  this::finish,
                  () -> reply(id),
                  note
                      ? Words.say("Reply by voice note", "Responder con una nota")
                      : Words.say("Dictate reply", "Dictar respuesta"));
          setContentView(sheet);
          sheet.post(this::tryPlay);
        });
  }

  private void reply(int id) {
    if (!resumed
        || !hasWindowFocus()
        || isFinishing()
        || isDestroyed()
        || getSystemService(KeyguardManager.class).isDeviceLocked()
        || !getSystemService(PowerManager.class).isInteractive()) return;
    if (id == MessageAlert.WATCH && !WatchChannel.installed(this)) return;
    // The reader consumed the one-shot listen token. Use the original
    // private channel alias directly, without carrying any message text.
    startActivity(
        id == MessageAlert.WATCH
            ? MessageAlert.note(this)
            : MessageAlert.chat(this, id).putExtra("reader_dictation", true));
    finish();
  }

  private void tryPlay() {
    if (!requested || !resumed || sheet == null || !sheet.isAttachedToWindow() || !hasWindowFocus())
      return;
    requested = false;
    if (SystemClock.elapsedRealtime() > until
        || getSystemService(KeyguardManager.class).isDeviceLocked()
        || !getSystemService(PowerManager.class).isInteractive()) return;
    sheet.listen();
  }

  @Override
  public void onWindowFocusChanged(boolean has) {
    super.onWindowFocusChanged(has);
    if (has) tryPlay();
  }

  @Override
  protected void onResume() {
    super.onResume();
    resumed = true;
    tryPlay();
  }

  @Override
  protected void onPause() {
    requested = false;
    resumed = false;
    if (sheet != null) sheet.stopReading();
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    if (sheet != null) sheet.stopReading();
    super.onDestroy();
  }
}
