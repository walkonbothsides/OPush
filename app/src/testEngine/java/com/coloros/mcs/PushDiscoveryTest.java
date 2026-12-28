package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.Context;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.SSLHandshakeException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class PushDiscoveryTest {
    private final Context context = RuntimeEnvironment.getApplication();
    private final CnSessionConnection.Control control = new CnSessionConnection.Control();
    private int requests;
    private int status = 200;
    private IOException failure;
    private String response = """
            {"long.push.heytapmobi.com":[{"ip":"8.8.8.8","port":8080},
              {"ip":"8.8.8.8","port":8080},{"ip":"8.8.4.4","port":8080}],
             "short-push.heytapmobile.com":[{"ip":"push-short-us.heytapmobile.com","port":80}]}
            """;

    private PushDiscovery resolver(String code) {
        return new PushDiscovery(context, ServiceRegion.resolve(code), url -> {
            requests++;
            if (failure != null) throw failure;
            return new HttpURLConnection(url) {
                @Override public void connect() {}
                @Override public void disconnect() {}
                @Override public boolean usingProxy() { return false; }
                @Override public int getResponseCode() { return status; }
                @Override public ByteArrayInputStream getInputStream() {
                    return new ByteArrayInputStream(response.getBytes(StandardCharsets.UTF_8));
                }
            };
        });
    }

    @Test public void onlyAcceptedAddressIsReusedAndFailureForcesRefresh() throws Exception {
        var first = resolver("CN");
        var targets = first.longTargets(control);
        assertEquals(2, targets.size());
        status = 503;
        assertThrows(IOException.class, () -> resolver("CN").longTargets(control));
        first.accepted(targets.get(1));
        var next = resolver("CN");
        assertEquals(targets.get(1), next.longTargets(control).get(0));
        assertEquals(2, requests);
        next.discardLong();
        assertThrows(IOException.class, () -> resolver("CN").longTargets(control));
    }

    @Test public void staleRouteSurvivesTimeoutButNotExpiryOrCancellation() throws Exception {
        var first = resolver("CN");
        var address = first.longTargets(control).get(0);
        first.accepted(address);
        var prefs = context.getSharedPreferences("push_routes", 0);
        var entry = new JSONObject(prefs.getString("CN.long", ""));
        entry.put("saved", System.currentTimeMillis() - 120000);
        prefs.edit().putString("CN.long", entry.toString()).apply();
        failure = new java.net.SocketTimeoutException();
        assertEquals(address, resolver("CN").longTargets(control).get(0));
        assertEquals(2, requests);
        assertThrows(IOException.class, () -> resolver("US").longTargets(control));
        entry.put("valid", 60000);
        prefs.edit().putString("CN.long", entry.toString()).apply();
        assertThrows(IOException.class, () -> resolver("CN").longTargets(control));
        control.cancel("USER_STOP");
        assertThrows(java.io.InterruptedIOException.class, () -> resolver("CN").longTargets(control));
    }

    @Test public void overseasFallbackIsIsolatedEvenWithSharedDiscoveryHost() throws Exception {
        var target = resolver("US").shortTarget();
        status = 503;
        assertEquals(target.endpoint().toString(), resolver("US").shortTarget().endpoint().toString());
        assertThrows(IOException.class, () -> resolver("IN").shortTarget());
        status = 403;
        assertThrows(IOException.class, () -> resolver("US").shortTarget());
        status = 200;
        response = response.replace("push-short-us.heytapmobile.com", "invalid.example");
        assertThrows(IllegalArgumentException.class, () -> resolver("US").shortTarget());
    }

    @Test public void failedSocketIsClosedBeforeSecondAddressIsUsed() throws Exception {
        var targets = resolver("CN").longTargets(control);
        var attempts = new java.util.ArrayList<java.net.SocketAddress>();
        var opened = new java.util.ArrayList<java.net.Socket>();
        try (var connected = CnSessionConnection.connect(targets, control, () -> {
            var socket = new java.net.Socket() {
                @Override public void connect(java.net.SocketAddress endpoint, int timeout) throws IOException {
                    attempts.add(endpoint);
                    if (attempts.size() == 1) throw new java.net.ConnectException();
                    assertTrue(opened.get(0).isClosed());
                }
            };
            opened.add(socket);
            return socket;
        })) {
            assertEquals(targets, attempts);
            assertSame(opened.get(1), connected);
        }
    }

    @Test public void privateCacheCannotOverrideDiscovery() throws Exception {
        var prefs = context.getSharedPreferences("push_routes", 0);
        var invalid = new JSONObject().put("ip", "127.0.0.1").put("port", 8080)
                .put("saved", System.currentTimeMillis()).put("valid", 60000);
        prefs.edit().putString("CN.long", invalid.toString()).apply();
        assertEquals("8.8.8.8", resolver("CN").longTargets(control).get(0).getAddress().getHostAddress());
        assertFalse(prefs.contains("CN.long"));
    }

    @Test public void zeroTtlPreventsReuse() throws Exception {
        response = new JSONObject(response).put("ttl", 0).toString();
        resolver("US").shortTarget();
        failure = new UnknownHostException();
        assertThrows(UnknownHostException.class, () -> resolver("US").shortTarget());
    }

    @Test public void cnColdStartKeepsOfficialTlsHostAndRejectsHandshakeFailures() throws Exception {
        failure = new UnknownHostException();
        var target = resolver("CN").shortTarget();
        assertEquals("https://short.push.heytapmobi.com/api/push/device/register/v2",
                target.endpoint().toString());
        assertEquals(target.endpoint().getHost(), target.hostHeader());
        failure = new SSLHandshakeException("rejected");
        assertThrows(SSLHandshakeException.class, () -> resolver("CN").shortTarget());
    }
}
