package com.coloros.mcs;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

final class SdkRegistrationCallback {
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(1, 1, 0,
            TimeUnit.SECONDS, new ArrayBlockingQueue<>(32),
            task -> new Thread(task, "callback-service-delivery"), new ThreadPoolExecutor.AbortPolicy());
    // Keys are in memory only; never log or persist them. Distinct accepted registrations
    // remain distinct even when the package and mini-program are identical.
    private record Attempt(String app, String mini, String registration) {}
    private static final Set<Attempt> PENDING = ConcurrentHashMap.newKeySet();

    static void deliverFromService(Context context, Bundle input) {
        SdkRequest request = null;
        Attempt attempt = null;
        try {
            request = new SdkRequest(input);
            String registration = ClientRegistrationStore.registrationId(context, request.app, request.mini);
            verify(context, request, registration);
            attempt = new Attempt(request.app, request.mini, registration);
            if (!PENDING.add(attempt)) {
                request.fields.clear();
                input.clear();
                return;
            }
            Attempt accepted = attempt;
            SdkRequest validated = request;
            // The pending status is advisory; failure to persist it must not prevent delivery.
            try {
                ClientRegistrationStore.recordCallbackStatus(context, accepted.app(), accepted.mini(),
                        accepted.registration(), "CALLBACK_PENDING", "VERIFY_CLIENT", "none");
            } catch (Exception ignored) { }
            try {
                WORKER.execute(() -> deliver(context, input, accepted, validated));
            } catch (RejectedExecutionException full) {
                try {
                    finish(context, accepted, "CALLBACK_DISPATCH_FAILED", "CALLBACK_QUEUE_FULL",
                            ServiceEventLog.exceptionType(full));
                } finally {
                    PENDING.remove(accepted);
                    validated.fields.clear();
                    input.clear();
                }
            }
        } catch (Exception | LinkageError failure) {
            // An unverified/superseded identity may not overwrite another client's accepted state.
            ServiceEventLog.recordDiagnostic(context, "CALLBACK_DISPATCH_FAILED", "",
                    "VERIFY_CLIENT", "CALLBACK_DISPATCH_FAILED", ServiceEventLog.exceptionType(failure));
            if (request != null) request.fields.clear();
            input.clear();
        }
    }

    private static void verify(Context context, SdkRequest request, String registration) throws Exception {
        request.verifyCaller(context, -1); // upstream authenticated caller; confirm installed profile again
        if (!ClientRegistrationStore.accepted(context, request.app, request.mini)
                || !registration.equals(ClientRegistrationStore.registrationId(context, request.app, request.mini)))
            throw new SecurityException("CALLBACK_SUPERSEDED");
        var state = ClientRegistrationStore.state(context, request.app, request.mini);
        if (state.getBoolean("reregister_requested", false))
            throw new SecurityException("CALLBACK_SUPERSEDED");
        String pinned = state.getString("credential_fingerprint", "");
        String signer = state.getString("signer", "");
        if (pinned.isEmpty() || signer.isEmpty() || !pinned.equals(request.credentialFingerprint())
                || !signer.equals(request.signer(context)))
            throw new SecurityException("CALLBACK_IDENTITY_CHANGED");
    }

    private static void deliver(Context context, Bundle input, Attempt attempt, SdkRequest request) {
        Intent encoded = null;
        String result = "CALLBACK_DISPATCH_FAILED", failure = "none";
        AtomicReference<String> stage = new AtomicReference<>("VERIFY_CLIENT");
        try {
            verify(context, request, attempt.registration());
            ProviderPlatform.onRegistered(context, attempt.app());
            stage.set("ENCODE_CALLBACK");
            encoded = RegistrationCallbackFrame.encode(context, input, attempt.registration(),
                    SdkCallbackCrypto::encrypt, SdkCallbackCrypto.usesAes(context, attempt.app()));
            RegistrationCallbackDelivery.start(context, encoded, stage::set, () -> {
                try { verify(context, request, attempt.registration()); }
                catch (Exception e) { throw new SecurityException("CALLBACK_IDENTITY_CHANGED", e); }
            });
            result = "CALLBACK_DISPATCHED";
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            failure = ServiceEventLog.exceptionType(interrupted);
        } catch (Exception | LinkageError error) {
            failure = ServiceEventLog.exceptionType(error);
        } finally {
            if (encoded != null) encoded.replaceExtras((Bundle) null);
            request.fields.clear();
            input.clear();
            try { finish(context, attempt, result, stage.get(), failure); }
            finally { PENDING.remove(attempt); }
        }
    }

    // Store only result/stage/error class, never raw credentials, IDs or rendered Intent.
    // Accepted start is not proof that the target SDK consumed the callback.
    @android.annotation.SuppressLint("ApplySharedPref")
    private static void finish(Context context, Attempt attempt, String result, String stage, String failure) {
        boolean persisted = false;
        try {
            persisted = ClientRegistrationStore.recordCallbackStatus(context, attempt.app(), attempt.mini(),
                    attempt.registration(), result, stage, failure);
        } catch (Exception ignored) { }
        if (!persisted) {
            // A rejected stale write must not replace the latest global diagnostic with an
            // old registration's outcome. A current-ID disk-write failure is only advisory.
            try {
                if (!ClientRegistrationStore.accepted(context, attempt.app(), attempt.mini())
                        || !attempt.registration().equals(ClientRegistrationStore.registrationId(
                                context, attempt.app(), attempt.mini()))) return;
            } catch (Exception unavailable) { return; }
        }
        ServiceEventLog.recordDiagnostic(context, result, attempt.app(), stage, result, failure);
        context.getSharedPreferences("registration_callback_delivery", 0).edit().clear()
                .putString("result", result).putString("stage", stage).putString("failure_class", failure)
                .putBoolean("component_start_accepted", "CALLBACK_DISPATCHED".equals(result))
                .putBoolean("sdk_acceptance_verified", false).putBoolean("cloud_registration_repeated", false)
                .putBoolean("test_message_sent", false).putBoolean("started_sender_authenticated", false).commit();
    }
}
