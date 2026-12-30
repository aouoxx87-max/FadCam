package com.fadcam.fadrec.cast;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.Looper;
import androidx.core.content.ContextCompat;
import com.fadcam.fadrec.ProjectionLease;

/**
 * Sole in-memory hand-off from the authenticated screen invitation to the
 * system chooser and service. Neither BLE, trust nor a fixture epoch grants
 * capture.
 */
final class CastConsent {
  static final String REQUEST = "com.fadcam.cast.request";
  static boolean isPending(String id) {
    owner();
    return matches(id) && pending.eligible();
  }
  static String alias(String id) {
    return isPending(id) ? pending.link.peerAlias() : "";
  }
  interface VerifiedLink extends AutoCloseable {
    // Must come from the production session, never from the synthetic carrier.
    PhoneSession invitationOwner();
    String peerAlias();
    boolean isAccepted(); // current mTLS identity, session/epoch, fresh INVITE
                          // and Mac ACCEPT
    boolean transportReady();
    boolean maySendVideo(); // same epoch, matching exporter BINDs, DTLS &
                            // actual confined ICE pair
    ProjectionOutput.VideoInput input();
    ProjectionOutput.Profile profile();
    void paused();
    void resumeRequested();
    void watch(Runnable onReady, Runnable onSuspend, Runnable onStop,
               java.util.function.Consumer<ProjectionOutput.Profile> resize);
    @Override void close();
  }
  static final class Request {
    final String id;
    final PhoneSession invitation;
    VerifiedLink link;
    boolean eligible() {
      return invitation.screenApprovalLive() && link != null &&
          link.invitationOwner() == invitation && link.isAccepted() &&
          link.transportReady() && link.input() != null;
    }
    private Intent grant;
    private boolean prompted;
    private Request(String id, PhoneSession invitation) {
      this.id = id;
      this.invitation = invitation;
    }
    Intent takeGrant() {
      Intent value = grant;
      grant = null;
      return value;
    }
  }
  private static Request pending;
  private static final Handler main = new Handler(Looper.getMainLooper());
  private static void owner() {
    if (Looper.myLooper() != Looper.getMainLooper())
      throw new IllegalStateException("Wrong consent owner");
  }
  static Request reserve(PhoneSession invitation) {
    owner();
    if (invitation == null || !invitation.screenApprovalLive() ||
        pending != null)
      return null;
    String id = ProjectionLease.PROCESS.reserve(ProjectionLease.Kind.CAST);
    if (id == null)
      return null;
    Request r = new Request(id, invitation);
    pending = r;
    main.postDelayed(() -> cancel(id), 60000);
    return r;
  }
  // Only the live internal screen session can attach; a fixture has no eligible
  // input.
  static boolean attach(String id, VerifiedLink link) {
    owner();
    if (!matches(id) || pending.prompted || pending.link != null ||
        link == null || link.invitationOwner() != pending.invitation ||
        !pending.invitation.screenApprovalLive() || !link.transportReady() ||
        !link.isAccepted() || link.input() == null)
      return false;
    pending.link = link;
    return true;
  }
  static void cancelFor(PhoneSession session) {
    owner();
    if (pending != null && pending.invitation == session)
      cancel(pending.id);
  }
  // Only an explicit tap in the visible phone Activity may launch the returned
  // system Intent.
  static Intent systemPrompt(Activity activity, String id) {
    owner();
    if (!matches(id) || pending.prompted || !pending.eligible() ||
        !activity.hasWindowFocus() || locked(activity))
      return null;
    var mgr = activity.getSystemService(MediaProjectionManager.class);
    if (mgr == null) {
      cancel(id);
      return null;
    }
    Intent prompt = mgr.createScreenCaptureIntent();
    pending.prompted = true;
    return prompt;
  }
  static void result(Activity activity, String id, int code, Intent data) {
    owner();
    if (!matches(id) || !pending.prompted || pending.grant != null)
      return;
    if (code != Activity.RESULT_OK || data == null || activity.isFinishing() ||
        activity.isDestroyed() || locked(activity) || !pending.eligible() ||
        !ProjectionLease.PROCESS.post(id, ProjectionLease.Kind.CAST)) {
      cancel(id);
      return;
    }
    pending.grant = data;
    try {
      ContextCompat.startForegroundService(
          activity, new Intent(activity, CastProjectionService.class)
                        .setAction(CastProjectionService.START)
                        .putExtra(ProjectionLease.EXTRA, id));
      main.postDelayed(() -> cancel(id), 10000);
    } catch (RuntimeException denied) {
      cancel(id);
    }
  }
  static Request consume(String id) {
    owner();
    if (!matches(id) || pending.grant == null)
      return null;
    if (!pending.eligible() ||
        !ProjectionLease.PROCESS.consume(id, ProjectionLease.Kind.CAST)) {
      cancel(id);
      return null;
    }
    Request r = pending;
    pending = null;
    return r;
  }
  static boolean locked(Context ctx) {
    var k = ctx.getSystemService(KeyguardManager.class);
    return k == null || k.isKeyguardLocked();
  }
  private static boolean matches(String id) {
    return pending != null && id != null && id.equals(pending.id);
  }
  static void cancel(String id) {
    owner();
    if (!matches(id))
      return;
    Request r = pending;
    pending = null;
    r.grant = null;
    try {
      if (r.link != null)
        r.link.close();
    } finally {
      ProjectionLease.PROCESS.release(id);
    }
  }
}
