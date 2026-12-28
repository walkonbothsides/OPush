package com.coloros.mcs;

import java.util.Set;

/** Bounded helper protocol: never accepts shell output or exception messages as diagnostics. */
record NotificationDelegationResult(String status, String stage, String errorType, Integer exitCode) {
    static final String PREFIX = "OPUSH_DELEGATE_V1=";
    private static final Set<String> STATUSES = Set.of(
            "PENDING", "CONFIGURING", "CONFIGURED", "REVOKING", "REVOKED", "NOT_DELEGATED",
            "OTHER_DELEGATE", "TARGET_DISABLED", "IDENTITY_CHANGED", "UID_MISMATCH", "SIGNER_CHANGED",
            "UNSUPPORTED", "ROOT_UNAVAILABLE", "TIMEOUT", "ERROR", "SU_START_FAILED", "COMMAND_FAILED",
            "HELPER_NO_RESULT", "HELPER_INIT_FAILED", "API_INCOMPATIBLE", "SYSTEM_DENIED",
            "VERIFY_FAILED", "INVALID_ARGUMENT", "STATE_WRITE_FAILED", "INTERRUPTED", "SU_FORMAT_UNSUPPORTED");
    private static final Set<String> STAGES = Set.of(
            "UNKNOWN", "ELIGIBILITY", "PIN_IDENTITY", "QUERY_DELEGATE", "QUERY_CHANNEL",
            "BUILD_COMMAND", "START_SU", "WAIT_HELPER", "READ_RESULT", "VALIDATE_ARGUMENTS",
            "CHECK_UID", "INIT_CONTEXT", "CONNECT_SERVICES", "VERIFY_IDENTITY", "CHECK_SETTINGS", "CONFIGURE_CHANNEL",
            "VERIFY_PROVIDER_UID", "VERIFY_TARGET_UID", "VERIFY_TARGET_SIGNER", "VERIFY_PROVIDER_GRANT",
            "SET_DELEGATE", "VERIFY_DELEGATE", "REVOKE_DELEGATE", "VERIFY_REVOKE", "COMPLETE");

    NotificationDelegationResult {
        status = STATUSES.contains(status == null ? "" : status) ? status : "ERROR";
        stage = STAGES.contains(stage == null ? "" : stage) ? stage : "UNKNOWN";
        errorType = ServiceEventLog.diagnosticType(errorType);
    }

    static NotificationDelegationResult of(String status, String stage) {
        return new NotificationDelegationResult(status, stage, "none", null);
    }

    String encode() {
        return PREFIX + status + "|" + stage + "|" + errorType + "|" + (exitCode == null ? "" : exitCode);
    }

    static NotificationDelegationResult parse(String value) {
        if (value != null && value.startsWith(PREFIX)) {
            String[] fields = value.substring(PREFIX.length()).split("\\|", -1);
            if (fields.length == 4 && STATUSES.contains(fields[0]) && STAGES.contains(fields[1])
                    && ServiceEventLog.diagnosticType(fields[2]).equals(fields[2])
                    && (fields[3].isEmpty() || fields[3].matches("[0-9]{1,3}"))) {
                Integer exit = fields[3].isEmpty() ? null : Integer.valueOf(fields[3]);
                if (exit == null || exit <= 255)
                    return new NotificationDelegationResult(fields[0], fields[1], fields[2], exit);
            }
        } else if (value != null && STATUSES.contains(value)) {
            return of(value, "UNKNOWN"); // Existing helpers and persisted results remain readable.
        }
        return of("HELPER_NO_RESULT", "READ_RESULT");
    }

    static NotificationDelegationResult failure(String stage, Throwable failure) {
        Throwable cause = failure;
        for (int i = 0; i < 5 && cause.getCause() != null && cause.getCause() != cause; i++)
            cause = cause.getCause();
        String status = cause instanceof NoSuchMethodException || cause instanceof NoSuchFieldException
                || cause instanceof ClassNotFoundException || cause instanceof LinkageError ? "API_INCOMPATIBLE"
                : cause instanceof SecurityException ? "SYSTEM_DENIED"
                : cause instanceof InterruptedException ? "INTERRUPTED"
                : "CONNECT_SERVICES".equals(stage) ? "HELPER_INIT_FAILED"
                : cause instanceof IllegalArgumentException ? "INVALID_ARGUMENT" : "ERROR";
        return new NotificationDelegationResult(status, stage, ServiceEventLog.exceptionType(cause), null);
    }

    boolean transientFailure() {
        return Set.of("TIMEOUT", "HELPER_NO_RESULT", "INTERRUPTED").contains(status);
    }

    static String label(String status) {
        return switch (status) {
            case "PENDING" -> "等待配置";
            case "CONFIGURING" -> "正在配置";
            case "CONFIGURED" -> "系统委托已配置";
            case "REVOKING" -> "正在撤销";
            case "REVOKED", "NOT_DELEGATED" -> "委托已撤销";
            case "OTHER_DELEGATE" -> "已有其他委托，保留原设置";
            case "TARGET_DISABLED" -> "目标通知已关闭，保留原设置";
            case "IDENTITY_CHANGED" -> "应用身份校验未通过";
            case "SIGNER_CHANGED" -> "应用签名已变化，拒绝沿用旧委托";
            case "UID_MISMATCH" -> "应用 UID 已变化，等待已验证的当前安装登记";
            case "UNSUPPORTED" -> "系统版本不支持";
            case "ROOT_UNAVAILABLE" -> "旧版 Root 执行失败，需重试获取具体原因";
            case "SU_START_FAILED" -> "无法启动 su，请检查 Root 命令是否可用";
            case "SU_FORMAT_UNSUPPORTED" -> "su 未能用受支持的格式切换到目标应用 UID";
            case "COMMAND_FAILED" -> "配置命令异常退出，请查看诊断";
            case "HELPER_NO_RESULT" -> "辅助进程未返回有效结果";
            case "HELPER_INIT_FAILED" -> "配置辅助进程初始化失败";
            case "API_INCOMPATIBLE" -> "当前系统接口不兼容";
            case "SYSTEM_DENIED" -> "系统拒绝此操作";
            case "VERIFY_FAILED" -> "设置后的回读验证失败";
            case "INVALID_ARGUMENT" -> "配置参数校验失败";
            case "STATE_WRITE_FAILED" -> "配置状态保存失败";
            case "TIMEOUT" -> "配置超时";
            case "INTERRUPTED" -> "配置被中断";
            default -> "配置失败，请查看阶段和异常类型";
        };
    }
}
