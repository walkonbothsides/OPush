package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ReleaseStartupTest {
    @Test public void releaseIsNonDebuggableAndDoesNotExposeResearchActivities() throws Exception {
        assertFalse(BuildConfig.DEBUG);
        Context context = RuntimeEnvironment.getApplication();
        assertFalse(context.getPackageManager().getReceiverInfo(
                new ComponentName(context, ReleaseResumeReceiver.class), 0).exported);
        assertThrows(PackageManager.NameNotFoundException.class, () ->
                context.getPackageManager().getActivityInfo(new ComponentName(context,
                        "com.coloros.mcs.DeviceEnrollmentResearchActivity"), 0));
        assertNotNull(context.getPackageManager().getLaunchIntentForPackage(context.getPackageName()));
    }

    @Test public void firstLaunchStartsEndpointAndReportsMissingConfigurationWithoutCloudRequests() {
        var activity = Robolectric.buildActivity(ReleaseActivity.class).create().get();
        Intent started = Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
        assertEquals(new ComponentName(activity, CompatibilityService.class), started.getComponent());
        assertEquals("SETUP_REQUIRED", activity.getSharedPreferences(ReleaseServiceController.STATE, 0)
                .getString("status", ""));
        assertTrue(activity.getSharedPreferences("app_registration_cloud", 0).getAll().isEmpty());
        assertTrue(activity.getSharedPreferences(CnSessionService.STATE, 0).getAll().isEmpty());
    }

    @Test public void bootAndUpgradeStartEnabledEndpointButRespectExplicitStop() {
        Context context = RuntimeEnvironment.getApplication();
        var app = Shadows.shadowOf(RuntimeEnvironment.getApplication());
        var receiver = new ReleaseResumeReceiver();
        for (String action : new String[]{Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED}) {
            receiver.onReceive(context, new Intent(action));
            assertEquals(new ComponentName(context, CompatibilityService.class),
                    app.getNextStartedService().getComponent());
        }
        ReleaseServiceController.stop(context);
        receiver.onReceive(context, new Intent(Intent.ACTION_BOOT_COMPLETED));
        ReleaseServiceController.start(context);
        assertNull(app.getNextStartedService());
        assertFalse(context.getSharedPreferences(CnSessionService.STATE, 0).getBoolean("wanted", true));
    }

    @Test public void unrelatedBroadcastCannotStartService() {
        Context context = RuntimeEnvironment.getApplication();
        var receiver = new ReleaseResumeReceiver();
        receiver.onReceive(context, null);
        receiver.onReceive(context, new Intent("synthetic"));
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test public void disabledEndpointDoesNotProcessSdkRequests() {
        Context context = RuntimeEnvironment.getApplication();
        ReleaseServiceController.stop(context);
        var service = Robolectric.buildService(McsEntryService.class).create().get();
        service.onStartCommand(new Intent().putExtra("type", 12289), 0, 1);
        assertTrue(context.getSharedPreferences("poc_state", 0).getAll().isEmpty());
        assertTrue(context.getSharedPreferences("sdk_registration_research", 0).getAll().isEmpty());
    }
}
