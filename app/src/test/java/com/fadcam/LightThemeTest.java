package com.fadcam;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LightThemeTest {
    @Test public void onlyTheFirstReadMigratesOldThemes() {
        for (Object old : new Object[]{null, "Crimson Bloom", "AMOLED", "Midnight Dusk", 123}) {
            assertTrue(SharedPreferencesManager.needsThemeMigration(old));
            assertFalse(SharedPreferencesManager.needsThemeMigration(Constants.DEFAULT_APP_THEME));
        }
        assertFalse(SharedPreferencesManager.needsThemeMigration("Snow Veil"));
    }

    @Test public void onlyGeneratedClockColorsAreReset() {
        org.junit.Assert.assertNull(SharedPreferencesManager.customClockColor("Crimson Bloom", "#F44336"));
        org.junit.Assert.assertNull(SharedPreferencesManager.customClockColor("Snow Veil", "#e0e0e0"));
        org.junit.Assert.assertNull(SharedPreferencesManager.customClockColor("AMOLED", "#424242"));
        org.junit.Assert.assertEquals("#F44336", SharedPreferencesManager.customClockColor("Snow Veil", "#F44336"));
    }
}
