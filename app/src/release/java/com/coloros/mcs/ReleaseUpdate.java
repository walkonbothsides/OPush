package com.coloros.mcs;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.SystemClock;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CancellationException;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** Explicit, verified download from this application's official stable GitHub release. */
final class ReleaseUpdate {
    static final String REPOSITORY = "walkonbothsides/OPush";
    static final String API = "https://api.github.com/repos/" + REPOSITORY + "/releases/latest";
    private static final String WEB = "https://github.com/" + REPOSITORY + "/releases/";
    private static final String PACKAGE = "com.coloros.mcs";
    private static final int MAX_JSON = 1024 * 1024;
    private static final int MAX_SUMS = 64 * 1024;
    private static final long MAX_APK = 256L * 1024 * 1024;
    private static final long DEADLINE_MS = 180000;
    private static final Transport HTTP = ReleaseUpdate::openHttps;

    record Update(String version, long size, String releaseUrl, String assetUrl, String sha256,
            String notes) {}
    record CheckResult(String latestVersion, Update update) {}
    private record Asset(String url, long size, String digest) {}
    interface Progress { void bytes(long received, long total); }
    interface Transport { Response open(String url, String accept) throws Exception; }
    interface Response extends AutoCloseable {
        int code() throws Exception;
        long length();
        String location();
        InputStream body() throws Exception;
        @Override void close();
    }
    interface Verifier { void verify(File file, Update candidate) throws Exception; }
    static final class Cancellation {
        private volatile boolean cancelled;
        void cancel() { cancelled = true; }
        boolean cancelled() { return cancelled; }
        void check() { if (cancelled || Thread.currentThread().isInterrupted()) throw new CancellationException(); }
    }
    static final class Failure extends IOException {
        Failure(String safeMessage) { super(safeMessage); }
    }

    private static long versionCode(String value) throws Failure {
        if (value == null || !value.matches("[1-9][0-9]{0,4}\\.(0|[1-9][0-9]?)\\.(0|[1-9][0-9]?)"))
            throw new Failure("版本格式无效");
        var parts = value.split("\\.");
        return Long.parseLong(parts[0]) * 10000 + Long.parseLong(parts[1]) * 100 + Long.parseLong(parts[2]);
    }

    static String currentVersion(Context context) throws Failure {
        try {
            var installed = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (!PACKAGE.equals(installed.packageName) || versionCode(installed.versionName) != installed.getLongVersionCode())
                throw new Failure("当前安装版本无法确认");
            return installed.versionName;
        } catch (Exception e) { throw new Failure("当前安装版本无法确认"); }
    }

    static CheckResult check(Context context, Cancellation cancellation) throws Failure {
        return check(currentVersion(context), cancellation, HTTP);
    }

    static CheckResult check(String current, Cancellation cancellation, Transport transport) throws Failure {
        long deadline = SystemClock.elapsedRealtime() + DEADLINE_MS;
        try {
            long currentCode = versionCode(current);
            byte[] json = read(API, true, MAX_JSON, -1, cancellation, deadline, transport);
            JSONObject release = new JSONObject(new String(json, StandardCharsets.UTF_8));
            if (!Boolean.FALSE.equals(release.get("draft")) || !Boolean.FALSE.equals(release.get("prerelease")))
                throw new Failure("未找到正式稳定版本");
            String tag = release.getString("tag_name");
            if (!tag.startsWith("v")) throw new Failure("版本标签无效");
            String version = tag.substring(1);
            long nextCode = versionCode(version);
            String releaseUrl = WEB + "tag/" + tag;
            long releaseId = release.getLong("id");
            if (releaseId <= 0 || !releaseUrl.equals(release.getString("html_url"))
                    || !("https://api.github.com/repos/" + REPOSITORY + "/releases/" + releaseId)
                    .equals(release.getString("url"))) throw new Failure("发布来源无法确认");
            if (nextCode <= currentCode) return new CheckResult(version, null);
            String name = "OPush-" + version + ".apk";
            var assets = release.getJSONArray("assets");
            Asset apk = null, sums = null;
            for (int i = 0; i < assets.length(); i++) {
                var item = assets.getJSONObject(i);
                String assetName = item.getString("name");
                if (name.equals(assetName)) {
                    if (apk != null) throw new Failure("发布文件重复");
                    apk = asset(item, tag, name, MAX_APK);
                } else if ("SHA256SUMS".equals(assetName) || "SHA256SUMS.txt".equals(assetName)) {
                    if (sums != null) throw new Failure("校验文件重复");
                    sums = asset(item, tag, assetName, MAX_SUMS);
                }
            }
            if (apk == null) throw new Failure("未找到对应 APK");
            String digest = apk.digest();
            if (digest.isEmpty()) {
                if (sums == null) throw new Failure("发布文件缺少 SHA-256 校验");
                byte[] bytes = read(sums.url(), false, MAX_SUMS, sums.size(), cancellation, deadline, transport);
                if (!sums.digest().isEmpty() && !sums.digest().equals(sha256(bytes)))
                    throw new Failure("校验文件完整性异常");
                digest = checksumEntry(new String(bytes, StandardCharsets.UTF_8), name);
            }
            String notes = release.optString("body", "");
            if (notes.length() > 16000) notes = notes.substring(0, 16000);
            cancellation.check();
            return new CheckResult(version, new Update(version, apk.size(), releaseUrl, apk.url(), digest, notes));
        } catch (CancellationException | Failure e) { throw e; }
        catch (Exception e) {
            cancellation.check();
            throw new Failure("无法检查更新，请稍后重试");
        }
    }

    private static Asset asset(JSONObject item, String tag, String name, long max) throws Exception {
        String url = WEB + "download/" + tag + "/" + name;
        long size = item.getLong("size"), id = item.getLong("id");
        if (id <= 0 || size <= 0 || size > max || !"uploaded".equals(item.getString("state"))
                || !url.equals(item.getString("browser_download_url"))
                || !("https://api.github.com/repos/" + REPOSITORY + "/releases/assets/" + id)
                .equals(item.getString("url"))) throw new Failure("发布文件来源或大小无效");
        String digest = item.isNull("digest") ? "" : item.getString("digest");
        if (!digest.isEmpty() && !digest.matches("sha256:[0-9a-fA-F]{64}"))
            throw new Failure("发布文件 SHA-256 无效");
        return new Asset(url, size, digest.isEmpty() ? "" : digest.substring(7).toLowerCase(Locale.ROOT));
    }

    static String checksumEntry(String text, String filename) throws Failure {
        String result = null;
        for (String line : text.split("\\r?\\n")) {
            var match = java.util.regex.Pattern.compile("^([0-9a-fA-F]{64}) [ *](.+)$").matcher(line);
            if (match.matches() && filename.equals(match.group(2))) {
                if (result != null) throw new Failure("APK 校验项重复");
                result = match.group(1).toLowerCase(Locale.ROOT);
            }
        }
        if (result == null) throw new Failure("缺少 APK 的 SHA-256 校验项");
        return result;
    }

    static File download(Context context, Update update, Cancellation cancellation, Progress progress)
            throws Failure {
        return downloadTo(new File(context.getCacheDir(), "verified-updates"), currentVersion(context),
                update, cancellation, progress, HTTP, (file, candidate) -> verifyApk(context, file, candidate));
    }

    static File downloadTo(File directory, String current, Update update, Cancellation cancellation,
            Progress progress, Transport transport, Verifier verifier) throws Failure {
        File part = null, staged = null;
        long deadline = SystemClock.elapsedRealtime() + DEADLINE_MS;
        try {
            cancellation.check();
            String version = update.version(), tag = "v" + version;
            if (versionCode(version) <= versionCode(current)
                    || !update.releaseUrl().equals(WEB + "tag/" + tag)
                    || !update.assetUrl().equals(WEB + "download/" + tag + "/OPush-" + version + ".apk")
                    || update.size() <= 0 || update.size() > MAX_APK
                    || !update.sha256().matches("[0-9a-f]{64}"))
                throw new Failure("更新信息无效");
            if (!directory.isDirectory() && !directory.mkdirs()) throw new Failure("无法创建下载目录");
            part = File.createTempFile("OPush-" + version + "-", ".part", directory);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (Response response = response(update.assetUrl(), false, cancellation, deadline, transport)) {
                if (response.length() >= 0 && response.length() != update.size())
                    throw new Failure("更新文件大小不符");
                try (var stream = response.body(); var output = new FileOutputStream(part)) {
                    byte[] buffer = new byte[32768];
                    long count = 0;
                    if (progress != null) progress.bytes(0, update.size());
                    while (true) {
                        checkTime(cancellation, deadline);
                        int n = stream.read(buffer);
                        if (n < 0) break;
                        count += n;
                        if (count > update.size()) throw new Failure("更新文件大小不符");
                        output.write(buffer, 0, n);
                        digest.update(buffer, 0, n);
                        if (progress != null) progress.bytes(count, update.size());
                    }
                    if (count != update.size()) throw new Failure("更新文件大小不符");
                    output.getFD().sync();
                }
            }
            cancellation.check();
            if (!hex(digest.digest()).equals(update.sha256())) throw new Failure("更新文件 SHA-256 校验失败");
            // Android package archive parsing expects an APK filename. Keep this
            // staged candidate private until certificate and version checks pass.
            staged = new File(directory, part.getName().replace(".part", ".verify.apk"));
            if (!part.renameTo(staged)) throw new Failure("无法准备验证更新");
            verifier.verify(staged, update);
            cancellation.check();
            File apk = new File(directory, part.getName().replace(".part", ".apk"));
            if (!staged.renameTo(apk)) throw new Failure("无法保存已校验更新");
            return apk;
        } catch (CancellationException | Failure e) { throw e; }
        catch (Exception e) {
            cancellation.check();
            throw new Failure("下载或验证更新失败");
        } finally {
            if (part != null && part.exists()) part.delete();
            if (staged != null && staged.exists()) staged.delete();
        }
    }

    private static void verifyApk(Context context, File file, Update candidate) throws Exception {
        var manager = context.getPackageManager();
        var installed = manager.getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
        PackageInfo archive = manager.getPackageArchiveInfo(file.getAbsolutePath(),
                PackageManager.GET_SIGNING_CERTIFICATES);
        if (archive == null || !sameIdentity(installed, archive, candidate.version()))
            throw new Failure("APK 包名、版本或签名验证失败");
        if(archive.applicationInfo!=null && !compatibleSdk(archive.applicationInfo.minSdkVersion,android.os.Build.VERSION.SDK_INT))
            throw new Failure("此更新需要更高版本的 Android（API "+archive.applicationInfo.minSdkVersion+" 或以上）");
    }

    static boolean compatibleSdk(int min,int device){return min<=device;}

    static boolean sameIdentity(PackageInfo installed, PackageInfo archive, String version) {
        try {
            return PACKAGE.equals(installed.packageName) && PACKAGE.equals(archive.packageName)
                    && version.equals(archive.versionName)
                    && versionCode(version) == archive.getLongVersionCode()
                    && versionCode(installed.versionName) == installed.getLongVersionCode()
                    && archive.getLongVersionCode() > installed.getLongVersionCode()
                    && sameSigners(installed.signingInfo == null ? null : installed.signingInfo.getApkContentsSigners(),
                            archive.signingInfo == null ? null : archive.signingInfo.getApkContentsSigners());
        } catch (Exception invalid) { return false; }
    }

    static boolean sameSigners(Signature[] installed, Signature[] archive) {
        if (installed == null || archive == null || installed.length == 0 || archive.length == 0) return false;
        Set<Signature> expected = new HashSet<>(java.util.Arrays.asList(installed));
        Set<Signature> actual = new HashSet<>(java.util.Arrays.asList(archive));
        return !expected.contains(null) && expected.equals(actual);
    }

    private static byte[] read(String url, boolean api, int max, long expected, Cancellation cancellation,
            long deadline, Transport transport) throws Exception {
        try (Response response = response(url, api, cancellation, deadline, transport)) {
            long length = response.length();
            if (length > max || (expected >= 0 && length >= 0 && length != expected))
                throw new Failure("发布响应大小无效");
            try (InputStream input = response.body(); var out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                while (true) {
                    checkTime(cancellation, deadline);
                    int n = input.read(buffer);
                    if (n < 0) break;
                    if (out.size() + n > max) throw new Failure("发布响应过大");
                    out.write(buffer, 0, n);
                }
                if ((expected >= 0 && out.size() != expected) || (length >= 0 && out.size() != length))
                    throw new Failure("发布响应不完整");
                return out.toByteArray();
            }
        }
    }

    private static Response response(String url, boolean api, Cancellation cancellation, long deadline,
            Transport transport) throws Exception {
        String next = url;
        for (int redirects = 0; redirects <= 3; redirects++) {
            checkTime(cancellation, deadline);
            Response response = transport.open(next, api ? "application/vnd.github+json" : "application/octet-stream");
            boolean keep = false;
            try {
                int code = response.code();
                checkTime(cancellation, deadline);
                if (code == 200) {
                    keep = true;
                    return response;
                }
                if (api || !(code == 301 || code == 302 || code == 303 || code == 307 || code == 308))
                    throw new Failure(api ? "无法获取官方发布信息" : "无法下载官方发布文件");
                next = response.location();
                if (!validCdn(next)) throw new Failure("发布下载重定向来源无效");
            } finally { if (!keep) response.close(); }
        }
        throw new Failure("发布下载重定向次数过多");
    }

    static boolean validCdn(String url) {
        try {
            URI uri = new URI(url);
            String host = uri.getHost(), path = uri.getRawPath();
            return "https".equals(uri.getScheme()) && (uri.getPort() == -1 || uri.getPort() == 443)
                    && uri.getRawUserInfo() == null && uri.getRawFragment() == null
                    && ("release-assets.githubusercontent.com".equals(host) || "objects.githubusercontent.com".equals(host)
                    || "github-releases.githubusercontent.com".equals(host))
                    && path != null && path.startsWith("/github-production-release-asset")
                    && !path.contains("..") && !path.toLowerCase(Locale.ROOT).contains("%2e");
        } catch (Exception invalid) { return false; }
    }

    private static Response openHttps(String url, String accept) throws Exception {
        HttpsURLConnection connection = (HttpsURLConnection) new URI(url).toURL().openConnection(java.net.Proxy.NO_PROXY);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(8000);
        connection.setUseCaches(false);
        connection.setRequestProperty("Accept", accept);
        connection.setRequestProperty("Accept-Encoding", "identity");
        connection.setRequestProperty("User-Agent", "OPush-ReleaseUpdate");
        if (API.equals(url)) connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        return new Response() {
            public int code() throws Exception { return connection.getResponseCode(); }
            public long length() { return connection.getContentLengthLong(); }
            public String location() { return connection.getHeaderField("Location"); }
            public InputStream body() throws Exception { return connection.getInputStream(); }
            public void close() { connection.disconnect(); }
        };
    }

    private static void checkTime(Cancellation cancellation, long deadline) throws Failure {
        cancellation.check();
        if (SystemClock.elapsedRealtime() > deadline) throw new Failure("更新请求超时");
    }
    private static String sha256(byte[] bytes) throws Exception {
        return hex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
    private static String hex(byte[] value) {
        var hex = new StringBuilder(value.length * 2);
        for (byte b : value) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
        return hex.toString();
    }
}
