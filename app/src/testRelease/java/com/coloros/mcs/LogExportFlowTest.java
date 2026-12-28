package com.coloros.mcs;

import static org.junit.Assert.*;
import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipInputStream;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class LogExportFlowTest {
    @Test public void wallpaperPickerNeverExportsLogsToTheSelectedPhoto() throws Exception {
        var controller = Robolectric.buildActivity(ReleaseActivity.class).setup();
        var activity = controller.get();
        try {
            ReleaseWallpaperController wallpaper = ReflectionHelpers.getField(activity, "wallpaper");
            wallpaper.choose();
            var picker = Shadows.shadowOf(activity).getNextStartedActivityForResult();
            assertEquals("image/*", picker.intent.getType());
            var uri = Uri.parse("content://synthetic/photo");
            var result = new Intent().setData(uri);
            var output = new ByteArrayOutputStream();
            Shadows.shadowOf(activity.getContentResolver()).registerOutputStream(uri, output);
            ServiceEventLog.record(activity, "SESSION_CONNECTED");
            activity.onActivityResult(picker.requestCode, Activity.RESULT_CANCELED, result);
            assertNull(wallpaper.pending());
            activity.onActivityResult(picker.requestCode, Activity.RESULT_OK, result);
            assertEquals(uri, wallpaper.pending());
            ExecutorService worker = ReflectionHelpers.getField(activity, "zygiskWorker");
            worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
            assertEquals(0, output.size());
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void textExportPreservesFullEventLines() throws Exception {
        var controller = Robolectric.buildActivity(ReleaseActivity.class).setup();
        var activity = controller.get();
        try {
            ServiceEventLog.record(activity, "SESSION_CONNECTED");
            var uri = Uri.parse("content://synthetic/log");
            var output = new ByteArrayOutputStream();
            Shadows.shadowOf(activity.getContentResolver()).registerOutputStream(uri, output);
            activity.onActivityResult(508, Activity.RESULT_OK, new Intent().setData(uri));
            ExecutorService worker = ReflectionHelpers.getField(activity, "zygiskWorker");
            worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(ServiceEventLog.read(activity), output.toString("UTF-8"));
            assertEquals("日志已导出", ShadowToast.getTextOfLatestToast());
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void closeFailureDoesNotReportSuccessOrExposeTheDestination() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences(ReleaseServiceController.STATE, 0).edit().putBoolean("enabled", false).commit();
        var controller = Robolectric.buildActivity(ReleaseActivity.class).setup();
        var activity = controller.get();
        ServiceEventLog.clear(activity);
        ServiceEventLog.record(activity, "SESSION_CONNECTED");
        var uri = Uri.parse("content://synthetic/private-destination-token");
        Shadows.shadowOf(activity.getContentResolver()).registerOutputStream(uri, new ByteArrayOutputStream() {
            @Override public void close() throws IOException { throw new IOException("private-token"); }
        });
        activity.onActivityResult(507, Activity.RESULT_OK, new Intent().setData(uri));
        ExecutorService worker = ReflectionHelpers.getField(activity, "zygiskWorker");
        worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("导出诊断包失败", ShadowToast.getTextOfLatestToast());
        String log = ServiceEventLog.read(activity);
        assertTrue(log.contains("event=DIAGNOSTIC_EXPORT_FAILED"));
        assertTrue(log.contains("stage=WRITE_PACKAGE"));
        assertTrue(log.contains("error=IOException"));
        assertFalse(log.contains("private-token"));
        assertFalse(log.contains("private-destination-token"));
        controller.pause().stop().destroy();
    }

    @Test public void successfulExportWritesDiagnosticZip() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences(ReleaseServiceController.STATE, 0).edit().putBoolean("enabled", false).commit();
        var controller = Robolectric.buildActivity(ReleaseActivity.class).setup();
        var activity = controller.get();
        ServiceEventLog.clear(activity);
        ServiceEventLog.record(activity, "SESSION_CONNECTED");
        var uri = Uri.parse("content://synthetic/export");
        var output = new ByteArrayOutputStream();
        Shadows.shadowOf(activity.getContentResolver()).registerOutputStream(uri, output);
        activity.onActivityResult(507, Activity.RESULT_OK, new Intent().setData(uri));
        ExecutorService worker = ReflectionHelpers.getField(activity, "zygiskWorker");
        worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("诊断包已导出", ShadowToast.getTextOfLatestToast());
        var entries = unzip(output.toByteArray());
        assertTrue(entries.containsKey("manifest.json"));
        assertTrue(entries.containsKey("events.jsonl"));
        assertTrue(entries.containsKey("state.json"));
        assertTrue(new String(entries.get("events.jsonl"), StandardCharsets.UTF_8)
                .contains("SESSION_CONNECTED"));
        assertTrue(ServiceEventLog.read(activity).contains("event=DIAGNOSTIC_EXPORTED"));
        controller.pause().stop().destroy();
    }

    private static LinkedHashMap<String, byte[]> unzip(byte[] archive) throws Exception {
        var entries = new LinkedHashMap<String, byte[]>();
        try (var input = new ZipInputStream(new ByteArrayInputStream(archive))) {
            java.util.zip.ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                if (!entry.isDirectory()) entries.put(entry.getName(), input.readAllBytes());
            }
        }
        return entries;
    }
}
