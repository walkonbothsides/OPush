package com.coloros.mcs;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLHandshakeException;
import org.junit.Test;

public class PushHttpTest {
    private static final String CN_HOST = "short.push.heytapmobi.com";
    private static final String CN_REGISTER_URL =
            "https://short.push.heytapmobi.com/api/push/device/register/v2";
    private static final String FALLBACK_IP = "198.51.100.10";
    private static final byte[] BODY = "a=1&b=2".getBytes(StandardCharsets.UTF_8);

    @Test
    public void unknownHostBeforeWriteFallsBackToIpv4AndKeepsHostHeader() throws Exception {
        URL endpoint = new URL(CN_REGISTER_URL);
        List<FakeConnection> opened = new ArrayList<>();
        AtomicInteger writeStartedCalls = new AtomicInteger();

        HttpURLConnection result = PushHttp.postForm(
                endpoint,
                CN_HOST,
                FALLBACK_IP,
                BODY,
                url -> {
                    IOException error = opened.isEmpty() ? new UnknownHostException("dns") : null;
                    FakeConnection conn = new FakeConnection(url, error, null);
                    opened.add(conn);
                    return conn;
                },
                writeStartedCalls::incrementAndGet);

        assertEquals(2, opened.size());
        assertEquals(CN_REGISTER_URL, opened.get(0).getURL().toString());
        assertTrue(opened.get(0).disconnected);
        assertSame(opened.get(1), result);
        assertFalse(opened.get(1).disconnected);
        assertEquals("https://" + FALLBACK_IP + "/api/push/device/register/v2",
                opened.get(1).getURL().toString());
        assertEquals(CN_HOST, opened.get(1).hostHeader);
        assertArrayEquals(BODY, opened.get(1).written.toByteArray());
        assertEquals(1, writeStartedCalls.get());
    }

    @Test
    public void unknownHostAfterWriteStartedDoesNotRetry() throws Exception {
        URL endpoint = new URL(CN_REGISTER_URL);
        List<FakeConnection> opened = new ArrayList<>();
        AtomicInteger writeStartedCalls = new AtomicInteger();

        assertThrows(UnknownHostException.class, () -> PushHttp.postForm(
                endpoint,
                CN_HOST,
                FALLBACK_IP,
                BODY,
                url -> {
                    FakeConnection conn = new FakeConnection(url, null, new UnknownHostException("late"));
                    opened.add(conn);
                    return conn;
                },
                writeStartedCalls::incrementAndGet));

        assertEquals(1, opened.size());
        assertTrue(opened.get(0).disconnected);
        assertEquals(1, writeStartedCalls.get());
    }

    @Test
    public void sslHandshakeFailureDoesNotRetry() throws Exception {
        URL endpoint = new URL(CN_REGISTER_URL);
        List<FakeConnection> opened = new ArrayList<>();

        assertThrows(SSLHandshakeException.class, () -> PushHttp.postForm(
                endpoint,
                CN_HOST,
                FALLBACK_IP,
                BODY,
                url -> {
                    FakeConnection conn = new FakeConnection(url, new SSLHandshakeException("rejected"), null);
                    opened.add(conn);
                    return conn;
                },
                null));

        assertEquals(1, opened.size());
        assertTrue(opened.get(0).disconnected);
    }

    @Test
    public void emptyOrMatchingFallbackIpDoesNotRetry() throws Exception {
        URL endpoint = new URL(CN_REGISTER_URL);
        for (String fallback : new String[]{null, "", CN_HOST}) {
            List<FakeConnection> opened = new ArrayList<>();
            assertThrows(UnknownHostException.class, () -> PushHttp.postForm(
                    endpoint,
                    CN_HOST,
                    fallback,
                    BODY,
                    url -> {
                        FakeConnection conn = new FakeConnection(url, new UnknownHostException("dns"), null);
                        opened.add(conn);
                        return conn;
                    },
                    null));
            assertEquals("fallback=" + fallback, 1, opened.size());
            assertTrue(opened.get(0).disconnected);
        }
    }

    @Test
    public void nonHttpsEndpointDoesNotRetry() throws Exception {
        URL endpoint = new URL("http://short.push.heytapmobi.com/api/push/device/register/v2");
        List<FakeConnection> opened = new ArrayList<>();

        assertThrows(UnknownHostException.class, () -> PushHttp.postForm(
                endpoint,
                CN_HOST,
                FALLBACK_IP,
                BODY,
                url -> {
                    FakeConnection conn = new FakeConnection(url, new UnknownHostException("dns"), null);
                    opened.add(conn);
                    return conn;
                },
                null));

        assertEquals(1, opened.size());
        assertTrue(opened.get(0).disconnected);
    }

    private static final class FakeConnection extends HttpURLConnection {
        private final IOException openOutputError;
        private final IOException writeError;
        final ByteArrayOutputStream written = new ByteArrayOutputStream();
        String hostHeader;
        boolean disconnected;

        FakeConnection(URL url, IOException openOutputError, IOException writeError) {
            super(url);
            this.openOutputError = openOutputError;
            this.writeError = writeError;
        }

        @Override
        public void setRequestProperty(String key, String value) {
            if ("Host".equalsIgnoreCase(key)) {
                hostHeader = value;
            }
            super.setRequestProperty(key, value);
        }

        @Override
        public OutputStream getOutputStream() throws IOException {
            if (openOutputError != null) {
                throw openOutputError;
            }
            return new OutputStream() {
                @Override
                public void write(int b) throws IOException {
                    if (writeError != null) {
                        throw writeError;
                    }
                    written.write(b);
                }

                @Override
                public void write(byte[] b, int off, int len) throws IOException {
                    if (writeError != null) {
                        throw writeError;
                    }
                    written.write(b, off, len);
                }
            };
        }

        @Override public void connect() {}
        @Override public void disconnect() { disconnected = true; }
        @Override public boolean usingProxy() { return false; }
    }
}
