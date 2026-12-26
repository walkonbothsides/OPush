package com.coloros.mcs;

import android.content.Context;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.util.Arrays;
import java.util.Map;

final class DeviceEnrollment {
    static boolean accepted(Context context) {
        var state = context.getSharedPreferences("enrollment_state", 0);
        String id = state.getString("device_id", "");
        if (id.isEmpty() || id.length() > 4096) return false;
        if (state.getBoolean("device_enrollment_accepted", false)) {
            ServiceRegion.backfill(context);
            return true;
        }
        for (String report : new String[]{"cloud_research_httpdns_diagnostic", "cloud_research_httpdns_diagnostic_v2"})
            if ("DEVICE_ENROLLMENT_ACCEPTED".equals(context.getSharedPreferences(report, 0).getString("result", ""))) {
                ServiceRegion.backfill(context);
                return true;
            }
        return false;
    }

    // Sync persistence is intentional: state must survive a process exit before proceeding.
    @android.annotation.SuppressLint("ApplySharedPref")
    static String enroll(Context context, String reportName) {
        var report = context.getSharedPreferences(reportName, 0);
        String result = "DEVICE_ENROLLMENT_FAILED", stage = "NATIVE", failure = "none", reason = "";
        int status = 0, serverCode = Integer.MIN_VALUE;
        boolean[] sent = {false};
        HttpURLConnection connection = null;
        byte[] body = null;
        Map<String, String> fields = null;
        try {
            if (android.os.Process.myUid() < 10000 || (context.getApplicationInfo().flags & 1) != 0)
                throw new IllegalStateException("ORDINARY_APP_REQUIRED");
            if (accepted(context)) { result = "DEVICE_ENROLLMENT_ACCEPTED"; return result; }
            NativeCipher.load(context);
            ServiceRegion region = ServiceRegion.current(context);
            fields = PushInputs.device(context, NativeCipher.providerKey(), NativeCipher.providerSecret(), System.currentTimeMillis());
            stage = "HTTPDNS";
            var discovery = new PushDiscovery(context, region);
            HttpDnsRoutes.RouteTarget target;
            try { target = discovery.shortTarget(); }
            finally { status = discovery.status; }
            stage = "DEVICE_POST";
            status = 0;
            body = DeviceEnrollmentForm.encode(fields);
            connection = PushHttp.postForm(
                    target.endpoint(),
                    target.hostHeader(),
                    target.fallbackIp(),
                    body,
                    url -> (HttpURLConnection) url.openConnection(Proxy.NO_PROXY),
                    () -> sent[0] = true);
            status = connection.getResponseCode();
            stage = "DEVICE_RESPONSE";
            var input = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            if (input == null) throw new java.io.IOException("RESPONSE");
            var response = DeviceEnrollmentResponse.parse(status, PushHttp.read(input));
            serverCode = response.code;
            if (!response.accepted) {
                result = "DEVICE_RESPONSE_NOT_ACCEPTED";
                reason = status >= 200 && status < 300 && serverCode == 0 ? "DEVICE_ID_MISSING" : result;
            }
            else {
                var state = context.getSharedPreferences("enrollment_state", 0);
                if (state.getBoolean(ServiceRegion.RESET_QUEUE_ON_ENROLLMENT, false)) {
                    CnNotificationReceipt.resetQueue(context, -1);
                    CnSessionService.clearMessageFailure(context);
                }
                if (!state.edit().putString("device_id", response.deviceId)
                        .putString("service_region", region.code)
                        .putBoolean("device_enrollment_accepted", true)
                        .remove(ServiceRegion.RESET_QUEUE_ON_ENROLLMENT).commit())
                    throw new IllegalStateException("ENROLLMENT_STATE");
                result = "DEVICE_ENROLLMENT_ACCEPTED";
            }
        } catch (Exception | LinkageError error) {
            var detail = SetupFailure.fromException(stage, error);
            failure = detail.type();
            reason = detail.reason();
        }
        finally {
            if (connection != null) connection.disconnect();
            if (body != null) Arrays.fill(body, (byte) 0);
            if (fields != null) fields.clear();
            if (!"DEVICE_ENROLLMENT_ACCEPTED".equals(result))
                ServiceEventLog.recordRegistration(context, result, "", stage, failure, status, serverCode);
            report.edit().putString("result", result).putString("stage", stage).putString("failure_class", failure)
                    .putString("failure_reason", reason)
                    .putInt("http_status", status).putInt("server_code", serverCode)
                    .putBoolean("post_body_write_started", sent[0]).putBoolean("original_dex_loaded", false).commit();
        }
        return result;
    }
}
