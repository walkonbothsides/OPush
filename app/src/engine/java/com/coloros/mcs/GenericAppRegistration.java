package com.coloros.mcs;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONObject;

/** Registers one SDK client and stores only its own result in its package partition. */
final class GenericAppRegistration {
    private static final java.util.concurrent.ThreadPoolExecutor WORKER = new java.util.concurrent.ThreadPoolExecutor(1, 1,
            0, java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.ArrayBlockingQueue<>(64),
            r -> new Thread(r, "sdk-enrollment"), new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
    @FunctionalInterface interface ConnectionFactory {
        HttpURLConnection open(URL url) throws Exception;
    }
    private static final ConnectionFactory DEFAULT_CONNECTIONS =
            url -> (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
    private static volatile ConnectionFactory connections = DEFAULT_CONNECTIONS;
    private GenericAppRegistration() {}

    static void setConnectionFactoryForTests(ConnectionFactory factory) {
        connections = factory == null ? DEFAULT_CONNECTIONS : factory;
    }

    // Sync persistence is intentional: state must survive a process exit before proceeding.
    @android.annotation.SuppressLint("ApplySharedPref")
    static void registerAndCallback(Context context, android.os.Bundle request) {
        registerAndCallback(context, request, -1);
    }

    @android.annotation.SuppressLint("ApplySharedPref")
    static void registerAndCallback(Context context, android.os.Bundle request, int caller) {
        WORKER.execute(() -> {
            String appPackage = "";
            boolean attributed = false;
            String result = "APP_REGISTRATION_FAILED", failure = "none", stage = "REQUEST";
            int serverCode = -1, httpStatus = 0;
            SdkRequest checked = null;
            try {
                checked = new SdkRequest(request);
                checked.verifyCaller(context, caller);
                appPackage = checked.app;
                attributed = caller >= 0;
                String credentials = checked.credentialFingerprint(), signer = checked.signer(context);
                var identityBefore = context.getPackageManager().getPackageInfo(checked.app, 0);
                if (identityBefore.applicationInfo == null) throw new SecurityException("MISSING_PACKAGE");
                int checkedUid = identityBefore.applicationInfo.uid;
                long checkedInstall = identityBefore.firstInstallTime;
                if (!attributed)
                    ServiceEventLog.recordDiagnostic(context, "SDK_REGISTRATION_CLAIM_CHECKED", appPackage,
                            "START_SERVICE", "PACKAGE_CLAIM_NOT_CALLER_UID", "none");
                var existing = ClientRegistrationStore.state(context, checked.app, checked.mini);
                boolean accepted = ClientRegistrationStore.accepted(context, checked.app, checked.mini);
                boolean reregisterRequested = existing.getBoolean("reregister_requested", false);
                boolean cloudUnregistrationConfirmed =
                        existing.getBoolean("cloud_unregistration_confirmed", false);
                if (accepted) {
                    String pinned = existing.getString("credential_fingerprint", "");
                    boolean credentialMatch = !pinned.isEmpty() && pinned.equals(credentials)
                            && signer.equals(existing.getString("signer", ""));
                    boolean legacyMatch = pinned.isEmpty()
                            && ClientRegistrationStore.registrationId(context, checked.app, checked.mini)
                                    .equals(request.getString("registerID", ""));
                    if (!pinned.isEmpty() && !credentialMatch)
                        throw new SecurityException("CREDENTIALS_CHANGED");
                    if (reregisterRequested && pinned.isEmpty() && !legacyMatch)
                        throw new SecurityException("LEGACY_AUTH_REQUIRED");
                    if (credentialMatch) {
                        attributed = true;
                        ClientRegistrationStore.noteVerifiedSubmission(context, checked.app, checked.mini);
                        ServiceEventLog.recordDiagnostic(context, "SDK_REGISTRATION_VERIFIED", checked.app,
                                caller >= 0 ? "BINDER" : "START_SERVICE", "PINNED_CREDENTIALS_VERIFIED", "none");
                    }
                    if (!reregisterRequested && (credentialMatch || legacyMatch)) {
                        if (!existing.edit().putString("credential_fingerprint", credentials)
                                .putString("signer", signer)
                                .remove("target_missing").remove("target_missing_at").commit())
                            throw new IllegalStateException("STATE");
                        // A legacy startService claim alone is not new-installation proof.
                        if (caller >= 0) ClientRegistrationStore.rememberVerifiedRegistration(context, checked,
                                checkedUid, checkedInstall);
                        ServiceEventLog.recordDiagnostic(context, "APP_REGISTRATION_REUSED",
                                attributed ? checked.app : "", "REUSE_ACCEPTED",
                                attributed ? "VERIFIED_REQUEST" : "LEGACY_PACKAGE_CLAIM", "none");
                        SdkRegistrationCallback.deliverFromService(context, new android.os.Bundle(request));
                        return;
                    }
                }
                if (!ClientRegistrationStore.key(appPackage).startsWith("client_registration_"))
                    throw new IllegalArgumentException();
                String deviceId = context.getSharedPreferences("enrollment_state", Context.MODE_PRIVATE)
                        .getString("device_id", "");
                if (deviceId.isEmpty()) throw new IllegalStateException("DEVICE_ID");
                if (accepted && reregisterRequested && !cloudUnregistrationConfirmed) {
                    stage = "UNREGISTER_REQUEST";
                    unregisterCloud(context, request);
                    if (!existing.edit().putBoolean("cloud_unregistration_confirmed", true).commit())
                        throw new IllegalStateException("STATE");
                    ServiceEventLog.record(context, "APP_UNREGISTRATION_ACCEPTED");
                    cloudUnregistrationConfirmed = true;
                    stage = "UNREGISTER_CONFIRMED";
                }
                if (reregisterRequested || cloudUnregistrationConfirmed) {
                    stage = "UNREGISTER_LOCAL";
                    clearUnregisteredClient(context, checked.app, checked.mini);
                    stage = "UNREGISTER_COMPLETE";
                }
                ServiceRegion region = ServiceRegion.current(context);
                stage = "INPUTS";
                Map<String, String> fields = PushInputs.application(context, request, System.currentTimeMillis());
                if (!deviceId.equals(fields.get("device_id"))) throw new IllegalStateException("DEVICE_ID");
                HttpURLConnection connection = null;
                byte[] body = null;
                try {
                    stage = "HTTPDNS";
                    var discovery = new PushDiscovery(context, region, connections);
                    HttpDnsRoutes.RouteTarget target;
                    try { target = discovery.shortTarget(); }
                    finally { httpStatus = discovery.status; }
                    httpStatus = 0;
                    URL endpoint = new URL(target.endpoint(), "/api/push/client/register");
                    body = AppRegistrationForm.encodeForSend(fields, request.getString("appSecret"),
                            System.currentTimeMillis());
                    stage = "REGISTER_POST";
                    connection = connections.open(endpoint);
                    PushHttp.configure(connection);
                    connection.setRequestMethod("POST"); connection.setDoOutput(true);
                    connection.setRequestProperty("Host", target.hostHeader());
                    connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                    connection.setFixedLengthStreamingMode(body.length);
                    try (java.io.OutputStream output = connection.getOutputStream()) { output.write(body); }
                    int status = connection.getResponseCode();
                    httpStatus = status; stage = "REGISTER_RESPONSE";
                    InputStream input = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
                    if (input == null) throw new IllegalStateException("RESPONSE");
                    AppRegistrationResponse parsed = AppRegistrationResponse.parse(status,
                            PushHttp.read(input));
                    serverCode = parsed.code;
                    if (!parsed.accepted) throw new IllegalStateException("SERVER_" + parsed.code);
                    // The successful cloud response validates the fresh enrollment. The
                    // installed signer must still be the one checked before the request.
                    checked.verifyCaller(context, caller);
                    if (!signer.equals(checked.signer(context))) throw new SecurityException("SIGNER_CHANGED");
                    var identityAfter = context.getPackageManager().getPackageInfo(checked.app, 0);
                    if (identityAfter.applicationInfo == null || identityAfter.applicationInfo.uid != checkedUid
                            || identityAfter.firstInstallTime != checkedInstall)
                        throw new SecurityException("INSTALL_CHANGED");
                    attributed = true;
                    stage = "COMMIT";
                    SharedPreferences state = ClientRegistrationStore.state(context, appPackage, checked.mini);
                    if (!state.edit().putString("result", "APP_REGISTRATION_ACCEPTED")
                            .putString("credential_fingerprint", credentials).putString("signer", signer)
                            .putString("mini_program", checked.mini).putBoolean("unregistered", false)
                            .remove("cloud_unregistration_confirmed").remove("reregister_requested").remove("reregister_requested_at")
                            .remove("callback_status").remove("callback_stage").remove("callback_failure_class").remove("callback_attempt_at")
                            .remove("target_missing").remove("target_missing_at")
                            .putString("client_package", appPackage).putString("registration_id", parsed.registrationId)
                            .commit()) throw new IllegalStateException("STATE");
                    result = "APP_REGISTRATION_ACCEPTED";
                    ClientRegistrationStore.noteVerifiedSubmission(context, checked.app, checked.mini);
                    ClientRegistrationStore.rememberVerifiedRegistration(context, checked, checkedUid, checkedInstall);
                    ServiceEventLog.recordDiagnostic(context, "SDK_REGISTRATION_VERIFIED", checked.app,
                            "REGISTER_RESPONSE", "CLOUD_ACCEPTED", "none");
                } finally {
                    if (connection != null) connection.disconnect();
                    if (body != null) java.util.Arrays.fill(body, (byte) 0);
                    fields.clear();
                }
                if ("APP_REGISTRATION_ACCEPTED".equals(result))
                    SdkRegistrationCallback.deliverFromService(context, new android.os.Bundle(request));
            } catch (Exception | LinkageError e) {
                Throwable cause = e;
                for (int i = 0; i < 5 && cause.getCause() != null; i++) cause = cause.getCause();
                failure = cause.getClass().getSimpleName();
                if (attributed && checked != null && !(e instanceof SecurityException))
                    SdkCommandCallback.deliver(context, request, 12287, serverCode > 0 ? serverCode : 1002, "APP_REGISTRATION_FAILED");
            } finally {
                if (checked != null) checked.fields.clear();
                request.clear();
            }
            ServiceEventLog.recordRegistration(context, result, attributed ? appPackage : "",
                    stage, failure, httpStatus, serverCode);
            if (attributed)
                context.getSharedPreferences("app_registration_" + appPackage.replace('.', '_'), Context.MODE_PRIVATE)
                        .edit().putString("result", result).putString("failure_class", failure).commit();
            context.getSharedPreferences("sdk_enrollment_result", 0).edit().putString("result", result)
                    .putString("stage", stage).putString("failure_class", failure)
                    .putInt("http_status", httpStatus).putInt("server_code", serverCode).commit();
        });
    }

    private static void unregisterCloud(Context context, android.os.Bundle request) throws Exception {
        var fields = PushInputs.application(context, request, System.currentTimeMillis());
        ServiceRegion region = ServiceRegion.current(context);
        fields.put("extra", request.getString("extra", "{}"));
        fields.put("unregister_type", "0");
        java.net.HttpURLConnection connection = null;
        byte[] body = null;
        try {
            var target = new PushDiscovery(context, region, connections).shortTarget();
            URL endpoint = new URL(target.endpoint(), "/api/push/client/unregister");
            body = AppRegistrationForm.encodeForSend(fields, request.getString("appSecret"),
                    System.currentTimeMillis());
            connection = connections.open(endpoint);
            PushHttp.configure(connection);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Host", target.hostHeader());
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            connection.setFixedLengthStreamingMode(body.length);
            try (var out = connection.getOutputStream()) { out.write(body); }
            int status = connection.getResponseCode();
            if (status != 200) throw new IllegalStateException("HTTP");
            JSONObject response = new JSONObject(PushHttp.read(connection.getInputStream()));
            JSONObject data = response.optJSONObject("data");
            if (response.optInt("code", -1) != 0 || data == null
                    || !data.optBoolean("isUnregistered", false))
                throw new IllegalStateException("UNREGISTER_NOT_CONFIRMED");
        } finally {
            if (connection != null) connection.disconnect();
            if (body != null) java.util.Arrays.fill(body, (byte) 0);
            fields.clear();
        }
    }

    private static void clearUnregisteredClient(Context context, String app, String mini) throws Exception {
        NotificationLedger.cancel(context, app, mini, null);
        ClientRegistrationStore.remove(context, app, mini);
    }

    // Sync persistence is intentional: state must survive a process exit before proceeding.
    @android.annotation.SuppressLint("ApplySharedPref")
    static void unregisterAndCallback(Context context, android.os.Bundle request) {
        WORKER.execute(() -> {
            SdkRequest r = null;
            try {
                r = new SdkRequest(request);
                ClientRegistrationStore.authorize(context, r, -1);
                var state = ClientRegistrationStore.state(context, r.app, r.mini);
                if (state.getBoolean("unregistered", false) || state.getBoolean("cloud_unregistration_confirmed", false)) {
                    clearUnregisteredClient(context, r.app, r.mini);
                    SdkCommandCallback.deliver(context, request, 12290, 0, "");
                    return;
                }
                unregisterCloud(context, request);
                if (!state.edit().putBoolean("cloud_unregistration_confirmed", true).commit())
                    throw new IllegalStateException("STATE");
                ServiceEventLog.record(context, "APP_UNREGISTRATION_ACCEPTED");
                clearUnregisteredClient(context, r.app, r.mini);
                SdkCommandCallback.deliver(context, request, 12290, 0, "");
            } catch (Exception | LinkageError failure) {
                context.getSharedPreferences("sdk_enrollment_result", 0).edit().putString("result", "UNREGISTER_FAILED")
                        .putString("failure_class", failure.getClass().getSimpleName()).commit();
                SdkCommandCallback.deliver(context, request, 12287, 1002, "UNREGISTER_NOT_CONFIRMED");
            } finally {
                if (r != null) r.fields.clear();
                request.clear();
            }
        });
    }
}
