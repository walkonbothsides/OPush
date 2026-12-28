package com.coloros.mcs;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Native Release console. All values are projections of durable Framework state.
 * Optional controls report whether their configuration is active.
 */
public final class ReleaseActivity extends Activity {
    private static final String SELECTED_TAB = "release_console_tab";
    private static final String SELECTED_FILTER = "release_console_filter";
    private static final String SELECTED_PROVIDER = "release_console_provider";
    private static final int TAB_STATUS = 0;
    private static final int TAB_APPS = 1;
    private static final int TAB_LOGS = 2;
    private static final int TAB_SETTINGS = 3;
    private static final int REQUEST_EXPORT_PACKAGE = 507;

    private ReleaseUi ui;
    private int selectedTab = TAB_STATUS;
    private int navigationTab = -1;
    private ScrollView outgoingPage;
    private boolean settingsTouchActive;
    private boolean refreshDeferredByTouch;
    private LinearLayout header;
    private LinearLayout outgoingHeader;
    private android.view.ViewGroupOverlay outgoingOverlay;
    private ReleaseDashboardState lastDashboard;
    private String selectedClientScope;
    private int appListScroll;
    private boolean returnToStatusRegion;
    private int statusRegionScroll;
    private ReleaseLogs logs;
    private static final int REQUEST_EXPORT_TEXT = 508;
    private ReleaseDashboardState.ClientFilter selectedFilter = ReleaseDashboardState.ClientFilter.ALL;
    private SupportedPushApps.Provider selectedProvider;
    private LinearLayout root;
    private FrameLayout body;
    private LinearLayout content;
    private LinearLayout navigation;
    private LinearLayout navigationContainer;
    private LinearLayout connectionLine;
    private View settingsBack;
    private LinearLayout appsFilterHost;
    private List<ReleaseDashboardState.Client> displayedClients;
    private EditText appSearch;
    private String appQuery = "";
    private LinearLayout appsListHost;
    private boolean appsListAnimating;
    private final Map<TextView, ReleaseDashboardState.ClientFilter> filterChips = new HashMap<>();
    private final Map<TextView, SupportedPushApps.Provider> providerChips = new HashMap<>();
    private ScrollView scroll;
    private TextView headerStatus;
    private TextView headerDot;
    private TextView navigationStatusGlyph;
    private TextView pageTitle;
    private TextView statusHeadline;
    private org.tiqian.android.view.CjkTextView statusDescription;
    private boolean suppressingDelegationToggle;
    private boolean appearanceRecreatePending;
    private int headerLineGeneration;
    private static final android.view.animation.Interpolator SETTINGS_EASING =
            new android.view.animation.PathInterpolator(.28f, .08f, .26f, 1f);
    private final java.util.WeakHashMap<TextView, Integer> headerLineGenerations =
            new java.util.WeakHashMap<>();
    private final java.util.WeakHashMap<TextView, CharSequence> headerLineTargets =
            new java.util.WeakHashMap<>();
    private final java.util.WeakHashMap<View, Integer> chromeVisibilityGenerations =
            new java.util.WeakHashMap<>();
    private final java.util.WeakHashMap<View, Boolean> chromeVisibilityTargets =
            new java.util.WeakHashMap<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable recreateAfterAppearance = () -> {
        appearanceRecreatePending = false;
        recreateWithFade();
    };
    private final Runnable refreshAfterControlAnimation = this::render;
    private final ExecutorService zygiskWorker = Executors.newSingleThreadExecutor();
    private ZygiskTargetManager.RootRunner moduleRoot = ZygiskTargetManager::runRoot;
    private final ReleaseZygisk zygisk = new ReleaseZygisk(zygiskWorker, script -> moduleRoot.run(script));
    private final ExecutorService iconPreviewWorker = Executors.newSingleThreadExecutor();
    private ReleaseIconPreview iconPreview;
    private ReleaseWallpaperController wallpaper;
    private ReleaseSettings settings;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            render();
            handler.postDelayed(this, 1500);
        }
    };

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(ReleaseAppearance.apply(base));
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new ReleaseUi(this);
        iconPreview = new ReleaseIconPreview(this, ui, iconPreviewWorker);
        settings = new ReleaseSettings(this, ui, new SettingsHost(), iconPreview, zygiskWorker,
                script -> moduleRoot.run(script));
        logs = new ReleaseLogs(this, ui);
        configureBars();
        selectedTab = getPreferences(MODE_PRIVATE).getInt(SELECTED_TAB, TAB_STATUS);
        try {
            String storedFilter = getPreferences(MODE_PRIVATE).getString(SELECTED_FILTER, "ALL");
            selectedFilter = ReleaseDashboardState.ClientFilter.valueOf(
                    "ACTIVE".equals(storedFilter) ? "REGISTERED" : storedFilter);
        } catch (IllegalArgumentException ignored) {
            selectedFilter = ReleaseDashboardState.ClientFilter.ALL;
        }
        try {
            selectedProvider = SupportedPushApps.Provider.valueOf(
                    getPreferences(MODE_PRIVATE).getString(SELECTED_PROVIDER, ""));
        } catch (IllegalArgumentException ignored) {
            selectedProvider = null;
        }
        if (state != null) {
            selectedClientScope = state.getString("client_scope");
            appQuery = state.getString("app_query", "");
            appListScroll = state.getInt("app_list_scroll");
            if (selectedTab == TAB_LOGS)
                logs.page = ReleaseLogs.Page.valueOf(state.getString("logs_page", "HOME"));
            if (selectedTab == TAB_SETTINGS) {
                String savedPage = state.getString("settings_page", ReleaseSettings.Page.HOME.name());
                // Older two-page forwarding builds may have been stopped on their channel detail.
                settings.page = ReleaseSettings.Page.valueOf(
                        "FORWARDING_CHANNEL".equals(savedPage) ? ReleaseSettings.Page.FORWARDING.name()
                                : "UPDATES".equals(savedPage) ? ReleaseSettings.Page.HOME.name() : savedPage);
                if (settings.page == ReleaseSettings.Page.HOME)
                    settings.restoreUpdateUi(state.getInt("update_ui", 0));
                returnToStatusRegion = settings.page == ReleaseSettings.Page.ADVANCED
                        && state.getBoolean("return_to_status_region", false);
                if (returnToStatusRegion) statusRegionScroll = state.getInt("status_region_scroll");
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, () -> {
                        if (!closeLogPage() && !closeSettingsPage() && !closeClientDetails()) finish();
                    });
        }
        buildShell();
        wallpaper.load();
        if (state != null && settings.page == ReleaseSettings.Page.APPEARANCE) {
            String photo = state.getString("wallpaper_preview");
            if (photo != null) wallpaper.restorePending(Uri.parse(photo));
        }
        ReleaseServiceController.start(this);
        requestNotificationPermission();
        render();
    }

    private void configureBars() {
        Window window = getWindow();
        window.setStatusBarColor(ui.GROUND_SOFT);
        window.setNavigationBarColor(ui.GROUND_SOFT);
        boolean dark = (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        if (Build.VERSION.SDK_INT >= 35) {
            int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            window.getDecorView().getWindowInsetsController().setSystemBarsAppearance(
                    dark ? 0 : lightBars, lightBars);
        } else {
            window.getDecorView().setSystemUiVisibility(dark ? 0 :
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }

    private void recreateWithFade() {
        if (!ReleaseUi.motionEnabled(this)) {
            recreate();
            return;
        }
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN,
                    android.R.anim.fade_in, android.R.anim.fade_out);
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE,
                    android.R.anim.fade_in, android.R.anim.fade_out);
        } else {
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        }
        recreate();
    }

    private long appearanceRecreateDelay() {
        float scale = 1f;
        try {
            scale = Settings.Global.getFloat(getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
        } catch (RuntimeException ignored) { }
        return Math.max(1L, Math.round(
                (ReleaseUi.SEGMENT_DURATION_MS + 24L) * Math.max(1f, scale)));
    }

    private void createHeader() {
        header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(ui.dp(22), ui.dp(18), ui.dp(16), ui.dp(10));
        var back = new ImageView(this);
        var backIcon = getDrawable(R.drawable.ic_arrow_back).mutate();
        backIcon.setTint(ui.INK);
        back.setImageDrawable(backIcon);
        back.setScaleType(ImageView.ScaleType.CENTER);
        back.setContentDescription("返回");
        back.setOnClickListener(view -> {
            if (!closeClientDetails() && !closeLogPage()) closeSettingsPage();
        });
        back.setVisibility(View.GONE);
        header.addView(back, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        settingsBack = back;
        var brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.VERTICAL);
        pageTitle = ui.text("OPush 控制台", 30, ui.INK, ui.bold);
        pageTitle.setLetterSpacing(-.035f);
        brand.addView(pageTitle);
        connectionLine = new LinearLayout(this);
        connectionLine.setOrientation(LinearLayout.HORIZONTAL);
        connectionLine.setGravity(Gravity.CENTER_VERTICAL);
        headerDot = ui.text("●", 8, ui.FAINT, ui.regular);
        connectionLine.addView(headerDot);
        connectionLine.addView(ui.gap(12));
        headerStatus = ui.label("");
        connectionLine.addView(headerStatus);
        var connectionParams = ui.matchWrap();
        connectionParams.topMargin = ui.dp(7);
        brand.addView(connectionLine, connectionParams);
        var brandParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        brandParams.setMarginStart(ui.dp(10));
        header.addView(brand, brandParams);
        if (selectedTab == TAB_LOGS) logs.header(header, brand);
        root.addView(header, 0, ui.matchWrap());
    }

    private void buildShell() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        var windowFrame = new FrameLayout(this);
        windowFrame.setBackgroundColor(ui.GROUND_SOFT);
        windowFrame.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        createHeader();
        createPage();
        body = new FrameLayout(this);
        body.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        var navWrap = new LinearLayout(this);
        navigationContainer = navWrap;
        navWrap.setOrientation(LinearLayout.HORIZONTAL);
        navWrap.setPadding(ui.dp(24), ui.dp(6), ui.dp(24), ui.dp(6));
        navWrap.setGravity(Gravity.CENTER);
        navWrap.setBackgroundColor(Color.TRANSPARENT);
        navWrap.setElevation(ui.dp(12));
        navigation = ui.horizontal();
        navigation.setOrientation(LinearLayout.HORIZONTAL);
        navigation.setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6));
        navigation.setGravity(Gravity.CENTER_VERTICAL);
        navigation.setBackground(ui.round(getColor(R.color.opush_navigation), ui.dp(30),
                getColor(R.color.opush_navigation_edge), ui.dp(1)));
        navigation.setElevation(ui.dp(5));
        navWrap.addView(navigation, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(60)));
        var navParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        body.addView(navWrap, navParams);
        setContentView(windowFrame);
        applyInsets(windowFrame);
        wallpaper = new ReleaseWallpaperController(this, ui, windowFrame,
                () -> settings.page == ReleaseSettings.Page.APPEARANCE,
                this::render);
    }

    private void createPage() {
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(88));
        content.setClipChildren(false);
        content.setClipToPadding(false);
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void applyInsets(FrameLayout windowFrame) {
        windowFrame.setOnApplyWindowInsetsListener((view, insets) -> {
            int top, bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                var bars = insets.getInsets(WindowInsets.Type.systemBars());
                top = bars.top;
                bottom = bars.bottom;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
            }
            view.setPadding(0, top, 0, bottom);
            return insets;
        });
        windowFrame.requestApplyInsets();
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        int action = event.getActionMasked();
        if (action == android.view.MotionEvent.ACTION_DOWN)
            settingsTouchActive = selectedTab == TAB_SETTINGS || selectedTab == TAB_STATUS;
        boolean handled = false;
        try {
            handled = super.dispatchTouchEvent(event);
            return handled;
        } finally {
            if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL
                    || action == android.view.MotionEvent.ACTION_DOWN && !handled)
                finishSettingsTouch();
        }
    }

    private void finishSettingsTouch() {
        settingsTouchActive = false;
        if (!refreshDeferredByTouch) return;
        refreshDeferredByTouch = false;
        // The View posts its click on ACTION_UP. Refresh after that click, never
        // detach the touched row while it still owns the pointer or its click.
        handler.removeCallbacks(refreshAfterControlAnimation);
        handler.post(refreshAfterControlAnimation);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) finishSettingsTouch();
    }

    private void render() {
        render(false);
    }

    private void render(boolean navigating) {
        if (ui == null || content == null) return;
        if (!navigating && settingsTouchActive) {
            refreshDeferredByTouch = true;
            return;
        }
        if (outgoingPage != null) {
            handler.removeCallbacks(refreshAfterControlAnimation);
            handler.postDelayed(refreshAfterControlAnimation, ReleaseUi.MOTION_PAGE_MS);
            return;
        }
        if (!navigating || lastDashboard == null) {
            try {
                lastDashboard = ReleaseDashboardState.read(this);
            } catch (RuntimeException failure) {
                lastDashboard = null;
            }
        }
        ReleaseDashboardState dashboard = lastDashboard;
        renderNavigation();
        updateHeader(dashboard);
        if (appsListAnimating && selectedTab == TAB_APPS) {
            handler.removeCallbacks(refreshAfterControlAnimation);
            handler.postDelayed(refreshAfterControlAnimation, 32);
            return;
        }
        if (!navigating && hasAnimatingSwitch(content)) {
            handler.removeCallbacks(refreshAfterControlAnimation);
            handler.postDelayed(refreshAfterControlAnimation, 32);
            return;
        }
        if (!navigating && selectedTab == TAB_LOGS && dashboard != null && logs.attached()) {
            logs.refresh(dashboard);
            return;
        }
        if (!navigating && selectedTab == TAB_SETTINGS && dashboard != null
                && (settings.refreshHome(dashboard, content)
                || settings.refreshRegion(dashboard, content)
                || settings.refreshIcons(dashboard, content)
                || settings.refreshForwarding(content))) return;
        int position = scroll.getScrollY();
        if (!navigating && selectedTab == TAB_APPS && selectedClientScope == null
                && dashboard != null && appSearch != null && appSearch.getParent() == content.getChildAt(0)) {
            if (dashboard.clients.equals(displayedClients)) return;
            content.removeViews(1, content.getChildCount() - 1);
        } else {
            content.removeAllViews();
        }
        if (dashboard == null) {
            content.addView(ui.cardWithMessage("状态读取失败",
                    "持久状态当前不可读。已保留现有登记和连接数据，请刷新或查看运行日志。"));
        } else {
            switch (selectedTab) {
                case TAB_STATUS -> renderStatus(dashboard);
                case TAB_APPS -> renderApps(dashboard);
                case TAB_LOGS -> logs.render(content, dashboard);
                case TAB_SETTINGS -> settings.render(dashboard, content);
                default -> { }
            }
        }
        if (position > 0) restoreScroll(position);
    }

    private void restoreScroll(int position) {
        ScrollView page = scroll;
        androidx.core.view.OneShotPreDrawListener.add(page, () -> page.scrollTo(0, position));
    }

    private boolean hasAnimatingSwitch(View view) {
        if (!view.hasTransientState()) return false;
        if (view instanceof com.google.android.material.materialswitch.MaterialSwitch) return true;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++)
            if (hasAnimatingSwitch(group.getChildAt(i))) return true;
        return false;
    }

    private void updateHeader(ReleaseDashboardState state) {
        int statusColor = state == null ? ui.NEGATIVE
                : !state.deviceEnrolled ? ui.FAINT
                : state.sessionOnline ? ui.POSITIVE
                : state.serviceEnabled ? ui.WARNING : ui.FAINT;
        headerDot.setTextColor(statusColor);
        if (navigationStatusGlyph != null) navigationStatusGlyph.setTextColor(statusColor);
        if (selectedTab == TAB_STATUS) {
            var title = new SpannableString("OPush 控制台");
            title.setSpan(new ForegroundColorSpan(statusColor), 0, 1,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            pageTitle.setText(title);
        }
        String headline = selectedTab == TAB_STATUS ? getPackageName() + " · " + BuildConfig.VERSION_NAME
                : state == null ? "状态读取失败" : state.connectionHeadline();
        if (headerStatus.length() == 0) headerStatus.setText(headline);
        else setHeaderLine(headerStatus, headline);
    }

    private void renderNavigation() {
        String[] glyphs = {"◉", "▦", "≡", "⚙"};
        String[] labels = {"状态", "应用", "日志", "设置"};
        String[] titles = {"OPush 控制台", "应用", "日志", "设置"};
        boolean settingsTab = selectedTab == TAB_SETTINGS;
        boolean logDetail = selectedTab == TAB_LOGS && logs.page != ReleaseLogs.Page.HOME;
        boolean clientDetail = selectedTab == TAB_APPS && selectedClientScope != null;
        boolean subpage = clientDetail || logDetail || settingsTab && settings.page != ReleaseSettings.Page.HOME;
        settingsBack.setVisibility(subpage ? View.VISIBLE : View.GONE);
        connectionLine.setVisibility(subpage ? View.GONE : View.VISIBLE);
        animateChromeVisibility(navigationContainer, !subpage, 14);
        if (settingsTab || selectedTab == TAB_APPS)
            content.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(subpage ? 20 : 88));
        String title = clientDetail ? "应用详情"
                : logDetail ? (logs.page == ReleaseLogs.Page.RAW ? "原始日志" : "日志记录设置")
                : settingsTab ? settings.page.title : titles[selectedTab];
        if (!title.contentEquals(pageTitle.getText())) {
            pageTitle.setText(title);
        }
        if (navigationTab == selectedTab) return;
        if (navigationTab != -1) {
            android.transition.TransitionManager.beginDelayedTransition(navigation,
                    new android.transition.ChangeBounds()
                            .setDuration(ReleaseUi.MOTION_NAVIGATION_MS)
                            .setInterpolator(ReleaseUi.STANDARD_EASING));
        }
        navigationTab = selectedTab;
        navigation.removeAllViews();
        for (int i = 0; i < labels.length; i++) {
            final int tab = i;
            var item = ui.horizontal();
            item.setTransitionName(i == selectedTab ? "navigation-selection" : "navigation-item-" + i);
            item.setGravity(Gravity.CENTER);
            item.setPadding(ui.dp(10), 0, ui.dp(10), 0);
            item.setMinimumWidth(0);
            item.setBackground(ui.round(i == selectedTab ? ui.INK : Color.TRANSPARENT,
                    ui.dp(23), Color.TRANSPARENT, 0));
            var icon = ui.text(glyphs[i], 17, i == selectedTab ? ui.SURFACE : ui.MUTED,
                    i == selectedTab ? ui.medium : ui.regular);
            if (i == TAB_STATUS) navigationStatusGlyph = icon;
            icon.setGravity(Gravity.CENTER);
            item.addView(icon);
            if (i == selectedTab) {
                item.addView(ui.gap(6));
                var label = ui.text(labels[i], 12, ui.SURFACE, ui.medium);
                label.setGravity(Gravity.CENTER);
                item.addView(label);
            }
            item.setContentDescription(labels[i] + (i == selectedTab ? "，当前页" : ""));
            item.setOnClickListener(view -> {
                if (tab != selectedTab) view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                switchTab(tab);
            });
            navigation.addView(item, new LinearLayout.LayoutParams(0, ui.dp(48), i == selectedTab ? 1.5f : 1f));
        }
    }

    private void animateChromeVisibility(View view, boolean visible, float offsetDp) {
        if (view == null) return;
        Boolean requested = chromeVisibilityTargets.get(view);
        if (requested != null && requested == visible) return;
        boolean shown = view.getVisibility() == View.VISIBLE;
        if (requested == null && shown == visible && (!visible
                || view.getAlpha() == 1f && view.getTranslationY() == 0f)) return;
        chromeVisibilityTargets.put(view, visible);
        int generation = chromeVisibilityGenerations.getOrDefault(view, 0) + 1;
        chromeVisibilityGenerations.put(view, generation);
        view.animate().cancel();
        if (!ReleaseUi.motionEnabled(this)) {
            view.setVisibility(visible ? View.VISIBLE : View.GONE);
            view.setAlpha(1f);
            view.setTranslationY(0f);
            return;
        }
        float offset = ui.dp(offsetDp);
        if (visible) {
            boolean hidden = view.getVisibility() != View.VISIBLE;
            view.setVisibility(View.VISIBLE);
            if (hidden) {
                view.setAlpha(0f);
                view.setTranslationY(offset);
            }
            view.animate().alpha(1f).translationY(0f)
                    .setDuration(ReleaseUi.MOTION_CONTENT_MS)
                    .setInterpolator(ReleaseUi.STANDARD_EASING).start();
        } else {
            view.animate().alpha(0f).translationY(offset)
                    .setDuration(ReleaseUi.MOTION_PAGE_OUT_MS)
                    .setInterpolator(ReleaseUi.STANDARD_EASING)
                    .withEndAction(() -> {
                        Integer current = chromeVisibilityGenerations.get(view);
                        if (current == null || current.intValue() != generation) return;
                        view.setVisibility(View.GONE);
                        view.setAlpha(1f);
                        view.setTranslationY(0f);
                    }).start();
        }
    }

    private void switchTab(int tab) {
        if (selectedTab == tab) return;
        returnToStatusRegion = false;
        statusRegionScroll = 0;
        settings.leaveForwardingPage();
        settings.leaveUpdatePage();
        if (selectedTab == TAB_LOGS) {
            logs.detach();
            logs.page = ReleaseLogs.Page.HOME;
        }
        int direction = tab < selectedTab ? -1 : 1;
        if (selectedTab == TAB_APPS) {
            dismissAppSearch();
            appQuery = "";
        }
        if (appsListHost != null) android.transition.TransitionManager.endTransitions(appsListHost);
        appsListAnimating = false;
        appsFilterHost = null;
        appsListHost = null;
        filterChips.clear();
        providerChips.clear();
        selectedClientScope = null;
        settings.discardRegionPicker();
        settings.page = ReleaseSettings.Page.HOME;
        selectedTab = tab;
        getPreferences(MODE_PRIVATE).edit().putInt(SELECTED_TAB, tab).apply();
        replacePage(direction, 0, true);
    }

    private void finishPageMotion() {
        ScrollView previous = outgoingPage;
        if (previous == null) return;
        LinearLayout previousHeader = outgoingHeader;
        android.view.ViewGroupOverlay overlay = outgoingOverlay;
        // Clear ownership first: cancelling an older animator cannot finish a
        // later transition or leave its incoming scroll at a translated position.
        outgoingPage = null;
        outgoingHeader = null;
        outgoingOverlay = null;
        if (previousHeader != null) {
            previousHeader.animate().cancel();
            root.getOverlay().remove(previousHeader);
            header.animate().cancel();
            header.setTranslationX(0f);
            header.setAlpha(1f);
        }
        previous.animate().cancel();
        if (overlay == null) body.removeView(previous);
        else overlay.remove(previous);
        scroll.animate().cancel();
        scroll.setTranslationX(0f);
        scroll.setAlpha(1f);
    }

    private void setHeaderLine(TextView view, CharSequence value) {
        if (view == null) return;
        CharSequence pending = headerLineTargets.get(view);
        if (value.toString().contentEquals(pending != null ? pending : view.getText())) return;
        headerLineTargets.put(view, value);
        if (!ReleaseUi.motionEnabled(this)) {
            view.animate().cancel();
            view.setAlpha(1f);
            view.setTranslationX(0f);
            view.setText(value);
            return;
        }
        int generation = ++headerLineGeneration;
        headerLineGenerations.put(view, generation);
        view.animate().cancel();
        if (view.getAlpha() <= .01f) {
            view.setText(value);
            view.animate().alpha(1f).translationX(0f)
                    .setDuration(ReleaseUi.MOTION_TEXT_IN_MS)
                    .setInterpolator(ReleaseUi.STANDARD_EASING).start();
            return;
        }
        view.animate().alpha(0f)
                .setDuration(ReleaseUi.MOTION_TEXT_OUT_MS)
                .setInterpolator(ReleaseUi.STANDARD_EASING).withEndAction(() -> {
            Integer current = headerLineGenerations.get(view);
            if (current == null || current.intValue() != generation) return;
            view.setText(value);
            view.animate().alpha(1f).setDuration(ReleaseUi.MOTION_TEXT_IN_MS)
                    .translationX(0f)
                    .setInterpolator(ReleaseUi.STANDARD_EASING).start();
        }).start();
    }

    private void replacePage(int direction, int finalScroll, boolean tabChange) {
        float start = outgoingHeader != null && outgoingOverlay != null && !tabChange
                && direction * scroll.getTranslationX() < 0 ? scroll.getTranslationX() : 0f;
        finishPageMotion();
        handler.removeCallbacks(refreshAfterControlAnimation);
        ScrollView outgoing = scroll;
        outgoing.animate().cancel();
        boolean animate = ReleaseUi.motionEnabled(this);
        boolean subpage = selectedTab == TAB_SETTINGS && settings.page != ReleaseSettings.Page.HOME
                || selectedTab == TAB_APPS && selectedClientScope != null
                || selectedTab == TAB_LOGS && logs.page != ReleaseLogs.Page.HOME;
        boolean slideSettings = subpage || settingsBack.getVisibility() == View.VISIBLE;
        if (slideSettings || tabChange) {
            LinearLayout previous = header;
            CharSequence status = headerStatus.getText();
            if (animate) {
                outgoingHeader = previous;
                root.getOverlay().add(previous);
            } else {
                root.removeView(previous);
            }
            createHeader();
            if (!tabChange) headerStatus.setText(status);
        }
        createPage();
        body.addView(scroll, body.indexOfChild(outgoing) + 1, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        render(true);
        if (finalScroll > 0) restoreScroll(finalScroll);
        if (!animate) {
            body.removeView(outgoing);
            return;
        }
        outgoingPage = outgoing;
        outgoing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        if (!tabChange || slideSettings) {
            outgoingOverlay = slideSettings ? root.getOverlay() : body.getOverlay();
            outgoingOverlay.add(outgoing);
        }
        ScrollView incoming = scroll;
        Runnable finish = () -> {
            if (scroll == incoming && outgoingPage == outgoing) finishPageMotion();
        };
        if (slideSettings) {
            int distance = direction * root.getWidth();
            outgoing.setAlpha(1f);
            slideSettingsView(outgoingHeader, start, -distance);
            slideSettingsView(outgoing, start, -distance);
            slideSettingsView(header, distance + start, 0);
            slideSettingsView(scroll, distance + start, 0).withEndAction(finish);
            return;
        }
        int offset = direction * ui.dp(ReleaseUi.MOTION_PAGE_OFFSET_DP);
        if (tabChange) fadePage(outgoingHeader, header, offset);
        fadePage(outgoing, scroll, offset).withEndAction(finish);
    }

    private android.view.ViewPropertyAnimator fadePage(View previous, View next, int offset) {
        previous.animate().translationX(-offset).alpha(0f)
                .setDuration(ReleaseUi.MOTION_PAGE_OUT_MS)
                .setInterpolator(ReleaseUi.STANDARD_EASING);
        next.setTranslationX(offset);
        next.setAlpha(0f);
        return next.animate().translationX(0f).alpha(1f)
                .setDuration(ReleaseUi.MOTION_PAGE_MS)
                .setInterpolator(ReleaseUi.STANDARD_EASING);
    }

    private android.view.ViewPropertyAnimator slideSettingsView(View view, float from, float to) {
        view.setTranslationX(from);
        return view.animate().translationX(to)
                .setDuration(ReleaseUi.MOTION_PAGE_MS)
                .setInterpolator(SETTINGS_EASING);
    }

    private void renderStatus(ReleaseDashboardState state) {
        var overview = ui.card();
        ui.applyCardTier(overview, 3);
        var copy = ui.vertical();
        String headlineText = state.connectionHeadline();
        if (statusHeadline == null) {
            statusHeadline = ui.text(headlineText, 42, ui.INK, ui.bold);
            statusHeadline.setLetterSpacing(-.045f);
        } else {
            setHeaderLine(statusHeadline, headlineText);
        }
        statusHeadline.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,
                headlineText.length() > 4 ? 34 : 42);
        if (statusHeadline.getParent() instanceof ViewGroup oldParent)
            oldParent.removeView(statusHeadline);
        copy.addView(statusHeadline);
        String descriptionText = state.sessionDescription();
        if (statusDescription == null) {
            statusDescription = ui.body(descriptionText, 13, 0);
        } else {
            TiqianTextKt.updateBody(statusDescription, descriptionText);
        }
        if (statusDescription.getParent() instanceof ViewGroup oldParent)
            oldParent.removeView(statusDescription);
        if (!descriptionText.isEmpty()) {
            copy.addView(ui.gap(7));
            copy.addView(statusDescription);
        }
        overview.addView(copy, ui.matchWrap());
        if (!state.deviceEnrolled || state.messageBlocked) {
            overview.addView(ui.gap(12));
            overview.addView(ui.badge(!state.deviceEnrolled ? "未注册" : "需重置",
                    ui.WARNING_SOFT, ui.WARNING));
        }
        overview.addView(ui.gap(20));
        if (state.messageBlocked) {
            var resetQueue = ui.button("重置消息队列", false);
            resetQueue.setEnabled(state.serviceEnabled);
            resetQueue.setOnClickListener(view -> requestMessageQueueReset());
            overview.addView(resetQueue, ui.matchWrap());
            overview.addView(ui.gap(8));
        }
        var restart = ui.button("重启服务", false);
        restart.setEnabled(state.serviceEnabled);
        restart.setOnClickListener(view -> {
            ReleaseServiceController.restart(this);
            toast("正在重启推送服务");
            render();
        });
        overview.addView(restart, ui.matchWrap());
        content.addView(overview, ui.matchWrap());
        content.addView(ui.gap(12));

        var metrics = ui.horizontal();
        var registered = ui.metric("已注册/已接入",
                state.registeredAppCount() + "/" + state.integratedAppCount(), "应用数");
        registered.setClickable(true);
        registered.setFocusable(true);
        registered.setContentDescription("已注册/已接入 "
                + state.registeredAppCount() + "/" + state.integratedAppCount() + "，查看应用");
        registered.setOnClickListener(view -> {
            selectedProvider = null;
            selectedFilter = ReleaseDashboardState.ClientFilter.REGISTERED;
            getPreferences(MODE_PRIVATE).edit()
                    .putString(SELECTED_FILTER, selectedFilter.name())
                    .remove(SELECTED_PROVIDER)
                    .apply();
            switchTab(TAB_APPS);
        });
        metrics.addView(registered,
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        metrics.addView(ui.gap(7));
        metrics.addView(ui.metric("近 24 小时通知", Integer.toString(state.recentNotifications), ""),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        content.addView(metrics, ui.matchWrap());
        content.addView(ui.gap(12));

        var regionRow = ui.horizontal();
        var region = ui.metric("连接区域", state.region.flag + " " + state.region.code, "");
        region.setFocusable(true);
        region.setContentDescription("连接区域 " + state.region.code + "，打开高级设置");
        region.setForeground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(ui.RULE), null,
                ui.round(android.graphics.Color.WHITE, ui.dp(20), 0, 0)));
        region.setOnClickListener(view -> {
            if (selectedTab != TAB_STATUS) return;
            view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
            openStatusRegionSettings();
        });
        regionRow.addView(region, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        regionRow.addView(ui.gap(7));
        regionRow.addView(ui.durationMetric(state.connectionDuration()),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        content.addView(regionRow, ui.matchWrap());
        content.addView(ui.gap(16));

        if (!state.deviceEnrolled || !"SETUP_COMPLETE".equals(state.setupStatus)) {
            var setup = ui.card();
            setup.addView(ui.rowHeader("完成设备登记与连接", ui.body(setupDescription(state), 13, 0),
                    ui.badge("需要操作", ui.WARNING_SOFT, ui.WARNING)));
            setup.addView(ui.gap(14));
            var configure = ui.button("完成设备登记并启用", true);
            configure.setEnabled(!"ENROLLING_CN".equals(state.setupStatus)
                    && !"VALIDATING".equals(state.setupStatus));
            configure.setOnClickListener(view -> {
                ServiceEventLog.record(this, "UI_SETUP_REQUESTED");
                ReleaseSetup.configure(this);
                toast("已开始配置，请保持应用打开");
                render();
            });
            setup.addView(configure, ui.matchWrap());
            content.addView(setup, ui.matchWrap());
            content.addView(ui.gap(14));
        }
    }

    private String setupDescription(ReleaseDashboardState state) {
        return switch (state.setupStatus) {
            case "VALIDATING", "CHECKING_PROTOCOL" -> "正在检查本机配置和协议输入。";
            case "ENROLLING_CN" -> "正在完成设备登记，请保持界面打开。";
            case "SETUP_FAILED", "OPEN_APP_REQUIRED" -> setupFailureDescription(state.setupFailure);
            case "SETUP_COMPLETE" -> "配置已完成，正在恢复连接。";
            default -> "首次使用需要完成设备登记";
        };
    }

    static String setupFailureDescription(SetupFailure failure) {
        String stage = switch (failure.stage()) {
            case "HTTPDNS" -> "HTTPDNS";
            case "ENROLLING_CN" -> "设备登记";
            case "DEVICE_POST" -> "设备登记请求";
            case "DEVICE_RESPONSE" -> "设备登记响应";
            case "VALIDATING" -> "本机配置检查";
            case "NATIVE" -> "运行组件初始化";
            case "CHECKING_PROTOCOL" -> "协议检查";
            case "START_SERVICE", "SETUP_COMPLETE" -> "启动服务";
            default -> failure.stage();
        };
        String description = switch (failure.reason()) {
            case "DEVICE_ID_MISSING" -> "服务器未返回有效的设备 ID";
            case "DEVICE_RESPONSE_NOT_ACCEPTED" -> "服务器未接受设备登记";
            case "SHORT_ROUTE_COUNT", "SHORT_ROUTE_UNAVAILABLE" -> "没有可用的登记路由";
            case "NATIVE_INPUT_MISSING", "NATIVE_FILE", "NATIVE_INPUT_FILE" -> "运行组件缺失或不可读";
            case "NATIVE_INPUT_HASH", "NATIVE_HASH" -> "运行组件校验失败";
            case "ENROLLMENT_STATE" -> "无法保存设备登记结果";
            default -> switch (failure.type()) {
                case "UnknownHostException" -> "域名解析失败";
                case "SocketTimeoutException" -> "请求超时";
                case "ConnectException" -> "无法连接服务器";
                case "SSLHandshakeException", "SSLException" -> "TLS 连接失败";
                case "JSONException" -> "响应格式无效";
                case "ForegroundServiceStartNotAllowedException" -> "系统限制后台启动，请打开应用后重试";
                default -> "失败";
            };
        };
        var details = new java.util.ArrayList<String>();
        if (!failure.reason().isEmpty()) details.add(failure.reason());
        if (!failure.type().isEmpty() && !"none".equals(failure.type())) details.add(failure.type());
        if (failure.httpStatus() > 0) details.add("HTTP " + failure.httpStatus());
        if (failure.serverCode() != Integer.MIN_VALUE) details.add("服务端代码 " + failure.serverCode());
        return (stage.isEmpty() ? "配置" : stage) + " · " + description
                + (details.isEmpty() ? "" : "（" + String.join(" · ", details) + "）");
    }

    private void renderApps(ReleaseDashboardState state) {
        if (selectedClientScope != null) {
            for (var client : state.clients) {
                if (selectedClientScope.equals(client.scopeId())) {
                    renderClientDetails(client);
                    return;
                }
            }
            selectedClientScope = null;
            renderNavigation();
        }
        if (content.getChildCount() == 0) content.addView(appSearchBar(), ui.matchWrap());
        content.addView(ui.gap(12));
        appsFilterHost = buildAppsFilterHeader(state);
        displayedClients = state.clients;
        content.addView(appsFilterHost, ui.matchWrap());
        content.addView(ui.gap(12));
        appsListHost = ui.vertical();
        var listParams = ui.matchWrap();
        listParams.weight = 1f;
        content.addView(appsListHost, listParams);
        populateAppsList(state, false);
    }

    private void dismissAppSearch() {
        displayedClients = null;
        if (appSearch == null) return;
        appSearch.clearFocus();
        getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(appSearch.getWindowToken(), 0);
        appSearch = null;
    }

    private LinearLayout appSearchBar() {
        var bar = ui.horizontal();
        bar.setBackground(ui.round(ui.ACTIVE, ui.dp(24), Color.TRANSPARENT, 0));
        bar.setPaddingRelative(ui.dp(14), 0, 0, 0);
        var icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_log_search);
        icon.setColorFilter(ui.MUTED);
        bar.addView(icon, new LinearLayout.LayoutParams(ui.dp(19), ui.dp(19)));
        var input = ReleaseDialog.input(this, ui, false);
        appSearch = input;
        input.setHint("应用名称或包名");
        input.setHintTextColor(ui.MUTED);
        input.setBackground(null);
        input.setPadding(ui.dp(10), 0, ui.dp(10), 0);
        input.setMinHeight(ui.dp(44));
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        input.setText(appQuery);
        input.setSelection(appQuery.length());
        bar.addView(input, ui.weight(1));
        var clear = ui.text("×", 21, ui.MUTED, ui.regular);
        clear.setGravity(Gravity.CENTER);
        clear.setContentDescription("清空搜索");
        clear.setVisibility(appQuery.isEmpty() ? View.GONE : View.VISIBLE);
        clear.setOnClickListener(view -> input.setText(""));
        bar.addView(clear, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
        input.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            public void onTextChanged(CharSequence text, int start, int before, int count) { }
            public void afterTextChanged(android.text.Editable text) {
                if (appSearch != input) return;
                appQuery = text.toString();
                clear.setVisibility(appQuery.isEmpty() ? View.GONE : View.VISIBLE);
                filterAppRows();
            }
        });
        return bar;
    }

    private void addEmptyAppsMessage(boolean noClients) {
        var message = ui.vertical();
        message.setGravity(Gravity.CENTER);
        var copy = ui.body(noClients
                ? "未发现声明 OPPO / Heytap 推送接收入口的应用。"
                : "没有匹配的应用", 13, 0);
        TiqianTextKt.centerBody(copy);
        message.addView(copy, ui.matchWrap());
        message.setPadding(ui.dp(16), ui.dp(24), ui.dp(16), ui.dp(24));
        var params = ui.matchWrap();
        params.weight = 1f;
        appsListHost.addView(message, params);
    }

    private void filterAppRows() {
        if (appsListHost == null || appsListHost.getChildCount() != 2) return;
        var rows = (ViewGroup) appsListHost.getChildAt(0);
        String query = appQuery.trim().toLowerCase(java.util.Locale.ROOT);
        boolean found = false;
        for (int index = 0; index < rows.getChildCount(); index += 2) {
            var row = rows.getChildAt(index);
            boolean matches = ((String) row.getTag()).contains(query);
            row.setVisibility(matches ? View.VISIBLE : View.GONE);
            if (index > 0) rows.getChildAt(index - 1).setVisibility(
                    found && matches ? View.VISIBLE : View.GONE);
            found |= matches;
        }
        rows.setVisibility(found ? View.VISIBLE : View.GONE);
        appsListHost.getChildAt(1).setVisibility(found ? View.GONE : View.VISIBLE);
    }

    private LinearLayout buildAppsFilterHeader(ReleaseDashboardState state) {
        filterChips.clear();
        providerChips.clear();
        var header = ui.vertical();
        var scrollOne = ui.horizontalScroll();
        var rowOne = ui.horizontal();
        addFilterChip(rowOne, "已注册 " + state.filtered(ReleaseDashboardState.ClientFilter.REGISTERED).size(),
                ReleaseDashboardState.ClientFilter.REGISTERED);
        rowOne.addView(ui.gap(6));
        addFilterChip(rowOne, "未注册 " + state.filtered(ReleaseDashboardState.ClientFilter.UNREGISTERED).size(),
                ReleaseDashboardState.ClientFilter.UNREGISTERED);
        rowOne.addView(ui.gap(6));
        addFilterChip(rowOne, "已暂停 " + state.pausedClients(), ReleaseDashboardState.ClientFilter.PAUSED);
        rowOne.addView(ui.gap(6));
        addFilterChip(rowOne, "通知关闭 " + state.mutedClients(), ReleaseDashboardState.ClientFilter.MUTED);
        scrollOne.addView(rowOne);
        header.addView(scrollOne, ui.matchWrap());

        Map<String, Set<SupportedPushApps.Provider>> providers = providersByApp(state);
        var available = availableProviders(providers);
        if (selectedProvider != null && !available.contains(selectedProvider)) {
            selectedProvider = null;
            getPreferences(MODE_PRIVATE).edit().remove(SELECTED_PROVIDER).apply();
        }
        if (!available.isEmpty()) {
            header.addView(ui.gap(8));
            var scrollTwo = ui.horizontalScroll();
            var rowTwo = ui.horizontal();
            for (var provider : available) {
                if (rowTwo.getChildCount() > 0) rowTwo.addView(ui.gap(6));
                long count = providers.values().stream().filter(values -> values.contains(provider)).count();
                var chip = appFilterChip(provider.label + " " + count, selectedProvider == provider);
                chip.setContentDescription("推送 SDK：" + provider.label + "，" + count + " 个应用");
                chip.setSelected(selectedProvider == provider);
                providerChips.put(chip, provider);
                chip.setOnClickListener(view -> {
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                    selectedProvider = selectedProvider == provider ? null : provider;
                    getPreferences(MODE_PRIVATE).edit().putString(SELECTED_PROVIDER,
                            selectedProvider == null ? "" : selectedProvider.name()).apply();
                    refreshAppsFromFilter();
                });
                rowTwo.addView(chip);
            }
            scrollTwo.addView(rowTwo);
            header.addView(scrollTwo, ui.matchWrap());
        }
        return header;
    }

    private Map<String, Set<SupportedPushApps.Provider>> providersByApp(ReleaseDashboardState state) {
        Map<String, Set<SupportedPushApps.Provider>> providers = new HashMap<>();
        for (var client : state.clients)
            providers.computeIfAbsent(client.app(), app -> SupportedPushApps.providers(this, app));
        return providers;
    }

    private java.util.EnumSet<SupportedPushApps.Provider> availableProviders(
            Map<String, Set<SupportedPushApps.Provider>> providers) {
        var available = java.util.EnumSet.noneOf(SupportedPushApps.Provider.class);
        for (var values : providers.values()) available.addAll(values);
        return available;
    }

    private void populateAppsList(ReleaseDashboardState state, boolean animate) {
        if (appsListHost == null) return;
        Map<String, Set<SupportedPushApps.Provider>> providers = providersByApp(state);
        List<ReleaseDashboardState.Client> clients = state.filtered(selectedFilter);
        if (selectedProvider != null)
            clients.removeIf(client -> {
                var values = providers.get(client.app());
                return values == null || !values.contains(selectedProvider);
            });
        if (animate && ReleaseUi.motionEnabled(this) && appsListHost.isAttachedToWindow()
                && appsListHost.getChildCount() > 0) {
            android.transition.TransitionManager.endTransitions(appsListHost);
            var transition = ReleaseUi.contentTransition();
            transition.addListener(new android.transition.Transition.TransitionListener() {
                @Override public void onTransitionStart(android.transition.Transition value) { }
                @Override public void onTransitionEnd(android.transition.Transition value) {
                    appsListAnimating = false;
                }
                @Override public void onTransitionCancel(android.transition.Transition value) {
                    appsListAnimating = false;
                }
                @Override public void onTransitionPause(android.transition.Transition value) { }
                @Override public void onTransitionResume(android.transition.Transition value) { }
            });
            appsListAnimating = true;
            android.transition.TransitionManager.beginDelayedTransition(appsListHost, transition);
        }
        appsListHost.removeAllViews();
        if (clients.isEmpty()) {
            addEmptyAppsMessage(state.clients.isEmpty());
            return;
        }
        var card = ui.card();
        card.setPadding(0, ui.dp(4), 0, ui.dp(4));
        for (ReleaseDashboardState.Client client : clients) {
            if (card.getChildCount() > 0) {
                var divider = ui.divider();
                var line = (LinearLayout.LayoutParams) divider.getLayoutParams();
                line.setMarginStart(ui.dp(66));
                line.setMarginEnd(ui.dp(14));
                card.addView(divider);
            }
            var top = ui.horizontal();
            top.setMinimumHeight(ui.dp(70));
            top.setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8));
            String label = applicationName(client);
            var avatar = ui.applicationIcon(client.app(), label, 40);
            top.addView(avatar);
            var copy = ui.vertical();
            var nameRow = ui.horizontal();
            var name = ui.body(label);
            name.setMaxLines(1);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            nameRow.addView(name, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            nameRow.addView(clientBadge(client));
            copy.addView(nameRow);
            if (!label.equals(client.app())) {
                copy.addView(ui.gap(5));
                var packageName = ui.text(client.app(), 12, ui.MUTED, ui.regular);
                packageName.setSingleLine();
                packageName.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                copy.addView(packageName);
            }
            var params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            params.setMarginStart(ui.dp(12));
            top.addView(copy, params);
            card.addView(top);
            top.setTag((label + "\n" + client.app()).toLowerCase(java.util.Locale.ROOT));
            top.setFocusable(true);
            top.setContentDescription(label + "，查看应用详情");
            top.setOnClickListener(view -> {
                dismissAppSearch();
                if (appsListHost != null)
                    android.transition.TransitionManager.endTransitions(appsListHost);
                appsListAnimating = false;
                appListScroll = scroll.getScrollY();
                selectedClientScope = client.scopeId();
                zygisk.forget(client.app());
                replacePage(1, 0, false);
            });
        }
        appsListHost.addView(card, ui.matchWrap());
        addEmptyAppsMessage(false);
        filterAppRows();
    }

    private void refreshAppsFromFilter() {
        if (selectedTab != TAB_APPS || selectedClientScope != null
                || appsFilterHost == null || appsListHost == null || content == null) {
            render();
            return;
        }
        ReleaseDashboardState state;
        try {
            state = ReleaseDashboardState.read(this);
            lastDashboard = state;
        } catch (RuntimeException failure) {
            render();
            return;
        }
        if (selectedProvider != null
                && !availableProviders(providersByApp(state)).contains(selectedProvider)) {
            selectedProvider = null;
            getPreferences(MODE_PRIVATE).edit().remove(SELECTED_PROVIDER).apply();
        }
        for (var entry : filterChips.entrySet()) {
            boolean selected = entry.getValue() == selectedFilter;
            ui.applySegmentedSelection(entry.getKey(), selected);
            entry.getKey().setContentDescription(entry.getKey().getText()
                    + (selected ? "，当前筛选" : ""));
        }
        for (var entry : providerChips.entrySet())
            ui.applySegmentedSelection(entry.getKey(), entry.getValue() == selectedProvider);
        populateAppsList(state, true);
    }

    private TextView clientBadge(ReleaseDashboardState.Client client) {
        boolean warning = client.targetMissing()
                || client.reregisterRequested()
                || client.accepted() && (!client.supported()
                        || client.paused() || client.notificationsOff());
        return ui.badge(client.stateLabel(), warning ? ui.WARNING_SOFT
                : client.accepted() ? ui.POSITIVE_SOFT : ui.ACTIVE,
                warning ? ui.WARNING : client.accepted() ? ui.POSITIVE : ui.FAINT);
    }

    private String applicationName(ReleaseDashboardState.Client client) {
        String label = client.app();
        try {
            var manager = getPackageManager();
            label = manager.getApplicationLabel(manager.getApplicationInfo(client.app(), 0)).toString();
        } catch (PackageManager.NameNotFoundException ignored) { }
        return client.mini().isEmpty() ? label : label + " / " + client.mini();
    }

    private void renderClientDetails(ReleaseDashboardState.Client client) {
        var card = ui.card();
        card.setPadding(ui.dp(17), 0, ui.dp(17), ui.dp(4));
        var identity = ui.horizontal();
        identity.setPadding(0, ui.dp(22), 0, ui.dp(22));
        String name = applicationName(client);
        identity.addView(ui.applicationIcon(client.app(), name, 54));
        identity.addView(ui.gap(12));
        identity.addView(ui.rowHeader(name, name.equals(client.app()) ? null : ui.muted(client.app()), clientBadge(client)),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        card.addView(identity);
        card.addView(ui.divider());
        card.addView(ui.clientSwitch(R.drawable.ic_client_pause, "暂停推送", null,
                client.paused(), client.accepted(), (button, checked) -> runClientAction(() ->
                        ReleaseClientControls.setPaused(this, client, checked))));
        card.addView(ui.divider());
        card.addView(ui.clientSwitch(R.drawable.ic_client_send, "以应用身份推送通知",
                "失败时由推送服务发送", !client.notificationsOff(), client.accepted(),
                (button, checked) -> runClientAction(() ->
                        ReleaseClientControls.setNotifications(this, client, checked))));
        card.addView(ui.divider());
        zygisk.addSwitch(card, ui, this, client.app(), this::renderIfClientDetails);
        var settings = clientAction(card, "通知设置", R.drawable.ic_settings_bell);
        settings.setEnabled(client.accepted());
        settings.setAlpha(client.accepted() ? 1f : .45f);
        settings.setOnClickListener(view -> {
            try {
                ReleaseClientControls.openSettings(this, client);
            } catch (Exception failure) {
                toast("操作失败：" + failure.getClass().getSimpleName());
            }
        });
        if (!client.pushTime().isEmpty()) {
            card.addView(ui.label("已设置推送时段"));
            card.addView(ui.gap(12));
        }
        addRegistrationId(card, client.registrationId());
        card.addView(ui.muted("接收入口：" + SupportedPushApps.callbackCapability(this, client.app()).description),
                ui.matchWrap());
        long submittedAt = ClientRegistrationStore.lastVerifiedRegistrationSubmissionAt(this, client.app(), client.mini());
        if (submittedAt > 0) {
            String date = java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(submittedAt));
            card.addView(ui.muted("最近已验证注册请求：" + date + "（不等于云端接受）"), ui.matchWrap());
        }
        String callback = ClientRegistrationStore.callbackStatus(this, client.app(), client.mini());
        if (client.accepted() || client.reregisterRequested() || submittedAt > 0 || !callback.isEmpty()) {
            String label = switch (callback) {
                case "CALLBACK_DISPATCHED" -> "已提交 Android 投递请求（不代表 SDK 已收到）";
                case "CALLBACK_DISPATCH_FAILED" -> "投递失败（查看诊断）";
                case "CALLBACK_PENDING" -> "待投递";
                default -> "暂无记录（已登记不代表回调已投递）";
            };
            card.addView(ui.muted((client.reregisterRequested() && client.accepted()
                    ? "保留旧登记的注册回调：" : "注册回调：") + label), ui.matchWrap());
        }
        if (client.reregisterRequested()) {
            long requestedAt = 0;
            try {
                requestedAt = ClientRegistrationStore.state(this, client.app(), client.mini())
                        .getLong("reregister_requested_at", 0);
            } catch (Exception ignored) {
                // Older records may lack a request timestamp.
            }
            String pending = requestedAt > 0 && submittedAt < requestedAt
                    ? "已记录重注册请求，此次请求尚无已验证的 SDK 提交。"
                    : "已记录重注册请求，仍需确认实际 SDK 提交及后续结果。";
            card.addView(ui.muted(pending
                    + "如未发起，请在系统应用信息中强行停止目标应用，再手动打开并启用其推送功能。"),
                    ui.matchWrap());
        }
        var reregister = clientAction(card, "注销后重新注册", R.drawable.ic_client_refresh);
        reregister.setOnClickListener(view -> requestClientReregistration(client));
        content.addView(card, ui.matchWrap());
    }

    private TextView clientAction(LinearLayout card, String title, int icon) {
        card.addView(ui.divider());
        var row = ui.settingTitle(title);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinHeight(ui.dp(56));
        row.setFocusable(true);
        row.setCompoundDrawablePadding(ui.dp(12));
        if (icon != 0) {
            var leading = getDrawable(icon).mutate();
            leading.setTint(ui.ACCENT);
            var arrow = getDrawable(R.drawable.ic_client_next).mutate();
            arrow.setTint(ui.MUTED);
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(leading, null, arrow, null);
        }
        card.addView(row, ui.matchWrap());
        return row;
    }

    private void addRegistrationId(LinearLayout card, String id) {
        var heading = clientAction(card, "RegistrationID", 0);
        heading.setFocusable(false);
        heading.setAccessibilityHeading(true);
        var registration = ui.text(id == null || id.isEmpty() ? "未登记" : id, 13, ui.MUTED, ui.mono);
        registration.setTextIsSelectable(true);
        registration.setSingleLine(false);
        registration.setHorizontallyScrolling(false);
        registration.setPadding(0, 0, 0, ui.dp(14));
        card.addView(registration, ui.matchWrap());
    }

    private void renderIfClientDetails() {
        if (selectedTab == TAB_APPS && selectedClientScope != null) render();
    }

    private boolean closeClientDetails() {
        if (selectedTab != TAB_APPS || selectedClientScope == null) return false;
        if (appsListHost != null) android.transition.TransitionManager.endTransitions(appsListHost);
        appsListAnimating = false;
        appsFilterHost = null;
        appsListHost = null;
        selectedClientScope = null;
        replacePage(-1, appListScroll, false);
        return true;
    }

    // API 33+ uses the registered OnBackInvokedCallback; retain this for older devices.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() {
        if (!closeLogPage() && !closeSettingsPage() && !closeClientDetails()) super.onBackPressed();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("client_scope", selectedClientScope);
        state.putString("app_query", appQuery);
        state.putInt("app_list_scroll", appListScroll);
        state.putString("logs_page", logs.page.name());
        state.putString("settings_page", settings.page.name());
        if (selectedTab == TAB_SETTINGS && settings.page == ReleaseSettings.Page.HOME)
            state.putInt("update_ui", settings.savedUpdateUi());
        if (returnToStatusRegion) {
            state.putBoolean("return_to_status_region", true);
            state.putInt("status_region_scroll", statusRegionScroll);
        }
        if (wallpaper.pending() != null) {
            state.putString("wallpaper_preview", wallpaper.pending().toString());
        }
        super.onSaveInstanceState(state);
    }

    private TextView appFilterChip(String label, boolean selected) {
        var chip = ui.segmentedButton(label, selected);
        chip.setSingleLine();
        chip.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        chip.setPadding(ui.dp(12), chip.getPaddingTop(), ui.dp(12), chip.getPaddingBottom());
        return chip;
    }

    private void addFilterChip(LinearLayout parent, String label, ReleaseDashboardState.ClientFilter filter) {
        var chip = appFilterChip(label, filter == selectedFilter);
        filterChips.put(chip, filter);
        chip.setOnClickListener(view -> {
            view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
            selectedFilter = selectedFilter == filter ? ReleaseDashboardState.ClientFilter.ALL : filter;
            getPreferences(MODE_PRIVATE).edit().putString(SELECTED_FILTER, selectedFilter.name()).apply();
            refreshAppsFromFilter();
        });
        parent.addView(chip);
    }

    void requestLogExport(boolean text) {
        var enabled = new java.util.ArrayList<String>();
        if (ServiceEventLog.messageBodyEnabled(this)) enabled.add("消息正文");
        if (ServiceEventLog.authInputsEnabled(this)) enabled.add("认证输入摘要");
        if (ServiceEventLog.registrationIdEnabled(this)) enabled.add("完整 RegistrationID");
        if (ServiceEventLog.deviceIdEnabled(this)) enabled.add("真实设备标识");
        boolean sensitive = ServiceEventLog.hasSensitiveLogs(this, !text);
        if (enabled.isEmpty() && !sensitive) {
            openLogPicker(text);
            return;
        }
        var surface = ReleaseDialog.create(this, ui, text ? "日志包含敏感字段" : "诊断包包含敏感字段",
                enabled.isEmpty() ? "已记录的敏感内容也会导出。" : "当前已开启：" + String.join("、", enabled));
        var cancel = ui.button("取消", false);
        cancel.setOnClickListener(view -> surface.dialog.dismiss());
        var export = ui.button("仍然导出", true);
        export.setOnClickListener(view -> {
            surface.dialog.dismiss();
            openLogPicker(text);
        });
        surface.card.addView(ReleaseDialog.actions(this, ui, cancel, export), ui.matchWrap());
        surface.present();
    }

    private void openLogPicker(boolean text) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(text ? "text/plain" : "application/zip");
        intent.putExtra(Intent.EXTRA_TITLE, text ? "OPush-log.txt" : DiagnosticPackage.fileName(new java.util.Date()));
        try {
            startActivityForResult(intent, text ? REQUEST_EXPORT_TEXT : REQUEST_EXPORT_PACKAGE);
        } catch (RuntimeException failure) {
            ServiceEventLog.recordDiagnostic(this, "DIAGNOSTIC_EXPORT_FAILED", "", "OPEN_PICKER",
                    "SAVE_FAILED", ServiceEventLog.exceptionType(failure));
            toast("无法打开文件保存界面");
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK) return;
        switch (requestCode) {
            case REQUEST_EXPORT_PACKAGE -> exportLogs(data, false);
            case REQUEST_EXPORT_TEXT -> exportLogs(data, true);
            case ReleaseWallpaperController.REQUEST_PICK -> {
                if (data != null && data.getData() != null) wallpaper.preview(data.getData());
            }
        }
    }

    private void exportLogs(Intent data, boolean text) {
        Uri destination = data == null ? null : data.getData();
        if (destination == null) {
            ServiceEventLog.recordDiagnostic(this, "DIAGNOSTIC_EXPORT_FAILED", "",
                    "SELECT_DESTINATION", "NO_DESTINATION", "none");
            toast("没有收到有效的文件位置");
            return;
        }
        var resolver = getContentResolver();
        var app = getApplicationContext();
        zygiskWorker.execute(() -> {
            boolean success = false;
            String stage = "OPEN_DOCUMENT";
            try (var out = resolver.openOutputStream(destination, "wt")) {
                if (out == null) throw new java.io.IOException("No output stream");
                stage = text ? "WRITE_LOG" : "WRITE_PACKAGE";
                if (text) out.write(ServiceEventLog.read(app).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                else DiagnosticPackage.write(app, out);
                stage = "CLOSE_DOCUMENT";
                success = true;
            } catch (Exception failure) {
                success = false;
                ServiceEventLog.recordDiagnostic(app, text ? "LOG_EXPORT_FAILED" : "DIAGNOSTIC_EXPORT_FAILED", "", stage,
                        "SAVE_FAILED", ServiceEventLog.exceptionType(failure));
            }
            boolean exported = success;
            if (exported && !text) ServiceEventLog.record(app, "DIAGNOSTIC_EXPORTED");
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    toast(text ? (exported ? "日志已导出" : "导出日志失败")
                            : (exported ? "诊断包已导出" : "导出诊断包失败"));
                    if (exported) render();
                }
            });
        });
    }

    void openLogPage(ReleaseLogs.Page page) {
        logs.detach();
        logs.page = page;
        replacePage(page == ReleaseLogs.Page.HOME ? -1 : 1, 0, false);
    }

    private boolean closeLogPage() {
        if (selectedTab != TAB_LOGS) return false;
        if (logs.closeSearch()) return true;
        if (logs.page == ReleaseLogs.Page.HOME) return false;
        openLogPage(ReleaseLogs.Page.HOME);
        return true;
    }

    void populateLogOptions(LinearLayout options) {
        options.addView(ui.switchSettingRow("记录消息正文",
                "包含通知标题和正文",
                ServiceEventLog.messageBodyEnabled(this), true, (button, checked) -> {
                    ServiceEventLog.setMessageBodyEnabled(this, checked);
                }));
        options.addView(ui.gap(12));
        options.addView(ui.switchSettingRow("记录认证输入摘要",
                "仅记录哈希值和长度",
                ServiceEventLog.authInputsEnabled(this), true, (button, checked) -> {
                    ServiceEventLog.setAuthInputsEnabled(this, checked);
                }));
        options.addView(ui.gap(12));
        options.addView(ui.switchSettingRow("记录完整 RegistrationID",
                "记录完整注册标识",
                ServiceEventLog.registrationIdEnabled(this), true, (button, checked) -> {
                    ServiceEventLog.setRegistrationIdEnabled(this, checked);
                }));
        options.addView(ui.gap(12));
        options.addView(ui.switchSettingRow("记录真实设备标识",
                "明文记录设备标识",
                ServiceEventLog.deviceIdEnabled(this), true, (button, checked) -> {
                    ServiceEventLog.setDeviceIdEnabled(this, checked);
                }));
        options.addView(ui.gap(14));
        options.addView(ui.label("已写入的敏感内容可用“清空日志”删除。"));
    }

    private void openStatusRegionSettings() {
        if (selectedTab != TAB_STATUS) return;
        statusRegionScroll = scroll.getScrollY();
        returnToStatusRegion = true;
        settings.discardRegionPicker();
        settings.page = ReleaseSettings.Page.ADVANCED;
        selectedTab = TAB_SETTINGS;
        getPreferences(MODE_PRIVATE).edit().putInt(SELECTED_TAB, TAB_SETTINGS).apply();
        replacePage(1, 0, true);
    }

    private void showSettingsPage(ReleaseSettings.Page page) {
        if (page == settings.page) {
            scroll.scrollTo(0, 0);
            return;
        }
        int direction = page.depth() >= settings.page.depth() ? 1 : -1;
        if (settings.page == ReleaseSettings.Page.FORWARDING) settings.leaveForwardingPage();
        if (settings.page == ReleaseSettings.Page.HOME) settings.leaveUpdatePage();
        settings.discardRegionPicker();
        settings.page = page;
        replacePage(direction, 0, false);
    }

    private boolean closeSettingsPage() {
        if (selectedTab != TAB_SETTINGS || settings.page == ReleaseSettings.Page.HOME) return false;
        if (returnToStatusRegion && settings.page == ReleaseSettings.Page.ADVANCED) {
            int position = statusRegionScroll;
            returnToStatusRegion = false;
            statusRegionScroll = 0;
            settings.discardRegionPicker();
            settings.page = ReleaseSettings.Page.HOME;
            selectedTab = TAB_STATUS;
            getPreferences(MODE_PRIVATE).edit().putInt(SELECTED_TAB, TAB_STATUS).apply();
            replacePage(-1, position, true);
            return true;
        }
        showSettingsPage(switch (settings.page) {
            case LIBRARY -> ReleaseSettings.Page.ICONS;
            case DEVICE -> ReleaseSettings.Page.SERVICE;
            default -> ReleaseSettings.Page.HOME;
        });
        return true;
    }

    private void requestDelegationToggle(android.widget.CompoundButton button, boolean checked) {
        if (suppressingDelegationToggle) return;
        if (checked) {
            ServiceEventLog.record(this, "UI_DELEGATION_ENABLED");
            RootNotificationDelegation.setEnabled(this, true);
            render();
            return;
        }
        suppressingDelegationToggle = true;
        button.setChecked(true);
        suppressingDelegationToggle = false;
        button.setContentDescription("通知委托（Root），已开启，点按切换");
        var surface = ReleaseDialog.create(this, ui, "关闭通知委托？",
                "关闭后将撤销已配置应用指向 Framework 的通知委托，其他委托会保留。");
        var cancel = ui.button("取消", false);
        cancel.setOnClickListener(view -> surface.dialog.dismiss());
        var confirm = ui.button("关闭", true);
        confirm.setOnClickListener(view -> {
            surface.dialog.dismiss();
            suppressingDelegationToggle = true;
            button.setChecked(false);
            suppressingDelegationToggle = false;
            ServiceEventLog.record(this, "UI_DELEGATION_DISABLED");
            RootNotificationDelegation.setEnabled(this, false);
            render();
        });
        surface.card.addView(ReleaseDialog.actions(this, ui, cancel, confirm), ui.matchWrap());
        surface.present();
    }

    private void showIconProxyDialog() {
        String[] labels = {"GitHub 直连", "gh-proxy.com", "gh-proxy.org", "自定义"};
        String[] routes = {"", "https://gh-proxy.com", "https://gh-proxy.org"};
        String selected = NotificationIconCatalog.proxy(this);
        int checked = 3;
        for (int i = 0; i < routes.length; i++) if (routes[i].equals(selected)) checked = i;
        boolean custom = checked == 3 && !selected.isEmpty();
        String customDescription = custom ? "当前使用自定义代理" : "填写代理前缀或留空恢复直连";
        var surface = ReleaseDialog.create(this, ui, "图标库下载线路",
                "下次更新图标库时生效");
        var choices = ui.vertical();
        for (int i = 0; i < labels.length; i++) {
            final int choice = i;
            if (i > 0) choices.addView(ui.gap(8));
            choices.addView(ReleaseDialog.option(this, ui, labels[i], i == 3 ? customDescription : null,
                    i == checked, view -> {
                        if (choice == routes.length) {
                            surface.dialog.dismiss();
                            showCustomIconProxyDialog();
                        } else if (saveIconProxy(routes[choice])) {
                            surface.dialog.dismiss();
                        }
                    }), ui.matchWrap());
        }
        surface.card.addView(choices, ui.matchWrap());
        surface.card.addView(ui.gap(18));
        var cancel = ui.button("取消", false);
        cancel.setOnClickListener(view -> surface.dialog.dismiss());
        surface.card.addView(cancel, ui.matchWrap());
        surface.present();
    }

    private void showCustomIconProxyDialog() {
        var input = ReleaseDialog.input(this, ui, false);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("https://example.com");
        input.setText(NotificationIconCatalog.proxy(this));
        input.setSelection(input.length());
        var error = ReleaseDialog.error(ui);
        var body = ui.vertical();
        body.addView(input, ui.matchWrap());
        body.addView(ui.gap(8));
        body.addView(error, ui.matchWrap());

        var surface = ReleaseDialog.create(this, ui, "自定义 GitHub 代理",
                "填写代理前缀，下载时会在其后追加 /https://github.com/…；清单和图标包共用此线路。");
        surface.card.addView(body, ui.matchWrap());
        surface.card.addView(ui.gap(18));
        var cancel = ui.button("取消", false);
        cancel.setOnClickListener(view -> surface.dialog.dismiss());
        var save = ui.button("保存", true);
        save.setOnClickListener(view -> {
            error.setVisibility(View.GONE);
            try {
                if (!NotificationIconCatalog.setProxy(this, input.getText().toString())) {
                    error.setText("图标库正在更新，请结束后再切换线路");
                    ReleaseUi.beginLayoutTransition(body);
                    error.setVisibility(View.VISIBLE);
                    return;
                }
                toast("下载线路已保存，点击更新图标库生效");
                render();
                surface.dialog.dismiss();
            } catch (IllegalArgumentException invalid) {
                error.setText(invalid.getMessage());
                ReleaseUi.beginLayoutTransition(body);
                error.setVisibility(View.VISIBLE);
            }
        });
        surface.card.addView(ReleaseDialog.actions(this, ui, cancel, save), ui.matchWrap());
        surface.present();
    }

    private boolean saveIconProxy(String value) {
        try {
            if (!NotificationIconCatalog.setProxy(this, value)) {
                toast("图标库正在更新，请结束后再切换线路");
                return false;
            }
            toast("下载线路已保存，点击更新图标库生效");
            render();
            return true;
        } catch (IllegalArgumentException invalid) {
            toast(invalid.getMessage());
            return false;
        }
    }

    private void showZygiskDialog() {
        zygisk.showEditor(this, ui, this::render, () -> {
            settings.markModuleUnavailable();
            render();
        });
    }

    private void runClientAction(Action action) {
        try {
            action.run();
            toast("操作已完成");
        } catch (Exception failure) {
            toast("操作失败：" + failure.getClass().getSimpleName());
        }
        render();
    }

    private void requestClientReregistration(ReleaseDashboardState.Client client) {
        var surface = ReleaseDialog.create(this, ui, "注销后重新注册？",
                "只记录重注册请求并尝试打开应用，不代表 SDK 已提交注册。"
                        + (android.os.Build.VERSION.SDK_INT >= 34
                        ? "Android 14 及以上无法由 OPush 重启其他应用。"
                        : "系统不保证会重新启动应用进程。")
                        + "若应用未自行发起注册，请在系统应用信息中强行停止该应用，再手动打开并启用推送。"
                        + "应用实际发起注册时才处理旧登记，不提前清除登记、通知或应用自身数据。");
        var cancel = ui.button("取消", false);
        cancel.setOnClickListener(view -> surface.dialog.dismiss());
        var confirm = ui.button("继续", true);
        confirm.setOnClickListener(view -> {
            surface.dialog.dismiss();
            try {
                var outcome = ReleaseClientControls.requestReregistration(this, client);
                toast(outcome == ReleaseClientControls.ReregistrationOutcome.LAUNCHED
                        ? "已记录请求并打开应用；等待实际 SDK 注册"
                        : "已记录请求，但无法打开应用；请手动打开");
            } catch (Exception failure) {
                toast("操作失败：" + failure.getClass().getSimpleName());
            }
            render();
        });
        surface.card.addView(ReleaseDialog.actions(this, ui, cancel, confirm), ui.matchWrap());
        surface.present();
    }

    private void requestMessageQueueReset() {
        var surface = ReleaseDialog.create(this, ui, "重置消息队列？",
                "将跳过当前无法处理的消息，并从下一条继续。可能丢失该条消息；"
                        + "应用登记、通知设置和已有通知不受影响。");
        var cancel = ui.button("取消", false);
        cancel.setOnClickListener(view -> surface.dialog.dismiss());
        var confirm = ui.button("重置", true);
        confirm.setOnClickListener(view -> {
            surface.dialog.dismiss();
            try {
                ReleaseServiceController.resetMessageQueue(this);
                toast("消息队列已重置");
            } catch (Exception failure) {
                toast("重置失败：" + failure.getClass().getSimpleName());
            }
            render();
        });
        surface.card.addView(ReleaseDialog.actions(this, ui, cancel, confirm), ui.matchWrap());
        surface.present();
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
    }

    private void toast(String message) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show();
    }

    @Override public void onResume() {
        super.onResume();
        settings.invalidateModel();
        if (appearanceRecreatePending) {
            appearanceRecreatePending = false;
            recreateWithFade();
            return;
        }
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }

    @Override public void onPause() {
        settingsTouchActive = false;
        refreshDeferredByTouch = false;
        settings.finishRegionMotion();
        handler.removeCallbacks(refresh);
        handler.removeCallbacks(refreshAfterControlAnimation);
        if (appearanceRecreatePending)
            handler.removeCallbacks(recreateAfterAppearance);
        finishPageMotion();
        scroll.animate().cancel();
        scroll.setTranslationX(0f);
        scroll.setAlpha(1f);
        if (appsListHost != null) android.transition.TransitionManager.endTransitions(appsListHost);
        appsListAnimating = false;
        super.onPause();
    }

    @Override protected void onDestroy() {
        settingsTouchActive = false;
        refreshDeferredByTouch = false;
        settings.leaveForwardingPage();
        settings.leaveUpdatePage();
        settings.discardRegionPicker();
        handler.removeCallbacks(refreshAfterControlAnimation);
        handler.removeCallbacks(recreateAfterAppearance);
        finishPageMotion();
        if (appsListHost != null) android.transition.TransitionManager.endTransitions(appsListHost);
        zygiskWorker.shutdownNow();
        iconPreviewWorker.shutdownNow();
        super.onDestroy();
    }

    private interface Action { void run() throws Exception; }

    private final class SettingsHost implements ReleaseSettings.Host {
        @Override public void render() {
            ReleaseActivity.this.render();
        }

        @Override public void showPage(ReleaseSettings.Page page) {
            showSettingsPage(page);
        }

        @Override public void toast(String message) {
            ReleaseActivity.this.toast(message);
        }

        @Override public String setupDescription(ReleaseDashboardState state) {
            return ReleaseActivity.this.setupDescription(state);
        }

        @Override public void addWallpaperCard(LinearLayout content) {
            wallpaper.addCard(content);
        }

        @Override public void openIconProxy() {
            showIconProxyDialog();
        }

        @Override public void openZygisk() {
            showZygiskDialog();
        }

        @Override public void requestDelegation(android.widget.CompoundButton button,
                boolean checked) {
            requestDelegationToggle(button, checked);
        }

        @Override public void recreateForAppearance() {
            appearanceRecreatePending = true;
            handler.removeCallbacks(recreateAfterAppearance);
            if (ReleaseUi.motionEnabled(ReleaseActivity.this)) {
                handler.postDelayed(recreateAfterAppearance, appearanceRecreateDelay());
            } else {
                recreateAfterAppearance.run();
            }
        }
    }
}
