package com.fadcam.ui;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.fadcam.R;
import com.fadcam.SharedPreferencesManager;
import com.github.appintro.SlidePolicy;

public class OnboardingPermissionsFragment extends Fragment implements SlidePolicy {
    private SharedPreferences history;
    private String pending;
    private boolean skipCamera;
    private boolean skipMic;

    private final ActivityResultLauncher<String> request = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (pending == null) return;
                history.edit().putBoolean(pending, !granted).apply();
                skip(pending);
                pending = null;
                render();
            });

    private final ActivityResultLauncher<Intent> directory = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                CaptureAccess.chooseDirectory(requireContext(), result);
                render();
            });

    public OnboardingPermissionsFragment() {
        super(R.layout.onboarding_permissions_slide);
    }

    @Override
    public void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        history = requireContext().getSharedPreferences("onboarding_permissions", Context.MODE_PRIVATE);
        skipCamera = history.getBoolean("skipCamera", false);
        skipMic = history.getBoolean("skipMic", false);
        if (state != null) {
            pending = state.getString("pending");
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("pending", pending);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        view.findViewById(R.id.permission_continue).setOnClickListener(v ->
                ((OnboardingActivity) requireActivity()).continueAfterPermissions());
        view.findViewById(R.id.permission_directory).setOnClickListener(v -> directory.launch(CaptureAccess.picker()));
        view.findViewById(R.id.permission_internal).setOnClickListener(v -> {
            SharedPreferencesManager.getInstance(requireContext()).setStorageMode(SharedPreferencesManager.STORAGE_MODE_INTERNAL);
            render();
        });
        refreshLanguage();
    }

    private void skip(String step) {
        if (CaptureAccess.CAMERA.equals(step)) skipCamera = true;
        else skipMic = true;
        history.edit().putBoolean("skipCamera", skipCamera).putBoolean("skipMic", skipMic).apply();
    }

    private void start(String step) {
        if (step == null) {
            skipCamera = skipMic = false;
            history.edit().remove("skipCamera").remove("skipMic").apply();
            render();
        } else if (needsSettings(step)) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + requireContext().getPackageName())));
        } else {
            pending = step;
            history.edit().putBoolean("requested." + step, true).apply();
            request.launch(step);
        }
    }

    private void render() {
        View view = getView();
        if (view == null) return;
        boolean camera = CaptureAccess.granted(requireContext(), CaptureAccess.CAMERA);
        boolean audio = CaptureAccess.granted(requireContext(), CaptureAccess.AUDIO);
        boolean storage = CaptureAccess.canSave(requireContext());
        boolean custom = SharedPreferencesManager.STORAGE_MODE_CUSTOM.equals(
                SharedPreferencesManager.getInstance(requireContext()).getStorageMode());
        String step = CaptureAccess.next(camera, audio, skipCamera, skipMic);
        status(R.id.permission_status_camera, camera, camera ? R.string.onboarding_permission_granted : R.string.access_no_camera);
        status(R.id.permission_status_microphone, audio, audio ? R.string.onboarding_permission_granted : R.string.access_silent);
        status(R.id.permission_status_storage, storage, !storage ? R.string.access_unavailable
                : custom ? R.string.storage_value_selected_folder : R.string.access_private);
        view.findViewById(R.id.permission_directory).setVisibility(storage ? View.GONE : View.VISIBLE);
        view.findViewById(R.id.permission_internal).setVisibility(custom && !storage ? View.VISIBLE : View.GONE);
        TextView grant = view.findViewById(R.id.permissions_grant_button);
        grant.setVisibility(camera && audio ? View.GONE : View.VISIBLE);
        grant.setText(actionLabel(step));
        grant.setOnClickListener(v -> start(step));
        TextView skip = view.findViewById(R.id.permission_skip);
        skip.setVisibility(step == null ? View.GONE : View.VISIBLE);
        skip.setText(CaptureAccess.CAMERA.equals(step) ? R.string.access_skip_camera : R.string.access_skip_audio);
        skip.setOnClickListener(v -> {
            skip(step);
            render();
        });
        ((TextView) view.findViewById(R.id.permission_continue)).setText(
                step == null ? R.string.access_continue : R.string.access_later);
        ((OnboardingActivity) requireActivity()).onPermissionsStateChanged();
    }

    private boolean needsSettings(String step) {
        return history.getBoolean("requested." + step, false) && history.getBoolean(step, false)
                && !shouldShowRequestPermissionRationale(step);
    }

    private int actionLabel(String step) {
        if (step == null) return R.string.access_retry;
        if (needsSettings(step)) {
            return R.string.access_settings;
        }
        return CaptureAccess.CAMERA.equals(step) ? R.string.access_camera : R.string.access_audio;
    }

    private void status(int id, boolean available, int label) {
        TextView status = requireView().findViewById(id);
        status.setText(label);
        status.setTextColor(requireContext().getColor(available ? R.color.onboarding_success : R.color.light_muted));
    }

    public void onSlideShown() {
        history.edit().putBoolean("in_progress", true).apply();
        render();
    }

    @Override
    public void onResume() {
        super.onResume();
        render();
    }

    @Override public boolean isPolicyRespected() { return true; }
    @Override public void onUserIllegallyRequestedNextPage() {}

    public void refreshLanguage() {
        if (getView() == null) return;
        ((TextView) requireView().findViewById(R.id.permissionsTitle)).setText(R.string.access_title);
        ((TextView) requireView().findViewById(R.id.permissionsDescription)).setText(R.string.access_description);
        ((TextView) requireView().findViewById(R.id.permission_camera_label)).setText(R.string.onboarding_camera);
        ((TextView) requireView().findViewById(R.id.permission_microphone_label)).setText(R.string.onboarding_microphone);
        ((TextView) requireView().findViewById(R.id.permission_storage_label)).setText(R.string.onboarding_storage);
        render();
    }
}
