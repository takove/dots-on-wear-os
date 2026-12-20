package dev.takove.wristdots;

import android.content.Context;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/**
 * Intercept only synthetic test requests in this disposable instrumentation process. The production
 * APK contains neither this transport nor a default server.
 */
final class WireCheck {
  static volatile boolean subscribed = true;
  private static final String HOST = "example.sandbox.chatgpt.site";
  private static final String TEXT = "¿Vienes? Meet me at 5 / Bogotá ⌚";
  private final List<String> requests = new ArrayList<>();
  private String service;
  private boolean wrongId;

  private final class Capture extends HttpsURLConnection {
    final ByteArrayOutputStream body = new ByteArrayOutputStream();

    Capture(URL url) {
      super(url);
    }

    @Override
    public void connect() {}

    @Override
    public void disconnect() {}

    @Override
    public boolean usingProxy() {
      return false;
    }

    @Override
    public String getCipherSuite() {
      throw new UnsupportedOperationException();
    }

    @Override
    public Certificate[] getServerCertificates() {
      throw new UnsupportedOperationException();
    }

    @Override
    public Certificate[] getLocalCertificates() {
      throw new UnsupportedOperationException();
    }

    @Override
    public OutputStream getOutputStream() {
      return body;
    }

    @Override
    public String getContentType() {
      return "application/json";
    }

    @Override
    public int getResponseCode() {
      return 200;
    }

    @Override
    public InputStream getInputStream() throws IOException {
      if (!"POST".equals(getRequestMethod())
          || getInstanceFollowRedirects()
          || !("Bearer " + service).equals(getRequestProperty("OAI-Sites-Authorization"))
          || !"application/json".equals(getRequestProperty("Content-Type"))
          || !"/wrist/watch".equals(url.getFile()))
        throw new AssertionError("Unexpected watch request");
      try {
        String payload = body.toString("UTF-8");
        JSONObject p = new JSONObject(payload);
        if (!wrongId) {
          // Never export the setup token or device secret.
          requests.add(
              new JSONObject()
                  .put("body", payload)
                  .put("path", url.getFile())
                  .put("time", getRequestProperty("X-Wrist-Time"))
                  .put("signature", getRequestProperty("X-Wrist-Signature"))
                  .put("voice", "1".equals(getRequestProperty("X-Wrist-Voice")))
                  .toString());
        }
        String operation = p.getString("action");
        JSONObject reply = new JSONObject();
        if (operation.equals("status"))
          reply.put("state", subscribed ? "ready" : "unlinked").put("audio", true);
        else {
          reply.put(
              "request_id", wrongId ? UUID.randomUUID().toString() : p.getString("request_id"));
          if (operation.equals("read")) reply.put("state", "answered").put("text", "Aquí estoy.");
          else reply.put("state", "accepted");
        }
        return new ByteArrayInputStream(reply.toString().getBytes(StandardCharsets.UTF_8));
      } catch (org.json.JSONException e) {
        throw new IOException(e);
      }
    }
  }

  String check(Context c) throws Exception {
    if (WristLink.paired(c) || !c.getPackageName().endsWith(".dev")) throw new AssertionError();
    URL.setURLStreamHandlerFactory(
        scheme -> {
          if (!scheme.equals("https")) return null;
          return new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL u) throws IOException {
              if (!HOST.equals(u.getHost()))
                throw new IOException("Only synthetic addresses are accepted");
              return new Capture(u);
            }
          };
        });
    byte[] testBytes = new byte[32];
    for (int i = 0; i < testBytes.length; i++) testBytes[i] = (byte) i;
    service = UUID.randomUUID().toString();
    String profile =
        new JSONObject()
            .put("origin", "https://" + HOST)
            .put("device", Base64.encodeToString(testBytes, Base64.NO_WRAP))
            .put("service", service)
            .toString();
    String id = UUID.randomUUID().toString();
    try {
      if (!WristLink.probe(profile).getBoolean("audio"))
        throw new AssertionError("No voice capability");
      WristLink.save(c, profile, true);
      if (!"accepted".equals(WristLink.send(profile, id, TEXT).getString("state")))
        throw new AssertionError("Missing acceptance");
      if (!"Aquí estoy.".equals(WristLink.read(c, id).getString("text")))
        throw new AssertionError("Reply lost");
      VoiceClip sample = new VoiceClip();
      short[] frame = new short[VoiceClip.FRAME];
      for (int i = 0; i < frame.length; i++) frame[i] = (short) (i % 2 == 0 ? -1 : -8193);
      for (int i = 0; i < VoiceClip.LIMIT / frame.length; i++) sample.append(frame, frame.length);
      byte[] wav = sample.wav();
      if (wav.length != 640044) throw new AssertionError("Unexpected WAV length");
      WristLink.voice(profile, UUID.randomUUID().toString(), wav, "auto", "");
      sample.erase();
      wrongId = true;
      try {
        WristLink.read(c, id);
        throw new AssertionError("Wrong reply ID accepted");
      } catch (IOException expected) {
      }
      if (requests.size() != 4) throw new AssertionError("Unexpected request count");
      try (Writer w =
          new OutputStreamWriter(
              c.openFileOutput("fixture.ndjson", Context.MODE_PRIVATE), StandardCharsets.UTF_8)) {
        for (String entry : requests) {
          w.write(entry);
          w.write("\n");
        }
      }
    } finally {
      WristLink.disconnect(c);
      wrongId = false;
    }
    return profile;
  }
}
