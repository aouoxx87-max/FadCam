package com.fadcam.ui;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.widget.Toast;

import androidx.activity.result.ActivityResult;
import androidx.core.content.ContextCompat;

import com.fadcam.FLog;
import com.fadcam.R;
import com.fadcam.SharedPreferencesManager;
import com.fadcam.utils.RecordingStoragePaths;

import java.io.File;

public final class CaptureAccess {
    static final String CAMERA = Manifest.permission.CAMERA;
    static final String AUDIO = Manifest.permission.RECORD_AUDIO;
    private static final int TREE_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION
            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;

    private CaptureAccess() {}

    static String next(boolean camera, boolean mic, boolean skipCamera, boolean skipMic) {
        if (!camera && !skipCamera) return CAMERA;
        if (!mic && !skipMic) return AUDIO;
        return null;
    }

    static boolean granted(Context context, String permission) {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean canSave(boolean custom, boolean writable, boolean read, boolean write) {
        return writable && (!custom || (read && write));
    }

    public static boolean canSave(Context context) {
        SharedPreferencesManager prefs = SharedPreferencesManager.getInstance(context);
        if (SharedPreferencesManager.STORAGE_MODE_CUSTOM.equals(prefs.getStorageMode())) {
            return writableTree(context, prefs.getCustomStorageUri());
        }
        File base = RecordingStoragePaths.getInternalBaseDir(context);
        if (base == null) return false;
        File directory = base.exists() ? base : base.getParentFile();
        return canSave(false, directory.isDirectory() && directory.canWrite(), false, false);
    }

    private static boolean writableTree(Context context, String uri) {
        for (android.content.UriPermission grant : context.getContentResolver().getPersistedUriPermissions()) {
            if (grant.getUri().toString().equals(uri)) {
                return canSave(true, RecordingStoragePaths.getSafBaseDir(context, uri) != null,
                        grant.isReadPermission(), grant.isWritePermission());
            }
        }
        return false;
    }

    static Intent picker() {
        return new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(TREE_FLAGS | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
    }

    static boolean chooseDirectory(Context context, ActivityResult result) {
        if (result.getResultCode() != Activity.RESULT_OK) return false;
        try {
            Intent data = result.getData();
            Uri uri = data == null ? null : data.getData();
            if (uri == null || !android.provider.DocumentsContract.isTreeUri(uri)
                    || (data.getFlags() & TREE_FLAGS) != TREE_FLAGS) {
                throw new SecurityException("Missing tree access");
            }
            if (RecordingStoragePaths.getSafBaseDir(context, uri.toString()) == null) {
                throw new SecurityException("Directory unavailable");
            }
            context.getContentResolver().takePersistableUriPermission(uri, TREE_FLAGS);
            SharedPreferencesManager.getInstance(context).sharedPreferences.edit()
                    .putString(SharedPreferencesManager.PREF_CUSTOM_STORAGE_URI, uri.toString())
                    .putString(SharedPreferencesManager.PREF_STORAGE_MODE, SharedPreferencesManager.STORAGE_MODE_CUSTOM)
                    .apply();
            return true;
        } catch (RuntimeException e) {
            FLog.w("Storage", "Cannot use selected directory", e);
            Toast.makeText(context, R.string.toast_cannot_write_custom_dir, Toast.LENGTH_LONG).show();
            return false;
        }
    }
}
