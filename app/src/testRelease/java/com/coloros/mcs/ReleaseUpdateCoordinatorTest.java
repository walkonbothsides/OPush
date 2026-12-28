package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Locale;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ReleaseUpdateCoordinatorTest {
    @Test public void verifiedBytesArePublishedOnceToDownloadsAndBadCopyIsNeverExposed() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        byte[] payload = new byte[]{1, 2, 3, 4};
        File source = File.createTempFile("opush-private-verified-", ".apk", context.getCacheDir());
        Files.write(source.toPath(), payload);
        var fixture = new DownloadStore(File.createTempFile("opush-download-", ".apk", context.getCacheDir()));
        var info = new android.content.pm.ProviderInfo();
        info.authority = "media";
        info.packageName = context.getPackageName();
        info.exported = true;
        fixture.attachInfo(context, info);
        ShadowContentResolver.registerProviderInternal("media", fixture);
        var update = update(payload.length, hash(payload));
        String filename = ReleaseUpdateCoordinator.publishVerified(context, source, update, new ReleaseUpdate.Cancellation());
        assertEquals("OPush-1.0.15 (1).apk", filename);
        assertEquals(1, fixture.insertions);
        assertTrue(fixture.published);
        assertFalse(fixture.deleted);
        assertArrayEquals(payload, Files.readAllBytes(fixture.file.toPath()));

        // The private file may have changed after verification; do not publish it.
        fixture.published = fixture.deleted = false;
        assertThrows(IOException.class, () -> ReleaseUpdateCoordinator.publishVerified(
                context, source, update(payload.length, "a".repeat(64)), new ReleaseUpdate.Cancellation()));
        assertFalse(fixture.published);
        assertTrue(fixture.deleted);
        var cancelled = new ReleaseUpdate.Cancellation();
        cancelled.cancel();
        int before = fixture.insertions;
        assertThrows(java.util.concurrent.CancellationException.class, () ->
                ReleaseUpdateCoordinator.publishVerified(context, source, update, cancelled));
        assertEquals(before, fixture.insertions);
        source.delete();
    }

    private static ReleaseUpdate.Update update(long size, String sha) {
        return new ReleaseUpdate.Update("1.0.15", size, "", "", sha, "");
    }

    private static String hash(byte[] data) throws Exception {
        var hash = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(data))
            hash.append(String.format(Locale.ROOT, "%02x", b & 255));
        return hash.toString();
    }

    private static final class DownloadStore extends ContentProvider {
        final File file;
        int insertions;
        boolean published, deleted;

        DownloadStore(File file) { this.file = file; }
        @Override public boolean onCreate() { return true; }
        @Override public String getType(Uri uri) { return "application/vnd.android.package-archive"; }
        @Override public Uri insert(Uri uri, ContentValues values) {
            insertions++;
            assertEquals("OPush-1.0.15.apk", values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME));
            assertEquals("application/vnd.android.package-archive", values.getAsString(MediaStore.MediaColumns.MIME_TYPE));
            assertEquals("Download/OPush", values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH));
            assertEquals(Integer.valueOf(1), values.getAsInteger(MediaStore.MediaColumns.IS_PENDING));
            return Uri.parse("content://media/external_primary/downloads/" + insertions);
        }
        @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_CREATE
                    | ParcelFileDescriptor.MODE_TRUNCATE | ParcelFileDescriptor.MODE_WRITE_ONLY);
        }
        @Override public int update(Uri uri, ContentValues values, String where, String[] args) {
            assertEquals(Integer.valueOf(0), values.getAsInteger(MediaStore.MediaColumns.IS_PENDING));
            published = true;
            return 1;
        }
        @Override public int delete(Uri uri, String where, String[] args) {
            deleted = true;
            file.delete();
            return 1;
        }
        @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
            assertTrue(published);
            var cursor = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME});
            cursor.addRow(new String[]{"OPush-1.0.15 (1).apk"});
            return cursor;
        }
    }
}
