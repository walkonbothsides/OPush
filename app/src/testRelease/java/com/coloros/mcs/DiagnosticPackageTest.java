package com.coloros.mcs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.zip.ZipInputStream;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 32)
public class DiagnosticPackageTest {
    @Test public void mixedDelegationResultsAreExportedAsPartial() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var edit = context.getSharedPreferences(RootNotificationDelegation.STATE, 0).edit()
                .putBoolean("enabled", true).putString("last_status", "CONFIGURED");
        for (int index = 0; index < 11; index++) {
            String target = "synthetic.client" + index;
            String base = ClientRegistrationStore.key(target);
            edit.putString(base + ".target", target).putString(base + ".identity", "synthetic")
                    .putString(base + ".status", index == 10 ? "CONFIGURED" : "ERROR");
        }
        edit.commit();
        var output = new ByteArrayOutputStream();
        DiagnosticPackage.write(context, output);
        var entries = unzip(output.toByteArray());
        var snapshot = new JSONObject(new String(entries.get("state.json"), StandardCharsets.UTF_8));
        assertEquals("PARTIAL", snapshot.getJSONObject("runtime").getString("delegationStatus"));
        assertEquals(11, snapshot.getJSONArray("delegation").length());
        assertTrue(new String(entries.get("summary.txt"), StandardCharsets.UTF_8).contains("status=PARTIAL"));
    }

    @Test public void packageCarriesManifestEventsStateAndRedactionFlags() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        ServiceEventLog.clear(context);
        ServiceEventLog.setMessageBodyEnabled(context, false);
        ServiceEventLog.record(context, "SESSION_CONNECTED");
        ServiceEventLog.recordDiagnostic(context, "DELEGATE_NOT_CONFIGURED",
                "com.example.client", "SET_DELEGATE", "SYSTEM_DENIED", "SecurityException", 1);
        ZygiskTargetManager.remember(context, "MODULE_MISSING", "未安装 OPlus Region Zygisk 模块");
        context.getSharedPreferences("poc_state", Context.MODE_PRIVATE).edit()
                .putString("transport", "startService").putInt("command", 12289)
                .putInt("caller_uid", -1).commit();
        var output = new ByteArrayOutputStream();
        DiagnosticPackage.write(context, output);
        var entries = unzip(output.toByteArray());
        assertTrue(entries.containsKey("manifest.json"));
        assertTrue(entries.containsKey("summary.txt"));
        assertTrue(entries.containsKey("events.jsonl"));
        assertTrue(entries.containsKey("events.txt"));
        assertTrue(entries.containsKey("state.json"));
        assertTrue(entries.containsKey("exit-info.json"));
        assertTrue(entries.containsKey("README.txt"));
        var manifest = new JSONObject(new String(entries.get("manifest.json"),
                StandardCharsets.UTF_8));
        assertEquals(1, manifest.getInt("schema"));
        assertTrue(manifest.getJSONArray("files").length() >= 6);
        assertEquals(2, manifest.getJSONObject("captureWindow").getInt("count"));
        assertFalse(manifest.getJSONObject("redaction").getBoolean("messageBody"));
        var events = new String(entries.get("events.jsonl"), StandardCharsets.UTF_8);
        assertTrue(events.contains("SESSION_CONNECTED"));
        assertTrue(events.contains("DELEGATE_NOT_CONFIGURED"));
        var state = new JSONObject(new String(entries.get("state.json"), StandardCharsets.UTF_8));
        assertTrue(state.has("app"));
        assertTrue(state.has("runtime"));
        assertTrue(state.has("clients"));
        assertTrue(state.has("delegation"));
        assertEquals("MODULE_MISSING", state.getJSONObject("zygisk").getString("lastResult"));
        assertTrue(state.getJSONObject("zygisk").getString("detail").contains("未安装"));
        assertEquals("startService", state.getJSONObject("sdkInput").getString("transport"));
        assertEquals(12289, state.getJSONObject("sdkInput").getInt("command"));
        assertFalse(state.getJSONObject("sdkInput").getBoolean("callerUidAvailable"));
        assertFalse(new String(entries.get("summary.txt"), StandardCharsets.UTF_8).isEmpty());
    }

    @Test public void exportIncludesPerClientCallbackStageWithoutCredentialOrRawIdentity() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        String app = "synthetic.callback";
        String reg = "synthetic-sensitive-full-registration-identifier";
        String credentials = "synthetic-sensitive-credential-fingerprint";
        String signer = "synthetic-sensitive-signature";
        var info = new android.content.pm.PackageInfo();
        info.packageName = app;
        info.applicationInfo = new android.content.pm.ApplicationInfo();
        info.applicationInfo.packageName = app;
        info.applicationInfo.enabled = true;
        info.applicationInfo.uid = android.os.Process.myUid();
        var pm = org.robolectric.Shadows.shadowOf(context.getPackageManager());
        pm.installPackage(info);
        var resolved = new android.content.pm.ResolveInfo();
        resolved.serviceInfo = new android.content.pm.ServiceInfo();
        resolved.serviceInfo.packageName = app;
        resolved.serviceInfo.name = app + ".PushService";
        resolved.serviceInfo.applicationInfo = info.applicationInfo;
        resolved.serviceInfo.enabled = resolved.serviceInfo.exported = true;
        pm.addResolveInfoForIntent(new android.content.Intent(RegistrationCallbackFrame.ACTION), resolved);
        ClientRegistrationStore.state(context, app, "").edit()
                .putString("client_package", app).putString("result", "APP_REGISTRATION_ACCEPTED")
                .putString("registration_id", reg).putString("credential_fingerprint", credentials)
                .putString("signer", signer).commit();
        ClientRegistrationStore.noteVerifiedSubmission(context, app, "");
        assertTrue(ClientRegistrationStore.recordCallbackStatus(context, app, "", reg,
                "CALLBACK_DISPATCH_FAILED", "CALLBACK_BIND_TIMEOUT", "TimeoutException"));
        var output = new ByteArrayOutputStream();
        DiagnosticPackage.write(context, output);
        String raw = new String(unzip(output.toByteArray()).get("state.json"), StandardCharsets.UTF_8);
        var entries = new JSONObject(raw).getJSONArray("clients");
        JSONObject target = null;
        for (int i = 0; i < entries.length(); i++)
            if (app.equals(entries.getJSONObject(i).getString("app"))) target = entries.getJSONObject(i);
        assertTrue(target != null);
        assertEquals("CALLBACK_DISPATCH_FAILED", target.getString("callbackResult"));
        assertEquals("CALLBACK_BIND_TIMEOUT", target.getString("callbackStage"));
        assertEquals("TimeoutException", target.getString("callbackFailure"));
        assertTrue(target.getLong("verifiedSdkSubmissionAt") > 0);
        assertFalse(target.getBoolean("sdkCallbackReceiptVerified"));
        assertFalse(raw.contains(reg)); assertFalse(raw.contains(credentials)); assertFalse(raw.contains(signer));
        assertFalse(target.has("registration_verified_uid")); assertFalse(target.has("registration_verified_install"));
    }

    private static LinkedHashMap<String, byte[]> unzip(byte[] archive) throws Exception {
        var entries = new LinkedHashMap<String, byte[]>();
        try (var input = new ZipInputStream(new ByteArrayInputStream(archive))) {
            java.util.zip.ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                if (!entry.isDirectory()) entries.put(entry.getName(), input.readAllBytes());
            }
        }
        return entries;
    }
}
