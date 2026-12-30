package com.fadcam.fadrec.cast;

import android.content.Context;
import android.net.TetheringInterface;
import android.net.TetheringManager;
import android.os.Build;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Read only the OS-reported tether type. Never starts tethering or guesses an
 * interface name.
 */
class SharedWifiInterfaces implements AutoCloseable {
  Runnable onChange;
  volatile long revision;
  volatile Set<String> names = Collections.emptySet();
  static SharedWifiInterfaces observe(Context context) {
    if (Build.VERSION.SDK_INT >= 36) {
      try {
        return new Api36(context);
      } catch (RuntimeException denied) { /* No SoftAP proof. */
      }
    }
    return new SharedWifiInterfaces();
  }
  @Override
  public void close() {
    names = Collections.emptySet();
    onChange = null;
    revision++;
  }

  @androidx.annotation.RequiresApi(36)
  private static final class Api36 extends SharedWifiInterfaces {
    private final TetheringManager manager;
    private boolean closed;
    private final TetheringManager.TetheringEventCallback callback =
        new TetheringManager.TetheringEventCallback() {
          @Override
          public void onTetheredInterfacesChanged(
              Set<TetheringInterface> interfaces) {
            if (closed)
              return;
            var shared = new HashSet<String>();
            for (TetheringInterface i : interfaces)
              if (i.getType() == TetheringManager.TETHERING_WIFI)
                shared.add(i.getInterface());
            revision++;
            names = Collections.unmodifiableSet(shared);
            if (onChange != null)
              onChange.run();
          }
        };
    Api36(Context context) {
      manager = context.getSystemService(TetheringManager.class);
      manager.registerTetheringEventCallback(context.getMainExecutor(),
                                             callback);
    }
    @Override
    public void close() {
      closed = true;
      super.close();
      try {
        manager.unregisterTetheringEventCallback(callback);
      } catch (RuntimeException ignored) {
      }
    }
  }
}
