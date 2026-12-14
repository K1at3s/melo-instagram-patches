package app.morphe.extension.instagram.patches.navigation.liquidglass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;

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
        SharedPref.setBooleanPref(Settings.GLASS_REELS_BLUR.key, Settings.GLASS_REELS_BLUR.defaultValue);
        SharedPref.setBooleanPref(Settings.GLASS_NAVIGATION_BAR.key, Settings.GLASS_NAVIGATION_BAR.defaultValue);
        LiquidGlassNavBar.idForTests("clips_viewer_view_pager", null);
        LiquidGlassNavBar.idForTests("clips_viewer_video_layout", null);
        LiquidGlassNavBar.idForTests("clips_media_info_component", null);
        LiquidGlassNavBar.idForTests("scrubber", null);
        LiquidGlassNavBar.idForTests("layout_container_bottom_sheet", null);
        SettingsStatus.glassNavigationBar = previousGlassStatus;
        NavbarStyle.invalidateCache();
    }

    @Test
    public void defaultStyleMatchesCompactClearPreferences() {
        NavbarStyle style = NavbarStyle.get();
        assertEquals(52, style.heightDp);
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

        // 52dp pill (104px) + 8dp gap (16px) + 100px system nav inset = 220px total height.
        assertEquals(220, bar.getHeight());
        assertTrue("Expected bar paddingBottom (" + bar.getPaddingBottom() + ") to clear 100px nav inset + gap",
                bar.getPaddingBottom() >= 116);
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
        assertTrue(LiquidGlassNavBar.bottomBlur());
        assertTrue(LiquidGlassNavBar.reelsBlur());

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
    public void reelsOverlayLiftComputesPositiveClearanceAbovePill() {
        assertEquals(168f, ReelsOverlayLifter.computeLiftPx(2400, 2240, 8), 0.01f);
        assertEquals(0f, ReelsOverlayLifter.computeLiftPx(2200, 2240, 8), 0.01f);
        assertEquals(0f, ReelsOverlayLifter.computeLiftPx(2232, 2240, 8), 0.01f);

        // Centered shorter video lifts by slot / 2 to match stock vertical centering.
        assertEquals(100, ReelsOverlayLifter.computeMediaMarginPx(200, 2400, 1920, Gravity.CENTER));
        assertEquals(20, ReelsOverlayLifter.computeMediaMarginPx(200, 2400, 2360, Gravity.CENTER_VERTICAL));
        assertEquals(0, ReelsOverlayLifter.computeMediaMarginPx(200, 2400, -1, Gravity.CENTER));
        assertEquals(0, ReelsOverlayLifter.computeMediaMarginPx(200, 2400, 1920, Gravity.TOP));
    }

    @Test
    public void reelsOverlayLifterIgnoresVisibleContainerAndLiftsUntilSheetOpens() {
        final int idPager = View.generateViewId();
        final int idVideo = View.generateViewId();
        final int idInfo = View.generateViewId();
        final int idScrubber = View.generateViewId();
        final int idSheetPanel = View.generateViewId();

        LiquidGlassNavBar.idForTests("clips_viewer_view_pager", idPager);
        LiquidGlassNavBar.idForTests("clips_viewer_video_layout", idVideo);
        LiquidGlassNavBar.idForTests("clips_media_info_component", idInfo);
        LiquidGlassNavBar.idForTests("scrubber", idScrubber);
        LiquidGlassNavBar.idForTests("layout_container_bottom_sheet", idSheetPanel);

        ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).create().start().resume();
        Activity activity = controller.get();
        activity.getResources().getDisplayMetrics().density = 2f;

        FrameLayout root = new FrameLayout(activity);
        FrameLayout pager = new FrameLayout(activity);
        pager.setId(idPager);
        FrameLayout recycler = new FrameLayout(activity);
        FrameLayout page = new FrameLayout(activity);

        FrameLayout video = new FrameLayout(activity);
        video.setId(idVideo);
        page.addView(video, new FrameLayout.LayoutParams(400, 1000));

        FrameLayout infoHost = new FrameLayout(activity);
        View info = new View(activity);
        info.setId(idInfo);
        infoHost.addView(info, new FrameLayout.LayoutParams(400, 120));
        page.addView(infoHost, new FrameLayout.LayoutParams(400, 160, Gravity.BOTTOM));

        FrameLayout scrubberHost = new FrameLayout(activity);
        SeekBar scrubber = new SeekBar(activity);
        scrubber.setId(idScrubber);
        scrubberHost.addView(scrubber, new FrameLayout.LayoutParams(400, 24));
        page.addView(scrubberHost, new FrameLayout.LayoutParams(400, 24, Gravity.BOTTOM));

        recycler.addView(page, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        pager.addView(recycler, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(pager, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Persistent visible bottom_sheet_container holding an empty panel must NOT suppress lifting.
        FrameLayout sheetContainer = new FrameLayout(activity);
        FrameLayout sheetPanel = new FrameLayout(activity);
        sheetPanel.setId(idSheetPanel);
        sheetContainer.addView(sheetPanel, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(sheetContainer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout bar = new LinearLayout(activity);
        root.addView(bar, new FrameLayout.LayoutParams(400, 120, Gravity.BOTTOM));

        activity.setContentView(root);
        controller.visible();

        View decor = activity.getWindow().getDecorView();
        decor.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 400, 1000);

        ReelsOverlayLifter lifter = new ReelsOverlayLifter(root, 2f);
        RectF fullPill = new RectF(0, 0, 400, 104);
        lifter.update(true, bar, fullPill);

        // pager bottom (1000) - (pill top (880) - 4dp (8px)) = 128px lift.
        assertEquals(-128f, infoHost.getTranslationY(), 0.5f);
        assertEquals(-128f, scrubberHost.getTranslationY(), 0.5f);

        // Opening a sheet child resets lifts cleanly to 0.
        View sheetContent = new View(activity);
        sheetPanel.addView(sheetContent, new FrameLayout.LayoutParams(400, 600, Gravity.BOTTOM));
        decor.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 400, 1000);

        lifter.update(true, bar, fullPill);
        assertEquals(0f, infoHost.getTranslationY(), 0.5f);
        assertEquals(0f, scrubberHost.getTranslationY(), 0.5f);

        controller.destroy();
    }
}
