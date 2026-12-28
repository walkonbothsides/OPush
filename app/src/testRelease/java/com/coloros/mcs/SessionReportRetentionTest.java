package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.Context;
import java.io.File;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SessionReportRetentionTest {
    @Test public void trimsOnlyOldFinishedReportsAndPreservesRunningRecentAndReferencedOnes() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        long now = System.currentTimeMillis() + SessionReportRetention.GRACE_MS * 2;
        String active = "cn_service_run_100";
        String connected = "cn_service_run_1_attempt_1";
        context.getSharedPreferences(CnSessionService.STATE, 0).edit()
                .putInt("run_sequence", 100).putString("run_report", active)
                .putString("attempt_report", active + "_attempt_1")
                .putString("last_connected_attempt", connected).commit();
        for (int i = 1; i <= 22; i++) report(context, "cn_service_run_" + i, i == 3 ? "RUNNING" : "STOPPED",
                false, now, false);
        report(context, active, "RUNNING", false, now, false);
        for (int i = 1; i <= 75; i++) report(context, "cn_service_run_1_attempt_" + i,
                i == 2 ? "RUNNING" : i == 3 ? "UNKNOWN" : "CN_SESSION_FAILED", true, now, i == 4);
        report(context, active + "_attempt_1", "RUNNING", true, now, false);
        report(context, "cn_session_state_unrelated", "STOPPED", false, now, false);
        report(context, "cn_service_run_999", "STOPPED", false, now, false);
        SessionReportRetention.prune(context, active, now);
        assertTrue(file(context, "cn_service_run_1").exists());
        assertFalse(file(context, "cn_service_run_2").exists());
        assertTrue(file(context, "cn_service_run_3").exists());
        assertFalse(file(context, "cn_service_run_4").exists());
        assertTrue(file(context, "cn_service_run_22").exists());
        assertTrue(file(context, connected).exists());
        assertTrue(file(context, "cn_service_run_1_attempt_2").exists());
        assertTrue(file(context, "cn_service_run_1_attempt_3").exists());
        assertTrue(file(context, "cn_service_run_1_attempt_4").exists());
        assertFalse(file(context, "cn_service_run_1_attempt_5").exists());
        assertTrue(file(context, "cn_service_run_1_attempt_75").exists());
        assertTrue(file(context, active).exists());
        assertTrue(file(context, active + "_attempt_1").exists());
        assertTrue(file(context, "cn_session_state_unrelated").exists());
        assertTrue(file(context, "cn_service_run_999").exists());
        assertEquals(connected, CnSessionService.previousConnection(context));
    }

    private static void report(Context context, String name, String result, boolean attempt, long now, boolean recent)
            throws Exception {
        var edit = context.getSharedPreferences(name, 0).edit().putString("result", result);
        if (attempt) edit.putBoolean("service_owned", true).putString("profile", "INDEPENDENT_JCA_RUNTIME_INPUTS");
        else edit.putLong("started_elapsed_ms", 1);
        assertTrue(edit.commit());
        File file = file(context, name);
        if (!file.exists()) {
            assertTrue(file.getParentFile().isDirectory() || file.getParentFile().mkdirs());
            assertTrue(file.createNewFile());
        }
        assertTrue(file.setLastModified(recent ? now - 1000 : now - SessionReportRetention.GRACE_MS * 2));
    }

    private static File file(Context context, String name) {
        return new File(new File(context.getApplicationInfo().dataDir, "shared_prefs"), name + ".xml");
    }
}
