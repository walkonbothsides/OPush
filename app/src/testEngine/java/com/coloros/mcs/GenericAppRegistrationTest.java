package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Bundle;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class GenericAppRegistrationTest {
    private static final String APP = "com.example.reregister";
    private Context context;

    @Before public void prepare() {
        context = RuntimeEnvironment.getApplication();
    }

    @After public void restoreTransport() {
        GenericAppRegistration.setConnectionFactoryForTests(null);
    }

    @Test public void discoveryOutageSendsEachPostOnlyOnce() throws Exception {
        Bundle request = acceptedRequest(true);
        var calls = Collections.synchronizedList(new ArrayList<String>());
        GenericAppRegistration.setConnectionFactoryForTests(url -> {
            if (url.getPath().equals("/getdns/v1")) throw new java.net.UnknownHostException();
            calls.add(url.getHost() + url.getPath());
            return new FakeConnection(url, false);
        });
        GenericAppRegistration.registerAndCallback(context, request);
        awaitWorker();
        assertEquals(List.of("short.push.heytapmobi.com/api/push/client/unregister",
                "short.push.heytapmobi.com/api/push/client/register"), new ArrayList<>(calls));
        assertEquals("new-registration-id", ClientRegistrationStore.state(context, APP, "")
                .getString("registration_id", ""));
    }

    @Test public void requestedReregistrationUnregistersCloudBeforeRegistration() throws Exception {
        Bundle request = acceptedRequest(true);

        var calls = Collections.synchronizedList(new ArrayList<String>());
        GenericAppRegistration.setConnectionFactoryForTests(url -> {
            calls.add(url.getHost() + url.getPath());
            return new FakeConnection(url, false);
        });

        GenericAppRegistration.registerAndCallback(context, request);
        awaitWorker();

        assertEquals(List.of(
                "httpdns-push-cn.heytapmobi.com/getdns/v1",
                "short.push.heytapmobi.com/api/push/client/unregister",
                "httpdns-push-cn.heytapmobi.com/getdns/v1",
                "short.push.heytapmobi.com/api/push/client/register"), new ArrayList<>(calls));
        var state = ClientRegistrationStore.state(context, APP, "");
        assertEquals("APP_REGISTRATION_ACCEPTED", state.getString("result", ""));
        assertEquals("new-registration-id", state.getString("registration_id", ""));
        assertFalse(state.getBoolean("reregister_requested", false));
        assertFalse(state.getBoolean("cloud_unregistration_confirmed", false));
        assertFalse(state.getBoolean("unregistered", false));
    }

    @Test public void failedCloudUnregistrationPreservesOldRegistrationAndDoesNotRegister()
            throws Exception {
        Bundle request = acceptedRequest(true);

        var calls = Collections.synchronizedList(new ArrayList<String>());
        GenericAppRegistration.setConnectionFactoryForTests(url -> {
            calls.add(url.getHost() + url.getPath());
            return new FakeConnection(url, url.getPath().endsWith("/unregister"));
        });

        GenericAppRegistration.registerAndCallback(context, request);
        awaitWorker();

        assertEquals(List.of(
                "httpdns-push-cn.heytapmobi.com/getdns/v1",
                "short.push.heytapmobi.com/api/push/client/unregister"), new ArrayList<>(calls));
        var state = ClientRegistrationStore.state(context, APP, "");
        assertEquals("old-registration-id", state.getString("registration_id", ""));
        assertTrue(state.getBoolean("reregister_requested", false));
        assertFalse(state.getBoolean("cloud_unregistration_confirmed", false));
        assertTrue(ClientRegistrationStore.accepted(context, APP, ""));
    }

    @Test public void acceptedRegistrationClearsTargetMissing() throws Exception {
        Bundle request = acceptedRequest(false);
        ClientRegistrationStore.state(context, APP, "").edit()
                .putBoolean("target_missing", true)
                .putLong("target_missing_at", 123).commit();

        GenericAppRegistration.registerAndCallback(context, request);
        awaitWorker();

        var state = ClientRegistrationStore.state(context, APP, "");
        assertFalse(state.getBoolean("target_missing", false));
        assertFalse(state.contains("target_missing_at"));
    }

    @Test public void callerMismatchNeverAttributesOrMutatesVerifiedRegistration() throws Exception {
        Bundle request = acceptedRequest(false);
        ServiceEventLog.clear(context);
        SdkCommandDispatcher.handle(context, request, android.os.Process.myUid() + 1);
        assertEquals(0, ClientRegistrationStore.lastVerifiedRegistrationSubmissionAt(context, APP, ""));
        assertFalse(ServiceEventLog.read(context).contains("app=" + APP));
        assertTrue(ClientRegistrationStore.accepted(context, APP));
    }

    @Test public void cachedStartedServiceRequestIsAttributedByPinButNotFreshInstallProof() throws Exception {
        Bundle request = acceptedRequest(false);
        ServiceEventLog.clear(context);
        GenericAppRegistration.setConnectionFactoryForTests(url -> { throw new AssertionError("unexpected network"); });
        GenericAppRegistration.registerAndCallback(context, request);
        awaitWorker();
        assertTrue(ClientRegistrationStore.lastVerifiedRegistrationSubmissionAt(context, APP, "") > 0);
        assertFalse(ClientRegistrationStore.verifiedRegistrationForCurrentInstall(context, APP));
        String log = ServiceEventLog.read(context);
        assertTrue(log.contains("PINNED_CREDENTIALS_VERIFIED"));
        assertTrue(log.contains("app=" + APP));
        assertFalse(log.contains("synthetic-secret"));
    }

    @Test public void authenticatedBinderReuseRecordsCurrentInstallationAndRejectsReinstall() throws Exception {
        Bundle request = acceptedRequest(false);
        GenericAppRegistration.setConnectionFactoryForTests(url -> { throw new AssertionError("unexpected network"); });
        GenericAppRegistration.registerAndCallback(context, request, android.os.Process.myUid());
        awaitWorker();
        assertTrue(ClientRegistrationStore.verifiedRegistrationForCurrentInstall(context, APP));
        var pm = context.getPackageManager();
        PackageInfo info = pm.getPackageInfo(APP, PackageManager.GET_SIGNATURES);
        info.firstInstallTime += 100;
        Shadows.shadowOf(pm).installPackage(info);
        assertFalse(ClientRegistrationStore.verifiedRegistrationForCurrentInstall(context, APP));
    }

    @Test public void unverifiedStartedServiceCredentialMismatchNeverRecordsVerifiedAttribution() throws Exception {
        Bundle request = acceptedRequest(false);
        ServiceEventLog.clear(context);
        request.putString("appSecret", "synthetic-wrong-credential");
        GenericAppRegistration.registerAndCallback(context, request);
        awaitWorker();
        assertEquals(0, ClientRegistrationStore.lastVerifiedRegistrationSubmissionAt(context, APP, ""));
        assertFalse(ClientRegistrationStore.verifiedRegistrationForCurrentInstall(context, APP));
        String log = ServiceEventLog.read(context);
        assertTrue(log.contains("PACKAGE_CLAIM_NOT_CALLER_UID"));
        assertFalse(log.contains("PINNED_CREDENTIALS_VERIFIED"));
        assertFalse(log.contains("synthetic-wrong-credential"));
        assertEquals("old-registration-id", ClientRegistrationStore.registrationId(context, APP));
    }

    @Test public void callbackStatusCannotAttachToNewerOrDifferentRegistration() throws Exception {
        acceptedRequest(false);
        assertTrue(ClientRegistrationStore.recordCallbackStatus(context, APP, "", "old-registration-id",
                "CALLBACK_DISPATCHED", "CALLBACK_START_ACCEPTED", "none"));
        assertEquals("CALLBACK_DISPATCHED", ClientRegistrationStore.callbackStatus(context, APP, ""));
        var state = ClientRegistrationStore.state(context, APP);
        assertFalse(ClientRegistrationStore.recordCallbackStatus(context, APP, "", "different-id",
                "CALLBACK_DISPATCH_FAILED", "START_CALLBACK", "IllegalStateException"));
        assertFalse(ClientRegistrationStore.recordCallbackStatus(context, APP, "com.synthetic.mini",
                "old-registration-id", "CALLBACK_DISPATCH_FAILED", "START_CALLBACK", "IllegalStateException"));
        assertThrows(IllegalArgumentException.class, () -> ClientRegistrationStore.recordCallbackStatus(context,
                APP, "", "old-registration-id", "CALLBACK_DISPATCH_FAILED", "secret value", "none"));
        assertEquals("CALLBACK_DISPATCHED", state.getString("callback_status", ""));
    }

    private Bundle acceptedRequest(boolean reregister) throws Exception {
        PackageInfo info = new PackageInfo();
        info.packageName = APP;
        info.firstInstallTime = Math.max(1L, System.currentTimeMillis() - 1000L);
        info.signatures = new Signature[]{new Signature("abcd")};
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.packageName = APP;
        info.applicationInfo.uid = android.os.Process.myUid();
        Shadows.shadowOf(context.getPackageManager()).installPackage(info);
        context.getSharedPreferences("enrollment_state", 0).edit()
                .putString("device_id", "synthetic-device").commit();
        ServiceRegion.remember(context, ServiceRegion.resolve("CN"));

        Bundle request = request();
        SdkRequest checked = new SdkRequest(request);
        ClientRegistrationStore.state(context, APP, "").edit()
                .putString("client_package", APP).putString("result", "APP_REGISTRATION_ACCEPTED")
                .putString("registration_id", "old-registration-id")
                .putString("credential_fingerprint", checked.credentialFingerprint())
                .putString("signer", checked.signer(context))
                .putBoolean("reregister_requested", reregister).commit();
        return request;
    }

    private Bundle request() throws Exception {
        Bundle request = new Bundle();
        request.putInt("type", 12289);
        request.putString("appPackage", APP);
        request.putString("appKey", "synthetic-key");
        request.putString("appSecret", "synthetic-secret");
        request.putString("sdkVersion", "3.7.1");
        request.putString("extra", new JSONObject().put("miniProgramPkg", "").toString());
        return request;
    }

    private static void awaitWorker() throws Exception {
        var field = GenericAppRegistration.class.getDeclaredField("WORKER");
        field.setAccessible(true);
        var worker = (java.util.concurrent.ThreadPoolExecutor) field.get(null);
        worker.submit(() -> {}).get(10, TimeUnit.SECONDS);
    }

    private static final class FakeConnection extends HttpURLConnection {
        private final ByteArrayOutputStream body = new ByteArrayOutputStream();
        private final boolean failUnregister;

        FakeConnection(URL url, boolean failUnregister) {
            super(url);
            this.failUnregister = failUnregister;
        }

        @Override public void connect() {}
        @Override public void disconnect() {}
        @Override public boolean usingProxy() { return false; }
        @Override public OutputStream getOutputStream() { return body; }
        @Override public int getResponseCode() {
            return failUnregister && getURL().getPath().endsWith("/unregister") ? 500 : 200;
        }
        @Override public String getResponseMessage() { return "OK"; }
        @Override public InputStream getErrorStream() { return null; }

        @Override public InputStream getInputStream() {
            String path = getURL().getPath();
            String response;
            if ("/getdns/v1".equals(path)) {
                response = "{\"short.push.heytapmobi.com\":[{\"ip\":\"8.8.8.8\",\"port\":80}]}";
            } else if (path.endsWith("/unregister")) {
                response = "{\"code\":0,\"data\":{\"isUnregistered\":true}}";
            } else {
                response = "{\"code\":0,\"data\":{\"registrationId\":\"new-registration-id\"}}";
            }
            return new ByteArrayInputStream(response.getBytes(StandardCharsets.UTF_8));
        }
    }
}
