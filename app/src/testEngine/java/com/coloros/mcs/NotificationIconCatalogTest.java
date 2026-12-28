package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.SharedPreferences;
import com.highcapable.anip.sdk.Anip;
import com.highcapable.anip.sdk.config.AnipConfig;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import kotlin.ResultKt;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.intrinsics.IntrinsicsKt;
import kotlinx.coroutines.Job;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, shadows = NotificationIconCatalogTest.ShadowAnip.class,
        instrumentedPackages = "com.highcapable.anip.sdk")
public class NotificationIconCatalogTest {
    private Context context;
    private SharedPreferences state;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        state = context.getSharedPreferences(NotificationIconCatalog.STATE, 0);
        state.edit().clear().commit();
        ReflectionHelpers.setStaticField(NotificationIconCatalog.class, "current", null);
        ShadowAnip.entered = new CountDownLatch(1);
        ShadowAnip.pending = null;
        ShadowAnip.calls = 0;
        ShadowAnip.reloadCalls = 0;
        ShadowAnip.reloadFailure = false;
    }

    @After public void cleanup() throws Exception {
        if (ShadowAnip.pending != null) finish(Anip.FetchResult.Status.SUCCESS, "done");
        awaitIdle();
        ReflectionHelpers.setStaticField(NotificationIconCatalog.class, "current", null);
    }

    @Test public void manualRetryAfterThirtySecondsStartsDownloadDespiteAutomaticCooldown() throws Exception {
        long previousSuccess = System.currentTimeMillis() - 60_000;
        state.edit().putLong("last_success", previousSuccess)
                .putLong("last_attempt", System.currentTimeMillis() - 30_000)
                .putString("status", "update_failed").commit();
        assertTrue(NotificationIconCatalog.forceRefresh(context));
        assertTrue(ShadowAnip.entered.await(5, TimeUnit.SECONDS));
        assertEquals("updating", NotificationIconCatalog.status(context));
        assertEquals(previousSuccess, state.getLong("last_success", 0));
        finish(Anip.FetchResult.Status.SUCCESS, "updated");
        assertEquals("ready", NotificationIconCatalog.status(context));
        assertTrue(state.getLong("last_success", 0) > previousSuccess);
        assertEquals(1, ShadowAnip.calls);
    }

    @Test public void tooSoonDoesNotChangeStatusHistoryOrStartNetwork() {
        state.edit().putLong("last_attempt", System.currentTimeMillis())
                .putLong("last_success", 123L).putString("status", "ready").commit();
        assertFalse(NotificationIconCatalog.forceRefresh(context));
        assertEquals("ready", NotificationIconCatalog.status(context));
        assertEquals(123L, state.getLong("last_success", 0));
        assertEquals(0, ShadowAnip.calls);
    }

    @Test public void activeWorkerRejectsBothManualAndAutomaticRequests() throws Exception {
        assertTrue(NotificationIconCatalog.forceRefresh(context));
        assertTrue(ShadowAnip.entered.await(5, TimeUnit.SECONDS));
        state.edit().putLong("last_attempt", System.currentTimeMillis() - 30_000).commit();
        assertFalse(NotificationIconCatalog.forceRefresh(context));
        NotificationIconCatalog.start(context);
        assertFalse(NotificationIconCatalog.setProxy(context, "gh-proxy.org"));
        assertEquals("", NotificationIconCatalog.proxy(context));
        assertEquals(1, ShadowAnip.calls);
        finish(Anip.FetchResult.Status.SUCCESS, "done");
    }

    @Test public void failedDownloadPreservesSuccessAndLogsBoundedSingleLineReason() throws Exception {
        state.edit().putLong("last_success", 123L).commit();
        assertTrue(NotificationIconCatalog.forceRefresh(context));
        assertTrue(ShadowAnip.entered.await(5, TimeUnit.SECONDS));
        finish(Anip.FetchResult.Status.FAILED,
                "Release manifest request failed: HTTP 403\nhttps://example.invalid/private " + "x".repeat(300));
        assertEquals("update_failed", NotificationIconCatalog.status(context));
        assertEquals(123L, state.getLong("last_success", 0));
        String detail = state.getString("detail", "");
        assertTrue(detail.contains("HTTP 403"));
        assertFalse(detail.contains("\n"));
        assertFalse(detail.contains("example.invalid"));
        assertTrue(detail.length() <= 240);
        assertTrue(ServiceEventLog.read(context).contains(detail));
    }

    @Test public void exceptionReleasesWorkerAndRecordsStageWithoutRawExceptionMessage() throws Exception {
        assertTrue(NotificationIconCatalog.forceRefresh(context));
        assertTrue(ShadowAnip.entered.await(5, TimeUnit.SECONDS));
        ShadowAnip.pending.resumeWith(ResultKt.createFailure(
                new java.net.UnknownHostException("private-host.invalid")));
        ShadowAnip.pending = null;
        awaitIdle();
        assertEquals("update_failed", NotificationIconCatalog.status(context));
        assertEquals("fetch: UnknownHostException", state.getString("detail", ""));
        assertFalse(ServiceEventLog.read(context).contains("private-host.invalid"));
    }

    @Test public void reloadLinkageFailureIsRetryableAndPreservesHistory() throws Exception {
        state.edit().putLong("last_success", 123L).commit();
        ShadowAnip.reloadFailure = true;
        assertTrue(NotificationIconCatalog.forceRefresh(context));
        awaitIdle();
        assertEquals("update_failed", NotificationIconCatalog.status(context));
        assertEquals("reload: NoClassDefFoundError", state.getString("detail", ""));
        assertEquals(123L, state.getLong("last_success", 0));
        assertEquals(0, ShadowAnip.calls);
    }

    @Test public void newProcessReloadsCacheDuringAutomaticCooldownWithoutClaimingUpdate() throws Exception {
        state.edit().putLong("last_success", System.currentTimeMillis())
                .putLong("last_attempt", System.currentTimeMillis())
                .putString("status", "updating").commit();
        assertEquals("interrupted", NotificationIconCatalog.status(context));
        NotificationIconCatalog.start(context);
        awaitIdle();
        assertEquals("cached", NotificationIconCatalog.status(context));
        assertEquals(1, ShadowAnip.reloadCalls);
        assertEquals(0, ShadowAnip.calls);
        NotificationIconCatalog.start(context);
        assertEquals(0, ShadowAnip.calls);
    }

    @Test public void automaticRefreshRespectsFifteenMinuteRetryInterval() throws Exception {
        assertTrue(NotificationIconCatalog.forceRefresh(context));
        assertTrue(ShadowAnip.entered.await(5, TimeUnit.SECONDS));
        finish(Anip.FetchResult.Status.FAILED, "failed");
        Object catalog = ReflectionHelpers.getStaticField(NotificationIconCatalog.class, "current");
        ReflectionHelpers.setField(catalog, "lastCheck", -1_000_000L);
        state.edit().putLong("last_attempt", System.currentTimeMillis() - 30_000).commit();
        NotificationIconCatalog.start(context);
        assertEquals("update_failed", NotificationIconCatalog.status(context));
        assertEquals(1, ShadowAnip.calls);
        state.edit().putLong("last_attempt", System.currentTimeMillis() - 16 * 60_000).commit();
        ShadowAnip.entered = new CountDownLatch(1);
        NotificationIconCatalog.start(context);
        assertTrue(ShadowAnip.entered.await(5, TimeUnit.SECONDS));
        finish(Anip.FetchResult.Status.UP_TO_DATE, "up to date");
        assertEquals("ready", NotificationIconCatalog.status(context));
        assertEquals(2, ShadowAnip.calls);
    }

    @Test public void timeoutCancelsSuspendedCoroutine() throws Exception {
        var method = NotificationIconCatalog.class.getDeclaredMethod("await", Function.class, long.class);
        method.setAccessible(true);
        Job[] job = new Job[1];
        Function<Continuation<Object>, Object> suspended = continuation -> {
            job[0] = continuation.getContext().get(Job.Key);
            return IntrinsicsKt.getCOROUTINE_SUSPENDED();
        };
        try {
            method.invoke(null, suspended, 1L);
            fail("Expected timeout");
        } catch (java.lang.reflect.InvocationTargetException expected) {
            assertTrue(expected.getCause() instanceof java.util.concurrent.TimeoutException);
        }
        assertNotNull(job[0]);
        assertTrue(job[0].isCancelled());
    }

    private void finish(Anip.FetchResult.Status status, String message) throws Exception {
        Continuation<? super Anip.FetchResult> pending = ShadowAnip.pending;
        ShadowAnip.pending = null;
        pending.resumeWith(new Anip.FetchResult(message, status));
        awaitIdle();
    }

    private void awaitIdle() throws Exception {
        Object catalog = ReflectionHelpers.getStaticField(NotificationIconCatalog.class, "current");
        if (catalog == null) return;
        AtomicBoolean updating = ReflectionHelpers.getField(catalog, "updating");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (updating.get() && System.nanoTime() < deadline) Thread.sleep(5);
        assertFalse("Icon worker did not finish", updating.get());
    }

    @Implements(value = Anip.class, isInAndroidSdk = false)
    public static class ShadowAnip {
        static volatile CountDownLatch entered;
        static volatile Continuation<? super Anip.FetchResult> pending;
        static volatile int calls;
        static volatile int reloadCalls;
        static volatile boolean reloadFailure;

        private AnipConfig config;
        @Implementation protected void __constructor__(Context context, AnipConfig config) { this.config = config; }
        @Implementation protected AnipConfig getConfig() { return config; }

        @Implementation protected Object reload(Continuation<? super Boolean> continuation) {
            reloadCalls++;
            if (reloadFailure) throw new NoClassDefFoundError("test");
            return true;
        }

        @Implementation protected Object fetch(Continuation<? super Anip.FetchResult> continuation) {
            calls++;
            pending = continuation;
            entered.countDown();
            return IntrinsicsKt.getCOROUTINE_SUSPENDED();
        }
    }
}
