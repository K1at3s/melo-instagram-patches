/*
 * Copyright 2026 Melo contributors.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package app.morphe.extension.instagram.patches.navigation.liquidglass;

import android.content.Context;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.instagram.patches.reels.ReelSeekTouch;

/**
 * Keeps Reels video centering and bottom controls (captions, UFI actions, legibility gradient,
 * and seekbar) aligned when {@code Blur under Reels} removes the black bottom slab beneath the
 * floating pill navbar.
 *
 * <ul>
 *   <li>Recovers stock vertical centering on {@code SimpleVideoLayout} (and its sibling cover) via
 *       {@code bottomMargin = min(slot, room - height) / 2} without scaling or zooming video.</li>
 *   <li>Lifts bottom overlay hosts ({@code clips_media_info_component}, {@code clips_ufi_component},
 *       legibility gradient, and {@code #scrubber} host) strictly via {@code setTranslationY(-liftPx)}.</li>
 *   <li>Detects open bottom sheets cleanly via {@code layout_container_bottom_sheet}'s active sheet
 *       child (and shrunk {@code clips_viewer_video_layout}), resetting lifts while open.</li>
 * </ul>
 */
public final class ReelsOverlayLifter {
    private static final float GAP_ABOVE_PILL_DP = 4f;
    private static final float SCALE_EPSILON = 0.99f;
    private static final float TRANSLATION_EPSILON = 4f;
    static final String SIMPLE_VIDEO_LAYOUT = "com.instagram.ui.simplevideolayout.SimpleVideoLayout";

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
    private final int bottomSheetPanelId;
    private final int expandedTouchId;

    private final int[] location = new int[2];
    private final WeakHashMap<View, PageCache> pageCaches = new WeakHashMap<>();
    private final WeakHashMap<View, Boolean> trackedTargets = new WeakHashMap<>();
    private final WeakHashMap<ViewGroup.LayoutParams, Integer> mediaBaseMargins = new WeakHashMap<>();
    private final List<View> mediaScratch = new ArrayList<>(4);
    private WeakReference<ViewGroup> pagerRef;

    private static final class PageCache {
        int childCount = -1;
        @Nullable View videoLayout;
        @Nullable View pauseMute;
        @Nullable View infoTarget;
        @Nullable View ufiTarget;
        @Nullable View sharedInfoHost;
        @Nullable View scrubber;
        @Nullable View scrubberHost;
        @Nullable View gradient;
        @Nullable View expandedTouch;

        boolean needsRefresh(View page) {
            if (page instanceof ViewGroup && ((ViewGroup) page).getChildCount() != childCount) {
                return true;
            }
            if (isDetached(videoLayout) || isDetached(pauseMute)
                    || isDetached(infoTarget) || isDetached(ufiTarget)
                    || isDetached(sharedInfoHost) || isDetached(scrubber)
                    || isDetached(scrubberHost) || isDetached(gradient)
                    || isDetached(expandedTouch)) {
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
        this.bottomSheetPanelId = LiquidGlassNavBar.findId(ctx, "layout_container_bottom_sheet");
        this.expandedTouchId = LiquidGlassNavBar.findId(ctx, "clips_expanded_touch_view");
    }

    static float computeLiftPx(int pagerBottomInWindow, int pillTopInWindow, int gapAbovePillPx) {
        return Math.max(0f, pagerBottomInWindow - (pillTopInWindow - gapAbovePillPx));
    }

    static int computeMediaMarginPx(int slotPx, int roomPx, int heightPx, int gravity) {
        if (slotPx <= 0 || heightPx <= 0 || roomPx <= 0) return 0;
        if ((gravity & Gravity.VERTICAL_GRAVITY_MASK) != Gravity.CENTER_VERTICAL) return 0;
        return Math.max(0, Math.min(slotPx, roomPx - heightPx)) / 2;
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

    /** @return true if any layout params margin was modified requiring a layout pass */
    boolean update(boolean active, ViewGroup bar, RectF fullPill) {
        if (!active || pagerId == 0 || bar == null || fullPill == null || bar.getHeight() <= 0) {
            return resetAll();
        }
        if (isBottomSheetOpen()) {
            return resetAll();
        }
        ViewGroup pager = findPager();
        if (pager == null || !pager.isShown() || pager.getHeight() <= 0) {
            return resetAll();
        }

        pager.getLocationInWindow(location);
        int stablePagerTop = location[1] - Math.round(pager.getTranslationY());
        int pagerBottomInWindow = stablePagerTop + pager.getHeight() - pager.getPaddingBottom();

        bar.getLocationInWindow(location);
        int stableBarTop = location[1] - Math.round(bar.getTranslationY());
        int pillTopInWindow = stableBarTop + Math.round(fullPill.top);
        int gapPx = Math.round(GAP_ABOVE_PILL_DP * density);

        float liftPx = computeLiftPx(pagerBottomInWindow, pillTopInWindow, gapPx);
        if (liftPx <= 0.5f) {
            return resetAll();
        }

        ViewGroup rv = findPagerRecycler(pager);
        if (rv == null) {
            return resetAll();
        }

        int slotPx = Math.max(0, pagerBottomInWindow - pillTopInWindow);
        boolean relaidOut = false;

        List<View> activePages = new ArrayList<>(rv.getChildCount());
        List<View> activeStrips = new ArrayList<>(2);
        WeakHashMap<View, Boolean> nextTargets = new WeakHashMap<>();

        for (int i = 0; i < rv.getChildCount(); i++) {
            View page = rv.getChildAt(i);
            if (page == null) continue;
            PageCache cache = resolvePage(page);
            if (isVideoShrunk(cache.videoLayout)) {
                relaidOut |= restorePageMedia(page);
                clearPageLift(page);
                continue;
            }
            activePages.add(page);
            relaidOut |= placePageMedia(page, slotPx);

            Float prevPageLift = PAGE_LIFTS.get(page);
            boolean pageLiftChanged = prevPageLift == null || Math.abs(prevPageLift - liftPx) > 0.5f;
            PAGE_LIFTS.put(page, liftPx);

            collectPageTargets(page, cache, nextTargets);
            if (cache.scrubber != null && cache.scrubberHost != null) {
                undoLithoOffset(cache.scrubber, cache.scrubberHost, liftPx);
            }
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
        return relaidOut;
    }

    private boolean placePageMedia(View page, int slotPx) {
        if (slotPx <= 0) return false;
        mediaScratch.clear();
        findMediaViews(page, mediaScratch, 0);
        boolean changed = false;
        for (int i = 0; i < mediaScratch.size(); i++) {
            View v = mediaScratch.get(i);
            if (!(v.getLayoutParams() instanceof FrameLayout.LayoutParams)
                    || !(v.getParent() instanceof View)) {
                continue;
            }
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
            View parent = (View) v.getParent();
            int room = parent.getHeight() - parent.getPaddingTop() - parent.getPaddingBottom();
            if (room <= 0) continue;
            Integer recorded = mediaBaseMargins.get(lp);
            int baseBottom = recorded != null ? recorded : lp.bottomMargin;
            int extra = computeMediaMarginPx(slotPx, room, lp.height, lp.gravity);
            if (extra > 0) {
                mediaBaseMargins.put(lp, baseBottom);
            } else {
                mediaBaseMargins.remove(lp);
            }
            int wantBottom = baseBottom + extra;
            if (lp.bottomMargin != wantBottom) {
                lp.bottomMargin = wantBottom;
                v.setLayoutParams(lp);
                changed = true;
            }
        }
        mediaScratch.clear();
        return changed;
    }

    private boolean restorePageMedia(View page) {
        if (mediaBaseMargins.isEmpty()) return false;
        mediaScratch.clear();
        findMediaViews(page, mediaScratch, 0);
        boolean changed = false;
        for (int i = 0; i < mediaScratch.size(); i++) {
            View v = mediaScratch.get(i);
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (!(lp instanceof ViewGroup.MarginLayoutParams)) continue;
            Integer baseBottom = mediaBaseMargins.remove(lp);
            if (baseBottom == null) continue;
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
            if (mlp.bottomMargin != baseBottom) {
                mlp.bottomMargin = baseBottom;
                v.setLayoutParams(mlp);
                changed = true;
            }
        }
        mediaScratch.clear();
        return changed;
    }

    private static void findMediaViews(View view, List<View> out, int depth) {
        if (depth > 40 || view.getVisibility() == View.GONE) return;
        if (SIMPLE_VIDEO_LAYOUT.equals(view.getClass().getName())) {
            out.add(view);
            if (view.getParent() instanceof ViewGroup
                    && view.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams videoLp = (FrameLayout.LayoutParams) view.getLayoutParams();
                ViewGroup parent = (ViewGroup) view.getParent();
                for (int i = 0; i < parent.getChildCount(); i++) {
                    View sibling = parent.getChildAt(i);
                    if (sibling == view
                            || !(sibling.getLayoutParams() instanceof FrameLayout.LayoutParams)) {
                        continue;
                    }
                    FrameLayout.LayoutParams sibLp = (FrameLayout.LayoutParams) sibling.getLayoutParams();
                    if (sibLp.height > 0 && sibLp.height == videoLp.height
                            && sibLp.gravity == videoLp.gravity) {
                        out.add(sibling);
                    }
                }
            }
            return;
        }
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            findMediaViews(group.getChildAt(i), out, depth + 1);
        }
    }

    private void clearPageLift(View page) {
        Float removed = PAGE_LIFTS.remove(page);
        PageCache cache = pageCaches.get(page);
        if (removed != null && cache != null && cache.expandedTouch != null) {
            ReelSeekTouch.refreshStripPlacement(cache.expandedTouch);
        }
    }

    private boolean resetAll() {
        boolean relaidOut = false;
        if (!mediaBaseMargins.isEmpty()) {
            ViewGroup pager = findPager();
            ViewGroup rv = pager != null ? findPagerRecycler(pager) : null;
            if (rv != null) {
                for (int i = 0; i < rv.getChildCount(); i++) {
                    View page = rv.getChildAt(i);
                    if (page != null) relaidOut |= restorePageMedia(page);
                }
            }
            mediaBaseMargins.clear();
        }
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
        if (!trackedTargets.isEmpty()) {
            for (View target : new ArrayList<>(trackedTargets.keySet())) {
                resetTarget(target);
            }
            trackedTargets.clear();
        }
        return relaidOut;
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

    private static void undoLithoOffset(View scrubber, View host, float liftPx) {
        for (View v = scrubber; v != host && v.getParent() instanceof View; v = (View) v.getParent()) {
            if (v.getTranslationY() > 0f && Math.abs(v.getTranslationY() - liftPx) <= 2f) {
                v.setTranslationY(0f);
            }
        }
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
        cache.scrubber = scrubber;
        cache.expandedTouch = expandedTouchId != 0 ? page.findViewById(expandedTouchId) : null;

        View excluded1 = cache.videoLayout;
        View excluded2 = cache.pauseMute;

        cache.infoTarget = isCleanTarget(page, info, excluded1, excluded2) ? info : null;
        cache.ufiTarget = isCleanTarget(page, ufi, excluded1, excluded2) ? ufi : null;
        cache.sharedInfoHost = findSharedInfoHost(page, cache.infoTarget,
                excluded1, excluded2, scrubber, cache.expandedTouch);

        View scrubberHost = null;
        if (scrubber != null) {
            View pageSized = pageLevel(scrubber, page);
            if (pageSized != null
                    && isCleanTarget(page, pageSized, excluded1, excluded2)
                    && !contains(pageSized, info)
                    && !contains(pageSized, ufi)
                    && !contains(pageSized, cache.sharedInfoHost)) {
                scrubberHost = pageSized;
            } else {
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
        }
        cache.scrubberHost = scrubberHost;
        cache.gradient = isCleanTarget(page, gradient, excluded1, excluded2)
                && !contains(gradient, info) && !contains(gradient, ufi)
                && !contains(cache.sharedInfoHost, gradient)
                ? gradient : null;
        return cache;
    }

    @Nullable
    private static View pageLevel(View view, View page) {
        View v = view;
        while (v.getParent() instanceof View && v.getParent() != page) {
            View parent = (View) v.getParent();
            if (parent.getHeight() >= page.getHeight() && page.getHeight() > 0) return v;
            v = parent;
        }
        return v.getParent() == page ? v : null;
    }

    @Nullable
    private static View findSharedInfoHost(
            View page,
            @Nullable View info,
            @Nullable View videoLayout,
            @Nullable View pauseMute,
            @Nullable View scrubber,
            @Nullable View expandedTouch
    ) {
        if (info == null) return null;
        ViewParent ip = info.getParent();
        if (!(ip instanceof ViewGroup) || ip == page) return null;
        View host = (View) ip;
        if (contains(host, videoLayout) || contains(host, pauseMute)
                || contains(host, scrubber) || contains(host, expandedTouch)) {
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
        if (bottomSheetPanelId == 0) return false;
        View panel = root.findViewById(bottomSheetPanelId);
        if (!(panel instanceof ViewGroup) || !panel.isShown()
                || ((ViewGroup) panel).getChildCount() == 0) {
            return false;
        }
        View sheet = ((ViewGroup) panel).getChildAt(0);
        return sheet != null && sheet.isShown() && sheet.getHeight() > 0
                && sheet.getTranslationY() < sheet.getHeight();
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
