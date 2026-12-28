package com.coloros.mcs;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class DiagnosticLogTest {
    @Test public void eventsAreStructuredAndClearRemovesHistory() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        ServiceEventLog.clear(context);
        ServiceEventLog.record(context, "SESSION_CONNECTED");
        var files = DiagnosticLog.history(context);
        assertFalse(files.isEmpty());
        var file = files.get(files.size() - 1);
        var item = new JSONObject(new String(Files.readAllBytes(file.toPath()),
                StandardCharsets.UTF_8).trim());
        assertEquals("SESSION_CONNECTED", item.getString("event"));
        assertTrue(item.getString("msg").contains("推送连接成功"));
        assertTrue(item.getString("ts").matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T.*"));
        assertTrue(item.getInt("pid") >= 0);
        assertTrue(item.getInt("seq") > 0);
        ServiceEventLog.clear(context);
        assertTrue(DiagnosticLog.history(context).isEmpty());
    }
}
