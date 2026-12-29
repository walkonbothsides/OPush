package com.coloros.mcs;

import android.content.Context;
import android.content.Intent;

/** Enables the existing endpoint and resumes only this installation's configured CN session. */
public final class ReleaseServiceController {
    static final String STATE = "release_service";
    private ReleaseServiceController() {}

    public static void start(Context context) {
        RootNotificationDelegation.resumePendingRevocation(context);
        NotificationPublisher.renameOwnedPushChannels(context);
        var state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE);
        if (!state.getBoolean("enabled", true)) return;
        RootNotificationDelegation.reconcile(context, false);
        boolean configured = CnSessionService.ready(context) && hasRuntime(context);
        boolean compatibilityStarted = startForegroundService(context,
                new Intent(context, CompatibilityService.class));
        Intent session = configured
                ? new Intent(context, CnSessionService.class).setAction(CnSessionService.START)
                : null;
        boolean sessionStarted = startForegroundService(context, session);
        String status = sessionStarted ? "SESSION_START_REQUESTED"
                : compatibilityStarted ? "SETUP_REQUIRED" : "OPEN_APP_REQUIRED";
        state.edit().putString("status", status).apply();
        if (sessionStarted) {
            ServiceEventLog.record(context, "SERVICE_SESSION_START_REQUESTED");
        } else if (compatibilityStarted) {
            ServiceEventLog.record(context, "SERVICE_SETUP_REQUIRED");
        } else {
            state.edit().putString("status", "OPEN_APP_REQUIRED").apply();
            ServiceEventLog.record(context, "SERVICE_OPEN_APP_REQUIRED");
        }
    }

    // Sync persistence is intentional: state must survive a process exit before proceeding.
    @android.annotation.SuppressLint("ApplySharedPref")
    static void restart(Context context) {
        var state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE);
        if (!state.getBoolean("enabled", true)) return;
        context.stopService(new Intent(context, CnSessionService.class));
        context.getSharedPreferences(CnSessionService.STATE, Context.MODE_PRIVATE).edit()
                .putBoolean("wanted", true).putString("phase", "RESTART_REQUESTED").commit();
        ServiceEventLog.record(context, "UI_SERVICE_RESTARTED");
        start(context);
    }

    @android.annotation.SuppressLint("ApplySharedPref")
    static boolean resetMessageQueue(Context context) {
        var session = context.getSharedPreferences(CnSessionService.STATE, Context.MODE_PRIVATE);
        int applied;
        if (session.getBoolean("message_blocked", false)) {
            applied = context.getSharedPreferences(CnNotificationReceipt.STATE, Context.MODE_PRIVATE)
                    .getInt("cursor", -1);
            int sequence = session.getInt("message_failure_sequence", -1);
            String reason = session.getString("message_failure_reason", "");
            if ("MESSAGE_PENDING_GAP".equals(reason)) {
                if (!reason.equals(session.getString("message_blocked_reason", ""))
                        || applied != session.getInt("message_blocked_cursor", -2)
                        || applied != session.getInt("message_failure_cursor", -2)
                        || !CnNotificationReceipt.allowMissingAfterReset(context, applied, sequence)) return false;
            } else if (!CnNotificationReceipt.requestSkip(context, sequence,
                    session.getString("message_failure_fingerprint", ""), reason)) return false;
        } else {
            applied = CnNotificationReceipt.resetQueue(context, -1);
        }
        CnSessionService.clearMessageFailure(context);
        ServiceEventLog.recordQueueReset(context, applied);
        restart(context);
        return true;
    }

    private static boolean startForegroundService(Context context, Intent intent) {
        if (intent == null) return false;
        try {
            context.startForegroundService(intent);
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    static boolean hasRuntime(Context context) {
        return VendorRuntime.installed(context);
    }

    // Sync persistence is intentional: state must survive a process exit before proceeding.
    @android.annotation.SuppressLint("ApplySharedPref")
    static void stop(Context context) {
        ServiceEventLog.record(context, "SERVICE_DISABLED");
        context.getSharedPreferences(STATE, Context.MODE_PRIVATE).edit()
                .putBoolean("enabled", false).putString("status", "DISABLED").commit();
        context.getSharedPreferences(CnSessionService.STATE, Context.MODE_PRIVATE).edit()
                .putBoolean("wanted", false).commit();
        context.stopService(new Intent(context, CnSessionService.class));
        context.stopService(new Intent(context, CompatibilityService.class));
    }
}
