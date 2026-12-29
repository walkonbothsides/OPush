package com.coloros.mcs;

import android.app.ActivityManager;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.app.usage.UsageStatsManager;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONObject;

/** Non-secret, point-in-time projection of the Framework state attached to an export. */
final class DiagnosticSnapshot {
    private DiagnosticSnapshot() {}

    static JSONObject build(Context context) {
        var root = new JSONObject();
        var state = ReleaseDashboardState.read(context);
        put(root, "schema", 1);
        put(root, "generatedAt", DiagnosticLog.now());
        put(root, "app", app(context));
        put(root, "device", device());
        put(root, "process", process(context));
        put(root, "runtime", runtime(context, state));
        put(root, "logOptions", logOptions(context));
        put(root, "notifications", notifications(context));
        put(root, "network", network(context));
        put(root, "power", power(context));
        put(root, "zygisk", zygisk(context));
        put(root, "clients", clients(context, state));
        put(root, "delegation", delegation(state));
        put(root, "publishDiagnostic", publishDiagnostic(state));
        put(root, "sdkInput", sdkInput(context));
        return root;
    }

    private static JSONObject app(Context context) {
        var item = new JSONObject();
        var info = context.getApplicationInfo();
        put(item, "package", context.getPackageName());
        put(item, "versionName", BuildConfig.VERSION_NAME);
        put(item, "versionCode", BuildConfig.VERSION_CODE);
        put(item, "frameworkVersion", BuildConfig.VERSION_NAME);
        put(item, "targetSdk", info.targetSdkVersion);
        put(item, "minSdk", info.minSdkVersion);
        put(item, "debuggable", (info.flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0);
        var pm = context.getPackageManager();
        try {
            var packageInfo = pm.getPackageInfo(context.getPackageName(),
                    PackageManager.GET_SIGNING_CERTIFICATES);
            put(item, "firstInstallTime", packageInfo.firstInstallTime);
            put(item, "lastUpdateTime", packageInfo.lastUpdateTime);
            var signers = packageInfo.signingInfo == null ? null
                    : packageInfo.signingInfo.getApkContentsSigners();
            if (signers != null && signers.length > 0)
                put(item, "signerSha256", sha256(signers[0].toByteArray()));
        } catch (Exception unavailable) {
            put(item, "packageInfo", "unavailable");
        }
        try {
            put(item, "installer", pm.getInstallSourceInfo(context.getPackageName())
                    .getInstallingPackageName());
        } catch (Exception unavailable) {
            put(item, "installer", "unavailable");
        }
        return item;
    }

    private static JSONObject device() {
        var item = new JSONObject();
        put(item, "manufacturer", Build.MANUFACTURER);
        put(item, "brand", Build.BRAND);
        put(item, "model", Build.MODEL);
        put(item, "device", Build.DEVICE);
        put(item, "product", Build.PRODUCT);
        put(item, "hardware", Build.HARDWARE);
        put(item, "sdk", Build.VERSION.SDK_INT);
        put(item, "release", Build.VERSION.RELEASE);
        put(item, "securityPatch", Build.VERSION.SECURITY_PATCH);
        put(item, "abis", new JSONArray(Arrays.asList(Build.SUPPORTED_ABIS)));
        put(item, "locale", Locale.getDefault().toLanguageTag());
        put(item, "timeZone", TimeZone.getDefault().getID());
        return item;
    }

    private static JSONObject process(Context context) {
        var item = new JSONObject();
        put(item, "pid", Process.myPid());
        put(item, "uptimeMs", SystemClock.elapsedRealtime());
        put(item, "threads", Thread.activeCount());
        var manager = context.getSystemService(ActivityManager.class);
        if (manager != null) {
            put(item, "memoryClassMb", manager.getMemoryClass());
            put(item, "largeMemoryClassMb", manager.getLargeMemoryClass());
        }
        var state = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(state);
        put(item, "importance", state.importance);
        put(item, "lastTrimLevel", state.lastTrimLevel);
        return item;
    }

    private static JSONObject runtime(Context context, ReleaseDashboardState state) {
        var item = new JSONObject();
        put(item, "serviceEnabled", state.serviceEnabled);
        put(item, "serviceStatus", state.serviceStatus);
        put(item, "sessionPhase", state.sessionPhase);
        put(item, "sessionWanted", state.sessionWanted);
        put(item, "connackAccepted", state.connackAccepted);
        put(item, "cloudSessionAccepted", state.cloudSessionAccepted);
        put(item, "sessionOnline", state.sessionOnline);
        put(item, "pingResponses", state.pingResponses);
        put(item, "consecutiveFailures", state.consecutiveFailures);
        put(item, "retryDelayMs", state.retryDelayMs);
        put(item, "messageBlocked", state.messageBlocked);
        put(item, "messageBlockedCursor", state.messageBlockedCursor);
        put(item, "messageBlockedReason", state.messageBlockedReason);
        put(item, "messageFailureCount", state.messageFailureCount);
        put(item, "cursor", state.cursor);
        var session = context.getSharedPreferences(CnSessionService.STATE, Context.MODE_PRIVATE);
        put(item, "messageFailureSequence", session.getInt("message_failure_sequence", -1));
        var receipt = context.getSharedPreferences(CnNotificationReceipt.STATE, Context.MODE_PRIVATE);
        int pending = receipt.getInt("pending_route_sequence", -1);
        if (pending > state.cursor) {
            put(item, "pendingRouteSequence", pending);
            put(item, "pendingRouteAtMs", receipt.getLong("pending_route_at", 0L));
            String route = receipt.getString("pending_route", "");
            put(item, "pendingRoute", "data".equals(route) || "notification".equals(route) ? route : "unknown");
        }
        put(item, "managedNotifications", state.managedNotifications);
        put(item, "notificationsLast24Hours", state.recentNotifications);
        put(item, "activeLiquidTasks", state.activeLiquidTasks);
        put(item, "deviceEnrolled", state.deviceEnrolled);
        put(item, "setupStatus", state.setupStatus);
        put(item, "setupFailureStage", state.setupFailure.stage());
        put(item, "setupFailureClass", state.setupFailure.type());
        put(item, "setupFailureReason", state.setupFailure.reason());
        if (state.setupFailure.httpStatus() > 0) put(item, "setupFailureHttpStatus", state.setupFailure.httpStatus());
        if (state.setupFailure.serverCode() != Integer.MIN_VALUE)
            put(item, "setupFailureServerCode", state.setupFailure.serverCode());
        put(item, "delegationEnabled", state.delegationEnabled);
        put(item, "delegationStatus", state.delegationStatus);
        put(item, "delegationSummary", state.delegationSummary);
        put(item, "iconStatus", state.iconStatus);
        put(item, "iconLastSuccess", state.iconLastSuccess);
        put(item, "iconLastAttempt", state.iconLastAttempt);
        put(item, "batteryExempt", state.batteryExempt);
        put(item, "notificationsEnabled", state.notificationsEnabled);
        put(item, "runtimeReady", state.runtimeReady);
        put(item, "rootAvailable", state.rootAvailable);
        put(item, "region", state.region == null ? "" : state.region.code);
        put(item, "registeredApps", state.registeredAppCount());
        put(item, "activeClients", state.activeClients());
        put(item, "pausedClients", state.pausedClients());
        put(item, "mutedClients", state.mutedClients());
        return item;
    }

    private static JSONObject logOptions(Context context) {
        var item = new JSONObject();
        put(item, "heartbeat", ServiceEventLog.heartbeatEnabled(context));
        put(item, "messageBody", ServiceEventLog.messageBodyEnabled(context));
        put(item, "authInputs", ServiceEventLog.authInputsEnabled(context));
        put(item, "registrationId", ServiceEventLog.registrationIdEnabled(context));
        put(item, "deviceId", ServiceEventLog.deviceIdEnabled(context));
        return item;
    }

    private static JSONObject notifications(Context context) {
        var item = new JSONObject();
        var manager = context.getSystemService(NotificationManager.class);
        put(item, "enabled", manager != null && manager.areNotificationsEnabled());
        put(item, "postNotificationsGranted", Build.VERSION.SDK_INT < 33
                ? manager != null && manager.areNotificationsEnabled()
                : context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        == PackageManager.PERMISSION_GRANTED);
        var channels = new JSONArray();
        if (manager != null) {
            for (var channel : manager.getNotificationChannels()) {
                var entry = new JSONObject();
                put(entry, "id", channel.getId());
                put(entry, "importance", channel.getImportance());
                put(entry, "group", channel.getGroup());
                put(entry, "sound", channel.getSound() != null);
                put(entry, "vibration", channel.shouldVibrate());
                channels.put(entry);
            }
        }
        put(item, "channels", channels);
        return item;
    }

    private static JSONObject network(Context context) {
        var item = new JSONObject();
        try {
            var manager = context.getSystemService(ConnectivityManager.class);
            NetworkCapabilities capabilities = manager == null ? null
                    : manager.getNetworkCapabilities(manager.getActiveNetwork());
            put(item, "connected", capabilities != null);
            if (capabilities != null) {
                var transports = new JSONArray();
                if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) transports.put("wifi");
                if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transports.put("cellular");
                if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transports.put("ethernet");
                if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) transports.put("vpn");
                put(item, "transports", transports);
                put(item, "validated",
                        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
                put(item, "metered", !capabilities.hasCapability(
                        NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
                put(item, "downstreamKbps", capabilities.getLinkDownstreamBandwidthKbps());
                put(item, "upstreamKbps", capabilities.getLinkUpstreamBandwidthKbps());
            }
        } catch (Exception unavailable) {
            put(item, "unavailable", "permission");
        }
        return item;
    }

    private static JSONObject power(Context context) {
        var item = new JSONObject();
        var power = context.getSystemService(PowerManager.class);
        put(item, "powerSaveMode", power != null && power.isPowerSaveMode());
        put(item, "deviceIdle", power != null && power.isDeviceIdleMode());
        put(item, "interactive", power != null && power.isInteractive());
        try {
            var usage = context.getSystemService(UsageStatsManager.class);
            put(item, "appStandbyBucket", usage == null ? -1 : usage.getAppStandbyBucket());
        } catch (Exception unavailable) {
            put(item, "appStandbyBucket", -1);
        }
        var battery = context.getSystemService(android.os.BatteryManager.class);
        if (battery != null) {
            put(item, "batteryPercent",
                    battery.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY));
        }
        return item;
    }

    private static JSONObject zygisk(Context context) {
        var item = new JSONObject();
        var last = ZygiskTargetManager.lastResult(context);
        put(item, "lastResult", last.code());
        put(item, "detail", last.detail());
        put(item, "updatedAt", last.updatedAt());
        return item;
    }

    private static JSONArray clients(Context context, ReleaseDashboardState state) {
        var result = new JSONArray();
        for (var client : state.clients) {
            var item = new JSONObject();
            put(item, "app", client.app());
            put(item, "mini", client.mini());
            put(item, "state", client.stateLabel());
            put(item, "accepted", client.accepted());
            put(item, "reregisterRequested", client.reregisterRequested());
            put(item, "verifiedSdkSubmissionAt",
                    ClientRegistrationStore.lastVerifiedRegistrationSubmissionAt(context, client.app(), client.mini()));
            var callback = ClientRegistrationStore.callbackDiagnostic(context, client.app(), client.mini());
            put(item, "callbackResult", callback.result());
            put(item, "callbackStage", callback.stage());
            put(item, "callbackFailure", callback.failureType());
            put(item, "callbackAttemptedAt", callback.attemptedAt());
            // Dispatch accepted by Android is not proof of SDK consumption.
            put(item, "sdkCallbackReceiptVerified", false);
            put(item, "supported", client.supported());
            put(item, "targetMissing", client.targetMissing());
            put(item, "notified", client.notified());
            put(item, "paused", client.paused());
            put(item, "notificationsOff", client.notificationsOff());
            put(item, "registrationId", client.maskedRegistrationId());
            put(item, "signer", client.signerStatus());
            put(item, "notificationType", client.notificationType());
            put(item, "pushTime", client.pushTime());
            result.put(item);
        }
        return result;
    }

    private static JSONArray delegation(ReleaseDashboardState state) {
        var result = new JSONArray();
        for (var client : state.delegationDiagnostics) {
            var item = new JSONObject();
            put(item, "target", client.target());
            put(item, "scope", client.scope());
            put(item, "status", client.status());
            put(item, "stage", client.stage());
            put(item, "errorType", client.errorType());
            put(item, "exitCode", client.exitCode());
            put(item, "updatedAt", client.updatedAt());
            put(item, "nextRetryAt", client.nextRetryAt());
            result.put(item);
        }
        return result;
    }

    private static JSONObject publishDiagnostic(ReleaseDashboardState state) {
        var diagnostic = state.diagnostic;
        var item = new JSONObject();
        put(item, "stage", diagnostic.stage());
        put(item, "result", diagnostic.result());
        put(item, "previousMode", diagnostic.previousMode());
        put(item, "exceptionClass", diagnostic.exceptionClass());
        put(item, "delegateQuery", diagnostic.delegateQuery());
        put(item, "targetChannelExists", diagnostic.targetChannelExists());
        put(item, "notifyStarted", diagnostic.notifyStarted());
        put(item, "updatedAt", diagnostic.updatedAt());
        return item;
    }

    private static JSONObject sdkInput(Context context) {
        var item = new JSONObject();
        var probe = context.getSharedPreferences("poc_state", Context.MODE_PRIVATE);
        put(item, "transport", probe.getString("transport", ""));
        put(item, "command", probe.getInt("command", -1));
        int caller = probe.getInt("caller_uid", -1);
        put(item, "callerUidAvailable", caller >= 0);
        var command = context.getSharedPreferences("sdk_command_result", Context.MODE_PRIVATE);
        put(item, "commandResult", command.getString("result", ""));
        put(item, "commandFailure", command.getString("failure_class", ""));
        var enrollment = context.getSharedPreferences("sdk_enrollment_result", Context.MODE_PRIVATE);
        put(item, "registrationResult", enrollment.getString("result", ""));
        put(item, "registrationStage", enrollment.getString("stage", ""));
        put(item, "registrationFailure", enrollment.getString("failure_class", ""));
        put(item, "httpStatus", enrollment.getInt("http_status", 0));
        put(item, "serverCode", enrollment.getInt("server_code", -1));
        var callback = context.getSharedPreferences("registration_callback_delivery",
                Context.MODE_PRIVATE);
        put(item, "callbackResult", callback.getString("result", ""));
        put(item, "callbackStage", callback.getString("stage", ""));
        put(item, "callbackFailure", callback.getString("failure_class", ""));
        return item;
    }

    private static String sha256(byte[] value) {
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (Exception unavailable) {
            return "unavailable";
        }
    }

    private static String hex(byte[] value) {
        var text = new StringBuilder(value.length * 2);
        for (byte item : value) text.append(String.format(Locale.ROOT, "%02x", item));
        return text.toString();
    }

    private static void put(JSONObject item, String key, Object value) {
        try {
            item.put(key, value == null ? JSONObject.NULL : value);
        } catch (Exception ignored) {
        }
    }
}
