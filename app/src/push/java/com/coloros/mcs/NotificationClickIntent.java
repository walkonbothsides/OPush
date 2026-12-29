package com.coloros.mcs;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import java.net.ProtocolException;
import java.util.Arrays;
import java.util.function.Supplier;
import org.json.JSONObject;

/** MCS click types 0/1/2/4/5, using direct immutable Activity PendingIntents. */
final class NotificationClickIntent {
    static PendingIntent create(Context c, McsNotificationMessage message, String tag) throws ProtocolException {
        return create(c, message, tag, 2);
    }
    static PendingIntent create(Context c, McsNotificationMessage message, String tag, int id) throws ProtocolException {
        return create(c, message, tag, id, null);
    }
    static PendingIntent create(Context c, McsNotificationMessage message, String tag, int id,
            NotificationClickContext click) throws ProtocolException {
        return create(c, message, tag, id, click, false);
    }

    static PendingIntent create(Context c, McsNotificationMessage message, String tag, int id,
            NotificationClickContext click, boolean relay) throws ProtocolException {
        try {
            Intent open = resolve(c, message, click, NativeCipher::nativeAesKey);
            if (open == null) return null;
            // Extras do not distinguish PendingIntents. Pin the resolved component before adding a unique category.
            String identity = "com.coloros.mcs.notification." + SdkRequest.hash(message.targetPackage() + "\u0000"
                    + message.miniPackage() + "\u0000" + (tag == null ? "research" : tag)
                    + "\u0000" + open.toUri(Intent.URI_INTENT_SCHEME));
            open.addCategory(identity);
            String app = message.targetPackage();
            boolean thaw = NotificationThaw.enabled(c) && app.equals(open.getComponent().getPackageName());
            if (relay || thaw) {
                Intent carrier = new Intent(c, NotificationClickRelayActivity.class)
                        .setIdentifier(identity)
                        .putExtra(NotificationClickRelayActivity.EXTRA_TARGET, open.getComponent().flattenToShortString())
                        .putExtra(NotificationClickRelayActivity.EXTRA_TARGET_INTENT, open);
                if (thaw) {
                    carrier.putExtra(NotificationClickRelayActivity.EXTRA_UID, c.getPackageManager().getPackageUid(app, 0))
                            .putExtra(NotificationClickRelayActivity.EXTRA_SIGNER, SdkRequest.signer(c, app))
                            .putExtra(NotificationClickRelayActivity.EXTRA_MINI, message.miniPackage());
                }
                return PendingIntent.getActivity(c, id, carrier,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            }
            return PendingIntent.getActivity(c, id, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        } catch (ProtocolException failure) {
            if (!"NOTIFICATION_LAUNCHER_MISSING".equals(failure.getMessage())) throw failure;
            ServiceEventLog.recordDiagnostic(c, "NOTIFICATION_CLICK_UNAVAILABLE", message.targetPackage(),
                    "RESOLVE_CLICK", failure.getMessage(), "ProtocolException");
        } catch (Exception failure) {
            ServiceEventLog.recordDiagnostic(c, "NOTIFICATION_CLICK_UNAVAILABLE", message.targetPackage(),
                    "CREATE_CLICK", "NOTIFICATION_CLICK_PENDING", ServiceEventLog.exceptionType(failure));
        }
        return null;
    }

    static Intent resolve(Context c, McsNotificationMessage m) throws ProtocolException {
        return resolve(c, m, null, NativeCipher::nativeAesKey);
    }

    static Intent resolve(Context c, McsNotificationMessage m, NotificationClickContext click,
            Supplier<byte[]> keySupplier) throws ProtocolException {
        if (m.clickActionType == 3) return null;
        String app = m.targetPackage();
        try {
            if (m.clickActionActivity.length() > 8192 || m.clickActionUrl.length() > 8192
                    || m.actionParameters.length() > 16384) throw new IllegalArgumentException();
            JSONObject params = null;
            if (m.clickActionType != 0 || !m.actionParameters.isEmpty()) {
                params = new JSONObject(m.actionParameters.isEmpty() ? "{}" : m.actionParameters);
                if (params.length() > 128) throw new IllegalArgumentException();
            }
            Intent open;
            switch (m.clickActionType) {
                case 0 -> open = launcher(c, app);
                case 1 -> {
                    if (m.clickActionActivity.isEmpty()) throw new IllegalArgumentException();
                    open = new Intent(m.clickActionActivity).setPackage(app);
                }
                case 4 -> {
                    if (m.clickActionActivity.isEmpty()) throw new IllegalArgumentException();
                    String activity = m.clickActionActivity;
                    if (activity.startsWith(".")) activity = app + activity;
                    open = new Intent().setComponent(new ComponentName(app, activity)).setPackage(app);
                }
                case 2 -> {
                    Uri uri = Uri.parse(m.clickActionUrl);
                    if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                            || uri.getHost() == null) throw new IllegalArgumentException();
                    Uri.Builder url = uri.buildUpon();
                    if (params == null) throw new IllegalArgumentException();
                    for (var keys = params.keys(); keys.hasNext();) {
                        String key = keys.next(); url.appendQueryParameter(key, params.get(key).toString());
                    }
                    open = new Intent(Intent.ACTION_VIEW, url.build()).addCategory(Intent.CATEGORY_BROWSABLE);
                }
                case 5 -> {
                    if (m.clickActionUrl.startsWith("intent:") || m.clickActionUrl.startsWith("android-app:"))
                        open = Intent.parseUri(m.clickActionUrl, Intent.URI_INTENT_SCHEME | Intent.URI_ANDROID_APP_SCHEME);
                    else open = new Intent(Intent.ACTION_VIEW, Uri.parse(m.clickActionUrl));
                    if ((open.getPackage() != null && !app.equals(open.getPackage()))
                            || (open.getComponent() != null && !app.equals(open.getComponent().getPackageName())))
                        throw new SecurityException();
                    open.setSelector(null);
                    open.setPackage(app);
                    open.setFlags(0); // URI-supplied launch/grant flags are not trusted.
                    String scheme = open.getScheme();
                    if (scheme != null && java.util.Set.of("file", "content", "javascript", "data")
                            .contains(scheme.toLowerCase(java.util.Locale.ROOT))) throw new SecurityException();
                    if (open.getData() == null && open.getComponent() == null && open.getAction() == null)
                        throw new IllegalArgumentException();
                }
                default -> throw new IllegalArgumentException();
            }
            if (m.clickActionType != 2 && params != null) for (var keys = params.keys(); keys.hasNext();) {
                    String key = keys.next(); open.putExtra(key, params.get(key).toString());
            }
            if (m.clickActionType == 0) addSdkMessageExtras(c, open, m, click, keySupplier);
            open.setClipData(null);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Intent checked = pin(c, open, m.clickActionType == 2 ? null : app);
            if (checked != null) return checked;
        } catch (Exception invalid) { /* Unavailable/malformed clicks keep the notification usable via the launcher. */ }
        Intent fallback = pin(c, launcher(c, app), app);
        if (fallback == null) throw new ProtocolException("NOTIFICATION_LAUNCHER_MISSING");
        ServiceEventLog.record(c, "NOTIFICATION_CLICK_LAUNCHER_FALLBACK");
        if (m.clickActionType == 0) addSdkMessageExtras(c, fallback, m, click, keySupplier);
        return fallback;
    }

    private static void addSdkMessageExtras(Context context, Intent intent, McsNotificationMessage message,
            NotificationClickContext click, Supplier<byte[]> keySupplier) {
        NotificationClickContext ids = click == null ? new NotificationClickContext(0, "") : click;
        int userId = android.os.Process.myUid() / 100000;
        intent.putExtra("message", 8196)
                .putExtra("messageID", ids.sequence)
                .putExtra("appPackage", message.targetPackage())
                .putExtra("uniqueID", ids.messageId)
                .putExtra("userActionType", 0)
                .putExtra("notifyID", message.notifyId)
                .putExtra("userId", userId)
                .putExtra("button_form_scene", "click");
        if (!message.miniPackage().isEmpty()) intent.putExtra("miniProgramPkg", message.miniPackage());
        try {
            JSONObject jump = new JSONObject()
                    .put("actionType", message.clickActionType)
                    .put("actionParams", message.actionParameters)
                    .put("actionUrl", message.clickActionUrl)
                    .put("actionActivity", message.clickActionActivity)
                    .put("packageName", message.targetPackage())
                    .put("channelType", 1)
                    .put("secondaryActionType", message.secondaryActionType)
                    .put("secondaryActionParams", message.secondaryActionParameters)
                    .put("secondaryActionUrl", message.secondaryActionUrl)
                    .put("secondaryActionActivity", message.secondaryActionActivity)
                    .put("userId", userId);
            String channel = !message.serviceChannelId.isEmpty() ? message.serviceChannelId
                    : !message.classifyChannelId.isEmpty() ? message.classifyChannelId : message.channelId;
            if (!channel.isEmpty()) jump.put("channelId", channel);
            byte[] key = keySupplier.get();
            try {
                intent.putExtra("messageJumpContent", NotificationJumpCrypto.encrypt(jump.toString(), key));
            } finally {
                if (key != null) Arrays.fill(key, (byte) 0);
            }
        } catch (Exception | LinkageError failure) {
            ServiceEventLog.record(context, "NOTIFICATION_CLICK_JUMP_ENCODE_FAILED");
        }
    }

    private static boolean componentEnabled(Context context, android.content.pm.ActivityInfo info) {
        ComponentName component = new ComponentName(info.packageName, info.name);
        return switch (context.getPackageManager().getComponentEnabledSetting(component)) {
            case PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> info.enabled;
            case PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true;
            default -> false;
        };
    }

    private static Intent launcher(Context c, String app) throws ProtocolException {
        Intent open = c.getPackageManager().getLaunchIntentForPackage(app);
        if (NotificationThaw.enabled(c) && NotificationThaw.disabled(c, app)
                && (open == null || pin(c, open, app) == null)) {
            open = null;
            Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app);
            for (var result : c.getPackageManager().queryIntentActivities(query, PackageManager.MATCH_DISABLED_COMPONENTS)) {
                var info = result.activityInfo;
                if (info != null && info.exported && app.equals(info.packageName) && componentEnabled(c, info)) {
                    open = query.setClassName(app, info.name);
                    break;
                }
            }
        }
        if (open == null) throw new ProtocolException("NOTIFICATION_LAUNCHER_MISSING");
        if (SdkRegistrationResearch.CLIENT.equals(app)) {
            try {
                SdkRegistrationResearch.configureLauncher(open, SdkRegistrationResearch.clientVersion(
                        c.getPackageManager().getPackageInfo(app, 0)));
            } catch (PackageManager.NameNotFoundException | IllegalStateException invalid) {
                throw new ProtocolException("NOTIFICATION_CLIENT_VERSION");
            }
        }
        return open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private static Intent pin(Context c, Intent intent, String owner) {
        android.content.pm.ActivityInfo a;
        boolean thaw = owner != null && NotificationThaw.enabled(c) && NotificationThaw.disabled(c, owner);
        int flags = thaw ? PackageManager.MATCH_DISABLED_COMPONENTS : 0;
        if (intent.getComponent() != null) {
            try { a = c.getPackageManager().getActivityInfo(intent.getComponent(), flags); }
            catch (PackageManager.NameNotFoundException missing) { return null; }
        } else {
            var resolved = c.getPackageManager().resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY | flags);
            if (resolved == null || resolved.activityInfo == null) return null;
            a = resolved.activityInfo;
        }
        if ((owner != null && !owner.equals(a.packageName)) || !(thaw ? componentEnabled(c, a) : a.enabled)
                || (!a.applicationInfo.enabled && !thaw)
                || (!a.exported && a.applicationInfo.uid != android.os.Process.myUid())
                || (a.permission != null && !a.permission.isEmpty()
                    && c.checkSelfPermission(a.permission) != PackageManager.PERMISSION_GRANTED)) return null;
        return intent.setComponent(new ComponentName(a.packageName, a.name));
    }
}
