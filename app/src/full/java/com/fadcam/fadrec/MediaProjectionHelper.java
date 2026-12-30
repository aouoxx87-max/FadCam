package com.fadcam.fadrec;

import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.view.Surface;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import com.fadcam.Constants;
import com.fadcam.FLog;
import com.fadcam.R;
import com.fadcam.fadrec.services.ScreenRecordingService;

public final class MediaProjectionHelper {
    private final Context context;

    public MediaProjectionHelper(Context context) { this.context = context; }

    public Intent createScreenCaptureIntent() {
        MediaProjectionManager manager = context.getSystemService(MediaProjectionManager.class);
        return manager == null ? null : manager.createScreenCaptureIntent();
    }

    public boolean startScreenRecording(String request, int resultCode, Intent data, boolean silent) {
        Intent start = grant(Constants.INTENT_ACTION_START_SCREEN_RECORDING, resultCode, data)
                .putExtra(Constants.EXTRA_SCREEN_RECORDING_FORCE_NO_AUDIO, silent);
        return sendGrant(start, request, ProjectionLease.Kind.RECORD);
    }

    public boolean startScreenPreview(String request, int resultCode, Intent data, Surface surface, int width, int height) {
        Intent preview = grant(Constants.INTENT_ACTION_START_SCREEN_PREVIEW_ONLY, resultCode, data);
        return sendGrant(withSurface(preview, surface, width, height), request, ProjectionLease.Kind.PREVIEW);
    }

    public boolean updateScreenPreviewSurface(Surface surface, int width, int height) {
        Intent change = ScreenRecordingService.command(context, Constants.INTENT_ACTION_CHANGE_SCREEN_PREVIEW_SURFACE);
        return send(withSurface(change, surface, width, height), false);
    }

    public boolean stopScreenPreview() {
        return send(ScreenRecordingService.command(context, Constants.INTENT_ACTION_STOP_SCREEN_PREVIEW_ONLY), false);
    }

    public boolean setScreenRecordingMuted(boolean muted) {
        return send(ScreenRecordingService.command(context, Constants.INTENT_ACTION_SET_SCREEN_RECORDING_MUTE)
                .putExtra(Constants.EXTRA_SCREEN_RECORDING_MUTED, muted), false);
    }

    public boolean control(String action) {
        return send(ScreenRecordingService.command(context, action), false);
    }

    private Intent grant(String action, int code, Intent data) {
        return ScreenRecordingService.command(context, action)
                .putExtra("resultCode", code).putExtra("permissionData", data);
    }

    private Intent withSurface(Intent intent, Surface surface, int width, int height) {
        return intent.putExtra("SURFACE", surface).putExtra("SURFACE_WIDTH", width).putExtra("SURFACE_HEIGHT", height);
    }

    private boolean sendGrant(Intent intent, String id, ProjectionLease.Kind kind) {
        if (!ProjectionLease.PROCESS.post(id, kind)) return false;
        boolean sent = send(intent.putExtra(ProjectionLease.EXTRA, id), true);
        if (!sent) ProjectionLease.PROCESS.rejectPosted(id);
        return sent;
    }

    private boolean send(Intent intent, boolean start) {
        try {
            if (!start) return context.startService(intent) != null;
            ContextCompat.startForegroundService(context, intent);
            return true;
        } catch (RuntimeException error) {
            FLog.e("MediaProjectionHelper", "Cannot dispatch " + intent.getAction(), error);
            Toast.makeText(context, R.string.screen_command_failed, Toast.LENGTH_SHORT).show();
            return false;
        }
    }
}
