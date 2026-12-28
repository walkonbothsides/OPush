package com.coloros.mcs;

import static org.junit.Assert.*;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import java.io.File;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class RootNotificationDelegationTest {
    private static final String TARGET = "synthetic.registered.client";
    private Context context;
    private int uid;

    @Before public void prepare() throws Exception {
        context = RuntimeEnvironment.getApplication();
        context.getApplicationInfo().uid = 12346;
        var provider = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
        provider.applicationInfo.uid = 12346;
        Shadows.shadowOf(context.getPackageManager()).installPackage(provider);
        uid = context.getApplicationInfo().uid / 100000 * 100000 + 12345;
        install(uid, "synthetic-signer");
        ClientRegistrationStore.state(context, TARGET).edit()
                .putString("client_package", TARGET).putString("result", "APP_REGISTRATION_ACCEPTED")
                .putString("registration_id", "synthetic-valid-registration").commit();
    }

    @Test @Config(sdk = {31, 33})
    public void binderAdapterUsesFrameworkSignaturesAndTargetUser() throws Exception {
        int targetUid = 112345;
        var calls = new java.util.ArrayList<String>();
        var info = new PackageInfo();
        var channel = new NotificationChannel("test", "test", 3);
        Class<?> slice = Class.forName("android.content.pm.ParceledListSlice");
        Object channels = slice.getConstructor(java.util.List.class).newInstance(java.util.List.of(channel));
        java.lang.reflect.InvocationHandler handler = (proxy, method, args) -> {
            assertEquals(TARGET, args[0]);
            calls.add(method.getName());
            return switch (method.getName()) {
                case "getPackageInfo" -> {
                    assertEquals(android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES,
                            ((Number) args[1]).intValue());
                    assertEquals(1, args[2]);
                    yield info;
                }
                case "areNotificationsEnabledForPackage" -> {
                    assertEquals(targetUid, args[1]);
                    yield true;
                }
                case "getNotificationChannels" -> {
                    assertEquals(TARGET, args[1]);
                    assertEquals(1, args[2]);
                    yield channels;
                }
                case "getNotificationChannel" -> {
                    assertArrayEquals(new Object[]{TARGET, 1, TARGET, "test"}, args);
                    yield channel;
                }
                case "getNotificationDelegate" -> BuildConfig.APPLICATION_ID;
                case "setNotificationDelegate", "createNotificationChannels",
                        "createNotificationChannelGroups" -> null;
                default -> throw new AssertionError(method);
            };
        };
        ClassLoader loader = getClass().getClassLoader();
        Object packages = java.lang.reflect.Proxy.newProxyInstance(loader,
                new Class<?>[]{Class.forName("android.content.pm.IPackageManager")}, handler);
        Object notifications = java.lang.reflect.Proxy.newProxyInstance(loader,
                new Class<?>[]{Class.forName("android.app.INotificationManager")}, handler);
        var binder = new DelegateSystemServices(TARGET, targetUid, packages, notifications);
        assertSame(info, binder.targetInfo());
        assertTrue(binder.areNotificationsEnabled());
        assertSame(channel, binder.getNotificationChannel("test"));
        assertEquals(java.util.List.of(channel), binder.getNotificationChannels());
        binder.createNotificationChannelGroup(new android.app.NotificationChannelGroup("group", "group"));
        binder.createNotificationChannel(channel);
        binder.setNotificationDelegate(BuildConfig.APPLICATION_ID);
        assertEquals(BuildConfig.APPLICATION_ID, binder.getNotificationDelegate());
        binder.setNotificationDelegate(null);
        assertEquals(9, calls.size());
    }

    private static NotificationDelegateCommand.Services services(Context client) {
        var manager = client.getSystemService(NotificationManager.class);
        return new NotificationDelegateCommand.Services() {
            public PackageInfo targetInfo() throws Exception {
                return client.getPackageManager().getPackageInfo(TARGET,
                        android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES);
            }

            public String getNotificationDelegate() { return manager.getNotificationDelegate(); }
            public void setNotificationDelegate(String delegate) { manager.setNotificationDelegate(delegate); }
            public boolean areNotificationsEnabled() { return manager.areNotificationsEnabled(); }
            public void createNotificationChannelGroup(android.app.NotificationChannelGroup group) {
                manager.createNotificationChannelGroup(group);
            }
            public java.util.List<NotificationChannel> getNotificationChannels() {
                return manager.getNotificationChannels();
            }
            public NotificationChannel getNotificationChannel(String id) {
                return manager.getNotificationChannel(id);
            }
            public void createNotificationChannel(NotificationChannel channel) {
                manager.createNotificationChannel(channel);
            }
        };
    }

    private void install(int clientUid, String certificate) {
        var info = new PackageInfo();
        info.packageName = TARGET;
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.packageName = TARGET;
        info.applicationInfo.uid = clientUid;
        info.firstInstallTime = 100_000L + clientUid;
        info.signatures = new Signature[]{new Signature(certificate.getBytes())};
        info.signingInfo = ReflectionHelpers.newInstance(SigningInfo.class);
        Shadows.shadowOf(info.signingInfo).setSignatures(new Signature[]{new Signature(certificate.getBytes())});
        Shadows.shadowOf(context.getPackageManager()).installPackage(info);
    }

    private void enable() { context.getSharedPreferences(RootNotificationDelegation.STATE, 0).edit()
            .putBoolean("enabled", true).commit(); }
    private String grant(String command) {
        Shadows.shadowOf(context.getSystemService(NotificationManager.class)).setCanNotifyAsPackage(TARGET, true);
        return "CONFIGURED";
    }

    @Test public void hiddenProviderDoesNotPreventTargetIdentityChecksOrRevocation() throws Exception {
        Context client = context.createPackageContext(TARGET, 0);
        String signer = RootNotificationDelegation.signer(context, TARGET);
        int providerUid = context.getApplicationInfo().uid;
        Shadows.shadowOf(client.getPackageManager()).removePackage(BuildConfig.APPLICATION_ID);
        assertThrows(android.content.pm.PackageManager.NameNotFoundException.class,
                () -> client.getPackageManager().getApplicationInfo(BuildConfig.APPLICATION_ID, 0));
        assertEquals("SIGNER_CHANGED", NotificationDelegateCommand.configure(services(client), TARGET, uid, providerUid, "wrong"));
        assertEquals("UID_MISMATCH", NotificationDelegateCommand.configure(services(client), TARGET, uid + 1, providerUid, signer));
        assertEquals("CONFIGURED", NotificationDelegateCommand.configure(services(client), TARGET, uid, providerUid, signer));
        assertEquals("REVOKED", NotificationDelegateCommand.revoke(services(client), TARGET, uid, providerUid, signer));
    }

    @Test public void providerMustResolveItsOwnIdentityBeforeRunningHelper() throws Exception {
        enable();
        Shadows.shadowOf(context.getPackageManager()).removePackage(BuildConfig.APPLICATION_ID);
        RootNotificationDelegation.configure(context, TARGET, false, command -> { fail(); return "ERROR"; });
        assertTrue(ServiceEventLog.read(context).contains("stage=VERIFY_PROVIDER_UID"));
    }

    @Test public void missingSystemGrantOverridesHelperSuccess() throws Exception {
        enable();
        RootNotificationDelegation.configure(context, TARGET, false, command -> "CONFIGURED");
        var diagnostic = RootNotificationDelegation.diagnostics(context).get(0);
        assertEquals("VERIFY_FAILED", diagnostic.status());
        assertEquals("VERIFY_PROVIDER_GRANT", diagnostic.stage());
    }

    @Test public void legacyHiddenPackageFailureGetsOneFreshAttempt() throws Exception {
        enable();
        RootNotificationDelegation.configure(context, TARGET, false, command ->
                new NotificationDelegationResult("ERROR", "VERIFY_IDENTITY", "NameNotFoundException", 0).encode());
        var attempts = new AtomicInteger();
        RootNotificationDelegation.Runner missing = command -> {
            attempts.incrementAndGet();
            return new NotificationDelegationResult("ERROR", "VERIFY_TARGET_UID", "NameNotFoundException", 0).encode();
        };
        RootNotificationDelegation.configure(context, TARGET, false, missing);
        RootNotificationDelegation.configure(context, TARGET, false, missing);
        assertEquals(1, attempts.get());
        assertEquals("VERIFY_TARGET_UID", RootNotificationDelegation.diagnostics(context).get(0).stage());
        RootNotificationDelegation.configure(context, TARGET, true, this::grant);
        assertEquals("CONFIGURED", status());
    }

    @Test public void lastSuccessfulGrantCannotHideOtherFailures() {
        var failed = new RootNotificationDelegation.ClientDiagnostic(TARGET, "", "ERROR",
                "VERIFY_TARGET_UID", "NameNotFoundException", 0, 0, 0);
        var success = new RootNotificationDelegation.ClientDiagnostic("synthetic.other", "", "CONFIGURED",
                "VERIFY_DELEGATE", "none", 0, 0, 0);
        assertEquals("PARTIAL", RootNotificationDelegation.aggregateStatus(java.util.List.of(failed, success)));
        assertEquals("PARTIAL", RootNotificationDelegation.aggregateStatus(java.util.List.of(success, failed)));
        assertEquals("CONFIGURED", RootNotificationDelegation.aggregateStatus(java.util.List.of(success)));
        assertEquals("PENDING", RootNotificationDelegation.aggregateStatus(java.util.List.of()));
    }
    private String status() throws Exception {
        return context.getSharedPreferences(RootNotificationDelegation.STATE, 0)
                .getString(ClientRegistrationStore.key(TARGET) + ".status", "");
    }

    @Test public void ordinaryInstallationDoesNotRunRootUnlessEnabled() {
        assertFalse(RootNotificationDelegation.enabled(context));
        RootNotificationDelegation.configure(context, TARGET, false, command -> { fail("Root invoked"); return "ERROR"; });
    }

    @Test public void configuresOnlyAcceptedRegisteredClientWithItsPinnedIdentity() throws Exception {
        enable();
        var before = ClientRegistrationStore.state(context, TARGET).getAll();
        var calls = new AtomicInteger();
        RootNotificationDelegation.configure(context, TARGET, false, command -> {
            assertTrue(command.contains("su " + uid + " /system/bin/sh -c "));
            assertTrue(command.contains(NotificationDelegateCommand.class.getName()));
            assertTrue(command.contains(TARGET));
            assertFalse(command.contains("synthetic-valid-registration"));
            calls.incrementAndGet(); return grant(command);
        });
        assertEquals(1, calls.get()); assertEquals("CONFIGURED", status());
        assertEquals(before, ClientRegistrationStore.state(context, TARGET).getAll());
    }

    @Test public void clientStringWithoutSuccessfulRegistrationCannotInvokeRoot() throws Exception {
        enable();
        ClientRegistrationStore.state(context, TARGET).edit().putString("result", "APP_REGISTRATION_FAILED").commit();
        RootNotificationDelegation.configure(context, TARGET, true, command -> { fail("Unregistered client"); return "ERROR"; });
        assertEquals("", status());
    }

    @Test public void missingRegistrationIdAndForeignUserCannotInvokeRoot() throws Exception {
        enable();
        ClientRegistrationStore.state(context, TARGET).edit().remove("registration_id").commit();
        RootNotificationDelegation.configure(context, TARGET, true, command -> { fail(); return "ERROR"; });
        ClientRegistrationStore.state(context, TARGET).edit().putString("registration_id", "synthetic-valid-registration").commit();
        install(uid + 100000, "synthetic-signer");
        assertFalse(RootNotificationDelegation.eligible(context, TARGET));
        RootNotificationDelegation.configure(context, TARGET, true, command -> { fail(); return "ERROR"; });
    }

    @Test public void rootDenialDoesNotRepeatUntilExplicitRetry() throws Exception {
        enable();
        var calls = new AtomicInteger();
        RootNotificationDelegation.Runner deny = command -> { calls.incrementAndGet(); return "ROOT_UNAVAILABLE"; };
        RootNotificationDelegation.configure(context, TARGET, false, deny);
        RootNotificationDelegation.configure(context, TARGET, false, deny);
        assertEquals(1, calls.get()); assertEquals("ROOT_UNAVAILABLE", status());
        RootNotificationDelegation.configure(context, TARGET, true, deny);
        assertEquals(2, calls.get());
    }

    @Test public void diagnosticKeepsPerClientReasonStageAndExitWithoutChangingTheOptIn() throws Exception {
        enable();
        RootNotificationDelegation.configure(context, TARGET, false, command ->
                new NotificationDelegationResult("SYSTEM_DENIED", "SET_DELEGATE", "SecurityException", 0).encode());
        assertEquals("SYSTEM_DENIED", status());
        assertTrue(RootNotificationDelegation.enabled(context));
        var rows = RootNotificationDelegation.diagnostics(context);
        assertEquals(1, rows.size());
        assertEquals(TARGET, rows.get(0).target());
        assertEquals("SET_DELEGATE", rows.get(0).stage());
        assertEquals("SecurityException", rows.get(0).errorType());
        assertEquals(Integer.valueOf(0), rows.get(0).exitCode());
        assertTrue(ServiceEventLog.read(context).contains("reason=SYSTEM_DENIED"));
        assertFalse(RootNotificationDelegation.summary(context).contains("确认 Root"));
        RootNotificationDelegation.configure(context, TARGET, false, command -> { fail("terminal error retried"); return ""; });
    }

    @Test public void transientFailuresHaveCooldownBoundedRetriesAndManualRecovery() throws Exception {
        enable();
        String key = ClientRegistrationStore.key(TARGET);
        var state = context.getSharedPreferences(RootNotificationDelegation.STATE, 0);
        var calls = new AtomicInteger();
        RootNotificationDelegation.Runner timeout = command -> { calls.incrementAndGet(); return "TIMEOUT"; };
        RootNotificationDelegation.configure(context, TARGET, false, timeout);
        long due = state.getLong(key + ".next_retry_at", 0);
        assertTrue(due > System.currentTimeMillis());
        RootNotificationDelegation.configure(context, TARGET, false, timeout);
        assertEquals(1, calls.get());
        for (int i = 0; i < 3; i++) {
            state.edit().putLong(key + ".next_retry_at", 0).commit();
            RootNotificationDelegation.configure(context, TARGET, false, timeout);
        }
        assertEquals(4, calls.get());
        RootNotificationDelegation.configure(context, TARGET, false, timeout);
        assertEquals(4, calls.get());
        RootNotificationDelegation.configure(context, TARGET, true, this::grant);
        assertEquals("CONFIGURED", status());
        assertEquals(0, state.getInt(key + ".attempt_count", -1));
        assertFalse(state.contains(key + ".next_retry_at"));
    }

    @Test public void environmentChangeAllowsOneFreshAttemptAndParentFailureGatesNewChannels() throws Exception {
        enable();
        RootNotificationDelegation.configure(context, TARGET, false, command -> "ROOT_UNAVAILABLE");
        RootNotificationDelegation.configure(context, TARGET, false, command -> {
            fail("channel must not bypass parent grant failure"); return "";
        }, PushNotificationClassification.IM);
        String key = ClientRegistrationStore.key(TARGET);
        context.getSharedPreferences(RootNotificationDelegation.STATE, 0).edit()
                .putString(key + ".environment", "old-version").commit();
        var calls = new AtomicInteger();
        RootNotificationDelegation.configure(context, TARGET, false, command -> {
            calls.incrementAndGet(); return "API_INCOMPATIBLE";
        });
        RootNotificationDelegation.configure(context, TARGET, false, command -> {
            calls.incrementAndGet(); return "API_INCOMPATIBLE";
        });
        assertEquals(1, calls.get());
    }

    @Test public void oneSuccessfulChannelCannotHideAnEarlierChannelFailure() throws Exception {
        enable();
        RootNotificationDelegation.configure(context, TARGET, false, this::grant);
        RootNotificationDelegation.configure(context, TARGET, false, command ->
                new NotificationDelegationResult("API_INCOMPATIBLE", "CONFIGURE_CHANNEL", "NoSuchMethodException", 0).encode(),
                PushNotificationClassification.IM);
        RootNotificationDelegation.configure(context, TARGET, false, this::grant,
                PushNotificationClassification.NORMAL);
        var item = RootNotificationDelegation.diagnostics(context).get(0);
        assertEquals("API_INCOMPATIBLE", item.status());
        assertEquals("CONFIGURE_CHANNEL", item.stage());
        assertEquals("通知频道", item.scope());
        assertTrue(RootNotificationDelegation.summary(context).contains("0 个最近配置成功"));
    }

    @Test public void staleSuccessCanRecoverAfterActualDelegationDisappears() throws Exception {
        enable();
        RootNotificationDelegation.configure(context, TARGET, false, this::grant);
        Shadows.shadowOf(context.getSystemService(NotificationManager.class)).setCanNotifyAsPackage(TARGET, false);
        String key = ClientRegistrationStore.key(TARGET);
        context.getSharedPreferences(RootNotificationDelegation.STATE, 0).edit()
                .putLong(key + ".last_attempt_at", 0).commit();
        var calls = new AtomicInteger();
        RootNotificationDelegation.configure(context, TARGET, false, command -> {
            calls.incrementAndGet(); return grant(command);
        });
        assertEquals(1, calls.get());
    }

    @Test public void legacyCachedFailureGetsOneFreshDiagnosedAttemptAfterUpgrade() throws Exception {
        enable();
        String key = ClientRegistrationStore.key(TARGET);
        context.getSharedPreferences(RootNotificationDelegation.STATE, 0).edit()
                .putString(key + ".status", "ROOT_UNAVAILABLE").commit();
        var calls = new AtomicInteger();
        RootNotificationDelegation.Runner fail = command -> { calls.incrementAndGet(); return "COMMAND_FAILED"; };
        RootNotificationDelegation.configure(context, TARGET, false, fail);
        RootNotificationDelegation.configure(context, TARGET, false, fail);
        assertEquals(1, calls.get());
        assertEquals("COMMAND_FAILED", status());
    }

    @Test public void packageReinstallationOrSignerReplacementCannotReuseAuthorization() throws Exception {
        enable();
        RootNotificationDelegation.configure(context, TARGET, false, this::grant);
        install(uid + 1, "synthetic-signer");
        RootNotificationDelegation.configure(context, TARGET, true, command -> { fail(); return "ERROR"; });
        assertEquals("UID_MISMATCH", status());
        install(uid, "different-signer");
        RootNotificationDelegation.configure(context, TARGET, true, command -> { fail(); return "ERROR"; });
        assertEquals("SIGNER_CHANGED", status());
    }

    @Test public void malformedIdentityPinFailsClosedWithoutHelperOrSensitiveDiagnostics() throws Exception {
        enable();
        String key = ClientRegistrationStore.key(TARGET);
        var state = context.getSharedPreferences(RootNotificationDelegation.STATE, 0);
        String malformed = "legacy-invalid-pin-synthetic";
        state.edit().putString(key + ".identity", malformed).commit();
        RootNotificationDelegation.configure(context, TARGET, true,
                command -> { fail("Malformed pin must never invoke helper"); return "ERROR"; });
        assertEquals("IDENTITY_CHANGED", status());
        assertEquals(malformed, state.getString(key + ".identity", ""));
        assertFalse(ServiceEventLog.read(context).contains(malformed));
    }

    @Test public void sameSignerNewUidIsDiagnosedButDoesNotRepinOrReuseCachedChannel() throws Exception {
        enable();
        String key = ClientRegistrationStore.key(TARGET);
        var state = context.getSharedPreferences(RootNotificationDelegation.STATE, 0);
        RootNotificationDelegation.configure(context, TARGET, false, this::grant);
        String original = state.getString(key + ".identity", "");
        assertFalse(original.isEmpty());
        install(uid + 1, "synthetic-signer");
        RootNotificationDelegation.configure(context, TARGET, true,
                command -> { fail("Stale registration must not authorize repin"); return "ERROR"; });
        assertEquals("UID_MISMATCH", status());
        assertEquals(original, state.getString(key + ".identity", ""));
        assertFalse(RootNotificationDelegation.verifiedChannelReady(context, TARGET,
                PushNotificationClassification.IM.channelId(TARGET), PushNotificationClassification.IM));
        assertTrue(ServiceEventLog.read(context).contains("reason=UID_MISMATCH"));
        assertFalse(ServiceEventLog.read(context).contains(original));
        assertFalse(ServiceEventLog.read(context).contains(RootNotificationDelegation.signer(context, TARGET)));
    }

    private void authenticatedCurrentRegistration() throws Exception {
        var input = new android.os.Bundle();
        input.putInt("type", 12306);
        input.putString("appPackage", TARGET);
        input.putString("appKey", "synthetic-key");
        input.putString("appSecret", "synthetic-secret");
        var request = new SdkRequest(input);
        var pkg = context.getPackageManager().getPackageInfo(TARGET, 0);
        ClientRegistrationStore.authorize(context, request, pkg.applicationInfo.uid);
        ClientRegistrationStore.rememberVerifiedRegistration(context, request, pkg.applicationInfo.uid,
                pkg.firstInstallTime);
        assertTrue(ClientRegistrationStore.verifiedRegistrationForCurrentInstall(context, TARGET));
    }

    @Test public void freshSameSignerRegistrationRecoversOnlyCurrentInstallAndInvalidatesOldCache() throws Exception {
        enable();
        authenticatedCurrentRegistration();
        RootNotificationDelegation.configure(context, TARGET, false, this::grant);
        String key = ClientRegistrationStore.key(TARGET);
        var state = context.getSharedPreferences(RootNotificationDelegation.STATE, 0);
        String old = state.getString(key + ".identity", "");
        String oldChannel = key + ".channel.IM.status";
        state.edit().putString(oldChannel, "CONFIGURED")
                .putLong(key + ".channel.IM.next_retry_at", 123L)
                .putString("other-target.channel.IM.status", "CONFIGURED").commit();
        install(uid + 1, "synthetic-signer");
        Shadows.shadowOf(context.getSystemService(NotificationManager.class)).setCanNotifyAsPackage(TARGET, false);
        assertFalse(ClientRegistrationStore.verifiedRegistrationForCurrentInstall(context, TARGET));
        RootNotificationDelegation.configure(context, TARGET, true,
                command -> { fail("Old installation proof must not invoke helper"); return "ERROR"; });
        assertEquals(old, state.getString(key + ".identity", ""));
        assertEquals("UID_MISMATCH", status());

        authenticatedCurrentRegistration();
        var calls = new AtomicInteger();
        RootNotificationDelegation.configure(context, TARGET, false, command -> {
            calls.incrementAndGet(); return grant(command);
        });
        assertEquals(1, calls.get());
        assertEquals("CONFIGURED", status());
        assertNotEquals(old, state.getString(key + ".identity", ""));
        assertTrue(state.getBoolean(key + ".identity_require_verified_install", false));
        assertFalse(state.contains(oldChannel));
        assertFalse(state.contains(key + ".channel.IM.next_retry_at"));
        assertEquals("CONFIGURED", state.getString("other-target.channel.IM.status", ""));

        // Proof must remain valid on every subsequent use of the recovered pin.
        ClientRegistrationStore.state(context, TARGET).edit().remove("registration_verified_install").commit();
        RootNotificationDelegation.configure(context, TARGET, true,
                command -> { fail("Missing proof must block even the updated pin"); return "ERROR"; });
        assertEquals("IDENTITY_CHANGED", status());
        assertFalse(RootNotificationDelegation.verifiedChannelReady(context, TARGET,
                PushNotificationClassification.IM.channelId(TARGET), PushNotificationClassification.IM));
    }

    @Test public void reusesExistingSystemDelegationWithoutInvokingRoot() throws Exception {
        enable();
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        Shadows.shadowOf(manager).setCanNotifyAsPackage(TARGET, true);
        RootNotificationDelegation.configure(context, TARGET, false, command -> { fail(); return "ERROR"; });
        assertEquals("CONFIGURED", status());
        assertTrue(manager.getNotificationChannels().isEmpty());
    }

    @Test public void channelFastPathRequiresPinnedIdentityAndLiveGrantAndChannel() throws Exception {
        enable();
        var kind = PushNotificationClassification.NORMAL;
        String channel = kind.channelId(TARGET);
        var manager = context.getSystemService(NotificationManager.class);
        var targetManager = context.createPackageContext(TARGET, 0).getSystemService(NotificationManager.class);
        var group = new android.app.NotificationChannelGroup("synthetic-group", "Synthetic");
        targetManager.createNotificationChannelGroup(group);
        var targetChannel = new NotificationChannel(channel, kind.channelName, NotificationManager.IMPORTANCE_DEFAULT);
        targetChannel.setGroup(group.getId());
        targetManager.createNotificationChannel(targetChannel);
        String base = ClientRegistrationStore.key(TARGET);
        context.getSharedPreferences(RootNotificationDelegation.STATE, 0).edit()
                .putString(base + ".identity", uid + ":" + RootNotificationDelegation.signer(context, TARGET))
                .putString(base + ".channel." + kind.name() + ".status", "CONFIGURED").commit();
        Shadows.shadowOf(manager).setCanNotifyAsPackage(TARGET, true);
        assertTrue(RootNotificationDelegation.verifiedChannelReady(context, TARGET, channel, kind));
        assertFalse(RootNotificationDelegation.verifiedChannelReady(context, TARGET, channel + ".missing", kind));
        Shadows.shadowOf(manager).setCanNotifyAsPackage(TARGET, false);
        assertFalse(RootNotificationDelegation.verifiedChannelReady(context, TARGET, channel, kind));
        Shadows.shadowOf(manager).setCanNotifyAsPackage(TARGET, true);
        install(uid, "changed-signer");
        assertFalse(RootNotificationDelegation.verifiedChannelReady(context, TARGET, channel, kind));
    }

    @Test public void visibleLegacyGroupTriggersExactlyOneVerifiedReconciliation() throws Exception {
        enable();
        var provider = context.getSystemService(NotificationManager.class);
        Shadows.shadowOf(provider).setCanNotifyAsPackage(TARGET, true);
        Context client = context.createPackageContext(TARGET, 0);
        var manager = client.getSystemService(NotificationManager.class);
        manager.createNotificationChannelGroup(new android.app.NotificationChannelGroup("oplus_push", "OPlus Push"));
        String signer = RootNotificationDelegation.signer(context, TARGET);
        var calls = new AtomicInteger();
        RootNotificationDelegation.Runner runner = command -> {
            calls.incrementAndGet();
            return NotificationDelegateCommand.configure(services(client), TARGET, uid, context.getApplicationInfo().uid, signer);
        };
        RootNotificationDelegation.configure(context, TARGET, false, runner);
        assertEquals("OPush", manager.getNotificationChannelGroup("oplus_push").getName());
        assertEquals(1, calls.get());
        RootNotificationDelegation.configure(context, TARGET, false, runner);
        assertEquals(1, calls.get());
        assertTrue(manager.getNotificationChannels().isEmpty());
    }

    @Test public void explicitRetryReconfiguresAnExistingDelegateForChannelGroupMigration() throws Exception {
        enable();
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        Shadows.shadowOf(manager).setCanNotifyAsPackage(TARGET, true);
        var calls = new AtomicInteger();
        RootNotificationDelegation.configure(context, TARGET, true, command -> {
            calls.incrementAndGet(); return "CONFIGURED";
        });
        assertEquals(1, calls.get());
        assertEquals("CONFIGURED", status());
    }

    @Test public void discoversOnlyMatchingSuccessfulPrivatePartitions() throws Exception {
        File dir = new File(context.getApplicationInfo().dataDir, "shared_prefs");
        dir.mkdirs();
        new File(dir, ClientRegistrationStore.key(TARGET) + ".xml").createNewFile();
        assertTrue(RootNotificationDelegation.registeredPackages(context).contains(TARGET));
        ClientRegistrationStore.state(context, TARGET).edit().putString("client_package", "synthetic.other").commit();
        assertFalse(RootNotificationDelegation.registeredPackages(context).contains(TARGET));
    }

    @Test public void helperPreservesExistingDelegateAndDisabledNotificationSettings() throws Exception {
        Context client = context.createPackageContext(TARGET, 0);
        NotificationManager manager = client.getSystemService(NotificationManager.class);
        manager.setNotificationDelegate("synthetic.other.delegate");
        String signer = RootNotificationDelegation.signer(context, TARGET);
        assertEquals("OTHER_DELEGATE", NotificationDelegateCommand.configure(services(client), TARGET, uid,
                context.getApplicationInfo().uid, signer));
        assertEquals("synthetic.other.delegate", manager.getNotificationDelegate());
        manager.setNotificationDelegate(null);
        Shadows.shadowOf(manager).setNotificationsEnabled(false);
        assertEquals("TARGET_DISABLED", NotificationDelegateCommand.configure(services(client), TARGET, uid,
                context.getApplicationInfo().uid, signer));
        assertNull(manager.getNotificationDelegate());
    }

    @Test public void helperBuildsCorrectChannelAndGrantAndRejectsChangedSignature() throws Exception {
        Context client = context.createPackageContext(TARGET, 0);
        String signer = RootNotificationDelegation.signer(context, TARGET);
        assertEquals("SIGNER_CHANGED", NotificationDelegateCommand.configure(services(client), TARGET, uid,
                context.getApplicationInfo().uid, "00"));
        assertEquals("CONFIGURED", NotificationDelegateCommand.configure(services(client), TARGET, uid,
                context.getApplicationInfo().uid, signer));
        var manager = client.getSystemService(NotificationManager.class);
        assertEquals(context.getPackageName(), manager.getNotificationDelegate());
        assertTrue(manager.getNotificationChannels().isEmpty());
        assertEquals("CONFIGURED", NotificationDelegateCommand.configure(services(client), TARGET, uid,
                context.getApplicationInfo().uid, signer, PushNotificationClassification.NORMAL));
        assertEquals("普通通知", manager.getNotificationChannel(NotificationDelegateCommand.channelId(TARGET)).getName());
        assertEquals(NotificationPublisher.PUSH_CHANNEL_GROUP_ID, manager.getNotificationChannel(NotificationDelegateCommand.channelId(TARGET)).getGroup());
        assertEquals(1, manager.getNotificationChannels().size());
        assertNull(manager.getNotificationChannel(PushNotificationClassification.MARKETING.channelId(TARGET)));
        NotificationDelegateCommand.configure(services(client), TARGET, uid, context.getApplicationInfo().uid, signer, PushNotificationClassification.MARKETING);
        NotificationDelegateCommand.configure(services(client), TARGET, uid, context.getApplicationInfo().uid, signer, PushNotificationClassification.MARKETING);
        assertEquals(2, manager.getNotificationChannels().size());
        assertEquals("营销通知", manager.getNotificationChannel(PushNotificationClassification.MARKETING.channelId(TARGET)).getName());
        assertEquals(NotificationPublisher.PUSH_CHANNEL_GROUP_ID, manager.getNotificationChannel(PushNotificationClassification.MARKETING.channelId(TARGET)).getGroup());
        String precise = NotificationPublisher.PUSH_CHANNEL_PREFIX + "_precise_custom";
        assertEquals("CONFIGURED", NotificationDelegateCommand.configure(services(client), TARGET, uid,
                context.getApplicationInfo().uid, signer, PushNotificationClassification.NORMAL, precise));
        assertEquals("普通通知", manager.getNotificationChannel(precise).getName());
        assertEquals(NotificationPublisher.PUSH_CHANNEL_GROUP_ID, manager.getNotificationChannel(precise).getGroup());
    }

    @Test public void initialDelegateSetupDoesNotPrecreateAnyClassificationChannel() throws Exception {
        Context client = context.createPackageContext(TARGET, 0);
        var manager = client.getSystemService(NotificationManager.class);
        assertEquals("CONFIGURED", NotificationDelegateCommand.configure(services(client), TARGET, uid,
                context.getApplicationInfo().uid, RootNotificationDelegation.signer(context, TARGET)));
        assertTrue(manager.getNotificationChannels().isEmpty());
        assertEquals(NotificationPublisher.PUSH_CHANNEL_GROUP_NAME,
                manager.getNotificationChannelGroup(NotificationPublisher.PUSH_CHANNEL_GROUP_ID).getName());
        assertEquals("CONFIGURED", NotificationDelegateCommand.configure(services(client), TARGET, uid,
                context.getApplicationInfo().uid, RootNotificationDelegation.signer(context, TARGET),
                PushNotificationClassification.IM));
        assertEquals(1, manager.getNotificationChannels().size());
        assertNull(manager.getNotificationChannel(PushNotificationClassification.ACCOUNT.channelId(TARGET)));
    }

    @Test public void helperRenamesExistingManagedGroupWithoutChangingChannelSettings() throws Exception {
        Context client = context.createPackageContext(TARGET, 0);
        var manager = client.getSystemService(NotificationManager.class);
        manager.createNotificationChannelGroup(new android.app.NotificationChannelGroup("oplus_push", "OPlus Push"));
        String id = NotificationDelegateCommand.channelId(TARGET);
        var channel = new NotificationChannel(id, "普通通知", NotificationManager.IMPORTANCE_LOW);
        channel.setGroup("oplus_push"); channel.setSound(null, null);
        manager.createNotificationChannel(channel);
        String signer = RootNotificationDelegation.signer(context, TARGET);
        assertEquals("CONFIGURED", NotificationDelegateCommand.configure(services(client), TARGET, uid,
                context.getApplicationInfo().uid, signer));
        assertEquals("OPush", manager.getNotificationChannelGroup("oplus_push").getName());
        assertEquals("oplus_push", manager.getNotificationChannel(id).getGroup());
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(id).getImportance());
        assertNull(manager.getNotificationChannel(id).getSound());
        assertEquals(1, manager.getNotificationChannels().size());
        assertEquals(1, manager.getNotificationChannelGroups().size());
    }

    @Test public void helperRenamesManagedCategoryInPlaceAndKeepsUserDisabledImportance() throws Exception {
        Context client = context.createPackageContext(TARGET, 0);
        var manager = client.getSystemService(NotificationManager.class);
        String id = NotificationDelegateCommand.channelId(TARGET);
        var old = new NotificationChannel(id, "OPPO push", NotificationManager.IMPORTANCE_NONE);
        old.setSound(null, null); manager.createNotificationChannel(old);
        assertEquals("TARGET_DISABLED", NotificationDelegateCommand.configure(services(client), TARGET, uid,
                context.getApplicationInfo().uid, RootNotificationDelegation.signer(context, TARGET), PushNotificationClassification.NORMAL));
        assertEquals("普通通知", manager.getNotificationChannel(id).getName());
        assertEquals(NotificationPublisher.PUSH_CHANNEL_GROUP_ID, manager.getNotificationChannel(id).getGroup());
        assertEquals(0, manager.getNotificationChannel(id).getImportance());
        assertNull(manager.getNotificationChannel(id).getSound());
    }

    @Test public void configuresExistingUngroupedChannelsWithoutChangingOtherGroups() throws Exception {
        Context client = context.createPackageContext(TARGET, 0);
        var manager = client.getSystemService(NotificationManager.class);
        String base = NotificationDelegateCommand.channelId(TARGET);
        var old = new NotificationChannel(base, "普通通知", NotificationManager.IMPORTANCE_LOW);
        old.setSound(null, null);
        manager.createNotificationChannel(old);
        var precise = new NotificationChannel(base + "_channel_custom", "普通通知", NotificationManager.IMPORTANCE_LOW);
        manager.createNotificationChannel(precise);
        var unrelated = new NotificationChannel("messages", "Messages", NotificationManager.IMPORTANCE_DEFAULT);
        manager.createNotificationChannel(unrelated);
        assertEquals("CONFIGURED", NotificationDelegateCommand.configure(services(client), TARGET, uid,
                context.getApplicationInfo().uid, RootNotificationDelegation.signer(context, TARGET)));
        assertEquals(NotificationPublisher.PUSH_CHANNEL_GROUP_ID, manager.getNotificationChannel(base).getGroup());
        assertEquals(NotificationPublisher.PUSH_CHANNEL_GROUP_ID, manager.getNotificationChannel(precise.getId()).getGroup());
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(base).getImportance());
        assertNull(manager.getNotificationChannel(base).getSound());
        assertNull(manager.getNotificationChannel("messages").getGroup());
    }

    @Test public void existingCustomChannelGroupIsNeverOverridden() throws Exception {
        Context client = context.createPackageContext(TARGET, 0);
        var manager = client.getSystemService(NotificationManager.class);
        manager.createNotificationChannelGroup(new android.app.NotificationChannelGroup("other_group", "Other group"));
        String id = NotificationDelegateCommand.channelId(TARGET);
        var channel = new NotificationChannel(id, "普通通知", NotificationManager.IMPORTANCE_LOW);
        channel.setGroup("other_group");
        manager.createNotificationChannel(channel);
        assertEquals("CONFIGURED", NotificationDelegateCommand.configure(services(client), TARGET, uid,
                context.getApplicationInfo().uid, RootNotificationDelegation.signer(context, TARGET)));
        assertEquals("other_group", manager.getNotificationChannel(id).getGroup());
    }

    @Test public void previouslyConfiguredOldNameIsMigratedButDenialDoesNotCauseRepeatedRootRequests() throws Exception {
        enable();
        var manager = context.getSystemService(NotificationManager.class);
        Shadows.shadowOf(manager).setCanNotifyAsPackage(TARGET, true);
        manager.createNotificationChannel(new NotificationChannel(NotificationDelegateCommand.channelId(TARGET), "OPPO push", 3));
        context.getSharedPreferences(RootNotificationDelegation.STATE, 0).edit()
                .putString(ClientRegistrationStore.key(TARGET) + ".status", "CONFIGURED").commit();
        var calls = new AtomicInteger();
        RootNotificationDelegation.Runner denied = command -> { calls.incrementAndGet(); return "ROOT_UNAVAILABLE"; };
        RootNotificationDelegation.configure(context, TARGET, false, denied, PushNotificationClassification.NORMAL);
        RootNotificationDelegation.configure(context, TARGET, false, denied, PushNotificationClassification.NORMAL);
        assertEquals(1, calls.get());
    }

    @Test public void shellArgumentsCannotInjectCommandsOrCrossUsers() throws Exception {
        String signer = "a".repeat(64);
        assertThrows(IllegalArgumentException.class, () -> RootNotificationDelegation.command(
                "/data/app/base.apk", "bad; touch /x", uid, context.getApplicationInfo().uid, signer));
        assertThrows(IllegalArgumentException.class, () -> RootNotificationDelegation.command(
                "/data/app/base.apk", TARGET, uid + 100000, context.getApplicationInfo().uid, signer));
        String command = RootNotificationDelegation.command("/data/app/has'quote/base.apk", TARGET,
                uid, context.getApplicationInfo().uid, signer);
        assertTrue(command.contains("\\''"));
        assertThrows(IllegalArgumentException.class, () -> RootNotificationDelegation.command(
                "/data/app/base.apk", TARGET, uid, context.getApplicationInfo().uid, signer,
                PushNotificationClassification.NORMAL, "unmanaged"));
        String precise = NotificationPublisher.PUSH_CHANNEL_PREFIX + "_precise";
        assertTrue(RootNotificationDelegation.command("/data/app/base.apk", TARGET, uid,
                context.getApplicationInfo().uid, signer, PushNotificationClassification.NORMAL, precise)
                .contains(precise));
    }

    @Test public void disablingRevokesTrackedDelegateEvenAfterClientUnregisters() throws Exception {
        enable();
        RootNotificationDelegation.configure(context, TARGET, false, this::grant);
        String key = ClientRegistrationStore.key(TARGET);
        var state = context.getSharedPreferences(RootNotificationDelegation.STATE, 0);
        state.edit().putString(key + ".channel.IM.status", "CONFIGURED").commit();
        ClientRegistrationStore.remove(context, TARGET, "");
        var client = context.createPackageContext(TARGET, 0);
        var manager = client.getSystemService(NotificationManager.class);
        manager.setNotificationDelegate(context.getPackageName());
        var calls = new AtomicInteger();
        RootNotificationDelegation.setEnabled(context, false, command -> {
            assertFalse(RootNotificationDelegation.enabled(context));
            assertTrue(command.contains("su " + uid + " /system/bin/sh -c "));
            assertTrue(command.contains("REVOKE"));
            calls.incrementAndGet();
            return NotificationDelegateCommand.revoke(services(client), TARGET, uid, context.getApplicationInfo().uid,
                    RootNotificationDelegation.signer(context, TARGET));
        }).get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(1, calls.get());
        assertNull(manager.getNotificationDelegate());
        assertEquals("DISABLED", state.getString("last_status", ""));
        assertEquals("REVOKED", state.getString(key + ".revoke_status", ""));
        assertFalse(state.getBoolean("revoke_pending", true));
        assertFalse(state.contains(key + ".status"));
        assertFalse(state.contains(key + ".channel.IM.status"));
    }

    @Test public void revocationFindsLegacyTrackedClientWithoutNewTargetField() throws Exception {
        enable();
        String key = ClientRegistrationStore.key(TARGET);
        context.getSharedPreferences(RootNotificationDelegation.STATE, 0).edit()
                .putString(key + ".identity", uid + ":" + RootNotificationDelegation.signer(context, TARGET))
                .putString(key + ".status", "CONFIGURED").commit();
        new File(context.getApplicationInfo().dataDir, "shared_prefs").mkdirs();
        new File(context.getApplicationInfo().dataDir + "/shared_prefs", key + ".xml").createNewFile();
        var calls = new AtomicInteger();
        RootNotificationDelegation.setEnabled(context, false, command -> {
            calls.incrementAndGet(); return "REVOKED";
        }).get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(1, calls.get());
    }

    @Test public void disablingWithoutTrackedGrantsNeverRequestsRoot() throws Exception {
        RootNotificationDelegation.setEnabled(context, false, command -> {
            fail("No tracked delegation"); return "ERROR";
        }).get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertFalse(RootNotificationDelegation.enabled(context));
    }

    @Test public void deniedRevocationIsVisibleAndCanBeRetriedWhileDisabled() throws Exception {
        enable();
        RootNotificationDelegation.configure(context, TARGET, false, this::grant);
        var state = context.getSharedPreferences(RootNotificationDelegation.STATE, 0);
        RootNotificationDelegation.setEnabled(context, false, command -> "ROOT_UNAVAILABLE")
                .get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals("REVOKE_FAILED", state.getString("last_status", ""));
        assertTrue(RootNotificationDelegation.summary(context).contains("重试撤销"));
        RootNotificationDelegation.setEnabled(context, false, command -> "REVOKED")
                .get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals("DISABLED", state.getString("last_status", ""));
    }

    @Test public void failedRevocationRemainsPendingAcrossRecoveryAttempts() throws Exception {
        enable();
        RootNotificationDelegation.configure(context, TARGET, false, this::grant);
        String key = ClientRegistrationStore.key(TARGET);
        var state = context.getSharedPreferences(RootNotificationDelegation.STATE, 0);
        var calls = new AtomicInteger();
        RootNotificationDelegation.setEnabled(context, false, command -> {
            calls.incrementAndGet(); return "ROOT_UNAVAILABLE";
        }).get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(1, calls.get());
        assertFalse(RootNotificationDelegation.enabled(context));
        assertTrue("a failed revoke must survive process restart", state.getBoolean("revoke_pending", false));
        assertEquals("REVOKE_FAILED", state.getString("last_status", ""));
        assertEquals("CONFIGURED", state.getString(key + ".status", ""));
        RootNotificationDelegation.revokeAll(context, command -> {
            calls.incrementAndGet(); return "REVOKED";
        });
        assertEquals(2, calls.get());
        assertFalse(state.getBoolean("revoke_pending", true));
        assertEquals("DISABLED", state.getString("last_status", ""));
        assertFalse(state.contains(key + ".status"));
    }

    @Test public void disablingRejectsReinstalledIdentityAndNeverInvokesRootForIt() throws Exception {
        enable();
        RootNotificationDelegation.configure(context, TARGET, false, this::grant);
        install(uid + 1, "different-signer");
        RootNotificationDelegation.setEnabled(context, false, command -> {
            fail("Changed identity"); return "ERROR";
        }).get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals("REVOKE_FAILED", context.getSharedPreferences(RootNotificationDelegation.STATE, 0)
                .getString("last_status", ""));
        assertEquals("SIGNER_CHANGED", context.getSharedPreferences(RootNotificationDelegation.STATE, 0)
                .getString(ClientRegistrationStore.key(TARGET) + ".revoke_status", ""));
    }

    @Test public void helperRevokesOnlyThisProviderAndPreservesDisabledChannels() throws Exception {
        var client = context.createPackageContext(TARGET, 0);
        var manager = client.getSystemService(NotificationManager.class);
        String signer = RootNotificationDelegation.signer(context, TARGET);
        manager.setNotificationDelegate("synthetic.other.delegate");
        assertEquals("OTHER_DELEGATE", NotificationDelegateCommand.revoke(services(client), TARGET, uid,
                context.getApplicationInfo().uid, signer));
        assertEquals("synthetic.other.delegate", manager.getNotificationDelegate());
        manager.setNotificationDelegate(context.getPackageName());
        var channel = new NotificationChannel("messages", "Messages", NotificationManager.IMPORTANCE_NONE);
        channel.setSound(null, null);
        manager.createNotificationChannel(channel);
        Shadows.shadowOf(manager).setNotificationsEnabled(false);
        assertEquals("SIGNER_CHANGED", NotificationDelegateCommand.revoke(services(client), TARGET, uid,
                context.getApplicationInfo().uid, "00"));
        assertEquals("UID_MISMATCH", NotificationDelegateCommand.revoke(services(client), TARGET, uid + 100000,
                context.getApplicationInfo().uid, signer));
        assertEquals(context.getPackageName(), manager.getNotificationDelegate());
        assertEquals("REVOKED", NotificationDelegateCommand.revoke(services(client), TARGET, uid,
                context.getApplicationInfo().uid, signer));
        assertNull(manager.getNotificationDelegate());
        assertFalse(manager.areNotificationsEnabled());
        assertEquals(0, manager.getNotificationChannel("messages").getImportance());
        assertNull(manager.getNotificationChannel("messages").getSound());
        assertEquals("NOT_DELEGATED", NotificationDelegateCommand.revoke(services(client), TARGET, uid,
                context.getApplicationInfo().uid, signer));
    }

    @Test public void reenablingCanConfigureAgainAfterSuccessfulRevocation() throws Exception {
        enable();
        RootNotificationDelegation.configure(context, TARGET, false, this::grant);
        var registration = ClientRegistrationStore.state(context, TARGET).getAll();
        var client = context.createPackageContext(TARGET, 0);
        var targetManager = client.getSystemService(NotificationManager.class);
        targetManager.setNotificationDelegate(context.getPackageName());
        var providerManager = context.getSystemService(NotificationManager.class);
        String key = ClientRegistrationStore.key(TARGET);
        var state = context.getSharedPreferences(RootNotificationDelegation.STATE, 0);
        state.edit().putString(key + ".channel.IM.status", "CONFIGURED")
                .putInt(key + ".channel.IM.attempt_count", 3)
                .putLong(key + ".channel.IM.next_retry_at", Long.MAX_VALUE).commit();
        var revocations = new AtomicInteger();

        // Exercise the actual disable path with a simulated platform revoke.
        RootNotificationDelegation.setEnabled(context, false, command -> {
            assertTrue(command.contains("REVOKE"));
            revocations.incrementAndGet();
            var result = NotificationDelegateCommand.revoke(services(client), TARGET, uid,
                    context.getApplicationInfo().uid, RootNotificationDelegation.signer(context, TARGET));
            Shadows.shadowOf(providerManager).setCanNotifyAsPackage(TARGET, false);
            return result;
        }).get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(1, revocations.get());
        assertFalse(RootNotificationDelegation.enabled(context));
        assertNull(targetManager.getNotificationDelegate());
        assertFalse(providerManager.canNotifyAsPackage(TARGET));
        assertEquals("DISABLED", state.getString("last_status", ""));
        assertFalse(state.contains(key + ".channel.IM.status"));

        // Re-enable through the same opt-in/reconcile(true) path used by the switch,
        // rather than setting preferences manually or invoking configure directly.
        var grants = new AtomicInteger();
        RootNotificationDelegation.setEnabled(context, true, command -> {
            assertTrue(RootNotificationDelegation.enabled(context));
            assertTrue(command.contains(TARGET));
            assertFalse(command.contains("REVOKE"));
            grants.incrementAndGet();
            var result = NotificationDelegateCommand.configure(services(client), TARGET, uid,
                    context.getApplicationInfo().uid, RootNotificationDelegation.signer(context, TARGET));
            Shadows.shadowOf(providerManager).setCanNotifyAsPackage(TARGET, true);
            return result;
        }).get(5, java.util.concurrent.TimeUnit.SECONDS);
        java.util.concurrent.ExecutorService worker = ReflectionHelpers.getStaticField(
                RootNotificationDelegation.class, "WORKER");
        worker.submit(() -> {}).get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(1, grants.get());
        assertEquals("CONFIGURED", status());
        assertTrue(providerManager.canNotifyAsPackage(TARGET));
        assertEquals(context.getPackageName(), targetManager.getNotificationDelegate());
        assertFalse(state.getBoolean("revoke_pending", true));
        assertFalse(state.contains(key + ".channel.IM.attempt_count"));
        assertFalse(state.contains(key + ".channel.IM.next_retry_at"));
        assertEquals(registration, ClientRegistrationStore.state(context, TARGET).getAll());
    }

    @Test public void disableCleanupRunsAfterAlreadyRunningGrant() throws Exception {
        enable();
        RootNotificationDelegation.configure(context, TARGET, false, this::grant);
        var client = context.createPackageContext(TARGET, 0);
        var manager = client.getSystemService(NotificationManager.class);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var finish = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService worker = ReflectionHelpers.getStaticField(
                RootNotificationDelegation.class, "WORKER");
        var grant = java.util.concurrent.CompletableFuture.runAsync(() -> {
            entered.countDown();
            try {
                if (!finish.await(5, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("grant timeout");
                manager.setNotificationDelegate(context.getPackageName());
            } catch (InterruptedException interrupted) { throw new AssertionError(interrupted); }
        }, worker);
        try {
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS));
            var disabled = RootNotificationDelegation.setEnabled(context, false, command -> {
                assertTrue(grant.isDone());
                return NotificationDelegateCommand.revoke(services(client), TARGET, uid, context.getApplicationInfo().uid,
                        RootNotificationDelegation.signer(context, TARGET));
            });
            finish.countDown();
            disabled.get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertNull(manager.getNotificationDelegate());
        } finally { finish.countDown(); }
    }

    @Test public void pendingCleanupFromPreviousProcessDoesNotRequireServiceEnabled() throws Exception {
        enable();
        RootNotificationDelegation.configure(context, TARGET, false, this::grant);
        context.getSharedPreferences(RootNotificationDelegation.STATE, 0).edit()
                .putBoolean("enabled", false).putBoolean("revoke_pending", true).commit();
        context.getSharedPreferences(ReleaseServiceController.STATE, 0).edit().putBoolean("enabled", false).commit();
        var calls = new AtomicInteger();
        RootNotificationDelegation.revokeAll(context, command -> { calls.incrementAndGet(); return "REVOKED"; });
        assertEquals(1, calls.get());
        assertFalse(context.getSharedPreferences(RootNotificationDelegation.STATE, 0).getBoolean("revoke_pending", true));
        assertFalse(context.getSharedPreferences(ReleaseServiceController.STATE, 0).getBoolean("enabled", true));
    }
}
