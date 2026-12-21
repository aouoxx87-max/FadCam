package com.fadcam.ui;

import static com.fadcam.RecordingState.*;
import static com.fadcam.ui.CameraHomeState.Primary.*;
import static org.junit.Assert.*;

import org.junit.Test;

public class CameraHomeStateTest {
    private final CameraHomeState home = new CameraHomeState();

    @Test public void idleCanStartWithOrWithoutPreview() {
        assertEquals(DISABLED, home.primary());
        home.apply(NONE, 0, 0, 0, 90000);
        assertFalse(home.showDuration(false));
        assertTrue(home.showDuration(true));
        assertEquals("00:00:00", home.duration(90000));
        assertEquals(START, home.primary());
        assertFalse(home.canStop());
        home.dispatch(false, 90000L);
        assertEquals(DISABLED, home.primary());
        assertFalse(home.showDuration(true));
    }

    @Test public void startupAndInvalidAnchorsDoNotCountUptime() {
        home.apply(STARTING, 10, 0, 0, 90000);
        assertFalse(home.showDuration(true));
        home.apply(IN_PROGRESS, 0, 0, 0, 90000);
        assertEquals(0, home.elapsed(90000));
        assertFalse(home.ticking());
        assertFalse(home.canStop());
        assertTrue(home.needsSync());
        home.apply(PAUSED, 1000, 0, 0, 90000);
        assertFalse(home.showDuration(false));
        home.apply(IN_PROGRESS, 95000, 0, 0, 90000);
        assertEquals(DISABLED, home.primary());
    }

    @Test public void repeatedStartPauseAndResumeUseTheServiceTimeline() {
        home.apply(IN_PROGRESS, 1000, 0, 0, 1000);
        home.apply(IN_PROGRESS, 1000, 0, 0, 8000);
        assertTrue(home.showDuration(false));
        assertTrue(home.ticking());
        assertEquals(PAUSE, home.primary());
        assertTrue(home.canStop());
        home.dispatch(false, 13000L);
        assertFalse(home.canStop());
        home.apply(PAUSED, 1000, 13000, 0, 18000);
        assertFalse(home.ticking());
        assertEquals("00:00:12", home.duration(18000));
        assertEquals(RESUME, home.primary());
        assertTrue(home.canStop());
        home.apply(IN_PROGRESS, 1000, 0, 5000, 18000);
        assertEquals("00:00:15", home.duration(21000));
        home.apply(PAUSED, 1000, 21000, 5000, 30000);
        assertEquals("00:00:15", home.duration(30000));
        home.apply(IN_PROGRESS, 1000, 0, 14000, 30000);
        assertEquals("01:00:15", home.duration(3630000));
    }

    @Test public void notificationStopAndRecreationInvalidateEarlierQueries() {
        long old = home.request();
        long latest = home.request();
        assertFalse(home.accepts(old));
        assertTrue(home.accepts(latest));
        home.apply(IN_PROGRESS, 1000, 0, 0, 4000);
        assertFalse(home.accepts(latest));
        long beforeRotation = home.request();
        home.detach();
        assertFalse(home.ticking());
        assertFalse(home.accepts(beforeRotation));
        CameraHomeState recreated = new CameraHomeState();
        recreated.request();
        assertFalse(recreated.accepts(beforeRotation));
        recreated.apply(PAUSED, 1000, 13000, 2000, 18000);
        assertEquals("00:00:10", recreated.duration(18000));
        recreated.apply(NONE, 0, 0, 0, 19000);
        assertFalse(recreated.showStop());
        assertFalse(recreated.showDuration(false));
        assertEquals(START, recreated.primary());
    }

    @Test public void waitingHasOnlyAnExplicitExitAndStoppingLocksBothControls() {
        home.apply(WAITING_FOR_CAMERA, 0, 0, 0, 1000);
        assertEquals(WAIT, home.primary());
        assertTrue(home.canStop());
        assertFalse(home.showDuration(false));
        home.apply(WAITING_FOR_CAMERA, 1000, 0, 0, 2000);
        assertTrue(home.ticking());
        long stale = home.request();
        home.dispatch(true, 2000L);
        assertEquals("00:00:01", home.duration(90000));
        assertFalse(home.accepts(stale));
        assertTrue(home.showStop());
        assertFalse(home.canStop());
        assertFalse(home.ticking());
        assertEquals(DISABLED, home.primary());
    }
}
