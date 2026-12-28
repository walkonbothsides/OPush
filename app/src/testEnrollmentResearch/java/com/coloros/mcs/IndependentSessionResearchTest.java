package com.coloros.mcs;

import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class IndependentSessionResearchTest {
    @Test public void savedRegistrationAloneCannotReplaceMissingOemRuntime() {
        var context = RuntimeEnvironment.getApplication();
        context.getApplicationInfo().flags |= android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE;
        context.getApplicationInfo().flags &= ~android.content.pm.ApplicationInfo.FLAG_SYSTEM;
        org.robolectric.shadows.ShadowProcess.setUid(10051);
        context.getSharedPreferences("connect_contract_preflight", 0).edit()
                .putString("result", "CONNECT_CONTRACT_MATCH").putInt("session_crypto_cases", 9).commit();
        context.getSharedPreferences("cloud_research_httpdns_diagnostic_v2", 0).edit()
                .putString("result", "DEVICE_ENROLLMENT_ACCEPTED").commit();
        var own = context.getSharedPreferences("enrollment_state", 0);
        own.edit().putString("device_id", "synthetic-own-id").commit();
        var guard = context.getSharedPreferences("cn_session_research_v19", 0);
        guard.edit().putString("result", "synthetic-preserved").commit();
        try (var result = IndependentSessionResearch.prepare(context)) {
            assertEquals("SESSION_INPUTS_FAILED", result.result);
            assertNull(result.frame);
            assertNull(result.key);
        }
        var report = context.getSharedPreferences(IndependentSessionResearch.REPORT, 0);
        assertEquals("FIXED_RUNTIME", report.getString("stage", ""));
        assertFalse(report.getBoolean("network_request_sent", true));
        assertFalse(report.getBoolean("runtime_provider_inputs_valid_shape", true));
        assertEquals("synthetic-own-id", own.getString("device_id", ""));
        assertEquals("synthetic-preserved", guard.getString("result", ""));
    }

    @Test public void requiresVerifiedCryptoContractBeforeAnyInputUseAndPreservesGuards() {
        var context = RuntimeEnvironment.getApplication();
        var prior = context.getSharedPreferences("cn_session_research_v11", 0);
        prior.edit().putString("result", "CN_SESSION_FAILED").commit();
        try (var result = IndependentSessionResearch.prepare(context)) {
            assertEquals("SESSION_INPUTS_FAILED", result.result);
            assertNull(result.frame);
            assertNull(result.key);
        }
        var report = context.getSharedPreferences(IndependentSessionResearch.REPORT, 0);
        assertEquals("PRECONDITIONS", report.getString("stage", ""));
        assertFalse(report.getBoolean("network_request_sent", true));
        assertFalse(report.getBoolean("runtime_provider_inputs_valid_shape", true));
        assertFalse(report.getBoolean("provider_inputs_exported_or_persisted", true));
        assertEquals("CN_SESSION_FAILED", prior.getString("result", ""));
        assertEquals(1, prior.getAll().size());
    }

    @Test public void closingPreparedMaterialErasesSessionKeyAndFrame() {
        byte[] key = new byte[16], frame = {1, 2, 3};
        java.util.Arrays.fill(key, (byte) 7);
        var prepared = new SessionInputsResearchActivity.Prepared("SESSION_INPUTS_READY", frame, null, key);
        prepared.close();
        assertArrayEquals(new byte[16], key);
        assertArrayEquals(new byte[3], frame);
        prepared.close();
    }
}
