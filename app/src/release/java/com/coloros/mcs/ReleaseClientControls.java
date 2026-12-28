package com.coloros.mcs;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;

/** UI-side client controls use the same partitions and cancellation rules as SDK commands. */
final class ReleaseClientControls {
    private ReleaseClientControls() {}

    static void setPaused(Context context, ReleaseDashboardState.Client client, boolean paused) throws Exception {
        requireAccepted(client);
        var state = ClientRegistrationStore.state(context, client.app(), client.mini());
        if (!state.edit().putBoolean("paused", paused).commit())
            throw new IllegalStateException("CLIENT_STATE_COMMIT");
        ServiceEventLog.record(context, paused ? "UI_CLIENT_PAUSED" : "UI_CLIENT_RESUMED");
    }

    static void setNotifications(Context context, ReleaseDashboardState.Client client, boolean enabled)
            throws Exception {
        requireAccepted(client);
        var state = ClientRegistrationStore.state(context, client.app(), client.mini());
        if (!state.edit().putInt("notification_switch", enabled ? 1 : 2).commit())
            throw new IllegalStateException("CLIENT_STATE_COMMIT");
        ServiceEventLog.record(context, enabled ? "UI_NOTIFICATIONS_ON" : "UI_NOTIFICATIONS_OFF");
    }

    static void openSettings(Context context, ReleaseDashboardState.Client client) throws Exception {
        requireAccepted(client);
        NotificationSettings.open(context, client.app(), client.mini());
        ServiceEventLog.record(context, "UI_NOTIFICATION_SETTINGS");
    }

    static void clearNotifications(Context context, ReleaseDashboardState.Client client) throws Exception {
        requireAccepted(client);
        NotificationLedger.cancel(context, client.app(), client.mini(), null);
        ServiceEventLog.record(context, "UI_NOTIFICATIONS_CLEARED");
    }

    enum ReregistrationOutcome { LAUNCHED, RECORDED_LAUNCH_FAILED }

    static ReregistrationOutcome requestReregistration(Context context,
            ReleaseDashboardState.Client client) throws Exception {
        if (client == null || !client.supported()) throw new IllegalArgumentException("CLIENT_UNSUPPORTED");
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(client.app());
        if (launch == null || launch.getComponent() == null
                || !client.app().equals(launch.getComponent().getPackageName()))
            throw new IllegalStateException("CLIENT_LAUNCHER");
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        var state = ClientRegistrationStore.state(context, client.app(), client.mini());
        // This is only a local request. Do not discard even an unaccepted partition until
        // its SDK submits a real, authenticated registration; engine owns cleanup.
        if (!state.edit().putString("client_package", client.app()).putString("mini_program", client.mini())
                .putBoolean("reregister_requested", true)
                .putLong("reregister_requested_at", System.currentTimeMillis()).commit())
            throw new IllegalStateException("CLIENT_STATE_COMMIT");
        ServiceEventLog.recordDiagnostic(context, "UI_CLIENT_REREGISTRATION_REQUESTED",
                client.app(), "REQUEST", client.accepted() ? "ACCEPTED" : "UNREGISTERED", "none");
        // Android 14+ limits killBackgroundProcesses to the caller's own package.
        // Even on older releases this is best effort, never proof of a fresh process.
        if (android.os.Build.VERSION.SDK_INT < 34) {
            var manager = context.getSystemService(ActivityManager.class);
            if (manager != null) {
                try { manager.killBackgroundProcesses(client.app()); }
                catch (RuntimeException ignored) { /* user can reopen manually */ }
            }
        }
        try {
            context.startActivity(launch);
            return ReregistrationOutcome.LAUNCHED;
        } catch (RuntimeException failure) {
            ServiceEventLog.recordDiagnostic(context, "UI_CLIENT_REREGISTRATION_LAUNCH_FAILED",
                    client.app(), "LAUNCH", "REQUEST_RECORDED", failure.getClass().getSimpleName());
            return ReregistrationOutcome.RECORDED_LAUNCH_FAILED;
        }
    }

    private static void requireAccepted(ReleaseDashboardState.Client client) {
        if (client == null || !client.accepted()) throw new IllegalArgumentException("CLIENT_NOT_ACCEPTED");
    }
}
