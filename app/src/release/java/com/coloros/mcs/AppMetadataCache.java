package com.coloros.mcs;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;

/** Activity-owned package metadata inventory. All bookkeeping and callbacks are on the main thread. */
final class AppMetadataCache implements AutoCloseable {
    record Metadata(String label, Set<SupportedPushApps.Provider> providers,
                    long versionCode, long lastUpdateTime) {
        Metadata { providers = Set.copyOf(providers); }
    }

    private final Map<String, Metadata> entries = new HashMap<>();
    private final Map<String, Long> requested = new HashMap<>();
    private final Set<String> running = new HashSet<>();
    private final ExecutorService worker;
    private final Consumer<Runnable> dispatch;
    private final Function<String, Metadata> load;
    private final Runnable changed;
    private Context context;
    private BroadcastReceiver receiver;
    private long generation;
    private boolean closed;

    AppMetadataCache(Context activity, Runnable changed) {
        this(Executors.newSingleThreadExecutor(), new Handler(Looper.getMainLooper())::post,
                pkg -> read(activity.getApplicationContext(), pkg), changed);
        context = activity.getApplicationContext();
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                if (intent.getData() != null) invalidate(intent.getData().getSchemeSpecificPart());
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        filter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        filter.addDataScheme("package");
        if (Build.VERSION.SDK_INT >= 33)
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
        else context.registerReceiver(receiver, filter);
    }

    // Test seam: manual executor and main dispatch permit deterministic race testing.
    AppMetadataCache(ExecutorService worker, Consumer<Runnable> dispatch,
                     Function<String, Metadata> load, Runnable changed) {
        this.worker = worker;
        this.dispatch = dispatch;
        this.load = load;
        this.changed = changed;
    }

    private static Metadata read(Context context, String pkg) {
        try {
            var pm = context.getPackageManager();
            var info = pm.getPackageInfo(pkg, SupportedPushApps.METADATA_FLAGS);
            var app = info.applicationInfo;
            if (app == null) app = pm.getApplicationInfo(pkg, 0);
            String label = pm.getApplicationLabel(app).toString();
            return new Metadata(label, SupportedPushApps.providers(info),
                    info.getLongVersionCode(), info.lastUpdateTime);
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return new Metadata(pkg, Set.of(SupportedPushApps.Provider.UNKNOWN), -1, -1);
        }
    }

    void request(Set<String> packages) {
        if (closed) return;
        entries.keySet().retainAll(packages);
        requested.keySet().retainAll(packages);
        for (String pkg : packages) {
            if (!requested.containsKey(pkg)) {
                requested.put(pkg, ++generation);
                schedule(pkg);
            }
        }
    }

    Metadata get(String pkg) { return entries.get(pkg); }

    boolean complete(Set<String> packages) {
        return entries.keySet().containsAll(packages);
    }

    void invalidate(String pkg) {
        if (closed || pkg == null || !requested.containsKey(pkg)) return;
        requested.put(pkg, ++generation);
        entries.remove(pkg); // Hide obsolete SDK tags immediately.
        schedule(pkg);
        changed.run();
    }

    private void schedule(String pkg) {
        if (closed || !running.add(pkg)) return;
        long token = requested.get(pkg);
        worker.execute(() -> {
            Metadata value = load.apply(pkg);
            dispatch.accept(() -> {
                running.remove(pkg);
                if (closed || !requested.containsKey(pkg)) return;
                if (requested.get(pkg) != token) {
                    schedule(pkg); // Newer install event supersedes this result.
                    return;
                }
                entries.put(pkg, value);
                changed.run();
            });
        });
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        if (receiver != null) context.unregisterReceiver(receiver);
        receiver = null;
        context = null;
        worker.shutdownNow();
        requested.clear();
        entries.clear();
        running.clear();
    }
}
