package app.morphe.extension.instagram.patches.navigation.liquidglass;

import android.view.View;
import android.view.ViewGroup;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.WeakHashMap;

/**
 * iOS-style page transitions for full-screen pagers (Reels, story viewer): while swiping, the
 * outgoing page shrinks a touch and fades, the incoming one grows into place — instead of
 * Android's flat slide. Installed through ViewPager2's public PageTransformer API by
 * reflection, so no compile-time dependency on viewpager2 is needed. Only pagers covering
 * most of the screen get it; feed carousels and other small pagers are left alone.
 * <p>
 * ponytail: overwrites any PageTransformer Instagram set on those pagers. If IG ever ships
 * its own reels transformer, compose with it instead of replacing it.
 */
final class PageFx {
    private static final float SHRINK = 0.06f;
    private static final float FADE = 0.35f;

    private final WeakHashMap<View, Boolean> hooked = new WeakHashMap<>();

    void scan(View root) {
        scan(root, root != null ? root.getHeight() : 0);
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

    private void attach(View pager, int rootHeight) {
        if (hooked.containsKey(pager)) return;
        // Root size unknown yet: retry on the next scan instead of deciding blind.
        if (rootHeight <= 0 || pager.getHeight() <= 0) return;
        hooked.put(pager, Boolean.TRUE);
        if (pager.getHeight() < rootHeight * 0.7f) return;
        try {
            Class<?> transformerClass = Class.forName(
                    "androidx.viewpager2.widget.ViewPager2$PageTransformer");
            Object transformer = Proxy.newProxyInstance(pager.getClass().getClassLoader(),
                    new Class<?>[]{transformerClass}, new Handler());
            Method set = pager.getClass().getMethod("setPageTransformer", transformerClass);
            setAccessible(set);
            set.invoke(pager, transformer);
        } catch (Throwable ignored) {
            // No viewpager2 at runtime or its API moved: flat slide, as before.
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
                if (pos >= 1f) {
                    page.setScaleX(1f);
                    page.setScaleY(1f);
                    page.setAlpha(1f);
                } else {
                    float s = 1f - SHRINK * pos;
                    page.setScaleX(s);
                    page.setScaleY(s);
                    page.setAlpha(1f - FADE * pos);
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
