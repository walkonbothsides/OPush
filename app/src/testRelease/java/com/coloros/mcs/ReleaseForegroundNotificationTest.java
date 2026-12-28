package com.coloros.mcs;

import static org.junit.Assert.*;

import android.app.Notification;
import android.app.NotificationManager;
import android.os.Looper;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ReleaseForegroundNotificationTest {
    @Test public void sharedNotificationFollowsOnlyTheLiveSession() {
        var endpoint = Robolectric.buildService(CompatibilityService.class).create();
        var session = Robolectric.buildService(CnSessionService.class).create();
        var manager = endpoint.get().getSystemService(NotificationManager.class);
        try {
            assertEquals(Shadows.shadowOf(endpoint.get()).getLastForegroundNotificationId(),
                    Shadows.shadowOf(session.get()).getLastForegroundNotificationId());
            assertStatus(manager, "推送服务运行中");
            var service = session.get();
            service.getSharedPreferences(CnSessionService.STATE, 0).edit()
                    .putString("attempt_report", "live").commit();
            CnSessionService.recordConnection(service, "old", true, 1);
            assertStatus(manager, "推送服务运行中");
            CnSessionService.recordConnection(service, "live", true, 2);
            assertStatus(manager, "推送服务运行中 · 已连接");
            CompatibilityService.setConnected(service, false);
            assertStatus(manager, "推送服务运行中 · 正在重连");
            CompatibilityService.setConnected(service, true);
            session.destroy();
            assertStatus(manager, "推送服务运行中");
        } finally {
            endpoint.destroy();
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, manager.getActiveNotifications().length);
    }

    private static void assertStatus(NotificationManager manager, String expected) {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        var notifications = manager.getActiveNotifications();
        assertEquals(1, notifications.length);
        assertEquals(CompatibilityService.NOTIFICATION_ID, notifications[0].getId());
        var item = notifications[0].getNotification();
        assertEquals("OPush", item.extras.getString(Notification.EXTRA_TITLE));
        assertEquals(expected, item.extras.getString(Notification.EXTRA_TEXT));
        assertNotEquals(0, item.flags & Notification.FLAG_ONLY_ALERT_ONCE);
    }
}
