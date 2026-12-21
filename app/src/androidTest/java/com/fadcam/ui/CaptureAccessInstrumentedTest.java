package com.fadcam.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;

import androidx.activity.result.ActivityResult;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.fadcam.Constants;
import com.fadcam.SharedPreferencesManager;
import com.fadcam.util.PreferencesBackupUtil;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class CaptureAccessInstrumentedTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final SharedPreferencesManager prefs = SharedPreferencesManager.getInstance(context);

    @Test public void privateDirectoryAndCancellationDoNotRequireMediaGrants() {
        assertEquals(SharedPreferencesManager.STORAGE_MODE_INTERNAL, prefs.getStorageMode());
        assertTrue(CaptureAccess.canSave(context));
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, CaptureAccess.picker().getAction());
        assertFalse(CaptureAccess.chooseDirectory(context, new ActivityResult(Activity.RESULT_CANCELED, null)));
        assertEquals(SharedPreferencesManager.STORAGE_MODE_INTERNAL, prefs.getStorageMode());
    }

    @Test public void backupCannotReplaceLightTheme() throws Exception {
        int night = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        assertEquals(Configuration.UI_MODE_NIGHT_NO, night);
        org.json.JSONObject backup = PreferencesBackupUtil.buildBackupJson(context);
        assertFalse(backup.has(Constants.PREF_APP_THEME));
        backup.put(Constants.PREF_APP_THEME, "Crimson Bloom");
        backup.put("clock_card_color", "#F44336");
        PreferencesBackupUtil.applyFromJson(context, backup);
        assertEquals(Constants.DEFAULT_APP_THEME, prefs.sharedPreferences.getString(Constants.PREF_APP_THEME, null));
        assertEquals(SharedPreferencesManager.DEFAULT_CLOCK_CARD_COLOR, prefs.getClockCardColor());
    }
}
