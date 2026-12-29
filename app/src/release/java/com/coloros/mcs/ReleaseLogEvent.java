package com.coloros.mcs;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

record ReleaseLogEvent(String date, String time, String title, String code, String app,
        String raw, int count) {
    private static final Pattern STAMP = Pattern.compile("^(\\d{2}-\\d{2}) (\\d{2}:\\d{2}:\\d{2})  ");
    private static final Pattern PACKAGE = Pattern.compile("(?:^收到通知 |  app=)([\\w]+(?:\\.[\\w]+)+)");
    private static final Pattern FAILURE = Pattern.compile(
            "FAILED|REJECTED|INTERRUPTED|UNAVAILABLE|BLOCKED|SKIPPED|ISOLATED|BACKOFF|RETRY_LIMIT|NOT_ACCEPTED|BATCH_ORDER|MESSAGE_RETRY|NOT_CONFIGURED");

    static List<ReleaseLogEvent> parse(String lines, boolean merge) {
        var result = new ArrayList<ReleaseLogEvent>();
        String[] records = lines.split("\n");
        for (int index = records.length - 1; index >= 0; index--) {
            if (records[index].isEmpty()) continue;
            var event = from(records[index]);
            if (merge && event.heartbeat()) {
                var raw = new StringBuilder(event.raw);
                int count = 1;
                while (index > 0 && records[index - 1].startsWith(event.date + " ")
                        && records[index - 1].endsWith("  event=SESSION_HEARTBEAT")) {
                    raw.append('\n').append(records[--index]);
                    count++;
                }
                event = new ReleaseLogEvent(event.date, event.time, event.title, event.code,
                        event.app, raw.toString(), count);
            }
            result.add(event);
        }
        return result;
    }

    private static ReleaseLogEvent from(String line) {
        var stamp = STAMP.matcher(line);
        boolean dated = stamp.find();
        String message = dated ? line.substring(stamp.end()) : line;
        int end = message.indexOf("  ");
        String summary = end < 0 ? message : message.substring(0, end);
        int body = message.indexOf("  title=\"");
        if (body < 0) body = message.indexOf("  body=\"");
        String fields = body < 0 ? message : message.substring(0, body);
        String code = "";
        if (summary.startsWith("收到通知 ")) {
            code = "NOTIFICATION_RECEIVED";
            summary = "收到通知";
        } else if (summary.equals("收到推送")) code = "PUSH_RECEIVED";
        else if (summary.equals("通知图标")) code = "NOTIFICATION_ICON";
        else if (summary.equals("认证输入摘要")) code = "AUTH_INPUT_SUMMARY";
        else if (end >= 0 && fields.startsWith("  event=", end)) {
            int next = fields.indexOf(' ', end + 8);
            code = fields.substring(end + 8, next < 0 ? fields.length() : next);
        }
        var packageMatch = PACKAGE.matcher(fields);
        String app = packageMatch.find() ? packageMatch.group(1) : "";
        String title = switch (code) {
            case "SESSION_HEARTBEAT" -> "心跳响应";
            case "SESSION_CONNECTED" -> "长连接已建立";
            case "SESSION_BACKOFF" -> "连接中断";
            case "APP_REGISTRATION_ACCEPTED" -> "应用注册成功";
            case "APP_REGISTRATION_FAILED" -> "应用注册失败";
            case "PUSH_MESSAGE_SKIPPED" -> "推送已跳过";
            case "PUSH_MESSAGE_RETRY" -> "推送处理失败";
            case "PUSH_REVOKE_RECEIVED" -> "收到推送撤销消息";
            default -> ServiceEventLog.eventMessage(code, summary);
        };
        return new ReleaseLogEvent(dated ? stamp.group(1) : "", dated ? stamp.group(2) : "",
                title, code, app, line, 1);
    }

    boolean heartbeat() { return code.equals("SESSION_HEARTBEAT"); }

    boolean failed() {
        return switch (code) {
            case "SESSION_ATTEMPT_FAILED", "SESSION_BACKOFF" -> false;
            case "SESSION_OFFLINE_TIMEOUT" -> true;
            default -> FAILURE.matcher(code).find();
        };
    }

    boolean success() {
        return code.endsWith("_ACCEPTED") || code.equals("SESSION_CONNECTED")
                || code.equals("CALLBACK_DISPATCHED") || code.equals("DELEGATE_CONFIGURED");
    }

    int category() {
        if (code.startsWith("PUSH_") || code.contains("NOTIFICATION") || code.startsWith("DELEGATE_")
                || code.startsWith("LIQUID_")) return 1;
        if (code.contains("REGISTRATION") || code.startsWith("REQUEST_") || code.startsWith("CALLBACK_")
                || code.startsWith("DEVICE_") || code.startsWith("SDK_")) return 2;
        if (code.contains("SESSION_") || code.contains("SERVICE_") || code.contains("PING_")
                || code.equals("AUTH_INPUT_SUMMARY")) return 3;
        return 0;
    }

    boolean matches(int filter, String query, String label) {
        if (filter == 4 ? !failed() : filter != 0 && category() != filter) return false;
        return query.isEmpty() || (title + " " + label + " " + raw).toLowerCase(Locale.ROOT)
                .contains(query.toLowerCase(Locale.ROOT));
    }
}
