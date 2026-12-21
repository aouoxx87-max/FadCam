package com.fadcam.ui;

import static org.junit.Assert.*;

import android.app.Application;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;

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

    private void checkHomes(int width, int height) {
        LayoutInflater inflater = LayoutInflater.from(new ContextThemeWrapper(
                RuntimeEnvironment.getApplication(), R.style.Base_Theme_FadCam));
        View camera = new HomeFragment().onCreateView(inflater, null, null);
        View screen = new FadRecHomeFragment().onCreateView(inflater, null, null);
        for (int id : new int[]{R.id.header_bar, R.id.btnHamburgerMenu, R.id.ivAppTitle,
                R.id.btnGetPro, R.id.cardClock, R.id.tvClock, R.id.rowCamera,
                R.id.tvCameraTitle, R.id.cardFloatingControls}) {
            assertNull(camera.findViewById(id));
            assertNotNull(screen.findViewById(id));
        }
        for (int id : new int[]{R.id.tile_af_toggle, R.id.tile_exp, R.id.tile_zoom}) {
            assertNull(camera.findViewById(id));
        }
        for (View home : new View[]{camera, screen}) {
            for (int id : new int[]{R.id.segment_fadcam, R.id.segment_fadrec, R.id.segment_fadmic,
                    R.id.rowEstimateTime, R.id.rowStorageAvailable, R.id.cardStats,
                    R.id.cardElapsedHero, R.id.buttonStartStop, R.id.buttonPauseResume,
                    R.id.textureView, R.id.btnFullscreenPreview,
                    width < height ? R.id.cardRailTogglePortrait : R.id.cardRailToggleLandscape}) {
                assertNotNull(home.findViewById(id));
            }
            home.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            home.layout(0, 0, width, height);
        }
        assertEquals(0, camera.findViewById(R.id.homeHeaderHost).getHeight());
        assertTrue(screen.findViewById(R.id.homeHeaderHost).getHeight() > 0);
        assertTrue(camera.findViewById(R.id.cardPreview).getHeight()
                > screen.findViewById(R.id.cardPreview).getHeight());
    }
}
