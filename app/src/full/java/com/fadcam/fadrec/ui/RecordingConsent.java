package com.fadcam.fadrec.ui;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import androidx.activity.result.ActivityResultCaller;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.fadcam.Constants;
import com.fadcam.R;
import com.fadcam.SharedPreferencesManager;
import com.fadcam.fadrec.MediaProjectionHelper;
import com.fadcam.fadrec.services.ScreenRecordingService;
import com.fadcam.ui.CaptureAccess;

import java.util.function.Supplier;

final class RecordingConsent {
    private final Supplier<Context> host;
    private final java.util.function.Consumer<Boolean> done;
    private final ActivityResultLauncher<String> audio;
    private final ActivityResultLauncher<Intent> projection;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean waiting, silent, offeringSilent, releasing;
    private long deadline, origin;

    RecordingConsent(ActivityResultCaller caller, Supplier<Context> host, java.util.function.Consumer<Boolean> done) {
        this.host = host;
        this.done = done;
        audio = caller.registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            if (granted) request(false);
            else offerSilent();
        });
        projection = caller.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (waiting && origin == ScreenRecordingService.snapshot().id()
                    && result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                boolean sent = new MediaProjectionHelper(host.get()).startScreenRecording(result.getResultCode(), result.getData(), silent);
                waiting = silent = false;
                done.accept(sent);
            } else {
                toast(R.string.fadrec_permission_denied);
                finish();
            }
        });
    }

    boolean pending() { return waiting; }

    void begin() {
        if (waiting) return;
        waiting = true;
        if (ScreenRecordingService.snapshot().previewOnly()) {
            releasing = true;
            new MediaProjectionHelper(host.get()).stopScreenPreview();
            beginAfterRelease();
        } else {
            checkAudio();
        }
    }

    private void awaitRelease() {
        if (!ScreenRecordingService.snapshot().previewOnly()) checkAudio();
        else if (android.os.SystemClock.elapsedRealtime() < deadline) handler.postDelayed(this::awaitRelease, 50);
        else finish();
    }

    private void checkAudio() {
        releasing = false;
        Context context = host.get();
        if (ScreenRecordingService.isSessionActive() || ScreenRecordingService.snapshot().starting()) {
            finish();
            return;
        }
        if (!CaptureAccess.canSave(context)) {
            toast(R.string.screen_rec_dir_error);
            finish();
            return;
        }
        String source = SharedPreferencesManager.getInstance(context).getScreenRecordingAudioSource();
        if (Constants.AUDIO_SOURCE_INTERNAL.equals(source) && Build.VERSION.SDK_INT < 29) {
            toast(R.string.fadrec_screen_recording_unavailable);
            finish();
        } else if (!Constants.AUDIO_SOURCE_NONE.equals(source)
                && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            audio.launch(Manifest.permission.RECORD_AUDIO);
        } else {
            request(false);
        }
    }

    private void offerSilent() {
        offeringSilent = true;
        new AlertDialog.Builder(host.get())
                .setMessage(R.string.fadrec_mic_permission_needed_message)
                .setPositiveButton(R.string.fadrec_record_muted, (d, i) -> request(true))
                .setNegativeButton(android.R.string.cancel, (d, i) -> finish())
                .setOnCancelListener(d -> finish()).show();
    }

    private void request(boolean withoutAudio) {
        offeringSilent = false;
        silent = withoutAudio;
        origin = ScreenRecordingService.snapshot().id();
        try {
            Intent intent = new MediaProjectionHelper(host.get()).createScreenCaptureIntent();
            if (intent == null) {
                toast(R.string.fadrec_screen_recording_unavailable);
                finish();
                return;
            }
            projection.launch(intent);
        } catch (RuntimeException e) {
            toast(R.string.fadrec_screen_recording_start_failed);
            finish();
        }
    }

    private void toast(int message) {
        Toast.makeText(host.get(), message, Toast.LENGTH_SHORT).show();
    }

    private void finish() {
        waiting = silent = offeringSilent = releasing = false;
        done.accept(false);
    }

    void restore(Bundle saved) {
        if (saved == null) return;
        waiting = saved.getBoolean("waitingForProjection");
        silent = saved.getBoolean("silentRecording");
        origin = saved.getLong("recordOrigin");
        if (saved.getBoolean("offerSilent")) offerSilent();
        if (saved.getBoolean("releasingPreview")) beginAfterRelease();
    }

    private void beginAfterRelease() {
        releasing = true;
        deadline = android.os.SystemClock.elapsedRealtime() + 4000;
        handler.post(this::awaitRelease);
    }

    void destroy() {
        handler.removeCallbacksAndMessages(null);
    }

    void save(Bundle out) {
        out.putBoolean("waitingForProjection", waiting);
        out.putBoolean("silentRecording", silent);
        out.putLong("recordOrigin", origin);
        out.putBoolean("offerSilent", offeringSilent);
        out.putBoolean("releasingPreview", releasing);
    }
}
