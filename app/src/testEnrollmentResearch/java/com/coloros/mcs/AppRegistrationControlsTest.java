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
public class AppRegistrationControlsTest {
    @Test public void activityIsPrivateAndCannotSubmitBeforePreflight() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        assertFalse(context.getPackageManager().getActivityInfo(new ComponentName(context,
                AppRegistrationResearchActivity.class), 0).exported);
        try (var controller = Robolectric.buildActivity(AppRegistrationResearchActivity.class)) {
            AppRegistrationResearchActivity activity = controller.create().get();
            LinearLayout content = (LinearLayout) ((android.widget.FrameLayout) activity.findViewById(android.R.id.content)).getChildAt(0);
            Button submit = (Button) content.getChildAt(1);
            assertFalse(submit.isEnabled());
            assertTrue(context.getSharedPreferences("app_registration_cloud", 0).getAll().isEmpty());
        }
    }

    @Test public void cachedCloudAttemptDoesNotBindOrRepeatRequest() {
        Context context = RuntimeEnvironment.getApplication();
        var report = context.getSharedPreferences("app_registration_cloud", 0);
        report.edit().putString("result", "RUNNING").commit();
        try (var controller = Robolectric.buildActivity(AppRegistrationResearchActivity.class)) {
            controller.create();
            assertEquals("RUNNING", report.getString("result", ""));
            assertEquals(1, report.getAll().size());
        }
    }

    @Test public void cachedSuccessChecksOnlyItsOwnPinnedClientStateWithoutResending() {
        Context context = RuntimeEnvironment.getApplication();
        var cloud = context.getSharedPreferences("app_registration_cloud", 0);
        var saved = context.getSharedPreferences("app_registration_state", 0);
        for (boolean hasId : new boolean[]{false, true}) {
            cloud.edit().clear().putString("result", "APP_REGISTRATION_ACCEPTED").commit();
            saved.edit().clear().putString("client_package", SdkRegistrationResearch.CLIENT)
                    .putString("registration_id", hasId ? "synthetic-regid" : "").commit();
            try (var controller = Robolectric.buildActivity(AppRegistrationResearchActivity.class)) {
                controller.create();
                assertEquals(hasId, cloud.getBoolean("persisted_regid_present_on_reopen", !hasId));
                assertFalse(cloud.getAll().toString().contains("synthetic-regid"));
                assertEquals(2, cloud.getAll().size());
            }
        }
    }
}
