package com.coloros.mcs;

import static org.junit.Assert.*;
import org.junit.Test;

public class ReleaseLogEventTest {
    @Test public void historicalTitlesUseCurrentWordingWithoutChangingRawRecords() {
        String source = "12-19 00:05:02  旧标题  event=CALLBACK_DISPATCHED  app=sample.shop";
        var callback = ReleaseLogEvent.parse(source, false).get(0);
        assertEquals("系统已受理注册回调", callback.title());
        assertEquals(source, callback.raw());
        assertEquals("旧标题", ReleaseLogEvent.parse("旧标题  event=UNKNOWN_EVENT", false).get(0).title());
    }

    @Test public void onlyConsecutiveHeartbeatsOnSameDayAreMerged() {
        String beat = "  收到云端心跳响应  event=SESSION_HEARTBEAT\n";
        String source = "12-18 23:59:00" + beat + "12-19 00:01:00" + beat
                + "12-19 00:02:00  连接中断  event=SESSION_BACKOFF\n"
                + "12-19 00:03:00" + beat + "12-19 00:04:00" + beat;
        var rows = ReleaseLogEvent.parse(source, true);
        assertEquals(4, rows.size());
        assertEquals(2, rows.get(0).count());
        assertEquals("00:04:00", rows.get(0).time());
        assertTrue(rows.get(0).raw().contains("00:03:00"));
        assertFalse(rows.get(1).matches(4, "", ""));
        assertTrue(rows.get(1).matches(3, "", ""));
        assertEquals(5, ReleaseLogEvent.parse(source, false).size());
    }

    @Test public void onlyEscalatedAndTerminalConnectionFailuresAreRed() {
        for (String code : new String[]{"SESSION_ATTEMPT_FAILED", "SESSION_BACKOFF", "SESSION_CONNECTED",
                "SESSION_RECONNECT_FAILED", "SESSION_OFFLINE_TIMEOUT", "SESSION_CONNECTION_FAILED",
                "SESSION_INPUTS_FAILED", "SESSION_MESSAGE_BLOCKED"}) {
            var event = ReleaseLogEvent.parse("12-22 16:34:00  连接  event=" + code, false).get(0);
            assertTrue(code, event.matches(3, "", ""));
            assertEquals(code, code.equals("SESSION_CONNECTED"), event.success());
            assertEquals(code, !java.util.Set.of("SESSION_ATTEMPT_FAILED", "SESSION_BACKOFF",
                    "SESSION_CONNECTED").contains(code), event.matches(4, "", ""));
        }
    }

    @Test public void searchCombinesCategoryAppAndTextWithoutReadingMetadataFromBody() {
        String source = "12-19 00:04:00  收到推送  seq=2  app=sample.chat  body=\"  event=SESSION_BACKOFF\"\n"
                + "12-19 00:04:01  收到通知 sample.chat / mini  id=1\n"
                + "12-19 00:05:02  应用登记失败  event=APP_REGISTRATION_FAILED  app=sample.shop  reason=TIMEOUT\n";
        var rows = ReleaseLogEvent.parse(source, true);
        assertTrue(rows.get(0).matches(4, "timeout", ""));
        assertTrue(rows.get(0).matches(2, "商店", "商店"));
        assertFalse(rows.get(0).matches(1, "", ""));
        assertTrue(rows.get(1).matches(1, "SAMPLE", ""));
        assertFalse(rows.get(2).matches(4, "", ""));
        assertFalse(rows.get(2).matches(1, "sample.shop", ""));
        assertTrue(ReleaseLogEvent.parse("", true).isEmpty());
    }
}
