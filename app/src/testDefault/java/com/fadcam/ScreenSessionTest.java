package com.fadcam;

import com.fadcam.fadrec.ScreenSession;
import com.fadcam.fadrec.ScreenRecordingState;
import org.junit.Test;
import static org.junit.Assert.*;
import static com.fadcam.fadrec.ScreenRecordingState.*;

public class ScreenSessionTest {
    private ScreenSession session(ScreenRecordingState state, long start, long frozen) {
        return new ScreenSession(1, 1, state, false, false, false, start, frozen, Constants.AUDIO_SOURCE_NONE,
                false, false, 1080, 1920, 30, 8000000, false, null, ScreenSession.Result.NONE);
    }

    @Test public void pauseAndStopUseFrozenAnchorAndResumeMovesStartOnlyOnce() {
        assertEquals(12000, session(IN_PROGRESS, 1000, 0).elapsed(13000));
        assertEquals(12000, session(PAUSED, 1000, 13000).elapsed(18000));
        assertEquals(12000, session(STOPPING, 1000, 13000).elapsed(18000));
        assertEquals(15000, session(IN_PROGRESS, 6000, 0).elapsed(21000));
        assertEquals(-1, session(PAUSED, 1000, 0).elapsed(18000));
        assertEquals(-1, ScreenSession.IDLE.elapsed(18000));
        assertEquals(0, session(IN_PROGRESS, 1000, 0).elapsed(999));
    }

    @Test public void estimateUsesOnlyCurrentFreeBytesAndTracks() {
        assertEquals(1000, ScreenSession.remaining(1000000000, 8000000, false, false));
        assertEquals(976, ScreenSession.remaining(1000000000, 8000000, true, false));
        assertEquals(0, ScreenSession.remaining(0, 8000000, true, false));
        assertEquals(-1, ScreenSession.remaining(-1, 8000000, true, false));
        assertEquals(-1, ScreenSession.remaining(1000000000, 8000000, true, true));
    }
}
