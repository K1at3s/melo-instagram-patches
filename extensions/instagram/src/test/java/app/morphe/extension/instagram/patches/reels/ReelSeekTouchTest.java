package app.morphe.extension.instagram.patches.reels;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.SeekBar;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import app.morphe.extension.shared.Utils;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 35}, manifest = Config.NONE)
public class ReelSeekTouchTest {
    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        Utils.setContext(context);
        ReelSeekTouch.tabBarId = 0x7f0a9999;
    }

    @Test
    public void tapOverVisibleButtonPassesThroughInsteadOfScrubbing() {
        FrameLayout parent = new FrameLayout(context);
        View button = new View(context);
        button.setClickable(true);
        button.setEnabled(true);
        button.setVisibility(View.VISIBLE);
        button.setAlpha(1f);

        View strip = new View(context);
        parent.addView(button, new FrameLayout.LayoutParams(40, 40));
        parent.addView(strip, new FrameLayout.LayoutParams(400, 100));

        parent.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY));
        parent.layout(0, 0, 400, 200);
        button.layout(20, 20, 60, 60);
        strip.layout(0, 0, 400, 100);

        final boolean[] touched = {false};
        ReelSeekTouch.listen(strip, (v, event) -> {
            touched[0] = true;
            return true;
        });

        MotionEvent downOnButton = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 30f, 30f, 0);
        assertSame(button, ReelSeekTouch.buttonAt(strip, 30f, 30f));
        assertFalse(strip.dispatchTouchEvent(downOnButton));
        assertFalse(touched[0]);
        downOnButton.recycle();

        MotionEvent downEmpty = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 200f, 30f, 0);
        assertTrue(strip.dispatchTouchEvent(downEmpty));
        assertTrue(touched[0]);
        downEmpty.recycle();

        assertFalse(new SeekBar(context) == null);
    }
}
