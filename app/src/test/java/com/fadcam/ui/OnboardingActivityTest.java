package com.fadcam.ui;

import static com.fadcam.ui.OnboardingActivity.Page.PERMISSIONS;
import static com.fadcam.ui.OnboardingActivity.Page.RULES;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.KeyEvent;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.viewpager.widget.ViewPager;

import com.fadcam.R;
import com.fadcam.SharedPreferencesManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 31, application = Application.class)
public class OnboardingActivityTest {
    @Test
    public void directionAndLegacyPositions() {
        Bundle state = new Bundle();
        state.putInt("slidesNumber", 4);
        for (boolean rtl : new boolean[]{false, true}) {
            assertEquals(rtl ? 1 : 0, PERMISSIONS.index(rtl));
            assertEquals(rtl ? 0 : 1, RULES.index(rtl));
            state.putBoolean("onboarding.rtl", rtl);
            for (int logical = 0; logical < 4; logical++) {
                state.putInt("currentItem", rtl ? logical + 1 : logical);
                assertEquals(logical == 3 ? RULES : PERMISSIONS, OnboardingActivity.legacyPage(state));
            }
            state.putInt("currentItem", 99);
            assertEquals(PERMISSIONS, OnboardingActivity.legacyPage(state));
        }
        state.remove("onboarding.rtl");
        state.putInt("currentItem", 3);
        assertEquals(PERMISSIONS, OnboardingActivity.legacyPage(state));
    }

    @Test
    public void unknownStateCannotRestoreOldPagerOrFragments() {
        var previous = Robolectric.buildActivity(OnboardingActivity.class).setup();
        var manager = previous.get().getSupportFragmentManager();
        String tag = "android:switcher:" + com.github.appintro.R.id.view_pager + ":0";
        manager.beginTransaction().add(new Fragment(), tag).commitNow();
        assertNotNull(manager.findFragmentByTag(tag));
        Bundle old = new Bundle();
        previous.pause().stop().saveInstanceState(old).destroy();
        old.remove("onboarding.version");
        old.remove("onboarding.rtl");
        old.putInt("slidesNumber", 4);
        old.putInt("currentItem", 3);
        old.putString("onboarding.page", "RULES");
        OnboardingActivity activity = Robolectric.buildActivity(OnboardingActivity.class).setup(old).get();
        ViewPager pager = activity.findViewById(com.github.appintro.R.id.view_pager);
        assertEquals(2, pager.getAdapter().getCount());
        assertEquals(0, pager.getCurrentItem());
        assertNull(activity.getSupportFragmentManager().findFragmentByTag(tag));
        TextView counter = activity.findViewById(R.id.onboardingPage);
        assertEquals("\u200E01 / 02", counter.getText().toString());
    }

    @Test
    public void cancelAndBackKeepPermissionsAndOnlyRulesCanSubmitOnce() {
        OnboardingActivity activity = Robolectric.buildActivity(OnboardingActivity.class).setup().get();
        ViewPager pager = activity.findViewById(com.github.appintro.R.id.view_pager);
        assertTrue(pager.beginFakeDrag());
        pager.fakeDragBy(-8);
        pager.endFakeDrag();
        assertEquals(0, pager.getCurrentItem());
        pager.setCurrentItem(1, false);
        activity.continueAfterPermissions();
        assertEquals(1, pager.getCurrentItem());
        for (int key : new int[]{KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_A}) {
            activity.onKeyDown(key, new KeyEvent(KeyEvent.ACTION_DOWN, key));
            assertFalse(activity.isFinishing());
        }
        activity.findViewById(R.id.checkbox_row_2).performClick();
        activity.onDonePressed(null);
        assertFalse(activity.isFinishing());
        activity.findViewById(R.id.checkbox_row_2).performClick();
        activity.findViewById(R.id.checkbox_row_1).performClick();
        activity.tryFinishOnboarding();
        assertFalse(activity.isFinishing());
        activity.findViewById(R.id.checkbox_row_2).performClick();
        pager.setCurrentItem(0, false);
        activity.tryFinishOnboarding();
        assertFalse(activity.isFinishing());
        pager.setCurrentItem(1, false);
        activity.onDonePressed(null);
        activity.tryFinishOnboarding();
        assertFalse(SharedPreferencesManager.getInstance(activity).isShowOnboarding());
        assertTrue(activity.isFinishing());
        assertEquals(WhatsNewActivity.class.getName(), shadowOf(activity).getNextStartedActivity().getComponent().getClassName());
        assertNull(shadowOf(activity).getNextStartedActivity());
    }

    @Test
    public void pendingPermissionReturnsToSameStepAfterRecreation() {
        var controller = Robolectric.buildActivity(OnboardingActivity.class).setup();
        OnboardingActivity activity = controller.get();
        assertNull(shadowOf(activity).getLastRequestedPermission());
        activity.findViewById(R.id.permissions_grant_button).performClick();
        var request = shadowOf(activity).getLastRequestedPermission();
        assertArrayEquals(new String[]{CaptureAccess.CAMERA}, request.requestedPermissions);
        controller.recreate();
        activity = controller.get();
        activity.onRequestPermissionsResult(request.requestCode, request.requestedPermissions,
                new int[]{PackageManager.PERMISSION_DENIED});
        var history = activity.getSharedPreferences("onboarding_permissions", Context.MODE_PRIVATE);
        assertTrue(history.getBoolean(CaptureAccess.CAMERA, false));
        assertTrue(history.getBoolean("skipCamera", false));
        assertFalse(history.getBoolean("skipMic", false));
        assertNull(shadowOf(activity).getLastRequestedPermission());
    }

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl")
    public void rtlStartsWithPermissionsAndLocalDigits() {
        OnboardingActivity activity = Robolectric.buildActivity(OnboardingActivity.class).setup().get();
        ViewPager pager = activity.findViewById(com.github.appintro.R.id.view_pager);
        assertEquals(1, pager.getCurrentItem());
        Fragment slide = activity.getSupportFragmentManager().findFragmentByTag(
                "android:switcher:" + pager.getId() + ":" + PERMISSIONS.itemId);
        TextView counter = slide.requireView().findViewById(R.id.onboardingPage);
        assertEquals("\u200E٠١ / ٠٢", counter.getText().toString());
        activity.continueAfterPermissions();
        assertEquals(0, pager.getCurrentItem());
    }

    @Test
    public void recreateKeepsSettledPageAndIndependentAgreements() {
        var controller = Robolectric.buildActivity(OnboardingActivity.class).setup();
        OnboardingActivity activity = controller.get();
        ViewPager pager = activity.findViewById(com.github.appintro.R.id.view_pager);
        pager.setCurrentItem(1, false);
        activity.findViewById(R.id.checkbox_row_2).performClick();
        controller.recreate();
        activity = controller.get();
        pager = activity.findViewById(com.github.appintro.R.id.view_pager);
        assertEquals(1, pager.getCurrentItem());
        assertFalse(activity.findViewById(R.id.btn_human_continue).isEnabled());
        activity.findViewById(R.id.checkbox_row_1).performClick();
        assertTrue(activity.findViewById(R.id.btn_human_continue).isEnabled());
    }

    @Test
    public void cancellingOnboardingClosesEmptyWatchHost() {
        var controller = Robolectric.buildActivity(WatchMainActivity.class).setup();
        WatchMainActivity host = controller.get();
        var pending = shadowOf(host).getNextStartedActivityForResult();
        assertEquals(OnboardingActivity.class.getName(), pending.intent.getComponent().getClassName());
        controller.recreate();
        host = controller.get();
        assertNull(shadowOf(host).getNextStartedActivityForResult());
        host.getActivityResultRegistry().dispatchResult(pending.requestCode, Activity.RESULT_CANCELED, new Intent());
        assertTrue(host.isFinishing());
    }

    @Test
    public void watchCompletionSkipsUpdateScreenAndRetainsPermissionHistory() {
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager())
                .setSystemFeature(PackageManager.FEATURE_WATCH, true);
        OnboardingActivity activity = Robolectric.buildActivity(OnboardingActivity.class).setup().get();
        var history = activity.getSharedPreferences("onboarding_permissions", Context.MODE_PRIVATE);
        history.edit().putBoolean("skipCamera", true).putBoolean("skipMic", true)
                .putBoolean("requested." + CaptureAccess.CAMERA, true)
                .putBoolean(CaptureAccess.CAMERA, true).apply();
        ViewPager pager = activity.findViewById(com.github.appintro.R.id.view_pager);
        pager.setCurrentItem(1, false);
        activity.findViewById(R.id.checkbox_row_1).performClick();
        activity.findViewById(R.id.checkbox_row_2).performClick();
        activity.findViewById(R.id.btn_human_continue).performClick();
        assertTrue(activity.isFinishing());
        assertNull(shadowOf(activity).getNextStartedActivity());
        assertFalse(history.contains("in_progress"));
        assertFalse(history.contains("skipCamera"));
        assertFalse(history.contains("skipMic"));
        assertTrue(history.getBoolean("requested." + CaptureAccess.CAMERA, false));
        assertTrue(history.getBoolean(CaptureAccess.CAMERA, false));
    }
}
