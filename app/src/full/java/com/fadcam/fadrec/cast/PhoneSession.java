package com.fadcam.fadrec.cast;

import android.os.*;
import com.fadcam.BuildConfig;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/**
 * Single authenticated peer; Activity decisions and incoming commands both
 * serialize on main.
 */
final class PhoneSession implements SessionChannel.Listener,
                                    CastConsent.VerifiedLink,
                                    AvcSurfaceInput.Owner {
  enum State {
    PAIRED,
    INVITING,
    ACCEPTED,
    CONNECTING,
    BARS,
    SCREEN_READY,
    CHOOSING,
    WAIT_GRANT_ACK,
    SCREEN,
    PAUSED,
    RECONNECTING,
    ENDED
  }
  interface Observer {
    void update(State state, String detail);
  }
  static final String SCREEN = "screen-v1", BARS = "synthetic-v1";
  private SessionChannel ch;
  private byte[] resumeKey, fresh, nonce, proofContext;
  private boolean wasPaused;
  private int oldEpoch, oldRx, oldTx;
  private java.net.Socket connectingSocket;
  private void clearChallenges() {
    for (byte[] a : new byte[][] {fresh, nonce, proofContext})
      if (a != null)
        java.util.Arrays.fill(a, (byte)0);
    fresh = nonce = proofContext = null;
  }
  private void clearRecovery() {
    clearChallenges();
    if (resumeKey != null)
      java.util.Arrays.fill(resumeKey, (byte)0);
    resumeKey = null;
    try {
      if (connectingSocket != null)
        connectingSocket.close();
    } catch (IOException ignored) {
    }
    connectingSocket = null;
  }
  private Observer observer;
  private static PhoneSession owned;
  static PhoneSession retained() { return owned; }
  private String detail = "";
  final String alias;
  final String keyId;
  void observe(Observer o) {
    observer = o;
    if (o != null)
      o.update(state, detail);
  }
  private boolean grantHeld;
  private Runnable attachVD, suspendVD, stopService;
  private java.util.function.Consumer<ProjectionOutput.Profile> changeProfile;
  private AvcSurfaceInput encoder;
  private ProjectionOutput.Profile currentProfile =
      ProjectionOutput.Profile.SMOOTH;
  private int rate = 3000000, badSeconds, goodSeconds;
  private long reportAt, lastBytes, lastDrops, lastPli;
  private int lastW, lastH, lastFps, revision;
  private int receiveFps, shownFps;
  private long priorFrames;
  private android.content.Context app;
  private android.content.BroadcastReceiver lockStop;
  private ProjectionOutput.Profile manualCap;
  private android.os.PowerManager power;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final String sid = PairWire.hex(PairWire.random(16));
  private int epoch = 1;
  State state = State.PAIRED;
  private String mode, profile;
  private boolean save, offered, bound, ready, peerReady, peerPort, answer,
      peerBind;
  private volatile PionEpoch probe;
  private long deadline, lastRx, lastPing, lastBar, recoveryLimit;
  private int barCount;
  PhoneSession(SessionChannel ch, String alias, Observer observer) {
    this.ch = ch;
    this.alias = alias;
    keyId = PairWire.hex(ch.mac);
    this.observer = observer;
    ch.start(this);
    move(State.PAIRED, "Paired. Choose what to invite this Mac to receive.",
         60000);
    main.post(tick);
  }
  static JSONObject obj(Object... kv) {
    JSONObject p = new JSONObject();
    try {
      for (int i = 0; i < kv.length; i += 2)
        p.put((String)kv[i], kv[i + 1]);
    } catch (Exception bad) {
      throw new IllegalArgumentException(bad);
    }
    return p;
  }
  static void schema(JSONObject p, String... keys) throws IOException {
    if (p.length() != keys.length)
      throw new IOException();
    for (String k : keys)
      if (!p.has(k))
        throw new IOException();
  }
  void invite(boolean synthetic, boolean allowShot, String quality) {
    if (state != State.PAIRED || synthetic && !BuildConfig.FADCAST_PION_PROBE)
      return;
    mode = synthetic ? BARS : SCREEN;
    profile = synthetic ? "bars30" : quality;
    save = !synthetic && allowShot;
    lastRx = SystemClock.elapsedRealtime();
    move(State.INVITING, "Waiting for the Mac to accept this invitation…",
         60000);
    send("INVITE",
         obj("mode", mode, "profile", profile, "scope",
             synthetic ? "fixture" : "system-picker", "screenshots", save,
             "audio", false, "record", false, "control", false));
  }
  boolean screenApprovalLive() {
    return SCREEN.equals(mode) &&
        (state == State.SCREEN_READY || state == State.CHOOSING) &&
        SystemClock.elapsedRealtime() < deadline &&
        SystemClock.elapsedRealtime() - lastRx <= 6500;
  }
  void start(android.app.Activity activity) {
    if (state == State.SCREEN_READY) {
      var r = CastConsent.reserve(this);
      if (r == null) {
        end("BUSY", "A recording, preview, remote session or permission " +
                    "request already owns capture. End it first.");
        return;
      }
      if (!CastConsent.attach(r.id, this)) {
        CastConsent.cancel(r.id);
        end("ROUTE_BLOCKED", "Peer is no longer ready.");
        return;
      }
      owned = this;
      move(State.CHOOSING,
           "Choose the Android system capture scope, or cancel.", 60000);
      try {
        activity.startActivity(
            new android.content.Intent(activity, CastGrantActivity.class)
                .putExtra(CastConsent.REQUEST, r.id));
      } catch (RuntimeException denied) {
        CastConsent.cancel(r.id);
      }
      return;
    }
    if (state != State.ACCEPTED)
      return;
    if (SCREEN.equals(mode) &&
        (!BuildConfig.FADCAST_SCREEN_INTERNAL || Build.VERSION.SDK_INT < 29)) {
      end("MEDIA_UNAVAILABLE",
          "This build cannot send screen frames. No permission requested.");
      return;
    }
    if (CastConsent.locked(activity) || activity.isFinishing() ||
        activity.isDestroyed()) {
      end("LOCKED", "Cannot start while locked or leaving.");
      return;
    }
    if (SCREEN.equals(mode)) {
      app = activity.getApplicationContext();
      lockStop = new android.content.BroadcastReceiver() {
        public void onReceive(android.content.Context c,
                              android.content.Intent i) {
          end("LOCKED", "Phone locked or screen turned off.");
        }
      };
      androidx.core.content.ContextCompat.registerReceiver(
          app, lockStop,
          new android.content.IntentFilter(
              android.content.Intent.ACTION_SCREEN_OFF),
          androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
    }
    power = activity.getApplicationContext().getSystemService(
        android.os.PowerManager.class);
    try {
      if (SCREEN.equals(mode))
        ch.route.guard(
            ()
                -> end("ROUTE_BLOCKED", "Original Wi-Fi or hotspot route " +
                                        "changed. Sharing stopped."));
      resumeKey = ch.export(SCREEN.equals(mode) ? ResumeProof.SCREEN_LABEL
                                                : ResumeProof.LABEL);
      currentProfile = switch (profile) {
        case "1080p30" -> ProjectionOutput.Profile.HD;
        case "720p15" -> ProjectionOutput.Profile.ECONOMY;
        default -> ProjectionOutput.Profile.SMOOTH;
      };
      rate = currentProfile == ProjectionOutput.Profile.HD        ? 6000000
             : currentProfile == ProjectionOutput.Profile.ECONOMY ? 1500000
                                                                  : 3000000;
      beginEpoch();
    } catch (Exception | LinkageError ex) {
      end("MEDIA_UNAVAILABLE",
          "No matched confined media engine. No permission requested.");
    }
  }
  private void beginEpoch() throws Exception {
    boolean screen = SCREEN.equals(mode);
    probe = new PionEpoch(ch, sid, epoch, screen, profile, save);
    offered = bound = ready = peerReady = peerPort = answer = peerBind = false;
    move(State.CONNECTING, "Binding a fresh direct video epoch…", 10000);
    send(screen ? "START_SCREEN" : "START_FIXTURE", obj());
    send("PORT", obj("proof", hex(1, null, 34)));
  }
  @Override
  public PhoneSession invitationOwner() {
    return this;
  }
  @Override
  public String peerAlias() {
    return alias;
  }
  @Override
  public boolean isAccepted() {
    return SCREEN.equals(mode) && state != State.ENDED &&
        state != State.INVITING && state != State.PAIRED;
  }
  @Override
  public boolean transportReady() {
    return isAccepted() && probe != null && probe.screen && ready &&
        peerReady && probe.hasBoundPath();
  }
  @Override
  public boolean maySendVideo() {
    return grantHeld && state == State.SCREEN && app != null &&
        !CastConsent.locked(app) && transportReady();
  }
  @Override
  public PionEpoch permittedEpoch() {
    return maySendVideo() ? probe : null;
  }
  @Override
  public ProjectionOutput.VideoInput input() {
    if (!SCREEN.equals(mode))
      return null;
    if (encoder == null)
      encoder = new AvcSurfaceInput(this);
    return encoder;
  }
  @Override
  public ProjectionOutput.Profile profile() {
    return currentProfile;
  }
  @Override
  public void format(int w, int h, int fps) {
    lastW = w;
    lastH = h;
    lastFps = fps;
    send("FORMAT", obj("revision", ++revision, "width", w, "height", h, "fps",
                       fps, "rotation", 0));
  }
  @Override
  public void failed() {
    end("CODEC_FAILED", "AVC encoder stopped. Share ended.");
  }
  @Override
  public void paused() {
    if (state == State.WAIT_GRANT_ACK)
      end("HIDDEN", "Capture hidden before first frame.");
    else
      pause();
  }
  @Override
  public void resumeRequested() {
    resume();
  }
  @Override
  public void
  watch(Runnable readyCallback, Runnable suspend, Runnable stop,
        java.util.function.Consumer<ProjectionOutput.Profile> resized) {
    if (state != State.CHOOSING || grantHeld || !transportReady())
      throw new IllegalStateException("Capture no longer eligible");
    grantHeld = true;
    attachVD = readyCallback;
    suspendVD = suspend;
    stopService = stop;
    changeProfile = resized;
    try {
      sendGrantProof();
    } catch (Exception denied) {
      end("ROUTE_BLOCKED", "Cannot bind system grant to this epoch.");
    }
  }
  private void sendGrantProof() throws Exception {
    if (app == null || CastConsent.locked(app) || !grantHeld ||
        !transportReady())
      throw new IOException();
    move(State.WAIT_GRANT_ACK,
         "System capture authorized; waiting for receiver grant " +
         "acknowledgement.",
         10000);
    send("CAPTURE_GRANTED", obj("proof", hex(12, null, 32)));
  }
  @Override
  public void close() {
    end("PROJECTION_REVOKED", "System capture or local sharing stopped.");
  }
  private void feedback(long now) throws Exception {
    if (reportAt == 0) {
      reportAt = now;
      lastBytes = encoder.bytes.get();
      return;
    }
    if (now - reportAt < 1000)
      return;
    long elapsed = now - reportAt;
    reportAt = now;
    java.nio.ByteBuffer st = java.nio.ByteBuffer.wrap(probe.call(18, null, 40));
    st.getLong();
    st.getLong();
    long pli = st.getLong(), loss = st.getLong(), rtt = st.getLong(),
         drops = encoder.drops.get(), total = encoder.bytes.get();
    long actual = (total - lastBytes) * 8 / Math.max(1, elapsed);
    boolean hot =
        power != null && power.getCurrentThermalStatus() >=
                             android.os.PowerManager.THERMAL_STATUS_SEVERE;
    long samples = encoder.frames.get(),
         sourceFps = (samples - priorFrames) * 1000 / Math.max(1, elapsed);
    priorFrames = samples;
    boolean congested = loss > 13 || rtt > 150 || drops > lastDrops || hot ||
                        (sourceFps >= 15 && receiveFps + 5 < sourceFps);
    badSeconds = congested ? badSeconds + 1 : 0;
    goodSeconds = congested ? 0 : goodSeconds + 1;
    if (pli > lastPli)
      encoder.keyFrame();
    lastPli = pli;
    lastBytes = total;
    lastDrops = drops;
    if (badSeconds >= 3) {
      rate = Math.max(1000000, rate * 3 / 4);
      encoder.bitrate(rate);
      ProjectionOutput.Profile next =
          currentProfile == ProjectionOutput.Profile.HD
              ? ProjectionOutput.Profile.SMOOTH
              : ProjectionOutput.Profile.ECONOMY;
      if (next != currentProfile) {
        currentProfile = next;
        changeProfile.accept(next);
      }
      badSeconds = 0;
    } else if (goodSeconds >= 15) {
      ProjectionOutput.Profile ceiling =
          profile.equals("720p15")   ? ProjectionOutput.Profile.ECONOMY
          : profile.equals("720p30") ? ProjectionOutput.Profile.SMOOTH
                                     : ProjectionOutput.Profile.HD;
      if (manualCap != null && ceiling.ordinal() > manualCap.ordinal())
        ceiling = manualCap;
      int top = ceiling == ProjectionOutput.Profile.HD       ? 8000000
                : ceiling == ProjectionOutput.Profile.SMOOTH ? 4000000
                                                             : 2000000;
      rate = Math.min(top, rate + 500000);
      encoder.bitrate(rate);
      if (currentProfile.ordinal() < ceiling.ordinal()) {
        currentProfile =
            ProjectionOutput.Profile.values()[currentProfile.ordinal() + 1];
        changeProfile.accept(currentProfile);
      }
      goodSeconds = 0;
    }
    this.detail = "Silent sharing · " + lastW + "×" + lastH + " · " + actual +
                  " kbps · " + receiveFps + " decoded / " + shownFps +
                  " presented fps";
    if (observer != null)
      observer.update(state, this.detail);
    send("STATS",
         obj("kbps", (int)Math.min(100000, actual), "loss256", (int)loss,
             "rttMs", (int)Math.min(60000, rtt), "targetFps", lastFps,
             "encodedFps", (int)Math.min(240, sourceFps), "outputDelayUs",
             (int)encoder.outputDelayUs.get()));
  }
  void setQuality(ProjectionOutput.Profile p) {
    if (state != State.SCREEN || !grantHeld)
      return;
    ProjectionOutput.Profile ceiling =
        profile.equals("720p15")   ? ProjectionOutput.Profile.ECONOMY
        : profile.equals("720p30") ? ProjectionOutput.Profile.SMOOTH
                                   : ProjectionOutput.Profile.HD;
    if (p.ordinal() > ceiling.ordinal())
      return;
    manualCap = p;
    currentProfile = p;
    rate = p == ProjectionOutput.Profile.HD       ? 6000000
           : p == ProjectionOutput.Profile.SMOOTH ? 3000000
                                                  : 1500000;
    encoder.bitrate(rate);
    changeProfile.accept(p);
  }
  void pause() {
    if (state != State.BARS && state != State.SCREEN)
      return;
    if (SCREEN.equals(mode)) {
      cut();
      if (suspendVD != null)
        suspendVD.run();
    } else
      clearMedia();
    move(State.PAUSED, "Paused; the old media epoch has been destroyed.", 0);
    send("PAUSE", obj());
    if (SCREEN.equals(mode)) {
      var old = probe;
      main.postDelayed(() -> {
        if (state == State.PAUSED && probe == old)
          clearMedia();
      }, 1000);
    }
  }
  void resume() {
    if (state != State.PAUSED)
      return;
    clearMedia();
    send("NEXT_EPOCH", obj("next", epoch + 1));
    epoch++;
    try {
      beginEpoch();
    } catch (Exception | LinkageError e) {
      end("MEDIA_UNAVAILABLE", "Could not recreate confined epoch.");
    }
  }
  void cancel() {
    if (state == State.ENDED)
      return;
    end("CANCELLED", "Disconnected.");
  }
  private void move(State next, String detail, long timeout) {
    state = next;
    deadline = timeout == 0 ? 0 : SystemClock.elapsedRealtime() + timeout;
    this.detail = detail;
    if (observer != null)
      observer.update(next, detail);
  }
  private void send(String t, JSONObject p) { ch.send(t, sid, epoch, p); }
  private void cut() {
    var target = probe;
    if (target != null && target.screen)
      try {
        target.call(19, null, 0);
      } catch (Exception closed) {
        target.close();
      }
  }
  private void clearMedia() {
    var old = probe;
    probe = null;
    try {
      if (old != null)
        old.close();
    } finally {
      if (suspendVD != null)
        suspendVD.run();
    }
  }
  private String hex(int op, byte[] b, int n) throws Exception {
    return PairWire.hex(probe.call(op, b, n));
  }
  private void end(String code, String msg) {
    if (state == State.ENDED)
      return;
    State prior = state;
    state = State.ENDED;
    cut();
    if (prior == State.PAIRED)
      ch.close();
    else
      ch.end(prior == State.INVITING ? "CANCEL" : "STOP", sid, epoch,
             obj("reason", code));
    if (lockStop != null) {
      app.unregisterReceiver(lockStop);
      lockStop = null;
    }
    app = null;
    grantHeld = false;
    if (owned == this)
      owned = null;
    CastConsent.cancelFor(this);
    clearRecovery();
    clearMedia();
    main.removeCallbacksAndMessages(null);
    if (stopService != null) {
      Runnable stop = stopService;
      stopService = null;
      stop.run();
    }
    attachVD = suspendVD = null;
    changeProfile = null;
    main.postDelayed(ch.route::closeWatch, 300);
    move(State.ENDED, msg, 0);
  }
  @Override
  public void invalid() {
    end("PROTOCOL_ERROR", "Session failed authentication or ownership checks.");
  }
  @Override
  public void lost() {
    if (state == State.ENDED)
      return;
    if ((state != State.BARS && state != State.SCREEN &&
         state != State.PAUSED) ||
        (SCREEN.equals(mode) && !grantHeld) || resumeKey == null ||
        !ch.route.canRecover()) {
      end("LINK_LOST", "Authenticated link lost; session ended.");
      return;
    }
    wasPaused = state == State.PAUSED;
    clearMedia();
    oldEpoch = epoch;
    oldRx = ch.lastRx();
    oldTx = ch.lastTx();
    ch.close();
    move(State.RECONNECTING,
         "Local link interrupted. Cleared media; at most 10 seconds to "
             + "reauthenticate.",
         10000);
    // Heartbeat loss is counted from the first missed ping, not an additional
    // 10s after three misses.
    deadline = Math.min(deadline, lastRx + 12000);
    recoveryLimit = deadline;
    main.postDelayed(this::attemptResume, 200);
  }
  private void attemptResume() {
    if (state != State.RECONNECTING ||
        SystemClock.elapsedRealtime() >= deadline)
      return;
    var old = ch;
    long until = deadline;
    var raw = new java.net.Socket(java.net.Proxy.NO_PROXY);
    connectingSocket = raw;
    new Thread(() -> {
      try {
        var next = old.reconnect(raw, until,
                                 SCREEN.equals(mode) ? ResumeProof.SCREEN_LABEL
                                                     : ResumeProof.LABEL);
        main.post(() -> {
          if (state != State.RECONNECTING || connectingSocket != raw ||
              SystemClock.elapsedRealtime() >= until) {
            next.close();
            return;
          }
          connectingSocket = null;
          ch = next;
          try {
            fresh = next.export((SCREEN.equals(mode) ? ResumeProof.SCREEN_LABEL
                                                     : ResumeProof.LABEL));
            nonce = PairWire.random(32);
            epoch = oldEpoch + 1;
            next.start(this);
            send("RESUME_SESSION",
                 obj("oldEpoch", oldEpoch, "lastSeq", oldRx, "nonce",
                     PairWire.hex(nonce), "paused", wasPaused));
          } catch (Exception denied) {
            end("RESUME_REFUSED", "Cannot bind replacement TLS.");
          }
        });
      } catch (Exception failed) {
        try {
          raw.close();
        } catch (IOException ignored) {
        }
        main.post(() -> {
          if (state != State.RECONNECTING || connectingSocket != raw)
            return;
          connectingSocket = null;
          if (failed instanceof java.net.ConnectException ||
              failed instanceof java.net.SocketTimeoutException)
            main.postDelayed(this::attemptResume, 400);
          else
            end("RESUME_REFUSED",
                "Cannot verify the original peer and Wi-Fi route.");
        });
      }
    }, "FadCast-resume").start();
  }
  public void message(String type, String id, int ep, JSONObject p)
      throws Exception {
    if (state == State.ENDED)
      return;
    if (sid.equals(id) && ep < epoch)
      return; // stale epoch: do not refresh heartbeat or perform its action
    if (!sid.equals(id) || epoch != ep)
      throw new IOException();
    lastRx = SystemClock.elapsedRealtime();
    if (state == State.RECONNECTING && !type.equals("RESUME_CHALLENGE") &&
        !type.equals("RESUMED") && !type.equals("STOP"))
      throw new IOException();
    switch (type) {
    case "RESUME_CHALLENGE": {
      schema(p, "nonce", "paused", "lastSeq", "proof");
      if (state != State.RECONNECTING || proofContext != null ||
          !(p.get("lastSeq") instanceof Integer seen) || seen < 0 ||
          seen > oldTx || !(p.get("paused") instanceof Boolean hold) ||
          wasPaused && !hold)
        throw new IOException();
      wasPaused = hold;
      proofContext = ResumeProof.transcript(
          sid, oldEpoch, epoch, ch.phone, ch.mac, fresh, nonce,
          PairWire.unhex((String)p.get("nonce"), 32), hold, oldRx, seen);
      if (SCREEN.equals(mode))
        proofContext =
            PairWire.lp(PairWire.text("fadcast/screen-resume/1"), proofContext,
                        new byte[] {PionEpoch.policy(profile, save)});
      if (!ResumeProof.verify(resumeKey, proofContext, "mac",
                              (String)p.get("proof")))
        throw new IOException();
      send("RESUME_CONFIRM",
           obj("proof", PairWire.hex(ResumeProof.proof(resumeKey, proofContext,
                                                       "phone"))));
      return;
    }
    case "RESUMED": {
      schema(p, "proof");
      if (state != State.RECONNECTING || proofContext == null ||
          SystemClock.elapsedRealtime() >= deadline ||
          !ResumeProof.verify(resumeKey, proofContext, "complete",
                              (String)p.get("proof")))
        throw new IOException();
      byte[] rotated = ResumeProof.proof(resumeKey, proofContext, "rotate");
      java.util.Arrays.fill(resumeKey, (byte)0);
      resumeKey = rotated;
      clearChallenges();
      if (wasPaused) {
        recoveryLimit = 0;
        move(State.PAUSED, "Reauthenticated; still paused.", 0);
      } else
        beginEpoch();
      return;
    }

    case "STOP":
    case "REJECT":
      schema(p, "reason");
      end("CLOSED", "Mac ended or declined the invitation.");
      return;
    case "PONG":
      schema(p);
      return;
    case "ACCEPT":
      schema(p, "mode", "profile", "screenshots");
      if (state != State.INVITING || !mode.equals(p.get("mode")) ||
          !profile.equals(p.get("profile")) ||
          !Boolean.valueOf(save).equals(p.get("screenshots")))
        throw new IOException();
      move(State.ACCEPTED, "Mac accepted. Start this invitation or cancel.",
           60000);
      return;
    case "PAUSE_REQUEST":
      schema(p);
      if (state == State.SCREEN || state == State.BARS)
        pause();
      return;
    case "CAPTURE_ACK":
      schema(p, "proof");
      if (state != State.WAIT_GRANT_ACK || !grantHeld || !transportReady())
        throw new IOException();
      probe.call(14, PairWire.unhex((String)p.get("proof"), 32), 0);
      recoveryLimit = 0;
      reportAt = lastPli = 0;
      move(State.SCREEN,
           androidx.core.app.NotificationManagerCompat.from(app)
                   .areNotificationsEnabled()
               ? "Silent screen sharing. Stop here or in the notification."
               : "Notifications disabled. Stop sharing in the app.",
           0);
      encoder.bitrate(rate);
      attachVD.run();
      return;
    case "PAUSED_ACK":
      schema(p);
      if (state == State.PAUSED)
        clearMedia();
      return;
    case "REQUEST_IDR":
      schema(p);
      if (state == State.SCREEN && encoder != null)
        encoder.keyFrame();
      return;
    case "DISPLAY_FEEDBACK":
      schema(p, "decodedFps", "presentedFps");
      if (state == State.SCREEN && p.get("decodedFps") instanceof Integer f &&
          f >= 0 && f <= 240 &&
          p.get("presentedFps") instanceof Integer shown && shown >= 0 &&
          shown <= 240) {
        receiveFps = f;
        shownFps = shown;
        return;
      }
      if (state == State.PAUSED || state == State.WAIT_GRANT_ACK)
        return;
      throw new IOException();
    case "PORT":
      if (state != State.CONNECTING || peerPort)
        throw new IOException();
      schema(p, "proof");
      probe.call(2, PairWire.unhex((String)p.get("proof"), 34), 0);
      peerPort = true;
      return;
    case "ANSWER":
      if (state != State.CONNECTING || !offered || answer)
        throw new IOException();
      schema(p, "sdp");
      probe.call(4, PairWire.text((String)p.get("sdp")), 0);
      answer = true;
      send("BIND", obj("proof", hex(5, null, 32)));
      bound = true;
      return;
    case "BIND":
      if (state != State.CONNECTING || !bound || peerBind)
        throw new IOException();
      schema(p, "proof");
      probe.call(6, PairWire.unhex((String)p.get("proof"), 32), 0);
      peerBind = true;
      return;
    case "READY":
      if (state != State.CONNECTING || !peerBind || peerReady)
        throw new IOException();
      schema(p, "proof");
      probe.call(8, PairWire.unhex((String)p.get("proof"), 32), 0);
      peerReady = true;
      return;
    default:
      throw new IOException();
    }
  }
  private final Runnable tick = new Runnable() {
    public void run() {
      if (state == State.ENDED)
        return;
      long now = SystemClock.elapsedRealtime();
      try {
        if ((deadline > 0 && now >= deadline) ||
            (recoveryLimit > 0 && now >= recoveryLimit)) {
          end("TIMEOUT", "Session expired.");
          return;
        }
        if (state == State.RECONNECTING) {
          main.postDelayed(this, 100);
          return;
        }
        if (state != State.PAIRED && now - lastRx > 6500) {
          lost();
          if (state != State.ENDED)
            main.postDelayed(this, 100);
          return;
        }
        if (state != State.PAIRED && now - lastPing >= 2000) {
          lastPing = now;
          send("PING", obj());
        }
        if (state == State.CONNECTING && peerPort && !offered) {
          byte[] sdp = probe.call(3, null, 65536);
          if (sdp.length > 0) {
            offered = true;
            send("OFFER", obj("sdp", new String(sdp, StandardCharsets.UTF_8)));
          }
        }
        if (state == State.CONNECTING && peerBind && !ready) {
          byte[] proof = probe.call(7, null, 32);
          if (proof.length == 32) {
            ready = true;
            send("READY", obj("proof", PairWire.hex(proof)));
          }
        }
        if (state == State.CONNECTING && peerReady && ready) {
          if (SCREEN.equals(mode)) {
            if (grantHeld)
              sendGrantProof();
            else
              move(State.SCREEN_READY,
                   "Receiver and encrypted media path verified. Tap to " +
                   "choose the Android sharing scope.",
                   60000);
          } else {
            recoveryLimit = 0;
            barCount = 0;
            move(State.BARS,
                 "Sending numbered synthetic bars only — no screen or audio.",
                 0);
          }
        }
        if (state == State.SCREEN) {
          if (!maySendVideo())
            throw new IOException();
          feedback(now);
        }
        if (state == State.BARS && now - lastBar >= 33) {
          lastBar = now;
          probe.call(9, null, 1);
          barCount++;
        }
      } catch (Exception | LinkageError e) {
        if (state == State.BARS || state == State.SCREEN) {
          lost();
          if (state != State.ENDED)
            main.postDelayed(this, 100);
          return;
        }
        end("ROUTE_BLOCKED", "Verification media stopped; no alternate route.");
        return;
      }
      main.postDelayed(this, state == State.BARS ? 16 : 100);
    }
  };
}
