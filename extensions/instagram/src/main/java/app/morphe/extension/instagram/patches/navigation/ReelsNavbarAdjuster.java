/*
 * Copyright (C) 2026 Melo contributors
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.morphe.extension.instagram.patches.navigation;

import android.graphics.Rect;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;

/**
 * Coordinates the Reels viewer and its seek bar with the floating glass navigation bar (iOS style):
 * aligns {@code layout_container_main} / {@code root_clips_layout} cleanly to stop right above the
 * floating pill (1px clearance when edge highlight is enabled, 0px otherwise) and clamps
 * {@code clips_expanded_touch_view} so scrubber touches never sink into or collide with navbar swipe.
 */
final class ReelsNavbarAdjuster {
    private static final float MIN_SEEKBAR_TOUCH_HEIGHT_DP = 40f;
    private static final float MAX_SEEKBAR_TOUCH_HEIGHT_DP = 64f;
    private static final float CAPTION_OVERLAP_DP = 6f;

    private static final int IDLE_SCAN_INTERVAL = 24;
    private static final int ACTIVE_SCAN_INTERVAL = 16;

    private final View decor;
    private final int containerMainId;
    private final int rootClipsId;
    private final int touchStripId;
    private final int captionId;
    private final int clipsTabId;

    private final Map<View, ContainerMarginState> marginedContainers = new WeakHashMap<>();
    private final Map<View, Integer> marginedViewers = new WeakHashMap<>();
    private final Map<View, Float> translatedViews = new WeakHashMap<>();
    private final Map<View, Integer> expandedTouchHeights = new WeakHashMap<>();
    private final List<View> scratchViewers = new ArrayList<>();
    private final int[] location = new int[2];

    private WeakReference<View> clipsTabRef = new WeakReference<>(null);
    private WeakReference<View> containerMainRef = new WeakReference<>(null);
    private WeakReference<View> touchStripRef = new WeakReference<>(null);
    private WeakReference<View> captionRef = new WeakReference<>(null);
    private WeakReference<View> viewerRef = new WeakReference<>(null);
    private int scanTick;

    private static final class ContainerMarginState {
        final int originalBottomMargin;
        int appliedBottomMargin;

        ContainerMarginState(int originalBottomMargin, int appliedBottomMargin) {
            this.originalBottomMargin = originalBottomMargin;
            this.appliedBottomMargin = appliedBottomMargin;
        }
    }

    ReelsNavbarAdjuster(@NonNull View decor) {
        this.decor = decor;
        this.containerMainId = id("layout_container_main");
        this.rootClipsId = id("root_clips_layout");
        this.touchStripId = id("clips_expanded_touch_view");
        this.captionId = id("clips_caption_component");
        this.clipsTabId = id("clips_tab");
    }

    /**
     * Pure height helper: computes expanded vertical touch area height for
     * {@code clips_expanded_touch_view} extending upward toward {@code captionBottomY}.
     */
    static int computeExpandedTouchHeightPx(
            int originalHeightPx,
            int minHeightPx,
            int maxHeightPx,
            int captionBottomY,
            int stripBottomY,
            int captionOverlapPx) {
        int desired = minHeightPx;
        if (captionBottomY > 0 && captionBottomY < stripBottomY) {
            desired = Math.max(minHeightPx, (stripBottomY - captionBottomY) + captionOverlapPx);
        }
        desired = Math.min(maxHeightPx, desired);
        return Math.max(originalHeightPx, desired);
    }

    private static int id(String name) {
        return ResourceUtils.getIdentifier(ResourceType.ID, name);
    }

    /**
     * Pure margin helper: returns the bottom margin needed on a viewer whose parent ends at
     * {@code parentBottomY} so it stops cleanly at {@code targetBottomY}.
     */
    static int computeClearanceMargin(int parentBottomY, int targetBottomY) {
        return Math.max(0, parentBottomY - targetBottomY);
    }

    /**
     * Returns 1px clearance only when floating glass and edge highlight are both active;
     * otherwise 0px so the seek bar stays at its exact default spot.
     */
    static int computeClearancePx(boolean floating, boolean edgeHighlight) {
        return (floating && edgeHighlight) ? 1 : 0;
    }

    /**
     * Pure translation helper: returns the negative Y shift needed so a view with unshifted
     * bottom {@code baseBottomY} sits cleanly at {@code targetBottomY} (never pushes down).
     */
    static float computeOverlayLiftY(float baseBottomY, float targetBottomY) {
        if (baseBottomY <= targetBottomY) return 0f;
        return targetBottomY - baseBottomY;
    }

    void update(@Nullable View bar, @Nullable Rect pillShape, boolean floating, boolean edgeHighlight) {
        if (bar == null || !bar.isAttachedToWindow() || pillShape == null || pillShape.isEmpty()) {
            reset();
            return;
        }
        boolean barVisible = bar.getVisibility() == View.VISIBLE && bar.getWidth() > 0;
        boolean clipsSelected = isClipsTabSelected(bar);
        boolean keepSlot = barVisible || (floating && clipsSelected);
        int tick = scanTick++;
        if (!floating || !keepSlot) {
            restoreContainers(clipsSelected);
            restoreViewers();
            restoreTranslations();
            expandTouchStripOnly(tick);
            return;
        }
        // On non-Reels tabs with an idle feed, skip full-tree viewer/strip walks when nothing is attached.
        if (!clipsSelected) {
            if (!marginedContainers.isEmpty()) restoreContainers(false);
            if (!marginedViewers.isEmpty()) restoreViewers();
            if (!translatedViews.isEmpty()) restoreTranslations();
            return;
        }

        bar.getLocationInWindow(location);
        int clearancePx = computeClearancePx(true, edgeHighlight);
        int barTopY = location[1] + pillShape.top;
        int targetBottomY = barTopY - clearancePx;

        collectVisibleViewers(tick);
        if (!scratchViewers.isEmpty()) {
            alignContainerToPillTop(targetBottomY);
        } else {
            restoreContainers(false);
        }

        for (int i = 0; i < scratchViewers.size(); i++) {
            View viewer = scratchViewers.get(i);
            ViewParent vp = viewer.getParent();
            if (!(vp instanceof View)) continue;
            View parent = (View) vp;
            parent.getLocationInWindow(location);
            int parentBottomY = location[1] + parent.getHeight();
            int margin = computeClearanceMargin(parentBottomY, targetBottomY);
            applyBottomMargin(viewer, margin);
        }
        clampTouchStrip(targetBottomY, tick);
    }

    /**
     * Expands {@code clips_expanded_touch_view} upward toward captions even when the floating pill
     * adjustment is inactive (e.g. default navigation bar mode).
     */
    void expandTouchStripOnly() {
        expandTouchStripOnly(scanTick++);
    }

    private void expandTouchStripOnly(int tick) {
        if (touchStripId == 0) return;
        View strip = resolveTouchStrip(tick);
        if (strip == null || strip.getVisibility() != View.VISIBLE) {
            return;
        }
        float baseBottom = unshiftedBottomY(strip);
        expandTouchStripHeight(strip, Math.round(baseBottom), tick);
    }

    void reset() {
        restoreContainers(false);
        restoreViewers();
        restoreTranslations();
        restoreTouchStripHeights();
    }

    private boolean isClipsTabSelected(View bar) {
        if (clipsTabId == 0 || !(bar instanceof ViewGroup)) return false;
        View tab = clipsTabRef.get();
        if (tab == null || !tab.isAttachedToWindow()) {
            tab = bar.findViewById(clipsTabId);
            clipsTabRef = new WeakReference<>(tab);
        }
        return tab != null && tab.isSelected();
    }

    private void collectVisibleViewers(int tick) {
        scratchViewers.clear();
        if (rootClipsId == 0) return;
        View cached = viewerRef.get();
        if (cached != null && cached.isAttachedToWindow() && cached.isShown()
                && (tick % ACTIVE_SCAN_INTERVAL) != 0) {
            scratchViewers.add(cached);
            return;
        }
        collectById(decor, rootClipsId, scratchViewers);
        viewerRef = new WeakReference<>(scratchViewers.isEmpty() ? null : scratchViewers.get(0));
    }

    private static void collectById(View view, int targetId, List<View> out) {
        if (view.getVisibility() != View.VISIBLE) return;
        if (view.getId() == targetId) {
            out.add(view);
            return;
        }
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            collectById(group.getChildAt(i), targetId, out);
        }
    }

    private void alignContainerToPillTop(int targetBottomY) {
        if (containerMainId == 0) return;
        View container = containerMainRef.get();
        if (container == null || !container.isAttachedToWindow()) {
            container = decor.findViewById(containerMainId);
            containerMainRef = new WeakReference<>(container);
        }
        if (container == null) return;
        ViewParent vp = container.getParent();
        if (!(vp instanceof View)) return;
        ViewGroup.LayoutParams lp = container.getLayoutParams();
        if (!(lp instanceof ViewGroup.MarginLayoutParams)) return;

        View parent = (View) vp;
        parent.getLocationInWindow(location);
        int parentBottomY = location[1] + parent.getHeight();
        int desiredMargin = computeClearanceMargin(parentBottomY, targetBottomY);

        ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
        ContainerMarginState state = marginedContainers.get(container);
        if (state == null) {
            if (mlp.bottomMargin == 0) {
                return;
            }
            state = new ContainerMarginState(mlp.bottomMargin, mlp.bottomMargin);
            marginedContainers.put(container, state);
        }
        if (mlp.bottomMargin != desiredMargin) {
            mlp.bottomMargin = desiredMargin;
            state.appliedBottomMargin = desiredMargin;
            container.setLayoutParams(mlp);
        }
    }

    private void restoreContainers(boolean restorePreviousMargin) {
        if (marginedContainers.isEmpty()) return;
        List<View> containers = new ArrayList<>(marginedContainers.keySet());
        for (int i = 0; i < containers.size(); i++) {
            View container = containers.get(i);
            ContainerMarginState state = marginedContainers.remove(container);
            if (!restorePreviousMargin || container == null || state == null) continue;
            ViewGroup.LayoutParams lp = container.getLayoutParams();
            if (lp instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
                if (mlp.bottomMargin == state.appliedBottomMargin) {
                    mlp.bottomMargin = state.originalBottomMargin;
                    container.setLayoutParams(mlp);
                }
            }
        }
    }

    @Nullable
    private View resolveTouchStrip(int tick) {
        View cached = touchStripRef.get();
        if (cached != null && cached.isAttachedToWindow()) {
            return cached;
        }
        if ((tick % IDLE_SCAN_INTERVAL) != 0) {
            return null;
        }
        View found = decor.findViewById(touchStripId);
        touchStripRef = new WeakReference<>(found);
        return found;
    }

    private void clampTouchStrip(int maxBottomY, int tick) {
        if (touchStripId == 0) return;
        View strip = touchStripRef.get();
        if (strip == null || !strip.isAttachedToWindow()) {
            strip = decor.findViewById(touchStripId);
            touchStripRef = new WeakReference<>(strip);
        }
        if (strip == null || strip.getVisibility() != View.VISIBLE) {
            return;
        }
        float baseBottom = unshiftedBottomY(strip);
        float shift = computeOverlayLiftY(baseBottom, maxBottomY);
        applyTranslationY(strip, shift);
        int effectiveBottomY = Math.round(baseBottom + shift);
        expandTouchStripHeight(strip, effectiveBottomY, tick);
    }

    private void expandTouchStripHeight(@NonNull View strip, int effectiveBottomY, int tick) {
        ViewGroup.LayoutParams lp = strip.getLayoutParams();
        if (lp == null || lp.height <= 0) return;
        // Expanding height only keeps the seekbar bottom fixed when anchored at bottom.
        if (lp instanceof FrameLayout.LayoutParams) {
            int verticalGravity = ((FrameLayout.LayoutParams) lp).gravity & Gravity.VERTICAL_GRAVITY_MASK;
            if (verticalGravity != Gravity.BOTTOM) {
                return;
            }
        } else {
            return;
        }

        Integer originalHeight = expandedTouchHeights.get(strip);
        if (originalHeight == null) {
            originalHeight = lp.height;
            expandedTouchHeights.put(strip, originalHeight);
        }

        float density = strip.getResources().getDisplayMetrics().density;
        int minPx = Math.round(MIN_SEEKBAR_TOUCH_HEIGHT_DP * density);
        int maxPx = Math.round(MAX_SEEKBAR_TOUCH_HEIGHT_DP * density);
        int overlapPx = Math.round(CAPTION_OVERLAP_DP * density);
        int captionBottomY = findVisibleCaptionBottomY(effectiveBottomY, tick);
        int targetHeight = computeExpandedTouchHeightPx(
                originalHeight, minPx, maxPx, captionBottomY, effectiveBottomY, overlapPx);
        if (lp.height != targetHeight) {
            lp.height = targetHeight;
            strip.setLayoutParams(lp);
        }
    }

    private int findVisibleCaptionBottomY(int stripBottomY, int tick) {
        if (captionId == 0) return -1;
        View cached = captionRef.get();
        if (cached != null && cached.isAttachedToWindow() && cached.isShown()
                && cached.getHeight() > 0 && (tick % ACTIVE_SCAN_INTERVAL) != 0) {
            cached.getLocationInWindow(location);
            int decorW = decor.getWidth();
            int cx = location[0] + cached.getWidth() / 2;
            if (decorW <= 0 || (cx >= 0 && cx <= decorW)) {
                int bottomY = location[1] + cached.getHeight();
                if (bottomY < stripBottomY) {
                    return bottomY;
                }
            }
        }
        scratchViewers.clear();
        collectById(decor, captionId, scratchViewers);
        int decorW = decor.getWidth();
        int bestBottom = -1;
        View bestCaption = null;
        for (int i = 0; i < scratchViewers.size(); i++) {
            View caption = scratchViewers.get(i);
            if (!caption.isShown() || caption.getHeight() <= 0) continue;
            caption.getLocationInWindow(location);
            int cx = location[0] + caption.getWidth() / 2;
            if (decorW > 0 && (cx < 0 || cx > decorW)) continue;
            int bottomY = location[1] + caption.getHeight();
            if (bottomY < stripBottomY && bottomY > bestBottom) {
                bestBottom = bottomY;
                bestCaption = caption;
            }
        }
        scratchViewers.clear();
        captionRef = new WeakReference<>(bestCaption);
        return bestBottom;
    }

    private void restoreTouchStripHeights() {
        if (expandedTouchHeights.isEmpty()) return;
        List<View> views = new ArrayList<>(expandedTouchHeights.keySet());
        for (int i = 0; i < views.size(); i++) {
            View strip = views.get(i);
            Integer originalHeight = expandedTouchHeights.remove(strip);
            if (strip == null || originalHeight == null) continue;
            ViewGroup.LayoutParams lp = strip.getLayoutParams();
            if (lp != null && lp.height != originalHeight) {
                lp.height = originalHeight;
                strip.setLayoutParams(lp);
            }
        }
    }

    private float unshiftedBottomY(View view) {
        view.getLocationInWindow(location);
        float applied = 0f;
        View cur = view;
        while (cur != null) {
            Float delta = translatedViews.get(cur);
            if (delta != null) applied += delta;
            if (cur == decor) break;
            ViewParent parent = cur.getParent();
            cur = parent instanceof View ? (View) parent : null;
        }
        return location[1] + view.getHeight() - applied;
    }

    private void applyBottomMargin(View viewer, int margin) {
        ViewGroup.LayoutParams lp = viewer.getLayoutParams();
        if (!(lp instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
        Integer previous = marginedViewers.get(viewer);
        if (mlp.bottomMargin != 0 && (previous == null || mlp.bottomMargin != previous)) {
            return;
        }
        if (mlp.bottomMargin != margin) {
            mlp.bottomMargin = margin;
            viewer.setLayoutParams(mlp);
        }
        if (margin == 0) marginedViewers.remove(viewer);
        else marginedViewers.put(viewer, margin);
    }

    private void applyTranslationY(View view, float targetTranslation) {
        Float previous = translatedViews.get(view);
        float current = view.getTranslationY();
        if (Math.abs(current) > 0.5f && (previous == null || Math.abs(current - previous) > 1.5f)) {
            return;
        }
        if (Math.abs(current - targetTranslation) > 0.25f) {
            view.setTranslationY(targetTranslation);
        }
        if (Math.abs(targetTranslation) <= 0.25f) {
            translatedViews.remove(view);
        } else {
            translatedViews.put(view, targetTranslation);
        }
    }

    private void restoreViewers() {
        if (marginedViewers.isEmpty()) return;
        List<View> views = new ArrayList<>(marginedViewers.keySet());
        for (int i = 0; i < views.size(); i++) {
            View viewer = views.get(i);
            Integer previous = marginedViewers.remove(viewer);
            if (viewer == null || previous == null) continue;
            ViewGroup.LayoutParams lp = viewer.getLayoutParams();
            if (lp instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
                if (mlp.bottomMargin == previous) {
                    mlp.bottomMargin = 0;
                    viewer.setLayoutParams(mlp);
                }
            }
        }
    }

    private void restoreTranslations() {
        if (translatedViews.isEmpty()) return;
        List<View> views = new ArrayList<>(translatedViews.keySet());
        for (int i = 0; i < views.size(); i++) {
            View view = views.get(i);
            if (view == null) continue;
            Float previous = translatedViews.remove(view);
            if (previous != null && Math.abs(view.getTranslationY() - previous) <= 1.5f) {
                view.setTranslationY(0f);
            }
        }
    }
}
