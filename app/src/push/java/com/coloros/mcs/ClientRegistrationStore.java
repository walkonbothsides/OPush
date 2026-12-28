package com.coloros.mcs;

import android.content.Context;
import android.content.SharedPreferences;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Per-client registration state; package names are data, never a framework allowlist. */
final class ClientRegistrationStore {
    private ClientRegistrationStore() {}

    static String key(String appPackage) throws Exception {
        if (appPackage == null || !appPackage.matches("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+"))
            throw new IllegalArgumentException("TARGET");
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(appPackage.getBytes(StandardCharsets.UTF_8));
        return "client_registration_" + McsSessionMaterial.hex(digest, false).substring(0, 24);
    }

    static SharedPreferences state(Context context, String appPackage) throws Exception {
        return state(context, appPackage, "");
    }

    static String key(String app, String mini) throws Exception {
        if (mini.isEmpty()) return key(app);
        key(mini);
        return key(app) + "_" + SdkRequest.hash(mini).substring(0, 24);
    }

    static synchronized SharedPreferences state(Context context, String app, String mini) throws Exception {
        SharedPreferences state = context.getSharedPreferences(key(app, mini), 0);
        if (state.getInt("schema_version", 0) < 2) {
            var edit = state.edit().putString("client_package", app).putString("mini_program", mini);
            if (mini.isEmpty() && SdkRegistrationResearch.CLIENT.equals(app)
                    && !state.contains("registration_id") && !state.getBoolean("unregistered", false)) {
                var old = context.getSharedPreferences("app_registration_cloud", 0);
                String id = context.getSharedPreferences("app_registration_state", 0).getString("registration_id", "");
                if ("APP_REGISTRATION_ACCEPTED".equals(old.getString("result", "")) && AppRegistrationResponse.validId(id))
                    edit.putString("registration_id", id).putString("result", "APP_REGISTRATION_ACCEPTED");
            }
            if (!edit.commit() || !state.edit().putInt("schema_version", 2).commit())
                throw new IllegalStateException("MIGRATION_COMMIT");
        }
        return state;
    }

    static boolean accepted(Context context, String app, String mini) throws Exception {
        var current = state(context, app, mini);
        return "APP_REGISTRATION_ACCEPTED".equals(current.getString("result", ""))
                && !current.getBoolean("cloud_unregistration_confirmed", false);
    }

    static String registrationId(Context context, String app, String mini) throws Exception {
        String id = state(context, app, mini).getString("registration_id", "");
        if (!AppRegistrationResponse.validId(id)) throw new IllegalStateException("REGISTRATION_ID");
        return id;
    }

    // Callback state describes only Android's dispatch request, never SDK consumption.
    private static final java.util.Set<String> CALLBACK_RESULTS = java.util.Set.of(
            "CALLBACK_PENDING", "CALLBACK_DISPATCHED", "CALLBACK_DISPATCH_FAILED");
    private static final java.util.Set<String> CALLBACK_STAGES = java.util.Set.of(
            "VERIFY_CLIENT", "REVALIDATE_CLIENT", "ENCODE_CALLBACK", "RESOLVE_CALLBACK",
            "START_CALLBACK", "BACKGROUND_START_DENIED", "BIND_CALLBACK",
            "CALLBACK_BIND_REFUSED", "CALLBACK_BIND_TIMEOUT", "CALLBACK_BIND_DISCONNECTED",
            "REVALIDATE_CALLBACK", "RETRY_CALLBACK", "CALLBACK_START_UNCONFIRMED",
            "CALLBACK_START_ACCEPTED", "CALLBACK_QUEUE_FULL", "CALLBACK_STATE_WRITE");
    static synchronized boolean recordCallbackStatus(Context c, String app, String mini,
            String expectedRegistrationId, String result, String stage, String failureType) throws Exception {
        var state = state(c, app, mini);
        if (!accepted(c, app, mini) || state.getBoolean("reregister_requested", false)
                || !AppRegistrationResponse.validId(expectedRegistrationId)
                || !expectedRegistrationId.equals(state.getString("registration_id", ""))) return false;
        if (!CALLBACK_RESULTS.contains(result) || !CALLBACK_STAGES.contains(stage))
            throw new IllegalArgumentException("CALLBACK_STATUS");
        return state.edit().putString("callback_status", result)
                .putString("callback_stage", stage)
                .putString("callback_failure_class", ServiceEventLog.diagnosticType(failureType))
                .putLong("callback_attempt_at", System.currentTimeMillis()).commit();
    }

    record CallbackDiagnostic(String result, String stage, String failureType, long attemptedAt) {}
    static CallbackDiagnostic callbackDiagnostic(Context c, String app, String mini) {
        try {
            // Diagnostic reads must not create/migrate state for discovery-only apps.
            var state = c.getSharedPreferences(key(app, mini), 0);
            String value = state.getString("callback_status", "");
            String stage = state.getString("callback_stage", "");
            return new CallbackDiagnostic(CALLBACK_RESULTS.contains(value) ? value : "",
                    CALLBACK_STAGES.contains(stage) ? stage : "",
                    ServiceEventLog.diagnosticType(state.getString("callback_failure_class", "none")),
                    Math.max(0L, state.getLong("callback_attempt_at", 0L)));
        } catch (Exception unavailable) { return new CallbackDiagnostic("", "", "none", 0L); }
    }

    static String callbackStatus(Context c, String app, String mini) {
        return callbackDiagnostic(c, app, mini).result();
    }

    static long lastVerifiedRegistrationSubmissionAt(Context c, String app, String mini) {
        try { return Math.max(0L, c.getSharedPreferences(key(app, mini), 0).getLong("registration_verified_at", 0L)); }
        catch (Exception unavailable) { return 0L; }
    }

    // An attributable SDK submission is distinct from cloud acceptance or callback receipt.
    static synchronized void noteVerifiedSubmission(Context c, String app, String mini) {
        try {
            state(c,app,mini).edit().putLong("registration_verified_at", System.currentTimeMillis()).commit();
        } catch (Exception unavailable) { /* Diagnostic state must not block enrollment. */ }
    }

    // Called only after an authenticated/pinned registration reuse or cloud acceptance.
    // Save no extra credential or registration id; this proof is scoped to the already
    // accepted package partition and its current installation identity.
    static synchronized void rememberVerifiedRegistration(Context c, SdkRequest r, int expectedUid, long expectedInstall) {
        try {
            var state = state(c, r.app, r.mini);
            if (!accepted(c, r.app, r.mini) || !state.getString("signer", "").equals(r.signer(c))
                    || !state.getString("credential_fingerprint", "").equals(r.credentialFingerprint())
                    || !verifyInstalled(c, r.app, r.mini)) return;
            registrationId(c, r.app, r.mini);
            var p = c.getPackageManager().getPackageInfo(r.app, 0);
            if (p.applicationInfo == null) return;
            int uid = p.applicationInfo.uid;
            if (uid < 10000 || uid != expectedUid || p.firstInstallTime != expectedInstall
                    || expectedInstall <= 0 || uid / 100000 != android.os.Process.myUid() / 100000) return;
            state.edit().putLong("registration_verified_at", System.currentTimeMillis())
                    .putInt("registration_verified_uid", uid)
                    .putLong("registration_verified_install", p.firstInstallTime).commit();
        } catch (Exception unavailable) { /* Fail closed, never grant on missing proof. */ }
    }

    static synchronized boolean verifiedRegistrationForCurrentInstall(Context c, String app) {
        try {
            var state = state(c, app, "");
            if (!accepted(c, app) || state.getBoolean("reregister_requested", false)
                    || state.getString("signer", "").isEmpty()
                    || state.getString("credential_fingerprint", "").isEmpty()
                    || !verifyInstalled(c, app, "")) return false;
            registrationId(c, app);
            var p = c.getPackageManager().getPackageInfo(app, 0);
            if (p.applicationInfo == null) return false;
            int uid = p.applicationInfo.uid;
            long installed = p.firstInstallTime;
            return uid >= 10000 && uid / 100000 == android.os.Process.myUid() / 100000
                    && installed > 0 && state.getInt("registration_verified_uid", -1) == uid
                    && state.getLong("registration_verified_install", 0L) == installed
                    && state.getLong("registration_verified_at", 0L) >= installed;
        } catch (Exception unavailable) { return false; }
    }

    static synchronized void authorize(Context context, SdkRequest request, int caller) throws Exception {
        request.verifyCaller(context, caller);
        var state = state(context, request.app, request.mini);
        if (!accepted(context, request.app, request.mini)
                && !(request.command == 12290 && (state.getBoolean("unregistered", false)
                        || state.getBoolean("cloud_unregistration_confirmed", false))))
            throw new IllegalStateException("NOT_REGISTERED");
        String fingerprint = request.credentialFingerprint(), signer = request.signer(context);
        String pinned = state.getString("credential_fingerprint", "");
        if (pinned.isEmpty()) {
            if (caller < 0 && !registrationId(context, request.app, request.mini)
                    .equals(request.fields.getString("registerID"))) throw new SecurityException("LEGACY_AUTH_REQUIRED");
            if (!state.edit().putString("credential_fingerprint", fingerprint).putString("signer", signer).commit())
                throw new IllegalStateException("STATE");
        } else if (!pinned.equals(fingerprint) || !signer.equals(state.getString("signer", "")))
            throw new SecurityException("IDENTITY_CHANGED");
    }

    static synchronized void remove(Context context, String app, String mini) throws Exception {
        java.io.File dir = new java.io.File(context.getApplicationInfo().dataDir, "shared_prefs");
        java.util.Set<String> names = new java.util.HashSet<>();
        names.add(key(app, mini));
        java.io.File[] files = dir.listFiles((d, n) -> n.startsWith(keyPrefix(app)) && n.endsWith(".xml"));
        if (mini.isEmpty() && files != null) for (var file : files) names.add(file.getName().replaceFirst("\\.xml$", ""));
        for (String name : names) {
            var state = context.getSharedPreferences(name, 0);
            String credentials = state.getString("credential_fingerprint", ""), signer = state.getString("signer", "");
            if (!state.edit().clear().putBoolean("unregistered", true).putInt("schema_version", 2)
                    .putString("credential_fingerprint", credentials).putString("signer", signer)
                    .putString("client_package", app).commit()) throw new IllegalStateException("STATE");
        }
    }

    /** False means the registered package is no longer visible; signer changes still fail hard. */
    static boolean verifyInstalled(Context context, String app, String mini) throws Exception {
        String pinned = state(context, app, mini).getString("signer", "");
        try {
            context.getPackageManager().getApplicationInfo(app, 0);
        } catch (android.content.pm.PackageManager.NameNotFoundException missing) {
            return false;
        }
        if (pinned.isEmpty()) return true;
        android.os.Bundle b = new android.os.Bundle(); b.putInt("type", 12306); b.putString("appPackage", app);
        String installed;
        try {
            installed = new SdkRequest(b).signer(context);
        } catch (android.content.pm.PackageManager.NameNotFoundException missing) {
            return false;
        }
        if (!pinned.equals(installed)) throw new SecurityException("SIGNER_CHANGED");
        return true;
    }

    static synchronized void markTargetMissing(Context context, String app, String mini) throws Exception {
        var state = state(context, app, mini);
        if (state.getBoolean("target_missing", false)) return;
        if (!state.edit().putBoolean("target_missing", true)
                .putLong("target_missing_at", System.currentTimeMillis()).commit())
            throw new IllegalStateException("STATE");
    }

    static synchronized void clearTargetMissing(Context context, String app, String mini) throws Exception {
        var state = state(context, app, mini);
        if (!state.getBoolean("target_missing", false) && !state.contains("target_missing_at")) return;
        if (!state.edit().remove("target_missing").remove("target_missing_at").commit())
            throw new IllegalStateException("STATE");
    }

    private static String keyPrefix(String app) {
        try { return key(app); } catch (Exception e) { throw new IllegalArgumentException(); }
    }

    static boolean accepted(Context context, String appPackage) throws Exception {
        return accepted(context, appPackage, "");
    }

    static String registrationId(Context context, String appPackage) throws Exception {
        return registrationId(context, appPackage, "");
    }
}
