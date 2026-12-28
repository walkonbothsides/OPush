package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CnSessionResumeReceiverTest {
    @Test public void privateReceiverRestoresOnlyEnabledSessionAfterBootOrUpdate() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        assertFalse(context.getPackageManager().getReceiverInfo(
                new ComponentName(context, CnSessionResumeReceiver.class), 0).exported);
        var state = context.getSharedPreferences(CnSessionService.STATE, 0);
        state.edit().putBoolean("wanted", true).commit();
        for (String action : new String[]{Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED}) {
            new CnSessionResumeReceiver().onReceive(context, new Intent(action));
            Intent started = Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
            assertNotNull(started);
            assertEquals(new ComponentName(context, CnSessionService.class), started.getComponent());
            assertEquals(CnSessionService.RESUME, started.getAction());
            assertNull(started.getExtras());
            assertEquals(action, state.getString("resume_trigger", ""));
        }
        assertTrue(context.getSharedPreferences("app_registration_cloud", 0).getAll().isEmpty());
        assertTrue(context.getSharedPreferences("registration_callback_delivery", 0).getAll().isEmpty());
    }

    @Test public void stoppedSessionAndUnrelatedBroadcastDoNotStartNetworkService() {
        Context context = RuntimeEnvironment.getApplication();
        var receiver = new CnSessionResumeReceiver();
        receiver.onReceive(context, new Intent(Intent.ACTION_BOOT_COMPLETED));
        var state = context.getSharedPreferences(CnSessionService.STATE, 0);
        state.edit().putBoolean("wanted", true).commit();
        receiver.onReceive(context, null);
        receiver.onReceive(context, new Intent("synthetic"));
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }
}
