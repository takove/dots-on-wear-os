package dev.takove.wristdots;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.*;
import android.util.Base64;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.json.JSONObject;

/** Synthetic fixtures only. The offline runner owns this throwaway emulator. */
final class PortraitChecks {
  private int count;

  private void check(boolean yes, String message) {
    if (!yes) throw new AssertionError(message);
    count++;
  }

  private static byte[] image(int w, int h, boolean neutral) throws IOException {
    Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
    Canvas c = new Canvas(b);
    Paint p = new Paint();
    p.setColor(Color.GREEN);
    if (w == 1536) {
      c.drawRect(15, 20, 175, 200, p);
      if (neutral) {
        p.setColor(Color.BLUE);
        c.drawRect(6 * 192 + 4, 8, 7 * 192 - 4, 194, p);
      }
    } else if (neutral) c.drawColor(Color.MAGENTA);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    if (!b.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException();
    b.recycle();
    return out.toByteArray();
  }

  private static byte[] animated(int h) throws IOException {
    Bitmap b = Bitmap.createBitmap(1536, h, Bitmap.Config.ARGB_8888);
    Canvas c = new Canvas(b);
    Paint p = new Paint();
    int[] colors = {Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW};
    int r = 0;
    for (int row : new int[] {0, 6, 7, 8}) {
      p.setColor(colors[r++]);
      for (int f = 0; f < 6; f++) {
        int x = f * 192 + f * 7;
        c.drawRect(x + 16, row * 208 + 8, x + 150, row * 208 + 200, p);
      }
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    if (!b.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException();
    b.recycle();
    return out.toByteArray();
  }

  private static byte[] wire(int index, String name, String lang, byte[] data) throws Exception {
    ByteArrayOutputStream result = new ByteArrayOutputStream();
    DataOutputStream out = new DataOutputStream(result);
    out.writeInt(0x57445033);
    byte[] json =
        new JSONObject()
            .put("ticket", 456)
            .put("index", index)
            .put("name", name)
            .put("language", lang)
            .toString()
            .getBytes(StandardCharsets.UTF_8);
    out.writeInt(json.length);
    out.write(json);
    out.writeInt(data.length);
    out.write(data);
    out.flush();
    return result.toByteArray();
  }

  private void reject(byte[] data, int ticket) {
    boolean rejected = false;
    try {
      Portraits.read(new ByteArrayInputStream(data), ticket);
    } catch (Exception expected) {
      rejected = true;
    }
    check(rejected, "Invalid picture offer accepted");
  }

  int run(Context c) throws Exception {
    SharedPreferences prefs = c.getSharedPreferences("appearance", 0);
    Map<String, ?> previous = prefs.getAll();
    String originalName = Profile.name();
    String originalLanguage =
        c.getSharedPreferences("wearDotsChat", 0).getString("voiceLanguage", "auto");
    try {
      byte[] photo = image(650, 495, true);
      byte[] good = wire(-1, "", "", photo);
      Bitmap photoSizedLikeSheet = Bitmap.createBitmap(1536, 1872, Bitmap.Config.ARGB_8888);
      photoSizedLikeSheet.eraseColor(Color.CYAN);
      ByteArrayOutputStream still = new ByteArrayOutputStream();
      photoSizedLikeSheet.compress(Bitmap.CompressFormat.PNG, 100, still);
      photoSizedLikeSheet.recycle();
      check(
          Portraits.normalize(still.toByteArray()).getWidth() == 384,
          "Opaque photo must not be mistaken for a sprite sheet");
      reject(good, 999);
      reject(java.util.Arrays.copyOf(good, good.length - 4), 456);
      reject(java.util.Arrays.copyOf(good, good.length + 1), 456);
      reject(new byte[] {87, 68, 80, 51, 127, -1, -1, -1}, 456);
      reject(wire(-1, "", "", image(96, 96, false)), 456);
      reject(wire(-1, "", "", new byte[] {1, 2, 3}), 456);
      reject(wire(-1, "@example", "", photo), 456);
      reject(wire(-1, "", "bad", photo), 456);
      reject(wire(6, "", "", photo), 456);
      reject(wire(0, "", "", photo), 456);
      for (int h : new int[] {1872, 2288}) {
        for (boolean neutral : new boolean[] {false, true}) {
          Bitmap b = Portraits.normalize(image(1536, h, neutral));
          int xy = b.getWidth() / 2;
          check(b.getHeight() == b.getWidth() && b.getWidth() <= 208, "Use one cropped pose");
          check(
              b.getPixel(xy, xy) == (neutral && h == 2288 ? Color.BLUE : Color.GREEN),
              "Idle or neutral pose");
          b.recycle();
        }
      }
      Portraits.Offer offer = Portraits.read(new ByteArrayInputStream(good), 456);
      check(offer.preview.getWidth() == 384 && offer.preview.getHeight() == 384, "Bounded crop");
      check(Color.alpha(offer.preview.getPixel(0, 0)) == 0, "Round photo");
      check(prefs.getAll().equals(previous), "Decoding and preview leave preferences untouched");
      offer.save(c);
      check(DotStyle.current(c) == Portraits.MY && Portraits.hasMine(c), "Import selected");
      check(
          Profile.name().equals(originalName)
              && c.getSharedPreferences("wearDotsChat", 0)
                  .getString("voiceLanguage", "auto")
                  .equals(originalLanguage),
          "Picture-only import preserves profile and voice");
      String sealed = prefs.getString("portrait.v1", "");
      check(
          !sealed.isEmpty()
              && !sealed.contains(Base64.encodeToString(photo, Base64.NO_WRAP).substring(0, 60)),
          "No raw image");
      check(
          LocalHistory.open("portrait.v1", sealed).startsWith("UklGR"),
          "Encrypted normalized WebP");
      check(
          PortraitComplication.choice(c, false) == 0 && !Portraits.visibleOnFace(c),
          "Private by default");
      Portraits.shareOnFace(c, true);
      check(
          PortraitComplication.choice(c, false) == Portraits.MY
              && PortraitComplication.choice(c, true) == 0,
          "Opt in except previews");
      check(
          PortraitComplication.face(c, Portraits.MY).getPixel(198, 206) == Color.MAGENTA,
          "Face uses real crop");
      int key = DotStyle.compact(Portraits.MY);
      check(DotStyle.bitmap(c, key).getPixel(188, 188) == Color.MAGENTA, "Custom image loaded");
      check(!Portraits.animated(c), "Ordinary photo stays still");
      for (int h : new int[] {1872, 2288}) {
        Portraits.Offer pet =
            Portraits.read(new ByteArrayInputStream(wire(-1, "", "", animated(h))), 456);
        check(
            pet.frames != null
                && pet.frames.getWidth() == 6 * PetFrames.SIDE
                && pet.frames.getHeight() == 4 * PetFrames.SIDE,
            "Compact pet frames");
        int n = PetFrames.SIDE;
        check(
            pet.frames.getPixel(n / 2, n / 2) == Color.RED
                && pet.frames.getPixel(n / 2, n + n / 2) == Color.GREEN
                && pet.frames.getPixel(n / 2, n * 2 + n / 2) == Color.BLUE
                && pet.frames.getPixel(n / 2, n * 3 + n / 2) == Color.YELLOW,
            "Idle, listen, talk and wait rows");
        check(
            Color.alpha(pet.frames.getPixel(n / 6, n / 2)) > 128
                && Color.alpha(pet.frames.getPixel(n * 5 + n / 6, n / 2)) == 0,
            "Offsets preserved");
        check(!Portraits.animated(c), "Preview is not a commit");
        pet.save(c);
        check(!Portraits.visibleOnFace(c), "Keep frames private");
        String encrypted = prefs.getString(PetFrames.KEY, "");
        check(
            Portraits.animated(c) && encrypted.length() > 40 && !encrypted.startsWith("UklGR"),
            "Only encrypted frames");
        Bitmap roundtrip = Portraits.frames(c);
        check(
            roundtrip != null && Color.blue(roundtrip.getPixel(50, 2 * n + 65)) > 220,
            "Reopen motion");
        check(
            PetFrames.decode(encrypted.substring(0, 40)) == null,
            "Invalid frames fall back safely");
        if (h == 1872) {
          Portraits.remove(c, true);
          check(
              !prefs.contains(PetFrames.KEY) && Portraits.frames(c) == null,
              "Removal clears motion");
        }
      }
      Portraits.shareOnFace(c, true);
      Portraits.Offer next =
          Portraits.read(new ByteArrayInputStream(wire(-1, "", "", image(1536, 2288, true))), 456);
      next.save(c);
      check(
          next.frames == null && !prefs.contains(PetFrames.KEY),
          "Single-pose replacement removes previous motion");
      check(
          !Portraits.visibleOnFace(c) && PortraitComplication.choice(c, false) == 0,
          "Consent resets on replacement");
      check(DotStyle.bitmap(c, key).getPixel(90, 90) == Color.BLUE, "No cached old portrait");
      DotStyle.set(c, 0);
      check(DotStyle.next(c, -1) == Portraits.MY, "Reverse swipe reaches custom look");
      DotStyle.set(c, Portraits.MY);
      check(DotStyle.next(c, 1) == 0, "Forward swipe wraps");
      Portraits.remove(c, true);
      check(!Portraits.hasMine(c) && DotStyle.current(c) == 0, "Remove returns to offline choice");
      Portraits.remove(c, false);
      check(!Portraits.hasDots(c) && DotStyle.next(c, -1) == 6, "No absent styles");
    } finally {
      SharedPreferences.Editor restore = prefs.edit().clear();
      for (Map.Entry<String, ?> e : previous.entrySet()) {
        Object v = e.getValue();
        if (v instanceof String) restore.putString(e.getKey(), (String) v);
        else if (v instanceof Long) restore.putLong(e.getKey(), (Long) v);
        else if (v instanceof Integer) restore.putInt(e.getKey(), (Integer) v);
        else if (v instanceof Boolean) restore.putBoolean(e.getKey(), (Boolean) v);
      }
      if (!restore.commit()) throw new IOException();
      DotStyle.forgetImports();
      Profile.changed(c);
      PortraitComplication.refresh(c);
    }
    return count;
  }
}
