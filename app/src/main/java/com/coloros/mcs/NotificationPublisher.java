package com.coloros.mcs;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import java.net.ProtocolException;
import java.util.function.BiFunction;

/** Uses platform notification delegation first, then the provider-owned notification channel. */
public final class NotificationPublisher {
    public static final String PUSH_CATEGORY = "OPPO Push";
    public static final String PUSH_CHANNEL_GROUP_ID = "oplus_push";
    public static final String PUSH_CHANNEL_GROUP_NAME = "OPush";
    public static final String PUSH_CHANNEL_NAME = "普通通知";
    static final String PUSH_CHANNEL_PREFIX = "cn_downlink_research";
    static final String DIAGNOSTIC_STATE = "notification_publish_diagnostic";
    private NotificationPublisher() {}

    static final class Disabled extends ProtocolException {
        final String route;
        final boolean channel;

        Disabled(String route, boolean channel) {
            super(channel ? "NOTIFICATION_CHANNEL_DISABLED" : "NOTIFICATIONS_DISABLED");
            this.route = route;
            this.channel = channel;
        }
    }

    public static String defaultPushChannel(String app) {
        return SdkRegistrationResearch.CLIENT.equals(app) ? PUSH_CHANNEL_PREFIX
                : PUSH_CHANNEL_PREFIX + "_" + app.replace('.', '_');
    }

    static String localPushChannel(String app, String requested) throws ProtocolException {
        if (requested.isEmpty()) return defaultPushChannel(app);
        try { return defaultPushChannel(app) + "_channel_" + SdkRequest.hash(requested); }
        catch (Exception invalid) { throw new ProtocolException("NOTIFICATION_CHANNEL"); }
    }

    static boolean ownsPushChannel(String app, String channelId) {
        String base = defaultPushChannel(app);
        return channelId.equals(base) || channelId.startsWith(base + "_");
    }

    static void ensurePushChannelGroup(NotificationManager manager) {
        manager.createNotificationChannelGroup(new NotificationChannelGroup(PUSH_CHANNEL_GROUP_ID, PUSH_CHANNEL_GROUP_NAME));
    }

    static void renameOwnedPushChannels(Context c) {
        var manager = c.getSystemService(NotificationManager.class);
        var existingGroup = manager.getNotificationChannelGroup(PUSH_CHANNEL_GROUP_ID);
        boolean groupReady = existingGroup != null;
        // Android updates the display name in place for the same group ID.
        if (existingGroup != null && !PUSH_CHANNEL_GROUP_NAME.contentEquals(existingGroup.getName()))
            ensurePushChannelGroup(manager);
        for (var channel : manager.getNotificationChannels()) {
            String name = PushNotificationClassification.managedName(channel.getId());
            if (name == null) continue;
            boolean ungrouped = channel.getGroup() == null;
            if (ungrouped && !groupReady) {
                ensurePushChannelGroup(manager);
                groupReady = true;
            }
            if (!name.contentEquals(channel.getName()) || ungrouped) {
                channel.setName(name);
                if (ungrouped) channel.setGroup(PUSH_CHANNEL_GROUP_ID);
                manager.createNotificationChannel(channel);
            }
        }
    }

    record Result(String ownerPackage, String mode) {}

    static boolean enabled(Context context, String app, String mini) throws Exception {
        if (ClientRegistrationStore.state(context, app, mini).getInt("notification_switch", 0) == 2) return false;
        Context target = context.createPackageContext(app, 0);
        var info = context.getPackageManager().getApplicationInfo(app, 0);
        if (Build.VERSION.SDK_INT >= 33 && context.getPackageManager()
                .checkPermission(android.Manifest.permission.POST_NOTIFICATIONS, app) != PackageManager.PERMISSION_GRANTED) return false;
        var manager = target.getSystemService(NotificationManager.class);
        // areNotificationsEnabled() enforces the caller UID even on a delegated Context.
        try {
            var channels = manager.getNotificationChannels();
            if (!channels.isEmpty() && channels.stream().allMatch(c -> c.getImportance() == NotificationManager.IMPORTANCE_NONE)) return false;
        } catch (SecurityException unavailable) { /* The ordinary fallback uses the provider's channels. */ }
        var own = context.getSystemService(NotificationManager.class);
        return (Build.VERSION.SDK_INT >= 29 && own.canNotifyAsPackage(app)) || own.areNotificationsEnabled();
    }

    static void cancel(Context context, String owner, String mode, String tag, int id) {
        var nm = context.getSystemService(NotificationManager.class);
        if (owner.equals(context.getPackageName()) && "local".equals(mode)) nm.cancel(tag, id);
        else if (Build.VERSION.SDK_INT >= 30 && "system_delegate".equals(mode) && nm.canNotifyAsPackage(owner))
            nm.cancelAsPackage(owner, tag, id);
        else
            throw new SecurityException("NOTIFICATION_CANCEL_UNAVAILABLE");
    }

    static Result post(Context context, String targetPackage, String channelId, CharSequence channelName,
            String tag, int id, BiFunction<Context, String, Notification> build) throws ProtocolException {
        return post(context, targetPackage, channelId, channelName, tag, id, build, null);
    }

    /** Non-null localChannelId selects exact target routing and an isolated provider fallback channel. */
    static Result post(Context context, String targetPackage, String channelId, CharSequence channelName,
            String tag, int id, BiFunction<Context, String, Notification> build, String localChannelId) throws ProtocolException {
        return post(context, targetPackage, channelId, channelName, tag, id, build, localChannelId, null);
    }

    /** A local slot can move to a real delegate after cancelling its exact provider copy. */
    static Result post(Context context, String targetPackage, String channelId, CharSequence channelName,
            String tag, int id, BiFunction<Context, String, Notification> build, String localChannelId, Result previous) throws ProtocolException {
        recordDiagnostic(context, "START", false, previous, false, false, "pending", (Throwable) null);
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        Context targetContext;
        try { targetContext = context.createPackageContext(targetPackage, 0); }
        catch (PackageManager.NameNotFoundException e) {
            recordDiagnostic(context, "TARGET_CONTEXT", false, previous, false, false, "error", e);
            throw new ProtocolException("NOTIFICATION_TARGET_MISSING");
        }
        if (Build.VERSION.SDK_INT >= 29 && !targetPackage.equals(context.getPackageName())) {
            if (Build.VERSION.SDK_INT >= 33 && context.getPackageManager().checkPermission(
                    android.Manifest.permission.POST_NOTIFICATIONS, targetPackage) != PackageManager.PERMISSION_GRANTED)
                throw disabled(context, previous, "TARGET", false);
            String stage = "DELEGATE_QUERY";
            boolean delegateQuery = false, targetChannelExists = false, notifyStarted = false;
            try {
                delegateQuery = (previous == null || "system_delegate".equals(previous.mode()) || "local".equals(previous.mode()))
                        && manager.canNotifyAsPackage(targetPackage);
                if (delegateQuery) {
                    stage = "DELEGATE_CHANNEL";
                    var targetManager = targetContext.getSystemService(NotificationManager.class);
                    NotificationChannel channel = delegatedChannel(targetManager, channelId, localChannelId != null);
                    if (channel == null && localChannelId != null && !localChannelId.equals(channelId))
                        channel = targetManager.getNotificationChannel(localChannelId);
                    targetChannelExists = channel != null;
                    if (channel != null) {
                        stage = "DELEGATE_BUILD";
                        requireEnabled(context, previous, channel, "DELEGATE");
                        var notification = build.apply(targetContext, channel.getId());
                        if (previous != null && "local".equals(previous.mode())) {
                            stage = "LOCAL_MOVE";
                            var priorChannel = manager.getNotificationChannel(localChannelId == null ? channelId : localChannelId);
                            if (priorChannel != null) requireEnabled(context, previous, priorChannel, "LOCAL");
                            manager.cancel(tag, id);
                        }
                        stage = "DELEGATE_NOTIFY";
                        notifyStarted = true;
                        manager.notifyAsPackage(targetPackage, tag, id, notification);
                        recordDiagnostic(context, stage, delegateQuery, previous, targetChannelExists, notifyStarted, "delegate", (Throwable) null);
                        return new Result(targetPackage, "system_delegate");
                    }
                }
            } catch (SecurityException unavailable) {
                recordDiagnostic(context, stage, delegateQuery, previous, targetChannelExists, notifyStarted, "delegate_rejected", unavailable);
                // Delegation can be revoked between the query and the publish.
            } catch (RuntimeException failure) {
                recordDiagnostic(context, stage, delegateQuery, previous, targetChannelExists, notifyStarted, "error", failure);
                throw failure;
            }
        }
        if (previous != null && !"local".equals(previous.mode()))
            throw new ProtocolException("NOTIFICATION_SLOT_PUBLISHER_UNAVAILABLE");
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(
                android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            throw new ProtocolException("NOTIFICATION_PERMISSION_REQUIRED");
        if (!manager.areNotificationsEnabled()) throw disabled(context, previous, "LOCAL", false);
        String localId = localChannelId == null ? channelId : localChannelId;
        NotificationChannel local = manager.getNotificationChannel(localId);
        if (local == null) {
            var legacy = localChannelId == null ? null : manager.getNotificationChannel(defaultPushChannel(targetPackage));
            int importance = legacy != null && legacy.getImportance() == NotificationManager.IMPORTANCE_NONE
                    ? NotificationManager.IMPORTANCE_NONE : NotificationManager.IMPORTANCE_DEFAULT;
            local = new NotificationChannel(localId, channelName, importance);
        }
        else local.setName(channelName); // Rename in place; keep importance, sound and user-locked settings.
        if (ownsPushChannel(targetPackage, localId) && local.getGroup() == null) {
            ensurePushChannelGroup(manager);
            local.setGroup(PUSH_CHANNEL_GROUP_ID);
        }
        manager.createNotificationChannel(local);
        requireEnabled(context, previous, manager.getNotificationChannel(localId), "LOCAL");
        manager.notify(tag, id, build.apply(context, localId));
        recordDiagnostic(context, "LOCAL_NOTIFY", false, previous, false, false, "local", (Throwable) null);
        return new Result(context.getPackageName(), "local");
    }

    private static void recordDiagnostic(Context context, String stage, boolean delegateQuery, Result previous,
            boolean targetChannelExists, boolean notifyStarted, String result, Throwable failure) {
        recordDiagnostic(context, stage, delegateQuery, previous, targetChannelExists, notifyStarted, result,
                failure == null ? "none" : failure.getClass().getSimpleName());
    }

    private static void recordDiagnostic(Context context, String stage, boolean delegateQuery, Result previous,
            boolean targetChannelExists, boolean notifyStarted, String result, String exceptionClass) {
        try {
            String previousMode = previous == null ? "none"
                    : java.util.Set.of("local", "system_delegate").contains(previous.mode())
                    ? previous.mode() : "other";
            context.getSharedPreferences(DIAGNOSTIC_STATE, Context.MODE_PRIVATE).edit()
                    .putLong("updated_at", System.currentTimeMillis())
                    .putString("stage", stage)
                    .putBoolean("delegate_query", delegateQuery)
                    .putString("previous_mode", previousMode)
                    .putBoolean("target_channel_exists", targetChannelExists)
                    .putBoolean("notify_started", notifyStarted)
                    .putString("notify_result", result)
                    .putString("exception_class", exceptionClass)
                    .apply();
            if (!"none".equals(exceptionClass))
                ServiceEventLog.recordDiagnostic(context, "NOTIFICATION_PUBLISH_DIAGNOSTIC", "", stage,
                        result.toUpperCase(java.util.Locale.ROOT), exceptionClass);
        } catch (RuntimeException ignored) {
            // Diagnostics must never change notification delivery.
        }
    }

    private static NotificationChannel delegatedChannel(NotificationManager manager, String preferredId, boolean exact) {
        NotificationChannel channel = manager.getNotificationChannel(preferredId);
        if (channel != null || exact) return channel;
        channel = manager.getNotificationChannel("miscellaneous");
        if (channel != null) return channel;
        // Do not arbitrarily select a category when an app has several channels.
        var channels = manager.getNotificationChannels();
        NotificationChannel only = null;
        for (NotificationChannel candidate : channels) {
            if (Build.VERSION.SDK_INT >= 30 && candidate.getConversationId() != null) continue;
            if (only != null) return null;
            only = candidate;
        }
        return only;
    }

    private static Disabled disabled(Context context, Result previous, String route, boolean channel) {
        recordDiagnostic(context, route, "DELEGATE".equals(route), previous,
                channel && !"LOCAL".equals(route), false, channel ? "channel_disabled" : "app_disabled", "none");
        return new Disabled(route, channel);
    }

    private static void requireEnabled(Context context, Result previous, NotificationChannel channel,
            String route) throws ProtocolException {
        if (channel == null) throw new ProtocolException("NOTIFICATION_SLOT_PUBLISHER_UNAVAILABLE");
        if (channel.getImportance() == NotificationManager.IMPORTANCE_NONE)
            throw disabled(context, previous, route, true);
    }

    static String merge(String previous, String current) {
        if ("none".equals(current)) return previous;
        return "none".equals(previous) || previous.equals(current) ? current : "mixed";
    }
}
