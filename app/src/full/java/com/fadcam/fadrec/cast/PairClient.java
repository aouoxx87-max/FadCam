package com.fadcam.fadrec.cast;

import android.os.SystemClock;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import org.conscrypt.Conscrypt;
import org.json.JSONObject;

/**
 * Single-use authenticated pairing; deliberately cannot create a projection or
 * RTC socket.
 */
final class PairClient implements AutoCloseable {
  interface Prompt {
    void compare(String digits);
  }
  private final CountDownLatch answer = new CountDownLatch(1);
  private final Socket raw = new Socket(Proxy.NO_PROXY);
  private volatile boolean closed, yes, remember;
  private String id;
  private int seq;
  private WifiRoute route;
  private DataInputStream in;
  private DataOutputStream out;
  synchronized void decide(boolean match, boolean save) {
    if (closed || answer.getCount() == 0)
      return;
    yes = match;
    remember = save;
    answer.countDown();
    if (!match)
      close();
  }
  @Override
  public synchronized void close() {
    closed = true;
    answer.countDown();
    try {
      raw.close();
    } catch (IOException ignored) {
    }
  }
  record Result(SessionChannel channel, boolean remember) {}
  Result pair(PhoneIdentity phone, Nearby.Ticket t, WifiRoute r, byte[] attempt,
              boolean known, Prompt prompt) throws Exception {
    route = r;
    id = PairWire.hex(t.id);
    byte[] exported = null, nonce = PairWire.random(32);
    boolean transferred = false;
    try {
      if (closed || SystemClock.elapsedRealtime() >= t.expires)
        throw new IOException();
      r.connect(raw, t.port);
      SSLContext ctx = SSLContext.getInstance("TLS", Conscrypt.newProvider());
      ctx.init(new KeyManager[] {phone},
               new TrustManager[] {PhoneIdentity.verifier(t.pin)}, null);
      SSLSocket tls = (SSLSocket)ctx.getSocketFactory().createSocket(
          raw, r.peer.getHostAddress(), t.port, true);
      {
        tls.setEnabledProtocols(new String[] {"TLSv1.3"});
        tls.setSoTimeout(8000);
        Conscrypt.setUseSessionTickets(tls, false);
        Conscrypt.setApplicationProtocols(tls, new String[] {"fadcast/1"});
        tls.startHandshake();
        if (closed || SystemClock.elapsedRealtime() >= t.expires ||
            !"TLSv1.3".equals(tls.getSession().getProtocol()) ||
            !"fadcast/1".equals(Conscrypt.getApplicationProtocol(tls)))
          throw new IOException("Binding unavailable");
        exported = Conscrypt.exportKeyingMaterial(
            tls, "EXPORTER-FadCast-Pair-v1", new byte[0], 32);
        if (exported == null || exported.length != 32)
          throw new IOException("Exporter unavailable");
        in = new DataInputStream(tls.getInputStream());
        out = new DataOutputStream(tls.getOutputStream());
        JSONObject h = exchange("HELLO",
                                new JSONObject()
                                    .put("role", "phone")
                                    .put("attemptId", PairWire.hex(attempt))
                                    .put("keyId", PairWire.hex(phone.pin))
                                    .put("known", known),
                                "role", "attemptId", "keyId", "known");
        if (!"mac".equals(h.get("role")) ||
            !PairWire.hex(attempt).equals(h.get("attemptId")) ||
            !PairWire.hex(t.pin).equals(h.get("keyId")) ||
            !(h.get("known") instanceof Boolean))
          throw new IOException();
        boolean save = false;
        if (!(known && h.getBoolean("known"))) {
          var wire = new PairWire(t.id, phone.pin, t.pin, attempt);
          byte[] commit = value("PAIR_COMMIT", wire.commit("phone", nonce));
          byte[] mac = value("PAIR_REVEAL", nonce);
          if (!MessageDigest.isEqual(commit, wire.commit("mac", mac)))
            throw new IOException("Commitment mismatch");
          prompt.compare(wire.digits(exported, nonce, mac));
          if (!answer.await(60, TimeUnit.SECONDS) || closed || !yes)
            throw new IOException("Not confirmed");
          tls.setSoTimeout(60000);
          JSONObject p = exchange(
              "PAIR_CONFIRM",
              new JSONObject().put("match", true).put("remember", remember),
              "match", "remember");
          if (!Boolean.TRUE.equals(p.get("match")) ||
              !(p.get("remember") instanceof Boolean) || closed)
            throw new IOException("Not confirmed");
          save = remember;
        }
        SessionChannel channel =
            new SessionChannel(raw, tls, id, seq, r, phone, t.pin, t.port);
        transferred = true;
        return new Result(channel, save);
      }
    } finally {
      if (exported != null)
        Arrays.fill(exported, (byte)0);
      Arrays.fill(nonce, (byte)0);
      if (!transferred)
        close();
    }
  }
  private byte[] value(String type, byte[] data) throws Exception {
    return PairWire.unhex(
        (String)exchange(
            type, new JSONObject().put("value", PairWire.hex(data)), "value")
            .get("value"),
        32);
  }
  private JSONObject exchange(String type, JSONObject body, String... keys)
      throws Exception {
    route.verify();
    if (closed)
      throw new IOException();
    seq++;
    String req = id + ":" + seq;
    JSONObject e = new JSONObject()
                       .put("type", type)
                       .put("v", 1)
                       .put("epoch", 0)
                       .put("sessionId", JSONObject.NULL)
                       .put("connectionId", id)
                       .put("seq", seq)
                       .put("requestId", req)
                       .put("payload", body);
    byte[] b = PairWire.text(e.toString());
    out.writeInt(b.length);
    out.write(b);
    out.flush();
    int len = in.readInt();
    if (len < 1 || len > 262144)
      throw new IOException();
    byte[] reply = new byte[len];
    in.readFully(reply);
    route.verify();
    JSONObject x = new JSONObject(StandardCharsets.UTF_8.newDecoder()
                                      .decode(ByteBuffer.wrap(reply))
                                      .toString());
    if (x.length() != 8 || !Integer.valueOf(1).equals(x.get("v")) ||
        !type.equals(x.get("type")) || !id.equals(x.get("connectionId")) ||
        x.get("sessionId") != JSONObject.NULL ||
        !Integer.valueOf(0).equals(x.get("epoch")) ||
        !Integer.valueOf(seq).equals(x.get("seq")) ||
        !req.equals(x.get("requestId")))
      throw new IOException();
    JSONObject p = x.getJSONObject("payload");
    if (p.length() != keys.length)
      throw new IOException();
    for (String k : keys)
      if (!p.has(k))
        throw new IOException();
    return p;
  }
}
