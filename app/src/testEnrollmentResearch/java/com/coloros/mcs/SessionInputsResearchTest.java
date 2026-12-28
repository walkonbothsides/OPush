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
public class SessionInputsResearchTest {
    @Test public void legacyBranchRequiresOwnIdentityAndEmptyCryptoFields() {
        String[] fields = {"synthetic-own-device", null, null, "", "", "", ""};
        SessionInputsResearchActivity.validateFields(fields, "synthetic-own-device", "", true);
        assertThrows(IllegalStateException.class, () -> SessionInputsResearchActivity.validateFields(
                fields, "synthetic-different-device", "", true));
        assertThrows(IllegalStateException.class, () -> SessionInputsResearchActivity.validateFields(
                fields, "synthetic-own-device", "a5".repeat(128), true));
        assertThrows(IllegalStateException.class, () -> SessionInputsResearchActivity.validateFields(
                fields, "synthetic-own-device", "", false));
        for (int i : new int[]{1, 2, 3, 4, 5, 6}) {
            String[] changed = fields.clone();
            changed[i] = "unexpected";
            assertThrows(IllegalStateException.class, () -> SessionInputsResearchActivity.validateFields(
                    changed, "synthetic-own-device", "", true));
        }
    }
    @Test public void envelopeRequiresWholeRsaBlockInsteadOfNonemptyNativeError() {
        assertTrue(SessionInputsResearchActivity.validEnvelope("a5".repeat(128)));
        for (String value : new String[]{"", "a5".repeat(5), "a5".repeat(127),
                "a5".repeat(129), "g0".repeat(128)})
            assertFalse(SessionInputsResearchActivity.validEnvelope(value));
        assertFalse(SessionInputsResearchActivity.validEnvelope(null));
    }
    @Test public void privateProbeRequiresContractAndOwnAcceptedStateWithoutChangingGuards() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        assertFalse(context.getPackageManager().getActivityInfo(new ComponentName(context,
                SessionInputsResearchActivity.class), 0).exported);
        assertTrue(java.util.Arrays.asList(context.getPackageManager().getPackageInfo(
                context.getPackageName(), android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions)
                .contains("android.permission.ACCESS_WIFI_STATE"));
        var cloud = context.getSharedPreferences("cloud_research_httpdns_diagnostic", 0);
        var callback = context.getSharedPreferences("registration_callback_delivery", 0);
        cloud.edit().putString("result", "DEVICE_ENROLLMENT_ACCEPTED").commit();
        callback.edit().putString("result", "CALLBACK_DISPATCHED").commit();
        var beforeCloud = cloud.getAll();
        var beforeCallback = callback.getAll();
        var report = context.getSharedPreferences("session_inputs_preflight", 0);
        assertEquals("SESSION_INPUTS_FAILED", SessionInputsResearchActivity.inspect(context));
        assertEquals("PRECONDITIONS", report.getString("stage", ""));
        context.getSharedPreferences("connect_contract_preflight", 0).edit()
                .putString("result", "CONNECT_CONTRACT_MATCH").putInt("connect_frame_cases", 142)
                .putString("sample_version", "5.36.4").commit();
        assertEquals("SESSION_INPUTS_FAILED", SessionInputsResearchActivity.inspect(context));
        assertEquals("OWN_DEVICE_STATE", report.getString("stage", ""));
        for (String key : new String[]{"network_request_sent", "sdk_callback_sent",
                "cloud_session_verified", "raw_keys_exported", "session_envelope_present"})
            assertFalse(report.getBoolean(key, true));
        assertEquals(beforeCloud, cloud.getAll());
        assertEquals(beforeCallback, callback.getAll());
    }
}
