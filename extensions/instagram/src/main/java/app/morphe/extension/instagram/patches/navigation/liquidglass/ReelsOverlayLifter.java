/*
 * Copyright 2026 Melo contributors.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package app.morphe.extension.instagram.patches.navigation.liquidglass;

import android.content.Context;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.instagram.patches.reels.ReelSeekTouch;

/**
 * Keeps Reels bottom controls (captions, UFI actions, legibility gradient, and seekbar) lifted
 * cleanly above the floating Liquid Glass pill when {@code Blur under Reels} extends the Reels
 * container behind the navbar.
 *
 * <p>Uses {@link View#setTranslationY(float)} strictly on bottom overlay views (never touching
 * {@code clips_viewer_video_layout}, pause/mute controls, layout bounds, or {@code scrollY}) and
 * resets lifts immediately while comments or bottom sheets shrink the video.
 */
public final class ReelsOverlayLifter {
    private static final float GAP_ABOVE_PILL_DP = 4f;
    private static final float SCALE_EPSILON = 0.99f;
    private static final float TRANSLATION_EPSILON = 4f;

    private static final Map<View, Float> PAGE_LIFTS = new WeakHashMap<>();
    private static final Map<View, Boolean> LIFTED_TARGETS = new WeakHashMap<>();

    private final View root;
    private final float density;
    private final int pagerId;
    private final int videoLayoutId;
    private final int infoId;
    private final int ufiId;
    private final int gradientId;
    private final int scrubberId;
    private final int pauseMuteId;
    private final int bottomSheetId;
    private final int expandedTouchId;

    private final int[] location = new int[2];
    private final WeakHashMap<View, PageCache> pageCaches = new WeakHashMap<>();
    private final WeakHashMap<View, Boolean> trackedTargets = new WeakHashMap<>();
    private WeakReference<ViewGroup> pagerRef;

    private static final class PageCache {
        int childCount = -1;
        @Nullable View videoLayout;
        @Nullable View pauseMute;
        @Nullable View infoTarget;
        @Nullable View ufiTarget;
        @Nullable View sharedInfoHost;
        @Nullable View scrubberHost;
        @Nullable View gradient;
        @Nullable View expandedTouch;

        boolean needsRefresh(View page) {
            if (page instanceof ViewGroup && ((ViewGroup) page).getChildCount() != childCount) {
                return true;
            }
            if (isDetached(videoLayout) || isDetached(pauseMute)
                    || isDetached(infoTarget) || isDetached(ufiTarget)
                    || isDetached(sharedInfoHost) || isDetached(scrubberHost)
                    || isDetached(gradient) || isDetached(expandedTouch)) {
                return true;
            }
            return (infoTarget == null && sharedInfoHost == null) || scrubberHost == null;
        }

        private static boolean isDetached(@Nullable View v) {
            return v != null && !v.isAttachedToWindow();
        }
    }

    ReelsOverlayLifter(View root, float density) {
        this.root = root;
        this.density = density;
        Context ctx = root.getContext();
        this.pagerId = LiquidGlassNavBar.findId(ctx, "clips_viewer_view_pager");
        this.videoLayoutId = LiquidGlassNavBar.findId(ctx, "clips_viewer_video_layout");
        this.infoId = LiquidGlassNavBar.findId(ctx, "clips_media_info_component");
        this.ufiId = LiquidGlassNavBar.findId(ctx, "clips_ufi_component");
        this.gradientId = LiquidGlassNavBar.findId(ctx, "clips_bottom_legibility_gradient_component");
        this.scrubberId = LiquidGlassNavBar.findId(ctx, "scrubber");
        this.pauseMuteId = LiquidGlassNavBar.findId(ctx, "clips_pause_and_mute_component");
        this.bottomSheetId = LiquidGlassNavBar.findId(ctx, "bottom_sheet_container");
        this.expandedTouchId = LiquidGlassNavBar.findId(ctx, "clips_expanded_touch_view");
    }

    static float computeLiftPx(int pagerBottomInWindow, int pillTopInWindow, int gapAbovePillPx) {
        return Math.max(0f, pagerBottomInWindow - (pillTopInWindow - gapAbovePillPx));
    }

    /**
     * Returns the active overlay lift (in px) affecting {@code child} if it sits on a lifted
     * Reels page and does not already inherit that lift from a translated ancestor.
     */
    public static float liftFor(@Nullable View child) {
        if (child == null) return 0f;
        ViewParent p = child.getParent();
        while (p instanceof View) {
            View v = (View) p;
            if (LIFTED_TARGETS.containsKey(v)) return 0f;
            Float pageLift = PAGE_LIFTS.get(v);
            if (pageLift != null) return pageLift;
            p = v.getParent();
        }
        return 0f;
    }

    void update(boolean active, ViewGroup bar, RectF pill) {
        if (!active || pagerId == 0 || bar == null || pill == null || bar.getHeight() <= 0) {
            resetAll();
            return;
        }
        if (isBottomSheetOpen()) {
            resetAll();
            return;
        }
        ViewGroup pager = findPager();
        if (pager == null || !pager.isShown() || pager.getHeight() <= 0) {
            resetAll();
            return;
        }

        pager.getLocationInWindow(location);
        int pagerBottomInWindow = location[1] + pager.getHeight() - pager.getPaddingBottom();

        bar.getLocationInWindow(location);
        int stableBarTop = location[1] - Math.round(bar.getTranslationY());
        int pillTopInWindow = stableBarTop + Math.round(pill.top);
        int gapPx = Math.round(GAP_ABOVE_PILL_DP * density);

        float liftPx = computeLiftPx(pagerBottomInWindow, pillTopInWindow, gapPx);
        if (liftPx <= 0.5f) {
            resetAll();
            return;
        }

        ViewGroup rv = findPagerRecycler(pager);
        if (rv == null) {
            resetAll();
            return;
        }

        List<View> activePages = new ArrayList<>(rv.getChildCount());
        List<View> activeStrips = new ArrayList<>(2);
        WeakHashMap<View, Boolean> nextTargets = new WeakHashMap<>();

        for (int i = 0; i < rv.getChildCount(); i++) {
            View page = rv.getChildAt(i);
            if (page == null) continue;
            PageCache cache = resolvePage(page);
            if (isVideoShrunk(cache.videoLayout)) {
                clearPageLift(page);
                continue;
            }
            activePages.add(page);
            Float prevPageLift = PAGE_LIFTS.get(page);
            boolean pageLiftChanged = prevPageLift == null || Math.abs(prevPageLift - liftPx) > 0.5f;
            PAGE_LIFTS.put(page, liftPx);

            collectPageTargets(page, cache, nextTargets);
            if (cache.expandedTouch != null && pageLiftChanged) {
                activeStrips.add(cache.expandedTouch);
            }
        }

        Iterator<Map.Entry<View, Float>> pageIt = PAGE_LIFTS.entrySet().iterator();
        while (pageIt.hasNext()) {
            View p = pageIt.next().getKey();
            if (!activePages.contains(p)) {
                pageIt.remove();
            }
        }

        for (View target : new ArrayList<>(trackedTargets.keySet())) {
            if (!nextTargets.containsKey(target)) {
                resetTarget(target);
            }
        }

        for (View target : nextTargets.keySet()) {
            applyTargetLift(target, liftPx);
        }

        for (View strip : activeStrips) {
            ReelSeekTouch.refreshStripPlacement(strip);
        }
    }

    private void clearPageLift(View page) {
        Float removed = PAGE_LIFTS.remove(page);
        PageCache cache = pageCaches.get(page);
        if (removed != null && cache != null && cache.expandedTouch != null) {
            ReelSeekTouch.refreshStripPlacement(cache.expandedTouch);
        }
    }

    private void resetAll() {
        if (!PAGE_LIFTS.isEmpty()) {
            List<View> pages = new ArrayList<>(PAGE_LIFTS.keySet());
            PAGE_LIFTS.clear();
            for (View page : pages) {
                PageCache cache = pageCaches.get(page);
                if (cache != null && cache.expandedTouch != null) {
                    ReelSeekTouch.refreshStripPlacement(cache.expandedTouch);
                }
            }
        }
        if (trackedTargets.isEmpty()) return;
        for (View target : new ArrayList<>(trackedTargets.keySet())) {
            resetTarget(target);
        }
        trackedTargets.clear();
    }

    private void resetTarget(View target) {
        if (target != null && target.getTranslationY() != 0f) {
            target.setTranslationY(0f);
        }
        trackedTargets.remove(target);
        LIFTED_TARGETS.remove(target);
    }

    private void applyTargetLift(View target, float liftPx) {
        float ty = -liftPx;
        if (Math.abs(target.getTranslationY() - ty) > 0.5f) {
            target.setTranslationY(ty);
        }
        trackedTargets.put(target, Boolean.TRUE);
        LIFTED_TARGETS.put(target, Boolean.TRUE);
    }

    private void collectPageTargets(View page, PageCache cache, Map<View, Boolean> out) {
        if (cache.sharedInfoHost != null) {
            addSafeTarget(page, cache.sharedInfoHost, out);
        } else {
            addSafeTarget(page, cache.infoTarget, out);
            addSafeTarget(page, cache.ufiTarget, out);
        }
        addSafeTarget(page, cache.scrubberHost, out);
        addSafeTarget(page, cache.gradient, out);
    }

    private void addSafeTarget(View page, @Nullable View target, Map<View, Boolean> out) {
        if (target == null || target == page || !target.isAttachedToWindow()) return;
        unclipWithinPage(target, page);
        out.put(target, Boolean.TRUE);
    }

    private static void unclipWithinPage(View target, View page) {
        ViewParent p = target.getParent();
        while (p instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) p;
            if (g.getClipChildren()) g.setClipChildren(false);
            if (g.getClipToPadding()) g.setClipToPadding(false);
            if (g == page) break;
            p = g.getParent();
        }
    }

    private PageCache resolvePage(View page) {
        PageCache cache = pageCaches.get(page);
        if (cache == null) {
            cache = new PageCache();
            pageCaches.put(page, cache);
        } else if (!cache.needsRefresh(page)) {
            return cache;
        }
        cache.childCount = page instanceof ViewGroup ? ((ViewGroup) page).getChildCount() : -1;
        cache.videoLayout = videoLayoutId != 0 ? page.findViewById(videoLayoutId) : null;
        cache.pauseMute = pauseMuteId != 0 ? page.findViewById(pauseMuteId) : null;
        View info = infoId != 0 ? page.findViewById(infoId) : null;
        View ufi = ufiId != 0 ? page.findViewById(ufiId) : null;
        View gradient = gradientId != 0 ? page.findViewById(gradientId) : null;
        View scrubber = scrubberId != 0 ? page.findViewById(scrubberId) : null;
        cache.expandedTouch = expandedTouchId != 0 ? page.findViewById(expandedTouchId) : null;

        View excluded1 = cache.videoLayout;
        View excluded2 = cache.pauseMute;

        cache.infoTarget = isCleanTarget(page, info, excluded1, excluded2) ? info : null;
        cache.ufiTarget = isCleanTarget(page, ufi, excluded1, excluded2) ? ufi : null;
        cache.sharedInfoHost = findSharedInfoHost(page, cache.infoTarget, cache.ufiTarget,
                excluded1, excluded2, gradient, scrubber, cache.expandedTouch);

        View scrubberHost = null;
        if (scrubber != null) {
            ViewParent sp = scrubber.getParent();
            if (sp instanceof View && sp != page
                    && isCleanTarget(page, (View) sp, excluded1, excluded2)
                    && !contains((View) sp, info)
                    && !contains((View) sp, ufi)) {
                scrubberHost = (View) sp;
            } else if (isCleanTarget(page, scrubber, excluded1, excluded2)) {
                scrubberHost = scrubber;
            }
        }
        cache.scrubberHost = scrubberHost;
        cache.gradient = isCleanTarget(page, gradient, excluded1, excluded2)
                && !contains(gradient, info) && !contains(gradient, ufi)
                ? gradient : null;
        return cache;
    }

    @Nullable
    private static View findSharedInfoHost(
            View page,
            @Nullable View info,
            @Nullable View ufi,
            @Nullable View videoLayout,
            @Nullable View pauseMute,
            @Nullable View gradient,
            @Nullable View scrubber,
            @Nullable View expandedTouch
    ) {
        if (info == null || ufi == null) return null;
        ViewParent ip = info.getParent();
        if (!(ip instanceof ViewGroup) || ip != ufi.getParent() || ip == page) return null;
        View host = (View) ip;
        if (contains(host, videoLayout) || contains(host, pauseMute)
                || contains(host, gradient) || contains(host, scrubber)
                || contains(host, expandedTouch)) {
            return null;
        }
        return host;
    }

    private static boolean isCleanTarget(View page, @Nullable View target,
                                         @Nullable View excluded1, @Nullable View excluded2) {
        if (target == null || target == page) return false;
        return !contains(target, excluded1) && !contains(target, excluded2);
    }

    private static boolean contains(@Nullable View container, @Nullable View target) {
        if (container == null || target == null) return false;
        if (container == target) return true;
        if (!(container instanceof ViewGroup)) return false;
        ViewParent p = target.getParent();
        while (p instanceof View) {
            if (p == container) return true;
            p = p.getParent();
        }
        return false;
    }

    private static boolean isVideoShrunk(@Nullable View videoLayout) {
        if (videoLayout == null) return false;
        return videoLayout.getScaleX() < SCALE_EPSILON
                || videoLayout.getScaleY() < SCALE_EPSILON
                || Math.abs(videoLayout.getTranslationY()) > TRANSLATION_EPSILON;
    }

    private boolean isBottomSheetOpen() {
        if (bottomSheetId == 0) return false;
        View sheet = root.findViewById(bottomSheetId);
        return sheet != null && sheet.getVisibility() == View.VISIBLE
                && sheet.getHeight() > 0 && sheet.getTranslationY() < sheet.getHeight();
    }

    @Nullable
    private ViewGroup findPager() {
        ViewGroup cached = pagerRef == null ? null : pagerRef.get();
        if (cached != null && cached.isAttachedToWindow() && cached.isShown()) {
            return cached;
        }
        View found = root.findViewById(pagerId);
        if (found instanceof ViewGroup) {
            pagerRef = new WeakReference<>((ViewGroup) found);
            return (ViewGroup) found;
        }
        pagerRef = null;
        return null;
    }

    @Nullable
    private static ViewGroup findPagerRecycler(ViewGroup pager) {
        for (int i = 0; i < pager.getChildCount(); i++) {
            View child = pager.getChildAt(i);
            if (child instanceof ViewGroup
                    && child.getClass().getName().endsWith("RecyclerView")) {
                return (ViewGroup) child;
            }
        }
        return pager.getChildCount() == 1 && pager.getChildAt(0) instanceof ViewGroup
                ? (ViewGroup) pager.getChildAt(0) : null;
    }
}
