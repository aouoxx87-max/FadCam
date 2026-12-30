package com.fadcam.fadrec.cast;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;

/**
 * Service-owned VD sink; no storage, microphone, camera, permission launcher
 * or ability to acquire a projection. The nonexported foreground service owns
 * its lifetime.
 */
final class ProjectionOutput implements AutoCloseable {
  interface VideoInput {
    // The RTC capturer owns this texture and drops callbacks not bearing its
    // current generation.
    Surface begin(long generation, int width, int height, int fps);
    // Synchronously close the producer gate, dispose queued frame refs and
    // detach the old listener.
    void discard(long generation);
    void keyFrame();
  }
  enum Profile {
    ECONOMY(1280, 720, 15),
    SMOOTH(1280, 720, 30),
    HD(1920, 1080, 30);
    final int longEdge, shortEdge, fps;
    Profile(int l, int s, int f) {
      longEdge = l;
      shortEdge = s;
      fps = f;
    }
    int[] fit(int w, int h) {
      if (w < 2 || h < 2)
        throw new IllegalArgumentException("Empty captured region");
      double scale = Math.min(1, Math.min((double)longEdge / Math.max(w, h),
                                          (double)shortEdge / Math.min(w, h)));
      return new int[] {Math.max(2, ((int)(w * scale)) & ~1),
                        Math.max(2, ((int)(h * scale)) & ~1)};
    }
  }
  private final MediaProjection projection;
  private final Handler owner;
  private final VideoInput video;
  private final Runnable terminated, hidden;
  private VirtualDisplay display;
  private boolean closed, attached;
  private long generation;
  private int width, height;
  private final int dpi;
  private Profile profile;
  private final MediaProjection.Callback callback =
      new MediaProjection.Callback() {
        @Override
        public void onStop() {
          close();
        }
        @Override
        public void onCapturedContentResize(int w, int h) {
          resize(w, h, profile);
        }
        @Override
        public void onCapturedContentVisibilityChanged(boolean visible) {
          if (!visible)
            hidden.run();
        }
      };
  ProjectionOutput(MediaProjection projection, Handler owner, VideoInput video,
                   int w, int h, int dpi, Profile profile, Runnable hidden,
                   Runnable terminated) {
    this.hidden = hidden;
    this.projection = projection;
    this.owner = owner;
    this.video = video;
    this.width = w;
    this.height = h;
    this.dpi = dpi;
    this.profile = profile;
    this.terminated = terminated;
    onOwner();
    boolean registered = false;
    try {
      int[] size = profile.fit(w, h);
      projection.registerCallback(callback, owner);
      registered = true;
      // No secure flag and never replace MediaProjection or VD on rotation.
      display = projection.createVirtualDisplay(
          "FadCast", size[0], size[1], dpi,
          DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, owner);
      if (display == null)
        throw new IllegalStateException("Cannot create projection display");
    } catch (RuntimeException e) {
      if (registered)
        projection.unregisterCallback(callback);
      projection.stop();
      throw e;
    }
  }
  private void onOwner() {
    if (Looper.myLooper() != owner.getLooper())
      throw new IllegalStateException("Wrong capture owner");
  }
  // Only the gated service may call this after BIND, DTLS, actual selected-pair
  // and user approval.
  void attachVerified() {
    onOwner();
    if (closed || attached)
      return;
    int[] size = profile.fit(width, height);
    long g = ++generation;
    try {
      Surface target = video.begin(g, size[0], size[1], profile.fps);
      if (target == null || !target.isValid())
        throw new IllegalStateException("No input surface");
      display.setSurface(target);
      attached = true;
      video.keyFrame();
    } catch (RuntimeException e) {
      close();
      throw e;
    }
  }
  void pause() {
    onOwner();
    if (closed)
      return;
    attached = false;
    try {
      video.discard(++generation);
    } finally {
      display.setSurface(null);
    }
  }
  void quality(Profile q) { resize(width, height, q); }
  void resize(int w, int h, Profile quality) {
    onOwner();
    if (closed)
      return;
    if (w == width && h == height && profile == quality)
      return;
    try {
      boolean wasAttached = attached;
      pause();
      int[] size = quality.fit(w, h);
      width = w;
      height = h;
      profile = quality;
      display.resize(size[0], size[1], dpi);
      if (wasAttached)
        attachVerified();
    } catch (RuntimeException e) {
      close();
    }
  }
  @Override
  public void close() {
    onOwner();
    if (closed)
      return;
    closed = true;
    attached = false;
    try {
      video.discard(++generation);
    } finally {
      try {
        if (display != null)
          display.release();
      } finally {
        try {
          projection.unregisterCallback(callback);
          projection.stop();
        } finally {
          terminated.run();
        }
      }
    }
  }
}
