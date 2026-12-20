package dev.takove.wristdots;

/** The only outbound operation is Send. Reopening a receipt always uses Read. */
final class WristReceipt {
  static final long HOUR = 3600_000L, DAY = 24 * HOUR;

  static boolean knownFailure(String result) {
    return "invalid".equals(result)
        || "blocked".equals(result)
        || "unlinked".equals(result)
        || "unauthorized".equals(result)
        || "busy".equals(result)
        || "rejected".equals(result);
  }

  static boolean confirmed(String result) {
    return "accepted".equals(result) || "answered".equals(result);
  }

  static boolean keep(long now, long when) {
    return when > 0 && now >= when && now - when < DAY;
  }

  static boolean waiting(String state, long now, long when) {
    return keep(now, when)
        && now - when < HOUR
        && ("accepted".equals(state) || "unknown".equals(state) || "sending".equals(state));
  }

  static String transition(String current, String reply) {
    if ("answered".equals(current) || "answered".equals(reply)) return "answered";
    if ("expired".equals(current) || "expired".equals(reply)) return "expired";
    if ("rejected".equals(current) || "rejected".equals(reply)) return "rejected";
    if ("accepted".equals(current) || "accepted".equals(reply)) return "accepted";
    return "unknown";
  }

  static long retryAfter(long age) {
    if (age < 18000L) return 1650;
    if (age < 50000L) return 3500;
    if (age < 120000L) return 7200;
    return 22000;
  }
}
