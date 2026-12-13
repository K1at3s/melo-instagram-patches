package app.morphe.extension.instagram.patches.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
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

import java.lang.reflect.Proxy;
import java.util.List;

import app.morphe.extension.crimera.sharedPreference.SharedPref;
import app.morphe.extension.instagram.settings.Settings;
import app.morphe.extension.instagram.settings.SettingsStatus;
import app.morphe.extension.shared.Utils;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 35}, manifest = Config.NONE)
public class PillSwipeHelperTest {
    private ActivityController<Activity> controller;
    private Activity activity;
    private LinearLayout bar;
    private View tab0;
    private View tab1;
    private View tab2;
    private GlassNavigationBar.GlassDrawable glass;
    private PillSwipeHelper helper;
    private boolean previousGlassStatus;

    @Before
    public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        previousGlassStatus = SettingsStatus.glassNavigationBar;
        SettingsStatus.glassNavigationBar = true;
        SharedPref.setBooleanPref(Settings.GLASS_NAVIGATION_BAR.key, true);
        SharedPref.setBooleanPref(Settings.GLASS_NAVIGATION_BAR_SWIPE.key, true);

        controller = Robolectric.buildActivity(Activity.class).create().start().resume();
        activity = controller.get();
        FrameLayout root = new FrameLayout(activity);
        bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        tab0 = makeTab(0, 120, true);
        tab1 = makeTab(120, 240, false);
        tab2 = makeTab(240, 360, false);
        bar.addView(tab0);
        bar.addView(tab1);
        bar.addView(tab2);
        FrameLayout.LayoutParams barParams = new FrameLayout.LayoutParams(360, 80, Gravity.BOTTOM);
        root.addView(bar, barParams);
        activity.setContentView(root);
        controller.visible();

        View decor = activity.getWindow().getDecorView();
        decor.measure(
                View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 360, 400);

        glass = new GlassNavigationBar.GlassDrawable(1f,
                new GlassNavigationBar.Palette(Color.BLACK, GlassNavigationBar.Style.load()));
        glass.setShape(true, new Rect(10, 8, 10, 8), 64);
        glass.setBounds(0, 0, bar.getWidth(), bar.getHeight());
        bar.setBackground(glass);

        helper = new PillSwipeHelper(activity, decor, 0.94f);
        helper.attach();
        helper.updateTarget(bar, glass);
    }

    @After
    public void tearDown() {
        helper.detach();
        SharedPref.setBooleanPref(Settings.GLASS_NAVIGATION_BAR.key, false);
        SharedPref.setBooleanPref(Settings.GLASS_NAVIGATION_BAR_SWIPE.key, true);
        SettingsStatus.glassNavigationBar = previousGlassStatus;
        controller.destroy();
    }

    private View makeTab(int left, int right, boolean selected) {
        View tab = new View(activity);
        tab.setClickable(true);
        tab.setEnabled(true);
        tab.setSelected(selected);
        tab.setLayoutParams(new LinearLayout.LayoutParams(right - left, ViewGroup.LayoutParams.MATCH_PARENT));
        return tab;
    }

    @Test
    public void horizontalSwipeAcrossPillActivatesTargetTabOnRelease() {
        final int[] clicks = {0, 0, 0};
        tab0.setOnClickListener(v -> clicks[0]++);
        tab1.setOnClickListener(v -> clicks[1]++);
        tab2.setOnClickListener(v -> clicks[2]++);

        final boolean[] sawCancel = {false};
        Window.Callback fakeDelegate = (Window.Callback) Proxy.newProxyInstance(
                Window.Callback.class.getClassLoader(),
                new Class<?>[]{Window.Callback.class},
                (proxy, method, args) -> {
                    if ("dispatchTouchEvent".equals(method.getName()) && args != null && args[0] instanceof MotionEvent) {
                        MotionEvent ev = (MotionEvent) args[0];
                        if (ev.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                            sawCancel[0] = true;
                        }
                        return true;
                    }
                    return false;
                });

        int[] barLoc = new int[2];
        int[] decorLoc = new int[2];
        bar.getLocationInWindow(barLoc);
        activity.getWindow().getDecorView().getLocationInWindow(decorLoc);
        float offsetX = barLoc[0] - decorLoc[0];
        float centerY = (barLoc[1] - decorLoc[1]) + bar.getHeight() / 2f;

        MotionEvent down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, offsetX + 60f, centerY, 0);
        helper.onDispatchTouchEvent(down, fakeDelegate);

        MotionEvent moveToTab2 = MotionEvent.obtain(0, 16, MotionEvent.ACTION_MOVE, offsetX + 300f, centerY, 0);
        assertTrue(helper.onDispatchTouchEvent(moveToTab2, fakeDelegate));
        assertTrue(sawCancel[0]);
        assertEquals(0, clicks[0]);
        assertEquals(0, clicks[2]);

        MotionEvent up = MotionEvent.obtain(0, 32, MotionEvent.ACTION_UP, offsetX + 300f, centerY, 0);
        assertTrue(helper.onDispatchTouchEvent(up, fakeDelegate));
        assertEquals(0, clicks[0]);
        assertEquals(0, clicks[1]);
        assertEquals(1, clicks[2]);

        down.recycle();
        moveToTab2.recycle();
        up.recycle();
    }

    @Test
    public void verticalDragAndCancelNeverSwitchTabs() {
        final int[] clicks = {0, 0};
        tab0.setOnClickListener(v -> clicks[0]++);
        tab2.setOnClickListener(v -> clicks[1]++);

        Window.Callback fakeDelegate = (Window.Callback) Proxy.newProxyInstance(
                Window.Callback.class.getClassLoader(),
                new Class<?>[]{Window.Callback.class},
                (proxy, method, args) -> true);

        int[] barLoc = new int[2];
        int[] decorLoc = new int[2];
        bar.getLocationInWindow(barLoc);
        activity.getWindow().getDecorView().getLocationInWindow(decorLoc);
        float centerY = (barLoc[1] - decorLoc[1]) + bar.getHeight() / 2f;

        // Vertical swipe up inside bar does not arm pill scrub.
        MotionEvent down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 60f, centerY, 0);
        MotionEvent vertical = MotionEvent.obtain(0, 16, MotionEvent.ACTION_MOVE, 62f, centerY - 90f, 0);
        MotionEvent up = MotionEvent.obtain(0, 32, MotionEvent.ACTION_UP, 300f, centerY - 90f, 0);
        helper.onDispatchTouchEvent(down, fakeDelegate);
        helper.onDispatchTouchEvent(vertical, fakeDelegate);
        helper.onDispatchTouchEvent(up, fakeDelegate);
        assertEquals(0, clicks[1]);

        down.recycle();
        vertical.recycle();
        up.recycle();
    }

    @Test
    public void touchAbovePillTopNeverStealsReelsSeekbar() {
        final int[] clicks = {0};
        final boolean[] sawCancel = {false};
        tab2.setOnClickListener(v -> clicks[0]++);

        Window.Callback fakeDelegate = (Window.Callback) Proxy.newProxyInstance(
                Window.Callback.class.getClassLoader(),
                new Class<?>[]{Window.Callback.class},
                (proxy, method, args) -> {
                    if ("dispatchTouchEvent".equals(method.getName()) && args != null && args.length == 1) {
                        MotionEvent ev = (MotionEvent) args[0];
                        if (ev.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                            sawCancel[0] = true;
                        }
                    }
                    return true;
                });

        int[] barLoc = new int[2];
        int[] decorLoc = new int[2];
        bar.getLocationInWindow(barLoc);
        activity.getWindow().getDecorView().getLocationInWindow(decorLoc);
        // glass.shape.top sits at +8 inside bar; place touch 2px above it (Reels seekbar zone).
        float seekbarY = (barLoc[1] - decorLoc[1]) + glass.shape.top - 2f;

        MotionEvent down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 60f, seekbarY, 0);
        MotionEvent drag = MotionEvent.obtain(0, 16, MotionEvent.ACTION_MOVE, 300f, seekbarY, 0);
        MotionEvent up = MotionEvent.obtain(0, 32, MotionEvent.ACTION_UP, 300f, seekbarY, 0);

        helper.onDispatchTouchEvent(down, fakeDelegate);
        helper.onDispatchTouchEvent(drag, fakeDelegate);
        helper.onDispatchTouchEvent(up, fakeDelegate);

        assertFalse("Horizontal drag above pill top must not cancel seekbar drag", sawCancel[0]);
        assertEquals(0, clicks[0]);

        down.recycle();
        drag.recycle();
        up.recycle();
    }

    @Test
    public void clampsScrubRectAndSortsRtlTabsVisually() {
        tab2.setTranslationX(-300f);
        List<View> sorted = PillSwipeHelper.collectTabsSorted(bar, 0.94f);
        assertSame(tab2, sorted.get(0));
        tab2.setTranslationX(0f);

        sorted = PillSwipeHelper.collectTabsSorted(bar, 0.94f);
        Rect shape = new Rect(10, 8, 350, 72);
        RectF out = new RectF();

        PillSwipeHelper.computeScrubRect(sorted, shape, -500f, 4f, out);
        assertTrue(out.left >= shape.left + 4f);
        assertTrue(out.right <= shape.right - 4f);
        assertSame(tab0, PillSwipeHelper.tabAtX(sorted, 10f));
        assertSame(tab2, PillSwipeHelper.tabAtX(sorted, 330f));
        assertFalse(out.isEmpty());
    }

    @Test
    public void nonFloatingTrackExcludesSystemBottomPadding() {
        // Simulate fixed edge-to-edge bar: total height 96px, tab row height 48px, nav paddingBottom 48px.
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(360, 96, Gravity.BOTTOM);
        bar.setLayoutParams(params);
        bar.setPadding(0, 0, 0, 48);
        bar.measure(
                View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(96, View.MeasureSpec.EXACTLY));
        bar.layout(0, 0, 360, 96);

        Rect fullBarShape = new Rect(0, 0, 360, 96);
        Rect track = new Rect();
        PillSwipeHelper.computeTrackBounds(bar, fullBarShape, false, 1f, track);

        assertEquals(0, track.top);
        assertEquals(48, track.bottom);

        RectF scrubOut = new RectF();
        List<View> sorted = PillSwipeHelper.collectTabsSorted(bar, 0.94f);
        PillSwipeHelper.computeScrubRect(sorted, track, 180f, 4f, scrubOut);
        assertTrue(scrubOut.bottom <= 48f);
    }

    @Test
    public void bouncySpringOvershootsSubtlyAndSettlesAtOne() {
        assertEquals(0f, PillSwipeHelper.springProgress(0L), 0.0001f);
        assertEquals(1f, PillSwipeHelper.springProgress(PillSwipeHelper.SPRING_MS), 0.0001f);

        float peak = 0f;
        for (long t = 20L; t < PillSwipeHelper.SPRING_MS; t += 20L) {
            peak = Math.max(peak, PillSwipeHelper.springProgress(t));
        }
        assertTrue("Expected subtle spring overshoot > 1.0, got " + peak, peak > 1.02f && peak < 1.12f);
        assertTrue(PillSwipeHelper.stretchShare(0.5f) > 0f);
        assertEquals(0f, PillSwipeHelper.stretchShare(1f), 0.0001f);
    }

    @Test
    public void reelsSeekbarClearanceHonorsEdgeHighlight1pxRule() {
        assertEquals(1, ReelsNavbarAdjuster.computeClearancePx(true, true));
        assertEquals(0, ReelsNavbarAdjuster.computeClearancePx(true, false));
        assertEquals(0, ReelsNavbarAdjuster.computeClearancePx(false, true));
        assertEquals(0, ReelsNavbarAdjuster.computeClearancePx(false, false));
        assertEquals(200, ReelsNavbarAdjuster.computeClearanceMargin(2309, 2109));
        assertEquals(0, ReelsNavbarAdjuster.computeClearanceMargin(2060, 2109));
        assertEquals(-51f, ReelsNavbarAdjuster.computeOverlayLiftY(2150f, 2099f), 0.001f);
        assertEquals(0f, ReelsNavbarAdjuster.computeOverlayLiftY(2050f, 2099f), 0.001f);
    }

    @Test
    public void reelsPillRespectsBottomNavInsetAndBottomAnchoredCenter() {
        // Home tab_bar has height=276 with topInset=20 & bottomNavInset=116, icons centered at 186 from bottom.
        int homeHeight = 276;
        int reelsHeight = 256; // Reels drops topInset (20px) while keeping icons 186px from bottom.
        float centerFromBottom = 186f;

        glass.setShape(true, new Rect(40, 20, 40, 116), 120);
        glass.setBounds(0, 0, 1080, reelsHeight);
        glass.setPillCenter(reelsHeight - centerFromBottom);

        // Screen bottom = 2408 -> navBar top = 2408 - 116 = 2292; in bar coords = 256 - 116 = 140.
        assertEquals(10, glass.shape.top);
        assertEquals(130, glass.shape.bottom);
        assertTrue(glass.shape.bottom <= reelsHeight - 116);

        // Even if pillCenter drifts lower, baseInsets.bottom keeps pill strictly above system nav bar.
        glass.setPillCenter(200f);
        assertEquals(140, glass.shape.bottom);
        assertEquals(20, glass.shape.top);
    }

    @Test
    public void reelsSeekbarTouchAreaExpandsUpwardTowardCaptions() {
        // Original touch strip is 54px (18dp); expands upward up to captionBottomY + 18px overlap, clamped [120, 192].
        assertEquals(120, ReelsNavbarAdjuster.computeExpandedTouchHeightPx(54, 120, 192, -1, 2100, 18));
        assertEquals(138, ReelsNavbarAdjuster.computeExpandedTouchHeightPx(54, 120, 192, 1980, 2100, 18));
        assertEquals(192, ReelsNavbarAdjuster.computeExpandedTouchHeightPx(54, 120, 192, 1700, 2100, 18));
        assertEquals(210, ReelsNavbarAdjuster.computeExpandedTouchHeightPx(210, 120, 192, 1980, 2100, 18));
    }

    @Test
    public void bottomSheetImeAdjusterAddsOnlyMissingNavBarClearanceInvariant() {
        // When container stretches edge-to-edge (bottom=2408) with navBar=116 and IME open (900):
        int firstPass = BottomSheetImeAdjuster.computeExtraBottomMargin(2408, 2408, 116, 900, 0);
        assertEquals(116, firstPass);

        // Once 116px extra margin is applied (container bottom shifts to 2292), next pre-draw stays invariant:
        int secondPass = BottomSheetImeAdjuster.computeExtraBottomMargin(2292, 2408, 116, 900, firstPass);
        assertEquals(116, secondPass);

        // ModalActivity or already-padded containers (container bottom already <= 2292 with 0 applied) need 0:
        assertEquals(0, BottomSheetImeAdjuster.computeExtraBottomMargin(2292, 2408, 116, 900, 0));

        // When keyboard is closed, extra margin clears cleanly to 0:
        assertEquals(0, BottomSheetImeAdjuster.computeExtraBottomMargin(2292, 2408, 116, 0, 116));
    }
}
