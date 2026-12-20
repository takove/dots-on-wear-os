package dev.takove.wristdots;

import static dev.takove.wristdots.Words.say;

import android.content.Intent;
import android.os.Bundle;

/** External watch faces may launch an activity, but cannot start recording by injecting extras. */
public final class FaceShortcut extends DialActivity {
  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    if (getIntent().getComponent().getClassName().endsWith(".Dictate")) {
      dialog(
          Profile.name(),
          say("Use the watch microphone?", "¿Usar el micrófono del reloj?"),
          say("Start", "Iniciar"),
          () -> open(true),
          this::finish);
    } else open(false);
  }

  private void open(boolean mic) {
    boolean linked = WatchChannel.installed(this) || MacLink.paired(this);
    startActivity(
        new Intent(this, linked ? ChatActivity.class : WristActivity.class)
            .putExtra("voice", mic)
            .putExtra("record", mic));
    finish();
  }
}
