package com.fadcam.fadrec.cast;

import com.fadcam.BuildConfig;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.NetworkInterface;
import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * Epoch-scoped binding to one explicit build-selected ABI. Fixture and screen
 * use distinct libraries, exporters, versions, policies and native operations.
 */
final class PionEpoch implements AutoCloseable {
  private final Method op, close, push;
  final boolean screen;
  private final WifiRoute selected;
  private volatile long h;
  PionEpoch(SessionChannel channel, String sessionId, int epoch, boolean screen,
            String profile, boolean snapshots) throws Exception {
    this.screen = screen;
    selected = channel.route;
    if (screen ? !BuildConfig.FADCAST_SCREEN_INTERNAL
               : !BuildConfig.FADCAST_PION_PROBE)
      throw new IOException("Not a verification build");
    Class<?> api =
        Class.forName(screen ? "com.fadcam.fadrec.cast.screen.ScreenNative"
                             : "com.fadcam.fadrec.cast.probe.PionProbe");
    api.getMethod("load").invoke(null);
    op = api.getMethod("op", long.class, int.class, byte[].class, byte[].class);
    push = screen ? api.getMethod("push", long.class, long.class, byte[].class)
                  : null;
    close = api.getMethod("close", long.class);
    WifiRoute r = channel.route;
    r.verify();
    var nic = NetworkInterface.getByName(r.iface);
    if (nic == null)
      throw new IOException();
    byte[] key = channel.export(screen ? "EXPORTER-FadCast-Screen-v1"
                                       : "EXPORTER-FadCast-Probe-v1"),
           cfg = ByteBuffer.allocate(144)
                     .put((byte)(screen ? 2 : 1))
                     .put((byte)0)
                     .put((byte)r.prefix)
                     .put(screen ? policy(profile, snapshots) : (byte)0)
                     .put(r.source.getAddress())
                     .put(r.peer.getAddress())
                     .putInt(nic.getIndex())
                     .putLong(r.network == null ? 0
                                                : r.network.getNetworkHandle())
                     .putLong(epoch)
                     .put(PairWire.unhex(sessionId, 16))
                     .put(channel.phone)
                     .put(channel.mac)
                     .put(key)
                     .array();
    try {
      h = (Long)api.getMethod("reserve", byte[].class)
              .invoke(null, (Object)cfg);
      if (h == 0)
        throw new IOException();
    } finally {
      Arrays.fill(cfg, (byte)0);
      Arrays.fill(key, (byte)0);
    }
  }
  byte[] call(int command, byte[] input, int capacity) throws Exception {
    if (h == 0)
      throw new IOException();
    byte[] out = new byte[capacity];
    int n = (Integer)op.invoke(null, h, command, input, out);
    if (n < 0 || n > capacity)
      throw new IOException("Confined probe rejected operation");
    return Arrays.copyOf(out, n);
  }
  static byte policy(String profile, boolean shots) throws IOException {
    int code = switch (profile) {
      case "auto" -> 1;
      case "720p30" -> 2;
      case "1080p30" -> 3;
      case "720p15" -> 4;
      default -> throw new IOException("Invalid screen profile");
    };
    return (byte)(code | (shots ? 128 : 0));
  }
  boolean hasBoundPath() {
    try {
      return screen && call(17, null, 1).length == 1;
    } catch (Exception e) {
      return false;
    }
  }
  void push(long pts, byte[] au) throws Exception {
    long id = h;
    if (!screen || !selected.active() || id == 0 ||
        ((Integer)push.invoke(null, id, pts, au)) != 0)
      throw new IOException("Screen send blocked");
  }
  public void close() {
    if (h == 0)
      return;
    long id = h;
    h = 0;
    try {
      close.invoke(null, id);
    } catch (ReflectiveOperationException ignored) {
    }
  }
}
