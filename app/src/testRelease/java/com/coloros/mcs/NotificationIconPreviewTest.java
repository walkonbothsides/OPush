package com.coloros.mcs;

import static org.junit.Assert.*;

import android.content.Context;
import android.graphics.Bitmap;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class NotificationIconPreviewTest {
    private Context context;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences(NotificationIconPreview.STATE, 0).edit().clear().commit();
        delete(new File(context.getFilesDir(), NotificationIconPreview.DIR));
    }

    @Test public void remembersAndReadsTheOriginalNotificationIcon() {
        Bitmap bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
        NotificationIconPreview.remember(context, "synthetic.preview.client",
                new NotificationImage.Result(bitmap, "loaded"), 123456L);

        var snapshot = NotificationIconPreview.read(context, "synthetic.preview.client");
        assertNotNull(snapshot);
        assertEquals(96, snapshot.bitmap().getWidth());
        assertEquals(96, snapshot.bitmap().getHeight());
        assertEquals(123456L, snapshot.at());
        assertEquals("message", snapshot.source());
        assertEquals(1, NotificationIconPreview.entryCount(context));
        File[] files = new File(context.getFilesDir(), NotificationIconPreview.DIR)
                .listFiles((directory, name) -> name.endsWith(".png"));
        assertNotNull(files);
        assertEquals(1, files.length);
    }

    @Test public void missingNotificationLeavesNoFabricatedSnapshot() {
        assertNull(NotificationIconPreview.read(context, "synthetic.preview.missing"));
        assertEquals(0, NotificationIconPreview.entryCount(context));
    }

    @Test public void asynchronousSnapshotDoesNotRetainTheDeliveryBitmap() {
        Bitmap bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
        NotificationIconPreview.rememberAsync(context, "synthetic.preview.async",
                new NotificationImage.Result(bitmap, "loaded"));
        bitmap.recycle();

        assertTrue(NotificationIconPreview.awaitIdle(3_000));
        var snapshot = NotificationIconPreview.read(context, "synthetic.preview.async");
        assertNotNull(snapshot);
        assertEquals(96, snapshot.bitmap().getWidth());
    }

    @Test public void keepsOnlyTheMostRecentThirtyTwoApps() {
        Bitmap bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
        for (int i = 0; i < 34; i++) {
            NotificationIconPreview.remember(context, "synthetic.preview.app" + i,
                    new NotificationImage.Result(bitmap, "loaded"), i + 1L);
        }
        assertEquals(32, NotificationIconPreview.entryCount(context));
        assertNull(NotificationIconPreview.read(context, "synthetic.preview.app0"));
        assertNull(NotificationIconPreview.read(context, "synthetic.preview.app1"));
        assertNotNull(NotificationIconPreview.read(context, "synthetic.preview.app33"));
    }

    private static void delete(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) delete(child);
        file.delete();
    }
}
