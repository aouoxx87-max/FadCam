package com.fadcam.fadrec.cast;

import android.content.Context;
import android.net.*;
import java.io.IOException;
import java.net.*;
import java.util.*;

/** Numeric endpoints only. Socket binding is per socket, never per process. */
final class WifiRoute {
  final Network network;
  final Inet4Address source, peer;
  final String iface;
  final int prefix;
  private final ConnectivityManager cm;
  private final SharedWifiInterfaces shared;
  private final long tetherRevision;
  private final int ifindex;
  private ConnectivityManager.NetworkCallback watch;
  private volatile boolean invalidated;
  private WifiRoute(ConnectivityManager cm, Network n, Inet4Address src,
                    Inet4Address dst, String iface, int prefix,
                    SharedWifiInterfaces shared) {
    this.shared = shared;
    tetherRevision = shared.revision;
    ifindex = android.system.Os.if_nametoindex(iface);
    this.cm = cm;
    network = n;
    source = src;
    peer = dst;
    this.iface = iface;
    this.prefix = prefix;
  }
  static boolean isPrivate(byte[] b) {
    return b.length == 4 &&
        (b[0] == 10 || (b[0] & 255) == 172 && (b[1] & 240) == 16 ||
         (b[0] & 255) == 192 && (b[1] & 255) == 168);
  }
  static boolean onLink(Inet4Address a, Inet4Address b, int bits) {
    if (!isPrivate(a.getAddress()) || !isPrivate(b.getAddress()) || bits < 1 ||
        bits > 30 || a.equals(b))
      return false;
    long x = number(a), y = number(b), host = (1L << (32 - bits)) - 1;
    return ((x ^ y) & ~host) == 0 && (x & host) != 0 && (x & host) != host &&
        (y & host) != 0 && (y & host) != host;
  }
  private static long number(InetAddress addr) {
    long x = 0;
    for (byte b : addr.getAddress())
      x = (x << 8) | (b & 255);
    return x;
  }
  static WifiRoute select(Context ctx, byte[] dst, SharedWifiInterfaces shared)
      throws IOException {
    if (android.os.Build.VERSION.SDK_INT < 29)
      throw new IOException(
          "No verified per-socket direct binding on this release");
    if (!isPrivate(dst))
      throw new IOException("Invalid LAN address");
    var cm = ctx.getSystemService(ConnectivityManager.class);
    return select(cm, (Inet4Address)InetAddress.getByAddress(dst), shared);
  }
  private static WifiRoute select(ConnectivityManager cm, Inet4Address dst,
                                  SharedWifiInterfaces shared)
      throws IOException {
    WifiRoute result = null;
    for (Network n : cm.getAllNetworks()) {
      NetworkCapabilities cap = cm.getNetworkCapabilities(n);
      LinkProperties lp = cm.getLinkProperties(n);
      if (cap != null && cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
        throw new IOException("VPN active");
      if (cap == null ||
          !cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
          !cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) ||
          cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
          lp == null || lp.getHttpProxy() != null ||
          lp.getInterfaceName() == null)
        continue;
      int longest = -1;
      boolean direct = false;
      for (RouteInfo r : lp.getRoutes())
        if (r.matches(dst)) {
          int p = r.getDestination().getPrefixLength();
          if (p < longest)
            continue;
          boolean ok = !r.hasGateway() &&
                       lp.getInterfaceName().equals(r.getInterface()) &&
                       (android.os.Build.VERSION.SDK_INT < 33 ||
                        r.getType() == RouteInfo.RTN_UNICAST);
          direct = (p == longest ? direct && ok : ok);
          longest = p;
        }
      if (!direct || longest <= 0)
        continue;
      for (LinkAddress la : lp.getLinkAddresses())
        if (la.getAddress() instanceof Inet4Address src &&
            onLink(src, dst, la.getPrefixLength())) {
          if (result != null)
            throw new IOException("Ambiguous local link");
          result = new WifiRoute(cm, n, src, dst, lp.getInterfaceName(),
                                 la.getPrefixLength(), shared);
        }
    }
    for (String name : shared.names) {
      NetworkInterface nic = NetworkInterface.getByName(name);
      if (nic == null || !nic.isUp() || nic.isLoopback() ||
          nic.isPointToPoint())
        continue;
      for (InterfaceAddress la : nic.getInterfaceAddresses()) {
        if (la.getAddress() instanceof Inet4Address src &&
            onLink(src, dst, la.getNetworkPrefixLength())) {
          if (result != null)
            throw new IOException("Ambiguous Wi-Fi and hotspot routes");
          result = new WifiRoute(cm, null, src, dst, name,
                                 la.getNetworkPrefixLength(), shared);
        }
      }
    }
    if (result == null)
      throw new IOException(
          "No provable direct Wi-Fi route (including hotspot)");
    return result;
  }
  void guard(Runnable invalid) {
    if (watch != null || invalidated)
      throw new IllegalStateException();
    Runnable check = () -> {
      if (invalidated)
        return;
      try {
        verify();
      } catch (Exception changed) {
        invalidated = true;
        invalid.run();
      }
    };
    watch = new ConnectivityManager.NetworkCallback() {
      @Override
      public void onAvailable(Network n) {
        check.run();
      }
      @Override
      public void onLost(Network n) {
        check.run();
      }
      @Override
      public void onCapabilitiesChanged(Network n, NetworkCapabilities c) {
        check.run();
      }
      @Override
      public void onLinkPropertiesChanged(Network n, LinkProperties p) {
        check.run();
      }
    };
    cm.registerNetworkCallback(
        new NetworkRequest.Builder().clearCapabilities().build(), watch,
        new android.os.Handler(android.os.Looper.getMainLooper()));
    shared.onChange = check;
  }
  boolean active() { return !invalidated; }
  boolean canRecover() {
    return !invalidated && ifindex > 0 &&
        android.system.Os.if_nametoindex(iface) == ifindex &&
        (network != null || tetherRevision > 0 &&
                                shared.revision == tetherRevision &&
                                shared.names.contains(iface));
  }
  void closeWatch() {
    invalidated = true;
    if (watch != null) {
      try {
        cm.unregisterNetworkCallback(watch);
      } catch (RuntimeException ignored) {
      }
      watch = null;
    }
    shared.close();
  }
  void verify() throws IOException {
    if (ifindex <= 0 || android.system.Os.if_nametoindex(iface) != ifindex ||
        invalidated || network == null && tetherRevision != shared.revision)
      throw new IOException("Original link no longer provable");
    WifiRoute live = select(cm, peer, shared);
    if (!Objects.equals(network, live.network) || !source.equals(live.source) ||
        !iface.equals(live.iface) || prefix != live.prefix)
      throw new IOException("Wi-Fi changed");
  }
  void connect(Socket socket, int port) throws IOException {
    verify();
    if (network != null)
      network.bindSocket(socket);
    socket.bind(new InetSocketAddress(source, 0));
    // API 29+ fromSocket duplicates rather than sharing ownership of the
    // descriptor.
    if (android.os.Build.VERSION.SDK_INT < 29)
      throw new IOException("No verified per-socket direct-route binding");
    try (var dup = android.os.ParcelFileDescriptor.fromSocket(socket)) {
      if (dup == null)
        throw new IOException("No bound socket");
      var fd = dup.getFileDescriptor();
      android.system.Os.setsockoptInt(fd, android.system.OsConstants.SOL_SOCKET,
                                      android.system.OsConstants.SO_DONTROUTE,
                                      1);
      if (network == null) {
        // Linux UAPI SO_BINDTOIFINDEX (62), not a hidden Android method. No
        // fallback if denied.
        int index = android.system.Os.if_nametoindex(iface);
        if (index <= 0)
          throw new IOException("Missing hotspot interface");
        android.system.Os.setsockoptInt(
            fd, android.system.OsConstants.SOL_SOCKET, 62, index);
      }
    } catch (android.system.ErrnoException e) {
      throw new IOException("Cannot confine socket to this local route", e);
    }
    verify();
    socket.connect(new InetSocketAddress(peer, port), 4000);
    verify();
    if (!socket.getLocalAddress().equals(source) ||
        !socket.getInetAddress().equals(peer))
      throw new IOException("Endpoint changed");
  }
}
