package com.fadcam.fadrec;

import android.os.SystemClock;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * In-process arbitration (all participating manifest components use the app
 * process). Store ONLY the random request ID across configuration changes,
 * never a projection grant. No disk state: after process death stale grants and
 * notifications cannot acquire an owner.
 */
public final class ProjectionLease {
  public enum Kind { RECORD, PREVIEW, CAST }
  private enum State { WAITING, POSTED, ACTIVE }
  public static final ProjectionLease PROCESS =
      new ProjectionLease(SystemClock::elapsedRealtime);
  public static final String EXTRA = "com.fadcam.projection.request";
  private final LongSupplier now;
  private String owner;
  private Kind kind;
  private State state;
  private long expires;
  private Object remote;
  ProjectionLease(LongSupplier now) { this.now = now; }
  private void expire() {
    if (state == State.POSTED && now.getAsLong() >= expires)
      clear();
  }
  private void clear() {
    owner = null;
    kind = null;
    state = null;
    expires = 0;
  }
  public synchronized String reserve(Kind purpose) {
    expire();
    if (owner != null || (purpose == Kind.CAST && remote != null))
      return null;
    owner = UUID.randomUUID().toString();
    kind = purpose;
    state = State.WAITING;
    return owner;
  }
  public synchronized boolean waiting(String id, Kind purpose) {
    return id != null && id.equals(owner) && state == State.WAITING &&
        purpose == kind;
  }
  public synchronized boolean post(String id, Kind purpose) {
    if (!waiting(id, purpose))
      return false;
    state = State.POSTED;
    expires = now.getAsLong() + 10000;
    return true;
  }
  public synchronized boolean consume(String id, Kind purpose) {
    expire();
    if (id == null || !id.equals(owner) || kind != purpose ||
        state != State.POSTED)
      return false;
    state = State.ACTIVE;
    return true;
  }
  public synchronized void cancelWait(String id) {
    if (id != null && id.equals(owner) && state == State.WAITING)
      clear();
  }
  public synchronized void release(String id) {
    if (id != null && id.equals(owner))
      clear();
  }
  public synchronized void rejectPosted(String id) {
    if (id != null && id.equals(owner) && state == State.POSTED)
      clear();
  }
  public synchronized boolean previewBusy() {
    expire();
    return kind == Kind.PREVIEW;
  }
  public synchronized boolean castBusy() {
    expire();
    return kind == Kind.CAST;
  }
  // Existing recording + Remote remains legal. Cast never stops an existing
  // remote service.
  public synchronized boolean startRemote(Object service) {
    expire();
    if (service == null || kind == Kind.CAST ||
        (remote != null && remote != service))
      return false;
    remote = service;
    return true;
  }
  public synchronized void stopRemote(Object service) {
    if (remote == service)
      remote = null;
  }
}
