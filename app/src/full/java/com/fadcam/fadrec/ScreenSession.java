package com.fadcam.fadrec;

import com.fadcam.Constants;

public record ScreenSession(long id, long sequence, ScreenRecordingState state, boolean starting,
        boolean previewOnly, boolean attached, long start, long frozenAt, String source,
        boolean audio, boolean muted, int width, int height, int fps, int videoBitrate,
        boolean streamOnly, String tree, Result result) {
    public enum Result { NONE, SAVED, FRAGMENTS, FAILED, STREAM_ONLY }

    public static final ScreenSession IDLE = new ScreenSession(0, 0, ScreenRecordingState.NONE,
            false, false, false, 0, 0, Constants.AUDIO_SOURCE_NONE, false, false,
            0, 0, 0, 0, false, null, Result.NONE);

    public boolean active() {
        return state != ScreenRecordingState.NONE;
    }

    public long elapsed(long now) {
        long end = state == ScreenRecordingState.IN_PROGRESS ? now : frozenAt;
        return start <= 0 || end <= 0 ? -1 : Math.max(0, end - start);
    }

    public static long remaining(long bytes, int video, boolean audio, boolean streamOnly) {
        if (streamOnly || bytes < 0 || video <= 0) return -1;
        return (long) (bytes * 8.0 / (video + (audio ? Constants.DEFAULT_AUDIO_BITRATE : 0L)));
    }
}
