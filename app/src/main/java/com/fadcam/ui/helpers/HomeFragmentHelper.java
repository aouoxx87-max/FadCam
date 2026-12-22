package com.fadcam.ui.helpers;

import android.view.View;
import androidx.fragment.app.Fragment;

import com.fadcam.FeatureRegistry;
import com.fadcam.MainActivity;
import com.fadcam.R;
import com.fadcam.SharedPreferencesManager;
import com.fadcam.ui.components.ModeSwitcherComponent;

public final class HomeFragmentHelper {
    private final Fragment fragment;
    private final SharedPreferencesManager preferences;
    private ModeSwitcherComponent switcher;

    public HomeFragmentHelper(Fragment fragment) {
        this.fragment = fragment;
        preferences = SharedPreferencesManager.getInstance(fragment.requireContext());
    }

    public void initializeComponents(View view) {
        if (!FeatureRegistry.features().hasScreenRecording()) {
            view.findViewById(R.id.mode_switcher).setVisibility(View.GONE);
            return;
        }
        switcher = new ModeSwitcherComponent(view, this::select);
        syncModeSwitcherToCurrentPreference();
    }

    private void select(String mode) {
        if (!(fragment.getActivity() instanceof MainActivity activity) || !fragment.isVisible()
                || fragment.isStateSaved() || mode.equals(preferences.getCurrentRecordingMode())) return;
        preferences.setCurrentRecordingMode(mode);
        activity.forceRecreateFragment(0, fragment.getView());
    }

    public ModeSwitcherComponent getModeSwitcherComponent() {
        return switcher;
    }

    public void syncModeSwitcherToCurrentPreference() {
        if (switcher != null) switcher.setActiveMode(preferences.getCurrentRecordingMode());
    }

    public void onDestroy() {
        if (switcher != null) switcher.setActiveMode(switcher.getCurrentMode());
        switcher = null;
    }
}
