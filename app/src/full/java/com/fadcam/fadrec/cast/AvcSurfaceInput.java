package com.fadcam.fadrec.cast;

import android.media.*;
import android.os.*;
import android.view.Surface;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * Created without touching the display. Only ProjectionOutput attaches the
 * Surface after an actual service grant.
 */
final class AvcSurfaceInput implements ProjectionOutput.VideoInput {
  interface Owner {
    PionEpoch permittedEpoch();
    void format(int w, int h, int fps);
    void failed();
  }
  private static final int MAX = 2 << 20;
  private final Owner owner;
  private final Handler main = new Handler(Looper.getMainLooper());
  private volatile Run current;
  private int bitrate = 3_000_000;
  final AtomicLong outputDelayUs = new AtomicLong(-1), bytes = new AtomicLong(),
                   frames = new AtomicLong(), drops = new AtomicLong();
  private static final class Run {
    final PionEpoch epoch;
    final HandlerThread thread = new HandlerThread("FadCast-AVC");
    final ThreadPoolExecutor send = new ThreadPoolExecutor(
        1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1));
    final AtomicBoolean live = new AtomicBoolean(true),
                        needKey = new AtomicBoolean(true);
    MediaCodec codec;
    Surface surface;
    byte[] config;
    long firstPts = -1, base = SystemClock.elapsedRealtimeNanos() / 1000;
    Run(PionEpoch epoch) { this.epoch = epoch; }
  }
  AvcSurfaceInput(Owner owner) { this.owner = owner; }
  public Surface begin(long generation, int width, int height, int fps) {
    PionEpoch epoch = owner.permittedEpoch();
    if (current != null || epoch == null || !epoch.screen)
      throw new IllegalStateException("No permitted capture epoch");
    Run r = new Run(epoch);
    current = r;
    try {
      MediaFormat f = MediaFormat.createVideoFormat(
          MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
      f.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                   MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
      f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
      f.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, (float)fps);
      f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 500000);
      f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
      f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
      f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
      f.setInteger(MediaFormat.KEY_PROFILE,
                   MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
      f.setInteger(MediaFormat.KEY_LEVEL,
                   MediaCodecInfo.CodecProfileLevel.AVCLevel4);
      String name = null;
      for (var c :
           new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
        if (!c.isEncoder() || !c.isHardwareAccelerated() || c.isAlias())
          continue;
        try {
          if (c.getCapabilitiesForType("video/avc").isFormatSupported(f)) {
            name = c.getName();
            break;
          }
        } catch (IllegalArgumentException unsupported) {
        }
      }
      if (name == null)
        throw new IOException("No matching hardware AVC encoder");
      r.thread.start();
      r.codec = MediaCodec.createByCodecName(name);
      r.codec.setCallback(new MediaCodec.Callback() {
        public void onInputBufferAvailable(MediaCodec c, int i) {}
        public void onError(MediaCodec c, MediaCodec.CodecException e) {
          fail(r);
        }
        public void onOutputFormatChanged(MediaCodec c, MediaFormat fmt) {
          if (!r.live.get())
            return;
          try {
            ByteArrayOutputStream conf = new ByteArrayOutputStream();
            for (String k : new String[] {"csd-0", "csd-1"}) {
              ByteBuffer buf = fmt.getByteBuffer(k);
              if (buf != null)
                conf.write(annex(buf.duplicate(), true));
            }
            r.config = parameters(conf.toByteArray());
          } catch (Exception bad) {
            fail(r);
          }
        }
        public void onOutputBufferAvailable(MediaCodec c, int i,
                                            MediaCodec.BufferInfo info) {
          try {
            if (!r.live.get() || info.size <= 0)
              return;
            if (info.size > MAX ||
                (info.flags & MediaCodec.BUFFER_FLAG_PARTIAL_FRAME) != 0)
              throw new IOException("Unsupported AVC unit");
            ByteBuffer buf = c.getOutputBuffer(i);
            if (buf == null)
              throw new IOException();
            buf = buf.duplicate();
            buf.position(info.offset).limit(info.offset + info.size);
            byte[] au =
                annex(buf.slice(),
                      (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0);
            if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
              r.config = parameters(au);
              return;
            }
            boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
            if (r.needKey.get() && !key)
              return;
            if (key && r.config != null) {
              if (r.config.length + au.length > MAX)
                throw new IOException();
              byte[] both =
                  Arrays.copyOf(r.config, r.config.length + au.length);
              System.arraycopy(au, 0, both, r.config.length, au.length);
              au = both;
            }
            long delay = System.nanoTime() / 1000 - info.presentationTimeUs;
            outputDelayUs.set(delay >= 0 && delay <= 2000000 ? delay : -1);
            if (r.firstPts < 0)
              r.firstPts = info.presentationTimeUs;
            final long pts = r.base + info.presentationTimeUs - r.firstPts;
            final byte[] unit = au;
            try {
              if (key)
                r.needKey.set(false);
              r.send.execute(() -> {
                if (r.live.get() && current == r)
                  try {
                    r.epoch.push(pts, unit);
                    frames.incrementAndGet();
                    bytes.addAndGet(unit.length);
                  } catch (Exception e) {
                    fail(r);
                  }
              });
            } catch (RejectedExecutionException full) {
              drops.incrementAndGet();
              r.needKey.set(true);
              r.send.getQueue().clear();
              requestKey(r);
            }
          } catch (Exception bad) {
            fail(r);
          } finally {
            try {
              c.releaseOutputBuffer(i, false);
            } catch (IllegalStateException stopped) {
              if (r.live.get())
                fail(r);
            }
          }
        }
      }, new Handler(r.thread.getLooper()));
      r.codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
      r.surface = r.codec.createInputSurface();
      r.codec.start();
      owner.format(width, height, fps);
      return r.surface;
    } catch (Exception e) {
      discard(generation);
      throw new IllegalStateException("Cannot start confined AVC surface", e);
    }
  }
  // Keep parameter sets only; codec configuration must never cache or replay a
  // VCL frame.
  static byte[] parameters(byte[] in) throws IOException {
    if (in.length > 65536)
      throw new IOException();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    int start = -1;
    for (int i = 0; i <= in.length; i++) {
      boolean boundary = i == in.length || i + 3 <= in.length && in[i] == 0 &&
                                               in[i + 1] == 0 && in[i + 2] == 1;
      if (!boundary)
        continue;
      if (start >= 0 && i > start) {
        int type = in[start] & 31, end = i;
        while (end > start + 1 && in[end - 1] == 0)
          end--;
        if (type == 7 || type == 8) {
          out.write(new byte[] {0, 0, 0, 1});
          out.write(in, start, end - start);
        }
      }
      if (i < in.length) {
        start = i + 3;
        i += 2;
      }
    }
    return out.toByteArray();
  }
  static byte[] annex(ByteBuffer b, boolean csd) throws IOException {
    int n = b.remaining();
    if (n < 1 || n > MAX)
      throw new IOException();
    byte[] a = new byte[n];
    b.get(a);
    ByteBuffer x = ByteBuffer.wrap(a);
    ByteArrayOutputStream o = new ByteArrayOutputStream(n + 4);
    if (csd && n >= 7 && a[0] == 1) {
      x.position(5);
      int sets = x.get() & 31;
      for (int kind = 0; kind < 2; kind++) {
        if (kind == 1) {
          if (!x.hasRemaining())
            throw new IOException();
          sets = x.get() & 255;
        }
        if (sets < 1)
          throw new IOException();
        for (int j = 0; j < sets; j++) {
          if (x.remaining() < 2)
            throw new IOException();
          int len = x.getShort() & 65535;
          if (len < 2 || len > x.remaining())
            throw new IOException();
          o.write(new byte[] {0, 0, 0, 1});
          o.write(a, x.position(), len);
          x.position(x.position() + len);
        }
      }
      return o.toByteArray();
    }
    while (x.remaining() >= 4) {
      int len = x.getInt();
      if (len < 2 || len > x.remaining())
        break;
      o.write(new byte[] {0, 0, 0, 1});
      o.write(a, x.position(), len);
      x.position(x.position() + len);
      if (!x.hasRemaining())
        return o.toByteArray();
    }
    if (n >= 4 && a[0] == 0 && a[1] == 0 &&
        (a[2] == 1 || a[2] == 0 && a[3] == 1))
      return a;
    if (csd && ((a[0] & 31) == 7 || (a[0] & 31) == 8)) {
      o.reset();
      o.write(new byte[] {0, 0, 0, 1});
      o.write(a);
      return o.toByteArray();
    }
    throw new IOException("Invalid AVC length");
  }
  private void fail(Run r) {
    if (r.live.getAndSet(false))
      main.post(() -> {
        if (current == r)
          owner.failed();
      });
  }
  private void requestKey(Run r) {
    if (!r.live.get())
      return;
    Bundle b = new Bundle();
    b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
    try {
      r.codec.setParameters(b);
    } catch (IllegalStateException stopped) {
      if (r.live.get())
        fail(r);
    }
  }
  public void keyFrame() {
    Run r = current;
    if (r != null)
      requestKey(r);
  }
  void bitrate(int value) {
    bitrate = value;
    Run r = current;
    if (r != null && r.live.get()) {
      Bundle b = new Bundle();
      b.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, value);
      try {
        r.codec.setParameters(b);
      } catch (RuntimeException bad) {
        fail(r);
      }
    }
  }
  public void discard(long generation) {
    Run r = current;
    if (r == null)
      return;
    current = null;
    r.live.set(false);
    r.send.shutdownNow();
    try {
      if (r.codec != null)
        r.codec.stop();
    } catch (IllegalStateException ignored) {
    } finally {
      try {
        if (r.codec != null)
          r.codec.release();
      } catch (IllegalStateException stopped) {
      } finally {
        if (r.surface != null)
          r.surface.release();
        r.thread.quitSafely();
      }
    }
  }
}
