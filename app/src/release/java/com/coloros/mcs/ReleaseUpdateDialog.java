package com.coloros.mcs;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.Locale;
import java.util.function.Consumer;

/** Entry-driven update check: the settings home stays in place, only a candidate opens a dialog. */
final class ReleaseUpdateDialog {
    private static final String PREF = "release_updates";
    private static final String SKIPPED = "skipped_version";
    private final Activity activity;
    private final ReleaseUi ui;
    private final ReleaseUpdateCoordinator coordinator;
    private final Consumer<String> toast;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::refresh;
    private View row;
    private Consumer<String> composeRowValue;
    private LinearLayout card, progressGroup, notesBody;
    private TextView rowValue, title, badge, metadata, message, progressText;
    private BoundedScroll notesScroll;
    private Button primary, negative, later;
    private ProgressBar progress;
    private Dialog dialog;
    private final ConsoleUpdatePopup couiPopup;
    private boolean couiBound, couiOpen;
    private ReleaseUpdateCoordinator.Snapshot rendered;
    private boolean awaitingCheck;
    private int restoreMode;
    private String renderedNotes = null;

    ReleaseUpdateDialog(Activity activity, ReleaseUi ui, ReleaseUpdateCoordinator coordinator,
            Consumer<String> toast) {
        this.activity = activity;
        this.ui = ui;
        this.coordinator = coordinator;
        this.toast = toast;
        couiPopup = new ConsoleUpdatePopup(this::primaryAction, this::negativeAction, this::dismissCoui);
    }

    void bindCompose(View anchor, Consumer<String> value) {
        couiBound = false;
        row = anchor;
        rowValue = null;
        composeRowValue = value;
        refresh();
    }

    void bindCoui(View anchor, Consumer<String> value) {
        couiBound = true;
        row = anchor;
        rowValue = null;
        composeRowValue = value;
        refresh();
    }

    ConsoleUpdatePopup couiPresenter() { return couiPopup; }

    private boolean hasModal() { return dialog != null || couiOpen; }

    private void dismissCoui() {
        if (!couiOpen) return;
        couiOpen = false;
        couiPopup.hide();
        awaitingCheck = false;
        refresh();
    }

    private void dismissModal() {
        if (couiOpen) dismissCoui();
        else if (dialog != null) dialog.dismiss();
    }

    void bindRow(LinearLayout row, TextView value) {
        couiBound = false;
        composeRowValue = null;
        this.row = row;
        rowValue = value;
        row.setOnClickListener(view -> {
            if (this.row == view) request();
        });
        refresh();
    }

    int savedUiMode() {
        return couiOpen || (dialog != null && dialog.isShowing()) ? 2 : awaitingCheck ? 1 : restoreMode;
    }

    void restoreUi(int mode) {
        restoreMode = mode == 1 || mode == 2 ? mode : 0;
    }

    void request() {
        if (row == null || awaitingCheck || hasModal()) return;
        var state = coordinator.snapshot();
        switch (state.phase()) {
            case DOWNLOADING, DOWNLOADED, ERROR, CANCELLED, CANCELLING -> {
                if (state.update() != null) {
                    showCandidate();
                    refresh();
                    return;
                }
            }
            default -> { }
        }
        awaitingCheck = true;
        // Reattach to an existing check without issuing another request.
        if (state.phase() != ReleaseUpdateCoordinator.Phase.CHECKING) coordinator.check(activity);
        refresh();
    }

    void refresh() {
        handler.removeCallbacks(tick);
        if (row == null || activity.isFinishing() || activity.isDestroyed()) return;
        var state = coordinator.snapshot();
        if (row.isAttachedToWindow()) {
            if (restoreMode != 0) {
                int mode = restoreMode;
                restoreMode = 0;
                if (mode == 2 && state.update() != null) showCandidate();
                else if (mode == 1 && state.phase() != ReleaseUpdateCoordinator.Phase.IDLE)
                    awaitingCheck = true;
            }
            if (awaitingCheck && state.phase() != ReleaseUpdateCoordinator.Phase.CHECKING) {
                awaitingCheck = false;
                switch (state.phase()) {
                    case AVAILABLE -> showCandidate();
                    case CURRENT -> toast.accept("当前版本已是最新或更新的稳定版本");
                    case ERROR -> toast.accept(state.message() + "，点击重试");
                    case CANCELLED -> toast.accept("已取消检查更新");
                    default -> { }
                }
            }
        }
        updateRow(state);
        if (dialog != null && dialog.isShowing()) updateModal(state);
        if (couiOpen) {
            if (state.update() != null) couiPopup.show(state);
            else { couiOpen = false; couiPopup.hide(); }
        }
        if (awaitingCheck || restoreMode != 0 || hasModal()
                || state.phase() == ReleaseUpdateCoordinator.Phase.CHECKING
                || state.phase() == ReleaseUpdateCoordinator.Phase.DOWNLOADING
                || state.phase() == ReleaseUpdateCoordinator.Phase.CANCELLING)
            handler.postDelayed(tick, 160);
    }

    private String skippedVersion() {
        return activity.getSharedPreferences(PREF, Activity.MODE_PRIVATE).getString(SKIPPED, "");
    }

    private void updateRow(ReleaseUpdateCoordinator.Snapshot state) {
        if (row == null || (rowValue == null && composeRowValue == null)) return;
        String value = switch (state.phase()) {
            case IDLE -> "";
            case CHECKING -> "检查中…";
            case CURRENT -> "已是最新";
            case AVAILABLE -> state.update().version().equals(skippedVersion())
                    ? "已跳过 v" + state.update().version() : "发现 v" + state.update().version();
            case DOWNLOADING -> "下载中 " + percent(state) + "%";
            case CANCELLING -> "取消中…";
            case DOWNLOADED -> "已下载 v" + state.update().version();
            case CANCELLED -> "已取消";
            case ERROR -> state.update() == null ? "检查失败" : "下载失败";
        };
        if (composeRowValue != null) {
            composeRowValue.accept(value);
            return;
        }
        if (!value.contentEquals(rowValue.getText())) rowValue.setText(value);
        rowValue.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
        rowValue.setTextColor(state.phase() == ReleaseUpdateCoordinator.Phase.ERROR ? ui.NEGATIVE
                : state.phase() == ReleaseUpdateCoordinator.Phase.AVAILABLE
                && !state.update().version().equals(skippedVersion()) ? ui.ACCENT : ui.MUTED);
        row.setContentDescription("检查更新" + (value.isEmpty() ? "" : "，" + value));
        row.setClickable(!awaitingCheck);
        row.setFocusable(true);
    }

    private void showCandidate() {
        if (hasModal() || row == null || !row.isAttachedToWindow()
                || activity.isFinishing() || activity.isDestroyed()
                || coordinator.snapshot().update() == null) return;
        if (couiBound) {
            couiOpen = true;
            couiPopup.show(coordinator.snapshot());
            return;
        }
        var modal = new Dialog(activity);
        modal.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog = modal;
        card = ui.vertical();
        card.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(20));
        card.setBackground(ui.round(ui.SURFACE, ui.dp(24), ui.BORDER, ui.dp(1)));

        var header = ui.horizontal();
        header.setGravity(Gravity.CENTER_VERTICAL);
        var icon = new ImageView(activity);
        icon.setImageResource(R.mipmap.ic_launcher);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        icon.setBackground(ui.round(ui.GROUND_SOFT, ui.dp(13), ui.BORDER, ui.dp(1)));
        icon.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));
        header.addView(icon, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        header.addView(ui.gap(12));
        var copy = ui.vertical();
        title = ui.text("发现新版本", 20, ui.INK, ui.bold);
        title.setAccessibilityHeading(true);
        copy.addView(title, ui.matchWrap());
        copy.addView(ui.gap(5));
        var versionLine = ui.horizontal();
        var configuration = activity.getResources().getConfiguration();
        boolean stack = configuration.screenWidthDp <= 360 || configuration.fontScale > 1.2f;
        if (stack) versionLine.setOrientation(LinearLayout.VERTICAL);
        versionLine.setGravity(stack ? Gravity.START : Gravity.CENTER_VERTICAL);
        badge = ui.text("", 13, ui.ACCENT, ui.medium);
        badge.setPadding(ui.dp(7), ui.dp(3), ui.dp(7), ui.dp(3));
        badge.setBackground(ui.round(ui.ACCENT_SOFT, ui.dp(8), Color.TRANSPARENT, 0));
        versionLine.addView(badge, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        versionLine.addView(ui.gap(stack ? 4 : 7));
        metadata = ui.text("", 12, ui.MUTED, ui.regular);
        versionLine.addView(metadata, stack ? ui.matchWrap() : ui.weight(1));
        copy.addView(versionLine, ui.matchWrap());
        header.addView(copy, ui.weight(1));
        card.addView(header, ui.matchWrap());
        card.addView(ui.gap(16));

        notesScroll = new BoundedScroll(activity);
        notesScroll.setBackground(ui.round(ui.GROUND_SOFT, ui.dp(16), Color.TRANSPARENT, 0));
        notesScroll.setPadding(ui.dp(13), ui.dp(14), ui.dp(13), ui.dp(14));
        notesScroll.setClipToPadding(true);
        notesScroll.setFillViewport(false);
        notesScroll.setVerticalScrollBarEnabled(true);
        notesScroll.setNestedScrollingEnabled(true);
        notesBody = ui.vertical();
        notesScroll.addView(notesBody, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(notesScroll, ui.matchWrap());

        message = ui.text("", 13, ui.MUTED, ui.medium);
        message.setPadding(0, ui.dp(10), 0, 0);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        card.addView(message, ui.matchWrap());
        progressGroup = ui.vertical();
        progressGroup.addView(ui.gap(10));
        progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        progress.setProgressTintList(ColorStateList.valueOf(ui.ACCENT));
        progress.setIndeterminateTintList(ColorStateList.valueOf(ui.ACCENT));
        progressGroup.addView(progress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(10)));
        progressGroup.addView(ui.gap(5));
        progressText = ui.muted("");
        progressGroup.addView(progressText, ui.matchWrap());
        card.addView(progressGroup, ui.matchWrap());

        card.addView(ui.gap(14));
        primary = modalButton(true);
        primary.setOnClickListener(view -> primaryAction());
        card.addView(primary, ui.matchWrap());
        card.addView(ui.gap(8));
        negative = modalButton(false);
        later = modalButton(false);
        negative.setOnClickListener(view -> negativeAction());
        later.setOnClickListener(view -> modal.dismiss());
        card.addView(ReleaseDialog.actions(activity, ui, negative, later), ui.matchWrap());

        var outer = new ScrollView(activity);
        outer.setFillViewport(false);
        outer.setVerticalScrollBarEnabled(false);
        outer.addView(card, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        modal.setContentView(outer);
        modal.setCanceledOnTouchOutside(true);
        modal.setOnDismissListener(ignored -> {
            if (dialog == modal) {
                clearModal();
                awaitingCheck = false;
                refresh();
            }
        });
        var window = modal.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(.58f);
            window.setGravity(Gravity.CENTER);
            if (ReleaseUi.motionEnabled(activity))
                window.setWindowAnimations(R.style.ReleaseDialogAnimation);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            int width = activity.getResources().getDisplayMetrics().widthPixels;
            window.setLayout(Math.min(ui.dp(420), width - ui.dp(width / ui.density <= 360 ? 32 : 64)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        rendered = null;
        renderedNotes = null;
        updateModal(coordinator.snapshot());
        modal.show();
    }

    private Button modalButton(boolean emphasis) {
        var button = ui.button("", false);
        button.setTextSize(14);
        button.setTextColor(emphasis ? ui.ACCENT : ui.INK);
        button.setBackground(ui.round(emphasis ? ui.ACCENT_SOFT : ui.GROUND_SOFT,
                ui.dp(14), Color.TRANSPARENT, 0));
        button.setElevation(0);
        button.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
        button.setMinimumHeight(ui.dp(48));
        return button;
    }

    private void primaryAction() {
        if (!hasModal()) return;
        var state = coordinator.snapshot();
        switch (state.phase()) {
            case AVAILABLE, ERROR, CANCELLED -> {
                if (state.update() != null) {
                    activity.getSharedPreferences(PREF, Activity.MODE_PRIVATE).edit().remove(SKIPPED).apply();
                    coordinator.download(activity);
                }
            }
            case DOWNLOADED -> dismissModal();
            default -> { }
        }
        refresh();
    }

    private void negativeAction() {
        if (!hasModal()) return;
        var state = coordinator.snapshot();
        switch (state.phase()) {
            case DOWNLOADING -> coordinator.cancel();
            case DOWNLOADED -> {
                if (couiOpen) {
                    couiOpen = false;
                    couiPopup.hide();
                } else {
                    var old = dialog;
                    clearModal();
                    old.setOnDismissListener(null);
                    old.dismiss();
                }
                requestCheckAgain();
            }
            case AVAILABLE, ERROR, CANCELLED -> {
                if (state.update() != null) activity.getSharedPreferences(PREF, Activity.MODE_PRIVATE)
                        .edit().putString(SKIPPED, state.update().version()).apply();
                dismissModal();
            }
            default -> { }
        }
        refresh();
    }

    private void requestCheckAgain() {
        if (row == null) return;
        awaitingCheck = true;
        coordinator.check(activity);
        refresh();
    }

    private void updateModal(ReleaseUpdateCoordinator.Snapshot state) {
        if (dialog == null || state.update() == null || state.equals(rendered)) return;
        rendered = state;
        var candidate = state.update();
        badge.setText("v" + candidate.version());
        metadata.setText("v" + BuildConfig.VERSION_NAME + " → v" + candidate.version()
                + " · " + size(candidate.size()));
        String body = formatNotes(candidate.notes());
        if (!body.equals(renderedNotes)) {
            renderedNotes = body;
            renderNotes(body);
        }
        boolean downloading = state.phase() == ReleaseUpdateCoordinator.Phase.DOWNLOADING;
        boolean cancelling = state.phase() == ReleaseUpdateCoordinator.Phase.CANCELLING;
        boolean downloaded = state.phase() == ReleaseUpdateCoordinator.Phase.DOWNLOADED;
        boolean error = state.phase() == ReleaseUpdateCoordinator.Phase.ERROR;
        title.setText(downloaded ? "下载完成" : error ? "下载失败" : downloading || cancelling
                ? "下载更新" : "发现新版本");
        String notice = switch (state.phase()) {
            case DOWNLOADING -> state.received() >= state.total() ? "正在校验安装包并保存…" : "";
            case CANCELLING -> "正在取消，请稍候…";
            case DOWNLOADED -> "校验通过，已保存到 下载/OPush/" + state.filename();
            case CANCELLED -> "已取消，可以重新下载。";
            case ERROR -> state.message();
            default -> "";
        };
        message.setText(notice);
        message.setVisibility(notice.isEmpty() ? View.GONE : View.VISIBLE);
        message.setTextColor(error ? ui.NEGATIVE : downloaded ? ui.POSITIVE : ui.MUTED);
        progressGroup.setVisibility(downloading || cancelling ? View.VISIBLE : View.GONE);
        if (downloading || cancelling) {
            progress.setProgress(percent(state) * 10);
            progress.setContentDescription("下载进度 " + percent(state) + "%");
            progressText.setText(size(state.received()) + " / " + size(state.total())
                    + " · " + percent(state) + "%");
        }
        primary.setText(downloaded ? "完成" : cancelling ? "正在取消" : downloading ? "正在下载"
                : error ? "重试下载" : "下载更新");
        primary.setEnabled(!downloading && !cancelling);
        primary.setAlpha(primary.isEnabled() ? 1f : .65f);
        negative.setText(downloaded ? "重新检查" : downloading || cancelling ? "取消下载" : "跳过此版本");
        negative.setEnabled(!cancelling);
        negative.setAlpha(negative.isEnabled() ? 1f : .6f);
        later.setText(downloading || cancelling ? "关闭窗口" : "稍后再说");
    }

    private void renderNotes(String body) {
        notesBody.removeAllViews();
        boolean first = true;
        for (String line : body.split("\r?\n")) {
            String text = line.trim();
            if (text.isEmpty()) continue;
            if (!first) notesBody.addView(ui.gap(12));
            first = false;
            if (text.startsWith("• ")) {
                var item = ui.horizontal();
                item.setGravity(Gravity.TOP);
                var dot = ui.text("•", 17, ui.ACCENT, ui.bold);
                dot.setGravity(Gravity.TOP);
                item.addView(dot, new LinearLayout.LayoutParams(ui.dp(14), ViewGroup.LayoutParams.WRAP_CONTENT));
                var paragraph = ui.text(text.substring(2), 14, ui.INK_SOFT, ui.regular);
                item.addView(paragraph, ui.weight(1));
                notesBody.addView(item, ui.matchWrap());
            } else {
                notesBody.addView(ui.text(text, 14, ui.INK_SOFT, ui.regular), ui.matchWrap());
            }
        }
    }

    static String formatNotes(String body) {
        if (body == null || body.trim().isEmpty()) return "本次发布未提供更新说明。";
        String text = body.trim();
        int newline = text.indexOf('\n');
        String first = (newline < 0 ? text : text.substring(0, newline))
                .replaceFirst("^#{1,6} *", "").trim();
        if ("更新说明".equals(first) || "更新日志".equals(first))
            text = newline < 0 ? "" : text.substring(newline + 1).trim();
        if (text.isEmpty()) return "本次发布未提供更新说明。";
        return text.replaceAll("(?m)^#{1,6} +", "")
                .replaceAll("(?m)^[-*] +", "• ").replace("**", "").replace("`", "");
    }

    static int percent(ReleaseUpdateCoordinator.Snapshot state) {
        return state.total() <= 0 ? 0 : (int) Math.min(100, state.received() * 100.0 / state.total());
    }

    static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.1f MiB", bytes / (1024.0 * 1024));
    }

    private void clearModal() {
        dialog = null;
        card = progressGroup = notesBody = null;
        title = badge = metadata = message = progressText = null;
        notesScroll = null;
        progress = null;
        primary = negative = later = null;
        rendered = null;
        renderedNotes = null;
    }

    void detach() {
        handler.removeCallbacks(tick);
        row = null;
        rowValue = null;
        composeRowValue = null;
        awaitingCheck = false;
        restoreMode = 0;
        couiBound = couiOpen = false;
        couiPopup.hide();
        var old = dialog;
        clearModal();
        if (old != null) {
            old.setOnDismissListener(null);
            old.dismiss();
        }
        // The process-local worker deliberately survives dismissal/navigation.
    }

    private final class BoundedScroll extends ScrollView {
        BoundedScroll(Activity activity) { super(activity); }
        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int screen = activity.getResources().getDisplayMetrics().heightPixels;
            int max = Math.min(ui.dp(270), Math.max(ui.dp(74), (int) (screen * .32f)));
            if (MeasureSpec.getMode(heightSpec) != MeasureSpec.UNSPECIFIED)
                max = Math.min(max, MeasureSpec.getSize(heightSpec));
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
        }
    }
}
