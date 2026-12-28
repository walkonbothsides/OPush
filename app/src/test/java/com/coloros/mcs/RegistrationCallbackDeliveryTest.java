package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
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
        boolean bound, bindAccepted = true, interrupted;
        int starts, binds, unbinds;
        Intent binding;

        Client() { super(RuntimeEnvironment.getApplication()); }

        @Override public ComponentName startService(Intent intent) {
            starts++;
            if (denyPermission) throw new SecurityException();
            if ((denyFirst && starts == 1) || denyRetry) throw new IllegalStateException();
            assertEquals(TARGET, intent.getComponent());
            assertEquals("private-result-sentinel", intent.getStringExtra("content"));
            if (starts > 1) assertTrue(bound);
            return TARGET;
        }

        @Override public boolean bindService(Intent intent, ServiceConnection connection, int flags) {
            binds++;
            binding = intent;
            assertEquals(Context.BIND_AUTO_CREATE, flags);
            bound = bindAccepted;
            if (interrupted) Thread.currentThread().interrupt();
            if (bound && !noCallback) {
                if (nullBinder) connection.onNullBinding(TARGET);
                else connection.onServiceConnected(TARGET, new Binder());
            }
            return bound;
        }

        @Override public void unbindService(ServiceConnection connection) {
            unbinds++;
            bound = false;
        }
    }

    private ComponentName deliver(Client client) throws Exception {
        Intent encoded = new Intent("test.REGISTRATION").setComponent(TARGET)
                .putExtra("content", "private-result-sentinel");
        FutureTask<ComponentName> attempt = new FutureTask<>(
                () -> RegistrationCallbackDelivery.start(client, encoded));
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
}
