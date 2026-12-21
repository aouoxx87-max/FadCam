package com.fadcam.ui;

import com.fadcam.RecordingState;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

final class CameraHomeState {
    enum Primary { START, PAUSE, RESUME, WAIT, DISABLED }

    // A reply can outlive both its request and its Fragment instance.
    private static final AtomicLong requests = new AtomicLong();
    private long outstanding;
    private boolean synced;
    private boolean pending;
    private long stoppingAt;
    private RecordingState state = RecordingState.NONE;
    private long start;
    private long pauseAt;
    private long pausedMs;

    long request() {
        outstanding = requests.incrementAndGet();
        return outstanding;
    }

    void detach() {
        outstanding = 0;
        synced = false;
    }

    boolean accepts(long token) {
        return outstanding != 0 && token == outstanding;
    }

    void dispatch(boolean stop, long now) {
        outstanding = 0;
        pending = true;
        stoppingAt = stop ? now : 0;
    }

    void apply(RecordingState reported, long startMs, long pauseMs, long totalMs, long now) {
        outstanding = 0;
        synced = true;
        pending = false;
        stoppingAt = 0;
        state = reported;
        boolean active = reported != RecordingState.NONE && reported != RecordingState.STARTING;
        boolean valid = startMs > 0 && startMs <= now && totalMs >= 0;
        if (reported == RecordingState.PAUSED) {
            valid &= pauseMs >= startMs && pauseMs <= now;
        }
        start = active && valid ? startMs : 0;
        pauseAt = reported == RecordingState.PAUSED ? pauseMs : 0;
        pausedMs = totalMs;
    }

    boolean needsSync() {
        return !synced || pending || state == RecordingState.STARTING
                || (state != RecordingState.NONE && state != RecordingState.WAITING_FOR_CAMERA && start == 0);
    }

    Primary primary() {
        if (needsSync()) return Primary.DISABLED;
        switch (state) {
            case NONE: return Primary.START;
            case IN_PROGRESS: return Primary.PAUSE;
            case PAUSED: return Primary.RESUME;
            case WAITING_FOR_CAMERA: return Primary.WAIT;
            default: return Primary.DISABLED;
        }
    }

    boolean showStop() {
        return synced && (start > 0 || state == RecordingState.WAITING_FOR_CAMERA);
    }

    boolean canStop() {
        return showStop() && !pending;
    }

    boolean showDuration(boolean previewReady) {
        return synced && (start > 0 || (state == RecordingState.NONE && !pending && previewReady));
    }

    boolean ticking() {
        return synced && stoppingAt == 0 && start > 0 && state != RecordingState.PAUSED;
    }

    long elapsed(long now) {
        if (start == 0) return 0;
        long end = stoppingAt > 0 ? stoppingAt : now;
        return Math.max(0L, (pauseAt > 0 ? pauseAt : end) - start - pausedMs);
    }

    String duration(long now) {
        long seconds = elapsed(now) / 1000L;
        return String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
    }
}
