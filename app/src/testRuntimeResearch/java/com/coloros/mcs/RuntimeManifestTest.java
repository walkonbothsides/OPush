package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class RuntimeManifestTest {
    @Test public void runtimeUsesProviderUidAndPrivateNetworkControlsInOnePackage() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var pm = context.getPackageManager();
        assertEquals("com.coloros.mcs", context.getPackageName());
        assertTrue(pm.getServiceInfo(new ComponentName(context, McsEntryService.class), 0).exported);
        assertEquals(DeviceEnrollmentResearchActivity.class.getName(),
                pm.getLaunchIntentForPackage(context.getPackageName()).getComponent().getClassName());
        assertTrue(java.util.Arrays.asList(pm.getPackageInfo(context.getPackageName(),
                PackageManager.GET_PERMISSIONS).requestedPermissions).contains("android.permission.INTERNET"));
        assertFalse(pm.getServiceInfo(new ComponentName(context, CnSessionService.class), 0).exported);
        assertFalse(pm.getActivityInfo(new ComponentName(context, CnServiceActivity.class), 0).exported);
        assertTrue(pm.getApplicationInfo(context.getPackageName(), PackageManager.GET_META_DATA)
                .metaData.getBoolean("supportOpenPush"));
    }
}
