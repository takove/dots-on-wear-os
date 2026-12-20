package dev.takove.wristdots;

import android.content.Context;
import android.util.Base64;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URL;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Locale;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import org.json.JSONObject;

/**
 * An approved private LAN address, unique bearer and TLS certificate. No default host or trust
 * override.
 */
final class MacLink {
  private static final String SLOT = "desktop.v1";
  private static MacLink current;
  private static volatile int generation;

  static int generation() {
    return generation;
  }

  static synchronized MacLink session(Context c, int expected) throws Exception {
    if (generation != expected) throw new IOException();
    return load(c);
  }

  final String origin, token;
  private final X509Certificate leaf;
  private SSLSocketFactory factory;

  MacLink(String data) throws Exception {
    JSONObject payload = new JSONObject(data);
    if (payload.length() != 4 || !"mac".equals(payload.getString("kind"))) throw new IOException();
    origin = payload.getString("origin");
    token = payload.getString("token");
    if (!token.matches("[A-Za-z0-9_-]{43}")
        || !origin.matches("https://[0-9]{1,3}(\\.[0-9]{1,3}){3}:[1-9][0-9]{3,4}"))
      throw new IOException();
    URL url = new URL(origin);
    String[] ip = url.getHost().split("\\.");
    for (String part : ip)
      if (Integer.parseInt(part) > 255 || !part.equals(Integer.toString(Integer.parseInt(part))))
        throw new IOException();
    if (!(ip[0].equals("10")
            || ip[0].equals("192") && ip[1].equals("168")
            || ip[0].equals("172")
                && Integer.parseInt(ip[1]) >= 16
                && Integer.parseInt(ip[1]) <= 31)
        || url.getPort() < 1024
        || url.getPort() > 65535) throw new IOException();
    byte[] der = Base64.decode(payload.getString("certificate"), Base64.NO_WRAP);
    if (der.length < 180 || der.length > 4096) throw new IOException();
    leaf =
        (X509Certificate)
            CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(der));
    if (!java.util.Arrays.equals(der, leaf.getEncoded()) || leaf.getBasicConstraints() >= 0)
      throw new IOException();
    leaf.checkValidity();
    leaf.verify(leaf.getPublicKey());
    boolean found = false;
    if (leaf.getSubjectAlternativeNames() != null)
      for (java.util.List<?> item : leaf.getSubjectAlternativeNames())
        if (Integer.valueOf(7).equals(item.get(0)) && url.getHost().equals(item.get(1)))
          found = true;
    if (!found) throw new IOException();
  }

  String label() throws Exception {
    byte[] digest = MessageDigest.getInstance("SHA-256").digest(leaf.getEncoded());
    StringBuilder s = new StringBuilder(origin.substring(8)).append("\n");
    for (int i = 0; i < 6; i++) s.append(String.format(Locale.ROOT, "%02X", digest[i]));
    return s.toString();
  }

  static boolean paired(Context c) {
    return c.getSharedPreferences("desktop", 0).contains(SLOT);
  }

  static synchronized MacLink load(Context c) throws Exception {
    if (!paired(c)) throw new IOException();
    if (current == null)
      current =
          new MacLink(
              LocalHistory.open(SLOT, c.getSharedPreferences("desktop", 0).getString(SLOT, "")));
    current.leaf.checkValidity();
    return current;
  }

  static synchronized void save(Context c, String data) throws Exception {
    if (paired(c)) throw new IOException();
    MacLink link = new MacLink(data);
    String sealed = LocalHistory.seal(SLOT, data);
    if (!data.equals(LocalHistory.open(SLOT, sealed))
        || !c.getSharedPreferences("desktop", 0).edit().putString(SLOT, sealed).commit())
      throw new IOException();
    current = link;
    generation++;
    Profile.changed(c);
  }

  static synchronized boolean forget(Context c) {
    if (CallService.view().active()) return false;
    if (!c.getSharedPreferences("desktop", 0).edit().clear().commit()) return false;
    current = null;
    generation++;
    LocalHistory.clear(c);
    c.getSharedPreferences("macInbox", 0).edit().clear().commit();
    c.getSharedPreferences("wearDotsChat", 0)
        .edit()
        .remove("pending")
        .remove("pendingAt")
        .remove("protectedDraft")
        .remove("draft")
        .commit();
    Profile.changed(c);
    return true;
  }

  synchronized SSLSocketFactory socketFactory() throws Exception {
    if (factory == null) {
      KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());
      trust.load(null);
      trust.setCertificateEntry("desktop", leaf);
      TrustManagerFactory roots =
          TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
      roots.init(trust);
      SSLContext context = SSLContext.getInstance("TLS");
      context.init(null, roots.getTrustManagers(), null);
      factory = context.getSocketFactory();
    }
    return factory;
  }
}
