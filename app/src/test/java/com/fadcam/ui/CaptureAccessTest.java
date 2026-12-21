package com.fadcam.ui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class CaptureAccessTest {
    @Test public void grantAndSkipAreIndependentForEveryStep() {
        for (int mask = 0; mask < 16; mask++) {
            boolean camera = (mask & 1) != 0;
            boolean audio = (mask & 2) != 0;
            boolean skippedCamera = (mask & 4) != 0;
            boolean skippedAudio = (mask & 8) != 0;
            String expected = (mask & 5) == 0 ? "android.permission.CAMERA"
                    : (mask & 10) == 0 ? "android.permission.RECORD_AUDIO" : null;
            assertEquals(expected, CaptureAccess.next(camera, audio, skippedCamera, skippedAudio));
        }
    }

    @Test public void privateFolderNeedsNoGrantAndCustomFolderNeedsBothGrants() {
        for (int mask = 0; mask < 8; mask++) {
            boolean writable = (mask & 1) != 0;
            boolean read = (mask & 2) != 0;
            boolean write = (mask & 4) != 0;
            assertEquals(writable, CaptureAccess.canSave(false, writable, read, write));
            assertEquals(mask == 7, CaptureAccess.canSave(true, writable, read, write));
        }
    }
}
