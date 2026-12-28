package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.Intent;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class EnrollmentResumeTest {
    @Test public void cachedSuccessChecksRestoredStateWithoutRepeatingEnrollment() {
        Context context = RuntimeEnvironment.getApplication();
        android.content.SharedPreferences report = context.getSharedPreferences(
                "cloud_research_httpdns_diagnostic", Context.MODE_PRIVATE);
        for (boolean hasId : new boolean[]{true, false}) {
            report.edit().clear().putString("result", "DEVICE_ENROLLMENT_ACCEPTED")
                    .putInt("server_code", 0).commit();
            context.getSharedPreferences("enrollment_state", Context.MODE_PRIVATE).edit()
                    .putString("device_id", hasId ? "synthetic-private-id" : "").commit();
            Intent intent = new Intent(context, DeviceEnrollmentResearchActivity.class)
                    .putExtra("sendEnrollment", true);
            try (var activity = Robolectric.buildActivity(DeviceEnrollmentResearchActivity.class, intent)) {
                activity.create();
                assertEquals("DEVICE_ENROLLMENT_ACCEPTED", report.getString("result", ""));
                assertEquals(hasId, report.getBoolean("persisted_device_id_present_on_reopen", !hasId));
                assertFalse(report.contains("post_body_write_started"));
                assertFalse(report.getAll().toString().contains("synthetic-private-id"));
            }
        }
    }

    @Test public void runningReportIsPreservedWithoutResubmitting() {
        Context context = RuntimeEnvironment.getApplication();
        android.content.SharedPreferences report = context.getSharedPreferences(
                "cloud_research_httpdns_diagnostic", Context.MODE_PRIVATE);
        report.edit().putString("result", "RUNNING").commit();
        Intent intent = new Intent(context, DeviceEnrollmentResearchActivity.class).putExtra("sendEnrollment", true);
        try (var activity = Robolectric.buildActivity(DeviceEnrollmentResearchActivity.class, intent)) {
            activity.create();
            assertEquals("RUNNING", report.getString("result", ""));
            assertEquals(1, report.getAll().size());
        }
    }

    @Test public void refusesConflictingModesBeforeCreatingReports() {
        Context context = RuntimeEnvironment.getApplication();
        Intent intent = new Intent(context, DeviceEnrollmentResearchActivity.class)
                .putExtra("sendEnrollment", true).putExtra("probeCnTransport", true);
        try (var activity = Robolectric.buildActivity(DeviceEnrollmentResearchActivity.class, intent)) {
            activity.create();
            assertTrue(context.getSharedPreferences("cn_transport_probe", Context.MODE_PRIVATE).getAll().isEmpty());
            assertTrue(context.getSharedPreferences("cloud_research_httpdns_diagnostic", Context.MODE_PRIVATE).getAll().isEmpty());
        }
    }

    @Test public void offlineRecheckCannotBeCombinedWithEitherNetworkMode() {
        Context context = RuntimeEnvironment.getApplication();
        for (String mode : new String[]{"sendEnrollment", "probeCnTransport"}) {
            Intent intent = new Intent(context, DeviceEnrollmentResearchActivity.class)
                    .putExtra("recheckOfflineInputs", true).putExtra(mode, true);
            try (var activity = Robolectric.buildActivity(DeviceEnrollmentResearchActivity.class, intent)) {
                activity.create();
                for (String name : new String[]{"enrollment_preflight_v2", "cn_transport_probe",
                        "cloud_research_httpdns_diagnostic"})
                    assertTrue(context.getSharedPreferences(name, 0).getAll().isEmpty());
            }
        }
    }

    @Test public void retryIsRejectedIfAnyPreviousPostStartedOrEvidenceIsMissing() {
        Context context = RuntimeEnvironment.getApplication();
        var prior = context.getSharedPreferences("cloud_research_httpdns_diagnostic", 0);
        prior.edit().putString("result", "DEVICE_ENROLLMENT_FAILED")
                .putString("stage", "SAMPLE_MMKV_INITIALIZATION")
                .putString("failure_class", "UnsatisfiedLinkError")
                .putInt("discovery_http_status", 0).commit();
        Intent intent = new Intent(context, DeviceEnrollmentResearchActivity.class)
                .putExtra("sendEnrollment", true).putExtra("retryAfterOfflineNativeFailure", true);
        for (boolean writeStarted : new boolean[]{true, false}) {
            if (writeStarted) prior.edit().putBoolean("post_body_write_started", true).commit();
            else prior.edit().remove("post_body_write_started").commit();
            try (var activity = Robolectric.buildActivity(DeviceEnrollmentResearchActivity.class, intent)) {
                activity.create();
                assertTrue(context.getSharedPreferences("cloud_research_httpdns_diagnostic_v2", 0)
                        .getAll().isEmpty());
                assertEquals("DEVICE_ENROLLMENT_FAILED", prior.getString("result", ""));
            }
        }
    }

    @Test public void correctedAttemptGuardAndEarlierFailureAreBothPreserved() {
        Context context = RuntimeEnvironment.getApplication();
        var prior = context.getSharedPreferences("cloud_research_httpdns_diagnostic", 0);
        prior.edit().putString("result", "DEVICE_ENROLLMENT_FAILED")
                .putString("stage", "SAMPLE_MMKV_INITIALIZATION")
                .putString("failure_class", "UnsatisfiedLinkError")
                .putBoolean("post_body_write_started", false).putInt("discovery_http_status", 0).commit();
        var corrected = context.getSharedPreferences("cloud_research_httpdns_diagnostic_v2", 0);
        corrected.edit().putString("result", "RUNNING").commit();
        Intent intent = new Intent(context, DeviceEnrollmentResearchActivity.class)
                .putExtra("sendEnrollment", true).putExtra("retryAfterOfflineNativeFailure", true);
        try (var activity = Robolectric.buildActivity(DeviceEnrollmentResearchActivity.class, intent)) {
            activity.create();
            assertEquals(5, prior.getAll().size());
            assertEquals("RUNNING", corrected.getString("result", ""));
            assertEquals(1, corrected.getAll().size());
            assertFalse(DeviceEnrollmentResearchActivity.deviceEnrollmentAccepted(context));
            corrected.edit().putString("result", "DEVICE_ENROLLMENT_ACCEPTED").commit();
            assertTrue(DeviceEnrollmentResearchActivity.deviceEnrollmentAccepted(context));
        }
    }
}
