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
@Config(sdk = 33)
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

    @Test public void addsOnlyRequestedProvidersWithRealComponentEvidence() {
        assertProviders("synthetic.baidu", java.util.Set.of(SupportedPushApps.Provider.BAIDU),
                "com.baidu.android.pushservice.PushService");
        assertProviders("synthetic.bytedance", java.util.Set.of(SupportedPushApps.Provider.BYTEDANCE),
                "com.ss.android.message.PushJobService");
        assertProviders("synthetic.gmp", java.util.Set.of(SupportedPushApps.Provider.BYTEDANCE),
                "com.bytedance.push.alive.ForegroundService");
        assertProviders("synthetic.umeng", java.util.Set.of(SupportedPushApps.Provider.UMENG),
                "com.umeng.message.component.UmengMessageReceiverService");
        assertProviders("synthetic.alibaba", java.util.Set.of(SupportedPushApps.Provider.ALIBABA),
                "org.android.agoo.accs.AgooService", "com.taobao.agoo.TaobaoMessageIntentReceiverService");
        assertProviders("synthetic.meituan", java.util.Set.of(SupportedPushApps.Provider.MEITUAN),
                "com.dianping.oppopush.OPPOPushService");
        assertProviders("synthetic.meituan2", java.util.Set.of(SupportedPushApps.Provider.MEITUAN),
                "com.meituan.android.pt.mtpush.notify.push.PushTokenReceiver");
        assertEquals(java.util.Set.of("TPNS", "JPUSH", "GETUI", "BAIDU", "BYTEDANCE",
                "UMENG", "ALIBABA", "MEITUAN", "UNKNOWN"),
                java.util.Arrays.stream(SupportedPushApps.Provider.values())
                        .map(Enum::name).collect(java.util.stream.Collectors.toSet()));
        assertEquals("TPNS", SupportedPushApps.Provider.TPNS.label);
    }

    @Test public void tpnsRecognizesModernCoreAndSpecificVendorAdapterWithoutNewProvider() {
        assertProviders("synthetic.tpns.modern", java.util.Set.of(SupportedPushApps.Provider.TPNS),
                "com.tencent.tpns.mqttchannel.services.MqttService");
        assertProviders("synthetic.tpns.vendor", java.util.Set.of(SupportedPushApps.Provider.TPNS),
                "com.tencent.android.hwpush.HWPushMessageReceiver");
        assertProviders("synthetic.tpns.huawei", java.util.Set.of(SupportedPushApps.Provider.TPNS),
                "com.huawei.android.hms.tpns.HWHmsMessageService");
    }

    @Test public void sharedAgooDoesNotMisclassifyUmengButDedicatedAliSdkCoexists() {
        assertProviders("synthetic.umeng.shared", java.util.Set.of(SupportedPushApps.Provider.UMENG),
                "com.umeng.message.component.UmengMessageHandlerService",
                "org.android.agoo.accs.AgooService", "com.taobao.accs.ChannelService");
        assertProviders("synthetic.separate.sdks",
                java.util.Set.of(SupportedPushApps.Provider.UMENG, SupportedPushApps.Provider.ALIBABA),
                "com.umeng.message.UmengService", "com.alibaba.sdk.android.push.AliyunPushIntentService");
    }

    @Test public void sharedVendorAndAnalyticsComponentsAreNotPushProviderEvidence() {
        assertProviders("synthetic.neutral", java.util.Set.of(SupportedPushApps.Provider.UNKNOWN),
                "com.heytap.msp.push.service.DataMessageCallbackService",
                "com.vivo.pushclient.action.RECEIVE", "com.taobao.accs.ChannelService",
                "com.umeng.analytics.AnalyticsService", "com.bytedance.applog.ReportService",
                "com.alibaba.sdk.android.push.CloudPushIntentService",
                "com.tencent.android.hwpush.UnrelatedService");
    }

    @Test public void thirdActionDiscoversAppsWithoutChangingCallbackTarget() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var pm = Shadows.shadowOf(context.getPackageManager());
        var msp = new Intent(SupportedPushApps.MSP_DISCOVERY_ACTION);
        var legacy = new Intent(RegistrationCallbackFrame.HEYTAP_ACTION);
        var client = match("synthetic.msp.only", "synthetic.msp.only.CallbackService");
        var duplicate = match("synthetic.duplicate", "synthetic.duplicate.CallbackService");
        pm.addResolveInfoForIntent(msp, client);
        pm.addResolveInfoForIntent(msp, duplicate);
        pm.addResolveInfoForIntent(legacy, duplicate);
        pm.addResolveInfoForIntent(msp, match(context.getPackageName(), "synthetic.Self"));
        assertEquals(java.util.Set.of("synthetic.msp.only", "synthetic.duplicate"),
                SupportedPushApps.query(context));
        var dashboard = ReleaseDashboardState.read(context);
        assertTrue(dashboard.clients.stream().anyMatch(c ->
                c.app().equals("synthetic.msp.only") && c.supported() && !c.accepted()
                        && c.registrationId().isEmpty()));
        var target = RegistrationCallbackFrame.resolveTarget(context, "synthetic.msp.only");
        assertEquals(RegistrationCallbackFrame.HEYTAP_ACTION, target.getAction());
        assertThrows(java.net.ProtocolException.class,
                () -> SdkDataCallback.target(context, "synthetic.msp.only"));
    }

    private static ResolveInfo match(String packageName, String componentName) {
        var match = new ResolveInfo();
        match.serviceInfo = new ServiceInfo();
        match.serviceInfo.packageName = packageName;
        match.serviceInfo.name = componentName;
        match.serviceInfo.enabled = true;
        match.serviceInfo.exported = true;
        return match;
    }

    private static void assertProviders(String packageName, java.util.Set<SupportedPushApps.Provider> expected,
            String... serviceNames) {
        var context = RuntimeEnvironment.getApplication();
        var info = new android.content.pm.PackageInfo();
        info.packageName = packageName;
        info.services = new ServiceInfo[serviceNames.length];
        for (int i = 0; i < serviceNames.length; i++) {
            info.services[i] = new ServiceInfo();
            info.services[i].packageName = packageName;
            info.services[i].name = serviceNames[i];
            info.services[i].enabled = false;
        }
        Shadows.shadowOf(context.getPackageManager()).installPackage(info);
        assertEquals(packageName, expected, SupportedPushApps.providers(context, packageName));
    }


    @Test @Config(sdk = 32) public void manifestCapabilityDistinguishesDisabledPrivateGatedAndDiscoverable() {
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
