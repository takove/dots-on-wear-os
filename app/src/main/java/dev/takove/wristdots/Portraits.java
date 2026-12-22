package dev.takove.wristdots;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.*;
import android.util.Base64;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import org.json.JSONObject;

/** Local appearance library. No network, content URI permissions or external storage. */
final class Portraits {
  static final int FIRST = DotStyle.ART.length;
  static final int MY = FIRST + 6;
  static final int PHOTO_LIMIT = 20 * 1024 * 1024;
  private static final int PACK_LIMIT = 512 * 1024;
  private static final int SIZE = 384;
  private static final String PERSONAL = "portrait.v1";
  private static final String PACK = "dots.v1.";
  private static final String SHARE = "face.personal";
  // Same order and file digests as docs/dots.js. No third-party image ships in the app.
  private static final String[] FINGERPRINTS = {
    "6db61f6c0567155de5201029abca98fabc56a237000b9dc429fd5689ec5d781a",
    "27780d35e01673f34a6d9e60fc2cf79298c38f868db2f86a0a070fb20a25bf10",
    "42e1be10cafeeb9434a8d79587849d9686756d934e1cde589c080c38d5b95118",
    "0a74295e479ba09deb7bd78f7bebc4307da8e6a5ff0fb5eb34dd3271a85bd112",
    "8b671fd6224cb8ced23096206442c00333a173ea8636e7c613f629c05aa1ecb9",
    "dca70eec370bc42eb02b5ec62d23350e238e54f03491261296714a72c6dcfc4b"
  };

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("appearance", Context.MODE_PRIVATE);
  }

  static boolean hasMine(Context c) {
    return prefs(c).contains(PERSONAL);
  }

  static boolean animated(Context c) {
    return hasMine(c) && prefs(c).contains(PetFrames.KEY);
  }

  static Bitmap frames(Context c) {
    return PetFrames.decode(prefs(c).getString(PetFrames.KEY, null));
  }

  static boolean hasDots(Context c) {
    return prefs(c).contains(PACK + FIRST);
  }

  static boolean installed(Context c, int i) {
    if (i < 0 || i > MY) return false;
    return i < FIRST || (i == MY ? hasMine(c) : hasDots(c));
  }

  static boolean visibleOnFace(Context c) {
    return hasMine(c) && prefs(c).getBoolean(SHARE, false);
  }

  static void shareOnFace(Context c, boolean yes) {
    prefs(c).edit().putBoolean(SHARE, yes && hasMine(c)).apply();
    PortraitComplication.refresh(c);
  }

  static void remove(Context c, boolean mine) throws IOException {
    int current = DotStyle.current(c);
    SharedPreferences.Editor ed = prefs(c).edit();
    if (mine) ed.remove(PERSONAL).remove(PetFrames.KEY).remove(SHARE);
    else for (int i = FIRST; i < MY; i++) ed.remove(PACK + i);
    if (mine ? current == MY : current >= FIRST && current < MY) ed.putInt("style", 0);
    if (!ed.commit()) throw new IOException();
    DotStyle.forgetImports();
    Profile.changed(c);
    PortraitComplication.refresh(c);
  }

  static Bitmap load(Context c, int i) {
    try {
      String encoded = prefs(c).getString(i == MY ? PERSONAL : PACK + i, "");
      if (i == MY) encoded = LocalHistory.open(PERSONAL, encoded);
      byte[] data = Base64.decode(encoded, Base64.NO_WRAP);
      if (data.length == 0) return null;
      return BitmapFactory.decodeByteArray(data, 0, data.length);
    } catch (Exception ignored) {
      return null;
    }
  }

  static final class Offer {
    final int index;
    final String name, language;
    final Bitmap preview, frames;
    private final String[] pictures;

    Offer(
        int index, String name, String language, Bitmap preview, Bitmap frames, String[] pictures) {
      this.index = index;
      this.name = name;
      this.language = language;
      this.preview = preview;
      this.frames = frames;
      this.pictures = pictures;
    }

    void save(Context c) throws Exception {
      SharedPreferences.Editor ed = prefs(c).edit();
      if (index == MY) {
        // Consent to share a previous picture with a watch face never carries over.
        ed.putString(PERSONAL, LocalHistory.seal(PERSONAL, pictures[0])).remove(SHARE);
        if (frames != null) ed.putString(PetFrames.KEY, PetFrames.encode(frames));
        else ed.remove(PetFrames.KEY);
      } else {
        for (int i = 0; i < pictures.length; i++) ed.putString(PACK + (FIRST + i), pictures[i]);
      }
      Profile.save(c, ed, name, language, index);
    }
  }

  private static byte[] block(DataInputStream in, int max) throws IOException {
    int length = in.readInt();
    if (length < 1 || length > max) throw new IOException();
    byte[] data = new byte[length];
    in.readFully(data);
    return data;
  }

  static Offer read(InputStream stream, int ticket) throws Exception {
    DataInputStream in = new DataInputStream(stream);
    if (ticket <= 0 || in.readInt() != 0x57445033) throw new IOException(); // WDP3
    JSONObject meta = new JSONObject(new String(block(in, 2048), StandardCharsets.UTF_8));
    if (meta.length() != 4
        || !(meta.get("ticket") instanceof Integer)
        || meta.getInt("ticket") != ticket
        || !(meta.get("index") instanceof Integer)
        || !(meta.get("name") instanceof String)
        || !(meta.get("language") instanceof String)) throw new IOException();
    int which = meta.getInt("index");
    String name = meta.getString("name"), language = meta.getString("language");
    if (which < -1
        || which >= FINGERPRINTS.length
        || (!name.isEmpty() && !Profile.validName(name))
        || (!language.isEmpty() && !language.matches("en|es|auto"))) throw new IOException();

    if (which == -1) {
      byte[] input = block(in, PHOTO_LIMIT);
      Bitmap picture;
      Bitmap[] frames = new Bitmap[1];
      try {
        if (in.read() != -1) throw new IOException();
        picture = normalize(input, frames);
      } finally {
        Arrays.fill(input, (byte) 0);
      }
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      if (!picture.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 35, out)) throw new IOException();
      return new Offer(
          MY,
          name,
          language,
          picture,
          frames[0],
          new String[] {Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)});
    }

    String[] pack = new String[FINGERPRINTS.length];
    int left = PACK_LIMIT;
    Bitmap preview = null;
    MessageDigest sha = MessageDigest.getInstance("SHA-256");
    for (int i = 0; i < pack.length; i++) {
      byte[] image = block(in, left);
      left -= image.length;
      byte[] digest = sha.digest(image);
      for (int j = 0; j < digest.length; j++) {
        if ((digest[j] & 255) != Integer.parseInt(FINGERPRINTS[i].substring(j * 2, j * 2 + 2), 16))
          throw new IOException();
      }
      if (i == which) preview = BitmapFactory.decodeByteArray(image, 0, image.length);
      pack[i] = Base64.encodeToString(image, Base64.NO_WRAP);
    }
    if (preview == null || in.read() != -1) throw new IOException();
    return new Offer(FIRST + which, name, language, preview, null, pack);
  }

  static Bitmap normalize(byte[] input) throws IOException {
    return normalize(input, null);
  }

  /** Decode once. ImageDecoder applies EXIF orientation before the crop. */
  private static Bitmap normalize(byte[] input, Bitmap[] frames) throws IOException {
    Bitmap image =
        ImageDecoder.decodeBitmap(
            ImageDecoder.createSource(ByteBuffer.wrap(input)),
            (decoder, info, source) -> {
              int width = info.getSize().getWidth(), height = info.getSize().getHeight();
              if (!info.getMimeType().matches("image/(webp|png|jpeg)")
                  || width < 8
                  || height < 8
                  || Math.max(width, height) > 16384
                  || (long) width * height > 60000000L) {
                throw new IllegalArgumentException();
              }
              decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
              decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
              if (!sheet(width, height)) {
                float factor =
                    Math.min(
                        1f,
                        Math.min(1536f / Math.max(width, height), 768f / Math.min(width, height)));
                decoder.setTargetSize(
                    Math.max(1, Math.round(width * factor)),
                    Math.max(1, Math.round(height * factor)));
              }
            });
    int w = image.getWidth(), h = image.getHeight();
    boolean sheet = sheet(w, h) && image.hasAlpha() && hasClearCorner(image);
    Rect source = new Rect(0, 0, w, h);
    if (sheet) {
      // Row zero, column six is the optional neutral pose in the eleven-row format.
      source = h == 2288 ? ink(image, 6) : null;
      if (source == null) source = ink(image, 0);
      if (source == null) throw new IOException();
      if (frames != null) frames[0] = PetFrames.extract(image);
    }
    boolean transparent = image.hasAlpha() && hasClearCorner(image);
    if (!transparent && w != h) {
      int size = Math.min(w, h);
      source.set((w - size) / 2, (h - size) / 2, (w - size) / 2 + size, (h - size) / 2 + size);
    }
    int unit = Math.max(source.width(), source.height());
    int edge = Math.min(SIZE, unit);
    Bitmap result = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(result);
    Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    float side = edge * .5f;
    if (!transparent) {
      canvas.drawCircle(side, side, side, paint);
      paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
    }
    float scale = side / unit;
    float x = source.width() * scale, y = source.height() * scale;
    canvas.drawBitmap(image, source, new RectF(side - x, side - y, side + x, side + y), paint);
    image.recycle();
    if (ink(result, -1) == null) throw new IOException();
    return result;
  }

  private static boolean hasClearCorner(Bitmap b) {
    int w = b.getWidth() - 1, h = b.getHeight() - 1;
    return Color.alpha(b.getPixel(0, 0)) < 128
        || Color.alpha(b.getPixel(w, 0)) < 128
        || Color.alpha(b.getPixel(0, h)) < 128
        || Color.alpha(b.getPixel(w, h)) < 128;
  }

  private static boolean sheet(int width, int height) {
    return width == 1536 && (height == 1872 || height == 2288);
  }

  private static Rect ink(Bitmap b, int col) {
    return ink(b, col, 0);
  }

  static Rect ink(Bitmap b, int col, int band) {
    int top = band * 208;
    int left = col < 0 ? 0 : col * 192;
    int w = col < 0 ? b.getWidth() : 192, h = col < 0 ? b.getHeight() : 208;
    int[] row = new int[w];
    Rect area = new Rect(w + left, top + h, 0, 0);
    for (int y = 0; y < h; y++) {
      b.getPixels(row, 0, w, left, top + y, w, 1);
      for (int x = 0; x < w; x++)
        if (Color.alpha(row[x]) > 8) {
          area.left = Math.min(area.left, x + left);
          area.right = Math.max(area.right, x + left + 1);
          area.top = Math.min(area.top, top + y);
          area.bottom = top + y + 1;
        }
    }
    return area.width() < 3 || area.height() < 3 ? null : area;
  }
}
