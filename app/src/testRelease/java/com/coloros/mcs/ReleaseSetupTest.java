package com.coloros.mcs;

import static org.junit.Assert.*;
import java.io.*;
import java.nio.file.Files;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "zh-rCN-w450dp-h800dp-notnight")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
public class ReleaseSetupTest {
    @org.junit.Rule public final RealComposeClock clock = new RealComposeClock();
    @Test public void showsEnrollmentFailureFromTheCurrentAttempt() {
        var context = RuntimeEnvironment.getApplication();
        var attempt = context.getSharedPreferences("release_enrollment_attempt_2", 0);
        attempt.edit().putString("stage", "HTTPDNS").putString("failure_class", "UnknownHostException").commit();
        ReleaseSetup.recordEnrollmentFailure(context, attempt);
        var state = ReleaseDashboardState.read(context);

        assertEquals("SETUP_FAILED", state.setupStatus);
        var controller = org.robolectric.Robolectric.buildActivity(ReleaseActivity.class);
        controller.get().getPreferences(0).edit().putInt("release_console_tab", 0).commit();
        controller.setup();
        try {
            clock.awaitComposition();
            assertEquals(1, ReleaseSettingsLayoutTest.count(controller.get().getWindow().getDecorView(),
                    "HTTPDNS · 域名解析失败（UnknownHostException）"));
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void exposesUnknownNestedTypeWithoutExceptionText() {
        var context = RuntimeEnvironment.getApplication();
        var cause = new FutureNetworkException("https://example.test?token=private-value");
        var failure = SetupFailure.fromException("HTTPDNS", new IllegalStateException(cause));
        ReleaseSetup.recordFailure(context, "SETUP_FAILED", failure);
        String message = ReleaseActivity.setupFailureDescription(ReleaseDashboardState.read(context).setupFailure);

        assertEquals("HTTPDNS · 失败（FutureNetworkException）", message);
        assertFalse(DiagnosticSnapshot.build(context).toString().contains("private-value"));
    }

    @Test public void exposesServerRejectionWithoutAnException() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var attempt = context.getSharedPreferences("release_enrollment_attempt_2", 0);
        attempt.edit().putString("stage", "DEVICE_RESPONSE").putString("failure_class", "none")
                .putString("failure_reason", "DEVICE_RESPONSE_NOT_ACCEPTED")
                .putInt("http_status", 403).putInt("server_code", 123).commit();
        ReleaseSetup.recordEnrollmentFailure(context, attempt);
        var state = ReleaseDashboardState.read(context);

        assertTrue(ReleaseActivity.setupFailureDescription(state.setupFailure)
                .contains("服务器未接受设备登记（DEVICE_RESPONSE_NOT_ACCEPTED · HTTP 403 · 服务端代码 123）"));
        var runtime = DiagnosticSnapshot.build(context).getJSONObject("runtime");
        assertEquals("DEVICE_RESPONSE_NOT_ACCEPTED", runtime.getString("setupFailureReason"));
        assertEquals(403, runtime.getInt("setupFailureHttpStatus"));
        assertEquals(123, runtime.getInt("setupFailureServerCode"));
    }

    private static final class FutureNetworkException extends IOException {
        FutureNetworkException(String message) { super(message); }
    }

    @Test public void nativeInputRejectsEmptyOversizedAndCorruptFiles() throws Exception {
        File destination = new File(RuntimeEnvironment.getApplication().getCacheDir(), "bounded");
        assertThrows(IOException.class, () -> VendorRuntime.copy(new ByteArrayInputStream(new byte[0]), destination, 3));
        destination.setWritable(true);
        assertThrows(IOException.class, () -> VendorRuntime.copy(new ByteArrayInputStream(new byte[4]), destination, 3));
        assertThrows(Exception.class, () -> VendorRuntime.require(destination, NativeCipher.SHA));
    }

    @Test public void missingLocalRuntimeCannotBecomeConfiguredByAStoredSuccessFlag() {
        var context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences(ReleaseSetup.STATE, 0).edit().putString("status", "SETUP_COMPLETE").commit();
        assertThrows(Exception.class, () -> VendorRuntime.validate(context));
        assertFalse(ReleaseServiceController.hasRuntime(context));
        assertFalse(CnSessionService.ready(context));
    }

    @Test public void ownDeviceEnrollmentEnablesSessionWithoutAnyPinnedClientApp() {
        var context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("enrollment_state", 0).edit()
                .putBoolean("device_enrollment_accepted", true).commit();
        assertFalse(DeviceEnrollment.accepted(context));
        context.getSharedPreferences("enrollment_state", 0).edit()
                .putString("device_id", "synthetic-own-id").commit();
        assertTrue(DeviceEnrollment.accepted(context));
        assertTrue(CnSessionService.ready(context));
        assertTrue(context.getSharedPreferences("app_registration_state", 0).getAll().isEmpty());
    }

    @Test public void changingRegionRequiresEnrollmentThroughTheSelectedHttpDns() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var enrollment = context.getSharedPreferences("enrollment_state", 0);
        enrollment.edit().putString("device_id", "synthetic-own-id")
                .putString("service_region", "CN").putBoolean("device_enrollment_accepted", true).commit();

        ReleaseSetup.selectRegion(context, ServiceRegion.Selection.CHINA);
        assertTrue(DeviceEnrollment.accepted(context));

        ReleaseSetup.selectRegion(context, ServiceRegion.Selection.OVERSEAS);
        assertFalse(DeviceEnrollment.accepted(context));
        assertFalse(CnSessionService.ready(context));
        assertEquals("", PushInputs.deviceId(context));
        assertTrue(enrollment.getBoolean(ServiceRegion.RESET_QUEUE_ON_ENROLLMENT, false));
        assertEquals("httpdns-push.heytapmobile.com", PushInputs.discovery(context).getHost());

        ReleaseSetup.selectRegion(context, ServiceRegion.Selection.EUROPE);
        assertEquals("httpdns-euex-push.heytapmobile.com", PushInputs.discovery(context).getHost());
        ReleaseSetup.selectRegion(context, ServiceRegion.Selection.AUTOMATIC);
        assertEquals(ServiceRegion.runtime().code, ServiceRegion.current(context).code);
    }
}
