package com.coloros.mcs;

import android.app.NotificationManager;
import android.content.Context;
import android.os.Build;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.HashMap;
import java.util.concurrent.CompletableFuture;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Optional setup: delegate at registration, each managed channel only on its first notification. */
public final class RootNotificationDelegation {
    static String signer(Context context, String target) throws Exception {
        return NotificationDelegateCommand.signer(context.getPackageManager().getPackageInfo(
                target, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES));
    }

    static final String STATE = "root_notification_delegation";
    private static final java.util.concurrent.ScheduledExecutorService WORKER = Executors.newSingleThreadScheduledExecutor();
    private static final long[] RETRY_DELAYS = {30_000, 120_000, 600_000};
    private static final java.util.Map<String, CompletableFuture<Void>> PENDING = new HashMap<>();
    private RootNotificationDelegation() {}

    static boolean enabled(Context context) {
        return context.getSharedPreferences(STATE, 0).getBoolean("enabled", false);
    }

    static void setEnabled(Context context, boolean enabled) {
        setEnabled(context, enabled, RootNotificationDelegation::runRoot);
    }

    @android.annotation.SuppressLint("ApplySharedPref")
    static CompletableFuture<Void> setEnabled(Context context, boolean enabled, Runner runner) {
        context.getSharedPreferences(STATE, 0).edit().putBoolean("enabled", enabled)
                .putBoolean("revoke_pending", !enabled)
                .putString("last_status", enabled ? "PENDING" : "REVOKING").commit();
        Context app = context.getApplicationContext();
        // Cleanup follows any in-flight grant before a later enable can configure again.
        return CompletableFuture.runAsync(() -> {
            if (enabled) reconcile(app, true, runner);
            else revokeAll(app, runner);
        }, WORKER);
    }

    static void resumePendingRevocation(Context context) {
        if (!enabled(context) && context.getSharedPreferences(STATE, 0).getBoolean("revoke_pending", false))
            WORKER.execute(() -> revokeAll(context.getApplicationContext(), RootNotificationDelegation::runRoot));
    }

    public static void onRegistered(Context context, String target) {
        queue(context.getApplicationContext(), target, false);
    }

    static void onChannelNeeded(Context context, String target, String channel, PushNotificationClassification kind) {
        if (channel == null || !channel.startsWith(NotificationPublisher.PUSH_CHANNEL_PREFIX)
                || !channel.matches("[A-Za-z0-9_.:-]{1,160}")) return;
        if (!enabled(context) || verifiedChannelReady(context, target, channel, kind)) return;
        // Receipt handling runs off the UI thread. Finish this opt-in setup before choosing the publisher.
        try { queue(context.getApplicationContext(), target, false, kind, channel).get(35, TimeUnit.SECONDS); }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            ServiceEventLog.recordDiagnostic(context, "DELEGATE_WAIT_FAILED", target, "WAIT_HELPER",
                    "INTERRUPTED", ServiceEventLog.exceptionType(interrupted));
        }
        catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException unavailable) {
            ServiceEventLog.recordDiagnostic(context, "DELEGATE_WAIT_FAILED", target, "WAIT_HELPER",
                    unavailable instanceof java.util.concurrent.TimeoutException ? "TIMEOUT" : "ERROR",
                    ServiceEventLog.exceptionType(unavailable));
        }
    }

    private static String channelKey(String base, String target, String channel, PushNotificationClassification kind)
            throws Exception {
        return base + ".channel." + (kind.channelId(target).equals(channel)
                ? kind.name() : SdkRequest.hash(channel));
    }

    /** Bypass the shared Root queue only when both the pinned identity and actual platform state agree. */
    static boolean verifiedChannelReady(Context context, String target, String channel,
            PushNotificationClassification kind) {
        if (kind == null || !enabled(context)) return false;
        try {
            if (!eligible(context, target)) return false;
            if (!ClientRegistrationStore.verifyInstalled(context, target, "")) return false;
            verifiedProviderUid(context);
            String base = ClientRegistrationStore.key(target);
            var state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE);
            if (!"CONFIGURED".equals(state.getString(channelKey(base, target, channel, kind) + ".status", "")))
                return false;
            int uid = context.getPackageManager().getApplicationInfo(target, 0).uid;
            String identity = uid + ":" + signer(context, target);
            if (!identity.equals(state.getString(base + ".identity", ""))) return false;
            if (state.getBoolean(base + ".identity_require_verified_install", false)
                    && !ClientRegistrationStore.verifiedRegistrationForCurrentInstall(context, target)) return false;
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (!manager.canNotifyAsPackage(target)) return false;
            var targetManager = context.createPackageContext(target, 0).getSystemService(NotificationManager.class);
            var actual = targetManager.getNotificationChannel(channel);
            return actual != null && actual.getImportance() != NotificationManager.IMPORTANCE_NONE
                    && actual.getGroup() != null && kind.channelName.contentEquals(actual.getName());
        } catch (Exception | LinkageError unavailable) {
            return false;
        }
    }

    static void reconcile(Context context, boolean retry) {
        reconcile(context, retry, RootNotificationDelegation::runRoot);
    }

    private static void reconcile(Context context, boolean retry, Runner runner) {
        if (!enabled(context)) return;
        for (String target : registeredPackages(context)) {
            if (retry) try {
                var edit = context.getSharedPreferences(STATE, 0).edit();
                String prefix = ClientRegistrationStore.key(target) + ".channel.";
                // Includes custom channel hashes as well as enum channels.
                for (String name : context.getSharedPreferences(STATE, 0).getAll().keySet())
                    if (name.startsWith(prefix)) {
                        if (name.endsWith(".status")) edit.putString(name, "PENDING");
                        else if (name.endsWith(".attempt_count") || name.endsWith(".next_retry_at")) edit.remove(name);
                    }
                edit.apply();
            } catch (Exception ignored) { }
            if (!retry) try {
                String key = ClientRegistrationStore.key(target);
                var state = context.getSharedPreferences(STATE, 0);
                long due = state.getLong(key + ".next_retry_at", 0);
                if (due > System.currentTimeMillis()) {
                    WORKER.schedule(() -> queue(context.getApplicationContext(), target, false, null, null, runner),
                            due - System.currentTimeMillis(), TimeUnit.MILLISECONDS);
                }
            } catch (Exception ignored) { }
            queue(context.getApplicationContext(), target, retry, null, null, runner);
        }
    }

    static Set<String> registeredPackages(Context context) {
        Set<String> targets = knownPackages(context);
        targets.removeIf(target -> {
            try { return !eligible(context, target); }
            catch (Exception ignored) { return true; }
        });
        return targets;
    }

    private static Set<String> knownPackages(Context context) {
        Set<String> targets = new HashSet<>();
        File directory = new File(context.getApplicationInfo().dataDir, "shared_prefs");
        File[] files = directory.listFiles((dir, name) -> name.startsWith("client_registration_") && name.endsWith(".xml"));
        if (files != null) for (File file : files) {
            try {
                String name = file.getName().substring(0, file.getName().length() - 4);
                String target = context.getSharedPreferences(name, 0).getString("client_package", "");
                if (name.equals(ClientRegistrationStore.key(target))) targets.add(target);
            } catch (Exception ignored) { }
        }
        targets.add(SdkRegistrationResearch.CLIENT);
        for (var entry : context.getSharedPreferences(STATE, 0).getAll().entrySet()) {
            if (!entry.getKey().endsWith(".target") || !(entry.getValue() instanceof String target)) continue;
            try {
                if (entry.getKey().equals(ClientRegistrationStore.key(target) + ".target")) targets.add(target);
            } catch (Exception ignored) { }
        }
        return targets;
    }

    @android.annotation.SuppressLint("ApplySharedPref")
    static void revokeAll(Context context, Runner runner) {
        var state = context.getSharedPreferences(STATE, 0);
        if (enabled(context) || !state.getBoolean("revoke_pending", false)) return;
        boolean failed = false;
        for (String target : knownPackages(context)) {
            if (enabled(context)) return;
            try {
                String key = ClientRegistrationStore.key(target);
                String pinned = state.getString(key + ".identity", "");
                if (pinned.isEmpty()) continue;
                NotificationDelegationResult diagnostic;
                String stage = "VERIFY_PROVIDER_UID";
                try {
                    int providerUid = verifiedProviderUid(context);
                    stage = "VERIFY_TARGET_UID";
                    int uid = context.getPackageManager().getApplicationInfo(target, 0).uid;
                    stage = "VERIFY_TARGET_SIGNER";
                    String signer = signer(context, target);
                    stage = "REVOKE_DELEGATE";
                    diagnostic = !pinned.equals(uid + ":" + signer)
                            ? NotificationDelegationResult.of(identityMismatch(pinned, uid, signer), "VERIFY_IDENTITY")
                            : NotificationDelegationResult.parse(runner.run(revocationCommand(
                                    context.getApplicationInfo().sourceDir, target, uid, providerUid, signer)));
                } catch (Exception | LinkageError failure) {
                    diagnostic = NotificationDelegationResult.failure(stage, failure);
                }
                String result = diagnostic.status();
                boolean cleared = Set.of("REVOKED", "NOT_DELEGATED", "OTHER_DELEGATE").contains(result);
                saveDiagnostic(context, key, key + ".revoke", diagnostic, target);
                var edit = state.edit().putString(key + ".revoke_status", result);
                if (cleared) for (String name : state.getAll().keySet()) {
                    if (name.equals(key + ".status") || name.startsWith(key + ".channel.") && name.endsWith(".status"))
                        edit.remove(name);
                }
                if (!edit.commit()) failed = true;
                failed |= !cleared;
            } catch (Exception | LinkageError failure) {
                failed = true;
                ServiceEventLog.recordDiagnostic(context, "DELEGATE_REVOKE_FAILED", target,
                        "REVOKE_DELEGATE", "ERROR", ServiceEventLog.exceptionType(failure));
            }
        }
        if (enabled(context)) return;
        // A failed cleanup must remain durable so the next startup can retry it.
        if (!state.edit().putBoolean("revoke_pending", failed)
                .putString("last_status", failed ? "REVOKE_FAILED" : "DISABLED").commit())
            throw new IllegalStateException("REVOKE_STATE_COMMIT");
        ServiceEventLog.record(context, failed ? "DELEGATE_REVOKE_FAILED" : "DELEGATE_REVOKED");
    }

    /** Classifies a rejected pin without logging UID, signer, or any credential. Signer changes
     * take precedence over UID changes; malformed saved/current identity is never trusted. */
    private static String identityMismatch(String pinned, int uid, String verifiedSigner) {
        if (pinned == null || verifiedSigner == null || uid < 10000
                || !verifiedSigner.matches("[0-9a-f]{64}(,[0-9a-f]{64})*"))
            return "IDENTITY_CHANGED";
        int split = pinned.indexOf(':');
        if (split <= 0) return "IDENTITY_CHANGED";
        String priorSigner = pinned.substring(split + 1);
        if (!priorSigner.matches("[0-9a-f]{64}(,[0-9a-f]{64})*")) return "IDENTITY_CHANGED";
        int priorUid;
        try { priorUid = Integer.parseInt(pinned.substring(0, split)); }
        catch (NumberFormatException malformed) { return "IDENTITY_CHANGED"; }
        if (priorUid < 10000 || !Integer.toString(priorUid).equals(pinned.substring(0, split)))
            return "IDENTITY_CHANGED";
        if (!priorSigner.equals(verifiedSigner)) return "SIGNER_CHANGED";
        if (priorUid != uid) return "UID_MISMATCH";
        return "IDENTITY_CHANGED";
    }

    private static boolean verifiedCurrentInstall(Context context, String target, int uid, String signer) {
        try {
            return enabled(context)
                    && ClientRegistrationStore.verifiedRegistrationForCurrentInstall(context, target)
                    && context.getPackageManager().getApplicationInfo(target, 0).uid == uid
                    && signer.equals(signer(context, target))
                    && ClientRegistrationStore.verifiedRegistrationForCurrentInstall(context, target);
        } catch (Exception | LinkageError unavailable) { return false; }
    }

    private static int verifiedProviderUid(Context context) throws android.content.pm.PackageManager.NameNotFoundException {
        int uid = context.getApplicationInfo().uid;
        if (!BuildConfig.APPLICATION_ID.equals(context.getPackageName()) || uid < 10000
                || context.getPackageManager().getApplicationInfo(BuildConfig.APPLICATION_ID, 0).uid != uid)
            throw new SecurityException();
        return uid;
    }

    static boolean eligible(Context context, String target) throws Exception {
        if (Build.VERSION.SDK_INT < 29 || target.equals(context.getPackageName())
                || !ClientRegistrationStore.accepted(context, target)) return false;
        ClientRegistrationStore.registrationId(context, target);
        int uid = context.getPackageManager().getApplicationInfo(target, 0).uid;
        return uid >= 10000 && uid / 100000 == context.getApplicationInfo().uid / 100000;
    }

    private static void queue(Context context, String target, boolean retry) {
        queue(context, target, retry, null, null);
    }

    private static CompletableFuture<Void> queue(Context context, String target, boolean retry, PushNotificationClassification kind) {
        return queue(context, target, retry, kind, kind == null ? null : kind.channelId(target));
    }

    private static CompletableFuture<Void> queue(Context context, String target, boolean retry,
            PushNotificationClassification kind, String channel) {
        return queue(context, target, retry, kind, channel, RootNotificationDelegation::runRoot);
    }

    private static CompletableFuture<Void> queue(Context context, String target, boolean retry,
            PushNotificationClassification kind, String channel, Runner runner) {
        if (!enabled(context)) return CompletableFuture.completedFuture(null);
        String pending = target + (kind == null ? "" : ":" + channel);
        CompletableFuture<Void> ready;
        synchronized (PENDING) {
            var existing = PENDING.get(pending);
            if (existing != null) return existing;
            ready = new CompletableFuture<>();
            PENDING.put(pending, ready);
        }
        WORKER.execute(() -> {
            try { configure(context, target, retry, runner, kind, channel); }
            finally {
                ready.complete(null);
                synchronized (PENDING) { PENDING.remove(pending); }
            }
        });
        return ready;
    }

    interface Runner { String run(String command) throws Exception; }

    @android.annotation.TargetApi(29)
    @android.annotation.SuppressLint("UseRequiresApi")
    static void configure(Context context, String target, boolean retry, Runner runner) {
        configure(context, target, retry, runner, null);
    }

    @android.annotation.TargetApi(29)
    @android.annotation.SuppressLint("UseRequiresApi")
    static void configure(Context context, String target, boolean retry, Runner runner, PushNotificationClassification kind) {
        configure(context, target, retry, runner, kind, kind == null ? null : kind.channelId(target));
    }

    // Signer identity must be durable before attempting a privileged delegate change.
    @android.annotation.TargetApi(29)
    @android.annotation.SuppressLint({"UseRequiresApi", "ApplySharedPref"})
    static void configure(Context context, String target, boolean retry, Runner runner,
            PushNotificationClassification kind, String channel) {
        if (!enabled(context)) return;
        String key;
        try { key = ClientRegistrationStore.key(target); }
        catch (Exception invalid) { return; }
        String base = key;
        String stage = "ELIGIBILITY";
        try {
            if (!eligible(context, target)) return;
            stage = "VERIFY_PROVIDER_UID";
            int providerUid = verifiedProviderUid(context);
            var state = context.getSharedPreferences(STATE, 0);
            stage = "VERIFY_TARGET_UID";
            int uid = context.getPackageManager().getApplicationInfo(target, 0).uid;
            stage = "VERIFY_TARGET_SIGNER";
            try {
                if (!ClientRegistrationStore.verifyInstalled(context, target, "")) return;
            } catch (SecurityException changedSigner) {
                record(context, base, key, NotificationDelegationResult.of("SIGNER_CHANGED", stage), target);
                return;
            }
            String signer = signer(context, target);
            stage = "PIN_IDENTITY";
            String identity = uid + ":" + signer;
            String pinned = state.getString(key + ".identity", "");
            boolean repin = false;
            boolean proofRequired = state.getBoolean(key + ".identity_require_verified_install", false);
            if (!pinned.isEmpty() && !pinned.equals(identity)) {
                String mismatch = identityMismatch(pinned, uid, signer);
                // A stale accepted flag is not authorization to change the pinned delegate.
                // Only a fresh authenticated registration for this exact install may recover
                // the already-enabled same-signer UID change. Never recover signer changes.
                if (!"UID_MISMATCH".equals(mismatch)
                        || !verifiedCurrentInstall(context, target, uid, signer)) {
                    record(context, base, key, NotificationDelegationResult.of(mismatch, stage), target);
                    return;
                }
                repin = true;
                proofRequired = true;
            }
            if (proofRequired && !verifiedCurrentInstall(context, target, uid, signer)) {
                record(context, base, key, NotificationDelegationResult.of("IDENTITY_CHANGED", stage), target);
                return;
            }
            if (!enabled(context)) return;
            var pinEdit = state.edit().putString(key + ".identity", identity).putString(key + ".target", target);
            if (repin) {
                pinEdit.putBoolean(key + ".identity_require_verified_install", true);
                // Clear only this target's old grant/channel cache and scheduled retry records.
                // No previous-install ready state is carried across the identity boundary.
                for (String name : state.getAll().keySet())
                    if (name.startsWith(base + ".channel.") || name.startsWith(base + ".revoke.")
                            || Set.of(base + ".status", base + ".stage", base + ".error_type",
                                    base + ".updated_at", base + ".exit_code", base + ".attempt_count",
                                    base + ".last_attempt_at", base + ".next_retry_at",
                                    base + ".environment", base + ".latest_key", base + ".latest_status",
                                    base + ".revoke_status").contains(name))
                        pinEdit.remove(name);
            } else if (proofRequired && "IDENTITY_CHANGED".equals(state.getString(base + ".status", ""))
                    && "PIN_IDENTITY".equals(state.getString(base + ".stage", ""))) {
                // A previously missing installation proof may be freshly authenticated later.
                pinEdit.putString(base + ".status", "PENDING");
            }
            if (!pinEdit.commit()) {
                record(context, base, key, NotificationDelegationResult.of("STATE_WRITE_FAILED", stage), target);
                return;
            }
            if (kind != null) key = channelKey(key, target, channel, kind);
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            boolean refreshChannel = false;
            stage = "QUERY_DELEGATE";
            if (manager.canNotifyAsPackage(target)) {
                if (kind == null && !retry) {
                    // Cosmetic migration: use the existing, verified helper only when Android
                    // actually exposes an old managed group. No new delegate grant or channel ID.
                    try {
                        var targetManager = context.createPackageContext(target, 0).getSystemService(NotificationManager.class);
                        var group = targetManager.getNotificationChannelGroup(NotificationPublisher.PUSH_CHANNEL_GROUP_ID);
                        refreshChannel = group != null && "OPlus Push".contentEquals(group.getName());
                    } catch (Exception | LinkageError unavailable) { /* Normal configuration will rename it when needed. */ }
                    if (!refreshChannel) {
                        if (!"CONFIGURED".equals(state.getString(key + ".status", ""))
                                || state.getString(base + ".latest_key", "").endsWith(".revoke"))
                            record(context, base, key, NotificationDelegationResult.of("CONFIGURED", stage), target);
                        return;
                    }
                }
                if (kind != null) {
                    stage = "QUERY_CHANNEL";
                    var targetManager = context.createPackageContext(target, 0).getSystemService(NotificationManager.class);
                    var targetChannel = targetManager.getNotificationChannel(channel);
                    if (targetChannel != null) {
                        refreshChannel = !kind.channelName.contentEquals(targetChannel.getName()) || targetChannel.getGroup() == null;
                        if (!refreshChannel) {
                            String result = targetChannel.getImportance() == NotificationManager.IMPORTANCE_NONE
                                    ? "TARGET_DISABLED" : "CONFIGURED";
                            if (!result.equals(state.getString(key + ".status", "")))
                                record(context, base, key, NotificationDelegationResult.of(result, stage), target);
                            return;
                        }
                    }
                }
            }
            if (!retry && !(refreshChannel && "CONFIGURED".equals(state.getString(key + ".status", "")))
                    && !retryAllowed(state, key, environment(context), System.currentTimeMillis())) return;
            // A known grant failure also gates lazy channel setup, avoiding one Root prompt per channel.
            if (!retry && kind != null && state.contains(base + ".status")
                    && !"CONFIGURED".equals(state.getString(base + ".status", ""))
                    && !retryAllowed(state, base, environment(context), System.currentTimeMillis())) return;
            stage = "BUILD_COMMAND";
            String command = command(context.getApplicationInfo().sourceDir, target, uid,
                    providerUid, signer, kind, channel);
            if (!enabled(context)) return;
            int attempts = retry || !environment(context).equals(state.getString(key + ".environment", ""))
                    ? 0 : state.getInt(key + ".attempt_count", 0);
            if (!state.edit().putInt(key + ".attempt_count", attempts + 1)
                    .putLong(key + ".last_attempt_at", System.currentTimeMillis())
                    .putString(key + ".environment", environment(context)).commit()) {
                record(context, base, key, NotificationDelegationResult.of("STATE_WRITE_FAILED", "PIN_IDENTITY"), target);
                return;
            }
            record(context, base, key, NotificationDelegationResult.of("CONFIGURING", "START_SU"), target);
            stage = "WAIT_HELPER";
            if (proofRequired && !verifiedCurrentInstall(context, target, uid, signer)) {
                record(context, base, key, NotificationDelegationResult.of("IDENTITY_CHANGED", "PIN_IDENTITY"), target);
                return;
            }
            NotificationDelegationResult result = NotificationDelegationResult.parse(runner.run(command));
            if ("CONFIGURED".equals(result.status())) {
                stage = "VERIFY_PROVIDER_GRANT";
                if (!manager.canNotifyAsPackage(target))
                    result = new NotificationDelegationResult("VERIFY_FAILED", stage, "none", result.exitCode());
            }
            if (kind != null && "CONFIGURED".equals(result.status())
                    && !"CONFIGURED".equals(state.getString(base + ".status", "")))
                record(context, base, base, NotificationDelegationResult.of("CONFIGURED", "VERIFY_DELEGATE"), target);
            record(context, base, key, result, target);
            scheduleRetry(context, key, target, runner, kind, channel, result);
        } catch (Exception | LinkageError failure) {
            record(context, base, key, NotificationDelegationResult.failure(stage, failure), target);
        }
    }

    private static String environment(Context context) {
        long updated = 0;
        try { updated = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime; }
        catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
        return BuildConfig.VERSION_CODE + ":" + Build.VERSION.SDK_INT + ":" + updated;
    }

    static boolean retryAllowed(android.content.SharedPreferences state, String key, String environment, long now) {
        if (!state.contains(key + ".status")) return true;
        String previousEnvironment = state.getString(key + ".environment", "");
        // Legacy failures had no build marker. Give them one fresh, fully diagnosed attempt.
        if (previousEnvironment.isEmpty() || !environment.equals(previousEnvironment)) return true;
        String status = state.getString(key + ".status", "ERROR");
        if ("ERROR".equals(status) && "VERIFY_IDENTITY".equals(state.getString(key + ".stage", ""))
                && "NameNotFoundException".equals(state.getString(key + ".error_type", ""))) return true;
        if ("PENDING".equals(status)) return true;
        // Called only after checking the real delegate/channel: a stale success must not prevent repair.
        if ("CONFIGURED".equals(status))
            return now - state.getLong(key + ".last_attempt_at", 0) >= 35_000;
        // A process may have died while the helper was running; retry only after its timeout.
        if ("CONFIGURING".equals(status))
            return state.getInt(key + ".attempt_count", 0) <= RETRY_DELAYS.length
                    && now - state.getLong(key + ".last_attempt_at", now) >= 35_000;
        return NotificationDelegationResult.of(status, "UNKNOWN").transientFailure()
                && state.getInt(key + ".attempt_count", 0) <= RETRY_DELAYS.length
                && now >= state.getLong(key + ".next_retry_at", Long.MAX_VALUE);
    }

    private static void scheduleRetry(Context context, String key, String target, Runner runner,
            PushNotificationClassification kind, String channel, NotificationDelegationResult result) {
        var state = context.getSharedPreferences(STATE, 0);
        int attempt = state.getInt(key + ".attempt_count", 1);
        if (!enabled(context) || !result.transientFailure() || attempt < 1 || attempt > RETRY_DELAYS.length) return;
        long delay = RETRY_DELAYS[attempt - 1];
        long due = System.currentTimeMillis() + delay;
        state.edit().putLong(key + ".next_retry_at", due).apply();
        ServiceEventLog.recordDiagnostic(context, "DELEGATE_RETRY_SCHEDULED", target,
                result.stage(), result.status(), result.errorType());
        WORKER.schedule(() -> {
            if (state.getLong(key + ".next_retry_at", 0) == due)
                configure(context, target, false, runner, kind, channel);
        }, delay, TimeUnit.MILLISECONDS);
    }

    static String command(String apk, String target, int targetUid, int providerUid, String signer) throws Exception {
        return command(apk, target, targetUid, providerUid, signer, null);
    }
    static String command(String apk, String target, int targetUid, int providerUid, String signer,
            PushNotificationClassification kind) throws Exception {
        return command(apk, target, targetUid, providerUid, signer, kind,
                kind == null ? null : kind.channelId(target));
    }

    static String command(String apk, String target, int targetUid, int providerUid, String signer,
            PushNotificationClassification kind, String channel) throws Exception {
        return command(apk, target, targetUid, providerUid, signer, kind, channel, false);
    }

    static String revocationCommand(String apk, String target, int targetUid, int providerUid, String signer) throws Exception {
        return command(apk, target, targetUid, providerUid, signer, null, null, true);
    }

    private static String command(String apk, String target, int targetUid, int providerUid, String signer,
            PushNotificationClassification kind, String channel, boolean revoke) throws Exception {
        ClientRegistrationStore.key(target);
        if (targetUid < 10000 || providerUid < 10000 || targetUid / 100000 != providerUid / 100000
                || !signer.matches("[0-9a-f]{64}(,[0-9a-f]{64})*")
                || kind != null && (channel == null || !channel.startsWith(NotificationPublisher.PUSH_CHANNEL_PREFIX)
                || !channel.matches("[A-Za-z0-9_.:-]{1,160}"))) throw new IllegalArgumentException();
        String run = "CLASSPATH=" + quote(apk) + " /system/bin/app_process /system/bin "
                + NotificationDelegateCommand.class.getName() + " " + quote(target) + " "
                + targetUid + " " + providerUid + " " + quote(signer)
                + (revoke ? " " + quote("REVOKE") : kind == null ? "" : " " + quote(channel) + " " + quote(kind.name()));
        return uidCommand(targetUid, run);
    }

    private static String quote(String text) { return "'" + text.replace("'", "'\\''") + "'"; }

    /** Probe only id, then exec the helper once. Never retry a privileged operation using another syntax. */
    static String uidCommand(int uid, String run) {
        if (uid < 10000) throw new IllegalArgumentException();
        var script = new StringBuilder("opush_root_uid=$(/system/bin/id -u 2>/dev/null)\n")
                .append("if [ \"$?\" != 0 ] || [ \"$opush_root_uid\" != 0 ]; then\n")
                .append("printf '%s\\n' ").append(quote(NotificationDelegationResult.of(
                        "SYSTEM_DENIED", "START_SU").encode())).append("\nexit 0\nfi\n");
        var probes = uidForms(uid, "/system/bin/id -u");
        var commands = uidForms(uid, run);
        for (int i = 0; i < probes.size(); i++)
            script.append("opush_probe=$(").append(probes.get(i)).append(" 2>/dev/null)\n")
                    .append("if [ \"$?\" = 0 ] && [ \"$opush_probe\" = ").append(uid)
                    .append(" ]; then\nexec ").append(commands.get(i)).append("\nexit $?\nfi\n");
        return script.append("printf '%s\\n' ").append(quote(NotificationDelegationResult.of(
                "SU_FORMAT_UNSUPPORTED", "CHECK_UID").encode())).append("\n").toString();
    }

    private static java.util.List<String> uidForms(int uid, String run) {
        String quoted = quote(run);
        return java.util.List.of(
                "su " + uid + " /system/bin/sh -c " + quoted,
                "su -c " + quoted + " " + uid,
                "su " + uid + " -c " + quoted,
                "su -s /system/bin/sh -c " + quoted + " " + uid,
                "su -u " + uid + " /system/bin/sh -c " + quoted);
    }

    private static String runRoot(String command) {
        Process process;
        // A root shell on stdin also supports legacy su implementations without a -c option.
        try { process = new ProcessBuilder("su").redirectErrorStream(true).start(); }
        catch (java.io.IOException failure) {
            return new NotificationDelegationResult("SU_START_FAILED", "START_SU",
                    ServiceEventLog.exceptionType(failure), null).encode();
        }
        return readProcess(process, 30, TimeUnit.SECONDS, command).encode();
    }

    static NotificationDelegationResult readProcess(Process process, long timeout, TimeUnit unit) {
        return readProcess(process, timeout, unit, null);
    }

    static NotificationDelegationResult readProcess(Process process, long timeout, TimeUnit unit, String command) {
        var result = new java.util.concurrent.atomic.AtomicReference<NotificationDelegationResult>();
        var inputFailure = new java.util.concurrent.atomic.AtomicReference<java.io.IOException>();
        if (command != null) {
            Thread writer = new Thread(() -> {
                try (var input = process.getOutputStream()) {
                    input.write((command + "\nexit\n").getBytes(StandardCharsets.UTF_8));
                    input.flush();
                } catch (java.io.IOException failure) { inputFailure.set(failure); }
            }, "notification-delegate-input");
            writer.setDaemon(true);
            writer.start();
        }
        // Drain continuously, including output beyond the capture limit, so a full pipe cannot block the helper.
        Thread reader = new Thread(() -> {
            try (var input = process.getInputStream()) {
                var line = new java.io.ByteArrayOutputStream();
                boolean oversized = false;
                byte[] buffer = new byte[1024];
                for (int n; (n = input.read(buffer)) != -1;) {
                    for (int i = 0; i < n; i++) {
                        int item = buffer[i] & 255;
                        if (item == '\n') {
                            if (!oversized) acceptResultLine(line, result);
                            line.reset(); oversized = false;
                        } else if (line.size() < 512) line.write(item);
                        else oversized = true;
                    }
                }
                if (!oversized) acceptResultLine(line, result);
            } catch (java.io.IOException ignored) {
                // Missing protocol output remains HELPER_NO_RESULT; raw process output is never persisted.
            }
        }, "notification-delegate-output");
        reader.setDaemon(true);
        reader.start();
        try {
            if (!process.waitFor(timeout, unit)) return NotificationDelegationResult.of("TIMEOUT", "WAIT_HELPER");
            reader.join(1000);
            int exit = process.exitValue();
            var parsed = result.get();
            if (exit != 0) return new NotificationDelegationResult("COMMAND_FAILED",
                    parsed == null ? "WAIT_HELPER" : parsed.stage(), parsed == null ? "none" : parsed.errorType(), exit);
            if (parsed == null && inputFailure.get() != null)
                return new NotificationDelegationResult("ERROR", "START_SU", "IOException", exit);
            if (parsed == null) return new NotificationDelegationResult("HELPER_NO_RESULT", "READ_RESULT", "none", exit);
            return new NotificationDelegationResult(parsed.status(), parsed.stage(), parsed.errorType(), exit);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return NotificationDelegationResult.failure("WAIT_HELPER", interrupted);
        } finally {
            process.destroy();
            if (process.isAlive()) process.destroyForcibly();
            try { process.getInputStream().close(); } catch (java.io.IOException ignored) { }
        }
    }

    private static void acceptResultLine(java.io.ByteArrayOutputStream line,
            java.util.concurrent.atomic.AtomicReference<NotificationDelegationResult> result) {
        String text = new String(line.toByteArray(), StandardCharsets.UTF_8).trim();
        if (text.startsWith(NotificationDelegationResult.PREFIX)) {
            var parsed = NotificationDelegationResult.parse(text);
            if (!"READ_RESULT".equals(parsed.stage()) || !"HELPER_NO_RESULT".equals(parsed.status()))
                result.set(parsed);
        } else if (text.startsWith("OPUSH_DELEGATE=")) {
            var parsed = NotificationDelegationResult.parse(text.substring("OPUSH_DELEGATE=".length()));
            if (!"HELPER_NO_RESULT".equals(parsed.status())) result.compareAndSet(null, parsed);
        }
    }

    private static void record(Context context, String base, String key, NotificationDelegationResult result, String target) {
        var edit = context.getSharedPreferences(STATE, 0).edit().putString(key + ".status", result.status())
                .putString("last_status", result.status()).remove(key + ".next_retry_at");
        if ("CONFIGURED".equals(result.status())) edit.putInt(key + ".attempt_count", 0);
        edit.apply();
        saveDiagnostic(context, base, key, result, target);
    }

    private static void saveDiagnostic(Context context, String base, String key,
            NotificationDelegationResult result, String target) {
        var edit = context.getSharedPreferences(STATE, 0).edit()
                .putString(key + ".stage", result.stage()).putString(key + ".error_type", result.errorType())
                .putLong(key + ".updated_at", System.currentTimeMillis())
                .putString(base + ".latest_key", key).putString(base + ".latest_status", result.status());
        if (result.exitCode() == null) edit.remove(key + ".exit_code");
        else edit.putInt(key + ".exit_code", result.exitCode());
        edit.apply();
        String event = key.endsWith(".revoke")
                ? Set.of("REVOKED", "NOT_DELEGATED", "OTHER_DELEGATE").contains(result.status())
                    ? "DELEGATE_REVOKED" : "DELEGATE_REVOKE_FAILED"
                : result.status().equals("CONFIGURED") ? "DELEGATE_CONFIGURED"
                : result.status().equals("CONFIGURING") ? "DELEGATE_CONFIGURING" : "DELEGATE_NOT_CONFIGURED";
        ServiceEventLog.recordDiagnostic(context, event, target, result.stage(), result.status(), result.errorType(),
                result.exitCode());
    }

    record ClientDiagnostic(String target, String scope, String status, String stage, String errorType, Integer exitCode,
            long updatedAt, long nextRetryAt) {
        String description() {
            return scope + "：" + NotificationDelegationResult.label(status) + "\nstage=" + stage + "  error=" + errorType
                    + (exitCode == null ? "" : "  exit=" + exitCode)
                    + (nextRetryAt > 0 ? "\n计划重试：" + ReleaseUi.date(nextRetryAt) : "");
        }
    }

    static java.util.List<ClientDiagnostic> diagnostics(Context context) {
        var state = context.getSharedPreferences(STATE, 0);
        var results = new java.util.ArrayList<ClientDiagnostic>();
        for (String target : knownPackages(context)) {
            String base;
            try { base = ClientRegistrationStore.key(target); }
            catch (Exception invalid) { continue; }
            if (!state.contains(base + ".identity")) continue;
            String key = state.getString(base + ".latest_key", base);
            if (!key.equals(base) && !key.equals(base + ".revoke") && !key.startsWith(base + ".channel.")) key = base;
            if (enabled(context)) {
                key = base;
                for (String name : new java.util.TreeSet<>(state.getAll().keySet())) {
                    if (!name.startsWith(base + ".channel.") || !name.endsWith(".status")) continue;
                    String candidate = name.substring(0, name.length() - ".status".length());
                    String candidateStatus = state.getString(name, "PENDING");
                    String currentStatus = state.getString(key + ".status", "PENDING");
                    if (severity(candidateStatus) > severity(currentStatus)
                            || severity(candidateStatus) == severity(currentStatus)
                            && state.getLong(candidate + ".updated_at", 0) > state.getLong(key + ".updated_at", 0))
                        key = candidate;
                }
            }
            String status = enabled(context) ? state.getString(key + ".status", "PENDING")
                    : state.getString(base + ".latest_status", state.getString(base + ".status", "PENDING"));
            var safe = new NotificationDelegationResult(
                    status,
                    state.getString(key + ".stage", "UNKNOWN"), state.getString(key + ".error_type", "none"),
                    state.contains(key + ".exit_code") ? state.getInt(key + ".exit_code", 0) : null);
            String scope = key.equals(base) ? "系统委托" : key.endsWith(".revoke") ? "撤销委托" : "通知频道";
            results.add(new ClientDiagnostic(target, scope, safe.status(), safe.stage(), safe.errorType(), safe.exitCode(),
                    state.getLong(key + ".updated_at", 0), state.getLong(key + ".next_retry_at", 0)));
        }
        results.sort(java.util.Comparator.comparing(ClientDiagnostic::target));
        return java.util.List.copyOf(results);
    }

    private static int severity(String status) {
        return switch (status) {
            case "CONFIGURED", "REVOKED", "NOT_DELEGATED" -> 0;
            case "PENDING", "CONFIGURING", "REVOKING" -> 1;
            case "OTHER_DELEGATE", "TARGET_DISABLED" -> 2;
            default -> 3;
        };
    }

    static String aggregateStatus(java.util.List<ClientDiagnostic> clients) {
        if (clients.isEmpty()) return "PENDING";
        String first = clients.get(0).status();
        if (clients.stream().allMatch(item -> first.equals(item.status()))) return first;
        return clients.stream().anyMatch(item -> "CONFIGURED".equals(item.status())) ? "PARTIAL" : "MIXED";
    }

    static String summary(Context context) {
        return summary(context, diagnostics(context));
    }

    static String summary(Context context, java.util.List<ClientDiagnostic> clients) {
        if (Build.VERSION.SDK_INT < 29) return "系统通知委托需要 Android 10；本机使用普通通知";
        var state = context.getSharedPreferences(STATE, 0);
        if (!enabled(context)) {
            if ("REVOKE_FAILED".equals(state.getString("last_status", "")))
                return "已关闭；部分通知委托未撤销，下次启动将重试撤销；请查看各应用原因后重试撤销";
            if (state.getBoolean("revoke_pending", false)) return "已关闭；正在撤销指向 Framework 的通知委托";
            return "已关闭";
        }
        if (clients.isEmpty()) return "已启用；等待已注册应用，尚无配置结果";
        long configured = clients.stream().filter(item -> "CONFIGURED".equals(item.status())).count();
        return "已启用；" + clients.size() + " 个应用中 " + configured + " 个最近配置成功；其余请查看各应用状态";
    }
}
