package org.example.mcsrealsdkprobe;

import static org.junit.Assert.*;
import android.app.Application;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import java.lang.reflect.Proxy;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

/**
 * Black-box calls into the official supplied AAR using a simulated PackageManager.
 * This tests actual SDK code, but is NOT remote Binder/startService device evidence.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class OfficialSdkContractTest {
    @Test public void officialSdkFallsBackToOrdinaryLegacyProviderAndDispatchesRegister()
            throws Exception {
        Application context = RuntimeEnvironment.getApplication();
        PackageInfo provider = new PackageInfo();
        provider.packageName = "com.coloros.mcs";
        provider.versionCode = 1019;
        provider.versionName = "0.1.0-poc";
        provider.applicationInfo = new ApplicationInfo();
        provider.applicationInfo.packageName = provider.packageName;
        provider.applicationInfo.uid = 10123;
        provider.applicationInfo.flags = 0;
        provider.applicationInfo.metaData = new Bundle();
        provider.applicationInfo.metaData.putBoolean("supportOpenPush", true);
        Shadows.shadowOf(context.getPackageManager()).installPackage(provider);
        SdkAdapter sdk = new SdkAdapter(Class.forName("com.heytap.msp.push.HeytapPushManager"),
                android.content.Context.class, context);
        assertEquals("com.coloros.mcs", sdk.query("getMcsPackageName"));
        assertEquals("com.coloros.mcssdk.action.RECEIVE_SDK_MESSAGE",
                sdk.query("getReceiveSdkAction"));
        assertEquals(Boolean.TRUE, sdk.query("isSupportPush"));
        Class<?> callback = Class.forName("com.heytap.msp.push.callback.ICallBackResultService");
        Object receiver = Proxy.newProxyInstance(callback.getClassLoader(),
                new Class<?>[]{callback}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals": return args != null && args.length == 1 && proxy == args[0];
                        case "toString": return "ContractCallback";
                        default: return null;
                    }
                });
        sdk.register(receiver, callback, "", "");
        Intent registration = null;
        for (Intent intent; (intent = Shadows.shadowOf(context).getNextStartedService()) != null;) {
            if (intent.getIntExtra("type", -1) == 12289) registration = intent;
        }
        assertNotNull("Actual SDK must dispatch registration through Android API", registration);
        assertEquals(provider.packageName, registration.getPackage());
        assertEquals("com.coloros.mcssdk.action.RECEIVE_SDK_MESSAGE", registration.getAction());
        System.out.println("Official AAR " + sdk.version()
                + ": simulated legacy discovery and register Intent dispatch PASS");
    }
}
