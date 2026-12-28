package com.coloros.mcs;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** Process-local update state; user-initiated work survives page navigation and Activity recreation. */
final class ReleaseUpdateCoordinator {
    enum Phase { IDLE, CHECKING, AVAILABLE, CURRENT, DOWNLOADING, CANCELLING, DOWNLOADED, CANCELLED, ERROR }
    record Snapshot(Phase phase, String latest, ReleaseUpdate.Update update,
            long received, long total, String message, String filename) {}
    interface Backend {
        ReleaseUpdate.CheckResult check(Context context, ReleaseUpdate.Cancellation cancellation) throws Exception;
        File download(Context context, ReleaseUpdate.Update update, ReleaseUpdate.Cancellation cancellation,
                ReleaseUpdate.Progress progress) throws Exception;
    }
    interface Publisher {
        String publish(Context context, File verified, ReleaseUpdate.Update update,
                ReleaseUpdate.Cancellation cancellation) throws Exception;
    }

    private static final ReleaseUpdateCoordinator SHARED = new ReleaseUpdateCoordinator(
            new Backend() {
                @Override public ReleaseUpdate.CheckResult check(Context context,
                        ReleaseUpdate.Cancellation cancellation) throws Exception {
                    return ReleaseUpdate.check(context, cancellation);
                }
                @Override public File download(Context context, ReleaseUpdate.Update update,
                        ReleaseUpdate.Cancellation cancellation, ReleaseUpdate.Progress progress) throws Exception {
                    return ReleaseUpdate.download(context, update, cancellation, progress);
                }
            }, ReleaseUpdateCoordinator::publishVerified,
            Executors.newSingleThreadExecutor(action -> {
                var thread = new Thread(action, "opush-update");
                thread.setDaemon(true);
                return thread;
            }));
    static ReleaseUpdateCoordinator shared() { return SHARED; }

    private final Backend backend;
    private final Publisher publisher;
    private final Executor worker;
    private volatile Snapshot snapshot = new Snapshot(Phase.IDLE, "", null, 0, 0, "", "");
    private ReleaseUpdate.Cancellation active;

    ReleaseUpdateCoordinator(Backend backend, Publisher publisher, Executor worker) {
        this.backend = backend;
        this.publisher = publisher;
        this.worker = worker;
    }

    Snapshot snapshot() { return snapshot; }

    synchronized boolean check(Context context) {
        if (active != null) return false;
        Context application = context.getApplicationContext();
        var token = active = new ReleaseUpdate.Cancellation();
        snapshot = new Snapshot(Phase.CHECKING, "", null, 0, 0, "", "");
        try {
            worker.execute(() -> {
                try {
                    var result = backend.check(application, token);
                    requireActive(token);
                    var candidate = result.update();
                    finish(token, new Snapshot(candidate == null ? Phase.CURRENT : Phase.AVAILABLE,
                            result.latestVersion(), candidate, 0, candidate == null ? 0 : candidate.size(), "", ""));
                } catch (Exception failure) {
                    fail(token, null, "", failure, "检查更新失败，请检查网络后重试。");
                }
            });
        } catch (RuntimeException rejected) {
            fail(token, null, "", rejected, "检查更新失败，请重试。");
        }
        return true;
    }

    synchronized boolean download(Context context) {
        if (active != null || snapshot.update() == null) return false;
        Context application = context.getApplicationContext();
        var candidate = snapshot.update();
        var latest = snapshot.latest();
        var token = active = new ReleaseUpdate.Cancellation();
        snapshot = new Snapshot(Phase.DOWNLOADING, latest, candidate, 0, candidate.size(), "", "");
        try {
            worker.execute(() -> {
                File verified = null;
                try {
                    verified = backend.download(application, candidate, token,
                            (received, total) -> progress(token, received, total));
                    requireActive(token);
                    String filename = publisher.publish(application, verified, candidate, token);
                    // A cancel racing with completed publication must not hide a successfully saved file.
                    finish(token, new Snapshot(Phase.DOWNLOADED, latest, candidate,
                            candidate.size(), candidate.size(), "", filename));
                } catch (Exception failure) {
                    fail(token, candidate, latest, failure, "下载或保存失败，请检查网络和存储空间后重试。");
                } finally {
                    // Only our verified private-cache artifact, on success or cancellation/failure.
                    if (verified != null) verified.delete();
                }
            });
        } catch (RuntimeException rejected) {
            fail(token, candidate, latest, rejected, "下载更新失败，请重试。");
        }
        return true;
    }

    synchronized void cancel() {
        if (active == null || snapshot.phase() == Phase.CANCELLING) return;
        var previous = snapshot;
        snapshot = new Snapshot(Phase.CANCELLING, previous.latest(), previous.update(),
                previous.received(), previous.total(), "", "");
        active.cancel();
    }

    private synchronized void progress(ReleaseUpdate.Cancellation token, long received, long total) {
        if (active != token || token.cancelled() || snapshot.phase() != Phase.DOWNLOADING) return;
        var previous = snapshot;
        long bounded = Math.min(Math.max(received, previous.received()), previous.total());
        snapshot = new Snapshot(previous.phase(), previous.latest(), previous.update(),
                bounded, previous.total(), "", "");
    }

    private synchronized void finish(ReleaseUpdate.Cancellation token, Snapshot result) {
        if (active != token) return;
        active = null;
        // A canceled check must not expose a newly discovered candidate.
        if (token.cancelled() && (result.phase() == Phase.AVAILABLE || result.phase() == Phase.CURRENT)) {
            snapshot = new Snapshot(Phase.CANCELLED, "", null, 0, 0, "", "");
        } else snapshot = result;
    }

    private synchronized void fail(ReleaseUpdate.Cancellation token, ReleaseUpdate.Update candidate,
            String latest, Exception failure, String fallback) {
        if (active != token) return;
        boolean cancelled = token.cancelled() || failure instanceof CancellationException;
        String message = cancelled ? "" : failure instanceof ReleaseUpdate.Failure
                ? failure.getMessage() : fallback;
        finish(token, new Snapshot(cancelled ? Phase.CANCELLED : Phase.ERROR, latest, candidate,
                0, candidate == null ? 0 : candidate.size(), message == null ? fallback : message, ""));
    }

    private static void requireActive(ReleaseUpdate.Cancellation token) {
        token.check();
    }

    /** Publish only a fully verified private-cache APK, never overwrite an existing user download. */
    static String publishVerified(Context context, File verified, ReleaseUpdate.Update update,
            ReleaseUpdate.Cancellation cancellation) throws IOException {
        final String filename = "OPush-" + update.version() + ".apk";
        if (verified == null || !verified.isFile() || verified.length() != update.size()
                || !update.version().matches("[0-9]+\\.[0-9]+\\.[0-9]+")
                || !update.sha256().matches("[0-9a-f]{64}")) {
            throw new IOException("安装包尚未完成校验");
        }
        requireActive(cancellation);
        var resolver = context.getContentResolver();
        var values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, filename);
        values.put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/OPush");
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values);
        if (uri == null) throw new IOException("无法创建下载文件");
        boolean published = false;
        try {
            java.security.MessageDigest digest;
            try { digest = java.security.MessageDigest.getInstance("SHA-256"); }
            catch (java.security.NoSuchAlgorithmException impossible) { throw new IOException("无法校验下载文件"); }
            long copied = 0;
            try (var input = new FileInputStream(verified);
                 var output = resolver.openOutputStream(uri, "w")) {
                if (output == null) throw new IOException("无法打开下载文件");
                byte[] buffer = new byte[64 * 1024];
                for (int count; (count = input.read(buffer)) != -1;) {
                    requireActive(cancellation);
                    copied += count;
                    if (copied > update.size()) throw new IOException("文件长度不一致");
                    digest.update(buffer, 0, count);
                    output.write(buffer, 0, count);
                }
            }
            requireActive(cancellation);
            if (copied != update.size()) throw new IOException("文件长度不一致");
            var hash = new StringBuilder(64);
            for (byte value : digest.digest()) hash.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
            if (!update.sha256().contentEquals(hash)) throw new IOException("文件校验失败");
            var ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (resolver.update(uri, ready, null, null) != 1) throw new IOException("无法保存下载文件");
            published = true;
            // Android may use a unique filename when another copy already exists.
            try (var cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst() && cursor.getString(0) != null)
                    return cursor.getString(0);
            } catch (RuntimeException ignored) {}
            return filename;
        } finally {
            if (!published) {
                try { resolver.delete(uri, null, null); } catch (RuntimeException ignored) {}
            }
        }
    }
}
