package com.coloros.mcs;

import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ReleaseBundledRuntimeTest {
    @Test public void releaseNeedsOnlyCipherAndSessionKey() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        assertArrayEquals(new String[]{"libheytap_mcs_cipheralgo_fixed.so", "session-public.der"}, VendorRuntime.NAMES);
        assertEquals(VendorRuntime.NAMES.length, VendorRuntime.HASHES.length);
        assertEquals("mcs-native-research", VendorRuntime.target(context, 0).getParentFile().getName());
        assertEquals("mcs-crypto-research", VendorRuntime.target(context, 1).getParentFile().getName());
        assertFalse(java.util.Arrays.asList(context.getAssets().list("mcs-runtime")).contains("libmmkv.so"));
    }

    @Test public void migrationPreservesStateAndRemovesOnlyOldDexAfterHeartbeat() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var saved = context.getSharedPreferences("enrollment_state", 0);
        saved.edit().putString("device_id", "synthetic-owned-id").putBoolean("device_enrollment_accepted", true).commit();
        var receipt = context.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        receipt.edit().putInt("cursor", 23).commit();
        var before = saved.getAll(); var cursor = receipt.getAll();
        var folder = new java.io.File(context.getFilesDir(), "mcs-crypto-research");
        assertTrue(folder.mkdirs());
        var dex = new java.io.File(folder, "classes3.dex");
        var key = new java.io.File(folder, "session-public.der");
        java.nio.file.Files.write(dex.toPath(), new byte[]{1});
        java.nio.file.Files.write(key.toPath(), new byte[]{2});
        PushMigration.prepare(context); PushMigration.prepare(context);
        assertTrue(dex.exists());
        PushMigration.connected(context); PushMigration.connected(context);
        assertFalse(dex.exists()); assertTrue(key.exists());
        // An older APK may restore its runtime during a rollback; cleanup must remain retryable.
        java.nio.file.Files.write(dex.toPath(), new byte[]{1});
        PushMigration.connected(context); assertFalse(dex.exists());
        assertStatePreserved(before, saved.getAll());
        assertEquals(cursor, receipt.getAll());
    }

    @Test public void preparesBundledRuntimeWithoutExternalFilesAndPreservesEnrollment() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        assertTrue(VendorRuntime.hasBundledRuntime(context));
        var saved = context.getSharedPreferences("enrollment_state", 0);
        saved.edit().putString("device_id", "synthetic-own-state").putBoolean("device_enrollment_accepted", true).commit();
        var before = saved.getAll();
        assertFalse(ReleaseServiceController.hasRuntime(context));
        ReleaseRuntime.prepare(context);
        VendorRuntime.validate(context);
        assertEquals("RSA", VendorRuntime.sessionPublicKey(context).getAlgorithm());
        assertTrue(ReleaseServiceController.hasRuntime(context));
        ReleaseRuntime.prepare(context);
        assertStatePreserved(before, saved.getAll());
        assertTrue(context.getSharedPreferences("app_registration_cloud", 0).getAll().isEmpty());
        assertTrue(context.getSharedPreferences("registration_callback_delivery", 0).getAll().isEmpty());
    }

    private static void assertStatePreserved(
            java.util.Map<String, ?> before,
            java.util.Map<String, ?> after) {
        for (var entry : before.entrySet()) {
            assertEquals(entry.getValue(), after.get(entry.getKey()));
        }
    }

    @Test public void bundledReleaseHidesManualImportControl() {
        var context = RuntimeEnvironment.getApplication();
        assertTrue(VendorRuntime.hasBundledRuntime(context));
        var controller = Robolectric.buildActivity(ReleaseActivity.class).create();
        try {
            var views = new java.util.ArrayList<android.view.View>();
            controller.get().getWindow().getDecorView().findViewsWithText(views, "导入 MCS",
                    android.view.View.FIND_VIEWS_WITH_TEXT);
            assertTrue(views.isEmpty());
        } finally { controller.destroy(); }
    }
}
