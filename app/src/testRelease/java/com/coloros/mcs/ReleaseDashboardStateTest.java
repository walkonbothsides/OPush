package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.Shadows;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ReleaseDashboardStateTest {
    private static final String APP = "synthetic.registered.client";
    private Context context;

    @Before public void prepare() {
        context = RuntimeEnvironment.getApplication();
    }

    @Test public void readsMainAndMiniPartitionsWithoutExposingFullRegistrationIds() throws Exception {
        accepted(APP, "", "abcdef123456");
        accepted(APP, "synthetic.mini", "987654fedcba");
        var state = ReleaseDashboardState.read(context);
        assertEquals(2, state.clients.size());
        assertEquals("abcdef123456", state.clients.get(0).registrationId());
        assertEquals(1, state.registeredAppCount());
        assertEquals(1, state.integratedAppCount());
        assertEquals("•••• 3456", state.clients.get(0).maskedRegistrationId());
        assertTrue(state.clients.get(1).displayName().contains("synthetic.mini"));
    }

    @Test public void registrationFractionCountsUniqueRecognizedPackagesNotMiniPartitions() throws Exception {
        accepted("synthetic.one", "", "123456789012");
        accepted("synthetic.one", "synthetic.mini", "987654321012");
        sdk("synthetic.two", RegistrationCallbackFrame.HEYTAP_ACTION);
        var stale = ClientRegistrationStore.state(context, "synthetic.uninstalled");
        stale.edit().putString("client_package", "synthetic.uninstalled")
                .putString("result", "APP_REGISTRATION_ACCEPTED")
                .putString("registration_id", "123456123456").commit();
        var state = ReleaseDashboardState.read(context);
        assertEquals(2, state.integratedAppCount());
        assertEquals(1, state.registeredAppCount());
        assertEquals(3, state.clients.size());
    }

    @Test public void corruptOrMismatchedPartitionIsNotGuessed() throws Exception {
        ClientRegistrationStore.state(context, APP, "").edit()
                .putString("client_package", "synthetic.other")
                .putString("result", "APP_REGISTRATION_ACCEPTED")
                .putString("registration_id", "synthetic-valid-registration").commit();
        assertTrue(ReleaseDashboardState.read(context).clients.isEmpty());
    }

    @Test public void filtersAndCountsUsePersistedClientPolicy() throws Exception {
        accepted("synthetic.one", "", "111111111111");
        posted("synthetic.one", "");
        accepted("synthetic.ready", "", "444444444444");
        sdk("synthetic.unregistered", RegistrationCallbackFrame.ACTION);
        accepted("synthetic.two", "", "222222222222");
        ClientRegistrationStore.state(context, "synthetic.two").edit()
                .putBoolean("paused", true).commit();
        accepted("synthetic.three", "", "333333333333");
        ClientRegistrationStore.state(context, "synthetic.three").edit()
                .putInt("notification_switch", 2).commit();
        var state = ReleaseDashboardState.read(context);
        assertEquals(1, state.activeClients());
        assertEquals(1, state.pausedClients());
        assertEquals(1, state.mutedClients());
        assertEquals(2, state.filtered(ReleaseDashboardState.ClientFilter.REGISTERED).size());
        assertEquals(java.util.Set.of("已注册", "活跃"), state.filtered(
                ReleaseDashboardState.ClientFilter.REGISTERED).stream()
                .map(ReleaseDashboardState.Client::stateLabel).collect(java.util.stream.Collectors.toSet()));
        assertEquals(1, state.filtered(ReleaseDashboardState.ClientFilter.PAUSED).size());
        assertEquals(1, state.filtered(ReleaseDashboardState.ClientFilter.MUTED).size());
    }

    @Test public void sessionCursorNotificationAndLiquidCountsAreReal() {
        context.getSharedPreferences(ReleaseServiceController.STATE, 0).edit()
                .putString("status", "SESSION_START_REQUESTED").commit();
        context.getSharedPreferences(CnSessionService.STATE, 0).edit()
                .putString("phase", "CONNECTED").putString("attempt_report", "cn_service_run_1_attempt_1")
                .commit();
        context.getSharedPreferences("cn_service_run_1_attempt_1", 0).edit()
                .putBoolean("initial_connack_accepted", true)
                .putBoolean("cloud_session_accepted", true)
                .putInt("ping_responses", 4).commit();
        context.getSharedPreferences(CnNotificationReceipt.STATE, 0).edit()
                .putInt("cursor", 27)
                .putString(NotificationLedger.KEY, "{\"a\":{},\"b\":{}}")
                .putString(NotificationLedger.DELIVERY_TIMES_KEY,
                        new JSONArray().put(System.currentTimeMillis() - 1000).toString()).commit();
        context.getSharedPreferences(LiquidTasks.STATE, 0).edit().putString("tasks",
                "{\"a\":{\"active\":true},\"b\":{\"active\":false},\"c\":{\"active\":true,\"dismissed\":true}}")
                .commit();
        var state = ReleaseDashboardState.read(context);
        assertTrue(state.cloudSessionAccepted);
        assertEquals(4, state.pingResponses);
        assertEquals(27, state.cursor);
        assertEquals(2, state.managedNotifications);
        assertEquals(1, state.recentNotifications);
        assertEquals(1, state.activeLiquidTasks);
        assertEquals("长连接在线", state.connectionHeadline());
        assertEquals("SESSION_START_REQUESTED", state.serviceStatus);
    }

    @Test public void persistedEnrollmentRegionDrivesDashboardProjection() {
        context.getSharedPreferences("enrollment_state", 0).edit()
                .putString("device_id", "synthetic-region-device")
                .putString("service_region", "CN")
                .putBoolean("device_enrollment_accepted", true).commit();
        var state = ReleaseDashboardState.read(context);
        assertEquals("CN", state.region.code);
        assertEquals("🇨🇳 CN · 中国大陆", state.region.displayName());
        assertEquals(ServiceRegion.Family.CN, state.region.family);
    }

    @Test public void connectionDurationUsesWholeMinutesAndHours() {
        assertEquals("不足 1 分钟", ReleaseDashboardState.formatDuration(59_999));
        assertEquals("1 分钟", ReleaseDashboardState.formatDuration(60_000));
        assertEquals("59 分钟", ReleaseDashboardState.formatDuration(3_599_999));
        assertEquals("1 小时 0 分", ReleaseDashboardState.formatDuration(3_600_000));
        assertEquals("23 小时 59 分", ReleaseDashboardState.formatDuration(86_399_999));
        assertEquals("1 天 0 小时", ReleaseDashboardState.formatDuration(86_400_000));
        assertEquals("2 天 3 小时", ReleaseDashboardState.formatDuration(51 * 3_600_000L));
    }

    @Test public void connectionDurationTracksOnlyCurrentAcceptedAttempt() {
        var session = context.getSharedPreferences(CnSessionService.STATE, 0);
        var first = context.getSharedPreferences("cn_service_run_1_attempt_1", 0);
        session.edit().putString("phase", "CONNECTED")
                .putString("attempt_report", "cn_service_run_1_attempt_1").commit();
        first.edit().putBoolean("initial_connack_accepted", true)
                .putLong("connected_since_elapsed_ms", android.os.SystemClock.elapsedRealtime()).commit();
        var state = ReleaseDashboardState.read(context);
        assertEquals("不足 1 分钟", state.connectionDuration());
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(26));
        assertEquals("26 分钟", state.connectionDuration());
        session.edit().putString("phase", "BACKOFF").commit();
        assertEquals("—", ReleaseDashboardState.read(context).connectionDuration());
        session.edit().putString("phase", "CONNECTED")
                .putString("attempt_report", "cn_service_run_1_attempt_2").commit();
        var second = context.getSharedPreferences("cn_service_run_1_attempt_2", 0);
        second.edit().putBoolean("initial_connack_accepted", true)
                .putLong("connected_since_elapsed_ms", android.os.SystemClock.elapsedRealtime()).commit();
        assertEquals("不足 1 分钟", ReleaseDashboardState.read(context).connectionDuration());
    }

    @Test public void acceptedCurrentConnectionIsOnlineBeforeFirstHeartbeat() {
        context.getSharedPreferences(CnSessionService.STATE, 0).edit()
                .putString("phase", "CONNECTED")
                .putString("attempt_report", "cn_service_run_1_attempt_1").commit();
        var attempt = context.getSharedPreferences("cn_service_run_1_attempt_1", 0);
        attempt.edit().putBoolean("initial_connack_accepted", true).commit();
        var state = ReleaseDashboardState.read(context);
        assertTrue(state.sessionOnline);
        assertEquals("—", state.connectionDuration());
        assertFalse(state.cloudSessionAccepted);
        assertEquals("长连接在线", state.connectionHeadline());
        assertEquals("最近重连 —", state.sessionDescription());
        attempt.edit().putInt("ping_responses", 1).commit();
        state = ReleaseDashboardState.read(context);
        assertTrue(state.cloudSessionAccepted);
        assertEquals("最近重连 —", state.sessionDescription());
    }

    @Test public void onlyLaterSuccessfulConnectionsSetReconnectTime() {
        var session = context.getSharedPreferences(CnSessionService.STATE, 0);
        String first = "cn_service_run_1_attempt_1";
        String retry = "cn_service_run_1_attempt_2";
        String next = "cn_service_run_2_attempt_1";
        long now = System.currentTimeMillis();
        session.edit().putString("attempt_report", first).commit();
        CnSessionService.recordConnection(context, first, true, now - 60000);
        CnSessionService.recordConnection(context, first, true, now - 50000);
        session.edit().putString("attempt_report", retry).commit();
        CnSessionService.recordConnection(context, retry, false, now - 40000);
        assertFalse(session.contains(CnSessionService.LAST_RECONNECT_MS));
        session.edit().putString("attempt_report", next).commit();
        var attempt = context.getSharedPreferences(next, 0);
        attempt.edit().putBoolean("initial_connack_accepted", true).commit();
        CnSessionService.recordConnection(context, next, true, now);
        assertEquals(now, session.getLong(CnSessionService.LAST_RECONNECT_MS, 0));
        String description = ReleaseDashboardState.read(context).sessionDescription();
        assertEquals("最近重连 " + ReleaseDashboardState.reconnectTime(now, now), description);
        attempt.edit().putInt("ping_responses", 2).commit();
        CnSessionService.recordConnection(context, first, true, now + 1000);
        assertEquals(now, session.getLong(CnSessionService.LAST_RECONNECT_MS, 0));
        assertEquals(description, ReleaseDashboardState.read(context).sessionDescription());
    }

    @Test public void previousVersionRequiresAnAcceptedAttempt() {
        String first = "cn_service_run_1_attempt_1";
        context.getSharedPreferences(CnSessionService.STATE, 0).edit().putString("attempt_report", first).commit();
        assertEquals("", CnSessionService.previousConnection(context));
        context.getSharedPreferences(first, 0).edit().putBoolean("initial_connack_accepted", true).commit();
        assertEquals(first, CnSessionService.previousConnection(context));
    }

    @Test public void reconnectTimeShowsDateAfterLocalMidnight() {
        var time = java.time.LocalDateTime.of(2026, 12, 19, 23, 58).atZone(java.time.ZoneId.systemDefault());
        long stamp = time.toInstant().toEpochMilli();
        assertEquals("23:58", ReleaseDashboardState.reconnectTime(stamp, stamp + 90000));
        assertEquals("12-19 23:58", ReleaseDashboardState.reconnectTime(stamp, stamp + 120000));
        assertEquals("—", ReleaseDashboardState.reconnectTime(stamp, stamp - 1));
    }

    @Test public void diagnosticSeparatesPendingDeliveryFromRejectedSequence() throws Exception {
        context.getSharedPreferences(CnSessionService.STATE, 0).edit()
                .putInt("message_failure_sequence", 1935).commit();
        context.getSharedPreferences(CnNotificationReceipt.STATE, 0).edit()
                .putInt("cursor", 1784).putInt("pending_route_sequence", 1785)
                .putLong("pending_route_at", 123456L).putString("pending_route", "data")
                .putString("pending_route_fingerprint", "private-marker").commit();
        var runtime = DiagnosticSnapshot.build(context).getJSONObject("runtime");
        assertEquals(1935, runtime.getInt("messageFailureSequence"));
        assertEquals(1785, runtime.getInt("pendingRouteSequence"));
        assertEquals(123456L, runtime.getLong("pendingRouteAtMs"));
        assertEquals("data", runtime.getString("pendingRoute"));
        assertFalse(runtime.toString().contains("private-marker"));
    }

    @Test public void blockedMessageRequiresQueueResetEvenWhenSessionLooksOnline() {
        context.getSharedPreferences(CnSessionService.STATE, 0).edit()
                .putString("phase", "CONNECTED")
                .putString("attempt_report", "cn_service_run_1_attempt_1")
                .putBoolean("message_blocked", true)
                .putInt("message_blocked_cursor", 73)
                .putString("message_blocked_reason", "PUBLISH_DECRYPT_FAILED")
                .putInt("message_failure_count", 3).commit();
        context.getSharedPreferences("cn_service_run_1_attempt_1", 0).edit()
                .putBoolean("initial_connack_accepted", true)
                .putBoolean("cloud_session_accepted", true)
                .putInt("ping_responses", 3).commit();
        var state = ReleaseDashboardState.read(context);
        assertEquals("消息无法处理，连接已暂停", state.connectionHeadline());
        assertTrue(state.sessionDescription().contains("重置消息队列"));
        assertTrue(state.messageBlocked);
        assertEquals(73, state.messageBlockedCursor);
        assertEquals(3, state.messageFailureCount);
    }

    @Test public void staleHeartbeatCannotMakeDisconnectedOrDisabledServiceOnline() {
        var session = context.getSharedPreferences(CnSessionService.STATE, 0);
        session.edit().putString("attempt_report", "cn_service_run_1_attempt_1").commit();
        context.getSharedPreferences("cn_service_run_1_attempt_1", 0).edit()
                .putBoolean("initial_connack_accepted", true)
                .putLong("last_ping_response_elapsed_ms", android.os.SystemClock.elapsedRealtime())
                .putBoolean("cloud_session_accepted", true).putInt("ping_responses", 3).commit();
        for (String phase : new String[]{"BACKOFF", "WAITING_NETWORK", "WAITING_DEVICE_IDLE",
                "PREPARING", "CONNECTING", "STOPPED", "REJECTED", "AWAITING_RESTART"}) {
            session.edit().putString("phase", phase).commit();
            var state = ReleaseDashboardState.read(context);
            assertFalse(phase, state.sessionOnline);
            assertNotEquals("长连接在线", state.connectionHeadline());
            assertFalse(state.sessionDescription().contains("最近重连"));
        }
        session.edit().putString("phase", "CONNECTED").commit();
        context.getSharedPreferences(ReleaseServiceController.STATE, 0).edit()
                .putBoolean("enabled", false).commit();
        var state = ReleaseDashboardState.read(context);
        assertFalse(state.sessionOnline);
        assertEquals("推送服务已停用", state.connectionHeadline());
    }

    @Test public void clientControlsCommitOnlyTheSelectedPartition() throws Exception {
        accepted(APP, "", "123456789012");
        accepted("synthetic.other", "", "210987654321");
        var selected = ReleaseDashboardState.read(context).clients.stream()
                .filter(client -> APP.equals(client.app())).findFirst().orElseThrow();
        var untouched = ClientRegistrationStore.state(context, "synthetic.other").getAll();
        ReleaseClientControls.setPaused(context, selected, true);
        ReleaseClientControls.setNotifications(context, selected, false);
        assertTrue(ClientRegistrationStore.state(context, APP).getBoolean("paused", false));
        assertEquals(2, ClientRegistrationStore.state(context, APP).getInt("notification_switch", 0));
        assertEquals(untouched, ClientRegistrationStore.state(context, "synthetic.other").getAll());
    }

    @Test public void failedClientControlDoesNotModifyUnregisteredPartition() throws Exception {
        var state = ClientRegistrationStore.state(context, APP, "");
        var before = state.getAll();
        var client = new ReleaseDashboardState.Client(APP, "", "", "APP_REGISTRATION_FAILED",
                false, false, false, false, "0", "", "", true, false, false);
        assertThrows(IllegalArgumentException.class,
                () -> ReleaseClientControls.setPaused(context, client, true));
        assertEquals(before, state.getAll());
    }

    private void accepted(String app, String mini, String id) throws Exception {
        sdk(app, RegistrationCallbackFrame.ACTION);
        ClientRegistrationStore.state(context, app, mini).edit()
                .putString("client_package", app).putString("mini_program", mini)
                .putString("result", "APP_REGISTRATION_ACCEPTED")
                .putString("registration_id", id)
                .putString("signer", "synthetic-signer").commit();
    }

    private void sdk(String app, String action) {
        var match = new ResolveInfo();
        match.serviceInfo = new ServiceInfo();
        match.serviceInfo.packageName = app;
        match.serviceInfo.name = app + ".PushService";
        Shadows.shadowOf(context.getPackageManager()).addResolveInfoForIntent(new Intent(action), match);
    }

    @Test public void discoversBothSdkNamesWithoutRegistrationAndDeduplicatesPackages() throws Exception {
        sdk("synthetic.realme.client", RegistrationCallbackFrame.ACTION);
        sdk("synthetic.oneplus.client", RegistrationCallbackFrame.HEYTAP_ACTION);
        sdk("synthetic.realme.client", RegistrationCallbackFrame.HEYTAP_ACTION);
        sdk("synthetic.unrelated", "synthetic.UNRELATED_ACTION");
        sdk(context.getPackageName(), RegistrationCallbackFrame.ACTION);
        String key = ClientRegistrationStore.key("synthetic.realme.client");
        var before = context.getSharedPreferences(key, 0).getAll();
        var state = ReleaseDashboardState.read(context);
        assertEquals(2, state.clients.size());
        assertEquals(2, state.filtered(ReleaseDashboardState.ClientFilter.UNREGISTERED).size());
        assertEquals(0, state.activeClients());
        for (var client : state.clients) {
            assertTrue(client.supported());
            assertFalse(client.accepted());
            assertEquals("未注册", client.stateLabel());
            assertTrue(client.registrationId().isEmpty());
            assertThrows(IllegalArgumentException.class,
                    () -> ReleaseClientControls.setPaused(context, client, true));
        }
        assertEquals(before, context.getSharedPreferences(key, 0).getAll());
        assertFalse(new java.io.File(context.getApplicationInfo().dataDir,
                "shared_prefs/" + key + ".xml").exists());
    }

    @Test public void registeredPartitionWinsAndMiniPartitionsAreNotDuplicated() throws Exception {
        accepted(APP, "synthetic.mini", "abcdef123456");
        sdk(APP, RegistrationCallbackFrame.HEYTAP_ACTION);
        sdk("synthetic.unregistered", RegistrationCallbackFrame.ACTION);
        var state = ReleaseDashboardState.read(context);
        assertEquals(2, state.clients.size());
        assertEquals(APP, state.clients.get(0).app());
        assertEquals("synthetic.mini", state.clients.get(0).mini());
        assertTrue(state.clients.get(0).accepted());
        assertEquals(1, state.filtered(ReleaseDashboardState.ClientFilter.UNREGISTERED).size());
    }

    @Test public void missingPackageStaysOutOfDashboardWithoutErasingHistory() throws Exception {
        ClientRegistrationStore.state(context, APP).edit()
                .putString("result", "APP_REGISTRATION_ACCEPTED")
                .putString("registration_id", "abcdef123456").commit();
        var before = ClientRegistrationStore.state(context, APP).getAll();
        var state = ReleaseDashboardState.read(context);
        assertTrue(state.clients.isEmpty());
        assertEquals(0, state.activeClients());
        assertEquals(before, ClientRegistrationStore.state(context, APP).getAll());
    }

    @Test public void installedAcceptedClientStaysSupportedWhenSdkQueryDisappears() throws Exception {
        accepted(APP, "", "abcdef123456");
        var info = new android.content.pm.PackageInfo();
        info.packageName = APP;
        Shadows.shadowOf(context.getPackageManager()).installPackage(info);
        Shadows.shadowOf(context.getPackageManager()).removeResolveInfosForIntent(
                new Intent(RegistrationCallbackFrame.ACTION), APP);
        Shadows.shadowOf(context.getPackageManager()).removeResolveInfosForIntent(
                new Intent(RegistrationCallbackFrame.HEYTAP_ACTION), APP);
        var state = ReleaseDashboardState.read(context);
        var client = state.clients.stream().filter(item -> APP.equals(item.app()))
                .findFirst().orElseThrow();
        assertTrue(client.supported());
        assertEquals("已注册", client.stateLabel());
        assertEquals(1, state.registeredAppCount());
    }

    @Test public void installedUnregisteredRecordStaysUnregisteredWhenSdkQueryDisappears() throws Exception {
        ClientRegistrationStore.remove(context, APP, "");
        var info = new android.content.pm.PackageInfo();
        info.packageName = APP;
        Shadows.shadowOf(context.getPackageManager()).installPackage(info);
        var state = ReleaseDashboardState.read(context);
        var client = state.clients.stream().filter(item -> APP.equals(item.app()))
                .findFirst().orElseThrow();
        assertFalse(client.accepted());
        assertTrue(client.supported());
        assertEquals("未注册", client.stateLabel());
        assertEquals(1, state.filtered(ReleaseDashboardState.ClientFilter.UNREGISTERED).size());
    }

    @Test public void targetMissingIsUnavailableAndInactive() throws Exception {
        accepted(APP, "", "abcdef123456");
        ClientRegistrationStore.state(context, APP).edit().putBoolean("target_missing", true).commit();
        var state = ReleaseDashboardState.read(context);
        assertEquals(1, state.clients.size());
        assertEquals("目标不可用", state.clients.get(0).stateLabel());
        assertEquals(0, state.activeClients());
    }

    @Test public void activeStatusRequiresNotificationHistoryForThatClientScope() throws Exception {
        accepted(APP, "", "abcdef123456");
        accepted(APP, "synthetic.mini", "987654321012");
        var state = ReleaseDashboardState.read(context);
        assertEquals("已注册", state.clients.get(0).stateLabel());
        assertEquals(0, state.activeClients());
        posted(APP, "");
        state = ReleaseDashboardState.read(context);
        assertEquals("活跃", state.clients.get(0).stateLabel());
        assertEquals("已注册", state.clients.get(1).stateLabel());
        assertEquals(1, state.activeClients());
        assertEquals(2, state.filtered(ReleaseDashboardState.ClientFilter.REGISTERED).size());
        context.getSharedPreferences(NotificationLedger.STATE, 0).edit()
                .putString(NotificationLedger.KEY, "{}").commit();
        assertEquals("活跃", ReleaseDashboardState.read(context).clients.get(0).stateLabel());
    }

    @Test public void previousLedgerIsRecognizedWithoutCountingSuppressedOrDataMessages() throws Exception {
        accepted(APP, "", "abcdef123456");
        var entry = new JSONObject().put("app", APP).put("mini", "").put("mode", "suppressed");
        var state = context.getSharedPreferences(NotificationLedger.STATE, 0);
        state.edit().putString(NotificationLedger.KEY, new JSONObject().put("slot", entry).toString()).commit();
        assertEquals("已注册", ReleaseDashboardState.read(context).clients.get(0).stateLabel());
        entry.put("mode", "system_delegate");
        state.edit().putString(NotificationLedger.KEY, new JSONObject().put("slot", entry).toString()).commit();
        assertEquals("活跃", ReleaseDashboardState.read(context).clients.get(0).stateLabel());
    }

    @Test public void recentNotificationsUseOnlyTheLast24HoursAfterLedgerEntriesAreCleared() {
        long now = System.currentTimeMillis();
        var deliveries = new JSONArray()
                .put(now - NotificationLedger.DELIVERY_WINDOW_MS - 1000)
                .put(now - NotificationLedger.DELIVERY_WINDOW_MS + 60000)
                .put(now - 1000)
                .put(now + 120000);
        context.getSharedPreferences(NotificationLedger.STATE, 0).edit()
                .putString(NotificationLedger.KEY, "{\"live\":{}}")
                .putString(NotificationLedger.DELIVERY_TIMES_KEY, deliveries.toString())
                .commit();
        var state = ReleaseDashboardState.read(context);
        assertEquals(1, state.managedNotifications);
        assertEquals(2, state.recentNotifications);
        context.getSharedPreferences(NotificationLedger.STATE, 0).edit()
                .putString(NotificationLedger.KEY, "{}").commit();
        assertEquals(2, ReleaseDashboardState.read(context).recentNotifications);
    }

    @Test public void legacyLedgerWithoutDeliveryTimesDoesNotInventHistory() {
        context.getSharedPreferences(NotificationLedger.STATE, 0).edit()
                .putString(NotificationLedger.KEY, "{\"legacy\":{}}").commit();
        var state = ReleaseDashboardState.read(context);
        assertEquals(1, state.managedNotifications);
        assertEquals(0, state.recentNotifications);
    }

    @Test public void successfulPostRecordsAndPrunesDeliveryTimes() throws Exception {
        long expired = System.currentTimeMillis() - NotificationLedger.DELIVERY_WINDOW_MS - 1000;
        context.getSharedPreferences(NotificationLedger.STATE, 0).edit()
                .putString(NotificationLedger.DELIVERY_TIMES_KEY,
                        new JSONArray().put(expired).toString()).commit();
        long before = System.currentTimeMillis();
        posted(APP, "");
        long after = System.currentTimeMillis();
        var deliveries = new JSONArray(context.getSharedPreferences(
                NotificationLedger.STATE, 0).getString(NotificationLedger.DELIVERY_TIMES_KEY, "[]"));
        assertEquals(1, deliveries.length());
        assertTrue(deliveries.getLong(0) >= before && deliveries.getLong(0) <= after);
        assertEquals(1, ReleaseDashboardState.read(context).recentNotifications);
    }

    private void posted(String app, String mini) throws Exception {
        var edit = context.getSharedPreferences(NotificationLedger.STATE, 0).edit();
        NotificationLedger.append(context, edit, NotificationLedger.entry(app, mini, "synthetic-message",
                app + mini, 1, new NotificationPublisher.Result(context.getPackageName(), "local")));
        edit.commit();
    }
}
