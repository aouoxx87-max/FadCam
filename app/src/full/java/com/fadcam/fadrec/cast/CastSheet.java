package com.fadcam.fadrec.cast;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.*;
import android.bluetooth.BluetoothDevice;
import android.content.*;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.os.*;
import android.view.*;
import android.widget.*;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;
import com.fadcam.R;
import java.util.*;
import java.util.concurrent.*;

public final class CastSheet extends DialogFragment implements Nearby.Events {
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private final Map<BluetoothDevice, Integer> devices = new LinkedHashMap<>();
  private final Map<BluetoothDevice, Integer> labels = new HashMap<>();
  private static int failures;
  private static long cooldown;
  private LinearLayout body;
  private TextView status;
  private Button scan;
  private Nearby nearby;
  private SharedWifiInterfaces shared;
  private PairClient pair;
  private PhoneSession session;
  private PhoneIdentity identity;
  private SharedPreferences peers;
  private boolean active, asked;
  private int run;
  private AlertDialog comparison;
  private final ActivityResultLauncher<String[]> permission =
      registerForActivityResult(
          new ActivityResultContracts.RequestMultiplePermissions(), result -> {
            if (active && permitted())
              discover();
            else if (status != null)
              status.setText("Nearby access denied. Allow it in system "
                             + "settings, then tap Scan.");
          });
  @Override
  public void onCreate(Bundle saved) {
    super.onCreate(saved);
    peers = requireContext().getSharedPreferences("fadcast_trust_v1",
                                                  Context.MODE_PRIVATE);
  }
  @NonNull
  @Override
  public Dialog onCreateDialog(Bundle state) {
    var ctx = requireContext();
    var box = new LinearLayout(ctx);
    box.setOrientation(LinearLayout.VERTICAL);
    int margin = (int)(16 * getResources().getDisplayMetrics().density);
    box.setPadding(margin, margin, margin, margin);
    status = new TextView(ctx);
    if (com.fadcam.BuildConfig.FADCAST_SCREEN_INTERNAL)
      status.setText("Internal silent screen sharing. Choose a Mac, compare " +
                     "both displays, then approve one invitation and the " +
                     "Android system prompt.");
    else
      status.setText(R.string.fadcast_pair_only);
    box.addView(status);
    scan = button(box, getString(R.string.fadcast_scan), this::requestScan);
    var scroll = new ScrollView(ctx);
    body = new LinearLayout(ctx);
    body.setOrientation(LinearLayout.VERTICAL);
    scroll.addView(body);
    box.addView(scroll);
    var dialog = new AlertDialog.Builder(ctx)
                     .setTitle(R.string.fadcast_to_mac)
                     .setView(box)
                     .setNegativeButton(android.R.string.cancel, null)
                     .create();
    dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    return dialog;
  }
  @Override
  public void onStart() {
    super.onStart();
    active = true;
    var held = PhoneSession.retained();
    if (held != null) {
      session = held;
      session.observe((st, d) -> {
        if (active)
          showSession(st, held.keyId, held.alias, d);
      });
    } else
      list();
  }
  @Override
  public void onStop() {
    active = false;
    if (session != null && session == PhoneSession.retained() &&
        !CastConsent.locked(requireContext())) {
      session.observe(null);
      session = null;
    } else
      cancel();
    super.onStop();
  }
  @Override
  public void onDestroy() {
    io.shutdownNow();
    super.onDestroy();
  }
  private void cancel() {
    run++;
    main.removeCallbacksAndMessages(null);
    if (nearby != null) {
      nearby.close();
      nearby = null;
    }
    if (shared != null) {
      shared.close();
      shared = null;
    }
    if (session != null) {
      var previous = session;
      session = null;
      previous.cancel();
    }
    if (pair != null) {
      pair.close();
      pair = null;
    }
    if (comparison != null) {
      comparison.dismiss();
      comparison = null;
    }
    devices.clear();
    labels.clear();
    if (scan != null)
      scan.setEnabled(true);
  }
  private Button button(LinearLayout l, String title, Runnable action) {
    var b = new Button(requireContext());
    b.setAllCaps(false);
    b.setText(title);
    b.setOnClickListener(v -> action.run());
    l.addView(b);
    return b;
  }
  private String[] permissions() {
    return Build.VERSION.SDK_INT >= 31
        ? new String[] {Manifest.permission.BLUETOOTH_SCAN,
                        Manifest.permission.BLUETOOTH_CONNECT}
        : new String[] {Manifest.permission.ACCESS_FINE_LOCATION};
  }
  private boolean permitted() {
    for (String p : permissions())
      if (requireContext().checkSelfPermission(p) !=
          PackageManager.PERMISSION_GRANTED)
        return false;
    return true;
  }
  private void requestScan() {
    if (SystemClock.elapsedRealtime() < cooldown) {
      status.setText("Too many unsuccessful attempts. Wait five minutes.");
      return;
    }
    if (!permitted()) {
      if (asked &&
          Arrays.stream(permissions())
              .anyMatch(p
                        -> requireContext().checkSelfPermission(p) !=
                                   PackageManager.PERMISSION_GRANTED &&
                               !shouldShowRequestPermissionRationale(p))) {
        status.setText("Allow nearby discovery in app permission settings, "
                       + "then tap Scan.");
        return;
      }
      asked = true;
      permission.launch(permissions());
      return;
    }
    discover();
  }
  private void discover() {
    cancel();
    if (!active)
      return;
    if (Build.VERSION.SDK_INT < 31) {
      LocationManager l =
          requireContext().getSystemService(LocationManager.class);
      boolean on =
          l != null &&
          (Build.VERSION.SDK_INT >= 28
               ? l.isLocationEnabled()
               : android.provider.Settings.Secure.getInt(
                     requireContext().getContentResolver(),
                     android.provider.Settings.Secure.LOCATION_MODE, 0) != 0);
      if (!on) {
        status.setText("Enable system Location for Bluetooth scanning on "
                       + "this Android version.");
        return;
      }
    }
    scan.setEnabled(false);
    status.setText("Searching nearby for 15 seconds…");
    list();
    shared =
        SharedWifiInterfaces.observe(requireContext().getApplicationContext());
    nearby = new Nearby(requireContext().getApplicationContext(), this, shared);
    nearby.scan();
  }
  @Override
  public void found(BluetoothDevice d, int rssi) {
    if (!active)
      return;
    labels.putIfAbsent(d, labels.size() + 1);
    Integer previous = devices.put(d, rssi);
    if (previous == null || Math.abs(previous - rssi) > 5)
      list();
  }
  @Override
  public void scanEnded() {
    scan.setEnabled(true);
    status.setText(
        devices.isEmpty()
            ? "No receiver found. Enable discovery on the Mac and retry."
            : "Select a receiver to pair.");
  }
  @SuppressLint("MissingPermission")
  private void list() {
    if (body == null || !active)
      return;
    body.removeAllViews();
    List<BluetoothDevice> sorted = new ArrayList<>(devices.keySet());
    sorted.sort((a, b) -> Integer.compare(devices.get(b), devices.get(a)));
    for (BluetoothDevice d : sorted) {
      String name = d.getName();
      button(body,
             (name == null ? "Nearby Mac" : name) + " · #" + labels.get(d),
             () -> select(d));
    }
    for (String id : peers.getAll().keySet()) {
      String alias = peers.getString(id, "");
      button(body, alias + " · " + id.substring(0, 6), () -> manage(id, alias));
    }
  }
  private void manage(String id, String alias) {
    cancel();
    list();
    var text = new EditText(requireContext());
    text.setSingleLine(true);
    text.setText(alias);
    new AlertDialog.Builder(requireContext())
        .setTitle("Trusted receiver")
        .setView(text)
        .setPositiveButton("Rename",
                           (d, w) -> {
                             String v = text.getText().toString().trim();
                             if (!v.isEmpty() && v.length() <= 64)
                               peers.edit().putString(id, v).apply();
                             list();
                           })
        .setNeutralButton(
            "Forget",
            (d, w) -> {
              peers.edit().remove(id).apply();
              status.setText(
                  "Forgotten. Both devices must compare numbers next time.");
              list();
            })
        .setNegativeButton(android.R.string.cancel, null)
        .show();
  }
  private void select(BluetoothDevice device) {
    if (nearby == null)
      return;
    nearby.stopScan();
    int generation = ++run;
    scan.setEnabled(false);
    body.removeAllViews();
    status.setText("Reading the selected receiver’s ticket…");
    io.execute(() -> {
      try {
        PhoneIdentity id = PhoneIdentity.open();
        main.post(() -> {
          if (active && generation == run) {
            identity = id;
            nearby.select(device, id);
          }
        });
      } catch (Exception e) {
        main.post(() -> {
          if (generation == run)
            failed("Could not access local pairing identity.");
        });
      }
    });
  }
  @Override
  public void failed(String why) {
    if (!active)
      return;
    cancel();
    status.setText(why);
    list();
  }
  @Override
  public void ready(Nearby.Ticket t, WifiRoute route, byte[] attempt) {
    if (!active)
      return;
    int generation = run;
    var client = new PairClient();
    pair = client;
    String id = PairWire.hex(t.pin);
    boolean known = peers.contains(id);
    status.setText("Authenticating the selected Mac…");
    main.postDelayed(() -> {
      if (run == generation && session == null) {
        client.close();
        failed("Pairing timed out. Start a new scan.");
      }
    }, 60000);
    io.execute(() -> {
      try {
        PairClient.Result result = client.pair(
            identity, t, route, attempt, known, digits -> main.post(() -> {
              if (active && run == generation)
                compare(client, digits);
            }));
        main.post(() -> {
          if (!active || generation != run) {
            result.channel().close();
            return;
          }
          pair = null; // the authenticated socket now belongs to the session
          main.removeCallbacksAndMessages(null);
          failures = 0;
          if (result.remember() && !known)
            peers.edit()
                .putString(id, "Mac · " + id.substring(id.length() - 6))
                .apply();
          String alias =
              peers.getString(id, "Mac · " + id.substring(id.length() - 6));
          shared = null; // The session owns the selected network watch.
          session = new PhoneSession(result.channel(), alias, (s, detail) -> {
            if (active && generation == run)
              showSession(s, id, alias, detail);
          });
        });
      } catch (Exception e) {
        main.post(() -> {
          if (active && run == generation) {
            if (++failures >= 3) {
              cooldown = SystemClock.elapsedRealtime() + 300000;
              failures = 0;
            }
            failed("Pairing declined, timed out, or authentication/route "
                   + "failed. Start discovery again on both devices.");
          }
        });
      }
    });
  }
  private void showSession(PhoneSession.State s, String key, String alias,
                           String detail) {
    body.removeAllViews();
    scan.setEnabled(s == PhoneSession.State.ENDED);
    status.setText(alias + " — " + detail);
    if (s == PhoneSession.State.PAIRED) {
      var shots = new CheckBox(requireContext());
      shots.setText("Allow a snapshot for this invitation (the Mac may "
                    + "otherwise record visible content)");
      body.addView(shots);
      var quality = new Spinner(requireContext());
      quality.setAdapter(new ArrayAdapter<>(
          requireContext(), android.R.layout.simple_spinner_dropdown_item,
          new String[] {"auto", "720p30", "1080p30", "720p15"}));
      body.addView(quality);
      button(body, "Invite for silent screen sharing",
             ()
                 -> session.invite(false, shots.isChecked(),
                                   quality.getSelectedItem().toString()));
      if (com.fadcam.BuildConfig.FADCAST_PION_PROBE)
        button(body, "Invite for numbered verification bars (no screen)",
               () -> session.invite(true, false, "bars30"));
    } else if (s == PhoneSession.State.ACCEPTED ||
               s == PhoneSession.State.SCREEN_READY) {
      button(body,
             s == PhoneSession.State.SCREEN_READY
                 ? "Choose system sharing scope…"
                 : "Start this invitation",
             () -> session.start(requireActivity()));
    } else if (s == PhoneSession.State.BARS || s == PhoneSession.State.SCREEN)
      button(body, "Pause and clear Mac", () -> session.pause());
    else if (s == PhoneSession.State.PAUSED)
      button(body, "Authorize a fresh media epoch", () -> session.resume());
    if (s == PhoneSession.State.SCREEN) {
      for (var q : ProjectionOutput.Profile.values())
        button(body, "Quality: " + q.name(), () -> session.setQuality(q));
    }
    if (s != PhoneSession.State.ENDED && peers.contains(key))
      button(body, "Forget this receiver and disconnect", () -> {
        peers.edit().remove(key).apply();
        session.cancel();
      });
    if (s != PhoneSession.State.ENDED)
      button(body, "End / cancel", () -> session.cancel());
    else
      list();
  }
  private void compare(PairClient client, String digits) {
    var check = new CheckBox(requireContext());
    check.setText("Remember this Mac");
    comparison =
        new AlertDialog.Builder(requireContext())
            .setTitle("Compare on both screens")
            .setMessage(digits)
            .setView(check)
            .setPositiveButton("Numbers match",
                               (d, i) -> {
                                 status.setText("Waiting for the Mac…");
                                 client.decide(true, check.isChecked());
                               })
            .setNegativeButton("Do not match",
                               (d, i) -> client.decide(false, false))
            .setOnCancelListener(d -> client.decide(false, false))
            .create();
    comparison.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    comparison.show();
  }
}
