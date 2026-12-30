package com.fadcam.fadrec.cast;

import android.os.Handler;
import android.os.Looper;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import javax.net.ssl.SSLSocket;
import org.conscrypt.Conscrypt;
import org.json.JSONObject;

/**
 * Ownership of the *same* mutually authenticated, interface-bound socket moves
 * here after pairing.
 */
final class SessionChannel implements AutoCloseable {
  interface Listener {
    void message(String type, String sid, int epoch, JSONObject p)
        throws Exception;
    void lost();
    void invalid();
  }
  final String cid;
  final WifiRoute route;
  final byte[] phone, mac;
  private final java.net.Socket raw;
  private final SSLSocket tls;
  private final DataInputStream in;
  private final DataOutputStream out;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ThreadPoolExecutor writer = new ThreadPoolExecutor(
      1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(16));
  private volatile int rx;
  private int tx;
  int lastRx() { return rx; }
  int lastTx() { return tx; }
  private final PhoneIdentity identity;
  private final int port;
  private volatile boolean closed;
  private Listener listener;
  SessionChannel(java.net.Socket raw, SSLSocket tls, String cid, int last,
                 WifiRoute route, PhoneIdentity identity, byte[] mac, int port)
      throws IOException {
    this.raw = raw;
    this.tls = tls;
    this.cid = cid;
    rx = tx = last;
    this.route = route;
    this.identity = identity;
    this.port = port;
    this.phone = identity.pin.clone();
    this.mac = mac.clone();
    tls.setSoTimeout(0);
    in = new DataInputStream(tls.getInputStream());
    out = new DataOutputStream(tls.getOutputStream());
  }
  // Fresh TLS context, same authenticated key pair, selected Network and
  // listener port. No DNS or ticket reuse.
  SessionChannel reconnect(java.net.Socket socket, long until, String label)
      throws Exception {
    if (!route.canRecover())
      throw new IOException("Cannot prove hotspot incarnation for recovery");
    route.verify();
    route.connect(socket, port);
    int remaining = (int)(until - android.os.SystemClock.elapsedRealtime());
    if (remaining < 1)
      throw new IOException();
    javax.net.ssl.SSLContext ctx =
        javax.net.ssl.SSLContext.getInstance("TLS", Conscrypt.newProvider());
    ctx.init(new javax.net.ssl.KeyManager[] {identity},
             new javax.net.ssl.TrustManager[] {PhoneIdentity.verifier(mac)},
             null);
    SSLSocket t = (SSLSocket)ctx.getSocketFactory().createSocket(
        socket, route.peer.getHostAddress(), port, true);
    t.setEnabledProtocols(new String[] {"TLSv1.3"});
    t.setSoTimeout(Math.min(remaining, 4000));
    Conscrypt.setUseSessionTickets(t, false);
    Conscrypt.setApplicationProtocols(t, new String[] {"fadcast/1"});
    t.startHandshake();
    route.verify();
    if (!"TLSv1.3".equals(t.getSession().getProtocol()) ||
        !"fadcast/1".equals(Conscrypt.getApplicationProtocol(t)))
      throw new IOException();
    byte[] k = Conscrypt.exportKeyingMaterial(t, label, new byte[0], 32);
    if (k == null || k.length != 32)
      throw new IOException();
    try {
      return new SessionChannel(socket, t, ResumeProof.cid(k), 0, route,
                                identity, mac, port);
    } finally {
      java.util.Arrays.fill(k, (byte)0);
    }
  }
  byte[] export(String label) throws IOException {
    route.verify();
    byte[] v = Conscrypt.exportKeyingMaterial(tls, label, new byte[0], 32);
    if (v == null || v.length != 32)
      throw new IOException("Channel binding unavailable");
    return v;
  }
  void start(Listener sink) {
    if (listener != null)
      throw new IllegalStateException();
    listener = sink;
    new Thread(() -> {
      try {
        while (!closed) {
          int n = in.readInt();
          if (n <= 0 || n > 262144)
            throw new IOException();
          byte[] b = new byte[n];
          in.readFully(b);
          route.verify();
          try {
            JSONObject e = new JSONObject(StandardCharsets.UTF_8.newDecoder()
                                              .decode(ByteBuffer.wrap(b))
                                              .toString());
            if (e.length() != 8 || !Integer.valueOf(1).equals(e.get("v")) ||
                !cid.equals(e.get("connectionId")) ||
                !Integer.valueOf(++rx).equals(e.get("seq")) ||
                !(cid + ":mac:" + rx).equals(e.get("requestId")) ||
                !(e.get("epoch") instanceof Integer) ||
                !(e.get("type") instanceof String) ||
                !(e.get("sessionId") instanceof String))
              throw new IOException();
            String sid = e.getString("sessionId"), type = e.getString("type");
            int epoch = e.getInt("epoch");
            if (!sid.matches("[0-9a-f]{32}") || epoch < 1)
              throw new IOException();
            JSONObject p = e.getJSONObject("payload");
            CountDownLatch consumed = new CountDownLatch(1);
            main.post(() -> {
              try {
                if (!closed)
                  sink.message(type, sid, epoch, p);
              } catch (Exception invalid) {
                close();
                sink.invalid();
              } finally {
                consumed.countDown();
              }
            });
            if (!consumed.await(5, TimeUnit.SECONDS))
              throw new IOException();
          } catch (Exception invalid) {
            main.post(() -> {
              if (!closed) {
                close();
                sink.invalid();
              }
            });
            return;
          }
        }
      } catch (Exception error) {
        main.post(this::fail);
      }
    }, "FadCast-TLS-read").start();
  }
  void send(String type, String sid, int epoch, JSONObject p) {
    send(type, sid, epoch, p, false);
  }
  void end(String type, String sid, int epoch, JSONObject p) {
    send(type, sid, epoch, p, true);
    main.postDelayed(this::close, 250);
  }
  private void send(String type, String sid, int epoch, JSONObject p,
                    boolean terminal) {
    if (closed)
      return;
    try {
      int seq = ++tx;
      byte[] b = PairWire.text(new JSONObject()
                                   .put("v", 1)
                                   .put("type", type)
                                   .put("connectionId", cid)
                                   .put("sessionId", sid)
                                   .put("epoch", epoch)
                                   .put("seq", seq)
                                   .put("requestId", cid + ":phone:" + seq)
                                   .put("payload", p)
                                   .toString());
      if (b.length > 262144)
        throw new IOException();
      writer.execute(() -> {
        try {
          route.verify();
          if (closed)
            return;
          out.writeInt(b.length);
          out.write(b);
          out.flush();
          if (terminal)
            close();
        } catch (Exception ex) {
          main.post(this::fail);
        }
      });
    } catch (Exception ex) {
      fail();
    }
  }
  private void fail() {
    if (closed)
      return;
    close();
    if (listener != null)
      listener.lost();
  }
  public synchronized void close() {
    if (closed)
      return;
    closed = true;
    writer.shutdownNow();
    try {
      raw.close();
    } catch (IOException ignored) {
    }
    new Thread(() -> {
      try {
        tls.close();
      } catch (IOException ignored) {
      }
    }, "FadCast-TLS-close").start();
  }
}
