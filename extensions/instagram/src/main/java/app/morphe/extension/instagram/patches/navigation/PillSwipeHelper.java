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
import android.os.Build;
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
import android.view.animation.AnimationUtils;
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
 * Unified liquid-glass selection bubble & iOS-style horizontal swipe controller for the navigation
 * bar:
 * <ul>
 *   <li>Animates the single active-tab bubble with a damped spring and subtle liquid swell & stretch
 *       both on tab taps and after releasing a pill swipe (no duplicate static bubble).</li>
 *   <li>Clamps the indicator track to the actual tab strip above any system navigation bar inset
 *       so fixed (non-floating) bars never spill an oversized bubble onto Android's nav buttons.</li>
 * </ul>
 */
final class PillSwipeHelper {
    private static final float HORIZONTAL_BIAS = 1.15f;
    private static final float VERTICAL_HIT_SLOP_DP = 6f;
    private static final float PILL_INSET_DP = 4f;
    private static final float MAX_TRACK_HEIGHT_DP = 48f;
    private static final float FIXED_BUBBLE_GROW_DP = 2f;
    private static final long FADE_OUT_MS = 160L;
    private static final float MAGNET_PULL = 0.22f;

    /** Spring timing matching iOS fluid tab-capsule settle (~5.5% overshoot). */
    static final long SPRING_MS = 520L;
    static final double SPRING_SPEED = 2.0 * Math.PI / 0.38;
    static final double SPRING_DAMPING = 0.68;
    static final float BUBBLE_SWELL = 0.08f;
    static final float STRETCH_SHARE = 0.16f;

    private final WeakReference<Activity> activityRef;
    private final View decor;
    private final float density;
    private final float fillWidthRatio;
    private final int touchSlop;
    private final int[] decorLocation = new int[2];
    private final int[] barLocation = new int[2];
    private final Rect trackRect = new Rect();
    private final RectF bubbleRect = new RectF();
    private final List<View> trackedTabs = new ArrayList<>();
    private final List<View> drawTabs = new ArrayList<>();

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

    // Animated single-bubble state (horizontal left/right & swell scale).
    private float fromLeft = Float.NaN;
    private float fromRight = Float.NaN;
    private float toLeft = Float.NaN;
    private float toRight = Float.NaN;
    private float nowLeft = Float.NaN;
    private float nowRight = Float.NaN;
    private float fromSwell = 0f;
    private float nowSwell = 0f;
    private long springStartMs = -SPRING_MS;
    private float fadeOutAlpha = 0f;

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
        clearBubbleVisuals();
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
        if (this.bar != bar) {
            fromLeft = fromRight = toLeft = toRight = nowLeft = nowRight = Float.NaN;
            nowSwell = fromSwell = 0f;
        }
        this.bar = bar;
        this.glass = glass;
    }

    /**
     * Synchronizes the single liquid bubble indicator with the active tab or active drag.
     */
    void syncBubble(@NonNull View currentBar, @NonNull GlassNavigationBar.GlassDrawable currentGlass,
                    boolean persistentBubble) {
        if (!(currentBar instanceof ViewGroup) || currentGlass.shape.isEmpty()) {
            currentGlass.setActiveBubble(null, 0f, false);
            return;
        }
        computeTrackBounds(currentBar, currentGlass.shape, currentGlass.floating, density, trackRect);
        if (trackRect.isEmpty()) {
            currentGlass.setActiveBubble(null, 0f, false);
            return;
        }

        if (scrubbing) {
            currentGlass.setActiveBubble(bubbleRect, 1f, true);
            return;
        }

        if (!persistentBubble && fadeOutAlpha <= 0f) {
            currentGlass.setActiveBubble(null, 0f, false);
            return;
        }

        drawTabs.clear();
        collectTabsInto((ViewGroup) currentBar, fillWidthRatio, drawTabs);
        View selected = null;
        for (int i = 0; i < drawTabs.size(); i++) {
            View tab = drawTabs.get(i);
            if (isTabSelected(tab)) {
                selected = tab;
                break;
            }
        }
        if (selected == null) {
            if (!persistentBubble && fadeOutAlpha > 0f && !bubbleRect.isEmpty()) {
                currentGlass.setActiveBubble(bubbleRect, fadeOutAlpha, true);
            } else {
                currentGlass.setActiveBubble(null, 0f, false);
            }
            return;
        }

        float insetPx = PILL_INSET_DP * density;
        targetTabBounds(selected, trackRect, insetPx, bubbleRect);
        float targetLeft = bubbleRect.left;
        float targetRight = bubbleRect.right;

        long now = AnimationUtils.currentAnimationTimeMillis();
        if (Float.isNaN(fromLeft)) {
            fromLeft = nowLeft = toLeft = targetLeft;
            fromRight = nowRight = toRight = targetRight;
            springStartMs = now - SPRING_MS;
            fromSwell = nowSwell = 0f;
        } else if (Math.abs(targetLeft - toLeft) > 0.75f || Math.abs(targetRight - toRight) > 0.75f) {
            fromLeft = Float.isNaN(nowLeft) ? toLeft : nowLeft;
            fromRight = Float.isNaN(nowRight) ? toRight : nowRight;
            toLeft = targetLeft;
            toRight = targetRight;
            springStartMs = animationsOn() ? now : now - SPRING_MS;
            fromSwell = nowSwell;
        }

        long elapsed = now - springStartMs;
        float progress = springProgress(elapsed);
        float swell = swellFactor(elapsed, fromSwell);
        nowSwell = swell;

        nowLeft = fromLeft + (toLeft - fromLeft) * progress;
        nowRight = fromRight + (toRight - fromRight) * progress;

        float stretch = stretchShare(progress);
        if (stretch > 0f) {
            float delta = Math.abs(toLeft - fromLeft);
            if (toLeft >= fromLeft) {
                nowRight += delta * stretch;
                nowLeft -= delta * (stretch * 0.25f);
            } else {
                nowLeft -= delta * stretch;
                nowRight += delta * (stretch * 0.25f);
            }
        }

        float minLeft = trackRect.left + insetPx;
        float maxRight = trackRect.right - insetPx;
        float clampedLeft = Math.max(minLeft, nowLeft);
        float clampedRight = Math.min(maxRight, Math.max(clampedLeft + 2f, nowRight));

        float baseTop = trackRect.top + insetPx;
        float baseBottom = Math.max(baseTop + 2f, trackRect.bottom - insetPx);
        float halfH = (baseBottom - baseTop) / 2f;
        float extraV = halfH * BUBBLE_SWELL * swell;
        float extraH = Math.min(insetPx * 0.65f, extraV * 1.15f);

        bubbleRect.set(
                Math.max(trackRect.left + 1f, clampedLeft - extraH),
                Math.max(trackRect.top + 1f, baseTop - extraV),
                Math.min(trackRect.right - 1f, clampedRight + extraH),
                Math.min(trackRect.bottom - 1f, baseBottom + extraV)
        );

        float alpha = persistentBubble ? 1f : fadeOutAlpha;
        currentGlass.setActiveBubble(bubbleRect, alpha, !persistentBubble || elapsed < SPRING_MS);
        if (elapsed < SPRING_MS) {
            currentBar.postInvalidateOnAnimation();
        }
    }

    boolean onDispatchTouchEvent(MotionEvent ev, Window.Callback delegate) {
        if (forwardingSyntheticCancel || ev == null) {
            return delegate.dispatchTouchEvent(ev);
        }
        if (!Pref.glassNavigationBar() || !Pref.glassNavigationBarSwipe()) {
            if (scrubbing || armed) {
                clearBubbleVisuals();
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
            clearBubbleVisuals();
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
        computeTrackBounds(currentBar, currentGlass.shape, currentGlass.floating, density, trackRect);
        if (trackRect.isEmpty()) return;

        decor.getLocationInWindow(decorLocation);
        currentBar.getLocationInWindow(barLocation);
        int offsetX = barLocation[0] - decorLocation[0];
        int offsetY = barLocation[1] - decorLocation[1];
        float localX = ev.getX() - offsetX;
        float localY = ev.getY() - offsetY;
        float padY = VERTICAL_HIT_SLOP_DP * density;

        // Keep top boundary strict so Reels seekbars sitting 1px above the navbar are never stolen.
        if (localX < trackRect.left || localX > trackRect.right
                || localY < trackRect.top || localY > trackRect.bottom + padY) {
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

        computeTrackBounds(currentBar, currentGlass.shape, currentGlass.floating, density, trackRect);
        if (trackRect.isEmpty()) return;

        float localX = windowX - barOffsetX;
        View target = tabAtX(trackedTabs, localX);
        if (target != hoveredTab) {
            if (hoveredTab != null) {
                currentBar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
            hoveredTab = target;
        }
        float insetPx = PILL_INSET_DP * density;
        computeScrubRect(trackedTabs, trackRect, localX, insetPx, bubbleRect);

        // Apply subtle liquid swell while dragging across tabs.
        float extraV = (bubbleRect.height() / 2f) * BUBBLE_SWELL;
        float extraH = Math.min(insetPx * 0.65f, extraV * 1.15f);
        bubbleRect.set(
                Math.max(trackRect.left + 1f, bubbleRect.left - extraH),
                Math.max(trackRect.top + 1f, bubbleRect.top - extraV),
                Math.min(trackRect.right - 1f, bubbleRect.right + extraH),
                Math.min(trackRect.bottom - 1f, bubbleRect.bottom + extraV)
        );
        nowLeft = bubbleRect.left;
        nowRight = bubbleRect.right;
        nowSwell = 1f;
        fadeOutAlpha = 1f;
        currentGlass.setActiveBubble(bubbleRect, 1f, true);
        currentBar.invalidate();
    }

    private void finishScrub(boolean commit, float windowX) {
        View currentBar = bar;
        View target = null;
        if (commit && currentBar != null && trackedTabs.size() >= 2) {
            target = tabAtX(trackedTabs, windowX - barOffsetX);
            if (target != null && !isTabSelected(target)) {
                View clickable = findClickable(target);
                if (clickable != null) {
                    clickable.performClick();
                }
            }
        }
        // Seed the spring directly from where the finger left the bubble so it settles smoothly.
        long now = AnimationUtils.currentAnimationTimeMillis();
        if (!bubbleRect.isEmpty()) {
            fromLeft = bubbleRect.left;
            fromRight = bubbleRect.right;
            nowLeft = fromLeft;
            nowRight = fromRight;
            fromSwell = 1f;
            springStartMs = animationsOn() ? now : now - SPRING_MS;
            if (target != null && !trackRect.isEmpty()) {
                RectF dest = new RectF();
                targetTabBounds(target, trackRect, PILL_INSET_DP * density, dest);
                toLeft = dest.left;
                toRight = dest.right;
            }
        }
        clearGesture();
        if (Pref.glassNavigationBarBubble()) {
            if (currentBar != null) currentBar.postInvalidateOnAnimation();
        } else {
            fadeOutScrubVisuals();
        }
    }

    private void fadeOutScrubVisuals() {
        cancelFade();
        View currentBar = bar;
        GlassNavigationBar.GlassDrawable currentGlass = glass;
        if (currentBar == null || currentGlass == null || bubbleRect.isEmpty()) {
            clearBubbleVisuals();
            return;
        }
        ValueAnimator animator = ValueAnimator.ofFloat(1f, 0f);
        animator.setDuration(FADE_OUT_MS);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(anim -> {
            GlassNavigationBar.GlassDrawable g = glass;
            View b = bar;
            if (g == null || b == null) return;
            fadeOutAlpha = (float) anim.getAnimatedValue();
            g.setActiveBubble(bubbleRect, fadeOutAlpha, true);
            b.invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                fadeAnimator = null;
                clearBubbleVisuals();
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

    private void clearBubbleVisuals() {
        fadeOutAlpha = 0f;
        if (glass != null && !Pref.glassNavigationBarBubble()) {
            glass.setActiveBubble(null, 0f, false);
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

    /**
     * Damped spring curve from 0 to 1 with a subtle ~5.5% overshoot at {@code SPRING_DAMPING = 0.68},
     * settling cleanly to 1.0 by {@link #SPRING_MS}.
     */
    static float springProgress(long elapsedMs) {
        if (elapsedMs <= 0L) return 0f;
        if (elapsedMs >= SPRING_MS) return 1f;
        double t = elapsedMs / 1000.0;
        double fade = SPRING_DAMPING * SPRING_SPEED;
        double swing = SPRING_SPEED * Math.sqrt(1.0 - SPRING_DAMPING * SPRING_DAMPING);
        return (float) (1.0 - Math.exp(-fade * t) * (Math.cos(swing * t) + (fade / swing) * Math.sin(swing * t)));
    }

    /** Subtle mid-flight vertical/horizontal swell (0..1) that peaks mid-slide and eases to 0. */
    static float swellFactor(long elapsedMs, float startSwell) {
        if (elapsedMs <= 0L) return startSwell;
        if (elapsedMs >= SPRING_MS) return 0f;
        float t = elapsedMs / (float) SPRING_MS;
        float flight = (float) Math.sin(Math.PI * Math.min(1f, t * 1.35f));
        float decay = startSwell * (1f - t);
        return Math.max(decay, Math.max(0f, flight));
    }

    /** Subtle leading-edge liquid elongation while transitioning between tabs. */
    static float stretchShare(float progress) {
        if (progress <= 0f || progress >= 1f) return 0f;
        return STRETCH_SHARE * (float) Math.sin(Math.PI * progress);
    }

    /**
     * Computes the track bounds for the active/swipe bubble inside {@code bar} & {@code glassShape}.
     * In non-floating mode, excludes {@code bar.getPaddingBottom()} and clamps vertically around the
     * actual tab children so the bubble never bleeds into Android's 3-button or gesture nav bar.
     */
    static void computeTrackBounds(@NonNull View bar, @NonNull Rect glassShape, boolean floating,
                                   float density, @NonNull Rect out) {
        if (glassShape.isEmpty()) {
            out.setEmpty();
            return;
        }
        if (floating) {
            out.set(glassShape);
            return;
        }
        int safeBottom = bar.getHeight() > 0
                ? Math.min(glassShape.bottom, bar.getHeight() - Math.max(0, bar.getPaddingBottom()))
                : glassShape.bottom;
        int safeTop = Math.min(glassShape.top, safeBottom);
        int top = safeTop;
        int bottom = safeBottom;

        if (bar instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) bar;
            int minTabTop = Integer.MAX_VALUE;
            int maxTabBottom = Integer.MIN_VALUE;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE || child.getHeight() <= 0) continue;
                if (bar.getWidth() > 0 && child.getWidth() >= bar.getWidth() * 0.94f) continue;
                int cTop = Math.round(child.getTop() + child.getTranslationY());
                int cBottom = Math.round(child.getBottom() + child.getTranslationY());
                if (cTop < minTabTop) minTabTop = cTop;
                if (cBottom > maxTabBottom) maxTabBottom = cBottom;
            }
            if (minTabTop < maxTabBottom) {
                top = Math.max(safeTop, minTabTop);
                bottom = Math.min(safeBottom, maxTabBottom);
            }
        }
        int maxHeight = Math.max(Math.round(MAX_TRACK_HEIGHT_DP * density), Math.round(24f * density));
        if (bottom - top > maxHeight) {
            int mid = (top + bottom) / 2;
            top = mid - maxHeight / 2;
            bottom = top + maxHeight;
        }
        if (bottom <= top) {
            out.set(glassShape);
        } else {
            out.set(glassShape.left, top, glassShape.right, bottom);
        }
    }

    private void targetTabBounds(@NonNull View tab, @NonNull Rect track, float insetPx, @NonNull RectF out) {
        float grow = FIXED_BUBBLE_GROW_DP * density;
        float minLeft = track.left + insetPx;
        float maxRight = track.right - insetPx;
        float centerX = tabCenterX(tab);
        float pillW = tab.getWidth() > 0
                ? Math.max(track.height() * 1.15f, tab.getWidth() - insetPx + grow)
                : Math.max(track.height() * 1.15f, (float) track.width() / Math.max(1, drawTabs.size()));
        float halfW = Math.min(pillW / 2f, Math.max(1f, (maxRight - minLeft) / 2f));
        float left = Math.max(minLeft, Math.min(maxRight - halfW * 2f, centerX - halfW));
        float right = Math.min(maxRight, left + halfW * 2f);
        float top = track.top + insetPx;
        float bottom = Math.max(top + 2f, track.bottom - insetPx);
        out.set(left, top, right, bottom);
    }

    @NonNull
    static List<View> collectTabsSorted(@NonNull ViewGroup bar, float fillWidthRatio) {
        List<View> tabs = new ArrayList<>();
        collectTabsInto(bar, fillWidthRatio, tabs);
        return tabs;
    }

    private static void collectTabsInto(@NonNull ViewGroup bar, float fillWidthRatio, @NonNull List<View> tabs) {
        int barWidth = bar.getWidth();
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

    private static boolean animationsOn() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? ValueAnimator.areAnimatorsEnabled()
                : true;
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
