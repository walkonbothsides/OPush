package com.coloros.mcs;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import java.util.Set;
import java.util.TreeSet;

/** Manifest-level OPPO/Heytap SDK discovery, independent of registration state. */
final class SupportedPushApps {
    private SupportedPushApps() {}

    enum Provider {
        TPNS("TPNS", "com.tencent.android.tpush."),
        JPUSH("极光", "cn.jpush.android."),
        GETUI("个推", "com.igexin."),
        UNKNOWN("未识别", "");

        final String label;
        final String componentPrefix;
        Provider(String label, String componentPrefix) {
            this.label = label;
            this.componentPrefix = componentPrefix;
        }
    }

    /** Component evidence identifies bundled SDKs, not which route delivered a message. */
    static Set<Provider> providers(Context context, String app) {
        Set<Provider> result = java.util.EnumSet.noneOf(Provider.class);
        try {
            var info = context.getPackageManager().getPackageInfo(app,
                    PackageManager.GET_SERVICES | PackageManager.GET_RECEIVERS
                            | PackageManager.GET_PROVIDERS | PackageManager.MATCH_DISABLED_COMPONENTS
                            | PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS);
            addProviders(result, info.services);
            addProviders(result, info.receivers);
            addProviders(result, info.providers);
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            // Removed or hidden packages stay unclassified; do not guess from the app name.
        }
        if (result.isEmpty()) result.add(Provider.UNKNOWN);
        return result;
    }

    private static void addProviders(Set<Provider> result, android.content.pm.ComponentInfo[] components) {
        if (components == null) return;
        for (var component : components) {
            if (component == null || component.name == null) continue;
            for (var provider : Provider.values()) {
                if (provider != Provider.UNKNOWN && component.name.startsWith(provider.componentPrefix))
                    result.add(provider);
            }
        }
    }

    /** Manifest inspection only: no component is invoked and no SDK submission is inferred. */
    enum CallbackCapability {
        DISCOVERABLE("检测到启用且导出的接收入口，实际 SDK 注册尚需应用自行发起"),
        PERMISSION_GATED("检测到接收入口，但有权限限制；不代表可注册"),
        NON_EXPORTED("检测到接收入口，但未导出；不代表可注册"),
        DISABLED("检测到接收入口，但当前未启用；不代表可注册"),
        NOT_DISCOVERED("未发现可见的 SDK 接收入口；可能未声明或不可见");

        final String description;
        CallbackCapability(String description) { this.description = description; }
    }

    static CallbackCapability callbackCapability(Context context, String app) {
        var manager = context.getPackageManager();
        int flags = PackageManager.MATCH_DISABLED_COMPONENTS
                | PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS;
        var discovered = CallbackCapability.NOT_DISCOVERED;
        for (String action : new String[]{RegistrationCallbackFrame.ACTION,
                RegistrationCallbackFrame.HEYTAP_ACTION}) {
            var intent = new Intent(action).setPackage(app);
            // Keep disabled components in discovery, but only inspect normal query results
            // for active components; the manifest alone is not a delivery/registration test.
            java.util.List<android.content.pm.ResolveInfo> all, live;
            try {
                all = manager.queryIntentServices(intent, flags);
                live = manager.queryIntentServices(intent, 0);
            } catch (RuntimeException inaccessible) {
                // Package may have disappeared or be hidden. Do not turn this into a UI crash.
                continue;
            }
            for (var match : all) {
                var service = match.serviceInfo;
                if (service == null || !app.equals(service.packageName)) continue;
                var capability = CallbackCapability.DISABLED;
                boolean enabled = live.stream().anyMatch(candidate -> candidate.serviceInfo != null
                        && app.equals(candidate.serviceInfo.packageName)
                        && java.util.Objects.equals(service.name, candidate.serviceInfo.name)
                        && candidate.serviceInfo.enabled
                        && (candidate.serviceInfo.applicationInfo == null
                            || candidate.serviceInfo.applicationInfo.enabled));
                if (enabled) capability = !service.exported ? CallbackCapability.NON_EXPORTED
                        : service.permission != null && !service.permission.isEmpty()
                            ? CallbackCapability.PERMISSION_GATED : CallbackCapability.DISCOVERABLE;
                if (capability.ordinal() < discovered.ordinal()) discovered = capability;
            }
        }
        return discovered;
    }

    static Set<String> query(Context context) {
        Set<String> packages = new TreeSet<>();
        int flags = PackageManager.MATCH_DISABLED_COMPONENTS
                | PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS;
        for (String action : new String[]{RegistrationCallbackFrame.ACTION,
                RegistrationCallbackFrame.HEYTAP_ACTION}) {
            for (var match : context.getPackageManager().queryIntentServices(new Intent(action), flags)) {
                if (match.serviceInfo != null && match.serviceInfo.packageName != null
                        && !match.serviceInfo.packageName.isEmpty()
                        && !context.getPackageName().equals(match.serviceInfo.packageName))
                    packages.add(match.serviceInfo.packageName);
            }
        }
        return packages;
    }

    static boolean installed(Context context, String app) {
        try {
            context.getPackageManager().getApplicationInfo(app, 0);
            return true;
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            return false;
        }
    }
}
