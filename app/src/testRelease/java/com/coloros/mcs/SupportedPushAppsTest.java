package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 32)
public class SupportedPushAppsTest {
    @Test public void providersUseComponentNamespacesAndKeepMultipleSdks() {
        var context = RuntimeEnvironment.getApplication();
        var info = new android.content.pm.PackageInfo();
        info.packageName = "synthetic.multisdk";
        var tpns = new ServiceInfo();
        tpns.name = "com.tencent.android.tpush.service.XGPushService";
        tpns.enabled = false;
        var jpush = new android.content.pm.ActivityInfo();
        jpush.name = "cn.jpush.android.service.PushReceiver";
        info.services = new ServiceInfo[]{tpns};
        info.receivers = new android.content.pm.ActivityInfo[]{jpush};
        Shadows.shadowOf(context.getPackageManager()).installPackage(info);
        assertEquals(java.util.Set.of(SupportedPushApps.Provider.TPNS, SupportedPushApps.Provider.JPUSH),
                SupportedPushApps.providers(context, info.packageName));
        assertEquals(java.util.Set.of(SupportedPushApps.Provider.UNKNOWN),
                SupportedPushApps.providers(context, "com.tencent.android.tpush.fake"));
    }

    @Test public void disabledSdkServiceIsStillDiscoverableAndChangesAreReflected() {
        var context = RuntimeEnvironment.getApplication();
        var pm = Shadows.shadowOf(context.getPackageManager());
        var intent = new Intent(RegistrationCallbackFrame.HEYTAP_ACTION);
        assertTrue(SupportedPushApps.query(context).isEmpty());
        var match = new ResolveInfo();
        match.serviceInfo = new ServiceInfo();
        match.serviceInfo.packageName = "synthetic.disabled.client";
        match.serviceInfo.name = "synthetic.disabled.client.PushService";
        match.serviceInfo.enabled = false;
        pm.addResolveInfoForIntent(intent, match);
        assertTrue(SupportedPushApps.query(context).contains("synthetic.disabled.client"));
        pm.removeResolveInfosForIntent(intent, "synthetic.disabled.client");
        assertTrue(SupportedPushApps.query(context).isEmpty());
    }

    @Test public void manifestCapabilityDistinguishesDisabledPrivateGatedAndDiscoverable() {
        var context = RuntimeEnvironment.getApplication();
        var pm = Shadows.shadowOf(context.getPackageManager());
        String app = "synthetic.callback";
        var intent = new Intent(RegistrationCallbackFrame.ACTION).setPackage(app);
        assertEquals(SupportedPushApps.CallbackCapability.NOT_DISCOVERED,
                SupportedPushApps.callbackCapability(context, app));
        var match = new ResolveInfo();
        var service = new ServiceInfo();
        service.packageName = app;
        service.name = app + ".PushService";
        service.enabled = false;
        service.exported = false;
        match.serviceInfo = service;
        pm.addResolveInfoForIntent(intent, match);
        assertEquals(SupportedPushApps.CallbackCapability.DISABLED,
                SupportedPushApps.callbackCapability(context, app));
        service.enabled = true;
        assertEquals(SupportedPushApps.CallbackCapability.NON_EXPORTED,
                SupportedPushApps.callbackCapability(context, app));
        service.exported = true;
        service.permission = "synthetic.permission.RECEIVE";
        assertEquals(SupportedPushApps.CallbackCapability.PERMISSION_GATED,
                SupportedPushApps.callbackCapability(context, app));
        service.permission = null;
        assertEquals(SupportedPushApps.CallbackCapability.DISCOVERABLE,
                SupportedPushApps.callbackCapability(context, app));
    }
}
