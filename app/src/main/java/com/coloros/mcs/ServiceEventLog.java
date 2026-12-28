package com.coloros.mcs;

import android.content.Context;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Fixed events plus bounded, opt-in metadata for received push messages. */
final class ServiceEventLog {
    static final String STATE = "service_event_log";
    private static final String LOG_VERSION = "version_code";
    static final String SETTINGS = "service_event_log_settings";
    static final String OPTION_MESSAGE_BODY = "message_body";
    static final String OPTION_AUTH_INPUTS = "auth_inputs";
    static final String OPTION_REGISTRATION_ID = "registration_id";
    static final String OPTION_DEVICE_ID = "device_id";
    static final String OPTION_HEARTBEAT = "heartbeat";
    private static final String LIMIT = "history_limit";
    private static final String MERGE = "merge_heartbeats";
    private static final java.util.regex.Pattern LINE_INDENT =
            java.util.regex.Pattern.compile("(?m)^[ \\t]+");
    private static final int MAX_SENSITIVE_CHARS = 2048;
    private static final String LOG_TAG = "OPlusPush";

    record ReceivedPush(int sequence, String pushType, String messageId, String taskId,
            String app, String mini, String route, int payloadBytes, int messageType,
            int notifyId, String wireFields, String classification, String requestedChannel,
            int titleLength, int contentLength, boolean hasLogo, boolean hasOptionIcon,
            String registrationId, String deviceId, String title, String content) {}

    private record LogOptions(boolean messageBody, boolean authInputs,
            boolean registrationId, boolean deviceId) {}

    private ServiceEventLog() {}

    static synchronized void record(Context context, String event) {
        recordEvent(context, event, "", false);
    }

    /** Only fixed codes and exception types are accepted; never log exception text or stack traces. */
    static synchronized void recordDiagnostic(Context context, String event, String app,
            String stage, String reason, String errorType) {
        recordDiagnostic(context, event, app, stage, reason, errorType, null);
    }

    static synchronized void recordDiagnostic(Context context, String event, String app,
            String stage, String reason, String errorType, Integer exitCode) {
        try {
            recordEvent(context, event, diagnosticDetail(app, stage, reason, errorType)
                    + (exitCode == null ? "" : "  exit=" + exitCode), true);
        } catch (RuntimeException unavailable) { logStorageFailure(unavailable); }
    }

    static synchronized void recordRegistration(Context context, String event, String app, String stage,
            String errorType, int httpStatus, int serverCode) {
        try {
            recordEvent(context, event, diagnosticDetail(app, stage, event, errorType)
                    + "  http=" + httpStatus + "  serverCode=" + serverCode, true);
        } catch (RuntimeException unavailable) { logStorageFailure(unavailable); }
    }

    static synchronized void recordConnectionFailure(Context context, String stage, String reason,
            String errorType, int httpStatus, int connackCode) {
        recordConnectionFailure(context, stage, reason, errorType, httpStatus, connackCode, "");
    }

    static synchronized void recordConnectionFailure(Context context, String stage, String reason,
            String errorType, int httpStatus, int connackCode, String detail) {
        try {
            recordEvent(context, "SESSION_ATTEMPT_FAILED", diagnosticDetail("", stage, reason, errorType)
                    + "  http=" + httpStatus + "  connack=" + connackCode
                    + (detail == null ? "" : safe(detail, 200)), true);
        } catch (RuntimeException unavailable) { logStorageFailure(unavailable); }
    }

    static synchronized void recordTargetUnavailable(Context context, String app, int sequence) {
        try {
            recordEvent(context, "PUSH_TARGET_UNAVAILABLE",
                    diagnosticDetail(app, "CONSUME_MESSAGE", "TARGET_MISSING", "NameNotFoundException")
                            + "  seq=" + Math.max(0, sequence), true);
        } catch (RuntimeException unavailable) { logStorageFailure(unavailable); }
    }

    static synchronized void recordPushRevoke(Context context, String app, int sequence,
            int revokeType, int level, int notifyId, int cancelled) {
        try {
            recordEvent(context, "PUSH_REVOKE_RECEIVED",
                    diagnosticDetail(app, "REVOKE_MESSAGE", "COMPLETED", "none")
                            + "  seq=" + Math.max(0, sequence)
                            + "  revokeType=" + revokeType
                            + "  level=" + level
                            + "  notifyId=" + notifyId
                            + "  cancelled=" + Math.max(0, cancelled), true);
        } catch (RuntimeException unavailable) { logStorageFailure(unavailable); }
    }

    static synchronized void recordPushRejected(Context context, String app, int sequence, int cursor, String reason) {
        try {
            recordEvent(context, "PUSH_MESSAGE_REJECTED",
                    diagnosticDetail(app, "REJECT_MESSAGE", reason, "ProtocolException")
                            + "  seq=" + sequence + "  cursor=" + cursor, true);
        } catch (RuntimeException unavailable) { logStorageFailure(unavailable); }
    }

    static synchronized void recordBatchOrder(Context context, int size, int index, int previous,
            int sequence, int cursor, String reason) {
        try {
            recordEvent(context, "PUSH_BATCH_ORDER", "  reason=" + safe(reason, 32)
                    + "  batchSize=" + size + "  batchIndex=" + index + "  previousSequence=" + previous
                    + "  seq=" + sequence + "  cursor=" + cursor, true);
        } catch (RuntimeException unavailable) { logStorageFailure(unavailable); }
    }

    static synchronized void recordNotificationSuppressed(Context context, String app, int sequence,
            java.net.ProtocolException failure) {
        String reason = failure.getMessage();
        String event = "NOTIFICATION_SUPPRESSED";
        String stage = "NOTIFICATION_POST";
        String detail = "  seq=" + sequence;
        if (failure instanceof NotificationPublisher.Disabled disabled) {
            stage = disabled.route;
            if (disabled.channel) {
                event = "NOTIFICATION_CHANNEL_DISABLED";
                detail += "  importance=0";
            } else {
                event = "LOCAL".equals(stage) ? "PROVIDER_NOTIFICATIONS_DISABLED" : "TARGET_NOTIFICATIONS_DISABLED";
                detail += "  notificationsEnabled=false";
            }
        } else if ("NOTIFICATION_PERMISSION_REQUIRED".equals(reason)) {
            event = "PROVIDER_NOTIFICATIONS_DISABLED";
            stage = "LOCAL";
        }
        try {
            recordEvent(context, event, diagnosticDetail(app, stage, reason, "none") + detail, false);
        } catch (RuntimeException unavailable) { logStorageFailure(unavailable); }
    }

    static synchronized void recordPushSkipped(Context context, int sequence, String type, String reason) {
        try {
            recordEvent(context, "PUSH_MESSAGE_SKIPPED",
                    diagnosticDetail("", "SKIP_MESSAGE", reason, "UnsupportedOperationException")
                            + "  seq=" + Math.max(0, sequence)
                            + "  type=" + safe(type, 8), true);
        } catch (RuntimeException unavailable) { logStorageFailure(unavailable); }
    }

    static synchronized void recordEnvelopeSkipped(Context context, java.util.Set<String> variants) {
        try {
            recordEvent(context, "PUSH_ENVELOPE_SKIPPED",
                    "  variants=" + safe(String.join(",", variants), 120), true);
        } catch (RuntimeException unavailable) { logStorageFailure(unavailable); }
    }

    static synchronized void recordMessageRetry(Context context, int sequence, int cursor,
            String reason, int attempt, int limit) {
        try {
            recordEvent(context, "PUSH_MESSAGE_RETRY",
                    diagnosticDetail("", "MESSAGE_RETRY", reason, "ProtocolException")
                            + "  seq=" + sequence + "  cursor=" + cursor
                            + "  attempt=" + Math.max(1, attempt) + "/" + Math.max(1, limit), true);
        } catch (RuntimeException unavailable) { logStorageFailure(unavailable); }
    }

    static synchronized void recordMessageIsolated(Context context, int sequence, String reason) {
        try {
            recordEvent(context, "PUSH_MESSAGE_ISOLATED",
                    diagnosticDetail("", "MESSAGE_ISOLATE", reason, "ProtocolException")
                            + "  seq=" + Math.max(0, sequence), true);
        } catch (RuntimeException unavailable) { logStorageFailure(unavailable); }
    }

    static synchronized void recordQueueBlocked(Context context, int cursor, String reason,
            int channel, int type, int bytes, boolean aligned) {
        try {
            recordEvent(context, "PUSH_QUEUE_BLOCKED",
                    diagnosticDetail("", "MESSAGE_BLOCKED", reason, "ProtocolException")
                            + "  cursor=" + cursor + "  channel=" + channel + "  type=" + type
                            + "  bytes=" + Math.max(0, bytes) + "  aligned=" + aligned, true);
        } catch (RuntimeException unavailable) { logStorageFailure(unavailable); }
    }

    static synchronized void recordQueueReset(Context context, int cursor) {
        try {
            recordEvent(context, "UI_MESSAGE_QUEUE_RESET", "  cursor=" + cursor, true);
        } catch (RuntimeException unavailable) { logStorageFailure(unavailable); }
    }

    private static void logStorageFailure(RuntimeException failure) {
        android.util.Log.w(LOG_TAG, "诊断日志保存失败  error=" + exceptionType(failure));
    }

    private static String diagnosticDetail(String app, String stage, String reason, String errorType) {
        String target = app != null && app.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
                && app.length() <= 160 ? app : "";
        return (target.isEmpty() ? "" : "  app=" + target)
                + "  stage=" + diagnosticCode(stage)
                + "  reason=" + diagnosticCode(reason)
                + "  error=" + diagnosticType(errorType);
    }

    static String exceptionType(Throwable failure) {
        return failure == null ? "none" : diagnosticType(failure.getClass().getSimpleName());
    }

    static String diagnosticType(String type) {
        return java.util.Set.of("none", "SecurityException", "IllegalArgumentException", "IllegalStateException",
                "IOException", "FileNotFoundException", "InterruptedException", "TimeoutException",
                "ClassNotFoundException", "NoSuchMethodException", "NoSuchFieldException",
                "IllegalAccessException", "InvocationTargetException", "NameNotFoundException",
                "NoSuchMethodError", "NoSuchFieldError", "NoClassDefFoundError", "UnsatisfiedLinkError",
                "ExceptionInInitializerError", "LinkageError", "NullPointerException", "RemoteException",
                "DeadObjectException", "SocketTimeoutException", "ConnectException", "UnknownHostException",
                "SSLHandshakeException", "SSLException", "ProtocolException", "RuntimeException",
                "ExecutionException", "JSONException", "EOFException", "SocketException", "Refused",
                "UnsupportedOperationException", "InvalidKeyException", "InvalidKeySpecException",
                "GeneralSecurityException", "BadPaddingException", "IllegalBlockSizeException",
                "OTHER").contains(type == null ? "" : type) ? type : "OTHER";
    }

    private static String diagnosticCode(String value) {
        return value != null && value.matches("[A-Z][A-Z0-9_]{0,63}") ? value : "UNKNOWN";
    }

    private static void recordEvent(Context context, String event, String detail, boolean diagnostic) {
        if ("SESSION_HEARTBEAT".equals(event) && !heartbeatEnabled(context)) return;
        String message = switch (event) {
            case "SETUP_IMPORTING" -> "正在导入并校验运行时";
            case "SETUP_RUNTIME_IMPORTED" -> "运行时导入成功";
            case "SETUP_VALIDATING" -> "开始检查本机配置";
            case "SETUP_CHECKING_PROTOCOL" -> "正在进行离线协议检查";
            case "SETUP_ENROLLING_CN" -> "开始设备登记";
            case "SETUP_SETUP_COMPLETE" -> "本机配置完成";
            case "SETUP_SETUP_FAILED" -> "配置失败，请查看失败阶段和异常类型";
            case "SETUP_IMPORT_REJECTED" -> "未接受运行时文件，请从文件选择器重新选择";
            case "SETUP_OPEN_APP_REQUIRED", "SERVICE_OPEN_APP_REQUIRED" -> "后台启动受限，请打开应用后重试";
            case "REQUEST_STAGED_IN_MEMORY" -> "收到应用的 SDK 注册请求";
            case "REQUEST_REJECTED" -> "应用注册请求未通过校验";
            case "APP_REGISTRATION_ACCEPTED" -> "应用登记已被云端接受";
            case "APP_REGISTRATION_FAILED" -> "应用登记失败";
            case "SDK_REGISTRATION_STARTED" -> "已接收 startService 注册请求（调用方尚未验证）";
            case "SDK_REGISTRATION_CLAIM_CHECKED" -> "已核验注册请求中的已安装目标，调用方 UID 不可确认";
            case "SDK_REGISTRATION_VERIFIED" -> "已核验实际 SDK 注册请求";
            case "APP_REGISTRATION_REUSED" -> "已复用云端接受的历史登记";
            case "DEVICE_ENROLLMENT_FAILED" -> "设备登记失败";
            case "DEVICE_RESPONSE_NOT_ACCEPTED" -> "设备登记响应未被接受";
            case "CALLBACK_DISPATCHED" -> "Android 已接受注册回调投递请求（未确认 SDK 接收）";
            case "CALLBACK_DISPATCH_FAILED" -> "向应用投递注册回调失败";
            case "SDK_STATISTICS_ACCEPTED" -> "已接收应用统计批次";
            case "SDK_COMMAND_REJECTED" -> "SDK 请求未通过安全、状态或参数校验";
            case "SDK_SETTINGS_USER_ACTION_REQUIRED" -> "请点按通知打开应用通知设置";
            case "NOTIFICATION_CLICK_LAUNCHER_FALLBACK" -> "通知跳转目标不可用，已回退应用首页";
            case "NOTIFICATION_CLICK_UNAVAILABLE" -> "无法打开目标应用，保留通知内容";
            case "PUSH_BATCH_ORDER" -> "推送批次序号异常";
            case "NOTIFICATION_CLICK_JUMP_ENCODE_FAILED" -> "通知跳转上下文加密失败，已保留应用首页跳转";
            case "LIQUID_ACTION_UNAVAILABLE" -> "实时任务操作暂不可用";
            case "DELEGATE_CONFIGURING" -> "正在配置应用的通知委托";
            case "DELEGATE_CONFIGURED" -> "应用通知委托已配置";
            case "DELEGATE_NOT_CONFIGURED" -> "通知委托未配置，保留现有通知发送能力";
            case "DELEGATE_REVOKED" -> "已撤销 Framework 的通知委托，保留其他应用的委托";
            case "DELEGATE_REVOKE_FAILED" -> "部分通知委托撤销失败，请查看各应用诊断后重试";
            case "DELEGATE_RETRY_SCHEDULED" -> "通知委托暂时失败，已安排有限重试";
            case "DELEGATE_WAIT_FAILED" -> "等待通知委托配置未完成，继续选择可用通知路径";
            case "NOTIFICATION_PUBLISH_DIAGNOSTIC" -> "通知发布诊断";
            case "PUSH_TARGET_UNAVAILABLE" -> "推送目标应用不可用，已跳过该消息";
            case "PUSH_REVOKE_RECEIVED" -> "收到推送撤销消息";
            case "NOTIFICATION_SUPPRESSED" -> "通知无法展示，已跳过";
            case "TARGET_NOTIFICATIONS_DISABLED" -> "目标应用通知已关闭，已跳过本条通知";
            case "PROVIDER_NOTIFICATIONS_DISABLED" -> "OPush 通知已关闭，已跳过本条通知";
            case "NOTIFICATION_CHANNEL_DISABLED" -> "通知频道已关闭，已跳过本条通知";
            case "PUSH_MESSAGE_REJECTED" -> "推送消息校验失败，已停止会话";
            case "PUSH_MESSAGE_SKIPPED" -> "推送消息类型当前未处理，已确认并跳过";
            case "PUSH_ENVELOPE_SKIPPED" -> "推送信封变体当前未处理，已确认并继续";
            case "PUSH_MESSAGE_RETRY" -> "推送消息处理失败，准备重试";
            case "PUSH_MESSAGE_ISOLATED" -> "推送消息无法处理，已隔离并继续";
            case "PUSH_QUEUE_BLOCKED" -> "推送消息无法处理，自动重试已暂停";
            case "UI_MESSAGE_QUEUE_RESET" -> "已重置消息队列";
            case "SERVICE_SESSION_START_REQUESTED" -> "请求启动推送连接";
            case "SERVICE_SETUP_REQUIRED" -> "SDK 接入端点已启动，等待完成配置";
            case "SERVICE_DISABLED" -> "服务已停用，自动恢复已关闭";
            case "SESSION_STARTING" -> "正在启动推送服务";
            case "SESSION_CONNECTING" -> "正在连接推送服务器";
            case "SESSION_ATTEMPT_FAILED" -> "本次推送连接未完成";
            case "SESSION_ATTEMPT_GUARD_FAILED" -> "连接尝试状态校验失败，已停止";
            case "SESSION_INTERRUPTED" -> "推送连接处理被中断";
            case "SESSION_PROCESS_INTERRUPTED" -> "上次推送进程被中断";
            case "SESSION_USER_STOP" -> "用户请求停止推送连接";
            case "PENDING_REQUEST_PRESERVED" -> "已有待处理注册请求，保留原请求";
            case "SESSION_PREPARING" -> "正在准备连接资料";
            case "SESSION_CONNECTED" -> "推送连接成功，云端已接受会话";
            case "SESSION_WAITING_NETWORK" -> "等待可用网络";
            case "SESSION_WAITING_DEVICE_IDLE" -> "设备进入休眠，暂停连接并等待恢复";
            case "SESSION_BACKOFF" -> "连接中断，等待重连";
            case "SESSION_RECONNECT_FAILED" -> "连续 3 次连接失败，正在重试";
            case "SESSION_OFFLINE_TIMEOUT" -> "推送连接已离线 60 秒";
            case "SESSION_INPUTS_FAILED" -> "连接资料校验失败";
            case "SESSION_CONNECTION_FAILED" -> "连接失败，服务已停止";
            case "SESSION_RETRY_LIMIT" -> "连续连接失败，已停止重试";
            case "SESSION_LOCAL_FAILURE" -> "本机连接处理失败";
            case "SESSION_MESSAGE_BLOCKED" -> "消息无法处理，推送服务已暂停";
            case "SESSION_STOPPED" -> "推送连接已停止";
            case "SESSION_SERVICE_DESTROYED" -> "服务进程结束，保留恢复状态";
            case "SESSION_HEARTBEAT" -> "收到云端心跳响应";
            case "AUTO_BOOT" -> "开机后自动恢复服务";
            case "AUTO_UPDATE" -> "应用更新后自动恢复服务";
            case "UI_CLIENT_PAUSED" -> "从控制台暂停了客户端推送";
            case "UI_CLIENT_RESUMED" -> "从控制台恢复了客户端推送";
            case "UI_NOTIFICATIONS_ON" -> "从控制台开启了客户端通知";
            case "UI_NOTIFICATIONS_OFF" -> "从控制台关闭了客户端通知";
            case "UI_NOTIFICATION_SETTINGS" -> "从控制台打开应用通知设置";
            case "UI_NOTIFICATIONS_CLEARED" -> "已清除该客户端由 Framework 管理的通知";
            case "UI_CLIENT_REREGISTRATION_REQUESTED" -> "已记录重注册请求，等待实际 SDK 提交";
            case "UI_CLIENT_REREGISTRATION_LAUNCH_FAILED" -> "重注册请求已保存，但目标应用未成功打开";
            case "APP_UNREGISTRATION_ACCEPTED" -> "应用旧登记已由云端确认注销";
            case "UI_PING_REQUESTED" -> "从控制台请求即时心跳";
            case "UI_SERVICE_RESTARTED" -> "从控制台重启推送服务";
            case "UI_SETUP_REQUESTED" -> "从控制台启动设备登记与连接配置";
            case "UI_ICON_REFRESH_REQUESTED" -> "从控制台更新通知图标库";
            case "UI_ICON_REFRESH_REJECTED" -> "通知图标库更新请求过于频繁或当前正在更新";
            case "UI_DELEGATION_RETRY_REQUESTED" -> "从控制台重新配置通知委托";
            case "UI_DELEGATION_ENABLED" -> "从控制台开启通知委托";
            case "UI_DELEGATION_DISABLED" -> "从控制台确认关闭通知委托";
            case "LOG_EXPORT_FAILED" -> "日志导出失败，请查看保存阶段和异常类型";
            case "DIAGNOSTIC_EXPORTED" -> "已导出完整诊断包";
            case "DIAGNOSTIC_EXPORT_FAILED" -> "诊断包导出失败，请查看保存阶段和异常类型";
            case "UI_ZYGISK_TARGETS_SAVED" -> "已保存 Zygisk 目标应用列表";
            case "UI_ZYGISK_TARGETS_PENDING" -> "目标列表已保存在本地，尚未写入 Zygisk 模块";
            case "UI_ZYGISK_CONFIG_FAILED" -> "Zygisk 配置失败，原有规则保持不变";
            case "UI_ZYGISK_STATUS_FAILED" -> "读取 Zygisk 模块配置失败";
            default -> null;
        };
        if (message == null) return;
        var state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE);
        String signature = event + detail;
        // Repeated failures are separate attempts. Only consecutive identical status transitions collapse.
        if (!diagnostic && signature.equals(state.getString("last_event", ""))
                && !"SESSION_HEARTBEAT".equals(event)) return;
        storeAndLog(context, event, timestamp() + "  " + message + "  event=" + event + detail);
        state.edit().putString("last_event", signature).apply();
    }

    static synchronized void recordIconRefresh(Context context, String detail) {
        storeAndLog(context, "ICON_REFRESH", timestamp() + "  图标库更新  " + safe(detail, 240));
    }

    static synchronized void recordPushReceived(Context context, ReceivedPush push) {
        if (push == null) return;
        LogOptions options = options(context);
        String scope = safe(push.app(), 160)
                + (push.mini() == null || push.mini().isEmpty() ? "" : " / " + safe(push.mini(), 160));
        StringBuilder line = new StringBuilder(timestamp())
                .append("  收到推送  seq=").append(push.sequence())
                .append("  type=").append(safe(push.pushType(), 24))
                .append("  id=").append(shortHash(push.messageId()))
                .append("  task=").append(shortHash(push.taskId()))
                .append("  app=").append(scope)
                .append("  route=").append(safe(push.route(), 24))
                .append("  bytes=").append(Math.max(0, push.payloadBytes()));
        if (push.messageType() > 0)
            line.append("  dataType=").append(push.messageType());
        if (!push.wireFields().isEmpty())
            line.append("  wire=").append(safe(push.wireFields(), 160));
        if (!push.classification().isEmpty())
            line.append("  classify=").append(safe(push.classification(), 40));
        if (!push.requestedChannel().isEmpty())
            line.append("  channel=").append(shortHash(push.requestedChannel()));
        if (push.notifyId() != 0) line.append("  notifyId=").append(push.notifyId());
        line.append("  titleLen=").append(Math.max(0, push.titleLength()))
                .append("  bodyLen=").append(Math.max(0, push.contentLength()))
                .append("  images=").append(push.hasLogo() ? "logo" : "-")
                .append(push.hasOptionIcon() ? "+option" : "");
        if (options.registrationId() && !push.registrationId().isEmpty())
            line.append("  registrationId=").append(safe(push.registrationId(), 512));
        if (options.deviceId() && !push.deviceId().isEmpty())
            line.append("  deviceId=").append(safe(push.deviceId(), 256));
        if (options.messageBody()) {
            if (!push.title().isEmpty()) line.append("  title=\"").append(body(push.title())).append('"');
            if (!push.content().isEmpty()) line.append("  body=\"").append(body(push.content())).append('"');
        }
        storeAndLog(context, "PUSH_RECEIVED", line.toString());
    }

    static synchronized void recordNotification(Context context, String app, String mini, int id,
            String channel, String classification, String delivery) {
        recordNotification(context, app, mini, id, channel, classification, delivery, "", "");
    }

    static synchronized void recordNotification(Context context, String app, String mini, int id,
            String channel, String classification, String delivery, String title, String content) {
        String scope = safe(app, 160) + (mini == null || mini.isEmpty() ? "" : " / " + safe(mini, 160));
        StringBuilder line = new StringBuilder(timestamp())
                .append("  收到通知 ").append(scope).append("  id=").append(id)
                .append("  类型=").append(safe(classification, 32))
                .append("  频道=").append(safe(channel, 96))
                .append("  发布=").append(safe(delivery, 32));
        if (options(context).messageBody()) {
            if (title != null && !title.isEmpty()) line.append("  title=\"").append(body(title)).append('"');
            if (content != null && !content.isEmpty()) line.append("  body=\"").append(body(content)).append('"');
        }
        storeAndLog(context, "NOTIFICATION_RECEIVED", line.toString());
    }

    static synchronized void recordNotificationIcon(Context context, String app, String source, Integer color) {
        storeAndLog(context, "NOTIFICATION_ICON", timestamp() + "  通知图标  app=" + safe(app, 160)
                + "  source=" + safe(source, 32) + "  accent="
                + (color == null ? "default" : String.format(Locale.ROOT, "#%08x", color)));
    }

    /** Enabled by the auth-input log option; values are reduced to digests and lengths. */
    static synchronized void recordAuthInputSummary(Context context, String deviceId,
            String providerKey, String providerSecret, byte[] metadata) {
        if (!options(context).authInputs()) return;
        String line = timestamp() + "  认证输入摘要  设备=" + shortHash(deviceId)
                + "  providerKey=" + shortHash(providerKey) + "/" + length(providerKey)
                + "  providerSecret=" + shortHash(providerSecret) + "/" + length(providerSecret)
                + "  metadata=" + shortHash(metadata) + "/" + (metadata == null ? 0 : metadata.length);
        storeAndLog(context, "AUTH_INPUT_SUMMARY", line);
    }

    private static void storeAndLog(Context context, String event, String line) {
        android.util.Log.i(LOG_TAG, line);
        DiagnosticLog.append(context, "INFO", event, line);
        appendLine(context, line);
    }

    private static void appendLine(Context context, String line) {
        var state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE);
        int limit = limit(context);
        String previous = state.getString("lines", "");
        int count = state.getInt("line_count", -1);
        if (count < 0) count = (int) previous.chars().filter(value -> value == '\n').count();
        int start = 0;
        while (count >= limit) {
            int next = previous.indexOf('\n', start);
            if (next < 0) break;
            start = next + 1;
            count--;
        }
        var edit = state.edit().putString("lines", previous.substring(start) + line + "\n")
                .putInt("line_count", count + 1);
        if (hasSensitiveFields(line) || start > 0 && hasSensitiveFields(previous.substring(0, start)))
            edit.putBoolean("sensitive_history", true);
        edit.apply();
    }

    private static boolean hasSensitiveFields(String lines) {
        return lines.contains("  body=\"") || lines.contains("  title=\"")
                || lines.contains("  registrationId=") || lines.contains("  deviceId=")
                || lines.contains("  认证输入摘要  ");
    }

    static boolean hasSensitiveLogs(Context context, boolean includeHistory) {
        return hasSensitiveFields(storedLines(context)) || includeHistory
                && context.getSharedPreferences(STATE, 0).getBoolean("sensitive_history", false);
    }

    static int limit(Context context) {
        return context.getSharedPreferences(SETTINGS, 0).getInt(LIMIT, 500);
    }

    static synchronized void setLimit(Context context, int limit) {
        if (limit != 100 && limit != 500 && limit != 1000 && limit != 5000)
            throw new IllegalArgumentException("Invalid history limit");
        context.getSharedPreferences(SETTINGS, 0).edit().putInt(LIMIT, limit).apply();
        var state = context.getSharedPreferences(STATE, 0);
        String lines = state.getString("lines", "");
        int offset = lines.length() - 1;
        for (int retained = 0; retained < limit; retained++) {
            offset = lines.lastIndexOf('\n', offset - 1);
            if (offset < 0) return;
        }
        var edit = state.edit().putString("lines", lines.substring(offset + 1)).putInt("line_count", limit);
        if (hasSensitiveFields(lines)) edit.putBoolean("sensitive_history", true);
        edit.apply();
    }

    static boolean mergeHeartbeats(Context context) {
        return context.getSharedPreferences(SETTINGS, 0).getBoolean(MERGE, true);
    }

    static void setMergeHeartbeats(Context context, boolean enabled) {
        setOption(context, MERGE, enabled);
    }

    static boolean heartbeatEnabled(Context context) {
        return context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).getBoolean(OPTION_HEARTBEAT, true);
    }
    static void setHeartbeatEnabled(Context context, boolean enabled) {
        setOption(context, OPTION_HEARTBEAT, enabled);
    }

    static boolean messageBodyEnabled(Context context) { return options(context).messageBody(); }
    static boolean authInputsEnabled(Context context) { return options(context).authInputs(); }
    static boolean registrationIdEnabled(Context context) { return options(context).registrationId(); }
    static boolean deviceIdEnabled(Context context) { return options(context).deviceId(); }

    static void setMessageBodyEnabled(Context context, boolean enabled) {
        setOption(context, OPTION_MESSAGE_BODY, enabled);
    }
    static void setAuthInputsEnabled(Context context, boolean enabled) {
        setOption(context, OPTION_AUTH_INPUTS, enabled);
    }
    static void setRegistrationIdEnabled(Context context, boolean enabled) {
        setOption(context, OPTION_REGISTRATION_ID, enabled);
    }
    static void setDeviceIdEnabled(Context context, boolean enabled) {
        setOption(context, OPTION_DEVICE_ID, enabled);
    }

    private static void setOption(Context context, String key, boolean enabled) {
        context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).edit().putBoolean(key, enabled).apply();
    }

    private static LogOptions options(Context context) {
        var state = context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE);
        return new LogOptions(
                state.getBoolean(OPTION_MESSAGE_BODY, false),
                state.getBoolean(OPTION_AUTH_INPUTS, false),
                state.getBoolean(OPTION_REGISTRATION_ID, false),
                state.getBoolean(OPTION_DEVICE_ID, false));
    }

    private static String timestamp() {
        return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT).format(new Date());
    }

    private static int length(String value) {
        return value == null ? 0 : value.length();
    }

    private static String shortHash(String value) {
        if (value == null || value.isEmpty()) return "empty";
        try {
            return hex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8))).substring(0, 12);
        } catch (Exception unavailable) {
            return "unavailable";
        }
    }

    private static String shortHash(byte[] value) {
        if (value == null || value.length == 0) return "empty";
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(value)).substring(0, 12);
        } catch (Exception unavailable) {
            return "unavailable";
        }
    }

    private static String hex(byte[] value) {
        StringBuilder text = new StringBuilder(value.length * 2);
        for (byte item : value) text.append(String.format(Locale.ROOT, "%02x", item));
        return text.toString();
    }

    private static String body(String value) {
        String cleaned = safe(value, MAX_SENSITIVE_CHARS + 1);
        if (cleaned.length() <= MAX_SENSITIVE_CHARS) return cleaned;
        return cleaned.substring(0, MAX_SENSITIVE_CHARS) + "…";
    }

    private static String safe(String value, int max) {
        String source = value == null ? "" : value;
        StringBuilder text = new StringBuilder(source.length());
        source.codePoints().filter(code -> !Character.isISOControl(code))
                .forEach(text::appendCodePoint);
        String cleaned = text.toString();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max);
    }

    static String storedLines(Context context) {
        return context.getSharedPreferences(STATE, Context.MODE_PRIVATE).getString("lines", "");
    }

    static String read(Context context) {
        String lines = storedLines(context);
        return LINE_INDENT.matcher(lines).replaceAll("");
    }

    static String safeForTest(String value, int max) {
        return safe(value, max);
    }

    static synchronized void clearOnUpgrade(Context context) {
        var state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE);
        if (state.getInt(LOG_VERSION, 0) != BuildConfig.VERSION_CODE) clear(context);
    }

    static synchronized void clear(Context context) {
        DiagnosticLog.clear(context);
        context.getSharedPreferences(STATE, Context.MODE_PRIVATE).edit().clear()
                .putInt(LOG_VERSION, BuildConfig.VERSION_CODE).apply();
    }
}
