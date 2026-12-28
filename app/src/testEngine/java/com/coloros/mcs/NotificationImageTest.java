package com.coloros.mcs;

import static org.junit.Assert.*;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import org.junit.Before;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class NotificationImageTest {
    @Test public void smallIconContractAcceptsAtMost96PixelsWithoutResizingOversizedSources() {
        var fitting = new NotificationImage.Result(android.graphics.Bitmap.createBitmap(96, 96,
                android.graphics.Bitmap.Config.ARGB_8888), "loaded");
        assertSame(fitting, NotificationImage.small(fitting));
        var large = new NotificationImage.Result(android.graphics.Bitmap.createBitmap(128, 64,
                android.graphics.Bitmap.Config.ARGB_8888), "loaded");
        assertEquals("too_large", NotificationImage.small(large).status());
        assertNull(NotificationImage.small(large).bitmap());
    }
    @Before public void requireRealImageData() { org.robolectric.shadows.ShadowBitmapFactory.setAllowInvalidImageData(false); }
    @Test public void validatesImageUrlsAndUpgradesLegacyHttpWithoutDroppingQuery() throws Exception {
        assertEquals("https://images.example/avatar?size=100&item=%E4%B8%AD",
                NotificationImage.imageUrl("http://images.example:80/avatar?size=100&item=%E4%B8%AD").toExternalForm());
        for (String invalid : new String[]{"file:///private/avatar", "content://test/avatar", "data:image/png,abc",
                "https://user:password@images.example/avatar", "https://images.example:8080/avatar",
                "https://images.example/avatar#fragment", "https://images.example/\nsecret", "x".repeat(8193)}) {
            assertThrows(IOException.class, () -> NotificationImage.imageUrl(invalid));
            assertEquals("invalid_url", NotificationImage.load(invalid, url -> { throw new AssertionError(); }).status());
        }
        assertEquals("absent", NotificationImage.load("", url -> { throw new AssertionError(); }).status());
    }

    @Test public void decodesRealPngAndDownsamplesBeforeAllocatingLargeBitmap() throws Exception {
        var result = NotificationImage.decode(png(1024, 512));
        assertEquals("loaded", result.status());
        assertEquals(256, result.bitmap().getWidth()); assertEquals(128, result.bitmap().getHeight());
        assertEquals("bad_image", NotificationImage.decode(new byte[]{1, 2, 3}).status());
        assertEquals("too_large", NotificationImage.decode(new byte[NotificationImage.MAX_BYTES + 1]).status());
        assertEquals("too_large", NotificationImage.decode(png(8193, 1)).status());
    }

    @Test public void followsBoundedValidatedRedirectAndClosesEveryConnection() throws Exception {
        var seen = new ArrayList<FakeConnection>();
        var result = NotificationImage.load("http://images.example/avatar", url -> {
            var connection = new FakeConnection(url, seen.isEmpty() ? 302 : 200, png(32, 32));
            connection.location = "/final?size=100"; seen.add(connection); return connection;
        });
        assertEquals("loaded", result.status()); assertEquals(2, seen.size());
        assertEquals("https://images.example/final?size=100", seen.get(1).getURL().toExternalForm());
        for (var connection : seen) {
            assertTrue(connection.closed); assertFalse(connection.getInstanceFollowRedirects());
            assertFalse(connection.getUseCaches()); assertTrue(connection.getReadTimeout() > 0);
            assertEquals("identity", connection.getRequestProperty("Accept-Encoding"));
        }
    }

    @Test public void boundsRedirectsAndRejectsRedirectIntoLocalFileOrCredentials() {
        for (String location : new String[]{"file:///private/avatar", "https://user:secret@images.example/a", "/loop"}) {
            var seen = new ArrayList<FakeConnection>();
            var result = NotificationImage.load("https://images.example/a", url -> {
                var connection = new FakeConnection(url, 302, new byte[0]); connection.location = location;
                seen.add(connection); return connection;
            });
            assertNull(result.bitmap()); assertEquals("unavailable", result.status());
            assertTrue(seen.size() <= 4); assertTrue(seen.stream().allMatch(c -> c.closed));
        }
    }

    @Test public void oversizeAdvertisedOrStreamedDataAndHttpFailuresFallBack() {
        var advertised = new FakeConnection(url(), 200, new byte[0]);
        advertised.length = NotificationImage.MAX_BYTES + 1;
        assertEquals("too_large", NotificationImage.load(url().toString(), u -> advertised).status());
        assertFalse(advertised.inputOpened); assertTrue(advertised.closed);
        var streamed = new FakeConnection(url(), 200, new byte[NotificationImage.MAX_BYTES + 1]);
        assertEquals("too_large", NotificationImage.load(url().toString(), u -> streamed).status());
        assertTrue(streamed.closed);
        assertEquals("bad_image", NotificationImage.load(url().toString(), u -> new FakeConnection(u, 200, new byte[]{1})).status());
        assertEquals("unavailable", NotificationImage.load(url().toString(), u -> new FakeConnection(u, 404, new byte[0])).status());
        assertEquals("unavailable", NotificationImage.load(url().toString(), u -> { throw new IOException("synthetic"); }).status());
    }

    @Test public void totalWaitIsBoundedAndTimedOutWorkIsInterrupted() throws Exception {
        var interrupted = new AtomicBoolean(); long start = System.nanoTime();
        var result = NotificationImage.load(url().toString(), u -> {
            try { Thread.sleep(15000); }
            catch (InterruptedException cancelled) { interrupted.set(true); throw new IOException("synthetic"); }
            throw new AssertionError("not cancelled");
        });
        assertEquals("timeout", result.status()); assertNull(result.bitmap());
        assertTrue(java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < NotificationImage.TIMEOUT_MS + 2000);
        for (int i = 0; !interrupted.get() && i < 100; i++) Thread.sleep(10);
        assertTrue(interrupted.get());
    }

    @Test public void imagePairUsesOneDeadlineAndKeepsFastIconWhenLogoTimesOut() throws Exception {
        var entered = new java.util.concurrent.CountDownLatch(2);
        var interrupted = new AtomicBoolean();
        long start = System.nanoTime();
        var pair = NotificationImage.pair("https://images.example/slow", "https://images.example/fast", url -> {
            entered.countDown();
            try {
                if (!entered.await(2, java.util.concurrent.TimeUnit.SECONDS))
                    throw new IOException("not concurrent");
                if (url.getPath().equals("/slow")) Thread.sleep(15000);
            } catch (InterruptedException cancelled) {
                interrupted.set(true);
                throw new IOException(cancelled);
            }
            return new FakeConnection(url, 200, png(32, 32));
        });
        assertEquals("timeout", pair.large().status());
        assertEquals("loaded", pair.small().status());
        assertTrue(java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
                < NotificationImage.TIMEOUT_MS + 2000);
        for (int i = 0; !interrupted.get() && i < 100; i++) Thread.sleep(10);
        assertTrue(interrupted.get());
    }

    @Test public void identicalImageUrlsAreFetchedExactlyOnce() throws Exception {
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        var pair = NotificationImage.pair("https://images.example/same", "https://images.example/same", url -> {
            requests.incrementAndGet();
            return new FakeConnection(url, 200, png(32, 32));
        });
        assertEquals(1, requests.get());
        assertEquals("loaded", pair.large().status());
        assertSame(pair.large(), pair.small());
    }

    @Test public void privateAddressesCannotBeFetched() {
        for (String address : new String[]{"127.0.0.1", "10.0.0.1", "169.254.169.254", "[::1]", "[fd00::1]"})
            assertEquals("unavailable", NotificationImage.load("https://" + address + "/avatar").status());
    }

    private static URL url() { try { return new URL("https://images.example/avatar"); } catch (IOException e) { throw new AssertionError(e); } }
    private static byte[] png(int width, int height) throws IOException {
        try (var input = NotificationImageTest.class.getResourceAsStream("/notification-images/logo-" + width + "x" + height + ".png")) {
            if (input == null) throw new IOException("FIXTURE");
            return input.readAllBytes();
        }
    }
    private static final class FakeConnection extends HttpURLConnection {
        final byte[] body; final int code; String location; long length = -1;
        boolean closed, inputOpened;
        FakeConnection(URL url, int code, byte[] body) { super(url); this.code = code; this.body = body; }
        @Override public int getResponseCode() { return code; }
        @Override public String getHeaderField(String key) { return "Location".equals(key) ? location : null; }
        @Override public long getContentLengthLong() { return length; }
        @Override public java.io.InputStream getInputStream() { inputOpened = true; return new ByteArrayInputStream(body); }
        @Override public void disconnect() { closed = true; }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() {}
    }
}
