package com.fadcam.ui;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentPagerAdapter;
import androidx.viewpager.widget.ViewPager;

import com.fadcam.Constants;
import com.fadcam.R;
import com.fadcam.SharedPreferencesManager;
import com.fadcam.utils.DisplayLocale;
import com.fadcam.utils.RuntimeCompat;
import com.github.appintro.AppIntro;

import java.util.Locale;

public class OnboardingActivity extends AppIntro {
    private static final String VERSION = "onboarding.version";
    private static final String PAGE = "onboarding.page";
    private static final String RTL = "onboarding.rtl";
    private static final int CURRENT_VERSION = 2;

    enum Page {
        PERMISSIONS(10), RULES(20);

        final long itemId;

        Page(long itemId) {
            this.itemId = itemId;
        }

        int index(boolean rtl) {
            return rtl ? PAGES.length - 1 - ordinal() : ordinal();
        }
    }

    private static final Page[] PAGES = Page.values();
    private ViewPager pager;
    private boolean rtl;
    private boolean restoreFramework;
    private Page settledPage;
    private boolean scrolling;
    private boolean submitted;
    private ImageView dockBack;
    private ImageView dockNext;
    private ImageView dockDone;
    private SquircleIndicatorController dockIndicator;

    @Override
    protected void onCreate(@Nullable Bundle state) {
        Page restored = savedPage(state);
        restoreFramework = restored != null;
        settledPage = restoreFramework ? restored : legacyPage(state);
        // FragmentManager can instantiate a removed slide before AppIntro builds its list.
        super.onCreate(restoreFramework ? state : null);
        configureWindow();
        rtl = getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        pager = findViewById(com.github.appintro.R.id.view_pager);
        setupSlides();
        hideNativeBottomChrome();
        setupFloatingDock();
    }

    @Nullable
    private static Page savedPage(@Nullable Bundle state) {
        if (state == null || state.getInt(VERSION) != CURRENT_VERSION
                || state.getInt("slidesNumber") != PAGES.length
                || !(state.get(RTL) instanceof Boolean)) return null;
        String name = state.getString(PAGE);
        for (Page page : PAGES) {
            if (page.name().equals(name)) return page;
        }
        return null;
    }

    static Page legacyPage(@Nullable Bundle state) {
        // Old AppIntro encodes RTL as count - physical index. Unmarked direction is ambiguous.
        if (state != null && !state.containsKey(VERSION) && state.getInt("slidesNumber") == 4
                && state.get(RTL) instanceof Boolean) {
            int last = state.getBoolean(RTL) ? 4 : 3;
            if (state.getInt("currentItem", -1) == last) return Page.RULES;
        }
        return Page.PERMISSIONS;
    }

    @Override
    protected void onRestoreInstanceState(@NonNull Bundle state) {
        if (restoreFramework) super.onRestoreInstanceState(state);
    }

    @Override
    protected void onPostCreate(@Nullable Bundle state) {
        super.onPostCreate(restoreFramework ? state : null);
        pager.setCurrentItem(settledPage.index(rtl), false);
        renderNavigation();
        pager.addOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
            @Override
            public void onPageSelected(int position) {
                if (!scrolling) renderNavigation();
            }

            @Override
            public void onPageScrollStateChanged(int state) {
                scrolling = state != ViewPager.SCROLL_STATE_IDLE;
                if (!scrolling) renderNavigation();
            }
        });
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt(VERSION, CURRENT_VERSION);
        state.putString(PAGE, settledPage.name());
        state.putBoolean(RTL, rtl);
    }

    private void setupSlides() {
        getSupportFragmentManager().registerFragmentLifecycleCallbacks(new SlideLayout(), false);
        for (Page page : PAGES) {
            Fragment restored = findSlide(page);
            addSlide(restored != null ? restored : switch (page) {
                case PERMISSIONS -> new OnboardingPermissionsFragment();
                case RULES -> new OnboardingHumanFragment();
            });
        }

        // Keep AppIntro's RTL insertion order, but give FragmentManager direction-independent
        // tags outside the old 0..3 range. The same fragments retain their result launchers.
        FragmentPagerAdapter slides = (FragmentPagerAdapter) pager.getAdapter();
        pager.setAdapter(new FragmentPagerAdapter(getSupportFragmentManager(),
                FragmentPagerAdapter.BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT) {
            @Override public int getCount() { return PAGES.length; }
            @NonNull @Override public Fragment getItem(int position) { return slides.getItem(position); }
            @Override public long getItemId(int position) { return pageAt(position).itemId; }
        });
        pager.setSaveEnabled(false);
        pager.setFocusable(false);
        pager.setPageTransformer(true, (view, position) -> {
            float distance = Math.abs(position);
            view.setAlpha(Math.max(0f, 1f - distance));
            float scale = Math.max(0.85f, 1f - distance * 0.15f);
            view.setScaleX(scale);
            view.setScaleY(scale);
        });
        setSkipButtonEnabled(false);
        setSwipeLock(false);
        setIndicatorEnabled(false);
        setWizardMode(true);
        setColorTransitionsEnabled(false);
    }

    private Page pageAt(int position) {
        return PAGES[rtl ? PAGES.length - 1 - position : position];
    }

    private Fragment findSlide(Page page) {
        Fragment slide = getSupportFragmentManager().findFragmentByTag(
                "android:switcher:" + pager.getId() + ":" + page.itemId);
        if (page == Page.PERMISSIONS) return slide instanceof OnboardingPermissionsFragment ? slide : null;
        return slide instanceof OnboardingHumanFragment ? slide : null;
    }

    private final class SlideLayout extends FragmentManager.FragmentLifecycleCallbacks {
        @Override
        public void onFragmentViewCreated(@NonNull FragmentManager fm, @NonNull Fragment fragment,
                                          @NonNull View view, @Nullable Bundle state) {
            Page page = fragment instanceof OnboardingPermissionsFragment ? Page.PERMISSIONS : Page.RULES;
            TextView counter = view.findViewById(R.id.onboardingPage);
            String number = String.format(Locale.US, "%02d / %02d", page.ordinal() + 1, PAGES.length);
            counter.setText("\u200E" + DisplayLocale.digits(number, OnboardingActivity.this));

            View content = view.findViewById(R.id.onboarding_content);
            int top = content.getPaddingTop();
            int left = content.getPaddingLeft();
            int right = content.getPaddingRight();
            ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
                androidx.core.graphics.Insets bars = insets.getInsets(
                        WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
                v.setPadding(left + bars.left, top + bars.top, right + bars.right, v.getPaddingBottom());
                return insets;
            });
            ViewCompat.requestApplyInsets(content);
        }

        @Override
        public void onFragmentResumed(@NonNull FragmentManager fm, @NonNull Fragment fragment) {
            if (isTelevision() && fragment instanceof OnboardingHumanFragment) {
                fragment.requireView().findViewById(R.id.checkbox_row_1).requestFocus();
            }
        }
    }

    private void renderNavigation() {
        settledPage = pageAt(pager.getCurrentItem());
        boolean first = settledPage == Page.PERMISSIONS;
        dockIndicator.selectPosition(settledPage.ordinal());
        setDockArrowEnabled(dockBack, !first);
        setDockArrowEnabled(dockNext, first);
        dockNext.setVisibility(first ? View.VISIBLE : View.INVISIBLE);
        dockDone.setVisibility(first ? View.INVISIBLE : View.VISIBLE);
        if (first && isTelevision()) dockNext.requestFocus();
    }

    void continueAfterPermissions() {
        if (!scrolling && settledPage == Page.PERMISSIONS) {
            pager.setCurrentItem(Page.RULES.index(rtl), true);
        }
    }

    @Override
    protected void onDonePressed(Fragment currentFragment) {
        tryFinishOnboarding();
    }

    void tryFinishOnboarding() {
        if (submitted || scrolling || settledPage != Page.RULES
                || pageAt(pager.getCurrentItem()) != Page.RULES) return;
        OnboardingHumanFragment rules = (OnboardingHumanFragment) findSlide(Page.RULES);
        if (rules == null || !rules.hasAgreed()) return;
        submitted = true;
        getSharedPreferences("onboarding_permissions", MODE_PRIVATE).edit()
                .remove("in_progress").remove("skipCamera").remove("skipMic").apply();
        SharedPreferencesManager prefs = SharedPreferencesManager.getInstance(this);
        prefs.sharedPreferences.edit().putBoolean(Constants.COMPLETED_ONBOARDING_KEY, true).commit();
        prefs.setShowOnboarding(false);
        if (!RuntimeCompat.isWatchDevice(this)) {
            startActivity(new Intent(this, WhatsNewActivity.class));
        }
        finish();
    }

    private void configureWindow() {
        // Edge to edge, but keep every control inside the status bar, camera cutout and
        // navigation bar. AppIntro puts its arrows at the window edges, so the whole
        // content root gets the inset padding once.
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
        getWindow().setNavigationBarColor(getColor(R.color.light_navigation));
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            getWindow().setNavigationBarDividerColor(android.graphics.Color.TRANSPARENT);
        }
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            // Without this the system paints a contrast scrim over the transparent nav bar.
            getWindow().setNavigationBarContrastEnforced(false);
            getWindow().setStatusBarContrastEnforced(false);
        }
        androidx.core.view.WindowInsetsControllerCompat barsController =
                androidx.core.view.WindowCompat.getInsetsController(
                        getWindow(), getWindow().getDecorView());
        barsController.setAppearanceLightNavigationBars(true);
        barsController.setAppearanceLightStatusBars(true);
        // Full-screen briefing: bars stay hidden and only peek back as transient overlays
        // when the user swipes from an edge. This also removes the OEM's white nav scrim.
        hideSystemBars();
        View windowContent = findViewById(android.R.id.content);
        windowContent.setBackgroundColor(getColor(R.color.light_background));
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(windowContent, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars()
                            | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            // The dossier grid stays full-bleed behind the status bar and cutout. Only the
            // bottom controls need window padding; each slide pads its own header.
            v.setPadding(0, 0, 0, bars.bottom);
            return insets;
        });
    }

    private void hideSystemBars() {
        getWindow().setNavigationBarColor(getColor(R.color.light_navigation));
        androidx.core.view.WindowInsetsControllerCompat controller =
                androidx.core.view.WindowCompat.getInsetsController(
                        getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightNavigationBars(true);
        controller.setAppearanceLightStatusBars(true);
        controller.setSystemBarsBehavior(
                androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars());
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemBars();
            hideNativeBottomChrome();
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** TV/D-pad focus feedback: a quiet scale around the dock control. */
    private void attachDockFocus(View view, float focusedScale) {
        view.setOnFocusChangeListener((v, hasFocus) -> {
            v.animate().cancel();
            v.animate().scaleX(hasFocus ? focusedScale : 1f)
                    .scaleY(hasFocus ? focusedScale : 1f)
                    .setDuration(140L)
                    .setInterpolator(expoOut())
                    .start();
        });
    }

    /** Disabled arrows stay in the dock as quiet anchors instead of leaving a hole. */
    private void setDockArrowEnabled(ImageView image, boolean enabled) {
        image.setEnabled(enabled);
        image.setClickable(enabled);
        image.setFocusable(enabled);
        image.setAlpha(enabled ? 1f : 0.55f);
        image.setColorFilter(ContextCompat.getColor(this,
                enabled ? R.color.pro_gold : R.color.dossier_muted));
    }

    private void setupFloatingDock() {
        FrameLayout content = findViewById(android.R.id.content);
        final int dockH = getResources().getDimensionPixelSize(R.dimen.onboarding_dock_height);
        final int arrow = getResources().getDimensionPixelSize(R.dimen.onboarding_dock_arrow);
        final int pad = getResources().getDimensionPixelSize(R.dimen.onboarding_dock_padding);
        final int dockBottom = getResources().getDimensionPixelSize(
                R.dimen.onboarding_dock_bottom_margin);
        final int dotSize = getResources().getDimensionPixelSize(R.dimen.onboarding_dock_dot);
        final int dotMargin = getResources().getDimensionPixelSize(
                R.dimen.onboarding_dock_dot_margin);

        // Bottom fade: a separate full-width layer behind the dock so cards dissolve
        // into the navigation area. Added before the dock, so it can never cover it.
        final int fadeHeight = getResources().getDimensionPixelSize(
                R.dimen.onboarding_bottom_fade_height);
        final View bottomFade = new View(this);
        bottomFade.setBackgroundResource(R.drawable.bg_onboarding_bottom_fade);
        bottomFade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        bottomFade.setClickable(false);
        bottomFade.setFocusable(false);
        FrameLayout.LayoutParams fadeLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, fadeHeight, Gravity.BOTTOM);
        content.addView(bottomFade, fadeLp);
        ViewCompat.setOnApplyWindowInsetsListener(bottomFade, (v, insets) -> {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
            lp.height = fadeHeight + insets.getInsets(
                    WindowInsetsCompat.Type.systemBars()).bottom;
            v.setLayoutParams(lp);
            return insets;
        });
        ViewCompat.requestApplyInsets(bottomFade);

        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setBackgroundResource(R.drawable.bg_onboarding_dock);
        dock.setElevation(dp(10));
        dock.setPadding(pad, 0, pad, 0);

        ImageView back = new ImageView(this);
        back.setLayoutParams(new LinearLayout.LayoutParams(arrow, arrow));
        back.setFocusable(true);
        back.setFocusableInTouchMode(false);
        attachDockFocus(back, 1.14f);
        back.setScaleType(ImageView.ScaleType.CENTER);
        back.setImageResource(rtl
                ? R.drawable.ic_onboarding_chevron
                : R.drawable.ic_onboarding_chevron_left);
        back.setContentDescription(getString(R.string.onboarding_back));
        int ripple = selectableBorderless();
        if (ripple != 0) back.setBackgroundResource(ripple);
        back.setOnClickListener(v -> {
            if (!scrolling) pager.setCurrentItem(Page.PERMISSIONS.index(rtl), true);
        });

        dockIndicator = new SquircleIndicatorController();
        dockIndicator.setSelectedIndicatorColor(ContextCompat.getColor(this, R.color.light_selected_text));
        dockIndicator.setUnselectedIndicatorColor(ContextCompat.getColor(this, R.color.gray500));
        dockIndicator.setDotSize(dotSize);
        dockIndicator.setDotMargin(dotMargin);
        View dots = dockIndicator.newInstance(this);
        dockIndicator.initialize(PAGES.length);
        dots.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams dotsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dotsLp.setMargins(dp(5), 0, dp(5), 0);
        dots.setLayoutParams(dotsLp);

        ImageView next = new ImageView(this);
        next.setFocusable(true);
        next.setFocusableInTouchMode(false);
        attachDockFocus(next, 1.14f);
        next.setScaleType(ImageView.ScaleType.CENTER);
        next.setImageResource(rtl
                ? R.drawable.ic_onboarding_chevron_left
                : R.drawable.ic_onboarding_chevron);
        next.setContentDescription(getString(R.string.onboarding_next));
        if (ripple != 0) next.setBackgroundResource(ripple);
        next.setOnClickListener(v -> continueAfterPermissions());

        ImageView done = new ImageView(this);
        done.setScaleType(ImageView.ScaleType.CENTER);
        done.setImageResource(R.drawable.ic_check);
        done.setColorFilter(ContextCompat.getColor(this, R.color.pro_gold));
        done.setContentDescription(getString(R.string.onboarding_done));
        done.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        done.setVisibility(View.INVISIBLE);

        FrameLayout slot = new FrameLayout(this);
        slot.setLayoutParams(new LinearLayout.LayoutParams(arrow, arrow));
        next.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER));
        done.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER));
        slot.addView(next);
        slot.addView(done);

        dock.addView(back);
        dock.addView(dots);
        dock.addView(slot);

        FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dockH,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        dockLp.bottomMargin = dockBottom;
        content.addView(dock, dockLp);
        dockBack = back;
        dockNext = next;
        dockDone = done;

        ViewCompat.setOnApplyWindowInsetsListener(dock, (v, insets) -> {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
            androidx.core.graphics.Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars()
                            | WindowInsetsCompat.Type.displayCutout());
            lp.bottomMargin = dockBottom + bars.bottom;
            v.setLayoutParams(lp);
            v.setTranslationX((bars.left - bars.right) / 2f);
            return insets;
        });
        ViewCompat.requestApplyInsets(dock);
    }

    private boolean isTelevision() {
        PackageManager pm = getPackageManager();
        return pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
                || pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION);
    }

    private int selectableBorderless() {
        TypedValue value = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, value, true);
        return value.resourceId;
    }

    private void hideNativeBottomChrome() {
        // AppIntro may re-show its own arrows on SlidePolicy pages, so merely setting
        // GONE is not enough: detach the arrows and native indicator from the hierarchy.
        // The bottom/separator views stay attached (hidden) because the pager anchors to them.
        int[] removable = {com.github.appintro.R.id.back, com.github.appintro.R.id.next,
                com.github.appintro.R.id.done, com.github.appintro.R.id.indicator_container};
        for (int id : removable) {
            View view = findViewById(id);
            if (view == null) continue;
            view.setVisibility(View.GONE);
            if (view.getParent() instanceof ViewGroup) {
                ((ViewGroup) view.getParent()).removeView(view);
            }
        }
        int[] hidden = {com.github.appintro.R.id.bottom,
                com.github.appintro.R.id.bottom_separator};
        for (int id : hidden) {
            View view = findViewById(id);
            if (view != null) view.setVisibility(View.GONE);
        }
    }

    private android.view.animation.Interpolator expoOut() {
        return new PathInterpolator(0.16f, 1f, 0.3f, 1f);
    }

}
