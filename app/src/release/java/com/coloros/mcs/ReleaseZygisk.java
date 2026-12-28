package com.coloros.mcs;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;

/** One activity-scoped snapshot, shared by all packages and both settings skins.
 * All state transitions run on the main thread, and root I/O shares one serial worker. */
final class ReleaseZygisk {
    static final long CACHE_TTL_MS = 5 * 60_000L;
    private final ExecutorService worker;
    private final ZygiskTargetManager.RootRunner moduleRoot;
    private final java.util.function.LongSupplier now;
    private ZygiskTargetManager.Configuration configuration;
    private ZygiskTargetManager.Failure failure;
    private boolean busy;
    private boolean invalidated = true;
    private long checkedAt;

    ReleaseZygisk(ExecutorService worker, ZygiskTargetManager.RootRunner moduleRoot) {
        this(worker,moduleRoot,android.os.SystemClock::elapsedRealtime);
    }

    ReleaseZygisk(ExecutorService worker, ZygiskTargetManager.RootRunner moduleRoot,
                 java.util.function.LongSupplier now) {
        this.worker = worker;
        this.moduleRoot = moduleRoot;
        this.now = now;
    }

    /** Old data is kept visible but never actionable until verification completes. */
    record ModuleState(ZygiskTargetManager.Configuration configuration,
                       ZygiskTargetManager.Failure failure, boolean pending) {
        boolean available() { return configuration != null && !pending; }
        String detail() {
            if (failure != null) return failure.userMessage();
            if (configuration == null) return "正在检查 Zygisk 模块…";
            return "";
        }
        String code() { return failure == null ? (configuration == null ? "UNKNOWN" : "READY") : failure.code(); }
    }

    void invalidate() { invalidated = true; }

    private boolean expired() {
        return now.getAsLong() - checkedAt >= CACHE_TTL_MS;
    }

    ModuleState moduleState(Activity activity, Runnable onChanged) {
        if (!busy && (invalidated || expired())) refresh(activity, onChanged);
        return new ModuleState(configuration, failure, busy || invalidated);
    }

    boolean available() {
        return configuration != null && !busy && !invalidated && !expired();
    }

    record RowState(boolean checked, boolean enabled, String description) {}
    RowState rowState(Activity activity,String pkg,Runnable onStatusChanged) {
        ModuleState snapshot = moduleState(activity,onStatusChanged);
        if (snapshot.configuration() == null)
            return new RowState(false,false,snapshot.detail());
        var status = snapshot.configuration().status(pkg);
        if (!status.available()) return new RowState(false,false,status.detail());
        String description = "伪装为 " + status.model().label;
        if (!status.masterEnabled()) description += "\n" + status.detail();
        return new RowState(status.selected(),snapshot.available(),description);
    }

    void addSwitch(LinearLayout card, ReleaseUi ui, Activity activity, String pkg, Runnable onStatusChanged) {
        var row=rowState(activity,pkg,onStatusChanged);
        card.addView(ui.clientSwitch(R.drawable.ic_client_cube, "Zygisk 伪装", row.description(), row.checked(),
                row.enabled(), Integer.MAX_VALUE, (button,enabled) -> update(activity,pkg,enabled,onStatusChanged)));
    }

    private static ZygiskTargetManager.Failure failure(Exception error, String code, String detail) {
        return error instanceof ZygiskTargetManager.Failure known ? known
                : new ZygiskTargetManager.Failure(code,detail,error);
    }

    private void recordResult(Activity activity, ZygiskTargetManager.Configuration result,
                              ZygiskTargetManager.Failure rejected, String successCode, String successDetail) {
        if (rejected != null) ZygiskTargetManager.rememberFailure(activity,rejected);
        else if (result != null) {
            ZygiskTargetManager.rememberTargets(activity,result);
            ZygiskTargetManager.remember(activity,successCode,successDetail);
        }
    }

    /** A failed root check or write clears the entire old actionable snapshot, not just one package. */
    private void finish(ZygiskTargetManager.Configuration result, ZygiskTargetManager.Failure rejected) {
        configuration = rejected == null ? result : null;
        failure = rejected;
        checkedAt = now.getAsLong();
        busy = false;
        // A genuine external invalidation during a request remains dirty; the next visible
        // consumer schedules one new check, and even this result is not actionable until then.
    }

    private void refresh(Activity activity, Runnable onChanged) {
        busy = true;
        invalidated = false;
        worker.execute(() -> {
            ZygiskTargetManager.Configuration result = null;
            ZygiskTargetManager.Failure rejected = null;
            try {
                result = ZygiskTargetManager.readConfiguration(moduleRoot);
            } catch (Exception error) {
                rejected = failure(error,"CONFIG_READ_FAILED","读取 Zygisk 模块配置失败");
                ServiceEventLog.recordDiagnostic(activity,"UI_ZYGISK_STATUS_FAILED","",
                        "READ_CONFIG",rejected.code(),"IOException");
            }
            recordResult(activity,result,rejected,"CONFIG_READ_OK","Zygisk 模块配置可读");
            var resolved = result; var problem = rejected;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                finish(resolved,problem);
                onChanged.run();
            });
        });
    }

    private boolean beginOperation(Activity activity,Runnable onChanged) {
        if (!available()) {
            moduleState(activity,onChanged);
            return false;
        }
        busy = true;
        return true;
    }

    @FunctionalInterface
    private interface ConfigurationWrite {
        ZygiskTargetManager.Configuration run() throws Exception;
    }

    private void write(Activity activity, Runnable onChanged, ConfigurationWrite action,
                       String successCode, String successDetail, String successMessage, String pkg) {
        if (!beginOperation(activity,onChanged)) return;
        onChanged.run();
        worker.execute(() -> {
            ZygiskTargetManager.Configuration result = null;
            ZygiskTargetManager.Failure rejected = null;
            try {
                result = action.run();
            } catch (Exception error) {
                rejected = failure(error,"CONFIG_WRITE_FAILED","无法写入 Zygisk 模块配置");
                ServiceEventLog.recordDiagnostic(activity,"UI_ZYGISK_CONFIG_FAILED",pkg,
                        "WRITE_CONFIG",rejected.code(),"IOException");
            }
            recordResult(activity,result,rejected,successCode,successDetail);
            var resolved = result; var problem = rejected;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                finish(resolved,problem);
                Toast.makeText(activity,problem == null ? successMessage
                        : "Zygisk 配置失败：" + problem.userMessage() + "，请确认模块状态",
                        Toast.LENGTH_SHORT).show();
                onChanged.run();
            });
        });
    }

    void update(Activity activity, String pkg, boolean enabled, Runnable onStatusChanged) {
        if (!ZygiskTargetManager.validPackage(pkg)) return;
        write(activity,onStatusChanged,()->ZygiskTargetManager.writePackageConfiguration(pkg,enabled,moduleRoot),
                "RULE_SAVED","Zygisk 应用规则已保存","规则已保存；重启目标应用进程后生效",pkg);
    }

    void updateModel(Activity activity,ZygiskTargetManager.Model requested,Runnable onChanged) {
        write(activity,onChanged,()->ZygiskTargetManager.writeModelConfiguration(requested,moduleRoot),
                "PROFILE_SAVED","Zygisk 伪装机型已保存","伪装机型已保存；重启目标应用进程后生效","");
    }

    void showEditor(Activity activity, ReleaseUi ui, Runnable onChanged) {
        // The editor is an explicit configuration operation: verify fresh data before exposing a draft.
        if (!beginOperation(activity,onChanged)) return;
        onChanged.run();
        var search = ReleaseDialog.input(activity, ui, false);
        search.setHint("搜索应用名称或包名");
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        search.setEnabled(false);
        var countLabel = ui.text("正在读取…", 13, ui.MUTED, ui.medium);
        var list = ui.vertical();
        var listScroll = new android.widget.ScrollView(activity);
        listScroll.setFillViewport(false);
        listScroll.setVerticalScrollBarEnabled(true);
        listScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        listScroll.setBackground(ui.round(ui.STONE_SUNK, ui.dp(16), android.graphics.Color.TRANSPARENT, 0));
        listScroll.setPadding(ui.dp(6), ui.dp(4), ui.dp(6), ui.dp(4));
        list.addView(ui.emptyState("加载应用列表…"), ui.matchWrap());
        listScroll.addView(list, new android.widget.ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        float fontScale = activity.getResources().getConfiguration().fontScale;
        int availableHeight = activity.getResources().getDisplayMetrics().heightPixels
                - ui.dp(400 + 120 * Math.max(0f, fontScale - 1f));
        listScroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(ui.dp(100), Math.min(ui.dp(420), availableHeight))));

        var body = ui.vertical();
        body.addView(search, ui.matchWrap());
        body.addView(ui.gap(10));
        body.addView(countLabel, ui.matchWrap());
        body.addView(ui.gap(8));
        body.addView(listScroll);
        var error = ReleaseDialog.error(ui);
        body.addView(ui.gap(6));
        body.addView(error, ui.matchWrap());

        var selected = new LinkedHashSet<String>();
        var apps = new ArrayList<ZygiskTargetManager.TargetApp>();
        var loaded = new boolean[]{false};
        Runnable refreshList = () -> renderApps(ui, list, search.getText().toString(),
                apps, selected, countLabel);
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                refreshList.run();
            }
            @Override public void afterTextChanged(android.text.Editable text) {}
        });
        var surface = ReleaseDialog.create(activity, ui, "Zygisk 目标应用", null, true);
        surface.card.addView(body, ui.matchWrap());
        surface.card.addView(ui.gap(18));
        var cancel = ui.button("取消", false);
        cancel.setOnClickListener(view -> surface.dialog.dismiss());
        var confirm = ui.button("保存", true);
        confirm.setEnabled(false);
        surface.card.addView(ReleaseDialog.actions(activity, ui, cancel, confirm), ui.matchWrap());
        surface.useTallAnimation();
        surface.present();

        worker.execute(() -> {
            ZygiskTargetManager.Configuration snapshot;
            var installed = new ArrayList<ZygiskTargetManager.TargetApp>();
            try {
                snapshot = ZygiskTargetManager.readConfiguration(moduleRoot);
                installed.addAll(
                        ZygiskTargetManager.installedApps(activity.getApplicationContext()));
                recordResult(activity,snapshot,null,"CONFIG_READ_OK","Zygisk 模块配置可读");
            } catch (Exception errorResult) {
                var problem = failure(errorResult,"CONFIG_READ_FAILED","无法读取 Zygisk 模块配置");
                recordResult(activity,null,problem,"","");
                var detail = problem.userMessage();
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    finish(null,problem);
                    onChanged.run();
                    if (!surface.dialog.isShowing()) return;
                    ReleaseUi.beginLayoutTransition(body);
                    error.setText("读取失败：" + detail);
                    error.setVisibility(View.VISIBLE);
                    countLabel.setText("无法读取应用");
                    list.removeAllViews();
                    list.addView(ui.emptyState("无法读取应用列表"), ui.matchWrap());
                });
                return;
            }
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                finish(snapshot,null);
                onChanged.run();
                if (!surface.dialog.isShowing()) return;
                apps.clear();
                apps.addAll(installed);
                selected.clear();
                selected.addAll(snapshot.targets());
                for (String pkg : selected) {
                    boolean visible = apps.stream()
                            .anyMatch(app -> app.packageName().equals(pkg));
                    if (!visible) {
                        apps.add(new ZygiskTargetManager.TargetApp(pkg, pkg, false));
                    }
                }
                loaded[0] = true;
                search.setEnabled(true);
                confirm.setEnabled(true);
                refreshList.run();
            });
        });

        confirm.setOnClickListener(view -> {
            if (!loaded[0] || !confirm.isEnabled()) return;
            if (!beginOperation(activity,onChanged)) {
                error.setText("模块状态正在检查，请稍后重试");
                error.setVisibility(View.VISIBLE);
                return;
            }
            onChanged.run();
            error.setVisibility(View.GONE);
            confirm.setEnabled(false);
            confirm.setText("保存中…");
            search.setEnabled(false);
            cancel.setEnabled(false);
            countLabel.setText("正在写入 Zygisk 配置…");
            String packages = String.join("\n", new TreeSet<>(selected));
            worker.execute(() -> {
                ZygiskTargetManager.Configuration persisted;
                try {
                    persisted = ZygiskTargetManager.writeTargetConfiguration(activity.getApplicationContext(), packages, moduleRoot);
                } catch (Exception errorResult) {
                    var problem = failure(errorResult,"CONFIG_WRITE_FAILED","无法写入 Zygisk 模块配置");
                    String reason = problem.code();
                    String detail = problem.userMessage();
                    recordResult(activity,null,problem,"","");
                    activity.runOnUiThread(() -> {
                        if (activity.isFinishing() || activity.isDestroyed()) return;
                        loaded[0] = false;
                        finish(null,problem);
                        onChanged.run();
                        ServiceEventLog.recordDiagnostic(activity, "UI_ZYGISK_TARGETS_FAILED", "",
                                "WRITE_TARGETS", reason, "IOException");
                        if (!surface.dialog.isShowing()) return;
                        ReleaseUi.beginLayoutTransition(body);
                        error.setText("保存失败：" + detail);
                        error.setVisibility(View.VISIBLE);
                        confirm.setText("保存");
                        confirm.setEnabled(false);
                        search.setEnabled(false);
                        list.removeAllViews();
                        list.addView(ui.emptyState("模块不可用，无法确认保存结果"), ui.matchWrap());
                        cancel.setEnabled(true);
                        countLabel.setText("已选择 " + selected.size() + " 个应用");
                    });
                    return;
                }
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    finish(persisted,null);
                    surface.dialog.dismiss();
                    ServiceEventLog.record(activity, "UI_ZYGISK_TARGETS_SAVED");
                    Toast.makeText(activity, "目标列表已写入 Zygisk；重启目标应用后生效",
                            Toast.LENGTH_SHORT).show();
                    onChanged.run();
                });
            });
        });
    }

    private void renderApps(ReleaseUi ui, LinearLayout list, String query,
            List<ZygiskTargetManager.TargetApp> apps, Set<String> selected, TextView countLabel) {
        list.removeAllViews();
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        int visible = 0;
        for (var app : apps) {
            String searchable = (app.label() + " " + app.packageName()).toLowerCase(Locale.ROOT);
            if (!needle.isEmpty() && !searchable.contains(needle)) continue;
            if (visible > 0) list.addView(ui.divider());
            boolean checked = selected.contains(app.packageName());
            list.addView(appRow(ui, app, checked, value -> {
                if (value) selected.add(app.packageName());
                else selected.remove(app.packageName());
                countLabel.setText("已选择 " + selected.size() + " 个应用");
            }), ui.matchWrap());
            visible++;
        }
        countLabel.setText("已选择 " + selected.size() + " 个应用");
        if (visible == 0) {
            list.addView(ui.emptyState(needle.isEmpty()
                    ? "没有可管理的已安装应用" : "没有匹配的应用"));
        }
    }

    private LinearLayout appRow(ReleaseUi ui, ZygiskTargetManager.TargetApp app,
            boolean checked, java.util.function.Consumer<Boolean> listener) {
        var row = ui.horizontal();
        row.setMinimumHeight(ui.dp(56));
        row.setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(10));
        row.addView(ui.applicationIcon(app.packageName(), app.label(), 40));
        var copy = ui.vertical();
        var title = ui.body(app.label());
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        copy.addView(title);
        copy.addView(ui.gap(4));
        var packageName = ui.text(app.packageName(), 12, ui.MUTED, ui.mono);
        packageName.setMaxLines(1);
        packageName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        copy.addView(packageName);
        if (!app.installed()) {
            copy.addView(ui.gap(5));
            copy.addView(ui.badge("未找到应用", ui.WARNING_SOFT, ui.WARNING));
        }
        var copyParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        copyParams.setMarginStart(ui.dp(12));
        row.addView(copy, copyParams);
        var toggle = ui.switchControl(checked, true);
        toggle.setContentDescription(app.label() + "，Zygisk 伪装，"
                + (checked ? "已开启" : "已关闭"));
        toggle.setOnCheckedChangeListener((button, value) -> {
            button.setContentDescription(app.label() + "，Zygisk 伪装，"
                    + (value ? "已开启" : "已关闭"));
            listener.accept(value);
        });
        var toggleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        toggleParams.setMarginStart(ui.dp(12));
        row.addView(toggle, toggleParams);
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(app.label() + "，点按切换 Zygisk 伪装");
        row.setOnClickListener(view -> toggle.performClick());
        return row;
    }
}
