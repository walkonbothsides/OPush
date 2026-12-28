package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.Context;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.ArrayDeque;
import org.junit.Test;
import org.junit.Before;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class NotificationForwardingTest {
    private Context context;
    private final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    private final ArrayList<String> sent = new ArrayList<>();
    private final NotificationForwarding.TokenVault vault = new NotificationForwarding.TokenVault() {
        public String seal(String token) { return "sealed-fixture"; }
        public String open(String ciphertext) { assertEquals("sealed-fixture", ciphertext); return "tk_fixture"; }
    };

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("notification_forwarding", 0).edit().clear().commit();
    }

    private NotificationForwarding engine() {
        return new NotificationForwarding(queue::add, (server, topic, token, title, body) -> {
            sent.add(String.join("|", server, topic, token, title, body));
            return true;
        }, vault);
    }

    @Test public void onlyExplicitlyEnabledValidConfigurationCanForward() {
        var engine = engine();
        assertFalse(NotificationForwarding.settings(context).enabled());
        assertThrows(IllegalArgumentException.class, () -> NotificationForwarding.setEnabled(context, true));
        engine.enqueue(context, "synthetic.app", "title", "body");
        assertTrue(queue.isEmpty());
        NotificationForwarding.save(context, "https://ntfy.example.com:8443", "subject_1", "", false, vault);
        assertFalse(NotificationForwarding.settings(context).enabled());
        NotificationForwarding.setEnabled(context, true);
        engine.enqueue(context, "synthetic.app", "title", "body");
        engine.enqueue(context, "io.heckel.ntfy", "loop", "body");
        engine.enqueue(context, context.getPackageName(), "self", "body");
        assertEquals(1, queue.size());
        assertTrue(sent.isEmpty());
        queue.remove().run();
        assertEquals(1, sent.size());
        assertTrue(sent.get(0).endsWith("[synthetic.app] title|body"));
        assertTrue(sent.get(0).startsWith("https://ntfy.example.com:8443/|subject_1||"));
        assertEquals("已转发", NotificationForwarding.settings(context).status());
    }

    @Test public void disablingAndEditingInvalidatePendingItemsAndNeverReuseTokenOnAnotherHost() {
        var engine = engine();
        NotificationForwarding.save(context, "https://one.example.com", "topic", "tk_fixture", false, vault);
        assertTrue(NotificationForwarding.settings(context).hasToken());
        assertFalse(context.getSharedPreferences("notification_forwarding", 0).getAll().toString().contains("tk_fixture"));
        NotificationForwarding.setEnabled(context, true);
        engine.enqueue(context, "synthetic.app", "title", "body");
        NotificationForwarding.setEnabled(context, false);
        NotificationForwarding.setEnabled(context, true);
        queue.remove().run();
        assertTrue(sent.isEmpty());
        engine.enqueue(context, "synthetic.app", "title", "body");
        NotificationForwarding.save(context, "https://ONE.example.com:443/", "new-topic", "", false, vault);
        assertTrue(NotificationForwarding.settings(context).hasToken());
        assertFalse(NotificationForwarding.settings(context).enabled());
        NotificationForwarding.setEnabled(context, true);
        queue.remove().run();
        assertTrue(sent.isEmpty());
        engine.enqueue(context, "synthetic.app", "title", "body");
        queue.remove().run();
        assertTrue(sent.get(0).contains("|new-topic|tk_fixture|"));
        NotificationForwarding.save(context, "https://two.example.com", "new-topic", "", false, vault);
        assertFalse(NotificationForwarding.settings(context).hasToken());
        assertFalse(NotificationForwarding.settings(context).enabled());
    }

    @Test public void invalidInputsAndVaultFailurePreserveConfigurationAndLimitUnicodePayload() {
        NotificationForwarding.save(context, "https://one.example.com", "topic", "", false, vault);
        var before = NotificationForwarding.settings(context);
        for (String invalid : new String[]{"http://one.example.com", "https://user@one.example.com",
                "https://one.example.com/topic", "https://one.example.com/?secret=x",
                "https://one.example.com/#fragment", "https://one.example.com:65536"})
            assertThrows(IllegalArgumentException.class, () -> NotificationForwarding.save(context, invalid, "topic", "", false, vault));
        assertThrows(IllegalArgumentException.class, () -> NotificationForwarding.save(context,
                "https://one.example.com", "not/a/topic", "", false, vault));
        assertThrows(IllegalStateException.class, () -> NotificationForwarding.save(context,
                "https://one.example.com", "new", "token", false, new NotificationForwarding.TokenVault() {
                    public String seal(String token) throws Exception { throw new Exception("secret fixture"); }
                    public String open(String ciphertext) { return ""; }
                }));
        assertEquals(before, NotificationForwarding.settings(context));
        String value = NotificationForwarding.utf8("😀".repeat(1200), 4095);
        assertEquals(4092, value.getBytes(StandardCharsets.UTF_8).length);
        assertEquals(1023, value.codePointCount(0, value.length()));
    }

    @Test public void publishUsesNtfyJsonAtHttpsRootAndNoRedirectOrResponseBody() throws Exception {
        String server = "https://ntfy.example.com:8443";
        var connections = new ArrayList<FakeConnection>();
        NotificationForwarding.ConnectionFactory factory = url -> {
            assertEquals(server + "/", url.toString());
            var connection = new FakeConnection(url, connections.isEmpty() ? 202 : 302);
            connections.add(connection);
            return connection;
        };
        String title = "合成标题";
        String body = "合成内容\n😀";
        assertTrue(NotificationForwarding.publish(server, "synthetic-topic", "tk_fixture", title, body, factory));
        assertFalse(NotificationForwarding.publish(server, "synthetic-topic", "", title, body, factory));
        assertEquals(2, connections.size());
        for (var connection : connections) {
            assertEquals("POST", connection.getRequestMethod());
            assertEquals("application/json; charset=UTF-8", connection.getRequestProperty("Content-Type"));
            assertEquals(5000, connection.getConnectTimeout());
            assertEquals(5000, connection.getReadTimeout());
            assertTrue(connection.getDoOutput());
            assertFalse(connection.getInstanceFollowRedirects());
            assertFalse(connection.getUseCaches());
            assertTrue(connection.disconnected);
            var json = new org.json.JSONObject(connection.bytes.toString(StandardCharsets.UTF_8.name()));
            assertEquals("synthetic-topic", json.getString("topic"));
            assertEquals(title, json.getString("title"));
            assertEquals(body, json.getString("message"));
        }
        assertEquals("Bearer tk_fixture", connections.get(0).getRequestProperty("Authorization"));
        assertNull(connections.get(1).getRequestProperty("Authorization"));
    }

    private static final class FakeConnection extends javax.net.ssl.HttpsURLConnection {
        final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        final int response;
        boolean disconnected;

        FakeConnection(java.net.URL url, int response) { super(url); this.response = response; }
        @Override public java.io.OutputStream getOutputStream() { return bytes; }
        @Override public java.io.InputStream getInputStream() { throw new AssertionError("response body must not be read"); }
        @Override public java.io.InputStream getErrorStream() { throw new AssertionError("error body must not be read"); }
        @Override public int getResponseCode() { return response; }
        @Override public void disconnect() { disconnected = true; }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() { throw new AssertionError("fake transport must not connect"); }
        @Override public String getCipherSuite() { return "synthetic"; }
        @Override public java.security.cert.Certificate[] getLocalCertificates() { return null; }
        @Override public java.security.cert.Certificate[] getServerCertificates() { return null; }
    }

    @Test public void queueRejectionNeverWaitsForSettingsTokenSave() throws Exception {
        NotificationForwarding.save(context, "https://one.example.com", "topic", "", false, vault);
        NotificationForwarding.setEnabled(context, true);
        var rejected = new NotificationForwarding(action -> {
            throw new java.util.concurrent.RejectedExecutionException();
        }, (server, topic, token, title, body) -> {
            throw new AssertionError("no transport for rejected items");
        }, vault);
        rejected.enqueue(context, "synthetic.app", "title", "body");
        assertEquals("队列已满", NotificationForwarding.settings(context).status());

        var started = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var save = pool.submit(() -> NotificationForwarding.save(context, "https://one.example.com",
                    "new-topic", "tk_fixture", false, new NotificationForwarding.TokenVault() {
                        public String seal(String token) throws Exception {
                            started.countDown();
                            if (!release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                                throw new IllegalStateException("test did not release token save");
                            return "sealed-fixture";
                        }
                        public String open(String ciphertext) { return "tk_fixture"; }
                    }));
            assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS));
            var receipt = pool.submit(() -> rejected.enqueue(context, "synthetic.app", "title", "body"));
            // The earlier save still owns the config lock; enqueue must return.
            receipt.get(2, java.util.concurrent.TimeUnit.SECONDS);
            assertFalse(save.isDone());
            release.countDown();
            save.get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertFalse(NotificationForwarding.settings(context).enabled());
            assertEquals("new-topic", NotificationForwarding.settings(context).topic());
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test public void masterRequiresConfiguredSelectedProviderAndSavingDisablesIt() {
        assertEquals(NotificationForwarding.NTFY_ID, NotificationForwarding.selectedChannel(context));
        assertFalse(NotificationForwarding.masterEnabled(context));
        assertEquals("未配置", NotificationForwarding.status(context));
        assertThrows(IllegalArgumentException.class, () ->
                NotificationForwarding.setMasterEnabled(context, true));
        assertThrows(IllegalArgumentException.class, () ->
                NotificationForwarding.save(context, "https://ntfy.sh", "", "", false, vault));
        assertFalse(NotificationForwarding.masterEnabled(context));
        assertFalse(NotificationForwarding.settings(context).configured());
        engine().enqueue(context, "synthetic.app", "title", "body");
        assertTrue(queue.isEmpty());
        NotificationForwarding.save(context, "https://one.example.com", "topic", "tk_fixture", false, vault);
        assertFalse(NotificationForwarding.masterEnabled(context));
        assertEquals("已关闭", NotificationForwarding.status(context));
        NotificationForwarding.setMasterEnabled(context, true);
        assertTrue(NotificationForwarding.settings(context).enabled());
        assertEquals("已开启", NotificationForwarding.status(context));
        var channel = NotificationForwarding.channels(context).get(0);
        assertEquals(NotificationForwarding.NTFY_ID, channel.id());
        assertEquals("ntfy", channel.displayName());
        assertTrue(channel.enabled());
        assertTrue(channel.configured());
        NotificationForwarding.save(context, "https://one.example.com", "changed", "", false, vault);
        assertFalse(NotificationForwarding.masterEnabled(context));
        assertFalse(NotificationForwarding.settings(context).enabled());
        assertTrue(NotificationForwarding.settings(context).hasToken());
    }

    @Test public void legacyConfigurationMigratesWithoutEnablingDisabledChannelOrChangingCiphertext() {
        var prefs = context.getSharedPreferences("notification_forwarding", 0);
        for (boolean oldMaster : new boolean[]{false, true}) {
            for (Boolean oldChannel : new Boolean[]{null, false, true}) {
                var edit = prefs.edit().clear().putBoolean("enabled", oldMaster)
                        .putString("server", "https://one.example.com/")
                        .putString("topic", "topic").putString("token", "sealed-fixture")
                        .putLong("revision", 9L);
                if (oldChannel != null) edit.putBoolean("ntfy_enabled", oldChannel);
                edit.commit();
                boolean expected = oldMaster && (oldChannel == null || oldChannel);
                assertEquals(expected, NotificationForwarding.masterEnabled(context));
                assertEquals(expected, NotificationForwarding.settings(context).enabled());
                var engine = engine();
                engine.enqueue(context, "synthetic.app", "title", "body");
                assertEquals(expected ? 1 : 0, queue.size());
                queue.clear();
                // Selecting the already selected default materializes the same
                // effective state, not the old raw master switch.
                NotificationForwarding.selectChannel(context, NotificationForwarding.NTFY_ID);
                assertEquals(expected, NotificationForwarding.masterEnabled(context));
                assertFalse(prefs.contains("ntfy_enabled"));
                NotificationForwarding.setMasterEnabled(context, false);
                NotificationForwarding.setMasterEnabled(context, true);
                assertTrue(NotificationForwarding.settings(context).enabled());
                assertEquals("sealed-fixture", prefs.getString("token", ""));
                assertEquals(11L, NotificationForwarding.masterRevision(context));
            }
        }
    }

    @Test public void selectedProviderOnlyAndSwitchInvalidatesQueuedNotifications() {
        var calls = new ArrayList<String>();
        String ntfy = NotificationForwarding.NTFY_ID;
        java.util.List<NotificationForwarding.Provider> providers = java.util.List.of(
                fakeProvider(ntfy, true, calls, false),
                fakeProvider("other", true, calls, false),
                fakeProvider("broken", true, calls, true),
                fakeProvider("unconfigured", false, calls, false));
        NotificationForwarding.save(context, "https://one.example.com", "topic", "tk_fixture", false, vault);
        NotificationForwarding.setMasterEnabled(context, true);
        var engine = engine();
        engine.enqueue(context, "synthetic.app", "title", "old NTFY");
        long revision = NotificationForwarding.masterRevision(context);
        NotificationForwarding.dispatch(context, "synthetic.app", "title", "body", providers);
        assertEquals(java.util.List.of(ntfy), calls);

        NotificationForwarding.selectChannel(context, "other", providers);
        assertEquals("other", NotificationForwarding.selectedChannel(context));
        assertFalse(NotificationForwarding.settings(context).enabled());
        assertEquals(revision + 1, NotificationForwarding.masterRevision(context));
        NotificationForwarding.dispatch(context, "synthetic.app", "title", "body", providers);
        assertEquals(1, calls.size()); // switching never implicitly enables a destination
        NotificationForwarding.setMasterEnabled(context, true, providers);
        NotificationForwarding.dispatch(context, "synthetic.app", "title", "body", providers);
        assertEquals(java.util.List.of(ntfy, "other"), calls);
        // Editing unselected NTFY config preserves the active other provider.
        NotificationForwarding.save(context, "https://one.example.com", "changed", "", false, vault);
        NotificationForwarding.dispatch(context, "synthetic.app", "title", "body", providers);
        assertEquals(java.util.List.of(ntfy, "other", "other"), calls);
        NotificationForwarding.selectChannel(context, "broken", providers);
        NotificationForwarding.setMasterEnabled(context, true, providers);
        NotificationForwarding.dispatch(context, "synthetic.app", "title", "body", providers);
        assertEquals(java.util.List.of(ntfy, "other", "other", "broken"), calls); // no fallback
        assertThrows(IllegalArgumentException.class, () ->
                NotificationForwarding.selectChannel(context, "unknown", providers));
        assertEquals("broken", NotificationForwarding.selectedChannel(context));
        NotificationForwarding.selectChannel(context, "unconfigured", providers);
        assertThrows(IllegalArgumentException.class, () ->
                NotificationForwarding.setMasterEnabled(context, true, providers));
        NotificationForwarding.selectChannel(context, ntfy, providers);
        NotificationForwarding.setMasterEnabled(context, true);
        queue.remove().run();
        assertTrue(sent.isEmpty());
        engine.enqueue(context, "synthetic.app", "title", "new NTFY");
        queue.remove().run();
        assertEquals(1, sent.size());
        assertTrue(sent.get(0).contains("|changed|tk_fixture|"));
    }

    private static NotificationForwarding.Provider fakeProvider(String id, boolean configured,
            ArrayList<String> calls, boolean fail) {
        return new NotificationForwarding.Provider() {
            public String id() { return id; }
            public NotificationForwarding.Channel channel(Context context) {
                // All configured test providers claim enabled to exercise the
                // dispatcher selection check, independent of their local state.
                return new NotificationForwarding.Channel(id, id, true, configured, "");
            }
            public void enqueue(Context context, String app, String title, String body) {
                calls.add(id);
                if (fail) throw new java.util.concurrent.RejectedExecutionException();
            }
        };
    }

    @Test public void transportFailureIsAttemptedOnlyOnceAndReportsFixedStatus() {
        NotificationForwarding.save(context, "https://one.example.com", "topic", "", false, vault);
        NotificationForwarding.setEnabled(context, true);
        var engine = new NotificationForwarding(queue::add, (server, topic, token, title, body) -> {
            sent.add(body); throw new java.io.IOException("synthetic sensitive body");
        }, vault);
        engine.enqueue(context, "synthetic.app", "title", "body");
        queue.remove().run();
        assertEquals(1, sent.size());
        assertTrue(queue.isEmpty());
        assertEquals("转发失败", NotificationForwarding.settings(context).status());
    }
}
