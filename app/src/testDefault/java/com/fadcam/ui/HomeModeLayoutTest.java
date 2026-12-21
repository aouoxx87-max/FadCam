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
        for (int id : new int[]{R.id.header_bar, R.id.btnHamburgerMenu, R.id.ivAppTitle,
                R.id.btnGetPro, R.id.cardClock, R.id.tvClock, R.id.rowCamera,
                R.id.tvCameraTitle, R.id.cardFloatingControls, R.id.cardElapsedHero, R.id.cardStorage,
                R.id.buttonPauseResume, R.id.btnQuickTimer, R.id.quick_actions_row, R.id.buttonMirrorSwitch,
                width < height ? R.id.cardRailTogglePortrait : R.id.cardRailToggleLandscape}) {
            assertNull(camera.findViewById(id));
            assertNotNull(screen.findViewById(id));
        }
        for (int id : new int[]{R.id.tile_af_toggle, R.id.tile_exp, R.id.tile_zoom}) {
            assertNull(camera.findViewById(id));
        }
        for (View home : new View[]{camera, screen}) {
            for (int id : new int[]{R.id.segment_fadcam, R.id.segment_fadrec, R.id.segment_fadmic,
                    R.id.rowEstimateTime, R.id.rowStorageAvailable, R.id.cardStats,
                    R.id.buttonStartStop, R.id.tvVideoCount, R.id.tvEstimateTitle, R.id.tvSpaceTitle,
                    R.id.textureView, R.id.btnFullscreenPreview}) {
                assertNotNull(home.findViewById(id));
            }
            home.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            home.layout(0, 0, width, height);
        }
        assertEquals(0, camera.findViewById(R.id.homeHeaderHost).getHeight());
        assertTrue(screen.findViewById(R.id.homeHeaderHost).getHeight() > 0);
        assertSame(screen.findViewById(R.id.cardStorage).getParent(),
                screen.findViewById(R.id.cardElapsedHero).getParent());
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
}
