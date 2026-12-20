package dev.takove.wristdots;

import android.content.Context;
import android.net.*;
import android.os.SystemClock;
import android.util.Base64;
import dev.takove.wristdots.VoiceTurn.Event;
import java.io.*;
import java.net.*;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.*;
import org.json.*;

final class Gateway implements CallAttempt.Transport {
  private final ConnectivityManager manager;
  private final ConnectivityManager.NetworkCallback callback;
  private final AtomicReference<Network> wifi = new AtomicReference<>();
  private String dialKey, session;
  private final String target;
  private final boolean owned;
  private boolean fixtureSeen;
  private long sequence;

  private static final class HttpFailure extends IOException {
    final int code;

    HttpFailure(int code, String message) {
      super(message);
      this.code = code;
    }
  }

  private static final class WifiTimeout extends IOException {
    WifiTimeout() {
      super(Words.say("Join the same Wi-Fi as the Mac", "Conecta el reloj al Wi-Fi del Mac"));
    }
  }

  private final SSLSocketFactory tls;
  private final String origin;
  private String token;

  private volatile HttpsURLConnection pendingWait;

  Gateway(Context context, String target) throws Exception {
    this(context, target, null);
  }

  Gateway(Context context, String target, Network passive) throws Exception {
    this(context, target, passive, MacLink.load(context));
  }

  Gateway(Context context, String target, Network passive, MacLink link) throws Exception {
    this.target = target;
    owned = passive == null;
    origin = link.origin;
    token = link.token;
    tls = link.socketFactory();
    manager = context.getSystemService(ConnectivityManager.class);
    CountDownLatch available = new CountDownLatch(1);
    callback =
        new ConnectivityManager.NetworkCallback() {
          @Override
          public void onAvailable(Network candidate) {
            wifi.set(candidate);
            available.countDown();
          }

          @Override
          public void onLost(Network lost) {
            wifi.updateAndGet(current -> lost.equals(current) ? null : current);
          }
        };
    NetworkRequest request =
        new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build();
    if (passive == null) manager.requestNetwork(request, callback);
    else {
      wifi.set(passive);
      available.countDown();
    }
    try {
      if (!available.await(9, TimeUnit.SECONDS)) throw new WifiTimeout();
    } catch (Exception e) {
      close();
      throw e;
    }
  }

  @Override
  public void close() throws IOException {
    try {
      if (session != null) hangup(session);
    } catch (Exception e) {
      throw new CallAttempt.Unconfirmed(e);
    } finally {
      if (owned) manager.unregisterNetworkCallback(callback);
    }
  }

  private static String read(InputStream input) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    byte[] buf = new byte[8192];
    int count;
    while ((count = input.read(buf)) != -1) {
      if (bytes.size() + count > 800000)
        throw new IOException(Words.say("Reply too long", "Respuesta demasiado larga"));
      bytes.write(buf, 0, count);
    }
    return bytes.toString("UTF-8");
  }

  private JSONObject request(
      String path, String method, String type, byte[] data, String header, String value)
      throws Exception {
    Network network = wifi.get();
    if (network == null) throw new NoRouteToHostException();
    URL endpoint = new URL(origin + "/watch/" + path);
    HttpsURLConnection http = (HttpsURLConnection) network.openConnection(endpoint, Proxy.NO_PROXY);
    try {
      http.setSSLSocketFactory(tls);
      http.setInstanceFollowRedirects(false);
      http.setUseCaches(false);
      http.setConnectTimeout(1800);
      boolean incoming = path.equals("incoming");
      if (incoming) {
        pendingWait = http;
        http.setRequestProperty("X-WearDots-Cache", "recent-v1");
      }
      http.setReadTimeout(incoming ? 98500 : method.equals("DELETE") ? 13000 : 2300);
      http.setRequestMethod(method);
      http.setRequestProperty("Authorization", "Bearer " + token);
      if (header != null) http.setRequestProperty(header, value);
      if (path.equals("sessions") && target != null)
        http.setRequestProperty("X-WearDots-Target", target);
      if (data != null) {
        http.setDoOutput(true);
        http.setRequestProperty("Content-Type", type);
        http.setFixedLengthStreamingMode(data.length);
        try (OutputStream out = http.getOutputStream()) {
          out.write(data);
        }
      }
      int code = http.getResponseCode();
      if (method.equals("GET")) {
        if (code == 401 || code == 403) throw new Preflight.Rejected();
        if (code != 200) throw new Preflight.BadReply();
      }
      if (code == 401)
        throw new HttpFailure(
            code, Words.say("Check Mac pairing", "Revisa el emparejamiento con el Mac"));
      if (code == 202 && method.equals("DELETE"))
        throw new HttpFailure(
            code, Words.say("Check hang-up in Chrome", "Cierre sin confirmar en Chrome"));
      if (code == 412)
        throw new HttpFailure(
            code,
            Words.say(
                "The call changed. Check again",
                "Cambió la llamada en el Mac. Vuelve a comprobar"));
      if (code == 409)
        throw new HttpFailure(
            code,
            path.equals("sessions")
                ? Words.say("Call in progress on Mac", "Ya hay una llamada en el Mac")
                : Words.say("Audio lost sync", "El audio perdió la sincronía"));
      if (code == 404 || code == 410)
        throw new HttpFailure(code, Words.say("Call ended on Mac", "La sesión terminó en el Mac"));
      if (code == 204) return new JSONObject();
      if (code != 200 && code != 201)
        throw new HttpFailure(code, Words.say("Mac response ", "El Mac respondió ") + code);
      try (InputStream in = http.getInputStream()) {
        return new JSONObject(read(in));
      }
    } finally {
      pendingWait = null;
      http.disconnect();
    }
  }

  void cancelWait() {
    HttpsURLConnection http = pendingWait;
    if (http != null)
      try {
        http.disconnect();
      } catch (RuntimeException ignored) {
      }
  }

  JSONObject incoming(String cursor) throws Exception {
    return request("incoming", "GET", null, null, "X-WearDots-Cursor", cursor);
  }

  JSONObject history(String version) throws Exception {
    return request("chat", "GET", null, null, "X-WearDots-History", version);
  }

  String send(String text, String id, String destination) throws Exception {
    JSONObject json = new JSONObject().put("id", id).put("target", destination).put("text", text);
    return request(
            "chat",
            "POST",
            "application/json",
            json.toString().getBytes(StandardCharsets.UTF_8),
            null,
            null)
        .getString("state");
  }

  String receipt(String id) throws Exception {
    if (!id.matches("[a-f0-9-]{36}"))
      throw new IOException(Words.say("Invalid code", "Código inválido"));
    return request("chat/" + id, "GET", null, null, null, null).getString("state");
  }

  Preflight.Offer checkLink() {
    Network before = wifi.get();
    if (before == null) return Preflight.Offer.unavailable(Preflight.Link.WIFI_CHANGED);
    try {
      JSONObject reply = request("readiness", "GET", null, null, null, null);
      if (!before.equals(wifi.get()))
        return Preflight.Offer.unavailable(Preflight.Link.WIFI_CHANGED);
      return Preflight.Offer.read(
          reply.opt("state"), reply.opt("test"), reply.opt("target"), reply.opt("reason"));
    } catch (Exception e) {
      return Preflight.Offer.unavailable(Preflight.failure(e, before.equals(wifi.get())));
    }
  }

  // The home screen and diagnostics share the same bounded, read-only GET.
  static Preflight.Offer offer(Context context) {
    try (Gateway g = new Gateway(context, null)) {
      return g.checkLink();
    } catch (WifiTimeout e) {
      return Preflight.Offer.unavailable(Preflight.Link.WIFI_MISSING);
    } catch (Exception e) {
      return Preflight.Offer.unavailable(Preflight.Link.SETUP);
    }
  }

  static Preflight.Link inspect(Context context) {
    return offer(context).link;
  }

  @Override
  public void checkReady() throws Exception {
    Preflight.Offer current = checkLink();
    if (!current.canStart()) throw new IOException(current.link.summary);
    if (!current.target.equals(target))
      throw new IOException(
          Words.say("Destination changed. Check again", "Cambió el destino. Vuelve a comprobar"));
  }

  // Exactly one POST. Only an interruption of transport may replay the same operation.
  private JSONObject post(String path, String type, byte[] data, String header, String key)
      throws Exception {
    try {
      return request(path, "POST", type, data, header, key);
    } catch (HttpFailure e) {
      throw e;
    } catch (SSLException e) {
      throw new IOException(
          Words.say("Check the Mac certificate", "Revisa el certificado del Mac"), e);
    } catch (IOException e) {
      throw new CallAttempt.Retryable(e);
    }
  }

  @Override
  public void dial() throws Exception {
    if (target == null)
      throw new IOException(Words.say("Check the call again", "Vuelve a comprobar la llamada"));
    if (dialKey == null) dialKey = UUID.randomUUID().toString();
    byte[] data = "{\"mode\":\"call\"}".getBytes(StandardCharsets.UTF_8);
    String id =
        post("sessions", "application/json", data, "X-WearDots-Dial", dialKey).getString("id");
    if (!id.matches("[A-Za-z0-9_-]{1,100}"))
      throw new IOException(Words.say("Invalid session", "Sesión inválida"));
    session = "sessions/" + id;
  }

  @Override
  public CallAttempt.Reply exchange(byte[] pcm) throws Exception {
    JSONObject reply =
        post(
            session,
            "application/octet-stream",
            pcm,
            "X-WearDots-Sequence",
            Long.toString(sequence));
    sequence++;
    CallAttempt.Signal signal = CallAttempt.Signal.NONE;
    List<Event> signals = new ArrayList<>();
    JSONArray events = reply.getJSONArray("events");
    for (int n = 0; n < events.length(); n++) {
      String event = events.getString(n);
      if (event.startsWith("error")) throw new IOException(translated(event));
      switch (event) {
        case "requested":
          if (Preflight.Offer.LOCAL.equals(target))
            throw new IOException(
                Words.say("Local test unconfirmed", "Prueba local sin confirmar"));
          if (signal == CallAttempt.Signal.NONE) signal = CallAttempt.Signal.REQUESTED;
          break;
        case "connected":
          signal = CallAttempt.Signal.CONNECTED;
          break;
        case "fixture":
          if (!Preflight.Offer.LOCAL.equals(target))
            throw new IOException(Words.say("Mac mode changed", "Cambió el modo del Mac"));
          fixtureSeen = true;
          signals.add(Event.FIXTURE);
          break;
        case "speaking":
          signals.add(Event.SPEAKING);
          break;
        case "listening":
          signals.add(Event.LISTENING);
          break;
      }
    }
    if (Preflight.Offer.LOCAL.equals(target)
        && signal == CallAttempt.Signal.CONNECTED
        && !fixtureSeen)
      throw new IOException(Words.say("Local test unconfirmed", "Prueba local sin confirmar"));
    List<byte[]> audio = new ArrayList<>();
    JSONArray chunks = reply.getJSONArray("audio");
    for (int n = 0; n < chunks.length(); n++)
      audio.add(Base64.decode(chunks.getString(n), Base64.DEFAULT));
    return new CallAttempt.Reply(signal, signals, audio);
  }

  private String translated(String event) {
    if (event.equals("error:output_busy"))
      return Words.say("Pause Chrome audio", "Pausa el audio de Chrome");
    if (event.equals("error:output_unavailable"))
      return Words.say("Couldn’t mute Chrome", "No se pudo silenciar Chrome");
    if (event.equals("error:input_update"))
      return Words.say("Reload WearDots in Chrome", "Recarga WearDots en Chrome");
    if (event.equals("error:input_busy"))
      return Words.say("Mac microphone busy", "Micrófono del Mac ocupado");
    if (event.equals("error:input_changed"))
      return Words.say("Audio input changed", "Cambió la entrada de audio");
    if (event.startsWith("error:input_"))
      return Words.say("Check BlackHole on the Mac", "Revisa BlackHole en el Mac");
    if (event.equals("error:target_changed"))
      return Words.say("Chrome session changed", "Cambió la sesión de Chrome");
    if (event.equals("error:request_unconfirmed"))
      return Words.say("Request unconfirmed", "Solicitud sin confirmar");
    if (event.contains("BlackHole"))
      return Words.say("Chrome used another mic", "Chrome usó otro micrófono");
    if (event.contains("打开 Chrome"))
      return Words.say(
          "Open your dot and enable WearDots in Chrome", "Abre tu dot y activa WearDots en Chrome");
    if (event.contains("先结束"))
      return Words.say(
          "End the active call on the Mac first", "Termina primero la llamada activa en el Mac");
    return Words.say(
        "Check the call in Chrome and Mac audio", "Revisa la llamada en Chrome y el audio del Mac");
  }

  private void hangup(String path) throws Exception {
    for (int attempt = 0; ; attempt++) {
      try {
        request(path, "DELETE", null, null, null, null);
        return;
      } catch (HttpFailure e) {
        if (e.code == 404) return;
        throw e;
      } catch (SSLException e) {
        throw e;
      } catch (IOException e) {
        if (attempt == 1) throw e;
        SystemClock.sleep(300);
      }
    }
  }
}
