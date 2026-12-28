package com.coloros.mcs;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

/** The icon-mode preview dialog: app picker, three icon samples and a simulated notification. */
final class ReleaseIconPreview {
    private static final String[] LABELS = {"原始图标", "应用图标", "ANIP 图标"};

    private final Activity activity;
    private final ReleaseUi ui;
    private final ExecutorService worker;
    private Future<?> future;
    private String selection;
    private int generation;
    private Notification stage;
    private State sample;
    private String samplePackage;
    private String sampleName;

    ReleaseIconPreview(Activity activity, ReleaseUi ui, ExecutorService worker) {
        this.activity = activity;
        this.ui = ui;
        this.worker = worker;
    }

    View stage() {
        var backdrop = ui.vertical();
        backdrop.setBackground(ui.round(ui.STONE_SUNK, ui.dp(18), Color.TRANSPARENT, 0));
        backdrop.setPadding(ui.dp(12), ui.dp(20), ui.dp(12), ui.dp(20));
        stage = notification();
        backdrop.addView(stage.root, ui.matchWrap());
        refreshStage();
        return backdrop;
    }

    private Runnable stageChanged = () -> {};
    void onStageChanged(Runnable listener){stageChanged=listener;}
    record PreviewProjection(String name, boolean sample, Bitmap bitmap,Integer tint,String description) {}
    PreviewProjection projection(){
        return projection(NotificationIconCatalog.mode(activity));
    }
    PreviewProjection projection(NotificationIconCatalog.Mode mode){
        if(sample==null) return new PreviewProjection(activity.getString(R.string.opush_name),false,null,null,"模拟通知图标");
        int index=mode.ordinal();
        Integer tint=null;
        if(mode!=NotificationIconCatalog.Mode.APPLICATION)
            tint=(mode==NotificationIconCatalog.Mode.ANIP && sample.catalogColor!=null
                    && NotificationIconCatalog.colorizeEnabled(activity)) ? sample.catalogColor : ui.INK;
        return new PreviewProjection(sampleName,true,sample.bitmaps[index],tint,
                "模拟通知图标，"+LABELS[index]+"，"+sample.statuses[index]);
    }

    void refreshStage() {
        stageChanged.run();
        if (stage == null) return;
        var mode = NotificationIconCatalog.mode(activity);
        if (sample != null) {
            sample.mode = mode;
            stage.appName.setText(sampleName);
            update(sample, stage);
            return;
        }
        stage.appName.setText(R.string.opush_name);
        stage.image.setImageResource(switch (mode) {
            case ORIGINAL -> R.drawable.ic_push_notification;
            case APPLICATION -> R.mipmap.ic_launcher;
            case ANIP -> R.drawable.ic_settings_bell;
        });
        if (mode == NotificationIconCatalog.Mode.APPLICATION) {
            stage.image.clearColorFilter();
        } else {
            stage.image.setColorFilter(mode == NotificationIconCatalog.Mode.ANIP
                    && NotificationIconCatalog.colorizeEnabled(activity) ? ui.WARNING : ui.INK);
        }
        stage.image.setVisibility(View.VISIBLE);
    }

    void show() {
        int opening = ++generation;
        selection = null;
        var search = ReleaseDialog.input(activity, ui, false);
        search.setHint("搜索应用名称或包名");
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        search.setEnabled(false);

        var list = ui.vertical();
        var listScroll = new ScrollView(activity);
        listScroll.setFillViewport(false);
        listScroll.setVerticalScrollBarEnabled(true);
        listScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        listScroll.setBackground(ui.round(ui.STONE_SUNK, ui.dp(16), Color.TRANSPARENT, 0));
        listScroll.setPadding(ui.dp(6), ui.dp(4), ui.dp(6), ui.dp(4));
        listScroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        float fontScale = activity.getResources().getConfiguration().fontScale;
        int availableHeight = activity.getResources().getDisplayMetrics().heightPixels
                - ui.dp(500 + 150 * Math.max(0f, fontScale - 1f));
        int maxListHeight = Math.max(ui.dp(80), Math.min(ui.dp(220), availableHeight));
        listScroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(100)));
        list.addView(ui.emptyState("正在读取应用…"));

        var state = new State(NotificationIconCatalog.mode(activity));
        var notification = notification();
        var modeSelector = ui.segmentSelector(LABELS, state.mode.ordinal(), index -> {
            state.mode = NotificationIconCatalog.Mode.values()[index];
            update(state, notification);
        });
        ui.fitSettingsSegments(modeSelector);
        update(state, notification);

        var error = ReleaseDialog.error(ui);
        var body = ui.vertical();
        body.addView(notification.root, ui.matchWrap());
        body.addView(ui.gap(10));
        body.addView(modeSelector, ui.matchWrap());
        body.addView(ui.gap(6));
        body.addView(notification.status, ui.matchWrap());
        body.addView(ui.gap(12));
        body.addView(ui.text("选择应用", 13, ui.MUTED, ui.medium), ui.matchWrap());
        body.addView(ui.gap(8));
        body.addView(search, ui.matchWrap());
        body.addView(ui.gap(8));
        body.addView(listScroll);
        body.addView(error, ui.matchWrap());

        var surface = ReleaseDialog.create(activity, ui, "图标预览", null, true);
        surface.card.addView(body, ui.matchWrap());
        surface.useTallAnimation();
        surface.dialog.setOnDismissListener(dialog -> {
            generation++;
            selection = null;
            if (future != null) {
                future.cancel(true);
                future = null;
            }
        });
        surface.present();

        var apps = new ArrayList<ZygiskTargetManager.TargetApp>();
        var selected = new String[]{""};
        Runnable[] renderList = new Runnable[1];
        java.util.function.Consumer<ZygiskTargetManager.TargetApp> select = app -> {
            selected[0] = app.packageName();
            selection = app.packageName();
            notification.appName.setText(app.label());
            clear(state, notification);
            int scroll = listScroll.getScrollY();
            renderList[0].run();
            listScroll.post(() -> listScroll.scrollTo(0, scroll));
            load(app, opening, surface.dialog::isShowing, loaded -> {
                state.catalogColor = loaded.catalogColor;
                System.arraycopy(loaded.bitmaps, 0, state.bitmaps, 0, state.bitmaps.length);
                System.arraycopy(loaded.statuses, 0, state.statuses, 0, state.statuses.length);
                System.arraycopy(loaded.warnings, 0, state.warnings, 0, state.warnings.length);
                update(state, notification);
            });
        };
        renderList[0] = () -> {
            renderApps(list, search.getText().toString(), apps, selected[0], select);
            fitList(listScroll, list, maxListHeight);
        };
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                renderList[0].run();
            }
            @Override public void afterTextChanged(android.text.Editable text) {}
        });
        fitList(listScroll, list, maxListHeight);

        worker.execute(() -> {
            var loaded = new ArrayList<ZygiskTargetManager.TargetApp>();
            RuntimeException failure = null;
            try {
                loaded.addAll(ZygiskTargetManager.installedApps(activity.getApplicationContext()));
            } catch (RuntimeException unavailable) {
                failure = unavailable;
            }
            RuntimeException loadFailure = failure;
            activity.runOnUiThread(() -> {
                if (opening != generation || activity.isFinishing() || activity.isDestroyed()
                        || !surface.dialog.isShowing()) return;
                if (loadFailure != null) {
                    error.setText("读取应用失败：" + loadFailure.getClass().getSimpleName());
                    error.setVisibility(View.VISIBLE);
                    list.removeAllViews();
                    list.addView(ui.emptyState("无法读取应用列表"));
                    return;
                }
                apps.clear();
                apps.addAll(loaded);
                search.setEnabled(true);
                if (apps.isEmpty()) {
                    clear(state, notification);
                    renderList[0].run();
                } else {
                    select.accept(apps.stream().filter(app -> app.packageName().equals(samplePackage))
                            .findFirst().orElse(apps.get(0)));
                }
            });
        });
    }

    private void renderApps(LinearLayout list, String query,
            List<ZygiskTargetManager.TargetApp> apps, String selected,
            java.util.function.Consumer<ZygiskTargetManager.TargetApp> select) {
        String needle = query.trim().toLowerCase(Locale.ROOT);
        list.removeAllViews();
        int visible = 0;
        for (var app : apps) {
            String searchable = (app.label() + " " + app.packageName()).toLowerCase(Locale.ROOT);
            if (!needle.isEmpty() && !searchable.contains(needle)) continue;
            if (visible > 0) list.addView(ui.divider());
            boolean checked = app.packageName().equals(selected);
            list.addView(appRow(app, checked, select), ui.matchWrap());
            visible++;
        }
        if (visible == 0) {
            list.addView(ui.emptyState(needle.isEmpty()
                    ? "没有可预览的应用" : "没有匹配的应用"));
        }
    }

    private void fitList(ScrollView scroll, LinearLayout list, int maxHeight) {
        scroll.post(() -> {
            int width = scroll.getWidth() - scroll.getPaddingLeft() - scroll.getPaddingRight();
            if (width <= 0) {
                width = activity.getResources().getDisplayMetrics().widthPixels - ui.dp(92);
            }
            list.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int target = Math.max(ui.dp(56), Math.min(maxHeight, list.getMeasuredHeight()));
            var params = scroll.getLayoutParams();
            if (params.height == target) return;
            params.height = target;
            scroll.setLayoutParams(params);
        });
    }

    private LinearLayout appRow(ZygiskTargetManager.TargetApp app, boolean selected,
            java.util.function.Consumer<ZygiskTargetManager.TargetApp> select) {
        var row = ui.horizontal();
        row.setMinimumHeight(ui.dp(56));
        row.setPadding(ui.dp(6), ui.dp(8), ui.dp(6), ui.dp(8));
        row.setBackground(ui.round(selected ? ui.ACCENT_SOFT : Color.TRANSPARENT,
                ui.dp(14), selected ? ui.ACCENT : Color.TRANSPARENT, ui.dp(1)));
        row.addView(ui.applicationIcon(app.packageName(), app.label(), 36));
        var copy = ui.vertical();
        var title = ui.body(app.label());
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        copy.addView(title);
        copy.addView(ui.gap(3));
        var packageName = ui.text(app.packageName(), 12, ui.MUTED, ui.mono);
        packageName.setMaxLines(1);
        packageName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        copy.addView(packageName);
        var copyParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        copyParams.setMarginStart(ui.dp(10));
        row.addView(copy, copyParams);
        var mark = ui.text("✓", 16, ui.ACCENT, ui.medium);
        mark.setGravity(Gravity.CENTER);
        mark.setMinWidth(ui.dp(26));
        mark.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
        row.addView(mark);
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(app.label() + "，" + app.packageName()
                + (selected ? "，当前预览" : "，点按预览"));
        row.setOnClickListener(view -> select.accept(app));
        return row;
    }

    private Notification notification() {
        var root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(ui.dp(14), ui.dp(14), ui.dp(10), ui.dp(14));
        root.setBackground(ui.round(ui.SURFACE, ui.dp(24), ui.BORDER, ui.dp(1)));
        root.setElevation(ui.dp(2));

        var row = ui.horizontal();
        row.setGravity(Gravity.TOP);
        var image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        image.setPadding(ui.dp(7), ui.dp(7), ui.dp(7), ui.dp(7));
        image.setBackground(ui.round(ui.RAISED, ui.dp(20), Color.TRANSPARENT, 0));
        image.setVisibility(View.INVISIBLE);
        row.addView(image, new LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)));

        var copy = ui.vertical();
        var meta = ui.horizontal();
        meta.setGravity(Gravity.CENTER_VERTICAL);
        meta.setPaddingRelative(0, 0, ui.dp(10), 0);
        var appName = ui.text("选择应用", 11, ui.INK, ui.medium);
        appName.setMaxLines(1);
        appName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        meta.addView(appName, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        meta.addView(ui.gap(8));
        var time = ui.text("刚刚", 10, ui.MUTED, ui.regular);
        time.setMaxLines(1);
        meta.addView(time);
        copy.addView(meta, ui.matchWrap());
        copy.addView(ui.gap(7));
        copy.addView(ui.text("推送通知预览", 14, ui.INK, ui.medium));
        var copyParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        copyParams.setMarginStart(ui.dp(12));
        row.addView(copy, copyParams);
        root.addView(row, ui.matchWrap());

        var status = ui.text("", 11, ui.MUTED, ui.regular);
        status.setPadding(ui.dp(4), 0, ui.dp(4), 0);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return new Notification(root, image, appName, status);
    }

    private void update(State state, Notification notification) {
        int index = state.mode.ordinal();
        Bitmap source = state.bitmaps[index];
        int color = state.mode == NotificationIconCatalog.Mode.ANIP && state.catalogColor != null
                && NotificationIconCatalog.colorizeEnabled(activity) ? state.catalogColor : ui.INK;
        notification.image.clearColorFilter();
        Bitmap display = source == null || state.mode == NotificationIconCatalog.Mode.APPLICATION
                ? source : NotificationGlyph.tint(source, color);
        notification.image.setImageBitmap(display);
        notification.image.setVisibility(display == null ? View.INVISIBLE : View.VISIBLE);
        String label = LABELS[index];
        String status = state.statuses[index];
        notification.status.setText(label + " · " + status);
        notification.status.setTextColor(state.warnings[index] ? ui.WARNING : ui.MUTED);
        notification.image.setContentDescription("模拟通知图标，" + label + "，" + status);
    }

    private void clear(State state, Notification notification) {
        state.catalogColor = null;
        Arrays.fill(state.bitmaps, null);
        Arrays.fill(state.statuses, "未选择");
        Arrays.fill(state.warnings, false);
        update(state, notification);
    }

    String samplePackage() { return samplePackage; }
    String status(NotificationIconCatalog.Mode mode) { return sample.statuses[mode.ordinal()]; }
    boolean warning(NotificationIconCatalog.Mode mode) { return sample.warnings[mode.ordinal()]; }

    int previewApp(ZygiskTargetManager.TargetApp app, Runnable ready) {
        int opening = ++generation;
        selection = app.packageName();
        load(app, opening, () -> true, loaded -> ready.run());
        return opening;
    }

    void cancelPreview(int opening) {
        if (generation != opening) return;
        generation++;
        selection = null;
        if (future != null) future.cancel(true);
        future = null;
    }

    private void load(ZygiskTargetManager.TargetApp app, int opening,
            java.util.function.BooleanSupplier visible, java.util.function.Consumer<State> ready) {
        String appPackage = app.packageName();
        if (future != null) future.cancel(true);
        future = worker.submit(() -> {
            Bitmap snapshot = null;
            Bitmap local = null;
            Bitmap application = null;
            NotificationIconCatalog.Icon catalog = null;
            try {
                var saved = NotificationIconPreview.read(activity, appPackage);
                if (saved != null) snapshot = saved.bitmap();
                if (snapshot == null) {
                    local = NotificationIconPreview.localOriginal(activity, appPackage);
                }
                try {
                    var icon = activity.getPackageManager().getApplicationIcon(appPackage);
                    if (icon != null) application = NotificationGlyph.draw(icon);
                } catch (android.content.pm.PackageManager.NameNotFoundException
                        | RuntimeException | LinkageError ignored) { }
                NotificationIconCatalog.start(activity);
                catalog = NotificationIconCatalog.find(appPackage);
                String status = NotificationIconCatalog.status(activity);
                if (catalog == null && ("updating".equals(status)
                        || "idle".equals(status) || "interrupted".equals(status))) {
                    long deadline = android.os.SystemClock.elapsedRealtime() + 1500;
                    while (!Thread.currentThread().isInterrupted()
                            && android.os.SystemClock.elapsedRealtime() < deadline) {
                        try {
                            Thread.sleep(100);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                        catalog = NotificationIconCatalog.find(appPackage);
                        if (catalog != null) break;
                    }
                }
            } catch (RuntimeException | LinkageError ignored) { }
            if (Thread.currentThread().isInterrupted()) return;
            Bitmap fallback = snapshot != null ? snapshot : local;
            Bitmap originalBitmap = mask(snapshot != null ? snapshot : local);
            Bitmap catalogBitmap = catalog == null ? mask(fallback) : null;
            String catalogStatus;
            boolean catalogWarning = catalog == null;
            if (catalog == null) {
                catalogStatus = "未匹配";
            } else if (NotificationIconCatalog.colorizeEnabled(activity) && catalog.color() != null) {
                catalogBitmap = NotificationGlyph.tint(catalog.bitmap(), catalog.color());
                catalogStatus = "图标库着色";
            } else {
                catalogBitmap = mask(catalog.bitmap());
                catalogStatus = "图标库";
            }
            Integer catalogColor = catalog == null ? null : catalog.color();
            Bitmap applicationResult = application;
            Bitmap catalogResult = catalogBitmap;
            String applicationStatus = application == null ? "无专用图标" : "应用资源";
            String originalStatus = snapshot == null ? "等待通知" : "最近通知";
            boolean applicationWarning = application == null;
            boolean originalWarning = snapshot == null;
            Bitmap[] bitmaps = {originalBitmap, applicationResult, catalogResult};
            String[] statuses = {originalStatus, applicationStatus, catalogStatus};
            boolean[] warnings = {originalWarning, applicationWarning, catalogWarning};
            activity.runOnUiThread(() -> {
                if (opening != generation || activity.isFinishing() || activity.isDestroyed()
                        || !visible.getAsBoolean() || !appPackage.equals(selection)) return;
                samplePackage = appPackage;
                sampleName = app.label();
                sample = new State(NotificationIconCatalog.mode(activity));
                sample.catalogColor = catalogColor;
                System.arraycopy(bitmaps, 0, sample.bitmaps, 0, bitmaps.length);
                System.arraycopy(statuses, 0, sample.statuses, 0, statuses.length);
                System.arraycopy(warnings, 0, sample.warnings, 0, warnings.length);
                refreshStage();
                ready.accept(sample);
            });
        });
    }

    private Bitmap mask(Bitmap bitmap) {
        return bitmap == null ? null : NotificationGlyph.tint(bitmap, Color.WHITE);
    }

    private static final class State {
        Integer catalogColor;
        final Bitmap[] bitmaps = new Bitmap[3];
        final String[] statuses = {"未选择", "未选择", "未选择"};
        final boolean[] warnings = new boolean[3];
        NotificationIconCatalog.Mode mode;

        State(NotificationIconCatalog.Mode mode) {
            this.mode = mode;
        }
    }

    private static final class Notification {
        final LinearLayout root;
        final ImageView image;
        final TextView appName;
        final TextView status;

        Notification(LinearLayout root, ImageView image, TextView appName, TextView status) {
            this.root = root;
            this.image = image;
            this.appName = appName;
            this.status = status;
        }
    }
}
