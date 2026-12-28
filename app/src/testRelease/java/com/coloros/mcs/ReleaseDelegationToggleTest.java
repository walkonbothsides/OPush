package com.coloros.mcs;

import static org.junit.Assert.*;
import android.app.Dialog;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import org.junit.Test;
import org.junit.Rule;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
@LooperMode(LooperMode.Mode.PAUSED)
public class ReleaseDelegationToggleTest {
    // These legacy layout and motion assertions exercise the explicitly selected Classic style.
    @org.junit.Before public void selectClassicStyle() {
        ReleaseAppearance.setStyle(org.robolectric.RuntimeEnvironment.getApplication(), ReleaseAppearance.Style.CLASSIC);
    }

    @Rule public MotionProbe probe = new MotionProbe();
    @Test @Config(qualifiers = "zh-rCN")
    public void delegationRequiresSwitchTouchAndConfirmationToDisable() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        var state = activity.getSharedPreferences(RootNotificationDelegation.STATE, 0);
        state.edit().clear().putBoolean("enabled", true)
                .putBoolean("revoke_pending", false)
                .putString("last_status", "CONFIGURED").commit();
        controller.create().start().resume().visible();
        try {
            var root = activity.getWindow().getDecorView();
            probe.settle();
            assertTrue(probe.click(root, "高级设置"));
            ReleaseSettingsLayoutTest.settleMotion();
            probe.settle();
            String label = "通知委托（Root）";
            String hint = activity.getString(R.string.release_notification_delegation_description);
            assertEquals("允许以目标应用的身份推送通知", hint);
            assertTrue(probe.has(root, "通知委托"));
            assertTrue(probe.has(root, "Root"));
            assertTrue(probe.has(root,hint));
            assertEquals(1, ConsoleSemantics.count(root,hint));
            assertFalse(probe.has(root, "重新配置"));
            assertTrue(probe.has(root, "Zygisk 目标应用"));
            assertTrue(probe.has(root, "伪装机型"));
            assertTrue(probe.checked(root,label));
            assertFalse(probe.clickable(root,"通知委托"));
            assertFalse(probe.click(root,"通知委托"));
            int[] p=probe.center(root,"通知委托");
            long t=android.os.SystemClock.uptimeMillis();
            for(int action:new int[]{android.view.MotionEvent.ACTION_DOWN,android.view.MotionEvent.ACTION_UP}){
                var event=android.view.MotionEvent.obtain(t,android.os.SystemClock.uptimeMillis(),action,p[0],p[1],0);
                activity.dispatchTouchEvent(event);event.recycle();
            }
            probe.settle();
            var accidental=ShadowDialog.getLatestDialog();
            assertTrue(accidental==null || !accidental.isShowing());
            assertTrue(probe.bounds(root, label).getLeft() > probe.bounds(root,"通知委托").getRight());
            assertTrue(RootNotificationDelegation.enabled(activity));

            assertTrue(probe.click(root,label));
            Dialog dialog = ShadowDialog.getLatestDialog();
            assertTrue(dialog.isShowing());
            assertEquals(R.style.ReleaseDialogAnimation,
                    dialog.getWindow().getAttributes().windowAnimations);
            var decor = dialog.getWindow().getDecorView();
            assertNotNull(text(decor, "关闭通知委托？"));
            assertTrue(RootNotificationDelegation.enabled(activity));
            text(decor, "取消").performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            probe.settle();
            assertFalse(dialog.isShowing());
            assertTrue(RootNotificationDelegation.enabled(activity));
            assertTrue(probe.checked(root,label));

            assertTrue(probe.click(root,label));
            dialog = ShadowDialog.getLatestDialog();
            text(dialog.getWindow().getDecorView(), "关闭").performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            probe.settle();
            assertFalse(RootNotificationDelegation.enabled(activity));
            assertFalse(probe.checked(root,label));
            assertTrue(ServiceEventLog.read(activity).contains("UI_DELEGATION_DISABLED"));

            assertEquals(1, ConsoleSemantics.count(root,hint));
            assertFalse(probe.has(root,"重新配置"));
            assertTrue(probe.click(root,label));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            probe.settle();
            assertTrue(RootNotificationDelegation.enabled(activity));
            assertTrue(probe.checked(root,label));
            assertTrue(ServiceEventLog.read(activity).contains("UI_DELEGATION_ENABLED"));
        } finally {
            controller.pause().stop().destroy();
        }
    }

    private TextView text(View view, String label) {
        if (view instanceof TextView text && label.contentEquals(text.getText())) return text;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            var found = text(group.getChildAt(i), label);
            if (found != null) return found;
        }
        return null;
    }

}
