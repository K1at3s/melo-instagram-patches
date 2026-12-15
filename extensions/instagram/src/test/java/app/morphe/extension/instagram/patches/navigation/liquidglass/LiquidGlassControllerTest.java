package app.morphe.extension.instagram.patches.navigation.liquidglass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import app.morphe.extension.crimera.sharedPreference.SharedPref;
import app.morphe.extension.instagram.settings.Settings;
import app.morphe.extension.instagram.settings.SettingsStatus;
import app.morphe.extension.instagram.utils.Pref;
import app.morphe.extension.shared.Utils;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {35}, manifest = Config.NONE)
public class LiquidGlassControllerTest {
    private boolean previousGlassStatus;

    @Before
    public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        previousGlassStatus = SettingsStatus.glassNavigationBar;
        SettingsStatus.glassNavigationBar = true;
        NavbarStyle.invalidateCache();
    }

    @After
    public void tearDown() {
        SharedPref.setStringPref(Settings.GLASS_PILL_HEIGHT.key, Settings.GLASS_PILL_HEIGHT.defaultValue);
        SharedPref.setStringPref(Settings.GLASS_OPACITY.key, Settings.GLASS_OPACITY.defaultValue);
        SharedPref.setBooleanPref(Settings.GLASS_TILT_LIGHT.key, Settings.GLASS_TILT_LIGHT.defaultValue);
        SharedPref.setStringPref(Settings.REEL_SEEK_BAR_OFFSET_DP.key, Settings.REEL_SEEK_BAR_OFFSET_DP.defaultValue);
        SharedPref.setStringPref(Settings.REEL_SEEK_BAR_TOUCH_HEIGHT.key, Settings.REEL_SEEK_BAR_TOUCH_HEIGHT.defaultValue);
        SharedPref.setBooleanPref(Settings.GLASS_BOTTOM_BLUR.key, Settings.GLASS_BOTTOM_BLUR.defaultValue);
        SharedPref.setBooleanPref(Settings.GLASS_NAVIGATION_BAR.key, Settings.GLASS_NAVIGATION_BAR.defaultValue);
        SettingsStatus.glassNavigationBar = previousGlassStatus;
        NavbarStyle.invalidateCache();
    }

    @Test
    public void defaultStyleMatchesFloatingClearPreferences() {
        NavbarStyle style = NavbarStyle.get();
        assertEquals(60, style.heightDp);
        assertEquals(22, style.sideMarginDp);
        assertEquals(0.55f, style.opacity, 0.001f);
        assertFalse(style.tiltLight);
        assertFalse(SharedPref.getBooleanPref(Settings.GLASS_REELS_FULL_SCREEN));
    }

    @Test
    public void pillClearsBottomSystemNavigationInsetsWhenParentSpansEdgeToEdge() {
        ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).create().start().resume();
        Activity activity = controller.get();
        activity.getResources().getDisplayMetrics().density = 2f;

        FrameLayout root = new FrameLayout(activity);
        WindowInsets insets = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), android.graphics.Insets.of(0, 0, 0, 100))
                .build();

        LinearLayout bar = new LinearLayout(activity) {
            @Override
            public WindowInsets getRootWindowInsets() {
                return insets;
            }
        };
        bar.setOrientation(LinearLayout.HORIZONTAL);
        View tab = new View(activity);
        tab.setSelected(true);
        bar.addView(tab, new LinearLayout.LayoutParams(120, 96));
        bar.setPadding(0, 0, 0, 0);

        root.addView(bar, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, 96, Gravity.BOTTOM));
        activity.setContentView(root);
        controller.visible();

        View decor = activity.getWindow().getDecorView();
        decor.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 400, 1000);

        LiquidGlassController glassController = new LiquidGlassController(bar, null, true);
        glassController.install();

        decor.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 400, 1000);
        glassController.onPreDraw();

        decor.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 400, 1000);

        // 60dp pill (120px) + 18dp gap (36px) + 100px system nav inset = 256px total height.
        assertEquals(256, bar.getHeight());
        assertTrue("Expected bar paddingBottom (" + bar.getPaddingBottom() + ") to clear 100px nav inset + gap",
                bar.getPaddingBottom() >= 136);
        bar.removeCallbacks(null);
        controller.destroy();
    }

    @Test
    public void seekbarPlacementSettingsClampAndApplyDefaults() {
        boolean prev = SettingsStatus.reelSeekBar;
        try {
            SettingsStatus.reelSeekBar = true;
            SharedPref.setBooleanPref(Settings.REEL_SEEK_BAR.key, true);
            assertEquals(0, Pref.reelSeekBarOffsetDp());
            assertEquals(0, Pref.reelSeekBarTouchHeightDp());

            SharedPref.setStringPref(Settings.REEL_SEEK_BAR_OFFSET_DP.key, "4");
            SharedPref.setStringPref(Settings.REEL_SEEK_BAR_TOUCH_HEIGHT.key, "72");
            assertEquals(4, Pref.reelSeekBarOffsetDp());
            assertEquals(72, Pref.reelSeekBarTouchHeightDp());

            SharedPref.setStringPref(Settings.REEL_SEEK_BAR_OFFSET_DP.key, "-8");
            assertEquals(0, Pref.reelSeekBarOffsetDp());

            SharedPref.setStringPref(Settings.REEL_SEEK_BAR_OFFSET_DP.key, "16");
            assertEquals(8, Pref.reelSeekBarOffsetDp());
        } finally {
            SettingsStatus.reelSeekBar = prev;
        }
    }

    @Test
    public void bottomEdgeBlurToggleHidesAndShowsEdgeBlurView() {
        SharedPref.setBooleanPref(Settings.GLASS_NAVIGATION_BAR.key, true);
        SharedPref.setBooleanPref(Settings.GLASS_BOTTOM_BLUR.key, true);
        assertTrue(LiquidGlassNavBar.bottomBlur());

        ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).create().start().resume();
        Activity activity = controller.get();
        FrameLayout root = new FrameLayout(activity);
        LinearLayout bar = new LinearLayout(activity);
        root.addView(bar, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, 100, Gravity.BOTTOM));
        activity.setContentView(root);
        controller.visible();

        View decor = activity.getWindow().getDecorView();
        decor.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 400, 1000);

        LiquidGlassController glassController = new LiquidGlassController(bar, null, true);
        glassController.install();

        EdgeBlurView edgeBlur = null;
        for (int i = 0; i < root.getChildCount(); i++) {
            if (root.getChildAt(i) instanceof EdgeBlurView) {
                edgeBlur = (EdgeBlurView) root.getChildAt(i);
                break;
            }
        }
        assertTrue(edgeBlur != null);
        assertEquals(View.VISIBLE, edgeBlur.getVisibility());

        SharedPref.setBooleanPref(Settings.GLASS_BOTTOM_BLUR.key, false);
        glassController.onPreDraw();
        assertEquals(View.GONE, edgeBlur.getVisibility());

        SharedPref.setBooleanPref(Settings.GLASS_BOTTOM_BLUR.key, true);
        glassController.onPreDraw();
        assertEquals(View.VISIBLE, edgeBlur.getVisibility());

        bar.removeCallbacks(null);
        controller.destroy();
    }

    @Test
    public void foreignHorizontalPaddingChangeDoesNotGrowBottomPaddingOrBarHeight() {
        ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).create().start().resume();
        Activity activity = controller.get();
        activity.getResources().getDisplayMetrics().density = 2f;

        FrameLayout root = new FrameLayout(activity);
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        View tab = new View(activity);
        tab.setSelected(true);
        bar.addView(tab, new LinearLayout.LayoutParams(120, 96));
        bar.setPadding(0, 0, 0, 0);

        root.addView(bar, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, 96, Gravity.BOTTOM));
        activity.setContentView(root);
        controller.visible();

        View decor = activity.getWindow().getDecorView();
        decor.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 400, 1000);

        LiquidGlassController glassController = new LiquidGlassController(bar, null, true);
        glassController.install();
        glassController.onPreDraw();
        decor.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 400, 1000);
        glassController.onPreDraw();

        int settledHeight = bar.getHeight();
        int settledPadBottom = bar.getPaddingBottom();

        // Simulate Instagram touching horizontal padding while keeping our paddingBottom intact.
        bar.setPadding(0, bar.getPaddingTop(), 0, bar.getPaddingBottom());
        glassController.onPreDraw();
        decor.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 400, 1000);

        assertEquals(settledHeight, bar.getHeight());
        assertEquals(settledPadBottom, bar.getPaddingBottom());
        bar.removeCallbacks(null);
        controller.destroy();
    }

    @Test
    public void scrollHideNavPauseResetsTranslationImmediately() {
        ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).create().start().resume();
        Activity activity = controller.get();
        View bar = new View(activity);
        bar.setTranslationY(80f);

        ScrollHideNav hide = new ScrollHideNav(bar);
        hide.setPaused(true);
        assertEquals(0f, bar.getTranslationY(), 0.001f);
        assertFalse(hide.isSliding());
        controller.destroy();
    }

    @Test
    public void reelsTabKeepsVideoFullBleedAndLiftsOverlaySiblingsAbovePill() throws Exception {
        SharedPref.setBooleanPref(Settings.GLASS_REELS_CLEAR_GLASS.key, true);
        ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).create().start().resume();
        Activity activity = controller.get();
        activity.getResources().getDisplayMetrics().density = 2f;

        FrameLayout root = new FrameLayout(activity);
        FrameLayout content = new FrameLayout(activity);
        FrameLayout.LayoutParams contentLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        contentLp.bottomMargin = 96;
        root.addView(content, contentLp);

        // Simulate a Reels page: full-screen video TextureView + full-screen cover ImageView + overlay ViewGroup.
        FrameLayout reelPage = new FrameLayout(activity);
        android.view.TextureView video = new android.view.TextureView(activity);
        android.widget.ImageView cover = new android.widget.ImageView(activity);
        FrameLayout overlay = new FrameLayout(activity);
        reelPage.addView(video, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        reelPage.addView(cover, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        reelPage.addView(overlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        content.addView(reelPage, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        View homeTab = new View(activity);
        homeTab.setId(1001);
        homeTab.setSelected(true);
        View reelsTab = new View(activity);
        reelsTab.setId(1002);
        bar.addView(homeTab, new LinearLayout.LayoutParams(120, 96));
        bar.addView(reelsTab, new LinearLayout.LayoutParams(120, 96));
        root.addView(bar, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, 96, Gravity.BOTTOM));

        activity.setContentView(root);
        controller.visible();

        View decor = activity.getWindow().getDecorView();
        decor.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 400, 1000);

        LiquidGlassController glassController = new LiquidGlassController(bar, null, true);
        java.lang.reflect.Field reelsField = LiquidGlassController.class.getDeclaredField("reelsTabId");
        reelsField.setAccessible(true);
        reelsField.setInt(glassController, 1002);
        glassController.install();
        glassController.onPreDraw();
        decor.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 400, 1000);
        glassController.onPreDraw();

        // Switch to Reels tab with clearer glass on: content stays full-bleed behind the pill
        // (no black bar), video and cover stay unshifted, and the overlay lifts cleanly above the pill.
        homeTab.setSelected(false);
        reelsTab.setSelected(true);
        glassController.onPreDraw();

        assertEquals(0, ((FrameLayout.LayoutParams) content.getLayoutParams()).bottomMargin);
        assertEquals(0f, video.getTranslationY(), 0.001f);
        assertEquals(0f, cover.getTranslationY(), 0.001f);
        assertTrue("Expected Reels overlay to lift above the glass pill, got " + overlay.getTranslationY(),
                overlay.getTranslationY() <= -bar.getHeight());

        // Switching back to Home restores the overlay translation cleanly.
        reelsTab.setSelected(false);
        homeTab.setSelected(true);
        glassController.onPreDraw();
        assertEquals(0f, overlay.getTranslationY(), 0.001f);

        // When clearer glass on Reels is turned off, Reels stops above the pill instead.
        SharedPref.setBooleanPref(Settings.GLASS_REELS_CLEAR_GLASS.key, false);
        homeTab.setSelected(false);
        reelsTab.setSelected(true);
        glassController.onPreDraw();
        assertEquals(bar.getLayoutParams().height, ((FrameLayout.LayoutParams) content.getLayoutParams()).bottomMargin);
        SharedPref.setBooleanPref(Settings.GLASS_REELS_CLEAR_GLASS.key, Settings.GLASS_REELS_CLEAR_GLASS.defaultValue);

        bar.removeCallbacks(null);
        controller.destroy();
    }
}
