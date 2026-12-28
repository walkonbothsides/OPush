package com.coloros.mcs;

import static org.junit.Assert.*;
import android.graphics.Bitmap;
import android.os.Looper;
import android.provider.Settings;
import android.widget.FrameLayout;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 32)
public class AppearanceStyleMotionTest {
    private static AppearanceStyleMotion.Snapshot sample() {
        return new AppearanceStyleMotion.Snapshot(
                Bitmap.createBitmap(20, 30, Bitmap.Config.ARGB_8888), 20, 30);
    }

    @Test public void handoffOnlyMatchesOneReplacementAndNeverLeaksIntoNextRoute() {
        var image = sample();
        long token = AppearanceStyleMotion.stage(image, ReleaseAppearance.Style.COUI);
        assertNull(AppearanceStyleMotion.take(0L, ReleaseAppearance.Style.COUI));
        assertNull(AppearanceStyleMotion.take(token + 1L, ReleaseAppearance.Style.COUI));
        assertSame(image, AppearanceStyleMotion.take(token, ReleaseAppearance.Style.COUI));
        assertNull(AppearanceStyleMotion.take(token, ReleaseAppearance.Style.COUI));
        long wrong = AppearanceStyleMotion.stage(image, ReleaseAppearance.Style.COUI);
        assertNull(AppearanceStyleMotion.take(wrong, ReleaseAppearance.Style.CLASSIC));
        assertNull(AppearanceStyleMotion.take(wrong, ReleaseAppearance.Style.COUI));
    }

    @Test public void supersededOrExpiredHandoffCannotBeDisplayed() {
        var first = sample();
        var second = sample();
        long old = AppearanceStyleMotion.stage(first, ReleaseAppearance.Style.CLASSIC);
        long current = AppearanceStyleMotion.stage(second, ReleaseAppearance.Style.COUI);
        assertNull(AppearanceStyleMotion.take(old, ReleaseAppearance.Style.CLASSIC));
        assertSame(second, AppearanceStyleMotion.take(current, ReleaseAppearance.Style.COUI));
        long expired = AppearanceStyleMotion.stage(first, ReleaseAppearance.Style.CLASSIC);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(3100));
        assertNull(AppearanceStyleMotion.take(expired, ReleaseAppearance.Style.CLASSIC));
    }

    @Test public void disabledAnimationOrUnavailableFrameNeverBlocksRecreation() {
        var context = RuntimeEnvironment.getApplication();
        var motion = new AppearanceStyleMotion();
        var frame = new FrameLayout(context);
        frame.layout(0, 0, 20, 30);
        Settings.Global.putFloat(context.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 0f);
        var callbacks = new AtomicInteger();
        motion.capture(null, frame, pixels -> {
            assertNull(pixels);
            callbacks.incrementAndGet();
        });
        assertEquals(1, callbacks.get());
        motion.present(frame, sample());
        assertFalse(motion.isPresenting());
        Settings.Global.putFloat(context.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
        motion.capture(null, frame, pixels -> {
            assertNull(pixels);
            callbacks.incrementAndGet();
        });
        assertEquals(2, callbacks.get());
        motion.present(frame, sample());
        assertTrue(motion.isPresenting());
        motion.cancel();
        assertFalse(motion.isPresenting());
    }
}