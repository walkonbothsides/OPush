package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.pm.Signature;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ReleaseUpdateTest {
    private static final String BASE = "https://github.com/walkonbothsides/OPush/releases/";
    private static final String APK = BASE + "download/v1.0.15/OPush-1.0.15.apk";
    private static final String CDN = "https://release-assets.githubusercontent.com/github-production-release-asset/123/synthetic?sig=fixture";
    private static final byte[] BODY = "synthetic apk contents".getBytes(StandardCharsets.UTF_8);
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private static String digest(byte[] bytes) throws Exception {
        var out = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes))
            out.append(String.format(Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }
    private static JSONObject asset(String name, int id, byte[] body, boolean hash) throws Exception {
        JSONObject o = new JSONObject().put("name", name).put("id", id).put("state", "uploaded")
                .put("size", body.length).put("browser_download_url", BASE + "download/v1.0.15/" + name)
                .put("url", "https://api.github.com/repos/walkonbothsides/OPush/releases/assets/" + id);
        if (hash) o.put("digest", "sha256:" + digest(body));
        return o;
    }
    private static JSONObject release(JSONArray assets) throws Exception {
        return new JSONObject().put("id", 9).put("url", "https://api.github.com/repos/walkonbothsides/OPush/releases/9")
                .put("html_url", BASE + "tag/v1.0.15").put("tag_name", "v1.0.15").put("draft", false)
                .put("prerelease", false).put("body", "合成更新说明").put("assets", assets);
    }
    private static class FakeResponse implements ReleaseUpdate.Response {
        final int code;
        final byte[] data;
        final String location;
        boolean closed;
        FakeResponse(int code, byte[] data, String location) { this.code = code; this.data = data; this.location = location; }
        public int code() { return code; }
        public long length() { return data.length; }
        public String location() { return location; }
        public InputStream body() { return new ByteArrayInputStream(data); }
        public void close() { closed = true; }
    }
    private static ReleaseUpdate.Transport api(JSONObject release) {
        return (url, accept) -> {
            assertEquals(ReleaseUpdate.API, url);
            assertEquals("application/vnd.github+json", accept);
            return new FakeResponse(200, release.toString().getBytes(StandardCharsets.UTF_8), null);
        };
    }
    private static ReleaseUpdate.Update update() throws Exception {
        return ReleaseUpdate.check("1.0.14", new ReleaseUpdate.Cancellation(),
                api(release(new JSONArray().put(asset("OPush-1.0.15.apk", 10, BODY, true))))).update();
    }

    @Test public void incompatibleAndroidUpdateIsNotHandedOff(){
        org.junit.Assert.assertFalse(ReleaseUpdate.compatibleSdk(33,32));
        org.junit.Assert.assertTrue(ReleaseUpdate.compatibleSdk(33,33));
        org.junit.Assert.assertTrue(ReleaseUpdate.compatibleSdk(33,35));
    }
    @Test public void latestStableStrictComparisonAndOfficialAsset() throws Exception {
        var update = update();
        assertEquals("1.0.15", update.version());
        assertEquals("合成更新说明", update.notes());
        assertEquals(APK, update.assetUrl());
        assertEquals(digest(BODY), update.sha256());
        var release = release(new JSONArray().put(asset("OPush-1.0.15.apk", 10, BODY, true)));
        var same = ReleaseUpdate.check("1.0.15", new ReleaseUpdate.Cancellation(), api(release));
        assertEquals("1.0.15", same.latestVersion());
        assertNull(same.update());
        var newer = ReleaseUpdate.check("1.1.0", new ReleaseUpdate.Cancellation(), api(release));
        assertEquals("1.0.15", newer.latestVersion());
        assertNull(newer.update());
        assertThrows(ReleaseUpdate.Failure.class, () -> ReleaseUpdate.check("1.0.01",
                new ReleaseUpdate.Cancellation(), api(release)));
        release.put("prerelease", true);
        assertThrows(ReleaseUpdate.Failure.class, () -> ReleaseUpdate.check("1.0.14",
                new ReleaseUpdate.Cancellation(), api(release)));
    }

    @Test public void checksumFallbackExactEntryAndRejectMismatchedRelease() throws Exception {
        var sums = (digest(BODY) + "  OPush-1.0.15.apk\n").getBytes(StandardCharsets.UTF_8);
        var release = release(new JSONArray().put(asset("OPush-1.0.15.apk", 10, BODY, false))
                .put(asset("SHA256SUMS", 11, sums, true)));
        var update = ReleaseUpdate.check("1.0.14", new ReleaseUpdate.Cancellation(), (url, accept) -> {
            if (ReleaseUpdate.API.equals(url)) return api(release).open(url, accept);
            assertEquals(BASE + "download/v1.0.15/SHA256SUMS", url);
            return new FakeResponse(200, sums, null);
        });
        assertEquals(digest(BODY), update.update().sha256());
        assertThrows(ReleaseUpdate.Failure.class, () -> ReleaseUpdate.checksumEntry(
                digest(BODY) + "  other-OPush-1.0.15.apk", "OPush-1.0.15.apk"));
        assertThrows(ReleaseUpdate.Failure.class, () -> ReleaseUpdate.checksumEntry(
                new String(sums, StandardCharsets.UTF_8).repeat(2), "OPush-1.0.15.apk"));
        release.put("html_url", "https://example.invalid/redirect");
        assertThrows(ReleaseUpdate.Failure.class, () -> ReleaseUpdate.check("1.0.14",
                new ReleaseUpdate.Cancellation(), api(release)));
    }

    @Test public void rejectsUnexpectedApiRedirectAssetUrlDigestAndDraft() throws Exception {
        var item = asset("OPush-1.0.15.apk", 10, BODY, true);
        var release = release(new JSONArray().put(item));
        assertThrows(ReleaseUpdate.Failure.class, () -> ReleaseUpdate.check("1.0.14",
                new ReleaseUpdate.Cancellation(), (url, accept) -> new FakeResponse(302, new byte[0], CDN)));
        item.put("browser_download_url", "https://example.invalid/OPush-1.0.15.apk");
        assertThrows(ReleaseUpdate.Failure.class, () -> ReleaseUpdate.check("1.0.14",
                new ReleaseUpdate.Cancellation(), api(release)));
        item.put("browser_download_url", APK).put("digest", "sha256:bad");
        assertThrows(ReleaseUpdate.Failure.class, () -> ReleaseUpdate.check("1.0.14",
                new ReleaseUpdate.Cancellation(), api(release)));
        item.put("digest", "sha256:" + digest(BODY));
        release.put("draft", true);
        assertThrows(ReleaseUpdate.Failure.class, () -> ReleaseUpdate.check("1.0.14",
                new ReleaseUpdate.Cancellation(), api(release)));
    }

    @Test public void downloadUsesOfficialCdnAndVerifiesBeforeReturn() throws Exception {
        var dir = folder.newFolder();
        var update = update();
        var responses = new ArrayList<FakeResponse>();
        var progress = new ArrayList<Long>();
        var file = ReleaseUpdate.downloadTo(dir, "1.0.14", update, new ReleaseUpdate.Cancellation(),
                (received, total) -> { assertEquals(BODY.length, total); progress.add(received); },
                (url, accept) -> {
                    assertEquals("application/octet-stream", accept);
                    FakeResponse response;
                    if (responses.isEmpty()) {
                        assertEquals(APK, url);
                        response = new FakeResponse(302, new byte[0], CDN);
                    } else {
                        assertEquals(CDN, url);
                        response = new FakeResponse(200, BODY, null);
                    }
                    responses.add(response);
                    return response;
                }, (part, candidate) -> assertArrayEquals(BODY, java.nio.file.Files.readAllBytes(part.toPath())));
        assertTrue(file.getName().endsWith(".apk"));
        assertArrayEquals(BODY, java.nio.file.Files.readAllBytes(file.toPath()));
        assertEquals(1, dir.list().length);
        assertEquals(Long.valueOf(BODY.length), progress.get(progress.size() - 1));
        assertTrue(responses.stream().allMatch(response -> response.closed));
    }

    @Test public void badDigestSignatureRedirectAndCancellationLeaveNoFiles() throws Exception {
        var update = update();
        var dir = folder.newFolder();
        byte[] wrong = BODY.clone(); wrong[0] ^= 1;
        assertThrows(ReleaseUpdate.Failure.class, () -> ReleaseUpdate.downloadTo(dir, "1.0.14", update,
                new ReleaseUpdate.Cancellation(), null, (url, accept) -> new FakeResponse(200, wrong, null),
                (file, candidate) -> fail("digest must be verified first")));
        assertEquals(0, dir.list().length);
        assertThrows(ReleaseUpdate.Failure.class, () -> ReleaseUpdate.downloadTo(dir, "1.0.14", update,
                new ReleaseUpdate.Cancellation(), null, (url, accept) -> new FakeResponse(200, BODY, null),
                (file, candidate) -> { throw new ReleaseUpdate.Failure("synthetic signature mismatch"); }));
        assertEquals(0, dir.list().length);
        assertThrows(ReleaseUpdate.Failure.class, () -> ReleaseUpdate.downloadTo(dir, "1.0.14", update,
                new ReleaseUpdate.Cancellation(), null, (url, accept) ->
                        new FakeResponse(302, new byte[0], "https://release-assets.githubusercontent.com.evil.invalid/github-production-release-asset/1"),
                (file, candidate) -> fail("untrusted redirect")));
        assertEquals(0, dir.list().length);
        var cancelled = new ReleaseUpdate.Cancellation();
        assertThrows(java.util.concurrent.CancellationException.class, () ->
                ReleaseUpdate.downloadTo(dir, "1.0.14", update, cancelled,
                        (received, total) -> cancelled.cancel(), (url, accept) -> new FakeResponse(200, BODY, null),
                        (file, candidate) -> fail("cancelled download")));
        assertEquals(0, dir.list().length);
        assertTrue(ReleaseUpdate.sameSigners(new Signature[]{new Signature(new byte[]{1})},
                new Signature[]{new Signature(new byte[]{1})}));
        assertFalse(ReleaseUpdate.sameSigners(new Signature[]{new Signature(new byte[]{1})},
                new Signature[]{new Signature(new byte[]{2})}));
        assertFalse(ReleaseUpdate.sameSigners(null, new Signature[]{new Signature(new byte[]{1})}));
    }
}
