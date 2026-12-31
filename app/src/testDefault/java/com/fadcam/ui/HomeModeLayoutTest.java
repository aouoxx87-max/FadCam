package com.fadcam.ui;

import static org.junit.Assert.*;

import android.app.Application;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.fadcam.R;
import com.fadcam.fadrec.ui.FadRecHomeFragment;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 31)
@LooperMode(LooperMode.Mode.PAUSED)
public class HomeModeLayoutTest {
    @Test @Config(qualifiers = "w360dp-h780dp-port-mdpi")
    public void portraitRailBelongsToItsMode() { checkHomes(360, 780); }

    @Test @Config(qualifiers = "w780dp-h360dp-land-mdpi")
    public void landscapeRailBelongsToItsMode() { checkHomes(780, 360); }

    @Test @Config(qualifiers = "w320dp-h480dp-port-mdpi")
    public void smallScreenWithLargeText() {
        RuntimeEnvironment.setFontScale(1.5f);
        checkHomes(320, 480);
    }

    @Test @Config(qualifiers = "w520dp-h280dp-land-mdpi")
    public void shortLandscapeWithLargeText() {
        RuntimeEnvironment.setFontScale(1.5f);
        checkHomes(520, 280);
    }

    private void checkHomes(int width, int height) {
        LayoutInflater inflater = LayoutInflater.from(new ContextThemeWrapper(
                RuntimeEnvironment.getApplication(), R.style.Base_Theme_FadCam));
        View camera = new HomeFragment().onCreateView(inflater, null, null);
        View screen = new FadRecHomeFragment().onCreateView(inflater, null, null);
        for (int id : new int[]{R.id.rowEstimateTime, R.id.rowStorageAvailable, R.id.cardStats,
                R.id.buttonStartStop, R.id.tvVideoCount, R.id.tvEstimateTitle, R.id.tvSpaceTitle,
                R.id.btnFullscreenPreview}) {
            assertNotNull(camera.findViewById(id));
            assertNull(screen.findViewById(id));
        }
        for (int id : new int[]{R.id.screenMetrics, R.id.qualityRow, R.id.remainingRow,
                R.id.capacityRow, R.id.screenMenu, R.id.screenMic, R.id.screenPrimary,
                R.id.screenDuration, R.id.screenStop, R.id.screenFold}) {
            assertNull(camera.findViewById(id));
            assertNotNull(screen.findViewById(id));
        }
        for (View home : new View[]{camera, screen}) {
            for (int id : new int[]{R.id.segment_fadcam, R.id.segment_fadrec, R.id.textureView}) {
                assertNotNull(home.findViewById(id));
            }
            assertEquals(2, ((ViewGroup)home.findViewById(R.id.mode_switcher_segments)).getChildCount());
            home.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            home.layout(0, 0, width, height);
        }
        assertEquals(0, camera.findViewById(R.id.homeHeaderHost).getHeight());
        assertNull(screen.findViewById(R.id.header_bar));
        assertEquals(View.GONE, screen.findViewById(R.id.screenStop).getVisibility());
        assertTrue(screen.findViewById(R.id.cardPreview).getHeight() >= 80);
        assertEquals(3, ((ViewGroup)screen.findViewById(R.id.screenControls)).getChildCount());
        assertEquals(R.id.screenPrimary, screen.findViewById(R.id.screenStop).getNextFocusDownId());
        for (int id : new int[]{R.id.cameraDuration, R.id.cameraStop, R.id.cameraFold}) {
            assertNotNull(camera.findViewById(id));
            assertNull(screen.findViewById(id));
        }
        assertEquals(View.GONE, camera.findViewById(R.id.cameraDuration).getVisibility());
        assertEquals(View.GONE, camera.findViewById(R.id.cameraStop).getVisibility());
        ViewGroup actions = camera.findViewById(R.id.layoutControls);
        int[] order = {R.id.buttonTorchSwitch, R.id.btnQuickMuteAudio, R.id.buttonStartStop,
                R.id.btnFullscreenPreview, R.id.btnCaptureShotPreview, R.id.buttonCamSwitch};
        assertEquals(order.length, actions.getChildCount());
        for (int i = 0; i < order.length; i++) {
            View action = actions.getChildAt(i);
            assertEquals(order[i], action.getId());
            assertEquals(View.VISIBLE, action.getVisibility());
            assertTrue(action.getWidth() >= 48);
            assertTrue(action.getHeight() >= 48);
        }
        View preview = camera.findViewById(R.id.cardPreview);
        assertTrue(preview.getHeight() >= 80);
        assertTrue(preview.getBottom() <= actions.getTop());
        assertTrue(camera.findViewById(R.id.layoutCards).getBottom() <= preview.getTop());
        TextView duration = camera.findViewById(R.id.cameraDuration);
        duration.setText("00:01:24");
        duration.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.camera_record_dot, 0, 0, 0);
        duration.setVisibility(View.VISIBLE);
        View stop = camera.findViewById(R.id.cameraStop);
        stop.setVisibility(View.VISIBLE);
        camera.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        camera.layout(0, 0, width, height);
        assertFalse(duration.isClickable());
        assertTrue(stop.isClickable());
        assertTrue(duration.getRight() < stop.getLeft());
        assertEquals(R.id.buttonStartStop, stop.getNextFocusDownId());
    }

    @Test public void attachedHomeRestoresFoldWithoutHidingModeOrControls() {
        Application app = RuntimeEnvironment.getApplication();
        org.robolectric.Shadows.shadowOf(app).grantPermissions(
                app.getPackageName() + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
        var controller = org.robolectric.Robolectric.buildActivity(androidx.fragment.app.FragmentActivity.class);
        controller.get().setTheme(R.style.Base_Theme_FadCam);
        var manager = controller.setup().get().getSupportFragmentManager();
        var screen = new FadRecHomeFragment();
        manager.beginTransaction().add(android.R.id.content, screen).commitNow();
        View root = screen.requireView();
        assertTrue(root.findViewById(R.id.fadcast_nearby).isShown());
        assertTrue(root.findViewById(R.id.screenMic).isEnabled());
        assertTrue(root.findViewById(R.id.screenMenu).isEnabled());
        root.findViewById(R.id.screenFold).performClick();
        assertEquals(View.GONE, root.findViewById(R.id.screenMetrics).getVisibility());
        manager.beginTransaction().detach(screen).commitNow();
        manager.beginTransaction().attach(screen).commitNow();
        root = screen.requireView();
        assertEquals(View.GONE, root.findViewById(R.id.screenMetrics).getVisibility());
        assertEquals(View.VISIBLE, root.findViewById(R.id.mode_switcher).getVisibility());
        assertEquals(R.id.screenFold, root.findViewById(R.id.segment_fadrec).getNextFocusDownId());
        assertTrue(root.findViewById(R.id.screenPrimary).isEnabled());
        root.findViewById(R.id.screenFold).performClick();
        controller.pause().stop().destroy();
    }

    @Test public void oddWidthRtlDragCancelAndRelease() {
        View root = LayoutInflater.from(new ContextThemeWrapper(RuntimeEnvironment.getApplication(),
                R.style.Base_Theme_FadCam)).inflate(R.layout.mode_switcher_segmented, null);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        var selected = new java.util.ArrayList<String>();
        var switcher = new com.fadcam.ui.components.ModeSwitcherComponent(root, selected::add);
        switcher.setActiveMode(com.fadcam.Constants.MODE_FADCAM);
        root.measure(View.MeasureSpec.makeMeasureSpec(361, View.MeasureSpec.EXACTLY), 0);
        root.layout(0, 0, 361, root.getMeasuredHeight());
        View camera = root.findViewById(R.id.segment_fadcam);
        View screen = root.findViewById(R.id.segment_fadrec);
        assertTrue(Math.abs(camera.getWidth() - screen.getWidth()) <= 1);
        float distance = screen.getLeft() - camera.getLeft();
        for (int end : new int[]{android.view.MotionEvent.ACTION_CANCEL, android.view.MotionEvent.ACTION_UP}) {
            camera.dispatchTouchEvent(android.view.MotionEvent.obtain(0, 1, 0, 50, 8, 0));
            camera.dispatchTouchEvent(android.view.MotionEvent.obtain(0, 2, 2, 50 + distance, 8, 0));
            camera.dispatchTouchEvent(android.view.MotionEvent.obtain(0, 3, end, 50 + distance, 8, 0));
            if (end == android.view.MotionEvent.ACTION_CANCEL) assertTrue(selected.isEmpty());
        }
        assertEquals(java.util.List.of(com.fadcam.Constants.MODE_FADREC), selected);
    }
}
