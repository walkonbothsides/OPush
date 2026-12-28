package com.coloros.mcs;

import android.content.Context;
import android.os.Bundle;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

final class SdkCommandDispatcher {
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(64), r -> new Thread(r, "mcs-sdk-commands"), new ThreadPoolExecutor.AbortPolicy());
    static boolean acceptsStartedServiceRegistration(int command) {
        return command == 12289;
    }
    static void enqueue(Context context, Bundle input, int caller) {
        Bundle copy = input == null ? null : new Bundle(input);
        try { WORKER.execute(() -> { try { handle(context, copy, caller); } finally { if (copy != null) copy.clear(); } }); }
        catch (java.util.concurrent.RejectedExecutionException busy) {
            if (copy != null) copy.clear();
            // The queued request was never validated. Report saturation without
            // falsely attributing any untrusted package name or exposing extras.
            ServiceEventLog.recordDiagnostic(context, "SDK_COMMAND_REJECTED", "",
                    "ENQUEUE_COMMAND", "QUEUE_FULL", "none");
        }
    }
    static void handle(Context c, Bundle input, int caller) {
        SdkRequest request = null;
        boolean authorized = false;
        String attributed = "";
        try {
            if ("release".equals(BuildConfig.BUILD_TYPE) && !c.getSharedPreferences("release_service", 0).getBoolean("enabled", true)) return;
            if (CommandPolicy.parse(input.get("type")) == 12291) {
                if (StatisticBatch.accepted(input)) ServiceEventLog.record(c, "SDK_STATISTICS_ACCEPTED");
                return;
            }
            request = new SdkRequest(input);
            request.verifyCaller(c, caller);
            if (caller >= 0) attributed = request.app;
            if (caller < 0 && !acceptsStartedServiceRegistration(request.command))
                throw new SecurityException("UNVERIFIED_STARTED_SERVICE");
            if (request.command == 12289) {
                if (caller >= 0) {
                    ClientRegistrationStore.noteVerifiedSubmission(c, request.app, request.mini);
                    ServiceEventLog.recordDiagnostic(c, "SDK_REGISTRATION_VERIFIED", request.app,
                            "BINDER", "CALLER_UID_VERIFIED", "none");
                }
                ProviderPlatform.register(c, new Bundle(request.fields), caller);
                return;
            }
            ClientRegistrationStore.authorize(c, request, caller);
            authorized = true;
            attributed = request.app;
            var state = ClientRegistrationStore.state(c, request.app, request.mini);
            var edit = state.edit();
            String content = "";
            switch (request.command) {
                case 12290 -> { ProviderPlatform.unregister(c, new Bundle(request.fields)); return; }
                case 12298 -> {
                    content = request.fields.getString("params"); ClientPushPolicy.validateTime(content);
                    edit.putString("push_time", content);
                }
                case 12299 -> edit.putBoolean("paused", true);
                case 12300 -> edit.putBoolean("paused", false);
                case 12306 -> content = state.getBoolean("paused", false) ? "1" : "0";
                case 12307 -> edit.putInt("notification_type", Integer.parseInt(request.fields.getString("params")))
                        .putString("notification_extra", request.fields.getString("extra"));
                case 12308 -> edit.remove("notification_type").remove("notification_extra");
                case 12309 -> content = NotificationPublisher.enabled(c, request.app, request.mini) ? "0" : "1";
                case 12310 -> NotificationSettings.open(c, request.app, request.mini);
                case 12311 -> NotificationLedger.cancel(c, request.app, request.mini, null);
                case 12316 -> edit.putInt("notification_switch", 1);
                case 12317 -> edit.putInt("notification_switch", 2);
                case 12318 -> content = Integer.toString(state.getInt("notification_switch", 0));
                case 12319 -> NotificationLedger.cancel(c, request.app, request.mini,
                        new org.json.JSONObject(request.fields.getString("extra")).getJSONArray("SORT_ARRAY"));
                case 12321 -> SdkPing.request(c);
                default -> throw new UnsupportedOperationException("COMMAND_UNSUPPORTED");
            }
            if (!edit.commit()) throw new IllegalStateException("STATE");
            SdkCommandCallback.deliver(c, request.fields, request.command, 0, content);
            c.getSharedPreferences("sdk_command_result", 0).edit().putInt("command", request.command)
                    .putString("result", "ACCEPTED").remove("failure_class").apply();
        } catch (Exception | LinkageError failure) {
            if (request != null && (authorized || !attributed.isEmpty() && !(failure instanceof SecurityException)))
                SdkCommandCallback.deliver(c, request.fields, 12287,
                        failure instanceof UnsupportedOperationException ? 1001 : 1002, "SDK_COMMAND_FAILED");
            ServiceEventLog.recordDiagnostic(c, "SDK_COMMAND_REJECTED", attributed,
                    authorized ? "EXECUTE_COMMAND" : "AUTHORIZE_COMMAND", "REJECTED",
                    ServiceEventLog.exceptionType(failure));
            c.getSharedPreferences("sdk_command_result", 0).edit()
                    .putInt("command", request == null ? -1 : request.command).putString("result", "REJECTED")
                    .putString("failure_class", failure.getClass().getSimpleName()).apply();
        } finally { if (request != null) request.fields.clear(); }
    }
}
