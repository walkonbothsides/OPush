package com.coloros.mcs;

import static org.junit.Assert.*;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ConnectionLogTest {
    static void setValidated(CnSessionService service, boolean validated) {
        var manager = service.getSystemService(ConnectivityManager.class);
        var caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance();
        Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        if (validated) Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        Shadows.shadowOf(manager).setNetworkCapabilities(manager.getActiveNetwork(), caps);
    }

    @Test public void timeoutRechecksNetworkWhenCallbackIsLate() {
        var controller = Robolectric.buildService(CnSessionService.class).create();
        try {
            var service = controller.get();
            setValidated(service, true);
            service.connectionLog.offline(false);
            setValidated(service, false);
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMinutes(1));
            setValidated(service, true);
            service.connectionLog.connected();
            assertFalse(ServiceEventLog.read(service).contains("SESSION_OFFLINE_TIMEOUT"));
        } finally { controller.destroy(); }
    }

    @Test public void validationLossCancelsSessionAndRestartsAlertWindowOnRecovery() {
        var controller = Robolectric.buildService(CnSessionService.class).create();
        try {
            var service = controller.get();
            var log = service.connectionLog;
            var main = Shadows.shadowOf(android.os.Looper.getMainLooper());
            setValidated(service, true);
            service.networkChanged();
            var control = new CnSessionConnection.Control();
            org.robolectric.util.ReflectionHelpers.setField(service, "connection", control);
            log.offline(false);
            log.offline(true);
            log.offline(true);
            main.idleFor(java.time.Duration.ofSeconds(59));
            setValidated(service, false);
            service.networkChanged();
            assertEquals("NETWORK_CHANGED", control.reason());
            for (int attempt = 0; attempt < 5; attempt++) log.offline(true);
            main.idleFor(java.time.Duration.ofMinutes(5));
            setValidated(service, true);
            service.networkChanged();
            log.offline(false);
            log.offline(true);
            main.idleFor(java.time.Duration.ofSeconds(59));
            assertFalse(ServiceEventLog.read(service).contains("SESSION_RECONNECT_FAILED"));
            assertFalse(ServiceEventLog.read(service).contains("SESSION_OFFLINE_TIMEOUT"));
            main.idleFor(java.time.Duration.ofSeconds(1));
            assertTrue(ServiceEventLog.read(service).contains("SESSION_OFFLINE_TIMEOUT"));
        } finally { controller.destroy(); }
    }

    @Test public void disconnectDoesNotCountAsFailedReconnectAndRecoveryCancelsTimeout() {
        var controller = Robolectric.buildService(CnSessionService.class).create();
        try {
            var service = controller.get();
            setValidated(service, true);
            var log = service.connectionLog;
            log.offline(true);
            log.offline(true);
            log.offline(true);
            assertFalse(ServiceEventLog.read(service).contains("SESSION_RECONNECT_FAILED"));
            log.connected();
            var main = Shadows.shadowOf(android.os.Looper.getMainLooper());
            main.idleFor(java.time.Duration.ofSeconds(61));
            assertFalse(ServiceEventLog.read(service).contains("SESSION_OFFLINE_TIMEOUT"));
            log.offline(false);
            for (int attempt = 0; attempt < 4; attempt++) log.offline(true);
            main.idleFor(java.time.Duration.ofSeconds(61));
            assertEquals(1, ServiceEventLog.read(service).split("SESSION_RECONNECT_FAILED", -1).length - 1);
            assertFalse(ServiceEventLog.read(service).contains("SESSION_OFFLINE_TIMEOUT"));
            log.connected();
            log.offline(false);
            main.idleFor(java.time.Duration.ofSeconds(59));
            assertFalse(ServiceEventLog.read(service).contains("SESSION_OFFLINE_TIMEOUT"));
            main.idleFor(java.time.Duration.ofSeconds(1));
            assertTrue(ServiceEventLog.read(service).contains("SESSION_OFFLINE_TIMEOUT"));
        } finally { controller.destroy(); }
    }
}
