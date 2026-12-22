package com.fadcam.ui;

import static com.fadcam.ui.OnboardingActivity.Page.PERMISSIONS;
import static com.fadcam.ui.OnboardingActivity.Page.RULES;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.os.Bundle;
import android.view.KeyEvent;
import android.widget.TextView;

import androidx.viewpager.widget.ViewPager;

import com.fadcam.R;
import com.fadcam.SharedPreferencesManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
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
                assertEquals(logical == 3 ? RULES : PERMISSIONS, OnboardingActivity.restorePage(state));
            }
            state.putInt("currentItem", 99);
            assertEquals(PERMISSIONS, OnboardingActivity.restorePage(state));
        }
        state.remove("onboarding.rtl");
        state.putInt("currentItem", 3);
        assertEquals(PERMISSIONS, OnboardingActivity.restorePage(state));
    }

    @Test
    public void unknownStateCannotRestoreOldPagerOrFragments() {
        Bundle old = new Bundle();
        old.putInt("slidesNumber", 4);
        old.putInt("currentItem", 3);
        old.putString("onboarding.page", "RULES");
        OnboardingActivity activity = Robolectric.buildActivity(OnboardingActivity.class).setup(old).get();
        ViewPager pager = activity.findViewById(com.github.appintro.R.id.view_pager);
        assertEquals(2, pager.getAdapter().getCount());
        assertEquals(0, pager.getCurrentItem());
        assertNull(activity.getSupportFragmentManager().findFragmentByTag("android:switcher:" + pager.getId() + ":0"));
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
}
