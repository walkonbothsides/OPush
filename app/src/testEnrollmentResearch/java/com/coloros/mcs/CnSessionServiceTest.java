package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.app.Service;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CnSessionServiceTest {
    @Test public void serviceDiagnosticsOnlyExposeConnectionHealth() {
        var controller = Robolectric.buildService(CnSessionService.class).create();
        try {
            var service = controller.get();
            service.getSharedPreferences("app_registration_state", 0).edit()
                    .putString("registration_id", "private-sentinel").commit();
            service.getSharedPreferences(CnSessionService.STATE, 0).edit()
                    .putString("phase", "CONNECTED").putBoolean("wanted", true)
                    .putString("attempt_report", "cn_service_run_1_attempt_1").commit();
            service.getSharedPreferences("cn_service_run_1_attempt_1", 0).edit()
                    .putBoolean("initial_connack_accepted", true).putInt("ping_responses", 3).commit();
            var output = new java.io.StringWriter();
            service.dump(null, new java.io.PrintWriter(output), new String[0]);
            assertTrue(output.toString().contains("connack_accepted=true"));
            assertTrue(output.toString().contains("ping_responses=3"));
            assertFalse(output.toString().contains("private-sentinel"));
        } finally { controller.destroy(); }
    }

    @Test public void screenBroadcastAdvancesRetryAndLeavesActiveSocketAlone() throws Exception {
        var controller = Robolectric.buildService(CnSessionService.class).create();
        var executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        try (var socket = new java.net.Socket()) {
            var service = controller.get();
            ConnectionLogTest.setValidated(service, true);
            service.registerSessionEvents();
            var control = new CnSessionConnection.Control();
            control.attach(socket);
            ReflectionHelpers.setField(service, "connection", control);
            service.sendBroadcast(new Intent(Intent.ACTION_SCREEN_ON));
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            assertFalse(socket.isClosed());
            assertNull(ReflectionHelpers.getField(service, "pendingRecovery"));
            ReflectionHelpers.setField(service, "connection", null);
            var battery = service.getSystemService(android.os.BatteryManager.class);
            Shadows.shadowOf(battery).setIsCharging(true);
            SessionRecovery recovery = ReflectionHelpers.getField(service, "recovery");
            long now = android.os.SystemClock.elapsedRealtime();
            for (int index = 0; index < 3; index++) {
                recovery.started(now);
                recovery.request(now, SessionRecovery.Reason.FAILURE, 0, true, false);
            }
            recovery.started(now);
            var retry = executor.submit(() -> {
                service.awaitRecovery(SessionRecovery.Reason.FAILURE, 4);
                return true;
            });
            var state = service.getSharedPreferences(CnSessionService.STATE, 0);
            long end = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
            while (state.getLong("retry_delay_ms", 0) == 0 && System.nanoTime() < end) Thread.sleep(10);
            assertTrue(state.getLong("retry_delay_ms", 0) > 0);
            service.sendBroadcast(new Intent(Intent.ACTION_SCREEN_ON));
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            assertTrue(retry.get(3, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(0, state.getLong("retry_delay_ms", -1));
        } finally {
            executor.shutdownNow();
            controller.destroy();
        }
    }

    @Test public void actualStartsDriveBothFrequencyLimits() {
        var policy = new SessionRecovery();
        for (int count = 0; count < 4; count++) {
            long now = count * 1000L;
            policy.started(now);
            assertEquals(now + (count == 3 ? 60_000 : 0),
                    policy.request(now, SessionRecovery.Reason.FAILURE, 0, true, false));
        }
        policy.started(63_000);
        assertEquals(243_000, policy.request(63_000, SessionRecovery.Reason.FAILURE, 0, true, false));
        assertEquals(243_000, policy.request(64_000, SessionRecovery.Reason.SCREEN, 0, true, false));
        policy.started(243_000);
        assertEquals(243_000, policy.request(243_000, SessionRecovery.Reason.FAILURE, 0, true, false));
    }

    @Test public void unvalidatedBurstWaitsAndOnlyEarlierRequestsReplaceDeadline() {
        var policy = new SessionRecovery();
        for (int count = 0; count < 4; count++) {
            policy.started(count);
            policy.request(count, SessionRecovery.Reason.FAILURE, 0, false, false);
        }
        assertEquals(285_003, policy.request(10, SessionRecovery.Reason.NETWORK, 0, true, false));
        assertEquals(285_003, policy.request(20, SessionRecovery.Reason.SCREEN, 600_000, true, false));
        assertEquals(30, policy.request(30, SessionRecovery.Reason.SCREEN, 0, true, false));
    }

    @Test public void transportSwitchAdvancesPendingRetryButRespectsBattery() {
        var policy = new SessionRecovery();
        policy.started(0);
        assertEquals(SessionRecovery.Reason.NETWORK, SessionRecovery.change(1, 1));
        assertEquals(SessionRecovery.Reason.NETWORK, SessionRecovery.change(1, -1));
        assertEquals(SessionRecovery.Reason.TRANSPORT, SessionRecovery.change(1, 0));
        assertEquals(285_000, policy.request(0, SessionRecovery.Reason.FAILURE, 0, true, true));
        assertEquals(285_000, policy.request(1, SessionRecovery.Reason.TRANSPORT, 300_000, true, true));
        assertEquals(2, policy.request(2, SessionRecovery.Reason.TRANSPORT, 0, true, true));
    }

    @Test public void repeatedEventsDoNotCountAsConnectionStarts() {
        var policy = new SessionRecovery();
        policy.started(0);
        for (int count = 0; count < 10; count++)
            assertEquals(10, policy.request(10, SessionRecovery.Reason.SCREEN, 0, true, false));
        policy.started(11);
        assertEquals(12, policy.request(12, SessionRecovery.Reason.FAILURE, 0, true, false));
    }

    @Test public void batteryLimitsApplyOnlyWhenDischargingWithKnownLevel() {
        assertEquals(600_000, SessionRecovery.batteryDelay(false, 10));
        assertEquals(300_000, SessionRecovery.batteryDelay(false, 11));
        assertEquals(300_000, SessionRecovery.batteryDelay(false, 20));
        assertEquals(0, SessionRecovery.batteryDelay(false, 21));
        assertEquals(0, SessionRecovery.batteryDelay(true, 5));
        assertEquals(0, SessionRecovery.batteryDelay(false, Integer.MIN_VALUE));
    }

    @Test public void deepSleepMatchesLocalMinuteBoundariesAndNetworkStates() {
        assertFalse(SessionDeepSleep.inWindow(java.time.LocalTime.of(0, 30, 59)));
        assertTrue(SessionDeepSleep.inWindow(java.time.LocalTime.of(0, 31)));
        assertTrue(SessionDeepSleep.inWindow(java.time.LocalTime.of(6, 29)));
        assertFalse(SessionDeepSleep.inWindow(java.time.LocalTime.of(6, 30)));
        for (int state = 0; state <= 6; state++)
            assertEquals(state >= 1 && state <= 5, SessionDeepSleep.restricted(state));
    }

    @Test public void deepSleepDefaultsOnAndUnlockClearsOnlyStateFour() {
        Context context = RuntimeEnvironment.getApplication();
        var resolver = context.getContentResolver();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var prefs = context.getSharedPreferences(SessionDeepSleep.STATE, 0);
        prefs.edit().clear().commit();
        android.provider.Settings.System.putInt(resolver, SessionDeepSleep.SETTING, 4);
        try (var sleep = new SessionDeepSleep(context, calls::incrementAndGet)) {
            sleep.observe();
            sleep.unlocked();
            assertEquals(1, calls.get());
            android.provider.Settings.System.putInt(resolver, SessionDeepSleep.SETTING, 2);
            sleep.onChange(false);
            sleep.unlocked();
            assertEquals(1, calls.get());
            android.provider.Settings.System.putInt(resolver, SessionDeepSleep.SETTING, 0);
            sleep.onChange(false);
            sleep.onChange(false);
            assertEquals(2, calls.get());
        } finally {
            prefs.edit().clear().commit();
            android.provider.Settings.System.putInt(resolver, SessionDeepSleep.SETTING, 0);
        }
    }

    @Test public void deepSleepStateFourIsCappedPerLocalDay() {
        Context context = RuntimeEnvironment.getApplication();
        var resolver = context.getContentResolver();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var prefs = context.getSharedPreferences(SessionDeepSleep.STATE, 0);
        prefs.edit().clear().commit();
        android.provider.Settings.System.putInt(resolver, SessionDeepSleep.SETTING, 0);
        try (var sleep = new SessionDeepSleep(context, calls::incrementAndGet)) {
            sleep.observe();
            for (int index = 0; index < SessionDeepSleep.MAX_DAILY_ENTRIES; index++) {
                android.provider.Settings.System.putInt(resolver, SessionDeepSleep.SETTING, 4);
                sleep.onChange(false);
                android.provider.Settings.System.putInt(resolver, SessionDeepSleep.SETTING, 0);
                sleep.onChange(false);
            }
            assertEquals(SessionDeepSleep.MAX_DAILY_ENTRIES * 2, calls.get());
            android.provider.Settings.System.putInt(resolver, SessionDeepSleep.SETTING, 4);
            sleep.onChange(false);
            assertEquals(SessionDeepSleep.MAX_DAILY_ENTRIES * 2, calls.get());
            assertFalse(sleep.active());
        } finally {
            prefs.edit().clear().commit();
            android.provider.Settings.System.putInt(resolver, SessionDeepSleep.SETTING, 0);
        }
    }

    @Test public void missingOwnEnrollmentCannotOpenSessionOrChangeOldAttempt() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        assertFalse(context.getPackageManager().getServiceInfo(
                new ComponentName(context, CnSessionService.class), 0).exported);
        assertFalse(context.getPackageManager().getActivityInfo(
                new ComponentName(context, CnServiceActivity.class), 0).exported);
        var old = context.getSharedPreferences("cn_session_research_v19", 0);
        old.edit().putString("result", "preserved").commit();
        var controller = Robolectric.buildService(CnSessionService.class).create();
        try {
            var service = controller.get();
            assertNotNull(Shadows.shadowOf(service).getLastForegroundNotification());
            assertEquals(Service.START_NOT_STICKY, service.onStartCommand(
                    new Intent(context, CnSessionService.class).setAction(CnSessionService.START), 0, 1));
            var state = context.getSharedPreferences(CnSessionService.STATE, 0);
            assertEquals("PRECONDITIONS_FAILED", state.getString("phase", ""));
            assertFalse(state.getBoolean("wanted", true));
            assertFalse(state.contains("run_sequence"));
            assertEquals("preserved", old.getString("result", ""));
        } finally { controller.destroy(); }
    }

    @Test public void unsolicitedStickyRestartDoesNotInitiateConnection() {
        Context context = RuntimeEnvironment.getApplication();
        var controller = Robolectric.buildService(CnSessionService.class).create();
        try {
            assertEquals(Service.START_NOT_STICKY, controller.get().onStartCommand(null, 0, 1));
            assertTrue(context.getSharedPreferences(CnSessionService.STATE, 0).getAll().isEmpty());
        } finally { controller.destroy(); }
    }

    @Test public void explicitStopClearsRestartIntentWithoutEnrollmentOrCallback() {
        Context context = RuntimeEnvironment.getApplication();
        var state = context.getSharedPreferences(CnSessionService.STATE, 0);
        state.edit().putBoolean("wanted", true).commit();
        var controller = Robolectric.buildService(CnSessionService.class).create();
        try {
            assertEquals(Service.START_NOT_STICKY, controller.get().onStartCommand(
                    new Intent(context, CnSessionService.class).setAction(CnSessionService.STOP), 0, 2));
            assertFalse(state.getBoolean("wanted", true));
            assertTrue(context.getSharedPreferences("app_registration_cloud", 0).getAll().isEmpty());
            assertTrue(context.getSharedPreferences("registration_callback_delivery", 0).getAll().isEmpty());
        } finally { controller.destroy(); }
    }

    @Test public void cancellationClosesCurrentAndFutureSockets() throws Exception {
        var control = new CnSessionConnection.Control();
        var current = new java.net.Socket();
        control.attach(current);
        control.cancel("NETWORK_CHANGED");
        assertTrue(current.isClosed());
        assertEquals("NETWORK_CHANGED", control.reason());
        var future = new java.net.Socket();
        assertThrows(java.io.InterruptedIOException.class, () -> control.attach(future));
        assertTrue(future.isClosed());
        control.cancel("USER_STOP");
        assertEquals("NETWORK_CHANGED", control.reason());
    }

    @Test public void retryClassifiesTransportSeparatelyFromProtocolAndAuthentication() {
        assertTrue(CnSessionConnection.retryable(new java.io.EOFException(), 200, false));
        assertTrue(CnSessionConnection.retryable(new IllegalStateException("MESSAGE_STATE_COMMIT"), 200, false));
        assertFalse(CnSessionConnection.retryable(new IllegalStateException("OTHER"), 200, false));
        assertTrue(CnSessionConnection.retryable(new java.net.SocketTimeoutException(), 0, false));
        assertTrue(CnSessionConnection.retryable(new java.io.IOException(), 503, false));
        assertTrue(CnSessionConnection.retryable(new java.io.IOException(), 429, false));
        assertFalse(CnSessionConnection.retryable(new java.io.IOException(), 403, false));
        assertFalse(CnSessionConnection.retryable(new McsSessionResponse.Refused(3), 200, false));
        assertFalse(CnSessionConnection.retryable(new java.net.ProtocolException(), 200, true));
        assertFalse(CnSessionConnection.retryable(new SecurityException(), 200, false));
    }

    @Test public void cancelledConnectionErasesMaterialWithoutLoadingRuntimeOrOpeningNetwork() {
        Context context = RuntimeEnvironment.getApplication();
        byte[] key = new byte[16], frame = {1, 2, 3};
        java.util.Arrays.fill(key, (byte) 7);
        var control = new CnSessionConnection.Control();
        control.cancel("USER_STOP");
        var outcome = CnSessionConnection.run(context,
                new SessionInputsResearchActivity.Prepared("SESSION_INPUTS_READY", frame, null, key),
                "synthetic-service-attempt", control, true);
        assertFalse(outcome.retryable());
        assertEquals("USER_STOP", outcome.cancelReason());
        assertArrayEquals(new byte[16], key);
        assertArrayEquals(new byte[3], frame);
        var report = context.getSharedPreferences("synthetic-service-attempt", 0);
        assertEquals("CN_SESSION_CANCELLED", report.getString("result", ""));
        assertEquals(0, report.getInt("discovery_http_status", -1));
        assertFalse(report.getBoolean("connect_write_started", true));
        assertTrue(report.getBoolean("service_owned", false));
    }

    @Test public void unknownCursorReservesOnlyOneRecoveryWithoutCreatingAckOrReceipt() {
        Context context = RuntimeEnvironment.getApplication();
        assertFalse(CnSessionConnection.reserveCursorBootstrap(context, -1, false));
        assertFalse(CnSessionConnection.reserveCursorBootstrap(context, 0, true));
        assertTrue(CnSessionConnection.reserveCursorBootstrap(context, -1, true));
        assertFalse(CnSessionConnection.reserveCursorBootstrap(context, -1, true));
        assertTrue(context.getSharedPreferences(CnNotificationReceipt.STATE, 0).getAll().isEmpty());
        assertNull(McsDownlinkCodec.cursorReply(new McsDownlinkCodec.Publish(0x32, 1, 1, new byte[0]), -1));
    }

    @Test public void destroyedWorkerRetainsDesiredSessionAndCannotStopNewerRun() {
        Context context = RuntimeEnvironment.getApplication();
        var state = context.getSharedPreferences(CnSessionService.STATE, 0);
        state.edit().putString("run_report", "cn_service_run_1").putBoolean("wanted", true).commit();
        var controller = Robolectric.buildService(CnSessionService.class).create();
        var service = controller.get();
        controller.destroy();
        service.finishRun("cn_service_run_1", "STOPPED", 1, 0);
        assertTrue(state.getBoolean("wanted", false));
        assertEquals("AWAITING_RESTART", state.getString("phase", ""));
        state.edit().putString("run_report", "cn_service_run_2").putString("phase", "CONNECTED").commit();
        service.finishRun("cn_service_run_1", "STOPPED", 1, 0);
        assertTrue(state.getBoolean("wanted", false));
        assertEquals("CONNECTED", state.getString("phase", ""));
    }

    @Test public void explicitStopWinsOverDestructionAndRetainsCompletedReport() {
        Context context = RuntimeEnvironment.getApplication();
        var state = context.getSharedPreferences(CnSessionService.STATE, 0);
        state.edit().putString("run_report", "cn_service_run_1").putBoolean("wanted", true).commit();
        var controller = Robolectric.buildService(CnSessionService.class).create();
        var service = controller.get();
        service.onStartCommand(new Intent(context, CnSessionService.class).setAction(CnSessionService.STOP), 0, 1);
        controller.destroy();
        service.finishRun("cn_service_run_1", "STOPPED", 1, 0);
        assertFalse(state.getBoolean("wanted", true));
        assertEquals("STOPPED", context.getSharedPreferences("cn_service_run_1", 0).getString("result", ""));
        service.retainInterruptedRun();
        assertEquals("STOPPED", context.getSharedPreferences("cn_service_run_1", 0).getString("result", ""));
    }

    @Test public void processRecoveryMarksPartialReportsAndRetainsProgress() {
        Context context = RuntimeEnvironment.getApplication();
        var state = context.getSharedPreferences(CnSessionService.STATE, 0);
        state.edit().putString("run_report", "cn_service_run_1")
                .putString("attempt_report", "cn_service_run_1_attempt_1").putBoolean("wanted", true).commit();
        var run = context.getSharedPreferences("cn_service_run_1", 0);
        var attempt = context.getSharedPreferences("cn_service_run_1_attempt_1", 0);
        run.edit().putString("result", "RUNNING").putString("start_reason", "USER_START").commit();
        attempt.edit().putString("result", "RUNNING").putInt("ping_responses", 3).commit();
        var controller = Robolectric.buildService(CnSessionService.class).create();
        try {
            controller.get().retainInterruptedRun();
            assertEquals("PROCESS_INTERRUPTED", run.getString("result", ""));
            assertEquals("PROCESS_INTERRUPTED", attempt.getString("result", ""));
            assertEquals("USER_START", run.getString("start_reason", ""));
            assertEquals(3, attempt.getInt("ping_responses", 0));
            assertTrue(state.getBoolean("wanted", false));
            assertTrue(context.getSharedPreferences("app_registration_cloud", 0).getAll().isEmpty());
        } finally { controller.destroy(); }
    }

    @Test public void deviceIdlePausesOnlyWhenBatteryExemptionIsAbsent() {
        Context context = RuntimeEnvironment.getApplication();
        var power = Shadows.shadowOf(context.getSystemService(android.os.PowerManager.class));
        var controller = Robolectric.buildService(CnSessionService.class).create();
        try {
            assertFalse(controller.get().idlePaused());
            power.setIsDeviceIdleMode(true);
            assertTrue(controller.get().idlePaused());
            power.setIgnoringBatteryOptimizations(context.getPackageName(), true);
            assertFalse(controller.get().idlePaused());
            power.setIgnoringBatteryOptimizations(context.getPackageName(), false);
            power.setIsDeviceIdleMode(false);
            assertFalse(controller.get().idlePaused());
        } finally { controller.destroy(); }
    }

    @Test public void idleCancellationClosesTransportWithoutClearingDesiredSessionOrCursor() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        var state = context.getSharedPreferences(CnSessionService.STATE, 0);
        var receipt = context.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        state.edit().putBoolean("wanted", true).commit();
        receipt.edit().putInt("cursor", 17).commit();
        var control = new CnSessionConnection.Control();
        var socket = new java.net.Socket(); control.attach(socket);
        control.cancel("DEVICE_IDLE");
        assertTrue(socket.isClosed());
        var outcome = CnSessionConnection.run(context,
                new SessionInputsResearchActivity.Prepared("SESSION_INPUTS_READY", new byte[]{1}, null, new byte[16]),
                "synthetic-idle-cancellation", control, true);
        assertEquals("DEVICE_IDLE", outcome.cancelReason());
        assertFalse(outcome.retryable());
        assertTrue(state.getBoolean("wanted", false));
        assertEquals(17, receipt.getInt("cursor", -1));
        assertFalse(context.getSharedPreferences("synthetic-idle-cancellation", 0)
                .getBoolean("connect_write_started", true));
    }
}
