package com.coloros.mcs;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;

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

    private LinearLayout homeContent;
    private HomeValues renderedHomeValues;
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

    int savedUpdateUi() { return updateDialog.savedUiMode(); }

    void restoreUpdateUi(int mode) { updateDialog.restoreUi(mode); }

    void leaveUpdatePage() { updateDialog.detach(); }

    void leaveForwardingPage() {
        if (composeForwarding != null) { composeForwarding.clear(); composeForwarding = null; }
        forwarding.clear();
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
                ConsoleForm.block("扩展权限",
                        ConsoleForm.link("Root 权限",status,!checkingRoot,this::checkRootAccess),
                        ConsoleForm.shizuku()));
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

    private boolean moduleAvailable() {
        return zygisk.available();
    }

    void discardRegionPicker() {
        composeAdvanced = null;
        homeContent = null;
        renderedHomeValues = null;
    }

    /** Preserve the picker, in-flight motion and accessibility focus through the periodic refresh. */
    boolean refreshRegion(ReleaseDashboardState state, LinearLayout content) {
        if (page!=Page.ADVANCED || composeAdvanced==null || composeAdvanced.getView().getParent()!=content) return false;
        bindAdvanced(state);
        return true;
    }

    static int regionIcon(ServiceRegion.Selection region) {
        return switch (region) {
            case AUTOMATIC -> R.drawable.ic_region_automatic;
            case CHINA -> R.drawable.ic_region_china;
            case OVERSEAS -> R.drawable.ic_region_overseas;
            case EUROPE -> R.drawable.ic_region_europe;
        };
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
