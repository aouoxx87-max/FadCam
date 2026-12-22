package com.fadcam;

import static com.fadcam.Constants.*;
import static com.fadcam.SharedPreferencesManager.resolveHomeMode;
import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class HomeModeTest {
    @Test public void capabilityAndActualSessionsPrecedeStalePreferences() {
        assertEquals(MODE_FADCAM, resolveHomeMode("obsolete", true, false, false));
        assertEquals(MODE_FADCAM, resolveHomeMode(MODE_FADREC, false, false, true));
        assertEquals(MODE_FADREC, resolveHomeMode("obsolete", true, false, true));
        assertEquals(MODE_FADCAM, resolveHomeMode(MODE_FADREC, true, true, false));
        assertEquals(MODE_FADREC, resolveHomeMode(MODE_FADREC, true, true, true));
        assertEquals(MODE_FADREC, resolveHomeMode(MODE_FADREC, true, false, false));
    }
}
