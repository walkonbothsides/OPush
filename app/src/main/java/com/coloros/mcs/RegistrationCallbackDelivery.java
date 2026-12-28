package com.coloros.mcs;

import android.app.BackgroundServiceStartNotAllowedException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.os.Looper;
import java.util.LinkedHashSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Bounded, explicit callback delivery. No device policy or recipient permission changes. */
final class RegistrationCallbackDelivery {
    static final long BIND_TIMEOUT_MS = 3000;

    private RegistrationCallbackDelivery() {}

    static ComponentName start(Context context, Intent encoded) throws InterruptedException {
        return start(context, encoded, stage -> {});
    }

    // Called only on the worker after the caller has authenticated the request.
    // Stages contain fixed identifiers only; they never contain Intent contents or credentials.
    static ComponentName start(Context context, Intent encoded, Consumer<String> stage)
            throws InterruptedException {
        return start(context, encoded, stage, () -> {});
    }

    static ComponentName start(Context context, Intent encoded, Consumer<String> stage, Runnable ensureIdentity)
            throws InterruptedException {
        stage.accept("RESOLVE_CALLBACK");
        ComponentName target = resolve(context, encoded);
        Intent dispatch = new Intent(encoded).setComponent(target);
        try {
            stage.accept("REVALIDATE_CLIENT");
            ensureIdentity.run();
            stage.accept("START_CALLBACK");
            try {
                return checkedStart(context, dispatch, target, stage);
            } catch (IllegalStateException denied) {
                // Retry only the framework's explicit background-start rejection. An unknown
                // IllegalStateException, null return, or wrong component has no safe retry.
                if (!backgroundDenied(denied) || Looper.myLooper() == Looper.getMainLooper())
                    throw denied;
                stage.accept("BACKGROUND_START_DENIED");
            }

            stage.accept("REVALIDATE_CALLBACK");
            verify(context, target);
            stage.accept("REVALIDATE_CLIENT");
            ensureIdentity.run();
            Intent binding = dispatch.cloneFilter();
            CountDownLatch ready = new CountDownLatch(1);
            AtomicBoolean connected = new AtomicBoolean();
            ServiceConnection connection = new ServiceConnection() {
                private void ready(ComponentName name) {
                    connected.set(target.equals(name));
                    ready.countDown();
                }
                @Override public void onServiceConnected(ComponentName name, IBinder binder) { ready(name); }
                // SDK callback services can return null; this is readiness for start only.
                @Override public void onNullBinding(ComponentName name) { ready(name); }
                @Override public void onServiceDisconnected(ComponentName name) {
                    connected.set(false);
                    ready.countDown();
                }
                @Override public void onBindingDied(ComponentName name) { onServiceDisconnected(name); }
            };
            try {
                stage.accept("BIND_CALLBACK");
                if (!context.bindService(binding, connection, Context.BIND_AUTO_CREATE)) {
                    stage.accept("CALLBACK_BIND_REFUSED");
                    throw new IllegalStateException("Callback binding refused");
                }
                if (!ready.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                    stage.accept("CALLBACK_BIND_TIMEOUT");
                    throw new IllegalStateException("Callback bind timed out");
                }
                if (!connected.get()) {
                    stage.accept("CALLBACK_BIND_DISCONNECTED");
                    throw new IllegalStateException("Callback binding disconnected");
                }
                stage.accept("REVALIDATE_CALLBACK");
                verify(context, target);
                if (!connected.get()) {
                    stage.accept("CALLBACK_BIND_DISCONNECTED");
                    throw new IllegalStateException("Callback binding disconnected");
                }
                stage.accept("REVALIDATE_CLIENT");
                ensureIdentity.run();
                stage.accept("RETRY_CALLBACK");
                // Same endpoint and payload, exactly once after the known non-enqueue denial.
                return checkedStart(context, dispatch, target, stage);
            } finally {
                try { context.unbindService(connection); }
                catch (IllegalArgumentException alreadyReleased) { }
            }
        } finally {
            dispatch.replaceExtras((android.os.Bundle) null);
        }
    }

    private static boolean backgroundDenied(IllegalStateException e) {
        if (e instanceof BackgroundServiceStartNotAllowedException) return true;
        // Some Android 12+ vendor frameworks still emit the legacy ContextImpl exception.
        String message = e.getMessage();
        return message != null && message.startsWith("Not allowed to start service ")
                && message.contains("app is in background");
    }

    private static ComponentName checkedStart(Context context, Intent dispatch, ComponentName target,
            Consumer<String> stage) {
        ComponentName actual = context.startService(dispatch);
        if (!target.equals(actual)) {
            stage.accept("CALLBACK_START_UNCONFIRMED");
            throw new IllegalStateException("Callback start unconfirmed");
        }
        stage.accept("CALLBACK_START_ACCEPTED");
        return actual;
    }

    private static ComponentName resolve(Context context, Intent encoded) {
        ComponentName explicit = encoded.getComponent();
        String recipient = encoded.getPackage();
        if (explicit != null) {
            if (recipient != null && !recipient.equals(explicit.getPackageName()))
                throw new SecurityException("Callback recipient mismatch");
            verify(context, explicit);
            return explicit;
        }
        if (recipient == null || recipient.isBlank())
            throw new SecurityException("Callback recipient missing");
        var matches = new LinkedHashSet<ComponentName>();
        for (var match : context.getPackageManager().queryIntentServices(encoded.cloneFilter(), 0)) {
            ServiceInfo info = match == null ? null : match.serviceInfo;
            if (info == null || !recipient.equals(info.packageName) || info.name == null
                    || !info.enabled || !info.exported || info.applicationInfo == null
                    || !info.applicationInfo.enabled) continue;
            matches.add(new ComponentName(info.packageName, info.name));
        }
        if (matches.size() != 1)
            throw new IllegalStateException(matches.isEmpty() ? "Callback service unavailable" : "Callback service ambiguous");
        ComponentName target = matches.iterator().next();
        verify(context, target);
        return target;
    }

    private static void verify(Context context, ComponentName target) {
        ServiceInfo info;
        try { info = context.getPackageManager().getServiceInfo(target, 0); }
        catch (PackageManager.NameNotFoundException missing) {
            throw new IllegalStateException("Callback service unavailable");
        }
        if (!target.getPackageName().equals(info.packageName)
                || !target.getClassName().equals(info.name)
                || !info.enabled || !info.exported
                || info.applicationInfo == null || !info.applicationInfo.enabled)
            throw new SecurityException("Callback endpoint not authorized");
        if (info.permission != null && !info.permission.isEmpty()
                && context.checkSelfPermission(info.permission) != PackageManager.PERMISSION_GRANTED)
            throw new SecurityException("Callback permission denied");
    }
}
