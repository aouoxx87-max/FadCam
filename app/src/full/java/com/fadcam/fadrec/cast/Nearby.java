package com.fadcam.fadrec.cast;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Context;
import android.os.*;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.*;

/**
 * No scan callbacks outlive the visible sheet. Never connect until the user
 * picks a row.
 */
@SuppressLint("MissingPermission")
final class Nearby implements AutoCloseable {
  static UUID uuid(int n) {
    return UUID.fromString(String.format(
        Locale.ROOT, "2175fa30-92fe-4d48-9cc8-da36176ea1%02d", n));
  }
  interface Events {
    void found(BluetoothDevice device, int rssi);
    void scanEnded();
    void failed(String reason);
    void ready(Ticket t, WifiRoute route, byte[] attempt);
  }
  static final class Ticket {
    final byte[] id, pin, addr;
    final int port;
    final long expires;
    Ticket(byte[] b) throws IOException {
      if (b == null || b.length != 56 || b[0] != 1 || (b[55] & 255) < 1 ||
          (b[55] & 255) > 60)
        throw new IOException();
      id = Arrays.copyOfRange(b, 1, 17);
      addr = Arrays.copyOfRange(b, 17, 21);
      port = (b[21] & 255) * 256 + (b[22] & 255);
      if (port == 0 || !WifiRoute.isPrivate(addr))
        throw new IOException();
      pin = Arrays.copyOfRange(b, 23, 55);
      expires = SystemClock.elapsedRealtime() + 1000L * (b[55] & 255);
    }
  }
  private final Context ctx;
  private final Events events;
  private final Handler main = new Handler(Looper.getMainLooper());
  private BluetoothLeScanner scanner;
  private BluetoothGatt gatt;
  private PhoneIdentity identity;
  private boolean closed, scanning;
  private BluetoothGattCharacteristic write, receipt;
  private Ticket ticket;
  private WifiRoute route;
  private byte[] attempt, claim;
  private int sent, mtu = 23;
  private final SharedWifiInterfaces shared;
  Nearby(Context ctx, Events events, SharedWifiInterfaces shared) {
    this.shared = shared;
    this.ctx = ctx;
    this.events = events;
  }
  private final ScanCallback scan = new ScanCallback() {
    @Override
    public void onScanResult(int type, ScanResult r) {
      if (scanning && !closed)
        events.found(r.getDevice(), r.getRssi());
    }
    @Override
    public void onScanFailed(int code) {
      if (scanning && !closed)
        fail("Bluetooth scan failed (" + code + "). Wait and retry.");
    }
  };
  private final Runnable scanEnd = this::finishScan;
  private void finishScan() {
    if (scanning && !closed) {
      stopScan();
      events.scanEnded();
    }
  }
  void scan() {
    try {
      var mgr = ctx.getSystemService(BluetoothManager.class);
      var adapter = mgr == null ? null : mgr.getAdapter();
      if (adapter == null || !adapter.isEnabled()) {
        fail("Bluetooth unavailable or off. Enable it and retry.");
        return;
      }
      scanner = adapter.getBluetoothLeScanner();
      if (scanner == null) {
        fail("Bluetooth scanning unavailable.");
        return;
      }
      scanning = true;
      scanner.startScan(
          Collections.singletonList(new ScanFilter.Builder()
                                        .setServiceUuid(new ParcelUuid(uuid(1)))
                                        .build()),
          new ScanSettings.Builder()
              .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
              .build(),
          scan);
      main.postDelayed(scanEnd, 15000);
    } catch (RuntimeException e) {
      fail("Nearby permission unavailable. Check system settings.");
    }
  }
  void select(BluetoothDevice device, PhoneIdentity id) {
    try {
      stopScan();
      if (closed || gatt != null)
        return;
      identity = id;
      gatt = device.connectGatt(ctx, false, callbacks,
                                BluetoothDevice.TRANSPORT_LE);
      if (gatt == null)
        throw new IllegalStateException();
      main.postDelayed(() -> {
        if (!closed)
          fail("Nearby exchange timed out. Retry discovery.");
      }, 55000);
    } catch (RuntimeException e) {
      fail("Cannot connect to this receiver over Bluetooth.");
    }
  }
  void stopScan() {
    main.removeCallbacks(scanEnd);
    if (scanning) {
      scanning = false;
      try {
        scanner.stopScan(scan);
      } catch (RuntimeException ignored) {
      }
    }
  }
  @Override
  public void close() {
    closed = true;
    stopScan();
    main.removeCallbacksAndMessages(null);
    if (gatt != null) {
      try {
        gatt.close();
      } catch (RuntimeException ignored) {
      }
      gatt = null;
    }
  }
  private void fail(String why) {
    close();
    events.failed(why);
  }
  private interface Work {
    void run() throws Exception;
  }
  private void handle(BluetoothGatt g, int status, Work action) {
    main.post(() -> {
      if (closed || g != gatt)
        return;
      try {
        if (status != BluetoothGatt.GATT_SUCCESS)
          throw new IOException();
        action.run();
      } catch (Exception e) {
        fail("Nearby exchange refused or no provable direct Wi-Fi route. " +
             "Join the same Wi-Fi, disable VPN, and retry.");
      }
    });
  }
  private final BluetoothGattCallback callbacks = new BluetoothGattCallback() {
    @Override
    public void onConnectionStateChange(BluetoothGatt g, int s, int state) {
      handle(g, s, () -> {
        if (state != BluetoothProfile.STATE_CONNECTED || !g.discoverServices())
          throw new IOException();
      });
    }
    @Override
    public void onServicesDiscovered(BluetoothGatt g, int s) {
      handle(g, s, () -> {
        var service = g.getService(uuid(1));
        if (service == null)
          throw new IOException();
        var read = service.getCharacteristic(uuid(2));
        write = service.getCharacteristic(uuid(3));
        receipt = service.getCharacteristic(uuid(4));
        if (read == null || write == null || receipt == null ||
            !g.readCharacteristic(read))
          throw new IOException();
      });
    }
    @Override
    public void onMtuChanged(BluetoothGatt g, int size, int s) {
      if (s == BluetoothGatt.GATT_SUCCESS)
        handle(g, s, () -> mtu = Math.max(23, Math.min(517, size)));
    }
    @Override
    public void onCharacteristicRead(BluetoothGatt g,
                                     BluetoothGattCharacteristic c, int s) {
      byte[] b = c.getValue();
      read(g, c, s, b == null ? null : b.clone());
    }
    @Override
    public void onCharacteristicRead(
        BluetoothGatt g, BluetoothGattCharacteristic c, byte[] b, int s) {
      read(g, c, s, b.clone());
    }
    @Override
    public void onCharacteristicWrite(BluetoothGatt g,
                                      BluetoothGattCharacteristic c, int s) {
      handle(g, s, () -> {
        if (c != write)
          throw new IOException();
        send();
      });
    }
  };
  private void read(BluetoothGatt g, BluetoothGattCharacteristic c, int status,
                    byte[] b) {
    handle(g, status, () -> {
      if (c.getUuid().equals(uuid(2)) && ticket == null) {
        ticket = new Ticket(b);
        route = WifiRoute.select(ctx, ticket.addr, shared);
        attempt = PairWire.random(32);
        claim = java.nio.ByteBuffer.allocate(68)
                    .put(route.source.getAddress())
                    .put(identity.pin)
                    .put(attempt)
                    .array();
        send();
      } else if (c == receipt && sent == 68 &&
                 SystemClock.elapsedRealtime() < ticket.expires && b != null &&
                 b.length == 48 &&
                 MessageDigest.isEqual(ticket.id, Arrays.copyOf(b, 16)) &&
                 MessageDigest.isEqual(PairWire.digest(claim),
                                       Arrays.copyOfRange(b, 16, 48))) {
        close();
        events.ready(ticket, route, attempt);
      } else
        throw new IOException();
    });
  }
  private void send() throws IOException {
    if (SystemClock.elapsedRealtime() >= ticket.expires)
      throw new IOException();
    if (sent == claim.length) {
      if (!gatt.readCharacteristic(receipt))
        throw new IOException();
      return;
    }
    int n = Math.min(claim.length - sent, mtu - 3 - 19);
    byte[] b = java.nio.ByteBuffer.allocate(19 + n)
                   .put(ticket.id)
                   .putShort((short)68)
                   .put((byte)sent)
                   .put(claim, sent, n)
                   .array();
    sent += n;
    if (Build.VERSION.SDK_INT >= 33) {
      if (gatt.writeCharacteristic(
              write, b, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) !=
          BluetoothStatusCodes.SUCCESS)
        throw new IOException();
    } else {
      write.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
      write.setValue(b);
      if (!gatt.writeCharacteristic(write))
        throw new IOException();
    }
  }
}
