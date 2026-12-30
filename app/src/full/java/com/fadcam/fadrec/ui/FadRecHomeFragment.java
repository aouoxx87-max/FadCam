package com.fadcam.fadrec.ui;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;

import com.fadcam.Constants;
import com.fadcam.R;
import com.fadcam.SharedPreferencesManager;
import com.fadcam.fadrec.MediaProjectionHelper;
import com.fadcam.fadrec.ProjectionLease;
import com.fadcam.fadrec.ScreenRecordingState;
import com.fadcam.fadrec.ScreenSession;
import com.fadcam.fadrec.services.ScreenRecordingService;
import com.fadcam.ui.HomeSidebarFragment;
import com.fadcam.ui.OverlayNavUtil;
import com.fadcam.ui.helpers.HomeFragmentHelper;
import com.fadcam.ui.picker.OptionItem;
import com.fadcam.ui.picker.PickerBottomSheetFragment;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.Locale;

public final class FadRecHomeFragment extends Fragment implements TextureView.SurfaceTextureListener {
    private SharedPreferencesManager prefs;
    private HomeFragmentHelper helper;
    private MediaProjectionHelper projection;
    private ScreenMetrics metrics;
    private View fold, sleep, paused, hint;
    private MaterialButton primary, stop, mic, menu;
    private TextView duration;
    private android.widget.Button castStop;
    private TextureView texture;
    private Surface surface;
    private Intent previewGrant;
    private String previewLease;
    private boolean requestingPreview, requestingOverlay, waitingMenu, pending, showPreview, bound;
    private long boundSession, previewOrigin;
    private ScreenSession session = ScreenSession.IDLE;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final RecordingConsent consent = new RecordingConsent(this, this::requireContext, this::afterConsent);
    private final ActivityResultLauncher<Intent> previewPermission = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                requestingPreview = false;
                if (ProjectionLease.PROCESS.waiting(previewLease, ProjectionLease.Kind.PREVIEW) && result.getResultCode() == Activity.RESULT_OK && result.getData() != null
                        && previewOrigin == ScreenRecordingService.snapshot().id()) {
                    previewGrant = result.getData();
                    startPreviewWhenReady();
                } else {
                    ProjectionLease.PROCESS.cancelWait(previewLease);
                    previewLease = null;
                    toast(R.string.fadrec_permission_denied);
                }
                render();
            });
    private final ActivityResultLauncher<Intent> overlayPermission = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (requestingOverlay && Settings.canDrawOverlays(requireContext())) changeMenu(true);
                requestingOverlay = false;
                syncMenu();
            });
    private final ActivityResultLauncher<String> micPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> render());
    private final FragmentManager.OnBackStackChangedListener backStack = this::refresh;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Constants.BROADCAST_ON_SCREEN_RECORDING_STATE_CALLBACK.equals(intent.getAction())) {
                reconcile();
            } else if (com.fadcam.fadrec.cast.CastProjectionService.STATE.equals(intent.getAction())) {
                render();
            } else {
                syncMenu();
            }
        }
    };

    public static FadRecHomeFragment newInstance() { return new FadRecHomeFragment(); }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = SharedPreferencesManager.getInstance(requireContext());
        projection = new MediaProjectionHelper(requireContext().getApplicationContext());
        consent.restore(saved);
        if (saved != null) {
            previewLease = saved.getString("previewLease");
            requestingPreview = saved.getBoolean("requestingPreview") && ProjectionLease.PROCESS.waiting(previewLease, ProjectionLease.Kind.PREVIEW);
            previewOrigin = saved.getLong("previewOrigin");
            requestingOverlay = saved.getBoolean("requestingOverlay");
            showPreview = saved.getBoolean("showPreview");
            boundSession = saved.getLong("boundSession");
        }
    }

    @Override public void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        consent.save(out);
        out.putString("previewLease", previewLease);
        out.putBoolean("requestingPreview", requestingPreview);
        out.putLong("previewOrigin", previewOrigin);
        out.putBoolean("requestingOverlay", requestingOverlay);
        out.putBoolean("showPreview", showPreview);
        out.putLong("boundSession", boundSession);
    }

    @Override public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup parent, Bundle state) {
        return inflater.inflate(R.layout.fragment_home, parent, false);
    }

    @Override public void onViewCreated(@NonNull View root, Bundle state) {
        helper = new HomeFragmentHelper(this);
        helper.initializeComponents(root);
        metrics = new ScreenMetrics(root, prefs);
        bind(root);
        getParentFragmentManager().addOnBackStackChangedListener(backStack);
        IntentFilter filter = new IntentFilter(Constants.BROADCAST_ON_SCREEN_RECORDING_STATE_CALLBACK);
        filter.addAction(com.fadcam.fadrec.cast.CastProjectionService.STATE);
        for (String event : new String[]{"ANNOTATION_SERVICE_READY", "ANNOTATION_SERVICE_STOPPED",
                "ANNOTATION_SERVICE_PERMISSION_ERROR", "ACTION_SERVICE_TERMINATED"}) {
            filter.addAction("com.fadcam.fadrec." + event);
        }
        ContextCompat.registerReceiver(requireContext(), receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
        session = ScreenRecordingService.snapshot();
        render();
    }

    private void bind(View root) {
        fold = root.findViewById(R.id.screenFold);
        duration = root.findViewById(R.id.screenDuration);
        primary = root.findViewById(R.id.screenPrimary);
        stop = root.findViewById(R.id.screenStop);
        mic = root.findViewById(R.id.screenMic);
        menu = root.findViewById(R.id.screenMenu);
        sleep = root.findViewById(R.id.screenSleep);
        paused = root.findViewById(R.id.screenPaused);
        hint = root.findViewById(R.id.tvPreviewHint);
        texture = root.findViewById(R.id.textureView);
        texture.setSurfaceTextureListener(this);
        // Full-only overlay: do not replace the original three actions or their focus targets.
        android.widget.FrameLayout preview = (android.widget.FrameLayout) texture.getParent();
        android.widget.Button cast = new android.widget.Button(requireContext());
        cast.setId(R.id.fadcast_nearby);
        cast.setText(R.string.fadcast_to_mac);
        cast.setAllCaps(false);
        preview.addView(cast, new android.widget.FrameLayout.LayoutParams(-2, -2,
                android.view.Gravity.TOP | android.view.Gravity.END));
        castStop = new android.widget.Button(requireContext());
        castStop.setText(R.string.fadcast_stop);
        castStop.setVisibility(View.GONE);
        preview.addView(castStop, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP | android.view.Gravity.START));
        castStop.setOnClickListener(v -> com.fadcam.fadrec.cast.CastProjectionService.stopFromPhone((String)v.getTag()));
        cast.setOnClickListener(v -> {
            FragmentManager fm = getChildFragmentManager();
            if (!fm.isStateSaved() && fm.findFragmentByTag("fadcast.nearby") == null) {
                new com.fadcam.fadrec.cast.CastSheet().showNow(fm, "fadcast.nearby");
            }
        });
        primary.setBackgroundTintList(null);
        primary.setOnClickListener(v -> mainAction());
        stop.setOnClickListener(v -> command(() -> projection.control(Constants.INTENT_ACTION_STOP_SCREEN_RECORDING)));
        mic.setOnClickListener(v -> audioAction());
        menu.setOnClickListener(v -> toggleMenu());
        fold.setOnClickListener(v -> {
            prefs.sharedPreferences.edit().putBoolean(Constants.PREF_HOME_CARD_RAIL_FOLDED,
                    root.findViewById(R.id.screenMetrics).getVisibility() == View.VISIBLE).apply();
            foldMetrics();
        });
        ViewCompat.addAccessibilityAction(fold, getString(R.string.screen_home_options), (v, args) -> {
            openSidebar();
            return true;
        });
        fold.setOnLongClickListener(v -> { openSidebar(); return true; });
        root.findViewById(R.id.qualityRow).setOnClickListener(v -> OverlayNavUtil.show(requireActivity(),
                new ScreenRecordingSettingsFragment(), "ScreenRecordingSettingsFragment"));
        root.findViewById(R.id.capacityRow).setOnClickListener(v -> showStorageCustomizeSheet());
        root.findViewById(R.id.capacityRow).setOnLongClickListener(v -> {
            OverlayNavUtil.show(requireActivity(), new com.fadcam.ui.StorageSettingsFragment(), "StorageSettingsFragment");
            return true;
        });
        root.findViewById(R.id.remainingRow).setOnClickListener(v -> showTimeLeftColorSheet());
        root.findViewById(R.id.cardPreview).setOnLongClickListener(v -> { togglePreview(); return true; });
        foldMetrics();
    }

    private void openSidebar() {
        HomeSidebarFragment.newInstance().show(getParentFragmentManager(), "HomeSidebar");
    }

    private void foldMetrics() {
        boolean hidden = prefs.sharedPreferences.getBoolean(Constants.PREF_HOME_CARD_RAIL_FOLDED, false);
        requireView().findViewById(R.id.screenMetrics).setVisibility(hidden ? View.GONE : View.VISIBLE);
        fold.setRotation(hidden ? 0 : 180);
        fold.setNextFocusUpId(hidden ? R.id.segment_fadrec : R.id.qualityRow);
        for (int id : new int[]{R.id.segment_fadcam, R.id.segment_fadrec}) {
            requireView().findViewById(id).setNextFocusDownId(hidden ? R.id.screenFold : R.id.qualityRow);
        }
    }

    private void mainAction() {
        switch (session.state()) {
            case NONE -> { consent.begin(); render(); }
            case IN_PROGRESS -> command(() -> projection.control(Constants.INTENT_ACTION_PAUSE_SCREEN_RECORDING));
            case PAUSED -> command(() -> projection.control(Constants.INTENT_ACTION_RESUME_SCREEN_RECORDING));
            case STOPPING -> { }
        }
    }

    private void command(java.util.function.BooleanSupplier dispatch) {
        afterConsent(dispatch.getAsBoolean());
    }

    private void afterConsent(boolean sent) {
        pending = sent;
        render();
        ui.removeCallbacks(timeout);
        if (sent) ui.postDelayed(timeout, 2000);
    }

    private final Runnable timeout = () -> {
        pending = false;
        reconcile();
    };

    private void reconcile() {
        ScreenSession next = ScreenRecordingService.snapshot();
        if (next.sequence() != session.sequence()) {
            pending = false;
            ui.removeCallbacks(timeout);
        }
        boolean changed = session.active() != next.active() || session.id() != next.id();
        session = next;
        if (boundSession != session.id() || !session.active()) showPreview = false;
        if (!showPreview && !session.previewOnly()) bound = false;
        if (!visible()) {
            if (session.previewOnly() && isHidden()) projection.stopScreenPreview();
            return;
        }
        if (changed) metrics.refresh();
        attach();
        render();
    }

    private boolean visible() { return isResumed() && !isHidden() && getView() != null; }

    private void render() {
        if (getView() == null) return;
        boolean recording = session.state() == ScreenRecordingState.IN_PROGRESS;
        String liveCast = com.fadcam.fadrec.cast.CastProjectionService.currentId();
        castStop.setTag(liveCast);
        castStop.setVisibility(liveCast == null ? View.GONE : View.VISIBLE);
        boolean castBusy = ProjectionLease.PROCESS.castBusy();
        boolean locked = castBusy || pending || requestingPreview || previewGrant != null || consent.pending()
                || session.starting() || session.state() == ScreenRecordingState.STOPPING;
        primary.setEnabled(!locked);
        primary.setAlpha(locked ? 0.55f : 1);
        primary.setText(castBusy ? R.string.fadcast_recording_unavailable : session.state() == ScreenRecordingState.STOPPING ? R.string.screen_stopping : !session.active() ? R.string.screen_start : recording ? R.string.screen_pause : R.string.button_resume);
        primary.setIconResource(session.state() == ScreenRecordingState.STOPPING ? R.drawable.stop_rounded : recording ? R.drawable.ic_pause_24 : R.drawable.play_button_rounded);
        primary.setBackgroundResource(recording ? R.drawable.camera_pause : R.drawable.camera_start);
        int tint = recording ? Color.rgb(31,41,55) : Color.WHITE;
        primary.setTextColor(tint);
        primary.setIconTint(ColorStateList.valueOf(tint));
        duration.setVisibility(session.active() ? View.VISIBLE : View.GONE);
        duration.setCompoundDrawablesRelativeWithIntrinsicBounds(recording ? R.drawable.camera_record_dot
                : R.drawable.camera_paused_dot, 0, 0, 0);
        stop.setVisibility(session.active() ? View.VISIBLE : View.GONE);
        stop.setEnabled(!locked);
        fold.setNextFocusDownId(session.active() ? R.id.screenStop : R.id.screenPrimary);
        primary.setNextFocusUpId(session.active() ? R.id.screenStop : R.id.screenFold);
        boolean preview = bound && session.attached() && (session.previewOnly() || showPreview);
        sleep.setVisibility(preview ? View.GONE : View.VISIBLE);
        texture.setAlpha(preview ? 1 : 0);
        boolean compact = session.active() && getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        hint.setVisibility(compact ? View.GONE : View.VISIBLE);
        sleep.setPadding(0, 0, 0, session.active() && !compact ? Math.round(52 * getResources().getDisplayMetrics().density) : 0);
        paused.setVisibility(preview && session.state() == ScreenRecordingState.PAUSED ? View.VISIBLE : View.GONE);
        mic.setEnabled(!locked);
        renderMic();
        tick();
    }

    private final Runnable timer = this::tick;

    private void tick() {
        ui.removeCallbacks(timer);
        if (!session.active()) return;
        long elapsed = session.elapsed(SystemClock.elapsedRealtime());
        long s = elapsed / 1000;
        duration.setText(elapsed < 0 ? "—" : String.format(Locale.US, "%02d:%02d:%02d", s/3600, s/60%60, s%60));
        if (visible() && session.state() == ScreenRecordingState.IN_PROGRESS) {
            ui.postDelayed(timer, 1000 - elapsed % 1000);
        }
    }

    private void togglePreview() {
        if (!primary.isEnabled()) return;
        if (session.active()) {
            showPreview = !showPreview;
            boundSession = session.id();
            if (showPreview) attach();
            else detach();
        } else if (session.previewOnly()) {
            command(projection::stopScreenPreview);
        } else if (surface != null && surface.isValid()) {
            Intent request = projection.createScreenCaptureIntent();
            if (request == null) {
                toast(R.string.fadrec_screen_recording_unavailable);
                return;
            }
            previewOrigin = session.id();
            previewLease = ProjectionLease.PROCESS.reserve(ProjectionLease.Kind.PREVIEW);
            if (previewLease == null) { toast(R.string.fadcast_projection_busy); return; }
            requestingPreview = true;
            try { previewPermission.launch(request); } catch (RuntimeException failure) {
                ProjectionLease.PROCESS.cancelWait(previewLease); previewLease = null; requestingPreview = false; toast(R.string.fadrec_permission_denied);
            }
        }
        render();
    }

    private void startPreviewWhenReady() {
        if (previewGrant == null || surface == null || !visible()) return;
        Intent grant = previewGrant;
        previewGrant = null;
        bound = true;
        String request = previewLease;
        previewLease = null;
        command(() -> projection.startScreenPreview(request, Activity.RESULT_OK, grant, surface, texture.getWidth(), texture.getHeight()));
    }

    private void attach() {
        if (!visible() || bound || surface == null || !(showPreview || session.previewOnly())) return;
        bound = projection.updateScreenPreviewSurface(surface, texture.getWidth(), texture.getHeight());
    }

    private void detach() {
        if (!bound) return;
        bound = false;
        if (session.active() || session.previewOnly()) projection.updateScreenPreviewSurface(null, 0, 0);
    }

    @Override public void onSurfaceTextureAvailable(@NonNull SurfaceTexture t, int w, int h) {
        surface = new Surface(t);
        startPreviewWhenReady();
        attach();
    }

    @Override public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture t, int w, int h) {
        if (bound) projection.updateScreenPreviewSurface(surface, w, h);
    }

    @Override public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture t) {
        releaseSurface();
        return true;
    }

    @Override public void onSurfaceTextureUpdated(@NonNull SurfaceTexture t) {}

    private void releaseSurface() {
        detach();
        if (surface != null) surface.release();
        surface = null;
    }

    private void toggleMenu() {
        if (Settings.canDrawOverlays(requireContext())) {
            changeMenu(!AnnotationService.isReady());
        } else {
            requestingOverlay = true;
            overlayPermission.launch(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + requireContext().getPackageName())));
            syncMenu();
        }
    }

    private void changeMenu(boolean enable) {
        Intent intent = new Intent(requireContext(), AnnotationService.class);
        waitingMenu = true;
        ui.postDelayed(menuTimeout, 4000);
        try {
            if (enable) ContextCompat.startForegroundService(requireContext(), intent);
            else requireContext().stopService(intent);
            menu.setEnabled(false);
        } catch (RuntimeException e) {
            waitingMenu = false;
            toast(R.string.fadrec_overlay_permission_required);
            syncMenu();
        }
    }

    private final Runnable menuTimeout = () -> {
        if (waitingMenu && !AnnotationService.isReady()) requireContext().stopService(new Intent(requireContext(), AnnotationService.class));
        waitingMenu = false;
        syncMenu();
    };

    private void syncMenu() {
        boolean allowed = Settings.canDrawOverlays(requireContext());
        boolean on = allowed && AnnotationService.isReady();
        if (!allowed && AnnotationService.isReady()) requireContext().stopService(new Intent(requireContext(), AnnotationService.class));
        if (on || menu.isSelected()) {
            waitingMenu = false;
            ui.removeCallbacks(menuTimeout);
        }
        prefs.setFloatingControlsEnabled(on);
        menu.setEnabled(!requestingOverlay && !waitingMenu);
        menu.setSelected(on);
        menu.setBackgroundTintList(ColorStateList.valueOf(on ? requireContext().getColor(R.color.light_selected) : Color.TRANSPARENT));
        menu.setCornerRadius(Math.round(12 * getResources().getDisplayMetrics().density));
        int color = requireContext().getColor(on ? R.color.light_selected_text : R.color.light_text);
        menu.setIconTint(ColorStateList.valueOf(color));
        menu.setTextColor(color);
    }

    private void audioAction() {
        if (!session.active()) showAudioSourcePicker();
        else if (!session.audio()) toast(R.string.screen_no_audio);
        else command(() -> projection.setScreenRecordingMuted(!session.muted()));
    }

    private void renderMic() {
        String source = session.active() ? session.source() : prefs.getScreenRecordingAudioSource();
        boolean muted = session.active() ? session.muted() : prefs.isScreenRecordingMuted();
        boolean available = session.active() ? session.audio() : !Constants.AUDIO_SOURCE_NONE.equals(source)
                && requireContext().checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        boolean internal = Constants.AUDIO_SOURCE_INTERNAL.equals(source);
        mic.setText(!available ? R.string.screen_off : muted ? R.string.watch_audio_muted
                : internal ? R.string.screen_internal : R.string.screen_mic);
        mic.setIconResource(!available || muted ? R.drawable.ic_mic_off : internal ? R.drawable.screen_monitor : R.drawable.ic_mic_on);
    }

    private void toast(int text) { Toast.makeText(requireContext(), text, Toast.LENGTH_SHORT).show(); }

    private void refresh() {
        if (!visible()) return;
        helper.syncModeSwitcherToCurrentPreference();
        foldMetrics();
        reconcile();
        syncMenu();
        metrics.refresh();
        startPreviewWhenReady();
    }

    @Override public void onResume() {
        super.onResume();
        refresh();
    }

    @Override public void onPause() {
        ui.removeCallbacks(timer);
        metrics.pause();
        detach();
        super.onPause();
    }

    @Override public void onStop() {
        if (session.previewOnly() && !requireActivity().isChangingConfigurations()
                && !requireActivity().getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            projection.stopScreenPreview();
        }
        super.onStop();
    }

    @Override public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (getView() == null) return;
        if (!hidden) refresh();
        else {
            ui.removeCallbacks(timer);
            metrics.pause();
            detach();
            if (session.previewOnly()) projection.stopScreenPreview();
        }
    }

    @Override public void onDestroy() {
        boolean changing = getActivity() != null && requireActivity().isChangingConfigurations();
        consent.destroy(changing);
        if (!changing || !requestingPreview) ProjectionLease.PROCESS.cancelWait(previewLease);
        super.onDestroy();
    }

    @Override public void onDestroyView() {
        ui.removeCallbacksAndMessages(null);
        pending = waitingMenu = false;
        getParentFragmentManager().removeOnBackStackChangedListener(backStack);
        requireContext().unregisterReceiver(receiver);
        helper.onDestroy();
        metrics.close();
        texture.setSurfaceTextureListener(null);
        releaseSurface();
        super.onDestroyView();
    }

    private void showAudioSourcePicker() {
        ArrayList<OptionItem> items = new ArrayList<>();
        items.add(new OptionItem(Constants.AUDIO_SOURCE_NONE, getString(R.string.fadrec_audio_source_none),
                null, null, null, null, null, null, "volume_off"));
        items.add(new OptionItem(Constants.AUDIO_SOURCE_MIC, getString(R.string.fadrec_audio_source_mic),
                null, null, null, null, null, null, "mic"));
        items.add(new OptionItem(Constants.AUDIO_SOURCE_INTERNAL, getString(R.string.fadrec_audio_source_internal),
                null, null, null, null, null, null, "speaker"));
        String system = SharedPreferencesManager.AUDIO_INPUT_SOURCE_PHONE;
        items.add(new OptionItem(system, getString(R.string.screen_rec_audio_device_default),
                null, null, null, null, null, null, "settings_overscan"));
        var manager = requireContext().getSystemService(android.media.AudioManager.class);
        var devices = new java.util.HashMap<String, android.media.AudioDeviceInfo>();
        String selected = prefs.getScreenRecordingAudioSource();
        for (var device : manager.getDevices(android.media.AudioManager.GET_DEVICES_INPUTS)) {
            if (!com.fadcam.utils.AudioDeviceResolver.isExternalInputDevice(device.getType())) continue;
            String id = "dev:" + device.getId();
            String name = String.valueOf(device.getProductName());
            devices.put(id, device);
            items.add(new OptionItem(id, name, getDeviceTypeLabel(device.getType()), null, null, null, null, null, "mic"));
            if (Constants.AUDIO_SOURCE_MIC.equals(selected) && prefs.getScreenRecordingAudioDeviceType() == device.getType()
                    && name.equals(prefs.getScreenRecordingAudioDeviceName())) selected = id;
        }
        String key = "screen_audio";
        getParentFragmentManager().setFragmentResultListener(key, getViewLifecycleOwner(), (k, b) -> {
            String id = b.getString(PickerBottomSheetFragment.BUNDLE_SELECTED_ID);
            if (id == null || session.active() || consent.pending()) return;
            var device = devices.get(id);
            if (device != null || system.equals(id) || Constants.AUDIO_SOURCE_MIC.equals(id)) {
                prefs.setScreenRecordingAudioInputSource(device == null ? system : SharedPreferencesManager.AUDIO_INPUT_SOURCE_WIRED);
                prefs.setScreenRecordingAudioDeviceType(device == null ? -1 : device.getType());
                prefs.setScreenRecordingAudioDeviceName(device == null ? null : String.valueOf(device.getProductName()));
                id = Constants.AUDIO_SOURCE_MIC;
            } else if (!Constants.AUDIO_SOURCE_INTERNAL.equals(id) && !Constants.AUDIO_SOURCE_NONE.equals(id)) return;
            prefs.setScreenRecordingAudioSource(id);
            prefs.setScreenRecordingMuted(false);
            if (!Constants.AUDIO_SOURCE_NONE.equals(id)
                    && requireContext().checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                micPermission.launch(Manifest.permission.RECORD_AUDIO);
            }
            refresh();
        });
        PickerBottomSheetFragment.newInstance(getString(R.string.fadrec_audio_source_title), items, selected, key,
                getString(R.string.fadrec_audio_source_helper)).show(getParentFragmentManager(), key);
    }

    private void showStorageCustomizeSheet() {
        ArrayList<OptionItem> items = new ArrayList<>();
        items.add(new OptionItem(
                "storage_style",
                getString(R.string.home_storage_indicator_option),
                getString(R.string.home_storage_indicator_option_desc),
                null, null, R.drawable.ic_arrow_right, null, null, "donut_large"));
        items.add(new OptionItem(
                "storage_total",
                getString(R.string.home_storage_total_option),
                getString(R.string.home_storage_total_option_desc),
                null, null, null, true,
                prefs.sharedPreferences.getBoolean(Constants.PREF_HOME_STORAGE_SHOW_TOTAL, false),
                "storage"));

        getParentFragmentManager().setFragmentResultListener(
                "screen_storage_customize",
                getViewLifecycleOwner(),
                (key, bundle) -> {
                    String selected = bundle.getString(
                            PickerBottomSheetFragment.BUNDLE_SELECTED_ID,
                            "");
                    if ("storage_style".equals(selected)) {
                        showStorageIndicatorStyleSheet();
                    } else if ("storage_total".equals(selected)) {
                        boolean enabled = bundle.getBoolean(
                                PickerBottomSheetFragment.BUNDLE_SWITCH_STATE,
                                true);
                        prefs.sharedPreferences.edit().putBoolean(Constants.PREF_HOME_STORAGE_SHOW_TOTAL, enabled).apply();
                        metrics.refresh();
                    }
                });

        PickerBottomSheetFragment sheet =
                PickerBottomSheetFragment.newInstanceGradient(
                        getString(R.string.home_storage_customize_title),
                        items,
                        null,
                        "screen_storage_customize",
                        getString(R.string.home_storage_customize_helper),
                        true);
        Bundle args = sheet.getArguments();
        if (args != null) {
            args.putBoolean(PickerBottomSheetFragment.ARG_HIDE_CHECK, true);
        }
        sheet.show(getParentFragmentManager(), "home_storage_customize_sheet");
    }

    private void showStorageIndicatorStyleSheet() {
        ArrayList<OptionItem> items = new ArrayList<>();
        items.add(new OptionItem(
                "ring",
                getString(R.string.home_storage_indicator_ring),
                getString(R.string.home_storage_indicator_ring_desc),
                null, null, null, null, null, "donut_large"));
        items.add(new OptionItem(
                "micro_pill_bar",
                getString(R.string.home_storage_indicator_bar),
                getString(R.string.home_storage_indicator_bar_desc),
                null, null, null, null, null, "view_stream"));
        items.add(new OptionItem(
                "vertical_bar",
                getString(R.string.home_storage_indicator_vertical),
                getString(R.string.home_storage_indicator_vertical_desc),
                null, null, null, null, null, "align_vertical_bottom"));

        String selectedId = prefs.sharedPreferences.getString(Constants.PREF_HOME_STORAGE_INDICATOR_STYLE, "ring");

        getParentFragmentManager().setFragmentResultListener(
                "screen_storage_style",
                getViewLifecycleOwner(),
                (key, bundle) -> {
                    String selected = bundle.getString(
                            PickerBottomSheetFragment.BUNDLE_SELECTED_ID,
                            "ring");
                    prefs.sharedPreferences.edit().putString(Constants.PREF_HOME_STORAGE_INDICATOR_STYLE, selected).apply();
                    metrics.refresh();
                });

        PickerBottomSheetFragment sheet =
                PickerBottomSheetFragment.newInstanceGradient(
                        getString(R.string.home_storage_indicator_option),
                        items,
                        selectedId,
                        "screen_storage_style",
                        getString(R.string.home_storage_indicator_helper),
                        true);
        Bundle args = sheet.getArguments();
        if (args != null) {
            args.putBoolean(PickerBottomSheetFragment.ARG_HIDE_CHECK, true);
        }
        sheet.show(getParentFragmentManager(), "home_storage_indicator_style_sheet");
    }

    private String getDeviceTypeLabel(int type) {
        if (type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET) return getString(R.string.audio_device_type_wired_headset);
        if (type == android.media.AudioDeviceInfo.TYPE_USB_DEVICE) return getString(R.string.audio_device_type_usb);
        if (type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET) return getString(R.string.audio_device_type_usb_headset);
        if (type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO) return getString(R.string.audio_device_type_bt_sco);
        if (type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) return getString(R.string.audio_device_type_bt_a2dp);
        if (type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET) return getString(R.string.audio_device_type_ble_headset);
        return getString(R.string.audio_device_type_external);
    }
    private static final String[] TIME_COLOR_NAMES = {
        "Purple",
        "Blue",
        "Green",
        "Teal",
        "Orange",
        "Red",
        "Dark Grey",
        "App Theme Dark",
        "Amoled Gray",
        "Gold",
        "Pink",
    };
    private static final String[] TIME_COLOR_HEX_VALUES = {
        "#673AB7",
        "#2196F3",
        "#4CAF50",
        "#009688",
        "#FF9800",
        "#F44336",
        "#424242",
        "#302745",
        "#CCCCCC",
        "#FFD700",
        "#F06292",
    };
    private static final String TIME_LEFT_COLOR_RESULT_KEY = "screen_time_color";
    private void showTimeLeftColorSheet() {
        ArrayList<com.fadcam.ui.picker.OptionItem> items = new ArrayList<>();
        String selectedId = prefs.sharedPreferences.getString(Constants.PREF_HOME_TIME_LEFT_COLOR, "#132448");
        for (int i = 0; i < TIME_COLOR_HEX_VALUES.length; i++) {
            items.add(new com.fadcam.ui.picker.OptionItem(
                    TIME_COLOR_HEX_VALUES[i],
                    TIME_COLOR_NAMES[i],
                    getString(R.string.home_time_left_color_choice_desc, TIME_COLOR_HEX_VALUES[i]),
                    Color.parseColor(TIME_COLOR_HEX_VALUES[i]),
                    null, null, null, null, null));
        }

        getParentFragmentManager().setFragmentResultListener(
                TIME_LEFT_COLOR_RESULT_KEY,
                getViewLifecycleOwner(),
                (key, bundle) -> {
                    String selected = bundle.getString(
                            com.fadcam.ui.picker.PickerBottomSheetFragment.BUNDLE_SELECTED_ID,
                            "#F44336");
                    prefs.sharedPreferences.edit().putString(Constants.PREF_HOME_TIME_LEFT_COLOR, selected).apply();
                    metrics.refresh();
                });

        com.fadcam.ui.picker.PickerBottomSheetFragment sheet =
                com.fadcam.ui.picker.PickerBottomSheetFragment.newInstanceGradient(
                        getString(R.string.home_time_left_color_title),
                        items,
                        selectedId,
                        TIME_LEFT_COLOR_RESULT_KEY,
                        getString(R.string.home_time_left_color_helper),
                        true);
        Bundle args = sheet.getArguments();
        if (args != null) {
            args.putBoolean(com.fadcam.ui.picker.PickerBottomSheetFragment.ARG_HIDE_CHECK, true);
        }
        sheet.show(getParentFragmentManager(), "home_time_left_color_sheet");
    }
}
