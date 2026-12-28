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
public class CnSessionControlsTest {
    @Test public void privateScreenPreservesExistingAttemptAndCannotRetry() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        assertFalse(context.getPackageManager().getActivityInfo(new ComponentName(context,
                CnSessionResearchActivity.class), 0).exported);
        var prior = context.getSharedPreferences("cn_session_research", 0);
        prior.edit().putString("result", "CN_SESSION_FAILED").putString("stage", "CN_LONG_ROUTE").commit();
        var second = context.getSharedPreferences("cn_session_research_v2", 0);
        second.edit().putString("result", "CN_SESSION_FAILED").putString("stage", "CONNACK").commit();
        var third = context.getSharedPreferences("cn_session_research_v3", 0);
        third.edit().putString("result", "CN_SESSION_FAILED").putString("stage", "CONNACK").commit();
        var fourth = context.getSharedPreferences("cn_session_research_v4", 0);
        fourth.edit().putString("result", "CN_SESSION_FAILED").putBoolean("cloud_session_accepted", true).commit();
        var fifth = context.getSharedPreferences("cn_session_research_v5", 0);
        fifth.edit().putString("result", "CN_SESSION_FAILED").putBoolean("cloud_session_accepted", true).commit();
        var sixth = context.getSharedPreferences("cn_session_research_v6", 0);
        sixth.edit().putString("result", "CN_SESSION_FAILED").putBoolean("cloud_session_accepted", true).commit();
        var seventh = context.getSharedPreferences("cn_session_research_v7", 0);
        seventh.edit().putString("result", "CN_SESSION_FAILED").putInt("later_connack_code", 3).commit();
        var eighth = context.getSharedPreferences("cn_session_research_v8", 0);
        eighth.edit().putString("result", "CN_SESSION_FAILED").putInt("selected_port", 8080).commit();
        var ninth = context.getSharedPreferences("cn_session_research_v9", 0);
        ninth.edit().putString("result", "CN_SESSION_FAILED").putBoolean("ping_write_started", false).commit();
        var tenth = context.getSharedPreferences("cn_session_research_v10", 0);
        tenth.edit().putString("result", "CN_SESSION_FAILED")
                .putString("profile", "ORIGINAL_LEGACY_UNWRAPPED").commit();
        var eleventh = context.getSharedPreferences("cn_session_research_v11", 0);
        eleventh.edit().putString("result", "CN_SESSION_FAILED")
                .putString("profile", "LEGACY_OPTIONAL_FIELDS_ABSENT").commit();
        var twelfth = context.getSharedPreferences("cn_session_research_v12", 0);
        twelfth.edit().putString("result", "CN_SESSION_PING_CONFIRMED").commit();
        var thirteenth = context.getSharedPreferences("cn_session_research_v13", 0);
        thirteenth.edit().putString("result", "CN_SESSION_FAILED").putString("stage", "OBSERVE_IDLE").commit();
        var fourteenth = context.getSharedPreferences("cn_session_research_v14", 0);
        fourteenth.edit().putString("result", "CN_SESSION_MULTIPLE_PINGS_CONFIRMED").commit();
        var fifteenth = context.getSharedPreferences("cn_session_research_v15", 0);
        fifteenth.edit().putString("result", "CN_SESSION_PUBLISH_OBSERVED").commit();
        var sixteenth = context.getSharedPreferences("cn_session_research_v16", 0);
        sixteenth.edit().putString("result", "CN_SESSION_FAILED").putInt("discovery_http_status", 0).commit();
        var seventeenth = context.getSharedPreferences("cn_session_research_v17", 0);
        seventeenth.edit().putString("result", "CN_SESSION_PUBLISH_DECODED").commit();
        var eighteenth = context.getSharedPreferences("cn_session_research_v18", 0);
        eighteenth.edit().putString("result", "CN_SESSION_NOTIFICATION_ACK_WRITTEN").commit();
        assertEquals("cn_session_research_v19", CnSessionResearchActivity.REPORT_NAME);
        assertEquals(8080, CnSessionResearchActivity.REQUESTED_PORT);
        assertEquals(8, CnSessionResearchActivity.PING_ROUNDS);
        var report = context.getSharedPreferences(CnSessionResearchActivity.REPORT_NAME, 0);
        report.edit().putString("result", "RUNNING").commit();
        try (var controller = Robolectric.buildActivity(CnSessionResearchActivity.class)) {
            var activity = controller.create().get();
            LinearLayout content = (LinearLayout) ((android.widget.FrameLayout)
                    activity.findViewById(android.R.id.content)).getChildAt(0);
            assertFalse(((Button) content.getChildAt(1)).isEnabled());
            assertEquals("RUNNING", report.getString("result", ""));
            assertEquals(1, report.getAll().size());
            assertEquals("CN_SESSION_FAILED", prior.getString("result", ""));
            assertEquals("CN_LONG_ROUTE", prior.getString("stage", ""));
            assertEquals(2, prior.getAll().size());
            assertEquals("CN_SESSION_FAILED", second.getString("result", ""));
            assertEquals("CONNACK", second.getString("stage", ""));
            assertEquals(2, second.getAll().size());
            assertEquals("CN_SESSION_FAILED", third.getString("result", ""));
            assertEquals("CONNACK", third.getString("stage", ""));
            assertEquals(2, third.getAll().size());
            assertEquals("CN_SESSION_FAILED", fourth.getString("result", ""));
            assertTrue(fourth.getBoolean("cloud_session_accepted", false));
            assertEquals(2, fourth.getAll().size());
            assertEquals("CN_SESSION_FAILED", fifth.getString("result", ""));
            assertTrue(fifth.getBoolean("cloud_session_accepted", false));
            assertEquals(2, fifth.getAll().size());
            assertEquals("CN_SESSION_FAILED", sixth.getString("result", ""));
            assertTrue(sixth.getBoolean("cloud_session_accepted", false));
            assertEquals(2, sixth.getAll().size());
            assertEquals("CN_SESSION_FAILED", seventh.getString("result", ""));
            assertEquals(3, seventh.getInt("later_connack_code", -1));
            assertEquals(2, seventh.getAll().size());
            assertEquals("CN_SESSION_FAILED", eighth.getString("result", ""));
            assertEquals(8080, eighth.getInt("selected_port", 0));
            assertEquals(2, eighth.getAll().size());
            assertEquals("CN_SESSION_FAILED", ninth.getString("result", ""));
            assertFalse(ninth.getBoolean("ping_write_started", true));
            assertEquals(2, ninth.getAll().size());
            assertEquals("CN_SESSION_FAILED", tenth.getString("result", ""));
            assertEquals("ORIGINAL_LEGACY_UNWRAPPED", tenth.getString("profile", ""));
            assertEquals(2, tenth.getAll().size());
            assertEquals("CN_SESSION_FAILED", eleventh.getString("result", ""));
            assertEquals("LEGACY_OPTIONAL_FIELDS_ABSENT", eleventh.getString("profile", ""));
            assertEquals(2, eleventh.getAll().size());
            assertTrue(context.getSharedPreferences("session_inputs_preflight", 0).getAll().isEmpty());
            assertEquals("CN_SESSION_PING_CONFIRMED", twelfth.getString("result", ""));
            assertEquals(1, twelfth.getAll().size());
            assertEquals("CN_SESSION_FAILED", thirteenth.getString("result", ""));
            assertEquals("OBSERVE_IDLE", thirteenth.getString("stage", ""));
            assertEquals(2, thirteenth.getAll().size());
            assertEquals("CN_SESSION_MULTIPLE_PINGS_CONFIRMED", fourteenth.getString("result", ""));
            assertEquals(1, fourteenth.getAll().size());
            assertEquals("CN_SESSION_PUBLISH_OBSERVED", fifteenth.getString("result", ""));
            assertEquals(1, fifteenth.getAll().size());
            assertEquals("CN_SESSION_FAILED", sixteenth.getString("result", ""));
            assertEquals(0, sixteenth.getInt("discovery_http_status", -1));
            assertEquals(2, sixteenth.getAll().size());
            assertEquals("CN_SESSION_PUBLISH_DECODED", seventeenth.getString("result", ""));
            assertEquals(1, seventeenth.getAll().size());
            assertEquals("CN_SESSION_NOTIFICATION_ACK_WRITTEN", eighteenth.getString("result", ""));
            assertEquals(1, eighteenth.getAll().size());
        }
    }
}
