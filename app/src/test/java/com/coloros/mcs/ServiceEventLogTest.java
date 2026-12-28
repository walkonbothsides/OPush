package com.coloros.mcs;

import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ServiceEventLogTest {
    @Test public void upgradeClearsLegacyAndPreviousLogsOnceAndKeepsSettings() {
        var context = RuntimeEnvironment.getApplication();
        var state = context.getSharedPreferences(ServiceEventLog.STATE, 0);
        var settings = context.getSharedPreferences(ServiceEventLog.SETTINGS, 0);
        settings.edit().putBoolean(ServiceEventLog.OPTION_MESSAGE_BODY, true).commit();
        state.edit().clear().commit();
        ServiceEventLog.record(context, "SESSION_CONNECTED");
        assertFalse(DiagnosticLog.history(context).isEmpty());
        ServiceEventLog.clearOnUpgrade(context);
        assertTrue(ServiceEventLog.read(context).isEmpty());
        assertTrue(DiagnosticLog.history(context).isEmpty());

        ServiceEventLog.record(context, "SESSION_CONNECTED");
        ServiceEventLog.clearOnUpgrade(context);
        assertTrue(ServiceEventLog.read(context).contains("SESSION_CONNECTED"));
        assertFalse(DiagnosticLog.history(context).isEmpty());

        state.edit().putInt("version_code", BuildConfig.VERSION_CODE - 1).commit();
        ServiceEventLog.clearOnUpgrade(context);
        assertTrue(ServiceEventLog.read(context).isEmpty());
        assertTrue(DiagnosticLog.history(context).isEmpty());
        assertTrue(settings.getBoolean(ServiceEventLog.OPTION_MESSAGE_BODY, false));
    }

    @Test public void readRemovesOnlyLeadingIndentationFromStoredEvents() {
        var context = RuntimeEnvironment.getApplication();
        var state = context.getSharedPreferences(ServiceEventLog.STATE, 0);
        String first = "12-19 17:00:00  连接成功  event=SESSION_CONNECTED\n";
        String second = "12-19 17:00:01  心跳  event=SESSION_HEARTBEAT\n";
        String stored = "    " + first + "\t  " + second + first;
        state.edit().putString("lines", stored).commit();
        assertEquals(first + second + first, ServiceEventLog.read(context));
        assertEquals(stored, state.getString("lines", ""));
    }

    @Test public void statusAndFailureEventsReachLogcatAndRepeatedFailuresStayDistinct() {
        var context = RuntimeEnvironment.getApplication();
        ServiceEventLog.clear(context);
        org.robolectric.shadows.ShadowLog.clear();
        ServiceEventLog.record(context, "SESSION_CONNECTED");
        for (String app : new String[]{"com.example.first", "com.example.second", "com.example.second"})
            ServiceEventLog.recordDiagnostic(context, "DELEGATE_NOT_CONFIGURED", app,
                    "SET_DELEGATE", "SYSTEM_DENIED", "SecurityException", 1);
        String log = ServiceEventLog.read(context);
        assertEquals(4, log.split("\n").length);
        assertEquals(4, org.robolectric.shadows.ShadowLog.getLogsForTag("OPlusPush").size());
        assertTrue(log.contains("event=DELEGATE_NOT_CONFIGURED"));
        assertTrue(log.contains("app=com.example.first"));
        assertTrue(log.contains("stage=SET_DELEGATE  reason=SYSTEM_DENIED  error=SecurityException  exit=1"));
        String emitted = org.robolectric.shadows.ShadowLog.getLogsForTag("OPlusPush").stream()
                .map(item -> item.msg + "\n").collect(java.util.stream.Collectors.joining());
        assertEquals(log, emitted);
    }

    @Test public void failureDiagnosticsRejectUnstructuredTextAndUnknownExceptionTypes() {
        var context = RuntimeEnvironment.getApplication();
        ServiceEventLog.clear(context);
        ServiceEventLog.recordDiagnostic(context, "APP_REGISTRATION_FAILED",
                "invalid\nprivate-token", "/private/path", "token=private-token", "private-token");
        String log = ServiceEventLog.read(context);
        assertTrue(log.contains("stage=UNKNOWN  reason=UNKNOWN  error=OTHER"));
        assertFalse(log.contains("private-token"));
        assertFalse(log.contains("/private/path"));
        ServiceEventLog.recordRegistration(context, "APP_REGISTRATION_FAILED", "com.example.client",
                "REGISTER_RESPONSE", "IllegalStateException", 403, 1002);
        assertTrue(ServiceEventLog.read(context).contains("http=403  serverCode=1002"));
    }

    @Test public void connectionFailureCanCarryPublishFrameShape() {
        var context = RuntimeEnvironment.getApplication();
        ServiceEventLog.clear(context);
        ServiceEventLog.recordConnectionFailure(context, "PUBLISH_DECRYPT",
                "PUSH_PROTO_UNSUPPORTED_VARIANT", "ProtocolException", 200, 0,
                "  channel=1  type=3  bytes=1040  aligned=true  cursor=73");
        String log = ServiceEventLog.read(context);
        assertTrue(log.contains("stage=PUBLISH_DECRYPT"));
        assertTrue(log.contains("reason=PUSH_PROTO_UNSUPPORTED_VARIANT"));
        assertTrue(log.contains("error=ProtocolException"));
        assertTrue(log.contains("channel=1"));
        assertTrue(log.contains("type=3"));
        assertTrue(log.contains("bytes=1040"));
        assertTrue(log.contains("aligned=true"));
        assertTrue(log.contains("cursor=73"));
    }

    @Test public void zygiskConfigurationFailureKeepsTheActionableReasonCode() {
        var context = RuntimeEnvironment.getApplication();
        ServiceEventLog.clear(context);
        ServiceEventLog.recordDiagnostic(context, "UI_ZYGISK_CONFIG_FAILED",
                "com.example.client", "WRITE_RULE", "MODULE_MISSING", "IOException");
        String log = ServiceEventLog.read(context);
        assertTrue(log.contains("Zygisk 配置失败"));
        assertTrue(log.contains("reason=MODULE_MISSING"));
        assertTrue(log.contains("error=IOException"));
    }

    @Test public void delegatedFailureDiagnosticDoesNotLogExceptionText() {
        var context = RuntimeEnvironment.getApplication();
        ServiceEventLog.clear(context);
        ServiceEventLog.recordDiagnostic(context, "NOTIFICATION_PUBLISH_DIAGNOSTIC", "", "DELEGATE_NOTIFY",
                "DELEGATE_REJECTED", ServiceEventLog.exceptionType(new SecurityException("private-token")));
        String log = ServiceEventLog.read(context);
        assertTrue(log.contains("stage=DELEGATE_NOTIFY"));
        assertTrue(log.contains("reason=DELEGATE_REJECTED"));
        assertTrue(log.contains("error=SecurityException"));
        assertFalse(log.contains("private-token"));
    }
    @Test public void heartbeatLoggingCanBeDisabledWithoutDroppingOtherEventsOrHistory() {
        var context = RuntimeEnvironment.getApplication();
        assertTrue(ServiceEventLog.heartbeatEnabled(context));
        ServiceEventLog.record(context, "SESSION_HEARTBEAT");
        String before = ServiceEventLog.read(context);
        ServiceEventLog.setHeartbeatEnabled(context, false);
        assertFalse(ServiceEventLog.heartbeatEnabled(context));
        ServiceEventLog.record(context, "SESSION_HEARTBEAT");
        assertEquals(before, ServiceEventLog.read(context));
        ServiceEventLog.record(context, "SESSION_CONNECTED");
        assertTrue(ServiceEventLog.read(context).contains("推送连接成功"));
        ServiceEventLog.setHeartbeatEnabled(context, true);
        ServiceEventLog.record(context, "SESSION_HEARTBEAT");
        assertEquals(3, ServiceEventLog.read(context).split("\n").length);
    }

    @Test public void diagnosticHistoryRetainsSensitiveWarningUntilCleared() {
        var context = RuntimeEnvironment.getApplication();
        String source = "12-19 10:00:00  收到推送  body=\"sample\"\n"
                + "12-19 10:01:00  心跳  event=SESSION_HEARTBEAT\n".repeat(100);
        context.getSharedPreferences(ServiceEventLog.STATE, 0).edit().putString("lines", source).apply();
        ServiceEventLog.setLimit(context, 100);
        assertFalse(ServiceEventLog.hasSensitiveLogs(context, false));
        assertTrue(ServiceEventLog.hasSensitiveLogs(context, true));
        ServiceEventLog.clear(context);
        assertFalse(ServiceEventLog.hasSensitiveLogs(context, true));
    }

    @Test public void reducingLimitImmediatelyRetainsNewestEvents() {
        var context = RuntimeEnvironment.getApplication();
        ServiceEventLog.record(context, "UI_PING_REQUESTED");
        for (int index = 0; index < 100; index++) ServiceEventLog.record(context, "SESSION_HEARTBEAT");
        ServiceEventLog.setLimit(context, 100);
        assertFalse(ServiceEventLog.read(context).contains("UI_PING_REQUESTED"));
        assertEquals(100, ServiceEventLog.read(context).split("\n").length);
        ServiceEventLog.clear(context);
        assertEquals(100, ServiceEventLog.limit(context));
    }

    @Test public void onlyFixedEventsAreStoredAndHistoryIsBounded() {
        var context = RuntimeEnvironment.getApplication();
        ServiceEventLog.record(context, "private-token-sentinel");
        assertEquals("", ServiceEventLog.read(context));
        assertEquals(500, ServiceEventLog.limit(context));
        ServiceEventLog.setLimit(context, 100);
        for (int index = 0; index < 150; index++) ServiceEventLog.record(context, "SESSION_HEARTBEAT");
        assertEquals(100, ServiceEventLog.read(context).split("\n").length);
        assertFalse(ServiceEventLog.read(context).contains("sentinel"));
        ServiceEventLog.clear(context);
        assertEquals("", ServiceEventLog.read(context));
    }

    @Test public void consecutiveStatusDuplicatesAreSuppressedAndEnrollmentIsUntouched() {
        var context = RuntimeEnvironment.getApplication();
        var enrollment = context.getSharedPreferences("enrollment_state", 0);
        enrollment.edit().putString("device_id", "private-id-sentinel").commit();
        ServiceEventLog.record(context, "SETUP_VALIDATING");
        ServiceEventLog.record(context, "SETUP_VALIDATING");
        assertEquals(1, ServiceEventLog.read(context).split("\n").length);
        ServiceEventLog.clear(context);
        assertEquals("private-id-sentinel", enrollment.getString("device_id", ""));
    }

    @Test public void notificationMetadataIsLoggedWithoutMessageTextOrControlCharacters() {
        var context = RuntimeEnvironment.getApplication();
        ServiceEventLog.recordNotification(context, "com.example.client", "com.example.mini",
                1234, "push\nprivate-body-sentinel", "普通通知", "system_delegate");
        String log = ServiceEventLog.read(context);
        assertTrue(log.contains("com.example.client / com.example.mini"));
        assertTrue(log.contains("id=1234"));
        assertTrue(log.contains("类型=普通通知"));
        assertTrue(log.contains("频道=pushprivate-body-sentinel"));
        assertTrue(log.contains("发布=system_delegate"));
        assertTrue(log.contains("private-body-sentinel"));
        assertFalse(log.contains("\nprivate-body-sentinel"));
    }

    @Test public void notificationMetadataPreservesUnicodeAndRemovesControls() {
        String safe = ServiceEventLog.safeForTest("OPPO 推送\n\u0000频道", 100);
        assertEquals("OPPO 推送频道", safe);
    }

    private static ServiceEventLog.ReceivedPush push(String title, String content,
            String registrationId, String deviceId) {
        return new ServiceEventLog.ReceivedPush(41, "1", "message-id-sentinel",
                "task-id-sentinel", "com.example.client", "", "notification", 512, 0, 4321,
                "1,2,3", "普通通知", "push-channel-sentinel", title.length(), content.length(),
                false, false, registrationId, deviceId, title, content);
    }

    @Test public void receivedPushMetadataHidesSensitiveFieldsByDefault() {
        var context = RuntimeEnvironment.getApplication();
        ServiceEventLog.clear(context);
        ServiceEventLog.recordPushReceived(context, push("标题敏感内容",
                "正文敏感内容", "registration-id-sentinel", "device-id-sentinel"));
        String log = ServiceEventLog.read(context);
        assertTrue(log.contains("收到推送"));
        assertTrue(log.contains("seq=41"));
        assertTrue(log.contains("app=com.example.client"));
        assertTrue(log.contains("route=notification"));
        assertTrue(log.contains("bytes=512"));
        assertTrue(log.contains("notifyId=4321"));
        assertTrue(log.contains("titleLen=" + "标题敏感内容".length()));
        assertFalse(log.contains("标题敏感内容"));
        assertFalse(log.contains("正文敏感内容"));
        assertFalse(log.contains("registration-id-sentinel"));
        assertFalse(log.contains("device-id-sentinel"));
        assertFalse(log.contains("message-id-sentinel"));
        assertFalse(log.contains("task-id-sentinel"));
        assertFalse(log.contains("push-channel-sentinel"));
    }

    @Test public void receivedPushMetadataFollowsEachLogOption() {
        var context = RuntimeEnvironment.getApplication();
        ServiceEventLog.clear(context);
        ServiceEventLog.setMessageBodyEnabled(context, true);
        ServiceEventLog.setRegistrationIdEnabled(context, true);
        ServiceEventLog.setDeviceIdEnabled(context, true);
        ServiceEventLog.recordPushReceived(context, push("头" + "\u0000部",
                "正文", "registration-id-value", "device-id-value"));
        String log = ServiceEventLog.read(context);
        assertTrue(log.contains("title=\"头部\""));
        assertTrue(log.contains("body=\"正文\""));
        assertTrue(log.contains("registrationId=registration-id-value"));
        assertTrue(log.contains("deviceId=device-id-value"));
        ServiceEventLog.clear(context);
        ServiceEventLog.setMessageBodyEnabled(context, false);
        ServiceEventLog.setRegistrationIdEnabled(context, false);
        ServiceEventLog.setDeviceIdEnabled(context, false);
        ServiceEventLog.recordPushReceived(context, push("头部", "正文",
                "registration-id-value", "device-id-value"));
        assertFalse(ServiceEventLog.read(context).contains("registration-id-value"));
        assertFalse(ServiceEventLog.read(context).contains("device-id-value"));
        assertFalse(ServiceEventLog.read(context).contains("正文"));
    }

    @Test public void messageBodyIsBoundedWhenLoggingIt() {
        var context = RuntimeEnvironment.getApplication();
        ServiceEventLog.clear(context);
        ServiceEventLog.setMessageBodyEnabled(context, true);
        String oversized = "a".repeat(3000);
        ServiceEventLog.recordPushReceived(context, push("t", oversized, "", ""));
        String log = ServiceEventLog.read(context);
        assertTrue(log.contains("body=\""));
        assertFalse(log.contains(oversized));
        assertTrue(log.contains("a".repeat(2048)));
        ServiceEventLog.setMessageBodyEnabled(context, false);
    }

    @Test public void authInputSummaryKeepsOnlyDigests() {
        var context = RuntimeEnvironment.getApplication();
        ServiceEventLog.clear(context);
        ServiceEventLog.recordAuthInputSummary(context, "device-sentinel",
                "provider-key-sentinel", "provider-secret-sentinel",
                "metadata-sentinel".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals("", ServiceEventLog.read(context));
        ServiceEventLog.setAuthInputsEnabled(context, true);
        ServiceEventLog.recordAuthInputSummary(context, "device-sentinel",
                "provider-key-sentinel", "provider-secret-sentinel",
                "metadata-sentinel".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String log = ServiceEventLog.read(context);
        assertTrue(log.contains("认证输入摘要"));
        assertTrue(log.contains("providerSecret="));
        assertFalse(log.contains("provider-key-sentinel"));
        assertFalse(log.contains("provider-secret-sentinel"));
        assertFalse(log.contains("device-sentinel"));
        ServiceEventLog.setAuthInputsEnabled(context, false);
    }
}
