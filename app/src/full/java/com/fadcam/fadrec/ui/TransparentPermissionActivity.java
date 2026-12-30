package com.fadcam.fadrec.ui;

import android.os.Bundle;
import androidx.activity.ComponentActivity;

public class TransparentPermissionActivity extends ComponentActivity {
    private final RecordingConsent consent = new RecordingConsent(this, () -> this, sent -> finish());

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        consent.restore(saved);
        if (saved == null) consent.begin();
    }

    @Override protected void onDestroy() {
        consent.destroy(isChangingConfigurations());
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        consent.save(out);
    }
}
