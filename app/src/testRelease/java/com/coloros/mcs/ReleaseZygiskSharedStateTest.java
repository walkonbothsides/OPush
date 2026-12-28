package com.coloros.mcs;

import static org.junit.Assert.*;
import android.app.Activity;
import android.os.Looper;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class ReleaseZygiskSharedStateTest {
    private Activity activity;
    private ExecutorService worker;
    private AtomicLong clock;
    private FakeRoot root;
    private ReleaseZygisk state;
    private static final Runnable NOOP = () -> {};
    private static final String A = "synthetic.one", B = "synthetic.two";

    @Before public void setUp() {
        activity=Robolectric.buildActivity(Activity.class).setup().get();
        worker=Executors.newSingleThreadExecutor();
        clock=new AtomicLong();
        root=new FakeRoot();
        state=new ReleaseZygisk(worker,root,clock::get);
    }

    @After public void tearDown(){worker.shutdownNow(); activity.finish();}

    private void drain() throws Exception {
        worker.submit(NOOP).get(10,TimeUnit.SECONDS);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private CountDownLatch block() {
        var gate = new CountDownLatch(1);
        worker.execute(()->{try{gate.await(10,TimeUnit.SECONDS);}
            catch(InterruptedException ignored){Thread.currentThread().interrupt();}});
        return gate;
    }

    @Test public void firstRenderAndCrossPackageSingleFlightWithStableExpiry() throws Exception {
        var gate=block();
        try {
            var first=state.rowState(activity,A,NOOP);
            assertFalse(first.enabled());
            assertEquals("正在检查 Zygisk 模块…",first.description());
            assertFalse(state.rowState(activity,B,NOOP).enabled());
            assertTrue(state.moduleState(activity,NOOP).pending());
            assertEquals(0,root.reads);
        } finally {gate.countDown();}
        drain();
        assertEquals(1,root.reads);
        assertTrue(state.rowState(activity,A,NOOP).checked());
        assertFalse(state.rowState(activity,B,NOOP).checked());
        assertTrue(state.rowState(activity,A,NOOP).enabled());
        assertEquals("1 个应用",state.moduleState(activity,NOOP).configuration().targetCount());
        for(int i=0;i<25;i++) {
            state.rowState(activity,A,NOOP);
            state.rowState(activity,B,NOOP);
            state.moduleState(activity,NOOP);
        }
        drain();assertEquals(1,root.reads);
        clock.set(ReleaseZygisk.CACHE_TTL_MS-1);
        assertTrue(state.moduleState(activity,NOOP).available());
        clock.incrementAndGet();
        gate=block();
        try {
            root.config="profile=find_n6\nspoof=off\n"+B+"\n";
            var stale = state.rowState(activity,A,NOOP);
            // The last display remains stable while verification runs, never actionable.
            assertEquals("伪装为 一加 15",stale.description());
            assertFalse(stale.enabled());
            assertFalse(state.moduleState(activity,NOOP).available());
        } finally {gate.countDown();}
        drain();
        assertEquals(2,root.reads);
        assertFalse(state.rowState(activity,A,NOOP).checked());
        assertTrue(state.rowState(activity,B,NOOP).checked());
        assertTrue(state.rowState(activity,B,NOOP).description().contains("spoof=off"));
        assertEquals(ZygiskTargetManager.Model.FIND_N6,state.moduleState(activity,NOOP).configuration().model());
    }

    @Test public void failuresClearAllActionableStateNegativeCacheAndExternalInvalidation() throws Exception {
        state.moduleState(activity,NOOP);drain();
        assertTrue(state.available());
        int reads=1;
        for(int exit:new int[]{41,42,43,48,49,50}) {
            root.problem=ZygiskTargetManager.failureForExit(exit,"");
            state.invalidate();
            assertFalse(state.moduleState(activity,NOOP).available());
            drain();
            var resolved = state.moduleState(activity,NOOP);
            assertNull(resolved.configuration());
            assertEquals(root.problem.code(),resolved.code());
            assertEquals(root.problem.userMessage(),state.rowState(activity,A,NOOP).description());
            assertFalse(state.rowState(activity,A,NOOP).enabled());
            assertFalse(state.rowState(activity,B,NOOP).checked());
            assertFalse(state.available());
            for(int i=0;i<10;i++)state.rowState(activity,B,NOOP);
            drain();assertEquals(++reads,root.reads);
        }
        root.problem=null;
        root.config="profile=unsupported\n";
        state.invalidate();state.moduleState(activity,NOOP);drain();
        assertEquals("PROFILE_UNSUPPORTED",state.moduleState(activity,NOOP).code());
        assertFalse(state.available());
        root.config="profile=oplus\nspoof=on\n";
        state.invalidate();state.moduleState(activity,NOOP);drain();
        assertTrue(state.available());
        assertEquals(reads+2,root.reads);
    }

    @Test public void transactionsUseFreshReadWriteVerifyAndPublishWithoutExtraProbe() throws Exception {
        state.moduleState(activity,NOOP);drain();
        // External changes between initial UI probe and write are preserved from a fresh read.
        root.config += B+"\ncom.example.keep|com.example.keep:remote\n";
        state.update(activity,A,false,NOOP);
        assertFalse(state.available());drain();
        assertEquals(3,root.reads);assertEquals(1,root.writes);
        assertFalse(state.rowState(activity,A,NOOP).checked());
        assertTrue(state.rowState(activity,B,NOOP).checked());
        assertTrue(root.config.contains("com.example.keep|com.example.keep:remote"));
        assertTrue(root.config.contains("rules_explicit=true"));
        assertEquals("1 个应用",state.moduleState(activity,NOOP).configuration().targetCount());
        state.updateModel(activity,ZygiskTargetManager.Model.FIND_N6,NOOP);drain();
        assertEquals(5,root.reads);assertEquals(2,root.writes);
        assertEquals(ZygiskTargetManager.Model.FIND_N6,state.moduleState(activity,NOOP).configuration().model());
        root.ignoreWrites=true;
        state.update(activity,A,true,NOOP);drain();
        assertEquals(7,root.reads);assertEquals(3,root.writes);
        assertEquals("RULE_NOT_PERSISTED",state.moduleState(activity,NOOP).code());
        assertFalse(state.rowState(activity,B,NOOP).enabled());
        assertNull(state.moduleState(activity,NOOP).configuration());
        drain();assertEquals(7,root.reads);
    }

    @Test public void invalidationDuringCheckDoesNotMakeOldResultActionable() throws Exception {
        var gate=block();
        try {
            state.moduleState(activity,NOOP);
            state.invalidate();
        } finally {gate.countDown();}
        drain();
        assertFalse(state.available());
        root.problem=ZygiskTargetManager.failureForExit(42,"");
        assertFalse(state.moduleState(activity,NOOP).available());
        drain();
        assertEquals("MODULE_MISSING",state.moduleState(activity,NOOP).code());
        assertEquals(2,root.reads);
    }

    private static final class FakeRoot implements ZygiskTargetManager.RootRunner {
        volatile String config="profile=oplus\nspoof=on\n"+A+"\n";
        volatile ZygiskTargetManager.Failure problem;
        volatile int reads,writes;
        volatile boolean ignoreWrites;
        @Override public String run(String command) throws ZygiskTargetManager.Failure {
            assertTrue(command.contains("opushProfiles=oplus,find_n6"));
            assertTrue(command.contains("$module/remove"));
            if (command.contains("cat ")) {
                reads++;
                if(problem!=null)throw problem;
                return config;
            }
            if(problem!=null)throw problem;
            writes++;
            String start="printf '%s' '";
            int from=command.indexOf(start)+start.length(), to=command.indexOf("' > \"$tmp\"",from);
            assertTrue(from>=start.length() && to>from);
            if(!ignoreWrites)config=command.substring(from,to);
            return "";
        }
    }
}