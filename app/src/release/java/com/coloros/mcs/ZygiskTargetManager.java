package com.coloros.mcs;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Root-owned OPlus Zygisk app rules. Never replace profile, spoof or process rules. */
final class ZygiskTargetManager {
    private static final String PATH = "/data/adb/opush_zygisk/app.conf";
    private static final String MODULE = "/data/adb/modules/opush_zygisk";
    private static final String MODULES_UPDATE = "/data/adb/modules_update/opush_zygisk";
    private static final String PREF = "zygisk_targets";
    private static final String DIAGNOSTIC = "zygisk_diagnostic";
    private static final String DEFAULT_CONFIG =
            "# OPlus Region Zygisk\nprofile=oplus\nobserve=false\nspoof=on\n";
    private static final int MAX_BYTES = 65536;
    private static final long ROOT_TIMEOUT_SECONDS = 15;
    private static final String[] SU_PATHS = {
            "/debug_ramdisk/su", "/data/adb/ksu/bin/su", "/data/adb/ap/bin/su",
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su"
    };
    private static final int EXIT_ROOT_DENIED = 41;
    private static final int EXIT_MODULE_MISSING = 42;
    private static final int EXIT_MODULE_DISABLED = 43;
    private static final int EXIT_CONFIG_MISSING = 44;
    private static final int EXIT_CONFIG_DIR_FAILED = 45;
    private static final int EXIT_CONFIG_WRITE_FAILED = 46;
    private static final int EXIT_CONFIG_READ_FAILED = 47;
    private static final int EXIT_MODULE_INCOMPATIBLE = 48;
    private static final int EXIT_MODULE_REMOVING = 49;
    private static final int EXIT_MODULE_PENDING_REBOOT = 50;

    enum Model {
        ONEPLUS("oplus", "一加 15"), FIND_N6("find_n6", "OPPO Find N6（折叠屏）");

        final String profile;
        final String label;

        Model(String profile, String label) {
            this.profile = profile;
            this.label = label;
        }
    }

    record Status(boolean available, boolean selected, boolean masterEnabled, String detail, Model model) {
        Status(boolean available, boolean selected, boolean masterEnabled, String detail) {
            this(available, selected, masterEnabled, detail, null);
        }
    }
    /** Immutable, verified local configuration. Package queries never need another root command. */
    record Configuration(Model model, boolean masterEnabled, Set<String> targets) {
        Configuration {
            java.util.Objects.requireNonNull(model);
            targets = Set.copyOf(targets);
        }
        Status status(String pkg) {
            if (!validPackage(pkg)) return new Status(false, false, false, "不支持的包名");
            return new Status(true, targets.contains(pkg), masterEnabled,
                    masterEnabled ? "" : "模块全局 spoof=off，应用规则暂不会生效", model);
        }
        String targetCount() { return targets.size() + " 个应用"; }
    }
    record TargetApp(String packageName, String label, boolean installed) {}
    record LastResult(String code, String detail, long updatedAt) {}

    static final class Failure extends IOException {
        private static final long serialVersionUID = 1L;
        private final String code;
        private final String detail;

        Failure(String code, String detail) {
            this(code, detail, null);
        }

        Failure(String code, String detail, Throwable cause) {
            super(code + ": " + detail, cause);
            this.code = code;
            this.detail = detail;
        }

        String code() {
            return code;
        }

        String userMessage() {
            return detail;
        }
    }

    @FunctionalInterface
    interface RootRunner {
        String run(String script) throws Failure;
    }

    private ZygiskTargetManager() {}

    static boolean validPackage(String pkg) {
        return pkg != null && !pkg.equals("android") && !pkg.equals("com.coloros.mcs")
                && pkg.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+");
    }

    static Status parseStatus(String config, String pkg) {
        if (!validPackage(pkg)) return new Status(false, false, false, "不支持的包名");
        boolean allow = false, deny = false, master = true;
        for (String line : config.split("\\R")) {
            line = line.trim();
            if (line.equals(pkg)) allow = true;
            else if (line.equals("-" + pkg)) deny = true;
            else if (line.startsWith("spoof=")) {
                String value = line.substring(6).trim();
                master = value.equals("on") || value.equals("true") || value.equals("1");
            }
        }
        return new Status(true, allow && !deny, master,
                master ? "" : "模块全局 spoof=off，应用规则暂不会生效", parseModel(config));
    }

    static Model parseModel(String config) {
        for (String line : config.split("\\R")) {
            String rule = line.trim();
            if (rule.startsWith("profile=")) {
                String profile = rule.substring(8).trim();
                for (Model model : Model.values()) {
                    if (model.profile.equals(profile)) return model;
                }
                return null;
            }
        }
        return Model.ONEPLUS;
    }

    static String withModel(String config, Model model) {
        return "profile=" + model.profile + "\n"
                + config.replaceAll("(?m)^\\h*profile=[^\\r\\n]*(?:\\R|$)", "");
    }

    static Model configureModel(Model requested) throws Failure {
        return configureModel(requested, ZygiskTargetManager::runRoot);
    }

    private static RootRunner compatibleModule(RootRunner root) {
        String module = shellQuote(MODULE);
        String update = shellQuote(MODULES_UPDATE);
        String check = "module=" + module + "; update=" + update + "; "
                + "if [ \"$(id -u 2>/dev/null || echo -1)\" != 0 ]; then exit " + EXIT_ROOT_DENIED + "; fi; "
                + "if [ ! -d \"$module\" ]; then if [ -d \"$update\" ]; then exit "
                + EXIT_MODULE_PENDING_REBOOT + "; else exit " + EXIT_MODULE_MISSING + "; fi; fi; "
                + "if [ -e \"$module/remove\" ]; then exit " + EXIT_MODULE_REMOVING + "; fi; "
                + "if [ -f \"$module/disable\" ]; then exit " + EXIT_MODULE_DISABLED + "; fi; "
                + "grep -qx 'opushProfiles=oplus,find_n6' \"$module/module.prop\" || exit "
                + EXIT_MODULE_INCOMPATIBLE + "; ";
        return script -> root.run(check + script);
    }

    private static Configuration configuration(String config) throws Failure {
        Model model = parseModel(config);
        if (model == null)
            throw new Failure("PROFILE_UNSUPPORTED", "无法识别 Zygisk 模块的伪装机型");
        // The package-independent global flag is parsed using the same rules as per-package status.
        return new Configuration(model, parseStatus(config, "synthetic.global").masterEnabled(),
                packages(list(config)));
    }

    static synchronized Configuration readConfiguration(RootRunner root) throws Failure {
        return configuration(readRootConfig(compatibleModule(root), true));
    }

    static synchronized Configuration writePackageConfiguration(String pkg, boolean enabled, RootRunner root) throws Failure {
        if (!validPackage(pkg)) throw new IllegalArgumentException("INVALID_PACKAGE");
        RootRunner runner = compatibleModule(root);
        String original = readCompatibleConfig(runner, true);
        String updated = withExplicitRules(changePackageRule(original, pkg, enabled));
        if (!updated.equals(original)) writeRootConfig(runner, updated);
        String persisted = readCompatibleConfig(runner, false);
        Configuration result = configuration(persisted);
        if (result.status(pkg).selected() != enabled || !hasExplicitRules(persisted))
            throw new Failure("RULE_NOT_PERSISTED", "规则写入后未生效");
        return result;
    }

    static synchronized Configuration writeModelConfiguration(Model requested, RootRunner root) throws Failure {
        java.util.Objects.requireNonNull(requested);
        RootRunner runner = compatibleModule(root);
        String original = readCompatibleConfig(runner, true);
        writeRootConfig(runner, withModel(original, requested));
        Configuration result = configuration(readCompatibleConfig(runner, false));
        if (result.model() != requested)
            throw new Failure("PROFILE_NOT_PERSISTED", "伪装机型保存失败");
        return result;
    }
    static synchronized Model configureModel(Model requested, RootRunner root) throws Failure {
        RootRunner runner = compatibleModule(root);
        String config = readRootConfig(runner, true);
        if (requested == null) return parseModel(config);
        writeRootConfig(runner, withModel(config, requested));
        if (parseModel(readRootConfig(runner, false)) != requested)
            throw new Failure("PROFILE_NOT_PERSISTED", "伪装机型保存失败");
        return requested;
    }

    static String changePackageRule(String original, String pkg, boolean enable) {
        if (!validPackage(pkg)) throw new IllegalArgumentException("INVALID_PACKAGE");
        StringBuilder out = new StringBuilder();
        for (String line : original.split("\\R")) {
            String value = line.trim();
            if (!value.equals(pkg) && !value.equals("-" + pkg))
                out.append(line).append('\n');
        }
        return out.append(enable ? pkg : "-" + pkg).append('\n').toString();
    }

    static String replaceAllowedList(String original, String raw) {
        Set<String> allowed = packages(raw);
        StringBuilder out = new StringBuilder();
        for (String line : original.split("\\R")) {
            String value = line.trim();
            if (validPackage(value) || (value.startsWith("-") && allowed.contains(value.substring(1))))
                continue;
            out.append(line).append('\n');
        }
        for (String pkg : allowed) out.append(pkg).append('\n');
        return out.toString();
    }

    /** Mark a user-initiated rules write so future legacy migrations preserve it. */
    static String withExplicitRules(String config) {
        String unchanged = config.replaceAll("(?im)^\\h*rules_explicit\\h*=[^\\r\\n]*(?:\\R|$)", "");
        return unchanged + (unchanged.isEmpty() || unchanged.endsWith("\n") ? "" : "\n")
                + "rules_explicit=true\n";
    }

    private static boolean hasExplicitRules(String config) {
        return config.lines().anyMatch(line -> line.trim().equals("rules_explicit=true"));
    }

    private static Set<String> packages(String raw) {
        if (raw.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES)
            throw new IllegalArgumentException("目标列表过长");
        Set<String> packages = new LinkedHashSet<>();
        for (String line : raw.split("\\R")) {
            String value = line.trim();
            if (value.isEmpty()) continue;
            if (!validPackage(value)) throw new IllegalArgumentException("无效或不支持的包名：" + value);
            packages.add(value);
        }
        return packages;
    }

    static void validateTargets(String raw) {
        packages(raw);
    }

    private static String list(String config) {
        Set<String> enabled = new LinkedHashSet<>();
        Set<String> denied = new LinkedHashSet<>();
        for (String line : config.split("\\R")) {
            String value = line.trim();
            if (value.startsWith("-") && validPackage(value.substring(1)))
                denied.add(value.substring(1));
            else if (validPackage(value)) enabled.add(value);
        }
        enabled.removeAll(denied);
        return String.join("\n", enabled) + (enabled.isEmpty() ? "" : "\n");
    }

    static Status status(String pkg) throws Failure {
        return status(pkg, ZygiskTargetManager::runRoot);
    }

    static Status status(String pkg, RootRunner runner) throws Failure {
        return parseStatus(readRootConfig(runner, true), pkg);
    }

    static Status setPackageEnabled(String pkg, boolean enabled) throws Exception {
        return setPackageEnabled(pkg, enabled, ZygiskTargetManager::runRoot);
    }

    static synchronized Status setPackageEnabled(String pkg, boolean enabled, RootRunner runner) throws Exception {
        String original = readRootConfig(runner, true);
        String updated = withExplicitRules(changePackageRule(original, pkg, enabled));
        if (!updated.equals(original)) writeRootConfig(runner, updated);
        String persisted = readRootConfig(runner, false);
        Status result = parseStatus(persisted, pkg);
        if (!result.available())
            throw new Failure("RULE_CHECK_FAILED", result.detail());
        if (result.selected() != enabled || !hasExplicitRules(persisted))
            throw new Failure("RULE_NOT_PERSISTED", "规则写入后未生效");
        return result;
    }

    static void rememberTargets(Context context, Configuration snapshot) {
        String value = String.join("\n", new java.util.TreeSet<>(snapshot.targets()));
        if (!value.isEmpty()) value += "\n";
        var preferences = context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        if (!value.equals(preferences.getString("value", null)))
            preferences.edit().putString("value", value).apply();
    }

    static String cachedCount(Context context) {
        String raw = context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("value", null);
        if (raw == null) return null;
        try {
            return packages(raw).size() + " 个应用";
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    static String read(Context context) {
        try {
            String value = list(readRootConfig(true));
            remember(context, "CONFIG_READ_OK", "Zygisk 模块配置可读");
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("value", value).apply();
            return value;
        } catch (Failure unavailable) {
            rememberFailure(context, unavailable);
            return context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("value", "");
        } catch (Exception unavailable) {
            remember(context, "CONFIG_READ_FAILED", "读取 Zygisk 模块配置失败");
            return context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("value", "");
        }
    }

    static List<TargetApp> installedApps(Context context) {
        var manager = context.getPackageManager();
        var labels = new LinkedHashMap<String, String>();
        var launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        int flags = PackageManager.MATCH_DISABLED_COMPONENTS
                | PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS;
        for (var match : manager.queryIntentActivities(launcher, flags)) {
            if (match.activityInfo == null || match.activityInfo.applicationInfo == null) continue;
            String pkg = match.activityInfo.packageName;
            ApplicationInfo app = match.activityInfo.applicationInfo;
            if (!validPackage(pkg) || (app.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
            labels.putIfAbsent(pkg, match.activityInfo.loadLabel(manager).toString());
        }
        for (String pkg : SupportedPushApps.query(context)) {
            if (!validPackage(pkg) || labels.containsKey(pkg)) continue;
            try {
                var info = manager.getApplicationInfo(pkg, 0);
                labels.put(pkg, info.loadLabel(manager).toString());
            } catch (PackageManager.NameNotFoundException ignored) { }
        }
        var apps = new ArrayList<TargetApp>();
        for (Map.Entry<String, String> entry : labels.entrySet())
            apps.add(new TargetApp(entry.getKey(), entry.getValue(), true));
        Collator collator = Collator.getInstance(Locale.getDefault());
        apps.sort((left, right) -> {
            int byLabel = collator.compare(left.label(), right.label());
            return byLabel != 0 ? byLabel : left.packageName().compareTo(right.packageName());
        });
        return apps;
    }

    /** The advanced editor requires the same installed/compatible module as the model chooser.
     * Never treat the local cache as an editable substitute for inaccessible module data. */
    private static String readCompatibleConfig(RootRunner runner, boolean allowMissing) throws Failure {
        String config = readRootConfig(runner, allowMissing);
        if (parseModel(config) == null)
            throw new Failure("PROFILE_UNSUPPORTED", "无法识别 Zygisk 模块的伪装机型");
        return config;
    }

    static synchronized String readInstalledTargets(Context context, RootRunner root) throws Failure {
        try {
            String value = list(readCompatibleConfig(compatibleModule(root), true));
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("value", value).apply();
            remember(context, "CONFIG_READ_OK", "Zygisk 模块配置可读");
            return value;
        } catch (Failure unavailable) {
            rememberFailure(context, unavailable);
            throw unavailable;
        }
    }

    static synchronized void writeInstalledTargets(Context context, String raw, RootRunner root) throws Failure {
        writeTargetConfiguration(context, raw, root);
    }

    static synchronized Configuration writeTargetConfiguration(Context context, String raw, RootRunner root) throws Failure {
        String normalized = String.join("\n", packages(raw));
        if (!normalized.isEmpty()) normalized += "\n";
        RootRunner runner = compatibleModule(root);
        try {
            String config = readCompatibleConfig(runner, true);
            writeRootConfig(runner, withExplicitRules(replaceAllowedList(config, normalized)));
            String persisted = readCompatibleConfig(runner, false);
            if (!list(persisted).equals(normalized) || !hasExplicitRules(persisted))
                throw new Failure("CONFIG_NOT_PERSISTED", "目标列表写入后未生效");
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("value", normalized).apply();
            remember(context, "TARGETS_SAVED", "目标列表已写入 Zygisk 模块");
            return configuration(persisted);
        } catch (Failure unavailable) {
            rememberFailure(context, unavailable);
            throw unavailable;
        }
    }

    /** Returns false when saved only locally because no Root/module access is available. */
    static boolean write(Context context, String raw) {
        return write(context, raw, ZygiskTargetManager::runRoot);
    }

    static synchronized boolean write(Context context, String raw, RootRunner runner) {
        String normalized = String.join("\n", packages(raw));
        if (!normalized.isEmpty()) normalized += "\n";
        boolean written = false;
        try {
            writeRootConfig(runner, withExplicitRules(replaceAllowedList(readRootConfig(runner, true), normalized)));
            String persisted = readRootConfig(runner, false);
            if (!list(persisted).equals(normalized) || !hasExplicitRules(persisted))
                throw new Failure("CONFIG_NOT_PERSISTED", "目标列表写入后未生效");
            written = true;
            remember(context, "TARGETS_SAVED", "目标列表已写入 Zygisk 模块");
        } catch (Failure unavailable) {
            rememberFailure(context, unavailable);
        } catch (Exception unavailable) {
            remember(context, "CONFIG_WRITE_FAILED", "写入 Zygisk 模块配置失败");
        }
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("value", normalized).apply();
        return written;
    }

    static LastResult lastResult(Context context) {
        var state = context.getSharedPreferences(DIAGNOSTIC, Context.MODE_PRIVATE);
        return new LastResult(state.getString("code", "UNKNOWN"),
                state.getString("detail", ""), state.getLong("updated_at", 0));
    }

    static void remember(Context context, String code, String detail) {
        context.getSharedPreferences(DIAGNOSTIC, Context.MODE_PRIVATE).edit()
                .putString("code", code)
                .putString("detail", detail)
                .putLong("updated_at", System.currentTimeMillis())
                .apply();
    }

    static void rememberFailure(Context context, Failure failure) {
        remember(context, failure.code(), failure.userMessage());
    }

    private static String readRootConfig(boolean allowMissing) throws Failure {
        return readRootConfig(ZygiskTargetManager::runRoot, allowMissing);
    }

    private static String readRootConfig(RootRunner runner, boolean allowMissing) throws Failure {
        String text;
        try {
            text = runner.run(readScript());
        } catch (Failure unavailable) {
            // A missing config is equivalent to an empty app list; the next write
            // creates the file with the module's default header.
            if (allowMissing && "CONFIG_MISSING".equals(unavailable.code()))
                return DEFAULT_CONFIG;
            throw unavailable;
        }
        if (text.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES)
            throw new Failure("CONFIG_TOO_LARGE", "Zygisk 配置超过大小限制");
        return text;
    }

    private static void writeRootConfig(RootRunner runner, String value) throws Failure {
        if (value.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES)
            throw new Failure("CONFIG_TOO_LARGE", "Zygisk 配置超过大小限制");
        runner.run(writeScript(value));
    }

    private static String readScript() {
        return "if [ \"$(id -u 2>/dev/null || echo -1)\" != 0 ]; then exit "
                + EXIT_ROOT_DENIED + "; fi; "
                + "if [ -f " + shellQuote(MODULE + "/disable") + " ]; then exit "
                + EXIT_MODULE_DISABLED + "; fi; "
                + "if [ -d " + shellQuote(MODULE) + " ] || [ -d " + shellQuote(MODULES_UPDATE)
                + " ]; then if [ -f " + shellQuote(PATH) + " ]; then cat " + shellQuote(PATH)
                + " || exit " + EXIT_CONFIG_READ_FAILED + "; else exit "
                + EXIT_CONFIG_MISSING + "; fi; else exit " + EXIT_MODULE_MISSING + "; fi";
    }

    private static String writeScript(String value) {
        return "set -u; cfg=" + shellQuote(PATH)
                + "; module=" + shellQuote(MODULE)
                + "; update=" + shellQuote(MODULES_UPDATE) + "; "
                + "if [ \"$(id -u 2>/dev/null || echo -1)\" != 0 ]; then exit "
                + EXIT_ROOT_DENIED + "; fi; "
                + "if [ -f \"$module/disable\" ]; then exit " + EXIT_MODULE_DISABLED + "; fi; "
                + "if [ ! -d \"$module\" ] && [ ! -d \"$update\" ]; then exit "
                + EXIT_MODULE_MISSING + "; fi; "
                + "mkdir -p \"${cfg%/*}\" || exit " + EXIT_CONFIG_DIR_FAILED + "; "
                + "tmp=\"$cfg.tmp.$$\"; umask 077; "
                + "trap 'rm -f \"$tmp\"' EXIT; "
                + "printf '%s' " + shellQuote(value) + " > \"$tmp\" || exit "
                + EXIT_CONFIG_WRITE_FAILED + "; "
                + "chmod 600 \"$tmp\" || exit " + EXIT_CONFIG_WRITE_FAILED + "; "
                + "mv -f \"$tmp\" \"$cfg\" || exit " + EXIT_CONFIG_WRITE_FAILED;
    }

    enum RootAccess { GRANTED, DENIED, TIMEOUT, UNAVAILABLE }

    static RootAccess checkRootAccess() {
        return checkRootAccess(ZygiskTargetManager::runRoot);
    }

    static RootAccess checkRootAccess(RootRunner runner) {
        try {
            String uid = runner.run("/system/bin/id -u").trim();
            if ("0".equals(uid)) return RootAccess.GRANTED;
            return uid.matches("[1-9][0-9]*") ? RootAccess.DENIED : RootAccess.UNAVAILABLE;
        } catch (Failure failure) {
            return switch (failure.code()) {
                case "ROOT_DENIED" -> RootAccess.DENIED;
                case "ROOT_TIMEOUT" -> RootAccess.TIMEOUT;
                default -> RootAccess.UNAVAILABLE;
            };
        } catch (SecurityException blocked) {
            return RootAccess.UNAVAILABLE;
        }
    }

    static String runRoot(String script) throws Failure {
        Process process = startRoot(script);
        var output = new ByteArrayOutputStream();
        var errors = new ByteArrayOutputStream();
        Thread stdout = drain(process.getInputStream(), output, MAX_BYTES + 1);
        Thread stderr = drain(process.getErrorStream(), errors, 4096);
        try {
            if (!process.waitFor(ROOT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new Failure("ROOT_TIMEOUT", "等待 Root 授权超时");
            }
        } catch (InterruptedException interrupted) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new Failure("ROOT_INTERRUPTED", "等待 Root 命令时被中断", interrupted);
        } finally {
            join(stdout);
            join(stderr);
        }
        String error = new String(errors.toByteArray(), StandardCharsets.UTF_8).trim();
        int exit = process.exitValue();
        if (exit != 0) throw failureForExit(exit, error);
        if (output.size() > MAX_BYTES)
            throw new Failure("ROOT_OUTPUT_TOO_LARGE", "Zygisk 配置读取结果超过大小限制");
        return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }

    private static Process startRoot(String script) throws Failure {
        IOException lastFailure = null;
        for (String path : SU_PATHS) {
            if (!new File(path).isFile()) continue;
            try {
                return new ProcessBuilder(path, "-c", script).start();
            } catch (IOException unavailable) {
                lastFailure = unavailable;
            }
        }
        try {
            return new ProcessBuilder("su", "-c", script).start();
        } catch (IOException unavailable) {
            throw new Failure("ROOT_UNAVAILABLE", "未找到可用的 Root 授权（su）",
                    lastFailure == null ? unavailable : lastFailure);
        }
    }

    private static Thread drain(InputStream input, ByteArrayOutputStream output, int limit) {
        Thread thread = new Thread(() -> {
            try (input) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    int remaining = limit - output.size();
                    if (remaining > 0) output.write(buffer, 0, Math.min(count, remaining));
                }
            } catch (IOException ignored) {
                // The process may be destroyed after a timeout.
            }
        }, "zygisk-root-output");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private static void join(Thread thread) {
        try {
            thread.join(1000);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    static Failure failureForExit(int exit, String error) {
        String detail = error == null ? "" : error.toLowerCase(Locale.ROOT);
        return switch (exit) {
            case EXIT_ROOT_DENIED -> new Failure("ROOT_DENIED",
                    "Root 授权被拒绝，请在 Root 管理器中允许本应用");
            case EXIT_MODULE_MISSING -> new Failure("MODULE_MISSING",
                    "未安装 OPush Zygisk 模块");
            case EXIT_MODULE_DISABLED -> new Failure("MODULE_DISABLED",
                    "OPlus Region Zygisk 模块已停用");
            case EXIT_MODULE_INCOMPATIBLE -> new Failure("MODULE_INCOMPATIBLE",
                    "OPlus Region Zygisk 模块版本不兼容，请更新模块");
            case EXIT_MODULE_REMOVING -> new Failure("MODULE_REMOVING",
                    "OPlus Region Zygisk 模块等待卸载，当前不可配置");
            case EXIT_MODULE_PENDING_REBOOT -> new Failure("MODULE_PENDING_REBOOT",
                    "OPlus Region Zygisk 模块等待重启生效，当前不可配置");
            case EXIT_CONFIG_MISSING -> new Failure("CONFIG_MISSING",
                    "Zygisk 模块配置文件缺失");
            case EXIT_CONFIG_DIR_FAILED -> new Failure("CONFIG_DIR_FAILED",
                    "无法创建 Zygisk 配置目录");
            case EXIT_CONFIG_WRITE_FAILED -> new Failure("CONFIG_WRITE_FAILED",
                    "无法写入 Zygisk 模块配置");
            case EXIT_CONFIG_READ_FAILED -> new Failure("CONFIG_READ_FAILED",
                    "无法读取 Zygisk 模块配置");
            default -> {
                if (detail.contains("permission denied") || detail.contains("not allowed")
                        || detail.contains("denied"))
                    yield new Failure("ROOT_DENIED",
                            "Root 授权被拒绝，请在 Root 管理器中允许本应用");
                if (detail.contains("not found") || detail.contains("no such file"))
                    yield new Failure("ROOT_START_FAILED", "无法启动 Root 命令");
                yield new Failure("ROOT_COMMAND_FAILED",
                        "Root 命令执行失败（退出码 " + exit + "）");
            }
        };
    }

    static boolean rootBinaryPresent() {
        for (String path : SU_PATHS) if (new File(path).isFile()) return true;
        return false;
    }

    private static String shellQuote(String text) {
        return "'" + text.replace("'", "'\\''") + "'";
    }
}
