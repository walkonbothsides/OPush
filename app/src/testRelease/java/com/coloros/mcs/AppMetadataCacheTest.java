package com.coloros.mcs;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Set;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class AppMetadataCacheTest {
    private static final class ManualWorker extends AbstractExecutorService {
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        boolean stopped;
        public void execute(Runnable task) { tasks.add(task); }
        public void shutdown() { stopped = true; }
        public List<Runnable> shutdownNow() {
            stopped = true;
            var remaining = new ArrayList<>(tasks);
            tasks.clear();
            return remaining;
        }
        public boolean isShutdown() { return stopped; }
        public boolean isTerminated() { return stopped && tasks.isEmpty(); }
        public boolean awaitTermination(long timeout, TimeUnit unit) { return isTerminated(); }
    }

    @Test public void dynamicUpdatesDoNotScanAndOnlyAddedPackagesLoad() {
        var worker = new ManualWorker();
        var main = new ArrayDeque<Runnable>();
        var loads = new ArrayList<String>();
        try (var cache = new AppMetadataCache(worker, main::add, pkg -> {
            loads.add(pkg);
            return new AppMetadataCache.Metadata(pkg, Set.of(SupportedPushApps.Provider.TPNS), 1, 1);
        }, () -> {})) {
            cache.request(Set.of("a"));
            worker.tasks.remove().run();
            main.remove().run();
            for (int i = 0; i < 20; i++) cache.request(Set.of("a"));
            assertTrue(worker.tasks.isEmpty());
            cache.request(Set.of("a","b"));
            worker.tasks.remove().run();
            main.remove().run();
            assertEquals(List.of("a","b"), loads);
            cache.request(Set.of("b"));
            assertNull(cache.get("a"));
            assertTrue(cache.complete(Set.of("b")));
        }
        assertTrue(worker.stopped);
    }

    @Test public void unchangedRegistrationStillRefreshesSamePackageAfterUpgrade() {
        var worker = new ManualWorker();
        var main = new ArrayDeque<Runnable>();
        var version = new AtomicInteger(1);
        var changes = new AtomicInteger();
        try (var cache = new AppMetadataCache(worker, main::add, pkg -> {
            int v = version.get();
            return new AppMetadataCache.Metadata("label"+v,
                    Set.of(v == 1 ? SupportedPushApps.Provider.TPNS : SupportedPushApps.Provider.GETUI), v, v);
        }, changes::incrementAndGet)) {
            var packages = Set.of("a");
            cache.request(packages);
            worker.tasks.remove().run(); main.remove().run();
            assertEquals("label1", cache.get("a").label());
            assertTrue(cache.complete(packages));
            version.set(2);
            cache.invalidate("a");
            assertNull(cache.get("a"));
            cache.request(packages); // unchanged clients/scopes
            worker.tasks.remove().run(); main.remove().run();
            assertEquals(2, cache.get("a").versionCode());
            assertEquals("label2", cache.get("a").label());
            assertEquals(Set.of(SupportedPushApps.Provider.GETUI), cache.get("a").providers());
            assertEquals(3, changes.get());
        }
    }

    @Test public void staleScanCannotReappearAfterInstallEventOrRemoval() {
        var worker = new ManualWorker();
        var main = new ArrayDeque<Runnable>();
        var version = new AtomicInteger(1);
        var changes = new AtomicInteger();
        try (var cache = new AppMetadataCache(worker, main::add, pkg ->
                new AppMetadataCache.Metadata(pkg, Set.of(SupportedPushApps.Provider.UNKNOWN),
                        version.get(), version.get()), changes::incrementAndGet)) {
            cache.request(Set.of("a"));
            worker.tasks.remove().run(); // version 1 result queued, not yet published
            version.set(2);
            cache.invalidate("a");
            cache.invalidate("a"); // repeated upgrade broadcasts coalesce
            main.remove().run();
            assertNull(cache.get("a"));
            assertEquals(1, worker.tasks.size());
            worker.tasks.remove().run(); main.remove().run();
            assertEquals(2, cache.get("a").versionCode());
            cache.invalidate("a");
            worker.tasks.remove().run();
            cache.request(Set.of());
            main.remove().run();
            assertNull(cache.get("a"));
            assertTrue(worker.tasks.isEmpty());
            cache.request(Set.of("a"));
            worker.tasks.remove().run();
            cache.close();
            main.remove().run(); // callback queued before close cannot publish
            assertNull(cache.get("a"));
        }
    }
}
