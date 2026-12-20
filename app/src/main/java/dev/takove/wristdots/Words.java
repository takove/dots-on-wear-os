package dev.takove.wristdots;

import java.util.Locale;

final class Words {
  static String say(String en, String es) {
    return "es".equals(Locale.getDefault().getLanguage()) ? es : en;
  }
}
