package dev.takove.wristdots;

import static dev.takove.wristdots.WristReceipt.*;

public final class WristReceiptTest {
  private static int n;

  static void require(boolean b) {
    if (!b) throw new AssertionError(n);
    n++;
  }

  public static void main(String[] args) {
    for (String s :
        new String[] {"invalid", "unlinked", "busy", "rejected", "unauthorized", "blocked"}) {
      require(knownFailure(s));
      require(!confirmed(s));
      require(!waiting(s, 500, 400));
    }
    for (String s : new String[] {"unknown", "sending", "accepted"}) {
      require(!knownFailure(s));
      require(waiting(s, 101, 100));
      require(!waiting(s, HOUR + 100, 100));
      require(transition(s, "answered").equals("answered"));
      require(transition("answered", s).equals("answered"));
      require(transition(s, "expired").equals("expired"));
    }
    require(confirmed("answered"));
    require(confirmed("accepted"));
    require(!confirmed("sending"));
    require(!confirmed("unknown"));
    require(!keep(10, 11));
    require(keep(DAY, 1));
    require(!keep(DAY + 1, 1));
    require(transition("accepted", "missing").equals("accepted"));
    require(transition("unknown", "missing").equals("unknown"));
    require(retryAfter(0) < retryAfter(22000));
    require(retryAfter(22000) < retryAfter(65000));
    require(retryAfter(65000) < retryAfter(HOUR));
    System.out.println("Wrist receipts: " + n + " checks");
  }
}
