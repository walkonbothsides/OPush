package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.ComponentName;
import android.content.Context;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ConnectContractResearchTest {
    @Test public void privateProbeRejectsMissingSampleWithoutChangingCloudOrCallbackState() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        assertFalse(context.getPackageManager().getActivityInfo(new ComponentName(context,
                ConnectContractResearchActivity.class), 0).exported);
        var cloud = context.getSharedPreferences("app_registration_cloud", 0);
        var callback = context.getSharedPreferences("registration_callback_delivery", 0);
        cloud.edit().putString("result", "APP_REGISTRATION_ACCEPTED").commit();
        callback.edit().putString("result", "CALLBACK_DISPATCHED").commit();
        var beforeCloud = cloud.getAll();
        var beforeCallback = callback.getAll();
        assertEquals("CONNECT_CONTRACT_FAILED", ConnectContractResearchActivity.inspect(context));
        var report = context.getSharedPreferences("connect_contract_preflight", 0);
        assertEquals("FIXED_SAMPLE", report.getString("stage", ""));
        assertEquals(0, report.getInt("connect_frame_cases", -1));
        assertEquals(0, report.getInt("control_frame_cases", -1));
        assertFalse(report.getBoolean("network_request_sent", true));
        assertFalse(report.getBoolean("cloud_state_read", true));
        assertFalse(report.getBoolean("sdk_callback_sent", true));
        assertFalse(report.getBoolean("cloud_session_verified", true));
        assertEquals(beforeCloud, cloud.getAll());
        assertEquals(beforeCallback, callback.getAll());
    }
}
