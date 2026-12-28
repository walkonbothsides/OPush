package com.coloros.mcs;

import static org.junit.Assert.*;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import java.time.Duration;
import org.junit.Test;
import org.junit.Rule;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
@LooperMode(LooperMode.Mode.PAUSED)
public class ReleaseInteractionTest {
    // These legacy layout and motion assertions exercise the explicitly selected Classic style.
    @org.junit.Before public void selectClassicStyle() {
        ReleaseAppearance.setStyle(org.robolectric.RuntimeEnvironment.getApplication(), ReleaseAppearance.Style.CLASSIC);
    }

    @Rule public MotionProbe probe = new MotionProbe();
    @Test public void switchPersistsImmediatelyAndKeepsItsMovingThumbUntilAnimationEnds() throws Exception {
        withSettings(1f, true, activity -> {
            var root = activity.getWindow().getDecorView();
            String thumb = "console-switch-thumb:图标着色";
            assertFalse(probe.checked(root,"图标着色"));
            int id=probe.id(root,"图标着色");
            int thumbId=probe.tagId(root,thumb);
            assertTrue(thumbId>=0);
            float before=probe.tagBounds(root,thumb).getLeft();
            probe.pause();
            assertTrue(probe.click(root,"图标着色"));
            assertTrue(NotificationIconCatalog.colorizeEnabled(activity));
            probe.advance(80);
            assertEquals(id,probe.id(root,"图标着色"));
            assertEquals(thumbId,probe.tagId(root,thumb));
            float middle=probe.tagBounds(root,thumb).getLeft();
            probe.advance(350);
            float after=probe.tagBounds(root,thumb).getLeft();
            assertTrue("Thumb should move through an intermediate frame: "+before+" -> "+middle+" -> "+after,
                    before<middle && middle<after);
            assertTrue(probe.checked(root,"图标着色"));
            assertEquals(id,probe.id(root,"图标着色"));
        });
    }

    @Test public void systemDisabledAnimationsDoNotDelaySwitchRefresh() throws Exception {
        withSettings(0f, true, activity -> {
            var root = activity.getWindow().getDecorView();
            String thumb = "console-switch-thumb:图标着色";
            float before=probe.tagBounds(root,thumb).getLeft();
            probe.pause();
            assertTrue(probe.click(root,"图标着色"));
            assertTrue(NotificationIconCatalog.colorizeEnabled(activity));
            probe.advance(32);
            assertTrue(probe.checked(root,"图标着色"));
            float snapped=probe.tagBounds(root,thumb).getLeft();
            assertTrue(snapped>before);
            probe.advance(320);
            assertEquals(snapped,probe.tagBounds(root,thumb).getLeft(),.5f);
        });
    }

    @Test public void navigationIsNotBlankWhenLeavingAnAnimatingSwitch() throws Exception {
        withSettings(1f, true, activity -> {
            var root = activity.getWindow().getDecorView();
            assertTrue(probe.click(root,"图标着色"));
            activity.onBackPressed();
            probe.advance(32); // Re-enter navigation before the return transition settles.
            var status=probe.owner(root,"状态");
            assertTrue(probe.click(root,"状态"));
            assertEquals(android.view.HapticFeedbackConstants.CLOCK_TICK,
                    Shadows.shadowOf(status).lastHapticFeedbackPerformed());
            assertEquals(0,(int) ReflectionHelpers.<Integer>getField(activity,"selectedTab"));
            View incoming=ReflectionHelpers.getField(activity,"scroll");
            View outgoing=ReflectionHelpers.getField(activity,"outgoingPage");
            assertTrue(incoming.isAttachedToWindow());
            assertTrue("Either the outgoing or incoming page must remain painted",
                    incoming.getAlpha()>0 || outgoing!=null && outgoing.getAlpha()>0);
            ReleaseSettingsLayoutTest.settleMotion();
            probe.settle();
            assertTrue(probe.has(root,"连接区域"));
            assertTrue(probe.has(root,"状态，当前页"));
        });
    }

    @Test public void tappingCurrentNavigationPageDoesNotRequestHapticFeedback() throws Exception {
        withSettings(1f, false, activity -> {
            var root=activity.getWindow().getDecorView();
            var current=probe.owner(root,"设置，当前页");
            int before=Shadows.shadowOf(current).lastHapticFeedbackPerformed();
            assertTrue(probe.click(root,"设置，当前页"));
            assertEquals(before,Shadows.shadowOf(current).lastHapticFeedbackPerformed());
        });
    }

    private void withSettings(float scale, boolean openIcons, Check check) throws Exception {
        var animator = android.animation.ValueAnimator.class;
        var getScale = animator.getDeclaredMethod("getDurationScale");
        var setScale = animator.getDeclaredMethod("setDurationScale", float.class);
        getScale.setAccessible(true); setScale.setAccessible(true);
        float originalScale = (float) getScale.invoke(null);
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        NotificationIconCatalog.setMode(activity, NotificationIconCatalog.Mode.ANIP);
        NotificationIconCatalog.setColorizeEnabled(activity, false);
        Settings.Global.putFloat(activity.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, scale);
        controller.create().start().resume().visible();
        try {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
            var root = activity.getWindow().getDecorView();
            probe.settle();
            if (openIcons) assertTrue(probe.click(root,"通知图标"));
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(
                    Duration.ofMillis(ReleaseUi.MOTION_PAGE_MS + 120L));
            root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 1080, 1920);
            setScale.invoke(null, scale);
            probe.settle();
            check.run(activity);
        } finally {
            probe.settle();
            controller.pause().stop().destroy();
            setScale.invoke(null, originalScale);
        }
    }

    private interface Check { void run(ReleaseActivity activity) throws Exception; }
}
