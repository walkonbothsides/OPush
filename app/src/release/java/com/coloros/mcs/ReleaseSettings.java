package com.coloros.mcs;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

/** Settings tab: page state plus the home and sub-page renderers. */
final class ReleaseSettings {
    enum Page {
        HOME("设置"), SERVICE("设备与权限"), DEVICE("设备登记"), ICONS("通知图标"),
        LIBRARY("图标库"), APPEARANCE("外观"), ADVANCED("高级设置"), ABOUT("关于"),
        FORWARDING("通知转发");

        final String title;

        Page(String title) {
            this.title = title;
        }

        int depth() {
            return switch (this) {
                case HOME -> 0;
                case ICONS, SERVICE, APPEARANCE, ADVANCED, ABOUT, FORWARDING -> 1;
                case LIBRARY, DEVICE -> 2;
            };
        }
    }

    interface Host {
        void render();

        void showPage(Page page);

        void toast(String message);

        String setupDescription(ReleaseDashboardState state);

        void addWallpaperCard(LinearLayout content);

        void openIconProxy();

        void openZygisk();

        void requestDelegation(CompoundButton button, boolean checked);

        void recreateForAppearance();
    }

    private final Activity activity;
    private final ReleaseUi ui;
    private final Host host;
    private final ReleaseIconPreview iconPreview;
    private final ReleaseForwardingSettings forwarding;
    private final ReleaseUpdateDialog updateDialog;
    private final java.util.concurrent.Executor rootWorker;
    private final ReleaseZygisk zygisk;
    private ZygiskTargetManager.RootAccess rootAccess;
    private boolean checkingRoot;

    private LinearLayout iconPageCard;
    private LinearLayout iconLibraryRow;
    private TextView iconLibraryValue;
    private NotificationIconCatalog.Mode iconPageMode;
    private boolean iconPageColor;
    private boolean regionExpanded;
    private ServiceRegion.Selection regionBaseline;
    private ServiceRegion.Selection regionDraft;
    private String regionError;
    private LinearLayout regionSection;
    private RegionReveal regionBody;
    private RegionReveal regionFooter;
    private RadioGroup regionOptions;
    private TextView regionErrorView;
    private boolean syncingRegion;
    private LinearLayout regionToggle;
    private LinearLayout advancedRemainder;
    private java.util.List<?> advancedRemainderValues = java.util.List.of();
    private LinearLayout homeContent;
    private HomeValues renderedHomeValues;
    private TextView regionValue;
    private ImageView regionChevron;

    Page page = Page.HOME;
    private ConsoleForm composeForm;
    private ConsoleAdvanced composeAdvanced;
    private ConsoleForwarding composeForwarding;
    private Page formPage;

    boolean refreshForm(ReleaseDashboardState state, LinearLayout hostView) {
        if (composeForm == null || formPage != page || composeForm.getView().getParent() != hostView) return false;
        switch(page) {
            case SERVICE -> service(state,hostView);
            case DEVICE -> device(state,hostView);
            case LIBRARY -> library(state,hostView);
            case ABOUT -> { /* static content */ }
            default -> {return false;}
        }
        return true;
    }
    private void form(LinearLayout hostView, boolean brand, ConsoleForm.Block... blocks) {
        if (hostView==null) {
            if(composeForm==null || formPage!=page){ composeForm=new ConsoleForm(activity); formPage=page; }
            composeForm.show(brand,java.util.List.of(blocks));
            return;
        }
        if (composeForm == null || formPage != page || composeForm.getView().getParent() != hostView) {
            formPage = page;
            composeForm = new ConsoleForm(activity);
            hostView.addView(composeForm.getView(),ui.matchWrap());
        }
        composeForm.show(brand,java.util.List.of(blocks));
    }


    ReleaseSettings(Activity activity, ReleaseUi ui, Host host, ReleaseIconPreview iconPreview,
            java.util.concurrent.Executor rootWorker, ReleaseZygisk zygisk) {
        this.activity = activity;
        this.ui = ui;
        this.host = host;
        this.iconPreview = iconPreview;
        this.forwarding = new ReleaseForwardingSettings(activity, ui, host::toast);
        this.updateDialog = new ReleaseUpdateDialog(activity, ui, ReleaseUpdateCoordinator.shared(), host::toast);
        this.rootWorker = rootWorker;
        this.zygisk = zygisk;
    }

    void render(ReleaseDashboardState state, LinearLayout content) {
        if (page != Page.ICONS) {
            iconPageCard = null;
            iconLibraryRow = null;
            iconLibraryValue = null;
        }
        if (page != Page.ADVANCED) {
            discardRegionPicker();
        }
        switch (page) {
            case HOME -> home(state, content);
            case SERVICE -> service(state, content);
            case DEVICE -> device(state, content);
            case ICONS -> icons(state, content);
            case LIBRARY -> library(state, content);
            case APPEARANCE -> appearance(content);
            case ADVANCED -> advanced(state, content);
            case ABOUT -> about(content);
            case FORWARDING -> {
                composeForwarding = new ConsoleForwarding(activity,host::toast);
                content.addView(composeForwarding.getView(),ui.matchWrap());
            }
        }
    }

    private void addSymbol(LinearLayout row, int resource) {
        var icon = new ImageView(activity);
        icon.setImageResource(resource);
        icon.setColorFilter(ui.INK);
        var params = new LinearLayout.LayoutParams(ui.dp(21), ui.dp(21));
        params.setMarginEnd(ui.dp(12));
        row.addView(icon, 0, params);
    }

    private LinearLayout homeCard() {
        var card = ui.card();
        card.setPadding(ui.dp(20), ui.dp(6), ui.dp(20), ui.dp(6));
        return card;
    }

    private record HomeValues(boolean serviceEnabled, int restricted, boolean enrolled,
            NotificationIconCatalog.Mode iconMode, String forwardingStatus) {}

    private HomeValues homeValues(ReleaseDashboardState state) {
        return new HomeValues(state.serviceEnabled,
                (state.batteryExempt ? 0 : 1) + (state.notificationsEnabled ? 0 : 1),
                state.deviceEnrolled, NotificationIconCatalog.mode(activity),
                forwarding.homeStatus());
    }

    boolean refreshHome(ReleaseDashboardState state, LinearLayout content) {
        if (page == Page.HOME) updateDialog.refresh();
        return page == Page.HOME && homeContent == content && content.getChildCount() > 0
                && homeValues(state).equals(renderedHomeValues);
    }

    private void home(ReleaseDashboardState state, LinearLayout content) {
        homeContent = content;
        renderedHomeValues = homeValues(state);
        var value = new ConsoleSettings.UpdateLabel();
        int restricted = renderedHomeValues.restricted();
        String warning = restricted > 0 ? restricted + " 项受限" : renderedHomeValues.enrolled() ? null : "未登记";
        var view = ConsoleSettings.home(activity, state.serviceEnabled, warning,
                renderedHomeValues.iconMode().label, renderedHomeValues.forwardingStatus(),
                value, host::showPage, this::setServiceEnabled, updateDialog::request);
        content.addView(view, ui.matchWrap());
        updateDialog.bindCompose(view, value::setText);
    }

    ColorOsSettingsSurface createColorOs(ColorOsSettingsSurface.Display page,
            java.util.function.IntConsumer tab, Runnable back, ReleaseWallpaperController wallpaper) {
        var surface = new ColorOsSettingsSurface(activity,page,host::showPage,this::setServiceEnabled,updateDialog::request,
            tab,back,style->{ReleaseAppearance.setStyle(activity,style);host.recreateForAppearance();},
            mode->{ReleaseAppearance.set(activity,mode);host.recreateForAppearance();},
            wallpaper::chooseForColorOs,wallpaper::clearForColorOs);
        surface.bindWallpaperPreview(wallpaper.couiPresenter());
        return surface;
    }

    void bindColorOs(ColorOsSettingsSurface surface,ColorOsSettingsSurface.Display display,
            ReleaseDashboardState state,ReleaseWallpaperController wallpaper) {
        if(display==ColorOsSettingsSurface.Display.ADVANCED){
            if(composeAdvanced==null)composeAdvanced=createAdvancedPresenter();
            bindAdvanced(state);surface.bindAdvanced(composeAdvanced);
        }
        if(display==ColorOsSettingsSurface.Display.ICONS){
            if(composeIcons==null)composeIcons=createIconPresenter();
            composeIcons.refresh(iconStatus(state));surface.bindIcons(composeIcons);
        }
        if(display==ColorOsSettingsSurface.Display.FORWARD){
            if(composeForwarding==null)composeForwarding=new ConsoleForwarding(activity,host::toast);
            else composeForwarding.refresh();
            surface.bindForward(composeForwarding);
        }
        if(display==ColorOsSettingsSurface.Display.FORM){
            switch(page){case SERVICE->service(state,null);case DEVICE->device(state,null);
                case LIBRARY->library(state,null);case ABOUT->about(null);default->throw new IllegalStateException("Unknown form type");}
            surface.setForm(page.title,composeForm);
        }
        var home=display==ColorOsSettingsSurface.Display.HOME ? homeValues(state) : null;
        String warning=home==null ? "" : home.restricted()>0 ? home.restricted()+" 项受限" : home.enrolled()?"":"未登记";
        surface.select(display);
        surface.show(new ColorOsSettingsSurface.Model(state.serviceEnabled,state.connectionHeadline(),warning,
            home==null?"":home.iconMode().label,home==null?"":home.forwardingStatus(),"",ReleaseAppearance.style(activity),ReleaseAppearance.get(activity),
            wallpaper.statusForColorOs(),wallpaper.editableForColorOs(),wallpaper.clearableForColorOs(),wallpaper.imageForColorOs()));
        if(display==ColorOsSettingsSurface.Display.HOME) {
            surface.bindUpdatePopup(updateDialog.couiPresenter());
            updateDialog.bindCoui(surface.getView(),surface::setUpdateText);
        }
    }

    boolean refreshForwarding(LinearLayout content) {
        if (page != Page.FORWARDING || composeForwarding == null || composeForwarding.getView().getParent() != content) return false;
        composeForwarding.refresh();
        return true;
    }

    private LinearLayout updateLink() {
        var trailing = ui.horizontal();
        trailing.setBaselineAligned(false);
        var value = ui.text("", 12, ui.MUTED, ui.regular);
        trailing.addView(value);
        trailing.addView(ui.gap(6));
        var arrow = new ImageView(activity);
        arrow.setImageResource(R.drawable.ic_expand_more);
        arrow.setColorFilter(ui.MUTED);
        arrow.setRotation(-90f);
        trailing.addView(arrow, new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)));
        trailing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        var row = ui.settingRow("检查更新", null, trailing, false);
        row.setMinimumHeight(ui.dp(56));
        row.setContentDescription("检查更新");
        row.setFocusable(true);
        addSymbol(row, R.drawable.ic_client_refresh);
        updateDialog.bindRow(row, value);
        return row;
    }

    int savedUpdateUi() { return updateDialog.savedUiMode(); }

    void restoreUpdateUi(int mode) { updateDialog.restoreUi(mode); }

    void leaveUpdatePage() { updateDialog.detach(); }

    void leaveForwardingPage() {
        if (composeForwarding != null) { composeForwarding.clear(); composeForwarding = null; }
        forwarding.clear();
    }

    private LinearLayout homeLink(Page target, int icon, String value) {
        var row = link(target.title, null, value, ui.MUTED, () -> host.showPage(target));
        addSymbol(row, icon);
        return row;
    }

    private LinearLayout serviceSwitch(ReleaseDashboardState state) {
        return switchRow("推送服务", null, state.serviceEnabled, true,
                (button, checked) -> setServiceEnabled(checked));
    }

    private void setServiceEnabled(boolean checked) {
        if (checked) {
            activity.getSharedPreferences(ReleaseServiceController.STATE,
                    Context.MODE_PRIVATE).edit().putBoolean("enabled", true).apply();
            ReleaseServiceController.start(activity);
        } else {
            ReleaseServiceController.stop(activity);
        }
        host.render();
    }

    private void appearance(LinearLayout content) {
        content.addView(ConsoleSettings.appearance(activity, host::recreateForAppearance), ui.matchWrap());
        content.addView(ui.gap(12));
        host.addWallpaperCard(content);
    }

    private Drawable choiceSurface() {
        var states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_checked},
                ui.round(ui.RAISED, ui.dp(14), ui.ACCENT, ui.dp(1)));
        states.addState(new int[]{}, ui.round(ui.STONE_SUNK, ui.dp(14), Color.TRANSPARENT, 0));
        return new RippleDrawable(ColorStateList.valueOf(ui.STONE_EDGE), states,
                ui.round(Color.WHITE, ui.dp(14), Color.TRANSPARENT, 0));
    }

    private TextView settingsGroupHeading(String title) {
        var heading = ui.text(title, 13, ui.MUTED, ui.medium);
        heading.setPadding(ui.dp(16), 0, 0, ui.dp(8));
        return heading;
    }

    private LinearLayout settingsGroup(LinearLayout content, String title) {
        content.addView(settingsGroupHeading(title), ui.matchWrap());
        var card = homeCard();
        card.setPadding(ui.dp(18), ui.dp(4), ui.dp(18), ui.dp(4));
        content.addView(card, ui.matchWrap());
        return card;
    }

    private void service(ReleaseDashboardState state, LinearLayout content) {
        String status = checkingRoot ? "检查中…" : rootAccess == null ? "未检查" : switch (rootAccess) {
            case GRANTED -> "已授权"; case DENIED -> "已拒绝"; case TIMEOUT -> "检查超时"; case UNAVAILABLE -> "不可用";
        };
        form(content,false,ConsoleForm.block("服务必需",
                ConsoleForm.link(Page.DEVICE.title,state.deviceEnrolled ? "已登记" : "未登记",true,()->host.showPage(Page.DEVICE))),
                ConsoleForm.block("基础权限",ConsoleForm.link("通知权限",state.notificationsEnabled ? "已允许" : "已关闭",true,
                    ()->activity.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,activity.getPackageName()))),
                    ConsoleForm.link("电池优化",state.batteryExempt ? "不受限制" : "受限制",true,
                    ()->activity.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)))),
                ConsoleForm.block("扩展权限", ConsoleForm.link("Root 权限",status,!checkingRoot,this::checkRootAccess)));
    }

    private void checkRootAccess() {
        if (checkingRoot) return;
        checkingRoot = true;
        rootAccess = null;
        host.render();
        rootWorker.execute(() -> {
            var result = ZygiskTargetManager.checkRootAccess();
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                checkingRoot = false;
                rootAccess = result;
                if (page == Page.SERVICE) host.render();
            });
        });
    }

    private void device(ReleaseDashboardState state, LinearLayout content) {
        var cells = new java.util.ArrayList<ConsoleForm.Cell>();
        cells.add(ConsoleForm.field("登记状态",state.deviceEnrolled ? "已登记" : "未登记"));
        cells.add(ConsoleForm.field("连接区域",state.region.flag + " " + state.region.code));
        if (!state.deviceEnrolled || !"SETUP_COMPLETE".equals(state.setupStatus)) {
            cells.add(ConsoleForm.note(host.setupDescription(state)));
            cells.add(ConsoleForm.button("完成登记",!java.util.Set.of("ENROLLING_CN","VALIDATING","CHECKING_PROTOCOL").contains(state.setupStatus),()->{
                ServiceEventLog.record(activity,"UI_SETUP_REQUESTED"); ReleaseSetup.configure(activity);host.toast("正在登记");host.render();
            }));
        }
        form(content,false,new ConsoleForm.Block("",cells));
    }

    private ConsoleIcons composeIcons;
    private void icons(ReleaseDashboardState state,LinearLayout content) {
        composeIcons=createIconPresenter();
        composeIcons.refresh(iconStatus(state));
        content.addView(composeIcons.getView(),ui.matchWrap());
    }
    private ConsoleIcons createIconPresenter(){
        var item=new ConsoleIcons(activity,iconPreview,()->host.showPage(Page.LIBRARY));
        iconPreview.onStageChanged(item::sync);
        return item;
    }
    boolean refreshIcons(ReleaseDashboardState state,LinearLayout content) {
        if(page != Page.ICONS || composeIcons==null || composeIcons.getView().getParent()!=content) return false;
        composeIcons.refresh(iconStatus(state));
        return true;
    }

    private int iconStatusColor(ReleaseDashboardState state) {
        return switch (state.iconStatus) {
            case "ready" -> ui.POSITIVE;
            case "updating" -> ui.ACCENT;
            case "update_failed", "interrupted" -> ui.WARNING;
            default -> ui.MUTED;
        };
    }

    private String iconStatus(ReleaseDashboardState state) {
        return switch (state.iconStatus) {
            case "ready" -> "已是最新";
            case "cached" -> "使用本地图标库";
            case "updating" -> "正在更新";
            case "update_failed" -> "更新失败";
            case "interrupted" -> "更新中断";
            default -> "尚未更新";
        };
    }

    private void library(ReleaseDashboardState state, LinearLayout content) {
        String proxy=NotificationIconCatalog.proxy(activity);
        String route=switch(proxy){case "" -> "GitHub 直连";case "https://gh-proxy.com" -> "gh-proxy.com";
            case "https://gh-proxy.org" -> "gh-proxy.org";default -> "自定义代理";};
        Runnable refresh = () -> {
            boolean ok=NotificationIconCatalog.forceRefresh(activity);
            ServiceEventLog.record(activity,ok ? "UI_ICON_REFRESH_REQUESTED" : "UI_ICON_REFRESH_REJECTED");
            host.toast(ok ? "正在后台更新图标库" : "更新过于频繁或正在进行");
            host.render();
        };
        if (content == null) {
            var update = ConsoleForm.iconUpdate(iconStatus(state), state, refresh);
            var proxyChoice = ConsoleForm.iconProxy(route, () -> {
                host.toast("下载线路已保存，点击更新图标库生效");
                host.render();
            });
            form(null, false, ConsoleForm.block("", update, proxyChoice));
            return;
        }
        var summary=ConsoleForm.block("",ConsoleForm.field("更新状态",iconStatus(state)),
                ConsoleForm.button("更新图标库",!"updating".equals(state.iconStatus),refresh));
        var routeCell=ConsoleForm.link("下载线路",route,true,host::openIconProxy);
        var success=ConsoleForm.field("上次成功",ReleaseUi.date(state.iconLastSuccess));
        var attempt=ConsoleForm.field("上次尝试",ReleaseUi.date(state.iconLastAttempt));
        form(content,false,summary,ConsoleForm.block("",routeCell,
                ConsoleForm.section("更新记录"),success,attempt));
    }

    private LinearLayout advancedCard() {
        var card = ui.card();
        card.setPadding(ui.dp(18), 0, ui.dp(18), 0);
        return card;
    }

    private void advanced(ReleaseDashboardState state, LinearLayout content) {
        composeAdvanced=createAdvancedPresenter();
        content.addView(composeAdvanced.getView(),ui.matchWrap());
        bindAdvanced(state);
    }
    private ConsoleAdvanced createAdvancedPresenter(){
        return new ConsoleAdvanced(activity,selection -> {
            if (page != Page.ADVANCED) return "页面已关闭";
            try { ReleaseSetup.selectRegion(activity,selection); host.render(); return null; }
            catch (IllegalStateException ex) {
                var message="SETUP_RUNNING".equals(ex.getMessage())?"正在登记设备，请稍后再试":"无法保存推送区域";
                host.toast(message); return message;
            }
        },checked -> host.requestDelegation(null,checked),this::chooseModel,() -> {if(moduleAvailable())host.openZygisk();});
    }

    private void bindAdvanced(ReleaseDashboardState state) {
        var module = zygisk.moduleState(activity,host::render);
        var config = module.configuration();
        composeAdvanced.show(new ConsoleAdvanced.State(ServiceRegion.selection(activity),state.delegationEnabled,
            state.delegationEnabled || state.delegationRevoking ? state.delegationSummary : "",module.available(),
            config==null?"":config.model().label,config==null?"":config.targetCount(),
            module.pending(),module.detail()));
    }

    private void advancedRows(ReleaseDashboardState state, LinearLayout remainder) {
        var module = zygisk.moduleState(activity,host::render);
        var config = module.configuration();
        var model = config == null ? null : config.model();
        String cachedTargets = config == null ? null : config.targetCount();
        var values = java.util.Arrays.asList(state.delegationEnabled, state.delegationRevoking,
                state.delegationSummary, module, cachedTargets);
        if (remainder.getChildCount() > 0 && values.equals(advancedRemainderValues)) return;
        advancedRemainderValues = values;
        remainder.removeAllViews();
        var delegation = advancedCard();
        var row = ui.horizontal();
        row.setMinimumHeight(ui.dp(66));
        row.addView(ui.settingTitle("通知委托"));
        row.addView(ui.gap(8));
        var root = ui.badge("Root", ui.RULE, ui.MUTED);
        root.setPadding(ui.dp(6), ui.dp(3), ui.dp(6), ui.dp(3));
        root.setBackground(ui.round(ui.RULE, ui.dp(6), 0, 0));
        row.addView(root);
        row.addView(ui.gap(0), new LinearLayout.LayoutParams(0, 0, 1));
        var delegationToggle = ui.settingsToggle("通知委托（Root）", state.delegationEnabled,
                android.os.Build.VERSION.SDK_INT >= 29, host::requestDelegation);
        // Keep operational status available to accessibility services and diagnostics.
        if (state.delegationEnabled || state.delegationRevoking)
            delegationToggle.setStateDescription(state.delegationSummary);
        row.addView(delegationToggle);
        delegation.addView(row, ui.matchWrap());
        var description = ui.body(activity.getString(R.string.release_notification_delegation_description), 12, 0);
        description.setPadding(0, 0, 0, ui.dp(12));
        delegation.addView(description, ui.matchWrap());
        remainder.addView(delegation, ui.matchWrap());
        remainder.addView(ui.gap(12));

        var heading = settingsGroupHeading("Zygisk 辅助模块");
        heading.setAccessibilityHeading(true);
        remainder.addView(heading, ui.matchWrap());
        var zygisk = advancedCard();
        var modelRow = link("伪装机型", null, model == null ? null : model.label, ui.MUTED, this::chooseModel);
        applyModuleAvailability(modelRow,module);
        zygisk.addView(modelRow, ui.matchWrap());
        zygisk.addView(ui.divider());
        var targets = link("Zygisk 目标应用", null, cachedTargets,
                ui.MUTED, () -> {
                    if (moduleAvailable()) host.openZygisk();
                });
        applyModuleAvailability(targets,module);
        targets.setMinimumHeight(ui.dp(66));
        zygisk.addView(targets, ui.matchWrap());
        remainder.addView(zygisk, ui.matchWrap());
    }

    private boolean moduleAvailable() {
        return zygisk.available();
    }

    private void applyModuleAvailability(View row, ReleaseZygisk.ModuleState module) {
        boolean available = module.available();
        row.setEnabled(available);
        row.setAlpha(available ? 1f : .5f);
        if (!available) row.setStateDescription(module.pending() ? "检查中…" : module.detail());
    }

    private LinearLayout regionControl() {
        regionSection = ui.vertical();
        var trailing = ui.horizontal();
        regionValue = ui.text("", 12, ui.MUTED, ui.regular);
        trailing.addView(regionValue);
        trailing.addView(ui.gap(6));
        regionChevron = new ImageView(activity);
        regionChevron.setImageResource(R.drawable.ic_expand_more);
        regionChevron.setColorFilter(ui.MUTED);
        trailing.addView(regionChevron, new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)));
        trailing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        regionToggle = ui.settingRow("推送区域", null, trailing, false);
        regionToggle.setMinimumHeight(ui.dp(56));
        regionToggle.setFocusable(true);
        regionToggle.setOnClickListener(view -> {
            if (page != Page.ADVANCED || view != regionToggle) return;
            if (regionExpanded) {
                clearRegionDraft();
            } else {
                regionExpanded = true;
                regionBaseline = ServiceRegion.selection(activity);
                regionDraft = regionBaseline;
            }
            renderRegionBody(true);
        });
        regionSection.addView(regionToggle, ui.matchWrap());
        var arrow = regionChevron;
        regionBody = new RegionReveal(activity, value -> arrow.setRotation(180f * value));
        regionSection.addView(regionBody, ui.matchWrap());
        buildRegionOptions();
        renderRegionBody(false);
        return regionSection;
    }

    private void clearRegionDraft() {
        regionExpanded = false;
        regionDraft = null;
        regionBaseline = null;
        regionError = null;
    }

    void finishRegionMotion() {
        if (regionBody != null) regionBody.finishMotion();
        if (regionFooter != null) regionFooter.finishMotion();
        if (regionOptions != null) {
            for (int i = 0; i < regionOptions.getChildCount(); i++)
                ((RegionTile) regionOptions.getChildAt(i)).finishMotion();
        }
    }

    void discardRegionPicker() {
        finishRegionMotion();
        clearRegionDraft();
        regionSection = null;
        regionBody = null;
        regionFooter = null;
        regionOptions = null;
        regionErrorView = null;
        regionToggle = null;
        regionValue = null;
        regionChevron = null;
        composeAdvanced = null;
        advancedRemainder = null;
        advancedRemainderValues = java.util.List.of();
        homeContent = null;
        renderedHomeValues = null;
    }

    /** Preserve the picker, in-flight motion and accessibility focus through the periodic refresh. */
    boolean refreshRegion(ReleaseDashboardState state, LinearLayout content) {
        if (page!=Page.ADVANCED || composeAdvanced==null || composeAdvanced.getView().getParent()!=content) return false;
        bindAdvanced(state);
        return true;
    }

    private void updateRegionHeader() {
        var current = ServiceRegion.selection(activity);
        if (!current.label.contentEquals(regionValue.getText())) regionValue.setText(current.label);
        var description = "推送区域，" + current.label;
        if (!description.contentEquals(regionToggle.getContentDescription() == null
                ? "" : regionToggle.getContentDescription()))
            regionToggle.setContentDescription(description);
        var state = regionExpanded ? "已展开" : "已折叠";
        if (!state.contentEquals(regionToggle.getStateDescription() == null
                ? "" : regionToggle.getStateDescription()))
            regionToggle.setStateDescription(state);
    }

    private void renderRegionBody(boolean animate) {
        updateRegionHeader();
        if (regionExpanded) {
            syncingRegion = true;
            try {
                for (int i = 0; i < regionOptions.getChildCount(); i++) {
                    var row = (RegionTile) regionOptions.getChildAt(i);
                    if (row.getTag() == regionDraft) {
                        regionOptions.check(row.getId());
                        break;
                    }
                }
            } finally {
                syncingRegion = false;
            }
            renderRegionFooter(false);
        } else if (regionBody.hasFocus()) {
            regionToggle.requestFocus();
        }
        regionBody.reveal(regionExpanded, animate);
    }

    private void buildRegionOptions() {
        var viewport = new HorizontalScrollView(activity);
        viewport.setFillViewport(true);
        viewport.setHorizontalScrollBarEnabled(false);
        var options = new RadioGroup(activity);
        regionOptions = options;
        options.setOrientation(LinearLayout.HORIZONTAL);
        options.setGravity(Gravity.CENTER_VERTICAL);
        options.setBaselineAligned(false);
        var labels = new android.text.TextPaint();
        labels.setTypeface(ui.medium);
        labels.setTextSize(android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, 13.5f, activity.getResources().getDisplayMetrics()));
        int tileWidth = ui.dp(76);
        for (var region : ServiceRegion.Selection.values()) {
            tileWidth = Math.max(tileWidth,
                    (int) Math.ceil(labels.measureText(region.label)) + ui.dp(18));
        }
        int[] checked = {android.R.attr.state_checked};
        int[] normal = {};
        var ink = new ColorStateList(new int[][]{checked, normal}, new int[]{ui.INK, ui.INK_SOFT});
        for (var region : ServiceRegion.Selection.values()) {
            var row = new RegionTile(activity);
            row.setId(View.generateViewId());
            row.setTag(region);
            row.setText(region.label);
            row.setTextSize(13.5f);
            row.setTextColor(ink);
            row.setTypeface(ui.medium);
            row.setGravity(Gravity.CENTER);
            row.setIncludeFontPadding(false);
            row.setMinHeight(ui.dp(86));
            row.setMinWidth(tileWidth);
            row.setMinimumWidth(tileWidth);
            row.setButtonDrawable((Drawable) null);

            var icon = activity.getDrawable(regionIcon(region)).mutate();
            if (region == ServiceRegion.Selection.AUTOMATIC || region == ServiceRegion.Selection.OVERSEAS)
                icon.setTint(ui.INK_SOFT);
            icon.setBounds(0, 0, ui.dp(42), ui.dp(28));
            row.setCompoundDrawablesRelative(null, icon, null, null);
            row.setCompoundDrawablePadding(ui.dp(8));

            var base = ui.round(ui.STONE_SUNK, ui.dp(14), Color.TRANSPARENT, 0);
            var check = activity.getDrawable(R.drawable.ic_region_check).mutate();
            check.setTint(ui.ACCENT);
            var checkedSurface = new LayerDrawable(new Drawable[]{
                    ui.round(ui.RAISED, ui.dp(14), ui.ACCENT, ui.dp(1)), check});
            checkedSurface.setPaddingMode(LayerDrawable.PADDING_MODE_STACK);
            checkedSurface.setLayerGravity(1, Gravity.TOP | Gravity.END);
            checkedSurface.setLayerSize(1, ui.dp(13), ui.dp(13));
            checkedSurface.setLayerInsetEnd(1, ui.dp(5));
            checkedSurface.setLayerInsetTop(1, ui.dp(5));
            row.setSelectionSurface(base, checkedSurface, ui);
            row.setPaddingRelative(ui.dp(8), ui.dp(16), ui.dp(8), ui.dp(10));
            row.setOnCheckedChangeListener((button, isChecked) ->
                    row.showChecked(isChecked, regionExpanded && !syncingRegion));

            var params = new RadioGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            if (options.getChildCount() > 0) params.setMarginStart(ui.dp(6));
            options.addView(row, params);
        }
        viewport.addView(options, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        regionBody.addView(viewport, ui.matchWrap());
        regionFooter = new RegionReveal(activity, null);
        buildRegionFooter(regionFooter);
        regionBody.addView(regionFooter, ui.matchWrap());
        regionBody.addView(ui.gap(12));
        regionFooter.reveal(false, false);
        options.setOnCheckedChangeListener((group, id) -> {
            if (syncingRegion || !regionExpanded || page != Page.ADVANCED || group != regionOptions) return;
            var row = group.findViewById(id);
            if (row == null) return;
            regionDraft = (ServiceRegion.Selection) row.getTag();
            regionError = null;
            renderRegionFooter(true);
        });
    }

    static int regionIcon(ServiceRegion.Selection region) {
        return switch (region) {
            case AUTOMATIC -> R.drawable.ic_region_automatic;
            case CHINA -> R.drawable.ic_region_china;
            case OVERSEAS -> R.drawable.ic_region_overseas;
            case EUROPE -> R.drawable.ic_region_europe;
        };
    }

    private void buildRegionFooter(LinearLayout footer) {
        regionErrorView = ui.muted("");
        regionErrorView.setTextColor(ui.NEGATIVE);
        regionErrorView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        regionErrorView.setPadding(0, ui.dp(6), 0, 0);
        regionErrorView.setVisibility(View.GONE);
        footer.addView(regionErrorView, ui.matchWrap());
        footer.addView(ui.gap(10));
        var cancel = ui.textButton("取消");
        cancel.setTextColor(ui.MUTED);
        cancel.setOnClickListener(view -> {
            if (!regionExpanded || page != Page.ADVANCED || footer != regionFooter
                    || regionDraft == regionBaseline) return;
            clearRegionDraft();
            renderRegionBody(true);
        });
        var save = ui.button("保存", true);
        save.setOnClickListener(view -> {
            if (!regionExpanded || page != Page.ADVANCED || footer != regionFooter
                    || regionDraft == null || regionDraft == regionBaseline) return;
            try {
                ReleaseSetup.selectRegion(activity, regionDraft);
                clearRegionDraft();
                renderRegionBody(true);
                host.render();
            } catch (IllegalStateException failure) {
                regionError = "SETUP_RUNNING".equals(failure.getMessage())
                        ? "正在登记设备，请稍后再试" : "无法保存推送区域";
                host.toast(regionError);
                renderRegionFooter(true);
            }
        });
        var actions = ui.horizontal();
        actions.addView(cancel, ui.weight(1));
        actions.addView(ui.gap(10));
        actions.addView(save, ui.weight(1));
        footer.addView(actions, ui.matchWrap());
    }

    private void renderRegionFooter(boolean animate) {
        boolean dirty = regionDraft != regionBaseline;
        if (regionError != null) regionErrorView.setText(regionError);
        regionErrorView.setVisibility(dirty && regionError != null ? View.VISIBLE : View.GONE);
        if (!dirty && regionFooter.hasFocus()) {
            var selected = regionOptions.findViewById(regionOptions.getCheckedRadioButtonId());
            if (selected != null) selected.requestFocus();
        }
        regionFooter.reveal(dirty, animate);
    }

    private static boolean regionMotionEnabled(View view) {
        return view.isAttachedToWindow() && ReleaseUi.motionEnabled(view.getContext())
                && ValueAnimator.areAnimatorsEnabled();
    }

    /** Measure the natural content at the current width, revealing only a fraction of its height. */
    private static final class RegionReveal extends LinearLayout {
        private static final int DURATION_MS = 220;
        private final java.util.function.Consumer<Float> progress;
        private boolean expanded;
        private float fraction;
        private ValueAnimator animator;

        RegionReveal(Context context, java.util.function.Consumer<Float> progress) {
            super(context);
            this.progress = progress;
            setOrientation(VERTICAL);
            setVisibility(GONE);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        }

        void reveal(boolean show, boolean animate) {
            if (expanded == show && animate &&
                    (animator != null || fraction == (show ? 1f : 0f))) return;
            expanded = show;
            setImportantForAccessibility(show ? IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    : IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            setDescendantFocusability(show ? FOCUS_AFTER_DESCENDANTS : FOCUS_BLOCK_DESCENDANTS);
            cancelMotion();
            float target = show ? 1f : 0f;
            if (!animate || !regionMotionEnabled(this) || fraction == target) {
                applyFraction(target);
                setVisibility(show ? VISIBLE : GONE);
                return;
            }
            setVisibility(VISIBLE);
            var motion = ValueAnimator.ofFloat(fraction, target);
            animator = motion;
            motion.setDuration(Math.max(1L, Math.round(DURATION_MS * Math.abs(target - fraction))));
            motion.setInterpolator(ReleaseUi.STANDARD_EASING);
            motion.addUpdateListener(value -> applyFraction((float) value.getAnimatedValue()));
            motion.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator value) {
                    if (animator != motion) return;
                    animator = null;
                    applyFraction(target);
                    setVisibility(expanded ? VISIBLE : GONE);
                }
            });
            motion.start();
        }

        private void applyFraction(float value) {
            if (progress != null) progress.accept(value);
            if (Float.compare(fraction, value) == 0) return;
            fraction = value;
            setAlpha(Math.min(1f, fraction * 2f));
            requestLayout();
        }

        private void cancelMotion() {
            if (animator == null) return;
            var motion = animator;
            animator = null;
            motion.removeAllListeners();
            motion.removeAllUpdateListeners();
            motion.cancel();
        }

        void finishMotion() {
            cancelMotion();
            applyFraction(expanded ? 1f : 0f);
            setVisibility(expanded ? VISIBLE : GONE);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, heightSpec);
            if (fraction < 1f)
                setMeasuredDimension(getMeasuredWidthAndState(), Math.round(getMeasuredHeight() * fraction));
        }

        @Override protected void dispatchDraw(android.graphics.Canvas canvas) {
            int saved = canvas.save();
            canvas.clipRect(0, 0, getWidth(), getHeight());
            super.dispatchDraw(canvas);
            canvas.restoreToCount(saved);
        }

        @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
            return expanded && super.dispatchTouchEvent(event);
        }

        @Override protected void onDetachedFromWindow() {
            finishMotion();
            super.onDetachedFromWindow();
        }
    }

    private static final class RegionTile extends RadioButton {
        private Drawable selection;
        private ValueAnimator animator;

        RegionTile(Context context) {
            super(context);
        }

        void setSelectionSurface(Drawable base, Drawable selected, ReleaseUi ui) {
            selection = selected;
            selection.setAlpha(0);
            var surface = new LayerDrawable(new Drawable[]{base, selected});
            surface.setPaddingMode(LayerDrawable.PADDING_MODE_STACK);
            setBackground(new RippleDrawable(ColorStateList.valueOf(ui.STONE_EDGE), surface,
                    ui.round(Color.WHITE, ui.dp(14), Color.TRANSPARENT, 0)));
        }

        void showChecked(boolean checked, boolean animate) {
            cancelMotion();
            int target = checked ? 255 : 0;
            if (!animate || !regionMotionEnabled(this) || selection.getAlpha() == target) {
                selection.setAlpha(target);
                return;
            }
            var motion = ValueAnimator.ofInt(selection.getAlpha(), target);
            animator = motion;
            motion.setDuration(150);
            motion.setInterpolator(ReleaseUi.STANDARD_EASING);
            motion.addUpdateListener(value -> selection.setAlpha((int) value.getAnimatedValue()));
            motion.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator value) {
                    if (animator == motion) animator = null;
                }
            });
            motion.start();
        }

        private void cancelMotion() {
            if (animator == null) return;
            var motion = animator;
            animator = null;
            motion.removeAllListeners();
            motion.removeAllUpdateListeners();
            motion.cancel();
        }

        void finishMotion() {
            cancelMotion();
            if (selection != null) selection.setAlpha(isChecked() ? 255 : 0);
        }

        @Override protected void onDetachedFromWindow() {
            finishMotion();
            super.onDetachedFromWindow();
        }
    }

    private void chooseModel() {
        var detected = zygisk.moduleState(activity,host::render);
        if (!detected.available()) return;
        var model = detected.configuration().model();
        var surface = ReleaseDialog.create(activity, ui, "伪装机型", null, true);
        var choices = new RadioGroup(activity);
        choices.setOrientation(LinearLayout.VERTICAL);
        for (var candidate : ZygiskTargetManager.Model.values()) {
            var choice = new RadioButton(activity);
            choice.setId(View.generateViewId());
            choice.setTag(candidate);
            choice.setText(candidate.label);
            choice.setTextSize(15);
            choice.setTypeface(ui.medium);
            choice.setTextColor(ui.INK);
            choice.setButtonDrawable((Drawable) null);
            choice.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            choice.setMinHeight(ui.dp(56));
            choice.setPaddingRelative(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10));
            choice.setBackground(choiceSurface());
            var params = new RadioGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            if (choices.getChildCount() > 0) params.topMargin = ui.dp(8);
            choices.addView(choice, params);
            if (candidate == model) {
                choices.check(choice.getId());
                var check = activity.getDrawable(R.drawable.ic_region_check).mutate();
                check.setTint(ui.ACCENT);
                check.setBounds(0, 0, ui.dp(18), ui.dp(18));
                choice.setCompoundDrawablesRelative(null, null, check, null);
                choice.setCompoundDrawablePadding(ui.dp(10));
            }
            choice.setOnClickListener(view -> {
                surface.dialog.dismiss();
                var current = zygisk.moduleState(activity,host::render);
                if (!current.available() || candidate == current.configuration().model()) return;
                zygisk.updateModel(activity,candidate,host::render);
            });
        }
        var scroll = new android.widget.ScrollView(activity) {
            @Override protected void onMeasure(int width, int height) {
                int available = Math.max(ui.dp(100), activity.getResources().getDisplayMetrics().heightPixels
                        - ui.dp(240));
                super.onMeasure(width, View.MeasureSpec.makeMeasureSpec(
                        Math.min(View.MeasureSpec.getMode(height) == View.MeasureSpec.UNSPECIFIED
                                ? available : View.MeasureSpec.getSize(height), available), View.MeasureSpec.AT_MOST));
            }
        };
        scroll.addView(choices, new android.widget.ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        surface.card.addView(scroll, ui.matchWrap());
        surface.card.addView(ui.gap(14));
        var cancel = ui.button("取消", false);
        cancel.setOnClickListener(view -> surface.dialog.dismiss());
        surface.card.addView(cancel, ui.matchWrap());
        surface.present();
    }

    private void about(LinearLayout content) {
        String project="walkonbothsides/OPush";
        var credits = java.util.List.of(
                githubCell("COUI",null,"suqi8/coui"),
                githubCell("MiPushFramework",null,"NihilityT/MiPushFramework"),
                githubCell("magisk317/MiPushFramework",null,"magisk317/MiPushFramework"),
                githubCell("Mangi-11",null,"Mangi-11"),githubCell("HMSPush",null,"fei-ke/HMSPush"),
                githubCell("Android Notification Icon Project (ANIP)","Android 通知图标适配计划","BetterAndroid/android-notification-icon-project"),
                githubCell("toorux","应用图标设计规划","toorux?tab=repositories"),
                githubCell("Material Components for Android",null,"material-components/material-components-android"),
                githubCell("Geist",null,"vercel/geist-font"),
                externalCell("OPPO Sans",null,"https://www.coloros.com/article/A00000074/"));
        var sortedCredits = credits.stream()
                .sorted(java.util.Comparator.comparing(ConsoleForm.Cell::getName, String.CASE_INSENSITIVE_ORDER))
                .toArray(ConsoleForm.Cell[]::new);
        form(content,true,ConsoleForm.block("",ConsoleForm.field("版本",BuildConfig.VERSION_NAME),
                ConsoleForm.field("兼容 SDK 版本",BuildConfig.MCS_VERSION_NAME+" · "+BuildConfig.MCS_VERSION_CODE),
                githubCell("项目主页",project,project)),
                ConsoleForm.block("致谢",sortedCredits));
    }
    private ConsoleForm.Cell githubCell(String title,String description,String path) {
        return externalCell(title,description,"https://github.com/"+path);
    }
    private ConsoleForm.Cell externalCell(String title,String description,String url) {
        return ConsoleForm.external(title,description,()->{
            try {activity.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}
            catch(ActivityNotFoundException|SecurityException e){host.toast("无法打开链接");}
        });
    }

    private void addGithubLink(LinearLayout group, String title, String description, String path) {
        if (group.getChildCount() > 0) group.addView(ui.divider());
        var arrow = new ImageView(activity);
        arrow.setImageResource(R.drawable.ic_arrow_back);
        arrow.setRotation(135f);
        arrow.setColorFilter(ui.MUTED);
        var row = ui.settingRow(title, description, arrow, false);
        row.setMinimumHeight(ui.dp(56));
        row.setPadding(0, ui.dp(12), 0, ui.dp(12));
        row.setFocusable(true);
        row.setContentDescription(description == null ? title : title + "，" + description);
        row.setOnClickListener(view -> {
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/" + path)));
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                host.toast("无法打开链接");
            }
        });
        group.addView(row);
    }

    private LinearLayout link(String title, String description, String value, int color,
            Runnable action) {
        var trailing = ui.horizontal();
        trailing.setBaselineAligned(false);
        if (value != null) {
            trailing.addView(ui.text(value, 12, color, ui.regular));
            trailing.addView(ui.gap(6));
        }
        var arrow = new ImageView(activity);
        arrow.setImageResource(R.drawable.ic_expand_more);
        arrow.setColorFilter(ui.MUTED);
        arrow.setRotation(-90f);
        trailing.addView(arrow, new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)));
        trailing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        var row = ui.settingRow(title, description, trailing, false);
        row.setMinimumHeight(ui.dp(56));
        row.setContentDescription(title + (description == null ? "" : "，" + description)
                + (value == null ? "" : "，" + value));
        row.setFocusable(true);
        row.setOnClickListener(view -> action.run());
        return row;
    }

    private LinearLayout switchRow(String title, String description, boolean checked,
            boolean enabled, CompoundButton.OnCheckedChangeListener listener) {
        return switchRow(title, description, checked, enabled, true, listener);
    }

    private LinearLayout switchRow(String title, String description, boolean checked,
            boolean enabled, boolean rowClickable,
            CompoundButton.OnCheckedChangeListener listener) {
        var row = ui.switchSettingRow(title, description, checked, enabled, rowClickable, listener);
        row.setMinimumHeight(ui.dp(56));
        return row;
    }
}
