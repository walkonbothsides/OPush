package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.ComponentName;
import android.content.Context;
import android.widget.Button;
import android.widget.LinearLayout;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class RegistrationCallbackControlsTest {
    @Test public void privateCallbackScreenCannotDeliverWithoutVerifiedState() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        assertFalse(context.getPackageManager().getActivityInfo(new ComponentName(context,
                RegistrationCallbackResearchActivity.class), 0).exported);
        try (var controller = Robolectric.buildActivity(RegistrationCallbackResearchActivity.class)) {
            var activity = controller.create().get();
            LinearLayout content = (LinearLayout) ((android.widget.FrameLayout) activity.findViewById(android.R.id.content)).getChildAt(0);
            assertFalse(((Button) content.getChildAt(1)).isEnabled());
            assertTrue(context.getSharedPreferences("registration_callback_delivery", 0).getAll().isEmpty());
            assertTrue(context.getSharedPreferences("app_registration_cloud", 0).getAll().isEmpty());
        }
    }

    @Test public void cachedCallbackGuardDoesNotRepeatOrChangeCloudReport() {
        Context context = RuntimeEnvironment.getApplication();
        var cloud = context.getSharedPreferences("app_registration_cloud", 0);
        cloud.edit().putString("result", "APP_REGISTRATION_ACCEPTED").commit();
        var report = context.getSharedPreferences("registration_callback_delivery", 0);
        report.edit().putString("result", "RUNNING").commit();
        try (var controller = Robolectric.buildActivity(RegistrationCallbackResearchActivity.class)) {
            controller.create();
            assertEquals("RUNNING", report.getString("result", ""));
            assertEquals(1, report.getAll().size());
            assertEquals("APP_REGISTRATION_ACCEPTED", cloud.getString("result", ""));
            assertEquals(1, cloud.getAll().size());
        }
    }
}
