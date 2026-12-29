package com.coloros.mcs;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Native Release console. All values are projections of durable Framework state.
 * Optional controls report whether their configuration is active.
 */
public final class ReleaseActivity extends androidx.activity.ComponentActivity {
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
    private final int[] primaryTabScroll = new int[4];
    private final java.util.ArrayList<ClassicTabVisual> classicTabVisuals = new java.util.ArrayList<>();
    private int classicTabGeneration;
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
    private ConsoleNav composeNav;
    private LinearLayout navigationContainer;
    private LinearLayout connectionLine;
    private View settingsBack;
    private String appQuery = "";
    private ScrollView scroll;
    private TextView headerStatus;
    private TextView headerDot;
    private TextView navigationStatusGlyph;
    private TextView pageTitle;
    private TextView statusHeadline;
    private org.tiqian.android.view.CjkTextView statusDescription;
    private boolean suppressingDelegationToggle;
    private boolean appearanceRecreatePending;
    private boolean appearanceStyleSwitch;
    private boolean appearanceRecreating;
    private ReleaseAppearance.Style renderedStyle;
    private FrameLayout appearanceFrame;
    private CouiWindowBackdrop couiWindowBackdrop;
    private long appearanceSnapshotToken;
    private final AppearanceStyleMotion styleMotion = new AppearanceStyleMotion();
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
    private final Runnable recreateAfterAppearance = this::recreateWithAppearanceTransition;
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
        renderedStyle = ReleaseAppearance.style(this);
        ui = new ReleaseUi(this);
        iconPreview = new ReleaseIconPreview(this, ui, iconPreviewWorker);
        settings = new ReleaseSettings(this, ui, new SettingsHost(), iconPreview, zygiskWorker, zygisk);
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
            int[] savedPrimaryScroll=state.getIntArray("primary_tab_scroll");
            if(savedPrimaryScroll!=null && savedPrimaryScroll.length==primaryTabScroll.length)
                System.arraycopy(savedPrimaryScroll,0,primaryTabScroll,0,primaryTabScroll.length);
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
            // Let AndroidX coordinate framework predictive back, page handlers and search.
            getOnBackPressedDispatcher().addCallback(this,new androidx.activity.OnBackPressedCallback(true){
                @Override public void handleOnBackPressed(){
                    if (appearanceStyleSwitch) return;
                    styleMotion.cancel();
                    if(!closeLogPage() && !closeSettingsPage() && !closeClientDetails())finish();
                }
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
        if (state != null && selectedTab == TAB_SETTINGS && settings.page == ReleaseSettings.Page.APPEARANCE
                && ReleaseUi.motionEnabled(this)) {
            styleMotion.present(appearanceFrame,
                    AppearanceStyleMotion.take(state.getLong("appearance_snapshot_token"), renderedStyle));
        }
        if(state!=null && ReleaseAppearance.style(this)==ReleaseAppearance.Style.CLASSIC && !composeHeader.isSubpage())restoreScroll(primaryTabScroll[selectedTab]);
    }

    private void configureBars() {
        Window window = getWindow();
        boolean coui = renderedStyle == ReleaseAppearance.Style.COUI;
        if (coui) {
            // The root frame, not the decor or nested COUI TopAppBar, owns safe
            // area placement. Keep the system bars visible over our background.
            window.setDecorFitsSystemWindows(false);
            var params = window.getAttributes();
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            window.setAttributes(params);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            window.setStatusBarContrastEnforced(false);
            // Android adds the contrast scrim in three-button mode only.
            window.setNavigationBarContrastEnforced(true);
        } else {
            window.setStatusBarColor(ui.GROUND_SOFT);
            window.setNavigationBarColor(ui.GROUND_SOFT);
        }
        boolean dark = (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        if (coui) {
            var controller = androidx.core.view.WindowCompat.getInsetsController(window, window.getDecorView());
            controller.setAppearanceLightStatusBars(!dark);
            controller.setAppearanceLightNavigationBars(!dark);
        } else if (Build.VERSION.SDK_INT >= 35) {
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

    private void recreateWithAppearanceTransition() {
        if (!ReleaseUi.motionEnabled(this) || selectedTab != TAB_SETTINGS
                || settings.page != ReleaseSettings.Page.APPEARANCE) {
            appearanceRecreatePending = false;
            recreateWithFade();
            return;
        }
        appearanceStyleSwitch = true;
        styleMotion.capture(getWindow(), appearanceFrame, snapshot -> {
            if (!appearanceRecreatePending || !appearanceStyleSwitch || appearanceRecreating
                    || isFinishing() || isDestroyed()) return;
            appearanceRecreatePending = false;
            appearanceRecreating = true;
            if (snapshot != null && ReleaseUi.motionEnabled(this)
                    && selectedTab == TAB_SETTINGS && settings.page == ReleaseSettings.Page.APPEARANCE) {
                appearanceSnapshotToken = AppearanceStyleMotion.stage(snapshot, ReleaseAppearance.style(this));
                // Same-Activity recreation restores navigation from the Bundle; the old pixels
                // cover the new content from its first frame. No separate window animation.
                recreate();
            } else {
                recreateWithFade();
            }
        });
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

    private ConsoleHeader composeHeader;
    private void createHeader() {
        header = new LinearLayout(this);
        composeHeader = new ConsoleHeader(this, () -> {
            if (!closeClientDetails() && !closeLogPage()) closeSettingsPage();
        }, logs::showMenu, logs::startComposeSearch, logs::searchFromHeader);
        header.addView(composeHeader.getView(),ui.matchWrap());
        root.addView(header,0,ui.matchWrap());
    }
    boolean dismissConsoleSearch() { return composeHeader!=null && composeHeader.closeSearch(); }

    private ColorOsSettingsSurface colorOsSurface;
    private boolean usesFullColorOsSettings() {
        return ReleaseAppearance.style(this)==ReleaseAppearance.Style.COUI && (selectedTab==TAB_STATUS || selectedTab==TAB_APPS || selectedTab==TAB_LOGS ||
            selectedTab==TAB_SETTINGS && switch(settings.page){case HOME,APPEARANCE,SERVICE,DEVICE,LIBRARY,ABOUT,FORWARDING,ADVANCED,ICONS->true;default->false;});
    }
    private boolean renderColorOsSurface(ReleaseDashboardState state) {
        if(!usesFullColorOsSettings() || state==null) {
            if(colorOsSurface!=null) {
                var parent=colorOsSurface.getView().getParent();
                if(parent instanceof ViewGroup g)g.removeView(colorOsSurface.getView());
                colorOsSurface=null;root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);root.setVisibility(View.VISIBLE);
            }
            return false;
        }
        ReleaseDashboardState.Client selected=null;
        if(selectedTab==TAB_APPS && selectedClientScope!=null){
            for(var c:state.clients)if(selectedClientScope.equals(c.scopeId())){selected=c;break;}
            if(selected==null){selectedClientScope=null;detailClient=null;composeDetail=null;}
        }
        var display=selectedTab==TAB_LOGS?switch(logs.page){case HOME->ColorOsSettingsSurface.Display.LOGS;case RAW->ColorOsSettingsSurface.Display.LOG_RAW;case SETTINGS->ColorOsSettingsSurface.Display.LOG_OPTIONS;}:selectedTab==TAB_APPS?(selected==null?ColorOsSettingsSurface.Display.APPS:ColorOsSettingsSurface.Display.APP_DETAIL):selectedTab==TAB_STATUS?ColorOsSettingsSurface.Display.STATUS:switch(settings.page){case ADVANCED->ColorOsSettingsSurface.Display.ADVANCED;case ICONS->ColorOsSettingsSurface.Display.ICONS;case FORWARDING->ColorOsSettingsSurface.Display.FORWARD;case HOME->ColorOsSettingsSurface.Display.HOME;case APPEARANCE->ColorOsSettingsSurface.Display.APPEARANCE;default->ColorOsSettingsSurface.Display.FORM;};
        if(colorOsSurface==null){
            colorOsSurface=settings.createColorOs(display,this::switchTab,this::onBackPressed,wallpaper);
            ((FrameLayout)root.getParent()).addView(colorOsSurface.getView(),new FrameLayout.LayoutParams(-1,-1));
            root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            root.setVisibility(View.INVISIBLE);
        }
        if(selectedTab==TAB_LOGS)logs.bindColorOs(state,colorOsSurface);
        if(display==ColorOsSettingsSurface.Display.APP_DETAIL){
            if(composeDetail==null || detailClient==null || !selected.scopeId().equals(detailClient.scopeId()))
                composeDetail=createDetailPresenter(selected);
            else {detailClient=selected;composeDetail.update(selected,applicationName(selected),zygisk.rowState(this,selected.app(),this::render));}
            colorOsSurface.bindDetail(selected.scopeId(),composeDetail);
        }
        if(display==ColorOsSettingsSurface.Display.APPS){
            if(composeApps==null) composeApps=createAppsPresenter(state); else composeApps.update(state);
            colorOsSurface.bindApps(composeApps);
        }
        colorOsSurface.updateConnection(state);
        if(display==ColorOsSettingsSurface.Display.STATUS) colorOsSurface.showStatus(state,setupDescription(state),statusActions());
        colorOsSurface.statusOrigin(returnToStatusRegion);
        settings.bindColorOs(colorOsSurface,display,state,wallpaper);
        return true;
    }

    private void buildShell() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        var windowFrame = new FrameLayout(this);
        appearanceFrame = windowFrame;
        if (renderedStyle == ReleaseAppearance.Style.COUI) {
            couiWindowBackdrop = new CouiWindowBackdrop(CouiWindowBackdrop.defaultColor(this));
            windowFrame.setBackground(couiWindowBackdrop);
        } else {
            windowFrame.setBackgroundColor(ui.GROUND_SOFT);
        }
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
        composeNav = new ConsoleNav(this,selectedTab,this::switchTab);
        boolean colorOs = ReleaseAppearance.style(this) == ReleaseAppearance.Style.COUI;
        if (colorOs) navWrap.setPadding(0,0,0,0);
        else {
            // Classic View dock used exactly this rounded background and native 5dp
            // elevation. The host's RenderNode may draw shadow into the wrapper's
            // existing padding; the Compose layer must not draw a second clipped shadow.
            var dock = composeNav.getView();
            dock.setBackground(ui.round(getColor(R.color.opush_navigation), ui.dp(30),
                    getColor(R.color.opush_navigation_edge), ui.dp(1)));
            dock.setElevation(ui.dp(5));
            dock.setClipToOutline(true);
            navWrap.setClipChildren(false);
            navWrap.setClipToPadding(false);
        }
        navWrap.addView(composeNav.getView(),new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, colorOs ? ViewGroup.LayoutParams.WRAP_CONTENT : ui.dp(60)));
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

    private static final class PageScrollView extends ScrollView {
        boolean interactive=true;
        PageScrollView(android.content.Context context){super(context);}
        @Override public boolean dispatchTouchEvent(android.view.MotionEvent event){
            return interactive && super.dispatchTouchEvent(event);
        }
    }
    private void createPage() {
        scroll = new PageScrollView(this);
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

    // Use the actual Compose scheme, including future COUI palette changes,
    // rather than painting system bars in the legacy View theme.
    void setCouiWindowBackground(int color) {
        if (couiWindowBackdrop != null) couiWindowBackdrop.setPageColor(color);
    }

    private void applyInsets(FrameLayout windowFrame) {
        windowFrame.setOnApplyWindowInsetsListener((view, insets) -> {
            if (couiWindowBackdrop != null) {
                return CouiWindowBackdrop.applySafeArea(windowFrame, insets);
            }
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
        if (appearanceStyleSwitch || styleMotion.isPresenting()) return true;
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
        if (ui == null || content == null || appearanceStyleSwitch) return;
        if (!navigating && settingsTouchActive) {
            refreshDeferredByTouch = true;
            return;
        }
        if (!navigating && colorOsSurface!=null && colorOsSurface.isInMotion()){
            handler.removeCallbacks(refreshAfterControlAnimation);
            handler.postDelayed(refreshAfterControlAnimation,32);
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
        if(renderColorOsSurface(dashboard)) return;
        renderNavigation();
        updateHeader(dashboard);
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
                || settings.refreshForm(dashboard, content)
                || settings.page == ReleaseSettings.Page.APPEARANCE && wallpaper.refreshCard(content)
                || settings.refreshRegion(dashboard, content)
                || settings.refreshIcons(dashboard, content)
                || settings.refreshForwarding(content))) return;
        if (!navigating && selectedTab == TAB_APPS && selectedClientScope != null && dashboard != null
                && composeDetail != null && composeDetail.getView().getParent() == content) {
            for (var candidate : dashboard.clients) if (selectedClientScope.equals(candidate.scopeId())) {
                detailClient=candidate;
                composeDetail.update(candidate,applicationName(candidate),zygisk.rowState(this,candidate.app(),this::render));
                return;
            }
        }
        if (!navigating && selectedTab == TAB_APPS && selectedClientScope == null && dashboard != null
                && composeApps != null && composeApps.getView().getParent() == content) {
            composeApps.update(dashboard);
            return;
        }
        if (!navigating && selectedTab == TAB_STATUS && dashboard != null && composeStatus != null
                && composeStatus.getView().getParent() == content) {
            composeStatus.update(dashboard, setupDescription(dashboard));
            return;
        }
        int position = scroll.getScrollY();
        content.removeAllViews();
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
        if (composeNav != null) composeNav.status(statusColor);
        String headline = selectedTab == TAB_STATUS ? getPackageName() + " · " + BuildConfig.VERSION_NAME
                : state == null ? "状态读取失败" : state.connectionHeadline();
        composeHeader.setStatus(headline,statusColor);
    }

    private void renderNavigation() {
        String[] glyphs = {"◉", "▦", "≡", "⚙"};
        String[] labels = {"状态", "应用", "日志", "设置"};
        String[] titles = {"OPush", "应用", "日志", "设置"};
        boolean settingsTab = selectedTab == TAB_SETTINGS;
        boolean logDetail = selectedTab == TAB_LOGS && logs.page != ReleaseLogs.Page.HOME;
        boolean clientDetail = selectedTab == TAB_APPS && selectedClientScope != null;
        boolean subpage = clientDetail || logDetail || settingsTab && settings.page != ReleaseSettings.Page.HOME;
        animateChromeVisibility(navigationContainer, !subpage, 14);
        if (settingsTab || selectedTab == TAB_APPS)
            content.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(subpage ? 20 : 88));
        String title = clientDetail ? "应用详情"
                : logDetail ? (logs.page == ReleaseLogs.Page.RAW ? "原始日志" : "日志记录设置")
                : settingsTab ? settings.page.title : titles[selectedTab];
        composeHeader.setPage(title,subpage,selectedTab==TAB_LOGS && !logDetail,selectedTab==TAB_STATUS);
        navigationTab = selectedTab;
        composeNav.select(selectedTab);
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
        int previousTab=selectedTab;
        boolean classicRoot=ReleaseAppearance.style(this)==ReleaseAppearance.Style.CLASSIC && !composeHeader.isSubpage();
        if(classicRoot && scroll.isLaidOut())primaryTabScroll[previousTab]=scroll.getScrollY();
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
            composeApps=null;
            dismissAppSearch();
            appQuery = "";
        }
        selectedClientScope = null;
        settings.discardRegionPicker();
        settings.page = ReleaseSettings.Page.HOME;
        selectedTab = tab;
        getPreferences(MODE_PRIVATE).edit().putInt(SELECTED_TAB, tab).apply();
        if(classicRoot && ReleaseUi.motionEnabled(this))replaceClassicPrimary(previousTab,direction);
        else replacePage(direction,ReleaseAppearance.style(this)==ReleaseAppearance.Style.CLASSIC?primaryTabScroll[tab]:0,true);
    }

    // Only the presentation shell owns this timeline. Polling refresh is deferred until it settles.
    private android.animation.ValueAnimator classicPageClock;
    private void finishPageMotion() {
        if(!classicTabVisuals.isEmpty()){ finishClassicPrimary();return; }
        ScrollView previous = outgoingPage;
        if (previous == null) return;
        LinearLayout previousHeader = outgoingHeader;
        android.view.ViewGroupOverlay overlay = outgoingOverlay;
        // Clear ownership first: cancelling an older animator cannot finish a
        // later transition or leave its incoming scroll at a translated position.
        outgoingPage = null;
        if(classicPageClock!=null){
            var clock=classicPageClock;classicPageClock=null;
            clock.removeAllListeners();clock.removeAllUpdateListeners();clock.cancel();
        }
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

    /** Primary tabs share one clock. Interrupted layers retain their actual opacity and offset. */
    private static final class ClassicTabVisual {
        final int tab; final ScrollView page; final LinearLayout title;
        final float alpha, x;
        ClassicTabVisual(int tab,ScrollView page,LinearLayout title){
            this.tab=tab;this.page=page;this.title=title;
            alpha=page.getAlpha();x=page.getTranslationX();
        }
        void frame(float p,float delta){
            page.setAlpha(alpha*(1f-p));title.setAlpha(alpha*(1f-p));
            page.setTranslationX(x+delta*p);title.setTranslationX(x+delta*p);
        }
    }
    private void stopClassicClock(){
        if(classicPageClock!=null){
            var clock=classicPageClock;classicPageClock=null;
            clock.removeAllListeners();clock.removeAllUpdateListeners();clock.cancel();
        }
    }
    private void removeClassicVisual(ClassicTabVisual visual){
        body.removeView(visual.page);
        root.getOverlay().remove(visual.title);
    }
    private void finishClassicPrimary(){
        classicTabGeneration++;
        stopClassicClock();
        for(var visual:classicTabVisuals)removeClassicVisual(visual);
        classicTabVisuals.clear();
        outgoingPage=null;outgoingHeader=null;outgoingOverlay=null;
        scroll.setAlpha(1f);scroll.setTranslationX(0f);
        header.setAlpha(1f);header.setTranslationX(0f);
    }
    private void replaceClassicPrimary(int previousTab,int direction){
        if(classicTabVisuals.isEmpty())finishPageMotion();
        else stopClassicClock();
        final int generation=++classicTabGeneration;
        handler.removeCallbacks(refreshAfterControlAnimation);
        // Retarget all old visual layers without resetting either page or title.
        var old=new ClassicTabVisual(previousTab,scroll,header);
        classicTabVisuals.add(old);
        if(old.page instanceof PageScrollView pane)pane.interactive=false;
        old.page.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        old.title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        root.getOverlay().add(old.title);
        // The body stays below the dock. Overlay only the detached title, as in secondary motion.
        float startAlpha=0f,startX=direction*ui.dp(ReleaseUi.MOTION_TAB_OFFSET_DP);
        ClassicTabVisual reincarnated=null;
        for(var visual:classicTabVisuals)if(visual.tab==selectedTab && visual!=old){
            startAlpha=visual.page.getAlpha();startX=visual.page.getTranslationX();reincarnated=visual;break;
        }
        // The returning route replacing its retained copy uses the exact same geometry.
        // No frame can draw between this removal and installation of the new route.
        if(reincarnated!=null){removeClassicVisual(reincarnated);classicTabVisuals.remove(reincarnated);}
        // Re-sample remaining layers after an interruption; snapshots are View properties, not bitmaps.
        for(int i=0;i<classicTabVisuals.size();i++){
            var visual=classicTabVisuals.get(i);
            classicTabVisuals.set(i,new ClassicTabVisual(visual.tab,visual.page,visual.title));
        }
        createHeader();createPage();
        final ScrollView incoming=scroll; final LinearLayout title=header;
        body.addView(incoming,Math.max(0,body.indexOfChild(navigationContainer)),new FrameLayout.LayoutParams(-1,-1));
        outgoingPage=null;
        render(true);
        restoreScroll(primaryTabScroll[selectedTab]);
        outgoingPage=old.page;
        final float initialAlpha=startAlpha, initialX=startX;
        incoming.setAlpha(initialAlpha);title.setAlpha(initialAlpha);
        incoming.setTranslationX(initialX);title.setTranslationX(initialX);
        Runnable start=()->{
            if(generation!=classicTabGeneration || incoming!=scroll)return;
            var clock=android.animation.ValueAnimator.ofFloat(0f,1f);
            classicPageClock=clock;
            clock.setDuration(ReleaseUi.MOTION_NAVIGATION_MS);
            clock.setInterpolator(ReleaseUi.STANDARD_EASING);
            clock.addUpdateListener(animation->{
                float p=(Float)animation.getAnimatedValue();
                for(var visual:classicTabVisuals)visual.frame(p,-direction*ui.dp(ReleaseUi.MOTION_TAB_OFFSET_DP));
                float a=initialAlpha+(1f-initialAlpha)*p,x=initialX*(1f-p);
                incoming.setAlpha(a);title.setAlpha(a);
                incoming.setTranslationX(x);title.setTranslationX(x);
            });
            clock.addListener(new android.animation.AnimatorListenerAdapter(){
                @Override public void onAnimationEnd(android.animation.Animator animation){
                    if(classicPageClock==clock && generation==classicTabGeneration)finishClassicPrimary();
                }
            });
            clock.start();
        };
        androidx.core.view.OneShotPreDrawListener.add(incoming,start);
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
        // A full Compose route already owns its header, body, insets, scroll and transition.
        // Do not inflate or animate an invisible second pair of View hierarchies underneath it.
        if(colorOsSurface!=null && usesFullColorOsSettings()){
            handler.removeCallbacks(refreshAfterControlAnimation);
            render(true);
            return;
        }
        float start = outgoingHeader != null && outgoingOverlay != null && !tabChange
                && direction * scroll.getTranslationX() < 0 ? scroll.getTranslationX() : 0f;
        finishPageMotion();
        handler.removeCallbacks(refreshAfterControlAnimation);
        ScrollView outgoing = scroll;
        outgoing.animate().cancel();
        boolean animate = ReleaseUi.motionEnabled(this) && colorOsSurface==null && !usesFullColorOsSettings();
        boolean subpage = selectedTab == TAB_SETTINGS && settings.page != ReleaseSettings.Page.HOME
                || selectedTab == TAB_APPS && selectedClientScope != null
                || selectedTab == TAB_LOGS && logs.page != ReleaseLogs.Page.HOME;
        boolean slideSettings = subpage || composeHeader.isSubpage();
        if (slideSettings || tabChange) {
            LinearLayout previous = header;
            if (animate) {
                outgoingHeader = previous;
                root.getOverlay().add(previous);
            } else {
                root.removeView(previous);
            }
            createHeader();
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
        final boolean slide=slideSettings;
        final int full=direction*root.getWidth(), offset=direction*ui.dp(ReleaseUi.MOTION_PAGE_OFFSET_DP);
        final View oldHeader=outgoingHeader, newHeader=header;
        android.animation.ValueAnimator clock=android.animation.ValueAnimator.ofFloat(0,1);
        classicPageClock=clock;
        float remaining=slide && full!=0 ? Math.min(1f,Math.abs((full+start)/(float)full)):1f;
        clock.setDuration(Math.max(1,Math.round(ReleaseUi.MOTION_PAGE_MS*remaining)));
        clock.setInterpolator(slide?SETTINGS_EASING:ReleaseUi.STANDARD_EASING);
        java.util.function.Consumer<Float> frame=t->{
            float p=t.floatValue();
            if(slide){
                // Reverse from the interrupted old locations; never reset the visible pages to their origins.
                float oldX=start+(-full-start)*p, newX=(full+start)*(1f-p);
                outgoing.setTranslationX(oldX);incoming.setTranslationX(newX);
                if(oldHeader!=null){oldHeader.setTranslationX(oldX);newHeader.setTranslationX(newX);}
            }else{
                outgoing.setTranslationX(-offset*p);outgoing.setAlpha(1f-p);
                incoming.setTranslationX(offset*(1f-p));incoming.setAlpha(p);
                if(oldHeader!=null){
                    oldHeader.setTranslationX(-offset*p);oldHeader.setAlpha(1f-p);
                    newHeader.setTranslationX(offset*(1f-p));newHeader.setAlpha(p);
                }
            }
        };
        frame.accept(0f);
        clock.addUpdateListener(a->frame.accept((Float)a.getAnimatedValue()));
        clock.addListener(new android.animation.AnimatorListenerAdapter(){
            @Override public void onAnimationEnd(android.animation.Animator a){
                if(classicPageClock==clock)finish.run();
            }
        });
        clock.start();
    }

    private ConsoleStatus composeStatus;
    private ConsoleApps composeApps;
    private AppMetadataCache appMetadata;
    private ConsoleAppDetail composeDetail;
    private ReleaseDashboardState.Client detailClient;

    private StatusActions sharedStatusActions;
    private StatusActions statusActions() {
        if(sharedStatusActions==null) sharedStatusActions=new StatusActions(
() -> {
                    ReleaseServiceController.restart(this);
                    toast("正在重启推送服务");
                    render();
                }, this::requestMessageQueueReset,
                () -> {
                    selectedProvider = null;
                    selectedFilter = ReleaseDashboardState.ClientFilter.REGISTERED;
                    getPreferences(MODE_PRIVATE).edit().putString(SELECTED_FILTER, selectedFilter.name())
                            .remove(SELECTED_PROVIDER).apply();
                    switchTab(TAB_APPS);
                }, () -> {
                    if (selectedTab == TAB_STATUS) openStatusRegionSettings();
                }, () -> {
                    ServiceEventLog.record(this, "UI_SETUP_REQUESTED");
                    ReleaseSetup.configure(this);
                    toast("已开始配置，请保持应用打开");
                    render();
                });
        return sharedStatusActions;
    }

    private void renderStatus(ReleaseDashboardState state) {
        var actions=statusActions();
        composeStatus=new ConsoleStatus(this,state,setupDescription(state),actions.getRestart(),actions.getResetQueue(),
            actions.getApps(),actions.getRegion(),actions.getConfigure());
        content.addView(composeStatus.getView(), ui.matchWrap());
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
        composeApps=createAppsPresenter(state);
        content.addView(composeApps.getView(),ui.matchWrap());
    }

    private ConsoleApps createAppsPresenter(ReleaseDashboardState state) {
        if (appMetadata == null) appMetadata = new AppMetadataCache(this, () -> {
            if (composeApps != null) composeApps.refreshMetadata();
        });
        return new ConsoleApps(this, state, appQuery, selectedFilter, selectedProvider,
                appMetadata, q -> appQuery = q, f -> {
                    selectedFilter = f;
                    getPreferences(MODE_PRIVATE).edit().putString(SELECTED_FILTER, f.name()).apply();
                }, p -> {
                    selectedProvider = p;
                    getPreferences(MODE_PRIVATE).edit().putString(SELECTED_PROVIDER, p == null ? "" : p.name()).apply();
                }, client -> {
                    appListScroll = scroll.getScrollY();
                    selectedClientScope = client.scopeId();
                    replacePage(1, 0, false);
                });
    }

    /** Dispose a visible application search IME when its page leaves the shared navigator. */
    private void dismissAppSearch() {
        View focus = getCurrentFocus();
        if (focus == null) return;
        getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(focus.getWindowToken(), 0);
        focus.clearFocus();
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
        composeDetail=createDetailPresenter(client);
        content.addView(composeDetail.getView(),ui.matchWrap());
    }
    private ConsoleAppDetail createDetailPresenter(ReleaseDashboardState.Client client){
        detailClient=client;
        return new ConsoleAppDetail(this,client,applicationName(client),zygisk.rowState(this,client.app(),this::render),
            checked -> runClientAction(() -> ReleaseClientControls.setPaused(this,detailClient,checked)),
            checked -> runClientAction(() -> ReleaseClientControls.setNotifications(this,detailClient,checked)),
            checked -> zygisk.update(this,detailClient.app(),checked,this::render),
            () -> {try {ReleaseClientControls.openSettings(this,detailClient);} catch(Exception e) {toast("操作失败："+e.getClass().getSimpleName());}},
            () -> requestClientReregistration(detailClient));
    }


    private boolean closeClientDetails() {
        if (selectedTab != TAB_APPS || selectedClientScope == null) return false;
        selectedClientScope = null;
        replacePage(-1, appListScroll, false);
        return true;
    }

    // API 33+ uses the registered OnBackInvokedCallback; retain this for older devices.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() {
        if (appearanceStyleSwitch) return;
        styleMotion.cancel();
        if (!closeLogPage() && !closeSettingsPage() && !closeClientDetails()) super.onBackPressed();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (appearanceSnapshotToken != 0L) state.putLong("appearance_snapshot_token", appearanceSnapshotToken);
        if(ReleaseAppearance.style(this)==ReleaseAppearance.Style.CLASSIC && !composeHeader.isSubpage() && scroll.isLaidOut())primaryTabScroll[selectedTab]=scroll.getScrollY();
        state.putIntArray("primary_tab_scroll",primaryTabScroll);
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

    /** Same guarded action in both presentations; cancel/outside/back never execute it. */
    void confirmAction(String title, String summary, String accept, Runnable action) {
        if (colorOsSurface != null && usesFullColorOsSettings()) {
            colorOsSurface.confirm(title, summary, accept, action);
            return;
        }
        var surface = ReleaseDialog.create(this, ui, title, summary);
        var cancel = ui.button("取消", false);
        var confirm = ui.button(accept, true);
        cancel.setOnClickListener(v -> surface.dialog.dismiss());
        confirm.setOnClickListener(v -> {
            if (!surface.dialog.isShowing()) return;
            surface.dialog.dismiss();
            action.run();
        });
        surface.card.addView(ReleaseDialog.actions(this, ui, cancel, confirm), ui.matchWrap());
        surface.present();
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
        confirmAction(text ? "日志包含敏感字段" : "诊断包包含敏感字段",
                enabled.isEmpty() ? "已记录的敏感内容也会导出。" : "当前已开启：" + String.join("、", enabled), "仍然导出", () -> {
            openLogPicker(text);
        });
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
        if (button!=null) button.setChecked(true);
        suppressingDelegationToggle = false;
        if (button!=null) button.setContentDescription("通知委托（Root），已开启，点按切换");
        confirmAction("关闭通知委托？",
                "关闭后将撤销已配置应用指向 Framework 的通知委托，其他委托会保留。", "关闭", () -> {
            suppressingDelegationToggle = true;
            if (button!=null) button.setChecked(false);
            suppressingDelegationToggle = false;
            ServiceEventLog.record(this, "UI_DELEGATION_DISABLED");
            RootNotificationDelegation.setEnabled(this, false);
            render();
        });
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
        zygisk.showEditor(this, ui, this::render);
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
        confirmAction("请求重新注册？",
                "将尝试打开应用并请求重新注册。若未生效，请强行停止应用后重新打开，并启用推送。", "继续", () -> {
            try {
                var outcome = ReleaseClientControls.requestReregistration(this, client);
                toast(outcome == ReleaseClientControls.ReregistrationOutcome.LAUNCHED
                        ? "已打开应用，等待重新注册"
                        : "无法打开应用，请手动打开");
            } catch (Exception failure) {
                toast("操作失败：" + failure.getClass().getSimpleName());
            }
            render();
        });
    }

    private void requestMessageQueueReset() {
        confirmAction("重置消息队列？",
                "将跳过当前无法处理的消息，并从下一条继续。可能丢失该条消息；"
                        + "应用登记、通知设置和已有通知不受影响。", "重置", () -> {
            try {
                toast(ReleaseServiceController.resetMessageQueue(this)
                        ? "消息队列已重置" : "重置失败：无法安全跳过当前消息");
            } catch (Exception failure) {
                toast("重置失败：" + failure.getClass().getSimpleName());
            }
            render();
        });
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

    private boolean returnedFromBackground;

    @Override public void onResume() {
        super.onResume();
        // External Root/module managers may have changed configuration while OPush was stopped.
        // First launch, internal navigation and transient permission dialogs do not invalidate it.
        if (returnedFromBackground) {
            returnedFromBackground = false;
            zygisk.invalidate();
        }
        if (appearanceRecreatePending) {
            appearanceRecreatePending = false;
            appearanceRecreating = true;
            recreateWithFade();
            return;
        }
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }

    @Override public void onPause() {
        styleMotion.cancel();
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
        super.onPause();
    }

    @Override protected void onStop() {
        returnedFromBackground = true;
        super.onStop();
    }

    @Override protected void onDestroy() {
        styleMotion.cancel();
        settingsTouchActive = false;
        refreshDeferredByTouch = false;
        settings.leaveForwardingPage();
        settings.leaveUpdatePage();
        settings.discardRegionPicker();
        handler.removeCallbacks(refreshAfterControlAnimation);
        handler.removeCallbacks(recreateAfterAppearance);
        finishPageMotion();
        zygiskWorker.shutdownNow();
        iconPreviewWorker.shutdownNow();
        if (appMetadata != null) appMetadata.close();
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
            if (appearanceRecreating || appearanceStyleSwitch) return;
            appearanceRecreatePending = true;
            handler.removeCallbacks(recreateAfterAppearance);
            if (renderedStyle == ReleaseAppearance.style(ReleaseActivity.this)
                    && ReleaseUi.motionEnabled(ReleaseActivity.this)) {
                handler.postDelayed(recreateAfterAppearance, appearanceRecreateDelay());
            } else {
                recreateAfterAppearance.run();
            }
        }
    }
}
