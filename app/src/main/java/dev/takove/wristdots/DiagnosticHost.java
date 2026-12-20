package dev.takove.wristdots;

import android.content.Context;

/** Installed with the paired client only. The standalone APK has a local implementation. */
final class DiagnosticHost {
  static final boolean DEMO = false;

  static boolean active() {
    return CallService.view().active();
  }

  static Preflight.Link inspect(Context context) {
    return Gateway.inspect(context);
  }

  private DiagnosticHost() {}
}
