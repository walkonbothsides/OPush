package com.coloros.mcs;

import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class DexFreeInputsTest {
    @Test public void ownedProtocolChecksDoNotNeedOriginalRuntime() throws Exception {
        ProtocolSelfCheck.verify();
        assertThrows(IllegalArgumentException.class, () -> ConnectionMetadata.encode(java.util.Map.of(1, "\ud800"), true, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> ConnectionMetadata.encode(java.util.Map.of(1, "x".repeat(4097)), true, 0, 0));
    }

    @Test public void callbackModesRoundTripWithoutNativeCode() throws Exception {
        byte[] key = java.util.Base64.getDecoder().decode("isvrbeT7qUywVEZ1Ia0/aUVA/TcFaeV0wC8qFLc8rg4=");
        for (String plain : new String[]{"a", "测试😀", "x".repeat(100)}) {
            assertEquals(plain, new String(SdkCallbackFrame.decrypt(key, SdkCallbackCrypto.encrypt(plain, true)), java.nio.charset.StandardCharsets.UTF_8));
            assertFalse(SdkCallbackCrypto.encrypt(plain, false).isEmpty());
        }
        assertArrayEquals(new byte[0], SdkCallbackFrame.decrypt(key, SdkCallbackCrypto.encrypt("", true)));
        assertEquals("", SdkCallbackCrypto.encrypt("", false));
        assertThrows(IllegalArgumentException.class, () -> SdkCallbackCrypto.encrypt("\ud800", true));
    }

    @Test public void migrationRejectsBrokenStateWithoutMarkingSuccess() {
        var context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("enrollment_state", 0).edit().putBoolean("device_enrollment_accepted", true).commit();
        assertThrows(IllegalStateException.class, () -> PushMigration.prepare(context));
        assertFalse(context.getSharedPreferences(PushMigration.STATE, 0).contains("version"));
    }

    @Test public void completedMigrationStillRejectsNewlyBrokenEnrollment() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        PushMigration.prepare(context);
        context.getSharedPreferences("enrollment_state", 0).edit().putBoolean("device_enrollment_accepted", true).commit();
        assertThrows(IllegalStateException.class, () -> PushMigration.prepare(context));
    }

    @Test public void missingNativeCodeFailsBeforeAnyRegistrationTraffic() {
        var context = RuntimeEnvironment.getApplication();
        assertThrows(Exception.class, () -> NativeCipher.load(context));
        assertEquals("DEVICE_ENROLLMENT_FAILED", DeviceEnrollment.enroll(context, "synthetic_enrollment"));
        assertFalse(context.getSharedPreferences("synthetic_enrollment", 0).getBoolean("post_body_write_started", true));
    }

    @Test public void pushRequestsUseTheMcsCompatibilityVersion() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var discovery = android.net.Uri.parse(PushInputs.discovery(context).toString());
        assertEquals("53604", discovery.getQueryParameter("mcs_version"));
        assertEquals("5.36.4", PushInputs.device(context, "synthetic", "synthetic", 12345).get("mcs_version"));
        var metadata = new String(PushInputs.metadata(context), java.nio.charset.StandardCharsets.ISO_8859_1);
        char versionField = (12 << 3) | 2;
        String version = "5.36.4";
        assertTrue(metadata.contains("" + versionField + (char) version.length() + version));
    }

    @Test public void deviceFieldsUseStableLocalStateAndSignedExplicitInputs() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var fields = PushInputs.device(context, "synthetic-provider", "synthetic-secret", 12345);
        assertEquals("synthetic-provider", fields.get("app_key"));
        assertEquals("12345", fields.get("timestamp"));
        String signature = fields.remove("sign");
        assertEquals(EnrollmentSigner.sign(fields, "synthetic-secret"), signature);
        var repeated = PushInputs.device(context, "synthetic-provider", "synthetic-secret", 12345);
        assertEquals(fields.get("client_id"), repeated.get("client_id"));
        assertTrue(context.getSharedPreferences("enrollment_state", 0).getAll().isEmpty());
    }

    @Test public void callbackSelectionUsesSdkMetadataBoundary() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var info = new android.content.pm.PackageInfo();
        info.packageName = "com.example.sdk";
        info.applicationInfo = new android.content.pm.ApplicationInfo();
        info.applicationInfo.packageName = info.packageName;
        info.applicationInfo.metaData = new android.os.Bundle();
        org.robolectric.Shadows.shadowOf(context.getPackageManager()).installPackage(info);
        assertFalse(SdkCallbackCrypto.usesAes(context, info.packageName));
        info.applicationInfo.metaData.putInt("sdkVersion", 2209);
        assertFalse(SdkCallbackCrypto.usesAes(context, info.packageName));
        info.applicationInfo.metaData.putInt("sdkVersion", 2210);
        assertTrue(SdkCallbackCrypto.usesAes(context, info.packageName));
    }
}
