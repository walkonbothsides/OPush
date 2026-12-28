package com.coloros.mcs;

import android.app.ActivityManager;
import android.content.Context;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;

/** Builds the user-initiated ZIP without touching logcat or another app's data. */
final class DiagnosticPackage {
    private static final long MAX_EVENTS_BYTES = 12L * 1024 * 1024;
    private static final int MAX_TEXT_CHARS = 2 * 1024 * 1024;
    private static final int MAX_CRASH_BYTES = 256 * 1024;
    private static final String README = """
            OPlusPush Framework 诊断包

            manifest.json   版本、设备、采集时间窗、文件哈希和脱敏开关
            summary.txt     人读摘要
            events.jsonl    结构化事件（每行一个 JSON 对象）
            events.txt      同一批事件的可读文本
            state.json      导出时的运行状态、客户端作用域、权限和环境
            exit-info.json  本应用最近几次进程退出原因
            crashes/        本应用未捕获异常记录（仅类名和调用栈帧）

            未包含：系统 logcat、dmesg、其他应用的数据、其他进程的 maps、
            /data/tombstones、/data/anr、Magisk 模块列表。
            普通应用无法读取这些系统级目录；诊断包只覆盖本应用作用域。

            默认不包含消息正文、通知标题正文、RegistrationID 或设备标识。
            如果导出前手动开启了对应日志开关，请把压缩包视为敏感材料。
            """;

    private DiagnosticPackage() {}

    static String fileName(Date date) {
        return "opush-diag-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT)
                .format(date) + ".zip";
    }

    static void write(Context context, OutputStream destination) throws Exception {
        byte[] events = readEvents(context);
        var state = DiagnosticSnapshot.build(context);
        var entries = new LinkedHashMap<String, byte[]>();
        entries.put("events.jsonl", events);
        entries.put("events.txt", renderText(events));
        entries.put("state.json", pretty(state));
        entries.put("exit-info.json", pretty(exitInfo(context)));
        addCrashes(context, entries);
        entries.put("summary.txt", summary(context, state, events).getBytes(StandardCharsets.UTF_8));
        entries.put("README.txt", README.getBytes(StandardCharsets.UTF_8));
        byte[] manifest = pretty(manifest(context, state, entries, events));
        try (var zip = new ZipOutputStream(new BufferedOutputStream(destination))) {
            put(zip, "manifest.json", manifest);
            for (var entry : entries.entrySet()) put(zip, entry.getKey(), entry.getValue());
        }
    }

    private static byte[] readEvents(Context context) {
        var output = new ByteArrayOutputStream();
        for (File file : DiagnosticLog.history(context)) {
            if (output.size() >= MAX_EVENTS_BYTES) break;
            try (var input = new FileInputStream(file)) {
                byte[] buffer = new byte[8192];
                int read;
                while (output.size() < MAX_EVENTS_BYTES
                        && (read = input.read(buffer)) > 0) {
                    output.write(buffer, 0, Math.min(read, (int) (MAX_EVENTS_BYTES - output.size())));
                }
            } catch (Exception ignored) {
                // A file removed mid-export stays out of the package.
            }
        }
        return output.toByteArray();
    }

    private static byte[] renderText(byte[] events) {
        var text = new StringBuilder();
        for (String line : new String(events, StandardCharsets.UTF_8).split("\n")) {
            if (line.isEmpty()) continue;
            try {
                var item = new JSONObject(line);
                text.append(item.optString("ts")).append("  ")
                        .append(item.optString("msg")).append('\n');
            } catch (Exception ignored) {
                // A line truncated by rotation is dropped from the rendered view only.
            }
            if (text.length() >= MAX_TEXT_CHARS) break;
        }
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static JSONObject exitInfo(Context context) {
        var root = new JSONObject();
        var entries = new JSONArray();
        try {
            var manager = context.getSystemService(ActivityManager.class);
            if (manager != null) {
                for (var info : manager.getHistoricalProcessExitReasons(
                        context.getPackageName(), 0, 8)) {
                    var item = new JSONObject();
                    put(item, "timestamp", info.getTimestamp());
                    put(item, "reason", info.getReason());
                    put(item, "importance", info.getImportance());
                    put(item, "pss", info.getPss());
                    put(item, "rss", info.getRss());
                    put(item, "status", info.getStatus());
                    entries.put(item);
                }
            }
        } catch (Exception unavailable) {
            put(root, "unavailable", "system-api");
        }
        put(root, "entries", entries);
        return root;
    }

    private static void addCrashes(Context context, LinkedHashMap<String, byte[]> entries) {
        var crashes = DiagnosticLog.crashes(context);
        for (int i = 0; i < crashes.size() && i < 3; i++) {
            File file = crashes.get(i);
            try (var input = new FileInputStream(file)) {
                byte[] data = new byte[(int) Math.min(file.length(), MAX_CRASH_BYTES)];
                int offset = 0;
                while (offset < data.length) {
                    int read = input.read(data, offset, data.length - offset);
                    if (read <= 0) break;
                    offset += read;
                }
                if (offset > 0) entries.put("crashes/" + file.getName(),
                        java.util.Arrays.copyOf(data, offset));
            } catch (Exception ignored) {
            }
        }
    }

    private static String summary(Context context, JSONObject state, byte[] events) {
        var device = state.optJSONObject("device");
        var runtime = state.optJSONObject("runtime");
        var notifications = state.optJSONObject("notifications");
        var window = captureWindow(events);
        var text = new StringBuilder()
                .append("OPlusPush 诊断包\n")
                .append("生成时间: ").append(DiagnosticLog.now()).append('\n')
                .append("应用: ").append(context.getPackageName()).append(' ')
                .append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.VERSION_CODE)
                .append(")\n")
                .append("设备: ").append(device == null ? "" : device.optString("manufacturer"))
                .append(' ').append(device == null ? "" : device.optString("model"))
                .append("  sdk=").append(device == null ? "" : device.optInt("sdk"))
                .append("  abi=").append(device == null ? "" : device.optJSONArray("abis"))
                .append('\n')
                .append("服务: enabled=").append(runtime == null || runtime.optBoolean("serviceEnabled"))
                .append(" status=").append(runtime == null ? "" : runtime.optString("serviceStatus"))
                .append(" phase=").append(runtime == null ? "" : runtime.optString("sessionPhase"))
                .append(" online=").append(runtime != null && runtime.optBoolean("sessionOnline"))
                .append('\n')
                .append("客户端: total=").append(state.optJSONArray("clients") == null
                        ? 0 : state.optJSONArray("clients").length())
                .append(" registered=").append(runtime == null ? 0 : runtime.optInt("registeredApps"))
                .append('\n')
                .append("委托: enabled=").append(runtime != null && runtime.optBoolean("delegationEnabled"))
                .append(" status=").append(runtime == null ? "" : runtime.optString("delegationStatus"))
                .append('\n')
                .append("通知: enabled=").append(notifications != null
                        && notifications.optBoolean("enabled"))
                .append(" channels=").append(notifications == null
                        || notifications.optJSONArray("channels") == null ? 0
                        : notifications.optJSONArray("channels").length())
                .append('\n')
                .append("事件: ").append(window.optInt("count"))
                .append(" 条  ").append(window.optString("from"))
                .append(" -> ").append(window.optString("to")).append('\n')
                .append("脱敏: ").append(state.optJSONObject("logOptions")).append('\n')
                .append("\n最近事件:\n");
        var lines = new String(events, StandardCharsets.UTF_8).split("\n");
        int start = Math.max(0, lines.length - 40);
        for (int i = start; i < lines.length; i++) {
            try {
                var item = new JSONObject(lines[i]);
                text.append(item.optString("ts")).append("  ")
                        .append(item.optString("msg")).append('\n');
            } catch (Exception ignored) {
            }
        }
        return text.toString();
    }

    private static JSONObject manifest(Context context, JSONObject state,
            LinkedHashMap<String, byte[]> entries, byte[] events) {
        var manifest = new JSONObject();
        put(manifest, "schema", 1);
        put(manifest, "generatedAt", DiagnosticLog.now());
        put(manifest, "package", context.getPackageName());
        put(manifest, "app", state.optJSONObject("app"));
        put(manifest, "device", state.optJSONObject("device"));
        put(manifest, "captureWindow", captureWindow(events));
        put(manifest, "redaction", state.optJSONObject("logOptions"));
        put(manifest, "excluded", new JSONArray(java.util.List.of(
                "system logcat", "dmesg", "tombstones", "anr", "other apps' data",
                "other processes' maps", "Magisk modules")));
        var files = new JSONArray();
        for (var entry : entries.entrySet()) {
            var item = new JSONObject();
            put(item, "path", entry.getKey());
            put(item, "bytes", entry.getValue().length);
            put(item, "sha256", sha256(entry.getValue()));
            files.put(item);
        }
        put(manifest, "files", files);
        return manifest;
    }

    private static JSONObject captureWindow(byte[] events) {
        var window = new JSONObject();
        String first = "";
        String last = "";
        int count = 0;
        for (String line : new String(events, StandardCharsets.UTF_8).split("\n")) {
            if (line.isEmpty()) continue;
            count++;
            try {
                String timestamp = new JSONObject(line).optString("ts");
                if (!timestamp.isEmpty()) {
                    if (first.isEmpty()) first = timestamp;
                    last = timestamp;
                }
            } catch (Exception ignored) {
            }
        }
        put(window, "from", first);
        put(window, "to", last);
        put(window, "count", count);
        return window;
    }

    private static byte[] pretty(JSONObject object) {
        try {
            return object.toString(2).getBytes(StandardCharsets.UTF_8);
        } catch (Exception invalid) {
            return "{}".getBytes(StandardCharsets.UTF_8);
        }
    }

    private static String sha256(byte[] value) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(value);
            var text = new StringBuilder(digest.length * 2);
            for (byte item : digest) text.append(String.format(Locale.ROOT, "%02x", item));
            return text.toString();
        } catch (Exception unavailable) {
            return "unavailable";
        }
    }

    private static void put(ZipOutputStream zip, String name, byte[] data) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }

    private static void put(JSONObject item, String key, Object value) {
        try {
            item.put(key, value == null ? JSONObject.NULL : value);
        } catch (Exception ignored) {
        }
    }
}
