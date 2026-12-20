package dev.takove.wristdots;

import android.content.*;
import android.security.keystore.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** The wrapping key stays in Android Keystore. */
final class Vault {
  private static final String ALIAS = "wristdots.v1";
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

  static synchronized byte[] seal(String scope, byte[] data) throws Exception {
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.ENCRYPT_MODE, key());
    c.updateAAD(scope.getBytes(StandardCharsets.UTF_8));
    byte[] iv = c.getIV();
    if (iv.length != 12) throw new GeneralSecurityException();
    byte[] out = new byte[12 + c.getOutputSize(data.length)];
    System.arraycopy(iv, 0, out, 0, 12);
    c.doFinal(data, 0, data.length, out, 12);
    return out;
  }

  static synchronized byte[] open(String scope, byte[] blob) throws Exception {
    if (blob.length < 28) throw new GeneralSecurityException();
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, blob, 0, 12));
    c.updateAAD(scope.getBytes(StandardCharsets.UTF_8));
    return c.doFinal(blob, 12, blob.length - 12);
  }
}
