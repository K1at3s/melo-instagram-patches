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
}
