package com.coloros.mcs;

import static org.junit.Assert.*;
import android.app.Notification;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CompatibilityServiceTest {
    @Test @Config(sdk = 35)
    public void modernAndroidUsesDeclaredSpecialUseType() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        int type = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
        assertEquals(type, context.getPackageManager().getServiceInfo(
                new ComponentName(context, CompatibilityService.class), 0).getForegroundServiceType());
        var controller = Robolectric.buildService(CompatibilityService.class).create();
        try {
            assertEquals(type, controller.get().getForegroundServiceType());
            assertNotNull(Shadows.shadowOf(controller.get()).getLastForegroundNotification());
        } finally { controller.destroy(); }
    }

    @Test public void foregroundEndpointHasVisibleNotificationAndCannotBeStartedExternally() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        assertFalse(context.getPackageManager().getServiceInfo(new ComponentName(context,
                CompatibilityService.class), 0).exported);
        var controller = Robolectric.buildService(CompatibilityService.class).create();
        try {
            var service = controller.get();
            Notification notification = Shadows.shadowOf(service).getLastForegroundNotification();
            assertNotNull(notification);
            assertEquals("mcs_compatibility", notification.getChannelId());
            assertNotEquals(0, notification.flags & Notification.FLAG_ONGOING_EVENT);
            assertEquals("release".equals(BuildConfig.BUILD_TYPE) ? Service.START_STICKY
                    : Service.START_NOT_STICKY, service.onStartCommand(null, 0, 1));
            assertNull(service.onBind(null));
            assertTrue(context.getSharedPreferences("poc_state", 0).getAll().isEmpty());
        } finally { controller.destroy(); }
    }
}
