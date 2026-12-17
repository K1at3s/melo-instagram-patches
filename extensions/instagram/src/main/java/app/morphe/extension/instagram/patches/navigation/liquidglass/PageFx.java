package app.morphe.extension.instagram.patches.navigation.liquidglass;

import android.view.View;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.WeakHashMap;

/**
 * iOS-style swipe depth for full-screen vertical pagers (Reels, story viewer): while swiping,
 * pages ease gently back with subtle scale and dimming instead of Android's flat linear slide.
 * Works both on {@code ViewPager2} (via {@code PageTransformer}) and on Instagram's custom
 * Reels vertical pager / {@code RecyclerView} (by transforming off-center page children each
 * frame during scroll and restoring them to 1.0 when settled).
 */
final class PageFx {
    private static final float SHRINK = 0.045f;
    private static final float FADE = 0.25f;

    private final WeakHashMap<View, Boolean> hooked = new WeakHashMap<>();
    private WeakReference<ViewGroup> activeReelsPager;
    private final WeakHashMap<View, Boolean> styledPages = new WeakHashMap<>();

    void scan(View root, boolean enabled) {
        if (!enabled) {
            detachAll();
            return;
        }
        int rootH = root != null ? root.getHeight() : 0;
        scan(root, rootH);
    }

    void scan(View root) {
        scan(root, true);
    }

    /**
     * Called each pre-draw frame while Reels is active so Instagram's custom vertical Reels pager
     * (which is not always a ViewPager2) gets the same silky iOS swipe depth.
     */
    void onFrame(View root, boolean active) {
        if (!active) {
            resetStyledPages();
            return;
        }
        ViewGroup pager = activeReelsPager != null ? activeReelsPager.get() : null;
        if (pager == null || !pager.isAttachedToWindow() || !pager.isShown()
                || pager.getHeight() <= 0 || pager.getChildCount() == 0) {
            pager = findVerticalReelsPager(root);
            activeReelsPager = pager != null ? new WeakReference<>(pager) : null;
            if (pager == null) {
                resetStyledPages();
                return;
            }
        }
        int h = pager.getHeight();
        if (h <= 0) return;
        for (int i = 0, n = pager.getChildCount(); i < n; i++) {
            View page = pager.getChildAt(i);
            if (page == null || page.getVisibility() != View.VISIBLE) continue;
            if (page.getHeight() < h * 0.7f) continue;
            float offset = page.getTop() + page.getTranslationY();
            float pos = Math.min(1f, Math.abs(offset) / (float) h);
            if (pos < 0.002f || pos >= 0.998f) {
                resetPage(page);
            } else {
                float eased = pos * pos * (3f - 2f * pos);
                float s = 1f - SHRINK * eased;
                page.setScaleX(s);
                page.setScaleY(s);
                page.setAlpha(1f - FADE * eased);
                styledPages.put(page, Boolean.TRUE);
            }
        }
    }

    private void resetStyledPages() {
        if (styledPages.isEmpty()) return;
        for (View page : new java.util.ArrayList<>(styledPages.keySet())) {
            if (page != null) resetPage(page);
        }
        styledPages.clear();
    }

    private static void resetPage(View page) {
        if (page.getScaleX() != 1f) page.setScaleX(1f);
        if (page.getScaleY() != 1f) page.setScaleY(1f);
        if (page.getAlpha() != 1f) page.setAlpha(1f);
    }

    private void detachAll() {
        resetStyledPages();
        activeReelsPager = null;
        if (hooked.isEmpty()) return;
        for (View pager : new java.util.ArrayList<>(hooked.keySet())) {
            if (pager == null) continue;
            try {
                Class<?> transformerClass = Class.forName(
                        "androidx.viewpager2.widget.ViewPager2$PageTransformer");
                Method set = pager.getClass().getMethod("setPageTransformer", transformerClass);
                setAccessible(set);
                set.invoke(pager, (Object) null);
            } catch (Throwable ignored) {
            }
        }
        hooked.clear();
    }

    private void scan(View v, int rootHeight) {
        if (v == null) return;
        if (isViewPager2(v)) {
            attach(v, rootHeight);
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0, n = g.getChildCount(); i < n; i++) scan(g.getChildAt(i), rootHeight);
        }
    }

    /** Finds the visible full-screen vertical pager container (ViewPager / RecyclerView) on Reels. */
    private static ViewGroup findVerticalReelsPager(View root) {
        if (root == null) return null;
        int rootH = root.getHeight();
        int rootW = root.getWidth();
        if (rootH <= 0) return null;
        java.util.ArrayDeque<View> q = new java.util.ArrayDeque<>();
        q.add(root);
        int visited = 0;
        int[] loc = new int[2];
        while (!q.isEmpty() && visited++ < 2500) {
            View v = q.poll();
            if (v == null || v.getVisibility() != View.VISIBLE || !v.isShown()) continue;
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                if (g.getHeight() >= rootH * 0.7f && g.getChildCount() >= 1 && isPagerLike(g)) {
                    if (rootW > 0) {
                        g.getLocationInWindow(loc);
                        if (loc[0] + g.getWidth() <= 0 || loc[0] >= rootW) continue;
                    }
                    // Check if a direct child is a full-screen Reel page (not a horizontal tab pager).
                    View first = g.getChildAt(0);
                    if (first != null && first.getHeight() >= g.getHeight() * 0.7f
                            && (g.canScrollVertically(1) || g.canScrollVertically(-1))) {
                        return g;
                    }
                }
                for (int i = 0, n = g.getChildCount(); i < n; i++) q.add(g.getChildAt(i));
            }
        }
        return null;
    }

    private static boolean isPagerLike(ViewGroup g) {
        for (Class<?> c = g.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            String n = c.getName();
            if (n.contains("RecyclerView") || n.contains("ViewPager")) return true;
        }
        return false;
    }

    private void attach(View pager, int rootHeight) {
        if (hooked.containsKey(pager)) return;
        if (rootHeight <= 0 || pager.getHeight() <= 0) return;
        if (pager.getHeight() < rootHeight * 0.7f) {
            hooked.put(pager, Boolean.FALSE);
            return;
        }
        try {
            Class<?> transformerClass = Class.forName(
                    "androidx.viewpager2.widget.ViewPager2$PageTransformer");
            Object transformer = Proxy.newProxyInstance(pager.getClass().getClassLoader(),
                    new Class<?>[]{transformerClass}, new Handler());
            Method set = pager.getClass().getMethod("setPageTransformer", transformerClass);
            setAccessible(set);
            set.invoke(pager, transformer);
            hooked.put(pager, Boolean.TRUE);
        } catch (Throwable ignored) {
        }
    }

    private static void setAccessible(Method m) {
        try {
            m.setAccessible(true);
        } catch (Throwable ignored) {
        }
    }

    private static final class Handler implements InvocationHandler {
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            if ("transformPage".equals(method.getName()) && args != null && args.length == 2
                    && args[0] instanceof View && args[1] instanceof Float) {
                View page = (View) args[0];
                float pos = Math.abs((Float) args[1]);
                if (pos < 0.002f || pos >= 1f) {
                    resetPage(page);
                } else {
                    float eased = pos * pos * (3f - 2f * pos);
                    float s = 1f - SHRINK * eased;
                    page.setScaleX(s);
                    page.setScaleY(s);
                    page.setAlpha(1f - FADE * eased);
                }
            }
            return null;
        }
    }

    private static boolean isViewPager2(View v) {
        for (Class<?> c = v.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            if ("androidx.viewpager2.widget.ViewPager2".equals(c.getName())) return true;
        }
        return false;
    }
}
