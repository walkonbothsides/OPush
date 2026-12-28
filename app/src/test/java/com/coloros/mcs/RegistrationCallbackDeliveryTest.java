package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.content.pm.*;
import org.robolectric.Shadows;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** Tests cleanup and dispatch, not Android's real idle exemption policy. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class RegistrationCallbackDeliveryTest {
    private static final ComponentName TARGET = new ComponentName("test.client", "test.Callback");

    private static final class Client extends ContextWrapper {
        boolean denyFirst = true, denyRetry, denyPermission, nullBinder = true, noCallback;
        boolean bound, bindAccepted = true, interrupted, unknownDenial, nullStart, wrongStart, wrongBinding;
        final java.util.List<String> stages = new java.util.ArrayList<>();
        int starts, binds, unbinds;
        Intent binding;

        Client() {
            super(RuntimeEnvironment.getApplication());
            install(true, true, null);
        }
        void install(boolean enabled, boolean exported, String permission) {
            PackageInfo packageInfo = new PackageInfo();
            packageInfo.packageName = TARGET.getPackageName();
            packageInfo.applicationInfo = new ApplicationInfo();
            packageInfo.applicationInfo.packageName = TARGET.getPackageName();
            packageInfo.applicationInfo.enabled = true;
            ServiceInfo service = new ServiceInfo();
            service.packageName = TARGET.getPackageName();
            service.name = TARGET.getClassName();
            service.applicationInfo = packageInfo.applicationInfo;
            service.enabled = enabled; service.exported = exported; service.permission = permission;
            packageInfo.services = new ServiceInfo[]{service};
            var pm = Shadows.shadowOf(getPackageManager());
            pm.installPackage(packageInfo);
            ResolveInfo resolved = new ResolveInfo(); resolved.serviceInfo = service;
            pm.addResolveInfoForIntent(new Intent("test.REGISTRATION").setPackage(TARGET.getPackageName()), resolved);
        }

        @Override public ComponentName startService(Intent intent) {
            starts++;
            if (denyPermission) throw new SecurityException();
            if (unknownDenial) throw new IllegalStateException("Unexpected error");
            if ((denyFirst && starts == 1) || denyRetry) throw new android.app.BackgroundServiceStartNotAllowedException("test denial");
            assertEquals(TARGET, intent.getComponent());
            assertEquals("private-result-sentinel", intent.getStringExtra("content"));
            if (starts > 1) assertTrue(bound);
            return nullStart ? null : wrongStart ? new ComponentName("test.other", "test.Other") : TARGET;
        }

        @Override public boolean bindService(Intent intent, ServiceConnection connection, int flags) {
            binds++;
            binding = intent;
            assertEquals(Context.BIND_AUTO_CREATE, flags);
            bound = bindAccepted;
            if (interrupted) Thread.currentThread().interrupt();
            if (bound && !noCallback) {
                if (wrongBinding) connection.onNullBinding(new ComponentName("test.other", "test.Other"));
                else if (nullBinder) connection.onNullBinding(TARGET);
                else connection.onServiceConnected(TARGET, new Binder());
            }
            return bound;
        }

        @Override public void unbindService(ServiceConnection connection) {
            unbinds++;
            bound = false;
        }
    }

    private ComponentName deliver(Client client) throws Exception { return deliver(client, false); }
    private ComponentName deliver(Client client, boolean implicit) throws Exception {
        Intent encoded = new Intent("test.REGISTRATION").setPackage(TARGET.getPackageName())
                .putExtra("content", "private-result-sentinel");
        if (!implicit) encoded.setComponent(TARGET);
        FutureTask<ComponentName> attempt = new FutureTask<>(
                () -> RegistrationCallbackDelivery.start(client, encoded, client.stages::add));
        Thread worker = new Thread(attempt);
        worker.setDaemon(true);
        worker.start();
        try { return attempt.get(5, TimeUnit.SECONDS); }
        catch (ExecutionException failure) {
            if (failure.getCause() instanceof Exception) throw (Exception) failure.getCause();
            throw new AssertionError(failure.getCause());
        }
    }

    @Test public void ordinarySuccessDoesNotBind() throws Exception {
        Client client = new Client();
        client.denyFirst = false;
        assertEquals(TARGET, deliver(client));
        assertEquals(1, client.starts);
        assertEquals(0, client.binds);
    }

    @Test public void nullAndNonNullBindingsRetryOnceAndReleaseWithoutBindingSecrets() throws Exception {
        for (boolean nullBinder : new boolean[]{true, false}) {
            Client client = new Client();
            client.nullBinder = nullBinder;
            assertEquals(TARGET, deliver(client));
            assertEquals(2, client.starts);
            assertEquals(1, client.binds);
            assertEquals(1, client.unbinds);
            assertFalse(client.bound);
            assertNull(client.binding.getExtras());
        }
    }

    @Test public void retryFailureStillReleasesBinding() {
        Client client = new Client();
        client.denyRetry = true;
        assertThrows(IllegalStateException.class, () -> deliver(client));
        assertEquals(2, client.starts);
        assertEquals(1, client.unbinds);
        assertFalse(client.bound);
    }

    @Test public void refusedBindingDoesNotAttemptDeliveryAgain() {
        Client client = new Client();
        client.bindAccepted = false;
        assertThrows(IllegalStateException.class, () -> deliver(client));
        assertEquals(1, client.starts);
        assertEquals(1, client.unbinds);
        assertFalse(client.bound);
    }

    @Test public void missingCallbackTimesOutAndReleasesBinding() {
        Client client = new Client();
        client.noCallback = true;
        assertThrows(IllegalStateException.class, () -> deliver(client));
        assertEquals(1, client.starts);
        assertEquals(1, client.unbinds);
        assertFalse(client.bound);
    }

    @Test public void interruptedWorkerStillReleasesBinding() {
        Client client = new Client();
        client.interrupted = true;
        assertThrows(InterruptedException.class, () -> deliver(client));
        assertEquals(1, client.unbinds);
        assertFalse(client.bound);
    }

    @Test public void permissionDenialDoesNotTryBinding() {
        Client client = new Client();
        client.denyPermission = true;
        assertThrows(SecurityException.class, () -> deliver(client));
        assertEquals(0, client.binds);
    }

    @Test public void packageScopedCallbackUsesSameExplicitEndpointForBothStarts() throws Exception {
        Client client = new Client();
        assertEquals(TARGET, deliver(client, true));
        assertEquals(TARGET, client.binding.getComponent());
        assertEquals(java.util.List.of("RESOLVE_CALLBACK","REVALIDATE_CLIENT","START_CALLBACK","BACKGROUND_START_DENIED",
                "REVALIDATE_CALLBACK","REVALIDATE_CLIENT","BIND_CALLBACK","REVALIDATE_CALLBACK","REVALIDATE_CLIENT","RETRY_CALLBACK","CALLBACK_START_ACCEPTED"), client.stages);
    }

    @Test public void unknownStartFailureAndUnconfirmedStartsAreNeverRepeated() {
        for (int kind = 0; kind < 3; kind++) {
            Client client = new Client();
            client.denyFirst = false;
            client.unknownDenial = kind == 0;
            client.nullStart = kind == 1;
            client.wrongStart = kind == 2;
            assertThrows(IllegalStateException.class, () -> deliver(client));
            assertEquals(1, client.starts);
            assertEquals(0, client.binds);
            assertEquals(kind == 0 ? "START_CALLBACK" : "CALLBACK_START_UNCONFIRMED",
                    client.stages.get(client.stages.size()-1));
        }
    }

    @Test public void wrongBindingNameCannotPermitRetry() {
        Client client = new Client(); client.wrongBinding = true;
        assertThrows(IllegalStateException.class, () -> deliver(client));
        assertEquals(1, client.starts);
        assertEquals(1, client.unbinds);
        assertEquals("CALLBACK_BIND_DISCONNECTED", client.stages.get(client.stages.size()-1));
    }

    @Test public void exportedEnabledAndPermissionRequiredBeforeAnyDispatch() {
        for (int kind = 0; kind < 3; kind++) {
            Client client = new Client();
            client.install(kind != 0, kind != 1, kind == 2 ? "test.permission.UNGRANTED" : null);
            assertThrows(RuntimeException.class, () -> deliver(client));
            assertEquals(0, client.starts);
            assertEquals(0, client.binds);
        }
    }
    @Test public void changedIdentityAfterBindingCannotRetry() throws Exception {
        Client client = new Client();
        Intent encoded = new Intent("test.REGISTRATION").setComponent(TARGET)
                .putExtra("content","private-result-sentinel");
        var checks = new java.util.concurrent.atomic.AtomicInteger();
        FutureTask<ComponentName> task = new FutureTask<>(() ->
                RegistrationCallbackDelivery.start(client, encoded, client.stages::add, () -> {
                    if (checks.incrementAndGet() == 3) throw new SecurityException("changed identity");
                }));
        Thread worker = new Thread(task); worker.setDaemon(true);worker.start();
        var failed = assertThrows(ExecutionException.class, () -> task.get(5, TimeUnit.SECONDS));
        assertTrue(failed.getCause() instanceof SecurityException);
        assertEquals(1,client.starts);assertEquals(1,client.unbinds);
        assertFalse(client.bound);
        assertEquals("REVALIDATE_CLIENT",client.stages.get(client.stages.size()-1));
    }
}
