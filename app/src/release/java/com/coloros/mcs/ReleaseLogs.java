package com.coloros.mcs;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;

final class ReleaseLogs {
    enum Page { HOME, SETTINGS, RAW }
    private static final String[] FILTERS = {"全部", "推送", "注册", "连接", "异常"};
    private final ReleaseActivity activity;
    private final ReleaseUi ui;
    private final Map<String, String> labels = new HashMap<>();
    private final Set<String> expanded = new LinkedHashSet<>(List.of("长连接"));
    private final List<ReleaseLogEvent> visible = new ArrayList<>();
    private List<ReleaseLogEvent> events = List.of();
    private String source;
    private boolean merged;
    private boolean pending;
    private List<?> diagnosticValues = List.of();
    private LinearLayout diagnosticHost;
    private final Map<String, DiagnosticCard> diagnosticCards = new HashMap<>();
    private String query = "";
    private int filter;
    private boolean diagnostics;
    private int position;
    private int offset;
    private ReleaseLogEvent opened;
    private ListView list;
    private Timeline adapter;
    private LinearLayout host;
    private RadioGroup sectionSelector;
    private SectionDeck sections;
    private boolean timelineDirty;
    private boolean diagnosticDirty;
    private boolean resetTimelinePending;
    private LinearLayout filters;
    private TextView empty;
    private View latest;
    private TextView raw;
    private Runnable cancelSearch;
    private ReleaseDashboardState state;
    private ConsoleLogs composeHome;
    private ConsoleRawLog composeRaw;
    private ConsoleLogOptions composeOptions;
    Page page = Page.HOME;

    ReleaseLogs(ReleaseActivity activity, ReleaseUi ui) {
        this.activity = activity;
        this.ui = ui;
    }

    private int dp(int value) { return ui.dp(value); }

    private ImageView icon(int drawable, int size, String label) {
        ImageView view = new ImageView(activity);
        view.setImageResource(drawable);
        view.setColorFilter(label == null ? ui.MUTED : ui.INK);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setContentDescription(label);
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return view;
    }

    private ImageView chevron() {
        var arrow = icon(R.drawable.ic_expand_more, 18, null);
        ((LinearLayout.LayoutParams) arrow.getLayoutParams()).setMarginStart(dp(7));
        return arrow;
    }

    private void enter(View view, int direction) {
        if (!ReleaseUi.motionEnabled(activity)) return;
        view.animate().cancel();
        view.setAlpha(.25f);
        view.setTranslationX(dp(14) * direction);
        view.animate().alpha(1f).translationX(0).setDuration(ReleaseUi.MOTION_TEXT_IN_MS)
                .setInterpolator(ReleaseUi.STANDARD_EASING).start();
    }

    private void transitionHeader(View incoming, View outgoing, int direction) {
        incoming.animate().cancel();
        outgoing.animate().cancel();
        incoming.setVisibility(View.VISIBLE);
        if (!ReleaseUi.motionEnabled(activity) || !incoming.isLaidOut()) {
            outgoing.setVisibility(View.INVISIBLE);
            incoming.setAlpha(1f);
            incoming.setTranslationX(0);
            return;
        }
        outgoing.animate().alpha(0f).translationX(-direction * dp(12))
                .setDuration(ReleaseUi.MOTION_TEXT_OUT_MS).setInterpolator(ReleaseUi.STANDARD_EASING)
                .withEndAction(() -> outgoing.setVisibility(View.INVISIBLE)).start();
        incoming.animate().alpha(1f).translationX(0)
                .setDuration(ReleaseUi.MOTION_CONTENT_MS).setInterpolator(ReleaseUi.STANDARD_EASING).start();
    }

    void header(LinearLayout header, View brand) {
        if (page != Page.HOME) return;
        var stack = new FrameLayout(activity);
        var title = ui.horizontal();
        var editor = ui.horizontal();
        header.removeView(brand);
        title.addView(brand);
        stack.addView(title, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
        stack.addView(editor, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
        header.addView(stack, ui.weight(1));
        editor.setVisibility(View.INVISIBLE);
        editor.setTranslationX(dp(12));
        editor.setAlpha(0f);
        var find = icon(R.drawable.ic_log_search, 42, "搜索");
        var menu = icon(R.drawable.ic_log_more, 42, "更多");
        for (var button : List.of(find, menu)) {
            button.setPadding(dp(10), dp(10), dp(10), dp(10));
            title.addView(button);
        }
        menu.setOnClickListener(view -> menu());
        var search = ReleaseDialog.input(activity, ui, false);
        search.setHint("搜索事件、应用或包名");
        search.setHintTextColor(ui.MUTED);
        search.setMinHeight(dp(44));
        search.setBackground(ui.round(ui.ACTIVE, dp(24), Color.TRANSPARENT, 0));
        editor.addView(search, ui.weight(1));
        var cancel = ui.textButton("取消");
        cancel.setTextColor(ui.INK);
        cancel.setMinWidth(dp(48));
        cancel.setMinimumWidth(dp(48));
        editor.addView(cancel);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            public void onTextChanged(CharSequence text, int start, int before, int count) { }
            public void afterTextChanged(Editable text) {
                String next = text.toString().trim();
                if (next.equals(query)) return;
                query = next;
                if (composeHome != null) composeHome.search(next);
                if (sections != null && sections.transitioning) resetTimelinePending = true;
                else if (list != null) applyFilters(true);
            }
        });
        find.setOnClickListener(view -> {
            if (cancelSearch != null) return;
            if (diagnostics && composeHome != null) composeHome.showSection(false);
            if (diagnostics && sectionSelector != null) {
                sectionSelector.getChildAt(0).performClick();
            }
            cancelSearch = () -> {
                search.setText("");
                search.clearFocus();
                search.setEnabled(false);
                activity.getSystemService(InputMethodManager.class)
                        .hideSoftInputFromWindow(search.getWindowToken(), 0);
                transitionHeader(title, editor, -1);
            };
            transitionHeader(editor, title, 1);
            search.setEnabled(true);
            search.requestFocus();
            activity.getSystemService(InputMethodManager.class).showSoftInput(search, 0);
        });
        cancel.setOnClickListener(view -> closeSearch());
    }

    void showMenu(){menu();}
    void searchFromHeader(String text) {
        query=text;
        if (composeHome!=null) composeHome.search(query);
    }
    void startComposeSearch(){ if (composeHome!=null && diagnostics) composeHome.showSection(false); }
    boolean closeSearch() {
        if (activity.dismissConsoleSearch()) return true;
        if (cancelSearch == null) return false;
        var dismiss = cancelSearch;
        cancelSearch = null;
        dismiss.run();
        return true;
    }

    private void rememberTimelinePosition() {
        if (composeHome != null) {
            position = composeHome.getLastIndex();
            offset = composeHome.getLastOffset();
            return;
        }
        if (!query.isEmpty() || resetTimelinePending) {
            position = offset = 0;
        } else if (list != null && list.getChildCount() > 0) {
            position = list.getFirstVisiblePosition();
            offset = list.getChildAt(0).getTop();
        }
    }

    private void releaseSections() {
        composeHome = null;
        composeRaw = null;
        composeOptions = null;
        if (sectionSelector != null) ui.finishSegmentSelection(sectionSelector);
        if (sections != null) sections.frame(diagnostics ? 1f : 0f, true);
        sectionSelector = null;
        sections = null;
        diagnosticHost = null;
        diagnosticCards.clear();
        resetTimelinePending = false;
        list = null;
        adapter = null;
        filters = null;
        latest = null;
        empty = null;
    }

    void detach() {
        rememberTimelinePosition();
        closeSearch();
        releaseSections();
        host = null;
        raw = null;
    }

    private void menu() {
        choose("更多", List.of("日志记录设置", "查看原始日志", "导出日志（TXT）", "导出诊断包", "清空日志"),
                -1, this::selectMenuAction, R.drawable.ic_log_settings, R.drawable.ic_log_raw, R.drawable.ic_log_download,
                R.drawable.ic_log_download, R.drawable.ic_log_trash);
    }

    private void selectMenuAction(int choice) {
        switch (choice) {
            case 0 -> activity.openLogPage(Page.SETTINGS);
            case 1 -> activity.openLogPage(Page.RAW);
            case 2 -> activity.requestLogExport(true);
            case 3 -> activity.requestLogExport(false);
            case 4 -> confirmClear();
        }
    }

    private void choose(String title, List<String> options, int selected, IntConsumer action, int... icons) {
        var dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        var scroll = new ScrollView(activity);
        boolean menu = icons.length > 0;
        var content = menu ? ui.vertical() : ui.card();
        if (menu) {
            var background = ui.round(ui.STONE_MID, dp(26), Color.TRANSPARENT, 0);
            float radius = dp(26);
            background.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
            content.setBackground(background);
            content.setPadding(dp(23), dp(10), dp(23), dp(26));
            var handle = new View(activity);
            handle.setBackground(ui.pill(ui.FAINT));
            var params = new LinearLayout.LayoutParams(dp(38), dp(4));
            params.gravity = Gravity.CENTER_HORIZONTAL;
            params.bottomMargin = dp(15);
            content.addView(handle, params);
        } else content.setPadding(dp(22), dp(12), dp(22), dp(22));
        if (selected >= 0) content.addView(ui.sectionTitle(title));
        for (int index = 0; index < options.size(); index++) {
            int choice = index;
            String name = options.get(index);
            var row = ui.horizontal();
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(50));
            int color = menu && icons[index] == R.drawable.ic_log_trash
                    ? activity.getColor(R.color.opush_log_clear) : ui.INK;
            var label = ui.text(name, 15, color, menu ? ui.regular : ui.medium);
            if (menu) {
                if (index > 0) {
                    var divider = new View(activity);
                    divider.setBackgroundColor(ui.STONE_EDGE);
                    content.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
                }
                var drawable = activity.getDrawable(icons[index]).mutate();
                drawable.setTint(color);
                label.setCompoundDrawablesRelativeWithIntrinsicBounds(drawable, null, null, null);
                label.setCompoundDrawablePadding(dp(15));
                label.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            }
            row.addView(label, ui.weight(1));
            if (index == selected) row.addView(ui.text("✓", 18, ui.POSITIVE, ui.bold));
            row.setOnClickListener(view -> {
                dialog.dismiss();
                action.accept(choice);
            });
            content.addView(row, ui.matchWrap());
        }
        scroll.addView(content);
        dialog.setContentView(scroll);
        dialog.setCanceledOnTouchOutside(true);
        var window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM);
        window.setLayout(-1, -2);
        if (menu) {
            window.setWindowAnimations(ReleaseUi.motionEnabled(activity)
                    ? R.style.ReleaseLogMenuAnimation : 0);
        }
        dialog.show();
    }

    private void confirmClear() {
        activity.confirmAction("清空全部日志？", null, "清空日志", () -> {
            ServiceEventLog.clear(activity);
            opened = null;
            position = offset = 0;
            if (composeHome != null) composeHome.reset();
            if (sections != null) resetTimelinePending = true;
            refresh(state);
        });
    }

    void render(LinearLayout content, ReleaseDashboardState dashboard) {
        rememberTimelinePosition();
        releaseSections();
        host = content;
        state = dashboard;
        content.removeAllViews();
        raw = null;
        list = null;
        boolean home = page == Page.HOME;
        content.setPadding(dp(20), dp(6), dp(20), dp(home ? 82 : 20));
        if (page == Page.SETTINGS) {
            settings(content);
            return;
        }
        if (page == Page.RAW) {
            composeRaw=new ConsoleRawLog(activity,ServiceEventLog.read(activity));
            content.addView(composeRaw.getView(),ui.matchWrap());
            return;
        }
        composeHome = createHomePresenter();
        updateEvents();
        composeHome.update(events, diagnosticGroups());
        content.addView(composeHome.getView(), new LinearLayout.LayoutParams(-1, 0, 1));
    }
    void bindColorOs(ReleaseDashboardState dashboard,ColorOsSettingsSurface surface){
        state=dashboard;
        switch(page){
            case HOME->{if(composeHome==null)composeHome=createHomePresenter();refresh(dashboard);
                surface.bindLogs(composeHome,this::selectMenuAction,this::searchFromHeader);}
            case RAW->{if(composeRaw==null)composeRaw=new ConsoleRawLog(activity,ServiceEventLog.read(activity));else refresh(dashboard);surface.bindRaw(composeRaw);}
            case SETTINGS->{if(composeOptions==null)composeOptions=createOptionsPresenter();else composeOptions.refresh();surface.bindLogOptions(composeOptions);}
        }
    }
    private ConsoleLogs createHomePresenter(){
        return new ConsoleLogs(activity, diagnostics, filter, query, position, offset, expanded,
                value -> { closeSearch(); diagnostics = value; }, value -> filter = value,
                this::copy, this::label);
    }

    private void ensureSection(SectionDeck deck) {
        if (diagnostics) {
            if (deck.diagnosticBody.getChildCount() == 0) showDiagnostics(deck.diagnosticBody);
        } else if (list == null) {
            showTimeline(deck.timeline);
        }
    }

    /** A single viewport for the two live panes. Only the selector drives its motion. */
    private final class SectionDeck extends FrameLayout {
        final LinearLayout timeline = ui.vertical();
        final LinearLayout diagnosticBody = ui.vertical();
        final ScrollView diagnosticScroll = new ScrollView(activity);
        boolean transitioning;
        final int normalFocusability;

        SectionDeck() {
            super(activity);
            // The enclosing fillViewport ScrollView must measure a finite section before
            // redistributing its remaining height to the weighted deck.
            setMinimumHeight(dp(136));
            normalFocusability = getDescendantFocusability();
            diagnosticScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
            diagnosticScroll.addView(diagnosticBody, new ScrollView.LayoutParams(-1, -2));
            addView(timeline, new FrameLayout.LayoutParams(-1, -1));
            addView(diagnosticScroll, new FrameLayout.LayoutParams(-1, -1));
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            if (View.MeasureSpec.getMode(heightSpec) == View.MeasureSpec.UNSPECIFIED)
                heightSpec = View.MeasureSpec.makeMeasureSpec(getSuggestedMinimumHeight(),
                        View.MeasureSpec.EXACTLY);
            super.onMeasure(widthSpec, heightSpec);
        }

        @Override protected void dispatchDraw(Canvas canvas) {
            int saved = canvas.save();
            canvas.clipRect(0, 0, getWidth(), getHeight());
            super.dispatchDraw(canvas);
            canvas.restoreToCount(saved);
        }

        void begin() {
            transitioning = true;
            setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
            var focused = findFocus();
            if (focused != null && focused != this) focused.clearFocus();
            cancelPendingInputEvents();
            requestDisallowInterceptTouchEvent(false);
            // Finish a previous filter-only enter effect; the deck now owns section motion.
            for (View view : new View[]{list, empty}) if (view != null) {
                view.animate().cancel();
                view.setTranslationX(0f);
                view.setAlpha(1f);
            }
            timeline.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            diagnosticScroll.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            timeline.setVisibility(View.VISIBLE);
            diagnosticScroll.setVisibility(View.VISIBLE);
        }

        void frame(float progress, boolean settled) {
            float p = Math.max(0f, Math.min(1f, progress));
            float distance = dp(28) * (getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -1f : 1f);
            timeline.setTranslationX(-distance * p);
            timeline.setAlpha(1f - p);
            diagnosticScroll.setTranslationX(distance * (1f - p));
            diagnosticScroll.setAlpha(p);
            if (!settled) return;
            transitioning = false;
            boolean showDiagnostics = p >= .5f;
            timeline.setVisibility(showDiagnostics ? View.INVISIBLE : View.VISIBLE);
            diagnosticScroll.setVisibility(showDiagnostics ? View.VISIBLE : View.INVISIBLE);
            timeline.setImportantForAccessibility(showDiagnostics
                    ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            diagnosticScroll.setImportantForAccessibility(showDiagnostics
                    ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            setDescendantFocusability(normalFocusability);
        }

        @Override protected void onDetachedFromWindow() {
            if (sections == this && sectionSelector != null) {
                ui.finishSegmentSelection(sectionSelector);
                frame(diagnostics ? 1f : 0f, true);
            }
            super.onDetachedFromWindow();
        }

        @Override public boolean onInterceptTouchEvent(android.view.MotionEvent event) {
            return transitioning || super.onInterceptTouchEvent(event);
        }

        @Override public boolean onTouchEvent(android.view.MotionEvent event) {
            return transitioning || super.onTouchEvent(event);
        }
    }

    private void showTimeline(LinearLayout content) {
        filters = ui.horizontal();
        for (int index = 0; index < FILTERS.length; index++) {
            int choice = index;
            var chip = ui.segmentedButton(FILTERS[index], index == filter);
            chip.setMinHeight(dp(36));
            chip.setPadding(0, 0, 0, 0);
            chip.setTextSize(13);
            chip.setOnClickListener(view -> {
                if (filter == choice) return;
                int direction = Integer.compare(choice, filter);
                filter = choice;
                applyFilters(true);
                enter(visible.isEmpty() ? empty : list, direction);
            });
            var params = ui.weight(1);
            if (index > 0) params.leftMargin = dp(6);
            filters.addView(chip, params);
        }
        content.addView(ui.gap(14));
        content.addView(filters, ui.matchWrap());
        content.addView(ui.gap(14));
        var frame = new FrameLayout(activity);
        frame.setBackground(ui.round(Color.TRANSPARENT, dp(22), Color.TRANSPARENT, 0));
        frame.setClipToOutline(true);
        list = new ListView(activity);
        list.setDivider(null);
        list.setVerticalScrollBarEnabled(false);
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        adapter = new Timeline();
        list.setAdapter(adapter);
        frame.addView(list, new FrameLayout.LayoutParams(-1, -1));
        empty = ui.muted("");
        empty.setGravity(Gravity.CENTER);
        frame.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        latest = ui.iconAction("↑");
        latest.setContentDescription("返回最新");
        latest.setBackground(ui.pill(ui.ACTIVE));
        latest.setElevation(dp(3));
        latest.setVisibility(View.GONE);
        latest.setOnClickListener(view -> {
            opened = null;
            applyFilters(true);
        });
        var corner = new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.BOTTOM | Gravity.END);
        corner.setMargins(0, 0, dp(12), dp(12));
        frame.addView(latest, corner);
        list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            public void onScrollStateChanged(android.widget.AbsListView view, int mode) { }
            public void onScroll(android.widget.AbsListView view, int first, int count, int total) {
                if (view != list || count == 0) return;
                latest.setVisibility(first > 0 || pending ? View.VISIBLE : View.GONE);
            }
        });
        var surface = new ReleaseStoneLayout(activity, ui.density);
        surface.addView(frame, new LinearLayout.LayoutParams(-1, -1));
        content.addView(surface, new LinearLayout.LayoutParams(-1, 0, 1));
        updateEvents();
        boolean reset = resetTimelinePending;
        applyFilters(reset);
        if (!reset && (position > 0 || offset != 0)) list.setSelectionFromTop(position, offset);
        position = offset = 0;
    }

    private String label(String name) {
        if (name.isEmpty()) return "";
        return labels.computeIfAbsent(name, key -> {
            try {
                var manager = activity.getPackageManager();
                return manager.getApplicationLabel(manager.getApplicationInfo(key, 0)).toString();
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
                return key;
            }
        });
    }

    private boolean updateEvents() {
        String lines = ServiceEventLog.storedLines(activity);
        boolean merge = ServiceEventLog.mergeHeartbeats(activity);
        if (lines.equals(source) && merged == merge) return false;
        source = lines;
        merged = merge;
        events = ReleaseLogEvent.parse(ServiceEventLog.read(activity), merge);
        timelineDirty = true;
        diagnosticDirty = true;
        if (list == null || list.getChildCount() == 0) opened = null;
        return true;
    }

    boolean attached() { return host != null; }

    void refresh(ReleaseDashboardState dashboard) {
        state = dashboard;
        if (composeHome != null && page == Page.HOME) {
            updateEvents();
            composeHome.update(events, diagnosticGroups());
            return;
        }
        if(composeRaw!=null && page==Page.RAW){composeRaw.update(ServiceEventLog.read(activity));return;}
        if(composeOptions!=null && page==Page.SETTINGS){composeOptions.refresh();return;}
        if (page == Page.HOME && sections != null && !sections.transitioning) refreshHome();
    }

    private void refreshHome() {
        if (sections == null || sections.transitioning || state == null) return;
        // Refresh ticks during motion only update state. Commit the newest state once
        // the shared pill/content animation settles.
        if (resetTimelinePending && list != null) {
            updateEvents();
            applyFilters(true);
        }
        if (diagnostics) {
            showDiagnostics(sections.diagnosticBody);
        } else refreshTimeline();
    }

    private void refreshTimeline() {
        if (list != null && (updateEvents() || timelineDirty)) {
            if (list.canScrollVertically(-1) || opened != null) {
                pending = true;
                latest.setVisibility(View.VISIBLE);
            } else applyFilters(false);
        }
    }

    private void applyFilters(boolean reset) {
        if (reset) opened = null;
        timelineDirty = false;
        resetTimelinePending = false;
        pending = false;
        for (int index = 0; index < filters.getChildCount(); index++) {
            var chip = (TextView) filters.getChildAt(index);
            boolean active = index == filter;
            ui.applySegmentedSelection(chip, active);
            chip.setContentDescription(FILTERS[index] + (active ? "，当前筛选" : ""));
        }
        visible.clear();
        for (var event : events) {
            if (event.matches(filter, query, query.isEmpty() ? "" : label(event.app())))
                visible.add(event);
        }
        empty.setText(events.isEmpty() ? "暂无运行日志" : "没有匹配的日志");
        empty.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
        latest.setVisibility(View.GONE);
        adapter.notifyDataSetChanged();
        if (reset) list.setSelection(0);
    }

    private void copy(ReleaseLogEvent event) {
        activity.getSystemService(ClipboardManager.class)
                .setPrimaryClip(ClipData.newPlainText("日志", event.raw()));
        if (android.os.Build.VERSION.SDK_INT < 33)
            Toast.makeText(activity, "已复制", Toast.LENGTH_SHORT).show();
    }

    private final class Timeline extends BaseAdapter {
        public int getCount() { return visible.size(); }
        public ReleaseLogEvent getItem(int index) { return visible.get(index); }
        public long getItemId(int index) { return index; }

        public View getView(int index, View reused, ViewGroup parent) {
            var row = reused == null ? new EventRow() : (EventRow) reused;
            var event = getItem(index);
            row.bind(event, index > 0, index + 1 < getCount());
            return row;
        }
    }

    private final class Disclosure extends LinearLayout {
        private final ImageView arrow;
        private float fraction;
        private ValueAnimator animator;

        Disclosure(ImageView arrow) {
            super(activity);
            this.arrow = arrow;
            setOrientation(VERTICAL);
        }

        void expand(boolean open, boolean animate) {
            if (animator != null) animator.cancel();
            float target = open ? 1f : 0f;
            if (!animate || !ReleaseUi.motionEnabled(activity) || fraction == target) {
                apply(target);
                return;
            }
            animator = ValueAnimator.ofFloat(fraction, target);
            animator.setDuration(ReleaseUi.MOTION_TEXT_IN_MS);
            animator.setInterpolator(ReleaseUi.STANDARD_EASING);
            animator.addUpdateListener(value -> apply((float) value.getAnimatedValue()));
            animator.start();
        }

        private void apply(float progress) {
            fraction = progress;
            arrow.setRotation(180f * progress);
            setAlpha(progress);
            setVisibility(progress == 0 ? GONE : VISIBLE);
            requestLayout();
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, heightSpec);
            setMeasuredDimension(getMeasuredWidth(), Math.round(getMeasuredHeight() * fraction));
        }
    }

    private final class EventRow extends LinearLayout {
        private final TextView time = ui.text("", 11, ui.MUTED, ui.mono);
        private final TextView title = ui.text("", 14, ui.INK, ui.medium);
        private final TextView owner = ui.text("", 12, ui.MUTED, ui.regular);
        private final View dot = new View(activity);
        private final ImageView arrow = chevron();
        private final Disclosure fields = new Disclosure(arrow);
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private ReleaseLogEvent bound;
        private boolean above;
        private boolean below;
        private final LinearLayout line = ui.horizontal();

        EventRow() {
            super(activity);
            setOrientation(VERTICAL);
            setPadding(dp(12), 0, dp(12), 0);
            track.setColor(ui.MUTED);
            track.setAlpha(108);
            track.setStrokeWidth(getResources().getDisplayMetrics().density);
            line.setBaselineAligned(false);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setMinimumHeight(dp(51));
            time.setSingleLine();
            line.addView(time);
            var marker = new LinearLayout.LayoutParams(dp(7), dp(7));
            marker.setMargins(dp(9), 0, dp(12), 0);
            line.addView(dot, marker);
            title.setMaxLines(2);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            line.addView(title, ui.weight(1));
            owner.setSingleLine();
            owner.setMaxWidth(dp(76));
            owner.setEllipsize(android.text.TextUtils.TruncateAt.END);
            owner.setPadding(dp(6), 0, 0, 0);
            line.addView(owner);
            line.addView(arrow);
            addView(line, ui.matchWrap());
            var params = ui.matchWrap();
            params.leftMargin = dp(88);
            addView(fields, params);
        }

        @Override protected void dispatchDraw(Canvas canvas) {
            float center = line.getLeft() + (dot.getLeft() + dot.getRight()) / 2f;
            if (above) canvas.drawLine(center, 0, center, line.getTop() + dot.getTop(), track);
            if (below) canvas.drawLine(center, line.getTop() + dot.getBottom(), center, getHeight(), track);
            super.dispatchDraw(canvas);
        }

        void bind(ReleaseLogEvent event, boolean previous, boolean continues) {
            above = previous;
            below = continues;
            invalidate();
            if (bound == event) {
                disclose(opened == event, false);
                return;
            }
            bound = event;
            time.setText(event.time());
            title.setText(event.title());
            title.setTextColor(event.failed() ? ui.NEGATIVE : ui.INK);
            owner.setText(event.count() > 1 ? "× " + event.count() : label(event.app()));
            dot.setBackground(ui.pill(event.failed() ? ui.NEGATIVE : event.heartbeat() ? ui.MUTED
                    : event.success() ? ui.POSITIVE : ui.ACCENT));
            line.setOnClickListener(view -> {
                opened = opened == event ? null : event;
                for (int index = 0; index < list.getChildCount(); index++) {
                    var row = (EventRow) list.getChildAt(index);
                    row.disclose(row.bound == opened, true);
                }
            });
            line.setOnLongClickListener(view -> { copy(event); return true; });
            fields.removeAllViews();
            disclose(opened == event, false);
        }

        void disclose(boolean open, boolean animate) {
            fields.expand(open, animate);
            if (!open || fields.getChildCount() > 0) return;
            var event = bound;
            fields.setBackground(ui.round(ui.STONE_SUNK, dp(14), Color.TRANSPARENT, 0));
            fields.setPadding(dp(12), dp(8), dp(12), dp(4));
            var detail = ui.mono(event.raw());
            detail.setMaxLines(12);
            detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
            fields.addView(detail, ui.matchWrap());
        }
    }

    private void settings(LinearLayout content) {
        composeOptions=createOptionsPresenter();
        content.addView(composeOptions.getView(),ui.matchWrap());
    }
    private ConsoleLogOptions createOptionsPresenter(){
        return new ConsoleLogOptions(activity,()->{
            var values=List.of("100","500","1000","5000");
            choose("保留条数",values,values.indexOf(String.valueOf(ServiceEventLog.limit(activity))), index->{
                ServiceEventLog.setLimit(activity,Integer.parseInt(values.get(index)));
                if(composeOptions!=null)composeOptions.refresh();
            });
        });
    }

    record DiagnosticGroup(String title, String summary, int tone, boolean primary, boolean problem,
            List<DiagnosticLine> lines) { }
    private List<DiagnosticGroup> diagnosticGroups() {
        List<DiagnosticGroup> groups = new ArrayList<>();
        var receipt = activity.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        String image = receipt.getString("notification_image_status", "未尝试");
        String small = receipt.getString("notification_option_icon_status", "未尝试");
        String mode = NotificationIconCatalog.mode(activity).label;
        boolean color = NotificationIconCatalog.colorizeEnabled(activity);
        String heartbeat = "—";
        String disconnect = "—";
        String received = "—";
        String receivedAt = "—";
        for (var event : events) {
            if (event.heartbeat() && heartbeat.equals("—")) heartbeat = event.date() + " " + event.time();
            if (event.code().equals("PUSH_RECEIVED") && receivedAt.equals("—")) {
                received = event.app().isEmpty() ? "—" : label(event.app());
                receivedAt = event.date() + " " + event.time();
            }
            if (disconnect.equals("—") && event.code().startsWith("SESSION_") && event.failed())
                disconnect = event.title();
        }

        int connectionColor = !state.serviceEnabled ? ui.MUTED : state.messageBlocked ? ui.NEGATIVE
                : state.sessionOnline ? ui.POSITIVE
                : state.sessionWanted || "BACKOFF".equals(state.sessionPhase)
                || "WAITING_NETWORK".equals(state.sessionPhase) ? ui.WARNING : ui.MUTED;
        addGroup(groups, "长连接", state.connectionHeadline(), connectionColor, true, false,
                List.of(field("连接区域", state.region.code), field("长连接时长", state.connectionDuration()),
                        field("上次心跳", heartbeat), field("最近异常", disconnect)));
        addGroup(groups, "推送接收", "最近接收：" + received + " · 近 24 小时 " + state.recentNotifications + " 条",
                ui.MUTED, false, false, List.of(field("接收时间", receivedAt),
                        field("近 24 小时通知", Integer.toString(state.recentNotifications))));
        var publish = state.diagnostic;
        boolean publishProblem = !publish.exceptionClass().equals("none");
        var publication = new ArrayList<>(List.of(field("阶段", publish.stage()),
                field("委托查询", publish.delegateQuery() ? "是" : "否"),
                field("目标频道", publish.targetChannelExists() ? "存在" : "不存在"),
                field("更新时间", ReleaseUi.date(publish.updatedAt()))));
        if (publishProblem) publication.add(field("异常类", publish.exceptionClass(), true));
        addGroup(groups, "通知发布", publish.result().equals("none") ? "—" : publish.result(),
                publishProblem ? ui.NEGATIVE : ui.MUTED, false, publishProblem, publication);

        var clients = new ArrayList<DiagnosticLine>();
        for (var item : state.delegationDiagnostics) {
            clients.add(new DiagnosticLine(item.target(), "", true, true));
            clients.add(field("范围", item.scope()));
            clients.add(field("状态", NotificationDelegationResult.label(item.status())));
            clients.add(field("阶段", item.stage()));
            clients.add(field("错误", item.errorType()));
            if (item.exitCode() != null) clients.add(field("退出码", item.exitCode().toString()));
            if (item.nextRetryAt() > 0) clients.add(field("计划重试", ReleaseUi.date(item.nextRetryAt())));
        }
        if (clients.isEmpty()) clients.add(field("通知委托", state.delegationEnabled ? "已开启" : "已关闭"));
        boolean delegationProblem = state.delegationStatus.contains("FAIL");
        addGroup(groups, "通知委托", state.delegationSummary,
                delegationProblem ? ui.NEGATIVE : ui.MUTED, false, delegationProblem, clients);
        addGroup(groups, "通知图片", image, ui.MUTED, false, false, List.of(
                field("大图状态", image), field("小图状态", small),
                field("图标模式", mode), field("强调色", color ? "开启" : "关闭")));
        return List.copyOf(groups);
    }
    private void addGroup(List<DiagnosticGroup> values,String title,String summary,int tone,
            boolean primary,boolean problem,List<DiagnosticLine> lines) {
        if (seen.add(title) && problem) expanded.add(title);
        values.add(new DiagnosticGroup(title,summary,tone,primary,problem,List.copyOf(lines)));
    }
    private void showDiagnostics(LinearLayout content) {
        for (var g : diagnosticGroups()) diagnosticCard(content,g.title(),g.summary(),g.tone(),
                g.primary(),g.problem(),g.lines());
    }

    record DiagnosticLine(String label, String value, boolean group, boolean stack) {}

    private DiagnosticLine field(String label, String value) {
        return field(label, value, false);
    }

    private DiagnosticLine field(String label, String value, boolean stack) {
        return new DiagnosticLine(label, value, false, stack);
    }

    private final Set<String> seen = new LinkedHashSet<>();

    private void diagnosticCard(LinearLayout content, String title, String summary, int tone,
            boolean primary, boolean problem, List<DiagnosticLine> lines) {
        if (seen.add(title) && problem) expanded.add(title);
        DiagnosticCard card = diagnosticCards.get(title);
        if (card == null) {
            card = new DiagnosticCard(title, primary);
            diagnosticCards.put(title, card);
            content.addView(ui.gap(12));
            content.addView(card.card, ui.matchWrap());
        }
        card.bind(summary, tone, lines);
    }

    /** A stable live card: only changed values are rebound during diagnosis refresh. */
    private final class DiagnosticCard {
        final String title;
        final LinearLayout card = ui.card();
        final LinearLayout heading = ui.horizontal();
        final TextView summary;
        final LinearLayout details;
        final LinearLayout rows = ui.vertical();
        final Disclosure disclosure;
        final List<DiagnosticFieldView> fields = new ArrayList<>();
        List<DiagnosticLine> previous = List.of();

        DiagnosticCard(String title, boolean primary) {
            this.title = title;
            card.setPadding(dp(16), dp(primary ? 14 : 8), dp(16), dp(primary ? 12 : 8));
            heading.setBaselineAligned(false);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            heading.setMinimumHeight(dp(primary ? 0 : 54));
            var copy = ui.vertical();
            var label = ui.text(title, primary ? 13 : 16, primary ? ui.MUTED : ui.INK,
                    primary ? ui.medium : ui.bold);
            label.setAccessibilityHeading(true);
            copy.addView(label, ui.matchWrap());
            copy.addView(ui.gap(primary ? 5 : 4));
            summary = ui.text("", primary ? 21 : 13, ui.MUTED,
                    primary ? ui.bold : ui.regular);
            summary.setSingleLine(false);
            summary.setHorizontallyScrolling(false);
            copy.addView(summary, ui.matchWrap());
            heading.addView(copy, ui.weight(1));

            if (primary) {
                disclosure = null;
                details = ui.vertical();
            } else {
                var arrow = chevron();
                arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                heading.addView(arrow);
                disclosure = new Disclosure(arrow);
                details = disclosure;
                heading.setFocusable(true);
                heading.setOnClickListener(view -> {
                    boolean open = expanded.add(title);
                    if (!open) expanded.remove(title);
                    heading.setStateDescription(open ? "已展开" : "已折叠");
                    disclosure.expand(open, true);
                });
                boolean open = expanded.contains(title);
                heading.setStateDescription(open ? "已展开" : "已折叠");
                disclosure.expand(open, false);
            }
            card.addView(heading, ui.matchWrap());
            details.addView(ui.gap(8));
            details.addView(ui.divider());
            details.addView(ui.gap(3));
            details.addView(rows, ui.matchWrap());
            card.addView(details, ui.matchWrap());
        }

        void bind(String value, int tone, List<DiagnosticLine> lines) {
            if (!value.contentEquals(summary.getText())) {
                summary.setText(value);
                if (disclosure != null) heading.setContentDescription(title + "，" + value);
            }
            if (summary.getCurrentTextColor() != tone) summary.setTextColor(tone);
            boolean sameShape = lines.size() == previous.size();
            if (sameShape) for (int i = 0; i < lines.size(); i++) {
                var before = previous.get(i);
                var after = lines.get(i);
                if (!before.label().equals(after.label()) || before.group() != after.group()
                        || before.stack() != after.stack()) {
                    sameShape = false;
                    break;
                }
            }
            if (!sameShape) {
                rows.removeAllViews();
                fields.clear();
                boolean first = true;
                for (var line : lines) {
                    if (line.group()) {
                        if (!first) {
                            rows.addView(ui.gap(8));
                            rows.addView(ui.divider());
                            rows.addView(ui.gap(10));
                        }
                        var name = ui.text(line.label(), 13, ui.INK, ui.medium);
                        name.setSingleLine(false);
                        name.setHorizontallyScrolling(false);
                        name.setAccessibilityHeading(true);
                        name.setPadding(0, dp(5), 0, dp(4));
                        rows.addView(name, ui.matchWrap());
                        fields.add(null);
                    } else {
                        var field = new DiagnosticFieldView(line);
                        rows.addView(field, ui.matchWrap());
                        fields.add(field);
                    }
                    first = false;
                }
            } else for (int i = 0; i < lines.size(); i++) {
                DiagnosticFieldView field = fields.get(i);
                if (field != null) field.bind(lines.get(i).value());
            }
            previous = List.copyOf(lines);
        }
    }

    /** Short values align in two columns; long/error text takes the full width
     * instead of being squeezed into an ellipsized narrow column. */
    private final class DiagnosticFieldView extends LinearLayout {
        final TextView key;
        final TextView value;
        final boolean forceStack;
        private Boolean stacked;

        DiagnosticFieldView(DiagnosticLine line) {
            super(activity);
            forceStack = line.stack();
            setBaselineAligned(false);
            setPadding(0, dp(7), 0, dp(7));
            key = ui.text(line.label(), 12, ui.MUTED, ui.medium);
            value = ui.text(line.value(), 13, ui.INK, ui.regular);
            key.setSingleLine(false);
            value.setSingleLine(false);
            value.setHorizontallyScrolling(false);
            value.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
            value.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
            addView(key);
            addView(value);
        }

        void bind(String text) {
            if (!text.contentEquals(value.getText())) value.setText(text);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = View.MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
            float labelWidth = key.getPaint().measureText(key.getText().toString());
            String content = value.getText().toString();
            float valueWidth = value.getPaint().measureText(content);
            boolean column = forceStack || content.contains("\n")
                    || labelWidth > width * .38f || valueWidth > width * .62f - dp(12);
            if (stacked == null || stacked != column) {
                stacked = column;
                setOrientation(column ? VERTICAL : HORIZONTAL);
                setGravity(Gravity.TOP);
                key.setGravity(Gravity.START | Gravity.TOP);
                value.setGravity((column ? Gravity.START : Gravity.END) | Gravity.TOP);
                key.setLayoutParams(column ? ui.matchWrap() : ui.weight(1));
                var params = column ? ui.matchWrap() : ui.weight(1.65f);
                if (column) params.topMargin = dp(3);
                else params.setMarginStart(dp(12));
                value.setLayoutParams(params);
            }
            super.onMeasure(widthSpec, heightSpec);
        }
    }
}
