package dev.takove.wristdots;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * A one-use pipe opened only by an already-authorized ADB shell while the owner is looking at the
 * setup screen. No URI grants, files, clipboard, or intent extras. The owner still confirms the
 * exact Site hostname on the watch before any request.
 */
public final class PairProvider extends ContentProvider {
  interface Receiver {}

  interface Target extends Receiver {
    void offer(String data);
  }

  private static Receiver target;
  private static long until;
  private static int epoch;
  private static boolean used;

  static synchronized void listen(Receiver receiver) {
    target = receiver;
    used = false;
    until = SystemClock.elapsedRealtime() + 120000;
    epoch++;
  }

  static synchronized void close(Receiver receiver) {
    if (target == receiver) {
      target = null;
      epoch++;
    }
  }

  static synchronized boolean available() {
    return target != null && !used && SystemClock.elapsedRealtime() < until;
  }

  @Override
  public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
    final int turn;
    final int ticket;
    synchronized (PairProvider.class) {
      ticket = target instanceof PortraitActivity ? ((PortraitActivity) target).ticket() : 0;
      String path = ticket > 0 ? ".setup/picture" : ".setup/pair";
      if (Binder.getCallingUid() != 2000
          || !"w".equals(mode)
          || !("content://" + getContext().getPackageName() + path).equals(uri.toString())
          || !available()) throw new FileNotFoundException("Open Connect on the watch first");
      used = true;
      turn = epoch;
    }
    try {
      ParcelFileDescriptor[] ends = ParcelFileDescriptor.createPipe();
      new Thread(
              () -> {
                if (ticket > 0) receivePicture(ends[0], turn, ticket);
                else receive(ends[0], turn);
              },
              "pair-read")
          .start();
      return ends[1];
    } catch (IOException e) {
      throw new FileNotFoundException("Could not open setup");
    }
  }

  private static void receivePicture(ParcelFileDescriptor pipe, int turn, int ticket) {
    Portraits.Offer decoded = null;
    try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pipe)) {
      decoded = Portraits.read(in, ticket);
    } catch (Exception | OutOfMemoryError ignored) {
      // Invalid or interrupted transfer. Never log user-supplied content.
    }
    Portraits.Offer offer = decoded;
    new Handler(Looper.getMainLooper())
        .post(
            () -> {
              PortraitActivity owner;
              synchronized (PairProvider.class) {
                if (turn != epoch
                    || !(target instanceof PortraitActivity)
                    || SystemClock.elapsedRealtime() >= until) return;
                owner = (PortraitActivity) target;
                target = null;
              }
              owner.preview(offer);
            });
  }

  private static void receive(ParcelFileDescriptor pipe, int turn) {
    String result = "";
    byte[] bytes = new byte[12289];
    try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pipe)) {
      int n = 0, got;
      while (n < bytes.length && (got = in.read(bytes, n, bytes.length - n)) > 0) n += got;
      if (n < bytes.length) {
        String candidate = new String(bytes, 0, n, StandardCharsets.UTF_8).trim();
        ConnectActivity.validate(candidate);
        result = candidate;
      }
    } catch (Exception ignored) {
    } finally {
      Arrays.fill(bytes, (byte) 0);
    }
    String data = result;
    new Handler(Looper.getMainLooper())
        .post(
            () -> {
              synchronized (PairProvider.class) {
                if (epoch != turn || target == null || SystemClock.elapsedRealtime() >= until)
                  return;
                Target callback = (Target) target;
                target = null;
                callback.offer(data);
              }
            });
  }

  /** Non-sensitive capabilities for a trusted installer's post-pair check. */
  @Override
  public Bundle call(String method, String arg, Bundle extras) {
    if (Binder.getCallingUid() != 2000 || !"status".equals(method)) throw new SecurityException();
    Context c = getContext();
    Bundle out = new Bundle();
    out.putBoolean("watch", WristLink.paired(c));
    out.putString("subscription", WristLink.subscription(c));
    out.putLong("checkedAt", WristLink.checkedAt(c));
    out.putBoolean("speech", WristLink.speechEnabled(c));
    out.putBoolean("mac", MacLink.paired(c));
    out.putBoolean("waiting", available());
    PortraitActivity.status(out);
    out.putBoolean("hasPortrait", Portraits.hasMine(c));
    out.putBoolean("hasMotion", Portraits.animated(c));
    out.putBoolean("hasDots", Portraits.hasDots(c));
    out.putInt("revision", Profile.revision());
    out.putLong("profile", c.getSharedPreferences("appearance", 0).getLong("updated", 0));
    return out;
  }

  @Override
  public boolean onCreate() {
    return true;
  }

  @Override
  public String getType(Uri uri) {
    return null;
  }

  @Override
  public Cursor query(Uri u, String[] projection, String where, String[] args, String order) {
    throw new UnsupportedOperationException();
  }

  @Override
  public int delete(Uri u, String where, String[] args) {
    throw new UnsupportedOperationException();
  }

  @Override
  public int update(Uri u, ContentValues values, String where, String[] args) {
    throw new UnsupportedOperationException();
  }

  @Override
  public Uri insert(Uri u, ContentValues v) {
    throw new UnsupportedOperationException();
  }
}
