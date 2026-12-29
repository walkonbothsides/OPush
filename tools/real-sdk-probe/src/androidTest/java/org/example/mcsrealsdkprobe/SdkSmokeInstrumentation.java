package org.example.mcsrealsdkprobe;

import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.ServiceInfo;
import android.os.Bundle;
import java.lang.reflect.Proxy;

/**
 * Runs the unmodified supplied SDK against THIS rejection-only provider.
 * Empty credentials test transport only; no cloud authentication/success is attempted.
 * No SDK callback payload or private value is included in instrumentation output.
 */
public final class SdkSmokeInstrumentation extends Instrumentation {
    private boolean binderOnly;
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        binderOnly = arguments != null && arguments.getBoolean("binderOnly", false);
        start();
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        try {
            ServiceInfo provider = getTargetContext().getPackageManager().getServiceInfo(
                    new ComponentName("com.coloros.mcs", "com.coloros.mcs.McsEntryService"), 0);
            if ((provider.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0)
                throw new IllegalStateException("Ordinary test provider required");
            report.putBoolean("providerSystemApp", false);
            report.putInt("probeUid", getTargetContext().getApplicationInfo().uid);
            // Keep the target app foreground so the first measurement is not a background test.
            startActivitySync(new Intent(getTargetContext(), RealSdkProbeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            runOnMainSync(() -> {
                try {
                    Class<?> facade = Class.forName("com.heytap.msp.push.HeytapPushManager");
                    SdkAdapter adapter = new SdkAdapter(facade, android.content.Context.class,
                            getTargetContext());
                    report.putString("sdkVersion", adapter.version());
                    Object pkg = adapter.query("getMcsPackageName");
                    Object action = adapter.query("getReceiveSdkAction");
                    report.putString("selectedPackage", "com.coloros.mcs".equals(pkg)
                            || "com.heytap.mcs".equals(pkg) ? String.valueOf(pkg) : "none/unexpected");
                    report.putString("selectedAction",
                            "com.coloros.mcssdk.action.RECEIVE_SDK_MESSAGE".equals(action)
                            || "com.mcs.action.RECEIVE_SDK_MESSAGE".equals(action)
                            ? String.valueOf(action) : "none/unexpected");
                    boolean supported = Boolean.TRUE.equals(adapter.query("isSupportPush"));
                    report.putBoolean("isSupportPush", supported);
                    if (!supported || !"com.coloros.mcs".equals(pkg)) {
                        report.putString("registerCall", "SKIPPED: discovery rejected this provider");
                        return;
                    }
                    if (binderOnly) {
                        // Exercise the real SDK's public helper and its bundled Binder proxy.
                        // This is a separate diagnostic command, not register() transport.
                        Class<?> service = Class.forName("com.heytap.mcssdk.PushService");
                        Object instance = service.getMethod("getInstance").invoke(null);
                        service.getMethod("bindMcsService", int.class).invoke(instance, 12306);
                        report.putString("binderCall", "Official SDK bindMcsService(12306) invoked");
                        return;
                    }
                    Class<?> callback = Class.forName(
                            "com.heytap.msp.push.callback.ICallBackResultService");
                    Object receiver = Proxy.newProxyInstance(callback.getClassLoader(),
                            new Class<?>[]{callback}, (proxy, method, args) -> {
                                switch (method.getName()) {
                                    case "toString": return "TransportOnlyCallback";
                                    case "hashCode": return System.identityHashCode(proxy);
                                    case "equals": return args != null && args.length == 1 && proxy == args[0];
                                    default:
                                        synchronized (report) {
                                            report.putString("callbackMethod", method.getName());
                                            if (args != null && args.length > 0 && args[0] instanceof Integer)
                                                report.putInt("callbackStatus", (Integer) args[0]);
                                        }
                                        return null;
                                }
                            });
                    report.putString("registerCall", adapter.register(receiver, callback, "", ""));
                    report.putString("credentials", "EMPTY: local transport test only");
                } catch (Exception | LinkageError e) {
                    report.putString("apiFailureClass", e.getClass().getSimpleName());
                }
            });
            // Request receipt is measured independently in the provider's public diagnostic UI.
            android.os.SystemClock.sleep(1500);
            report.putString("cloudRegistration", "NOT IMPLEMENTED");
            report.putString("pushDelivery", "NOT IMPLEMENTED");
            saveReport(report);
            finish(android.app.Activity.RESULT_OK, report);
        } catch (Exception | LinkageError e) {
            report.putString("harnessFailureClass", e.getClass().getSimpleName());
            saveReport(report);
            finish(android.app.Activity.RESULT_CANCELED, report);
        }
    }

    private void saveReport(Bundle report) {
        // This Bundle is built exclusively from public diagnostic fields above.
        // It never contains incoming SDK extras, credential values or callback payloads.
        android.content.SharedPreferences.Editor editor = getTargetContext()
                .getSharedPreferences("sdk_smoke_report", 0).edit().clear();
        for (String key : report.keySet()) {
            Object value = report.get(key);
            if (value instanceof String) editor.putString(key, (String) value);
            else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
        }
        editor.putLong("elapsed_ms", android.os.SystemClock.elapsedRealtime()).commit();
    }
}
