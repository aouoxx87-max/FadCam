package com.fadcam.fadrec.cast;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.projection.*;
import android.os.*;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import com.fadcam.R;
import com.fadcam.fadrec.ProjectionLease;

/**
 * Non-exported, never restartable. No recording pipeline, file, cloud client,
 * audio or input service.
 */
public final class CastProjectionService extends Service {
  private static java.lang.ref.WeakReference<CastProjectionService> live =
      new java.lang.ref.WeakReference<>(null);
  public static final String STATE = "com.fadcam.cast.STATE";
  public static String currentId() {
    var s = live.get();
    return s == null || s.owner == null ? null : s.owner.id;
  }
  public static void stopFromPhone(String id) {
    var s = live.get();
    if (s != null && s.owner != null && s.owner.id.equals(id))
      s.finishSession();
  }
  static final String START = "com.fadcam.cast.START";
  private static final String STOP = "com.fadcam.cast.STOP",
                              PAUSE = "com.fadcam.cast.PAUSE",
                              CHANNEL = "fadcast_screen_v1";
  private static final int NOTICE = 0x4643;
  private final Handler main = new Handler(Looper.getMainLooper());
  private CastConsent.Request owner;
  private ProjectionOutput output;
  private boolean paused, receiverRegistered;
  private android.hardware.display.DisplayManager
      .DisplayListener displayListener;
  private final BroadcastReceiver screenOff = new BroadcastReceiver() {
    @Override
    public void onReceive(Context c, Intent i) {
      finishSession();
    }
  };
  @Override
  public int onStartCommand(Intent cmd, int flags, int startId) {
    String id = cmd == null ? null : cmd.getStringExtra(ProjectionLease.EXTRA),
           action = cmd == null ? null : cmd.getAction();
    if (owner != null) {
      if (owner.id.equals(id)) {
        if (STOP.equals(action))
          finishSession();
        else if (PAUSE.equals(action))
          pause();
      }
      return START_NOT_STICKY;
    }
    if (!START.equals(action) || (owner = CastConsent.consume(id)) == null) {
      stopSelf(startId);
      return START_NOT_STICKY;
    }
    try {
      if (CastConsent.locked(this))
        throw new IllegalStateException("Device locked");
      NotificationManager nm = getSystemService(NotificationManager.class);
      if (Build.VERSION.SDK_INT >= 26)
        nm.createNotificationChannel(new NotificationChannel(
            CHANNEL, "Screen sharing", NotificationManager.IMPORTANCE_LOW));
      ServiceCompat.startForeground(
          this, NOTICE, notice(),
          Build.VERSION.SDK_INT >= 29
              ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
              : 0);
      ContextCompat.registerReceiver(this, screenOff,
                                     new IntentFilter(Intent.ACTION_SCREEN_OFF),
                                     ContextCompat.RECEIVER_NOT_EXPORTED);
      receiverRegistered = true;
      // Capture authority is consumed exactly once, after mediaProjection
      // foregrounding.
      var grant = owner.takeGrant();
      if (grant == null)
        throw new IllegalStateException("Grant missing");
      var wm = getSystemService(WindowManager.class);
      var dm = new DisplayMetrics();
      wm.getDefaultDisplay().getRealMetrics(dm);
      var profile = owner.link.profile();
      var input = owner.link.input();
      if (input == null || profile == null)
        throw new IllegalStateException("No verified sender");
      var mgr = getSystemService(MediaProjectionManager.class);
      MediaProjection mp = mgr.getMediaProjection(Activity.RESULT_OK, grant);
      if (mp == null)
        throw new IllegalStateException("Projection unavailable");
      var request = owner;
      live = new java.lang.ref.WeakReference<>(this);
      output =
          new ProjectionOutput(mp, main, input, dm.widthPixels, dm.heightPixels,
                               dm.densityDpi, profile, this::pause, () -> {
                                 if (owner == request)
                                   finishSession();
                               });
      if (Build.VERSION.SDK_INT < 34) {
        int device = wm.getDefaultDisplay().getDisplayId();
        displayListener =
            new android.hardware.display.DisplayManager.DisplayListener() {
              public void onDisplayAdded(int n) {}
              public void onDisplayRemoved(int n) {
                if (n == device && owner == request)
                  finishSession();
              }
              public void onDisplayChanged(int n) {
                if (n == device && owner == request && output != null) {
                  DisplayMetrics d = new DisplayMetrics();
                  wm.getDefaultDisplay().getRealMetrics(d);
                  output.resize(d.widthPixels, d.heightPixels,
                                owner.link.profile());
                }
              }
            };
        getSystemService(android.hardware.display.DisplayManager.class)
            .registerDisplayListener(displayListener, main);
      }
      owner.link.watch(
          ()
              -> {
            if (owner == request) {
              paused = false;
              attachIfReady();
              refreshNotice();
            }
          },
          ()
              -> {
            if (owner == request) {
              paused = true;
              try {
                if (output != null)
                  output.pause();
                refreshNotice();
              } catch (RuntimeException revoked) {
                finishSession();
              }
            }
          },
          ()
              -> {
            if (owner == request)
              finishSession();
          },
          q -> {
            if (owner == request && output != null)
              output.quality(q);
          });
      sendBroadcast(new Intent(STATE).setPackage(getPackageName()));
    } catch (RuntimeException refused) {
      finishSession();
    }
    return START_NOT_STICKY;
  }
  private void attachIfReady() {
    if (owner != null && output != null && !paused &&
        !CastConsent.locked(this) && owner.link.isAccepted() &&
        owner.link.maySendVideo()) {
      try {
        output.attachVerified();
      } catch (RuntimeException revoked) {
        finishSession();
      }
    }
  }
  private void refreshNotice() {
    if (owner != null)
      getSystemService(NotificationManager.class).notify(NOTICE, notice());
  }
  private void pause() {
    if (owner != null && !paused)
      owner.link.paused();
  }
  private PendingIntent action(String action) {
    Intent i = new Intent(this, CastProjectionService.class)
                   .setAction(action)
                   .setData(new android.net.Uri.Builder()
                                .scheme("fadcast")
                                .authority("local")
                                .appendPath(owner.id)
                                .appendPath(action)
                                .build())
                   .putExtra(ProjectionLease.EXTRA, owner.id);
    return PendingIntent.getService(this, 0, i,
                                    PendingIntent.FLAG_IMMUTABLE |
                                        PendingIntent.FLAG_UPDATE_CURRENT);
  }
  private Notification notice() {
    var b = new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle(paused ? "Screen sharing paused"
                                        : "Silent screen sharing")
                .setContentText(owner.link.peerAlias())
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .addAction(0, "Stop", action(STOP));
    if (!paused)
      b.addAction(0, "Pause", action(PAUSE));
    return b.build();
  }
  private void finishSession() {
    var r = owner;
    owner = null;
    var current = output;
    output = null;
    main.removeCallbacksAndMessages(null);
    if (live.get() == this)
      live.clear();
    if (displayListener != null) {
      getSystemService(android.hardware.display.DisplayManager.class)
          .unregisterDisplayListener(displayListener);
      displayListener = null;
    }
    try {
      if (r != null)
        r.link.close();
    } finally {
      try {
        if (current != null)
          current.close();
      } finally {
        if (receiverRegistered) {
          unregisterReceiver(screenOff);
          receiverRegistered = false;
        }
        paused = false;
        ServiceCompat.stopForeground(this,
                                     ServiceCompat.STOP_FOREGROUND_REMOVE);
        if (r != null)
          ProjectionLease.PROCESS.release(r.id);
        sendBroadcast(new Intent(STATE).setPackage(getPackageName()));
        stopSelf();
      }
    }
  }
  @Override
  public void onDestroy() {
    if (owner != null)
      finishSession();
    super.onDestroy();
  }
  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }
}
