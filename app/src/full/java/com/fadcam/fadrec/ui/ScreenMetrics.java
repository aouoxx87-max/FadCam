package com.fadcam.fadrec.ui;

import android.content.Context;
import android.graphics.Color;
import com.fadcam.ui.utils.StorageProgressRingView;
import android.net.Uri;
import android.os.Build;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.DocumentsContract;
import android.util.Size;
import android.view.View;
import android.widget.TextView;

import com.fadcam.Constants;
import com.fadcam.R;
import com.fadcam.SharedPreferencesManager;
import com.fadcam.StreamingMode;
import com.fadcam.fadrec.ScreenSession;
import com.fadcam.fadrec.services.ScreenRecordingService;
import com.fadcam.streaming.RemoteStreamManager;
import com.fadcam.utils.RecordingStoragePaths;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class ScreenMetrics {
    private final View root;
    private final TextView quality, remaining, capacity;
    private final SharedPreferencesManager prefs;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private int generation;

    ScreenMetrics(View root, SharedPreferencesManager prefs) {
        this.root = root;
        this.prefs = prefs;
        quality = root.findViewById(R.id.qualityValue);
        remaining = root.findViewById(R.id.remainingValue);
        capacity = root.findViewById(R.id.capacityValue);
    }

    void refresh() {
        root.removeCallbacks(periodic);
        int request = ++generation;
        Context context = root.getContext().getApplicationContext();
        ScreenSession session = ScreenRecordingService.snapshot();
        boolean active = session.active();
        Size size = active ? new Size(session.width(), session.height()) : prefs.getScreenRecordingResolution();
        int fps = active ? session.fps() : prefs.getScreenRecordingFrameRate();
        int shortSide = Math.min(size.getWidth(), size.getHeight());
        quality.setText(shortSide > 0 && fps > 0 ? context.getString(R.string.screen_quality, shortSide, fps) : "—");
        quality.setContentDescription(context.getString(R.string.screen_label) + " " + size.getWidth()
                + " × " + size.getHeight() + " · " + fps + " fps");
        String tree = active ? session.tree() : storageTree();
        int video = active ? session.videoBitrate() : prefs.getScreenRecordingBitrate();
        int rate = video > 0 ? video : ScreenRecordingService.calculateBitrate(size.getWidth(), size.getHeight(), fps);
        boolean audio = active ? session.audio() : !Constants.AUDIO_SOURCE_NONE.equals(prefs.getScreenRecordingAudioSource());
        boolean stream = active ? session.streamOnly() : prefs.getStreamingMode() == StreamingMode.STREAM_ONLY
                && RemoteStreamManager.getInstance().isStreamingEnabled();
        remaining.setTextColor(Color.parseColor(prefs.sharedPreferences.getString(Constants.PREF_HOME_TIME_LEFT_COLOR, "#132448")));
        if (!sampled || !java.util.Objects.equals(previousTree, tree)) {
            sampled = true;
            remaining.setText("—");
            capacity.setText("—");
            previousTree = tree;
        }
        io.execute(() -> {
            StatFs volume = sample(context, tree);
            long bytes = volume == null ? -1 : volume.getAvailableBytes();
            long seconds = ScreenSession.remaining(bytes, rate, audio, stream);
            root.post(() -> {
                if (request != generation) return;
                displayCapacity(volume, bytes);
                remaining.setText(seconds < 0 ? "—" : context.getString(R.string.screen_remaining,
                        seconds / 3600, seconds / 60 % 60));
                root.postDelayed(periodic, 15000);
            });
        });
    }

    private String previousTree;
    private boolean sampled;
    private final Runnable periodic = this::refresh;

    private void displayCapacity(StatFs volume, long bytes) {
        String style = prefs.sharedPreferences.getString(Constants.PREF_HOME_STORAGE_INDICATOR_STYLE, "");
        boolean custom = volume != null && !style.isEmpty();
        StorageProgressRingView progress = root.findViewById(R.id.capacityProgress);
        root.findViewById(R.id.capacityIcon).setVisibility(custom ? View.GONE : View.VISIBLE);
        progress.setVisibility(custom ? View.VISIBLE : View.GONE);
        if (volume == null) {
            capacity.setText("—");
            return;
        }
        long total = volume.getTotalBytes();
        if (custom && total > 0) {
            progress.setIndicatorStyle(switch (style) {
                case "micro_pill_bar" -> StorageProgressRingView.STYLE_MICRO_PILL_BAR;
                case "vertical_bar" -> StorageProgressRingView.STYLE_VERTICAL_BAR;
                default -> StorageProgressRingView.STYLE_RING;
            });
            progress.setProgress((float) bytes / total);
        }
        boolean showTotal = prefs.sharedPreferences.getBoolean(Constants.PREF_HOME_STORAGE_SHOW_TOTAL, false);
        capacity.setText(showTotal ? String.format(Locale.getDefault(), "%.1f/%.1f GB", bytes / 1e9, total / 1e9)
                : String.format(Locale.getDefault(), "%.2f GB", bytes / 1e9));
    }

    private String storageTree() {
        return SharedPreferencesManager.STORAGE_MODE_CUSTOM.equals(prefs.getStorageMode())
                ? java.util.Objects.toString(prefs.getCustomStorageUri(), "") : null;
    }

    private static StatFs sample(Context context, String tree) {
        try {
            File dir = tree == null ? context.getExternalFilesDir(null) : volume(context, tree);
            return dir == null ? null : new StatFs(dir.getAbsolutePath());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static File volume(Context context, String tree) {
        Uri uri = Uri.parse(tree);
        if (Build.VERSION.SDK_INT < 30 || !"com.android.externalstorage.documents".equals(uri.getAuthority())
                || RecordingStoragePaths.getSafBaseDir(context, tree) == null) return null;
        String id = DocumentsContract.getTreeDocumentId(uri).split(":", 2)[0];
        for (StorageVolume volume : context.getSystemService(StorageManager.class).getStorageVolumes()) {
            if (volume.isPrimary() ? "primary".equals(id) : id.equalsIgnoreCase(volume.getUuid())) {
                return volume.getDirectory();
            }
        }
        return null;
    }

    void pause() {
        generation++;
        root.removeCallbacks(periodic);
    }

    void close() {
        pause();
        io.shutdownNow();
    }
}
