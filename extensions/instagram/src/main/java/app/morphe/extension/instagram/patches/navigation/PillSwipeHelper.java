/*
 * Copyright (C) 2026 Melo contributors
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.morphe.extension.instagram.patches.navigation;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.ActionMode;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.KeyboardShortcutGroup;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.SearchEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.instagram.utils.Pref;
import app.morphe.extension.shared.Logger;

/**
 * Adds iOS-style horizontal swipe gestures across the glass navigation bar pill: dragging from
 * anywhere inside the pill glides a frosted indicator capsule across tabs with haptic ticks and
 * switches to the released tab without interfering with normal taps, long-presses, or vertical
 * scrolling above the bar.
 */
final class PillSwipeHelper {
    private static final float HORIZONTAL_BIAS = 1.15f;
    private static final float VERTICAL_HIT_SLOP_DP = 6f;
    private static final float PILL_INSET_DP = 4f;
    private static final long FADE_OUT_MS = 140L;
    private static final float MAGNET_PULL = 0.28f;

    private final WeakReference<Activity> activityRef;
    private final View decor;
    private final float density;
    private final float fillWidthRatio;
    private final int touchSlop;
    private final int[] decorLocation = new int[2];
    private final int[] barLocation = new int[2];
    private final RectF scrubRect = new RectF();
    private final List<View> trackedTabs = new ArrayList<>();

    @Nullable private Window.Callback originalCallback;
    @Nullable private SwipeWindowCallback wrapperCallback;
    @Nullable private View bar;
    @Nullable private GlassNavigationBar.GlassDrawable glass;
    @Nullable private ValueAnimator fadeAnimator;

    private boolean forwardingSyntheticCancel;
    private boolean armed;
    private boolean scrubbing;
    private int activePointerId = MotionEvent.INVALID_POINTER_ID;
    private float downX;
    private float downY;
    private int barOffsetX;
    @Nullable private View hoveredTab;
    private float currentIndicatorAlpha;

    PillSwipeHelper(@NonNull Activity activity, @NonNull View decor, float fillWidthRatio) {
        this.activityRef = new WeakReference<>(activity);
        this.decor = decor;
        this.density = decor.getResources().getDisplayMetrics().density;
        this.fillWidthRatio = fillWidthRatio;
        this.touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
    }

    void attach() {
        Activity activity = activityRef.get();
        if (activity == null) return;
        Window window = activity.getWindow();
        if (window == null) return;
        Window.Callback current = window.getCallback();
        if (current == null || current == wrapperCallback) return;
        if (current instanceof SwipeWindowCallback) {
            ((SwipeWindowCallback) current).setHelper(this);
            wrapperCallback = (SwipeWindowCallback) current;
            return;
        }
        originalCallback = current;
        wrapperCallback = new SwipeWindowCallback(current, this);
        window.setCallback(wrapperCallback);
    }

    void detach() {
        cancelFade();
        clearScrubVisuals();
        clearGesture();
        bar = null;
        glass = null;
        Activity activity = activityRef.get();
        if (activity != null) {
            Window window = activity.getWindow();
            if (window != null && window.getCallback() == wrapperCallback && originalCallback != null) {
                window.setCallback(originalCallback);
            }
        }
        wrapperCallback = null;
        originalCallback = null;
    }

    void updateTarget(@Nullable View bar, @Nullable GlassNavigationBar.GlassDrawable glass) {
        this.bar = bar;
        this.glass = glass;
    }

    boolean onDispatchTouchEvent(MotionEvent ev, Window.Callback delegate) {
        if (forwardingSyntheticCancel || ev == null) {
            return delegate.dispatchTouchEvent(ev);
        }
        if (!Pref.glassNavigationBar() || !Pref.glassNavigationBarSwipe()) {
            if (scrubbing || armed) {
                clearScrubVisuals();
                clearGesture();
            }
            return delegate.dispatchTouchEvent(ev);
        }

        try {
            int action = ev.getActionMasked();
            switch (action) {
                case MotionEvent.ACTION_DOWN:
                    onDown(ev);
                    return delegate.dispatchTouchEvent(ev);

                case MotionEvent.ACTION_POINTER_DOWN:
                    if (armed && !scrubbing) {
                        clearGesture();
                    }
                    return scrubbing || delegate.dispatchTouchEvent(ev);

                case MotionEvent.ACTION_MOVE:
                    if (!armed && !scrubbing) {
                        return delegate.dispatchTouchEvent(ev);
                    }
                    int pointerIndex = ev.findPointerIndex(activePointerId);
                    if (pointerIndex < 0) {
                        if (scrubbing) {
                            finishScrub(false, ev.getX());
                            return true;
                        }
                        clearGesture();
                        return delegate.dispatchTouchEvent(ev);
                    }
                    float x = ev.getX(pointerIndex);
                    float y = ev.getY(pointerIndex);
                    if (!scrubbing) {
                        float dx = x - downX;
                        float dy = y - downY;
                        if (Math.abs(dy) > touchSlop && Math.abs(dy) > Math.abs(dx)) {
                            clearGesture();
                            return delegate.dispatchTouchEvent(ev);
                        }
                        if (isHorizontalDrag(dx, dy, touchSlop)) {
                            scrubbing = true;
                            cancelFade();
                            dispatchSyntheticCancel(delegate, ev);
                            updateScrub(x);
                            return true;
                        }
                        return delegate.dispatchTouchEvent(ev);
                    }
                    updateScrub(x);
                    return true;

                case MotionEvent.ACTION_UP:
                    if (scrubbing) {
                        int idx = ev.findPointerIndex(activePointerId);
                        float upX = idx >= 0 ? ev.getX(idx) : ev.getX();
                        finishScrub(true, upX);
                        return true;
                    }
                    clearGesture();
                    return delegate.dispatchTouchEvent(ev);

                case MotionEvent.ACTION_CANCEL:
                    if (scrubbing) {
                        finishScrub(false, ev.getX());
                        return true;
                    }
                    clearGesture();
                    return delegate.dispatchTouchEvent(ev);

                default:
                    return scrubbing || delegate.dispatchTouchEvent(ev);
            }
        } catch (Throwable t) {
            Logger.printException(() -> "PillSwipeHelper touch handling failed", t);
            clearScrubVisuals();
            clearGesture();
            return delegate.dispatchTouchEvent(ev);
        }
    }

    private void onDown(MotionEvent ev) {
        clearGesture();
        View currentBar = bar;
        GlassNavigationBar.GlassDrawable currentGlass = glass;
        if (currentBar == null || currentGlass == null || !currentBar.isShown()
                || !currentBar.isAttachedToWindow() || currentBar.getAlpha() <= 0.05f) {
            return;
        }
        Rect shape = currentGlass.shape;
        if (shape.isEmpty()) return;

        decor.getLocationInWindow(decorLocation);
        currentBar.getLocationInWindow(barLocation);
        int offsetX = barLocation[0] - decorLocation[0];
        int offsetY = barLocation[1] - decorLocation[1];
        float localX = ev.getX() - offsetX;
        float localY = ev.getY() - offsetY;
        float padY = VERTICAL_HIT_SLOP_DP * density;

        if (localX < shape.left || localX > shape.right
                || localY < shape.top - padY || localY > shape.bottom + padY) {
            return;
        }
        if (isOccluded(decor, currentBar, ev.getX(), ev.getY())) {
            return;
        }
        if (!(currentBar instanceof ViewGroup)) return;
        List<View> tabs = collectTabsSorted((ViewGroup) currentBar, fillWidthRatio);
        if (tabs.size() < 2) return;

        trackedTabs.clear();
        trackedTabs.addAll(tabs);
        barOffsetX = offsetX;
        activePointerId = ev.getPointerId(0);
        downX = ev.getX();
        downY = ev.getY();
        hoveredTab = tabAtX(trackedTabs, localX);
        armed = true;
    }

    private void dispatchSyntheticCancel(Window.Callback delegate, MotionEvent source) {
        MotionEvent cancel = MotionEvent.obtain(source);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        forwardingSyntheticCancel = true;
        try {
            delegate.dispatchTouchEvent(cancel);
        } finally {
            forwardingSyntheticCancel = false;
            cancel.recycle();
        }
    }

    private void updateScrub(float windowX) {
        View currentBar = bar;
        GlassNavigationBar.GlassDrawable currentGlass = glass;
        if (currentBar == null || currentGlass == null || trackedTabs.size() < 2) return;

        float localX = windowX - barOffsetX;
        View target = tabAtX(trackedTabs, localX);
        if (target != hoveredTab) {
            if (hoveredTab != null) {
                currentBar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
            hoveredTab = target;
        }
        computeScrubRect(trackedTabs, currentGlass.shape, localX, PILL_INSET_DP * density, scrubRect);
        currentIndicatorAlpha = 1f;
        currentGlass.setScrubIndicator(scrubRect, 1f);
        currentBar.invalidate();
    }

    private void finishScrub(boolean commit, float windowX) {
        View currentBar = bar;
        if (commit && currentBar != null && trackedTabs.size() >= 2) {
            View target = tabAtX(trackedTabs, windowX - barOffsetX);
            if (target != null && !isTabSelected(target)) {
                View clickable = findClickable(target);
                if (clickable != null) {
                    clickable.performClick();
                }
            }
        }
        clearGesture();
        fadeOutScrubVisuals();
    }

    private void fadeOutScrubVisuals() {
        cancelFade();
        View currentBar = bar;
        GlassNavigationBar.GlassDrawable currentGlass = glass;
        if (currentBar == null || currentGlass == null || currentIndicatorAlpha <= 0f) {
            clearScrubVisuals();
            return;
        }
        final float startAlpha = currentIndicatorAlpha;
        ValueAnimator animator = ValueAnimator.ofFloat(startAlpha, 0f);
        animator.setDuration(FADE_OUT_MS);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(anim -> {
            GlassNavigationBar.GlassDrawable g = glass;
            View b = bar;
            if (g == null || b == null) return;
            currentIndicatorAlpha = (float) anim.getAnimatedValue();
            g.setScrubIndicator(scrubRect, currentIndicatorAlpha);
            b.invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                fadeAnimator = null;
                clearScrubVisuals();
            }
        });
        fadeAnimator = animator;
        animator.start();
    }

    private void cancelFade() {
        if (fadeAnimator != null) {
            fadeAnimator.cancel();
            fadeAnimator = null;
        }
    }

    private void clearScrubVisuals() {
        currentIndicatorAlpha = 0f;
        scrubRect.setEmpty();
        if (glass != null) {
            glass.setScrubIndicator(null, 0f);
        }
        if (bar != null) {
            bar.invalidate();
        }
    }

    private void clearGesture() {
        armed = false;
        scrubbing = false;
        activePointerId = MotionEvent.INVALID_POINTER_ID;
        hoveredTab = null;
        trackedTabs.clear();
    }

    static boolean isHorizontalDrag(float dx, float dy, int slop) {
        return Math.abs(dx) > slop && Math.abs(dx) >= Math.abs(dy) * HORIZONTAL_BIAS;
    }

    @NonNull
    static List<View> collectTabsSorted(@NonNull ViewGroup bar, float fillWidthRatio) {
        int barWidth = bar.getWidth();
        List<View> tabs = new ArrayList<>();
        for (int i = 0; i < bar.getChildCount(); i++) {
            View child = bar.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || child.getWidth() <= 0 || child.getHeight() <= 0) {
                continue;
            }
            if (barWidth > 0 && child.getWidth() >= barWidth * fillWidthRatio) {
                continue;
            }
            if (findClickable(child) != null) {
                tabs.add(child);
            }
        }
        Collections.sort(tabs, (a, b) -> Float.compare(tabCenterX(a), tabCenterX(b)));
        return tabs;
    }

    private static float tabCenterX(@NonNull View tab) {
        return (tab.getLeft() + tab.getRight()) / 2f + tab.getTranslationX();
    }

    @Nullable
    static View tabAtX(@NonNull List<View> sortedTabs, float localX) {
        if (sortedTabs.isEmpty()) return null;
        View best = sortedTabs.get(0);
        float bestDist = Math.abs(localX - tabCenterX(best));
        for (int i = 1; i < sortedTabs.size(); i++) {
            View candidate = sortedTabs.get(i);
            float left = candidate.getLeft() + candidate.getTranslationX();
            float right = candidate.getRight() + candidate.getTranslationX();
            if (localX >= left && localX <= right) {
                return candidate;
            }
            float dist = Math.abs(localX - tabCenterX(candidate));
            if (dist < bestDist) {
                bestDist = dist;
                best = candidate;
            }
        }
        return best;
    }

    static void computeScrubRect(@NonNull List<View> sortedTabs, @NonNull Rect pillShape,
                                 float localX, float insetPx, @NonNull RectF out) {
        if (sortedTabs.isEmpty() || pillShape.isEmpty()) {
            out.setEmpty();
            return;
        }
        View first = sortedTabs.get(0);
        View last = sortedTabs.get(sortedTabs.size() - 1);
        float minCenter = tabCenterX(first);
        float maxCenter = tabCenterX(last);
        float clampedCenter = Math.max(minCenter, Math.min(maxCenter, localX));

        View nearest = tabAtX(sortedTabs, clampedCenter);
        float nearestCenter = nearest != null ? tabCenterX(nearest) : clampedCenter;
        float smoothCenter = clampedCenter + (nearestCenter - clampedCenter) * MAGNET_PULL;

        float pillWidth = nearest != null && nearest.getWidth() > 0
                ? Math.max(pillShape.height() * 1.15f, nearest.getWidth() - insetPx)
                : (float) pillShape.width() / sortedTabs.size();
        float halfWidth = Math.min(pillWidth / 2f, Math.max(1f, (pillShape.width() - insetPx * 2f) / 2f));

        float minLeft = pillShape.left + insetPx;
        float maxRight = pillShape.right - insetPx;
        float left = Math.max(minLeft, Math.min(maxRight - halfWidth * 2f, smoothCenter - halfWidth));
        float right = Math.min(maxRight, left + halfWidth * 2f);

        float top = pillShape.top + insetPx;
        float bottom = Math.max(top + 2f, pillShape.bottom - insetPx);
        out.set(left, top, right, bottom);
    }

    static boolean isTabSelected(@NonNull View tab) {
        if (tab.isSelected()) return true;
        if (tab instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) tab;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (isTabSelected(group.getChildAt(i))) return true;
            }
        }
        return false;
    }

    @Nullable
    static View findClickable(@NonNull View view) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view.isClickable() && view.isEnabled()) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findClickable(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static boolean isOccluded(@NonNull View root, @NonNull View bar, float decorX, float decorY) {
        List<View> chain = new ArrayList<>();
        for (View v = bar; v != null; ) {
            chain.add(v);
            if (v == root) break;
            ViewParent parent = v.getParent();
            v = parent instanceof View ? (View) parent : null;
        }
        if (chain.isEmpty() || chain.get(chain.size() - 1) != root) return false;
        Collections.reverse(chain);

        int[] rootLoc = new int[2];
        int[] sibLoc = new int[2];
        root.getLocationInWindow(rootLoc);
        float windowX = rootLoc[0] + decorX;
        float windowY = rootLoc[1] + decorY;

        for (int level = 0; level < chain.size() - 1; level++) {
            ViewGroup parent = (ViewGroup) chain.get(level);
            View branch = chain.get(level + 1);
            int branchIdx = parent.indexOfChild(branch);
            float branchZ = branch.getZ();
            for (int i = 0; i < parent.getChildCount(); i++) {
                View sibling = parent.getChildAt(i);
                if (sibling == branch || sibling.getVisibility() != View.VISIBLE || sibling.getAlpha() <= 0.05f) {
                    continue;
                }
                float sibZ = sibling.getZ();
                if (i > branchIdx ? sibZ < branchZ : sibZ <= branchZ) continue;
                sibling.getLocationInWindow(sibLoc);
                if (windowX >= sibLoc[0] && windowX <= sibLoc[0] + sibling.getWidth()
                        && windowY >= sibLoc[1] && windowY <= sibLoc[1] + sibling.getHeight()
                        && findClickable(sibling) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    private static final class SwipeWindowCallback implements Window.Callback {
        private final Window.Callback delegate;
        private PillSwipeHelper helper;

        SwipeWindowCallback(@NonNull Window.Callback delegate, @NonNull PillSwipeHelper helper) {
            this.delegate = delegate;
            this.helper = helper;
        }

        void setHelper(@NonNull PillSwipeHelper helper) {
            this.helper = helper;
        }

        @Override public boolean dispatchKeyEvent(KeyEvent event) { return delegate.dispatchKeyEvent(event); }
        @Override public boolean dispatchKeyShortcutEvent(KeyEvent event) { return delegate.dispatchKeyShortcutEvent(event); }
        @Override public boolean dispatchTouchEvent(MotionEvent event) { return helper.onDispatchTouchEvent(event, delegate); }
        @Override public boolean dispatchTrackballEvent(MotionEvent event) { return delegate.dispatchTrackballEvent(event); }
        @Override public boolean dispatchGenericMotionEvent(MotionEvent event) { return delegate.dispatchGenericMotionEvent(event); }
        @Override public boolean dispatchPopulateAccessibilityEvent(AccessibilityEvent event) { return delegate.dispatchPopulateAccessibilityEvent(event); }
        @Nullable @Override public View onCreatePanelView(int featureId) { return delegate.onCreatePanelView(featureId); }
        @Override public boolean onCreatePanelMenu(int featureId, @NonNull Menu menu) { return delegate.onCreatePanelMenu(featureId, menu); }
        @Override public boolean onPreparePanel(int featureId, @Nullable View view, @NonNull Menu menu) { return delegate.onPreparePanel(featureId, view, menu); }
        @Override public boolean onMenuOpened(int featureId, @NonNull Menu menu) { return delegate.onMenuOpened(featureId, menu); }
        @Override public boolean onMenuItemSelected(int featureId, @NonNull MenuItem item) { return delegate.onMenuItemSelected(featureId, item); }
        @Override public void onWindowAttributesChanged(WindowManager.LayoutParams attrs) { delegate.onWindowAttributesChanged(attrs); }
        @Override public void onContentChanged() { delegate.onContentChanged(); }
        @Override public void onWindowFocusChanged(boolean hasFocus) { delegate.onWindowFocusChanged(hasFocus); }
        @Override public void onAttachedToWindow() { delegate.onAttachedToWindow(); }
        @Override public void onDetachedFromWindow() { delegate.onDetachedFromWindow(); }
        @Override public void onPanelClosed(int featureId, @NonNull Menu menu) { delegate.onPanelClosed(featureId, menu); }
        @Override public boolean onSearchRequested() { return delegate.onSearchRequested(); }
        @Override public boolean onSearchRequested(SearchEvent searchEvent) { return delegate.onSearchRequested(searchEvent); }
        @Nullable @Override public ActionMode onWindowStartingActionMode(ActionMode.Callback callback) { return delegate.onWindowStartingActionMode(callback); }
        @Nullable @Override public ActionMode onWindowStartingActionMode(ActionMode.Callback callback, int type) { return delegate.onWindowStartingActionMode(callback, type); }
        @Override public void onActionModeStarted(ActionMode mode) { delegate.onActionModeStarted(mode); }
        @Override public void onActionModeFinished(ActionMode mode) { delegate.onActionModeFinished(mode); }
        @Override public void onProvideKeyboardShortcuts(List<KeyboardShortcutGroup> data, @Nullable Menu menu, int deviceId) { delegate.onProvideKeyboardShortcuts(data, menu, deviceId); }
        @Override public void onPointerCaptureChanged(boolean hasCapture) { delegate.onPointerCaptureChanged(hasCapture); }
    }
}
