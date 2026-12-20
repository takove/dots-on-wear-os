package dev.takove.wristdots;

import android.content.*;
import android.security.keystore.*;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONArray;

/** Latest 20 bubbles, at most 24 hours. The wrapping key stays in Android Keystore. */
final class LocalHistory {
  private static final String ALIAS = "wearDots.local.v1";
  private static final long MAX_AGE = 86400000L;
  private static String digest;
  // This is an opaque handle to a non-exportable Android Keystore key.
  // Every encryption still acquires a new cipher and a fresh random IV.
  private static SecretKey handle;

  private static SecretKey key() throws Exception {
    if (handle != null) return handle;
    KeyStore store = KeyStore.getInstance("AndroidKeyStore");
    store.load(null);
    if (store.containsAlias(ALIAS)) return handle = (SecretKey) store.getKey(ALIAS, null);
    KeyGenerator gen = KeyGenerator.getInstance("AES", "AndroidKeyStore");
    gen.init(
        new KeyGenParameterSpec.Builder(
                ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build());
    return handle = gen.generateKey();
  }

  static synchronized String seal(String label, String plain) throws Exception {
    if (plain.isEmpty()) return "";
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.ENCRYPT_MODE, key());
    cipher.updateAAD(label.getBytes(StandardCharsets.UTF_8));
    return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP)
        + "."
        + Base64.encodeToString(
            cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
  }

  static synchronized String open(String label, String sealed) throws Exception {
    if (sealed.isEmpty()) return "";
    int split = sealed.indexOf('.');
    byte[] iv = Base64.decode(sealed.substring(0, split), Base64.NO_WRAP);
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
    cipher.updateAAD(label.getBytes(StandardCharsets.UTF_8));
    return new String(
        cipher.doFinal(Base64.decode(sealed.substring(split + 1), Base64.NO_WRAP)),
        StandardCharsets.UTF_8);
  }

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("chatCache", 0);
  }

  private static long issued, committed;

  static synchronized long ticket() {
    return ++issued;
  }

  // Foreground reads and settled replies can cross. A slow earlier GET must
  // never roll back a newer snapshot or undo an explicit clear.
  static synchronized void save(Context c, JSONArray data, long ticket) {
    if (ticket <= committed || data == null || data.length() < 1 || data.length() > 20) return;
    try {
      String text = data.toString();
      String hash =
          Base64.encodeToString(
              MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)),
              Base64.NO_WRAP);
      long now = System.currentTimeMillis();
      if (hash.equals(digest) && now - prefs(c).getLong("at", 0) < 3600000L) {
        committed = ticket;
        return;
      }
      prefs(c).edit().putString("rows", seal("rows", text)).putLong("at", now).apply();
      digest = hash;
      committed = ticket;
    } catch (Exception ignored) {
    }
  }

  static synchronized JSONArray read(Context c) {
    try {
      long age = System.currentTimeMillis() - prefs(c).getLong("at", 0);
      if (age >= 0 && age < MAX_AGE)
        return new JSONArray(open("rows", prefs(c).getString("rows", "")));
    } catch (Exception ignored) {
    }
    if (prefs(c).contains("rows")) {
      digest = null;
      prefs(c).edit().clear().apply();
    }
    return null;
  }

  static synchronized void clear(Context c) {
    committed = ++issued;
    digest = null;
    prefs(c).edit().clear().apply();
  }
}
