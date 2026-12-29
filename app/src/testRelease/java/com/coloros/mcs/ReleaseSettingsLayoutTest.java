package com.coloros.mcs;

import static org.junit.Assert.*;

import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.TextView;
import java.util.function.Predicate;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "zh-rCN-w450dp-h800dp-notnight")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
public class ReleaseSettingsLayoutTest {
    // These legacy layout and motion assertions exercise the explicitly selected Classic style.
    @org.junit.Before public void selectClassicStyle() {
        ReleaseAppearance.setStyle(org.robolectric.RuntimeEnvironment.getApplication(), ReleaseAppearance.Style.CLASSIC);
    }

    @org.junit.Rule public final LegacySettingsClock clock=new LegacySettingsClock();
    private void sync(){ settleMotion();clock.awaitComposition(); }
    private void show(View root,String... labels){sync();for(var l:labels)assertTrue("Missing: "+l,ConsoleSemantics.has(root,l));}
    private void hide(View root,String... labels){sync();for(var l:labels)assertFalse("Unexpected: "+l,ConsoleSemantics.has(root,l));}
    private void go(View root,String... labels){for(var l:labels){sync();open(root,l);sync();}}
    private void select(View root,String label){sync();assertTrue(label,LegacySettingsProbe.clickRadio(root,label));sync();assertEquals(Boolean.TRUE,LegacySettingsProbe.selected(root,label));}
    private void order(View root,String... labels){float top=Float.NEGATIVE_INFINITY;for(var l:labels){var b=LegacySettingsProbe.bounds(root,l);assertTrue(l+" order",b.top>=top);top=b.top;}}
    @Test public void categoriesKeepControlsOnTheirOwnPages() {
        var controller=Robolectric.buildActivity(ReleaseActivity.class);
        var activity=controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab",3).commit();
        controller.setup();
        try{
            var root=activity.getWindow().getDecorView();
            show(root,"设置","设备与权限","外观",NotificationIconCatalog.mode(activity).label);
            hide(root,BuildConfig.VERSION_NAME,"更新图标库","通知委托");
            assertEquals(1,count(root,"推送服务"));
            go(root,"设备与权限");
            show(root,"服务必需","基础权限","扩展权限","Root 权限","未检查","电池优化","通知权限");
            order(root,"Root 权限","Shizuku 权限");
            hide(root,"推送服务","通知委托","点击通知解冻应用");
            float headingSize=LegacySettingsProbe.textSize(root,"扩展权限");
            long headingColor=LegacySettingsProbe.textColor(root,"扩展权限");
            int headingWeight=LegacySettingsProbe.textWeight(root,"扩展权限");
            float formTolerance=activity.getResources().getDisplayMetrics().density*2;
            assertEquals(LegacySettingsProbe.bounds(root,"设备登记").left,LegacySettingsProbe.bounds(root,"服务必需").left,formTolerance);
            assertEquals(LegacySettingsProbe.bounds(root,"通知权限").left,LegacySettingsProbe.bounds(root,"基础权限").left,formTolerance);
            assertEquals(LegacySettingsProbe.bounds(root,"Root 权限").left,LegacySettingsProbe.bounds(root,"扩展权限").left,formTolerance);
            assertEquals(17f,LegacySettingsProbe.textSize(root,"Root 权限"),.01f);
            assertEquals(15f,LegacySettingsProbe.textSize(root,"未检查"),.01f);
            go(root,"设备登记");show(root,"连接区域");
            activity.onBackPressed();show(root,"通知权限");
            activity.onBackPressed();go(root,"高级设置");
            show(root,"通知委托","Root","点击通知解冻应用","Zygisk 目标应用");assertAdvancedGroups(root);
            hide(root,"Shizuku 权限");
            assertEquals(headingSize,LegacySettingsProbe.textSize(root,"Zygisk 辅助模块"),.01f);
            assertEquals(headingColor,LegacySettingsProbe.textColor(root,"Zygisk 辅助模块"));
            assertEquals(headingWeight,LegacySettingsProbe.textWeight(root,"Zygisk 辅助模块"));
            float itemLeft=LegacySettingsProbe.bounds(root,"伪装机型").left;
            float tolerance=activity.getResources().getDisplayMetrics().density*2;
            assertEquals(itemLeft,LegacySettingsProbe.bounds(root,"Zygisk 辅助模块").left,tolerance);
            assertEquals(itemLeft,LegacySettingsProbe.bounds(root,"通知委托").left,tolerance);
            assertModuleRows(root,false);hide(root,"重新配置");
            activity.onBackPressed();go(root,"关于");
            show(root,"OPush","版本","兼容 SDK 版本",BuildConfig.VERSION_NAME,"致谢","Android 通知图标适配计划","应用图标设计规划");
            assertTrue(LegacySettingsProbe.textSize(root,BuildConfig.VERSION_NAME)<LegacySettingsProbe.textSize(root,"版本"));
            assertEquals(LegacySettingsProbe.bounds(root,"版本").left,LegacySettingsProbe.bounds(root,"致谢").left,formTolerance);
            assertEquals(LegacySettingsProbe.bounds(root,"版本").left,LegacySettingsProbe.bounds(root,"Android 通知图标适配计划").left,formTolerance);
            assertEquals(17f,LegacySettingsProbe.textSize(root,"版本"),.01f);
            assertEquals(17f,LegacySettingsProbe.textSize(root,"项目主页"),.01f);
            assertEquals(15f,LegacySettingsProbe.textSize(root,BuildConfig.VERSION_NAME),.01f);
            assertEquals(13f,LegacySettingsProbe.textSize(root,"Android 通知图标适配计划"),.01f);
            assertNotEquals(LegacySettingsProbe.textColor(root,"版本"),LegacySettingsProbe.textColor(root,BuildConfig.VERSION_NAME));
            assertTrue(LegacySettingsProbe.textWeight(root,BuildConfig.VERSION_NAME)<700);
            var brand=LegacySettingsProbe.bounds(root,"OPush");
            assertEquals(root.getWidth()/2f,brand.centerX(),activity.getResources().getDisplayMetrics().density*3);
            assertGithubLink(activity,root,"项目主页","walkonbothsides/OPush");
            assertGithubLink(activity,root,"MiPushFramework","NihilityT/MiPushFramework");
            assertGithubLink(activity,root,"magisk317/MiPushFramework","magisk317/MiPushFramework");
            assertGithubLink(activity,root,"Mangi-11","Mangi-11");
            assertGithubLink(activity,root,"HMSPush","fei-ke/HMSPush");
            assertGithubLink(activity,root,"Android Notification Icon Project (ANIP)","BetterAndroid/android-notification-icon-project");
            assertGithubLink(activity,root,"toorux","toorux?tab=repositories");
            assertGithubLink(activity,root,"Material Components for Android","material-components/material-components-android");
            assertGithubLink(activity,root,"Geist","vercel/geist-font");
            assertGithubLink(activity,root,"COUI","suqi8/coui");
            show(root,"OPPO Sans");
            hide(root,"NihilityT/MiPushFramework");
            order(root,"致谢","Android Notification Icon Project (ANIP)","COUI","Geist","HMSPush",
                    "magisk317/MiPushFramework","Mangi-11","Material Components for Android",
                    "MiPushFramework","OPPO Sans","toorux");
            hide(root,"界面字体","OPPO Sans 4.0");
            open(root,"OPPO Sans");
            var fontLink=org.robolectric.Shadows.shadowOf(activity).getNextStartedActivity();
            assertNotNull(fontLink);
            assertEquals(android.content.Intent.ACTION_VIEW,fontLink.getAction());
            assertEquals("https://www.coloros.com/article/A00000074/",fontLink.getDataString());
        }finally{controller.pause().stop().destroy();}
    }

    private static void assertAdvancedGroups(View root) {
        assertTrue(LegacySettingsProbe.heading(root,"Zygisk 辅助模块"));
        assertTrue(LegacySettingsProbe.closerGroup(root,"伪装机型","Zygisk 目标应用","通知委托"));
        assertTrue(LegacySettingsProbe.closerGroup(root,"伪装机型","Zygisk 目标应用","推送区域"));
        // Measured layout order and repeated semantics (not old View-card identity).
        float prev=Float.NEGATIVE_INFINITY;
        for(var label:new String[]{"推送区域","通知委托","Zygisk 辅助模块","伪装机型","Zygisk 目标应用"}){
            assertEquals(1,count(root,label));
            var box=LegacySettingsProbe.bounds(root,label);
            assertTrue(label,box.top>=prev);
            prev=box.top;
        }
    }

    static final class FakeZygiskModule implements ZygiskTargetManager.RootRunner {
        volatile String config = "# synthetic module\nprofile=oplus\nobserve=false\nspoof=on\n";
        volatile String failure;
        final java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger writes = new java.util.concurrent.atomic.AtomicInteger();

        @Override public String run(String script) throws ZygiskTargetManager.Failure {
            assertTrue(script.contains("opushProfiles=oplus,find_n6"));
            assertTrue(script.contains("$module/remove"));
            if (script.contains("cat ")) {
                reads.incrementAndGet();
                if (failure != null) throw new ZygiskTargetManager.Failure(failure, "测试模块不可用");
                return config;
            }
            if (failure != null) throw new ZygiskTargetManager.Failure(failure, "测试模块不可用");
            String start = "printf '%s' '";
            int from = script.indexOf(start);
            assertTrue(from >= 0);
            int to = script.indexOf("' > \"$tmp\"", from + start.length());
            assertTrue(to > from);
            config = script.substring(from + start.length(), to);
            writes.incrementAndGet();
            return "";
        }
    }

    static void useFakeZygiskModule(ReleaseActivity activity, FakeZygiskModule module) {
        org.robolectric.util.ReflectionHelpers.setField(activity, "moduleRoot", module);
    }

    static void awaitZygisk(ReleaseActivity activity) throws Exception {
        var worker = org.robolectric.util.ReflectionHelpers.<java.util.concurrent.ExecutorService>
                getField(activity, "zygiskWorker");
        worker.submit(() -> {}).get(10, java.util.concurrent.TimeUnit.SECONDS);
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
    }

    static View clickableRow(View root, String label) {
        View row = text(root, label);
        assertNotNull(row);
        while (!row.isClickable()) row = (View) row.getParent();
        return row;
    }

    private static void assertModuleRows(View root, boolean available) {
        for(var label:new String[]{"伪装机型","Zygisk 目标应用"}){
            assertTrue(label,ConsoleSemantics.has(root,label));
            assertEquals(label,available,ConsoleSemantics.enabled(root,label));
        }
    }

    @Test public void targetAndModelShareModuleDetectionAcrossRefreshAndStaleClick() throws Exception {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        var module = new FakeZygiskModule();
        module.failure = "MODULE_MISSING";
        useFakeZygiskModule(activity, module);
        controller.setup();
        var gate = new java.util.concurrent.CountDownLatch(1);
        var worker = org.robolectric.util.ReflectionHelpers.<java.util.concurrent.ExecutorService>
                getField(activity, "zygiskWorker");
        worker.submit(() -> {
            try { gate.await(10, java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        });
        try {
            var root = activity.getWindow().getDecorView();
            open(root, "高级设置");
            sync();
            assertAdvancedGroups(root);
            assertModuleRows(root, false);
            assertEquals("检查中…", LegacySettingsProbe.state(root, "Zygisk 目标应用"));
            var priorDialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            // Disabled rows must not react to a real pointer gesture even if a semantics action exists.
            var hit=LegacySettingsProbe.bounds(root,"Zygisk 目标应用");long t=android.os.SystemClock.uptimeMillis();
            var down=android.view.MotionEvent.obtain(t,t,android.view.MotionEvent.ACTION_DOWN,hit.centerX(),hit.centerY(),0);
            var up=android.view.MotionEvent.obtain(t,t+40,android.view.MotionEvent.ACTION_UP,hit.centerX(),hit.centerY(),0);
            activity.dispatchTouchEvent(down);activity.dispatchTouchEvent(up);down.recycle();up.recycle();sync();
            assertSame(priorDialog, org.robolectric.shadows.ShadowDialog.getLatestDialog());
            gate.countDown();
            awaitZygisk(activity);sync();
            assertModuleRows(root, false);
            assertEquals("测试模块不可用", LegacySettingsProbe.state(root, "Zygisk 目标应用"));
            int reads = module.reads.get();
            var zygisk = org.robolectric.util.ReflectionHelpers.<ReleaseZygisk>getField(activity, "zygisk");

            for (String failure : new String[]{"ROOT_DENIED", "MODULE_DISABLED", null}) {
                module.failure = failure;
                zygisk.invalidate();
                org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity, "render");
                awaitZygisk(activity);sync();
                assertModuleRows(root, failure == null);
                assertEquals(++reads, module.reads.get()); // one probe for both settings rows
                assertAdvancedGroups(root);
            }
            module.config = "profile=unknown\nspoof=on\n";
            zygisk.invalidate();
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity, "render");
            awaitZygisk(activity);sync();
            assertModuleRows(root, false);
            module.config = "profile=oplus\nspoof=on\n";
            zygisk.invalidate();
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity, "render");
            awaitZygisk(activity);sync();
            assertModuleRows(root, true);

            // Module disappears after the shared successful detection: the actual
            // editor read must fail closed rather than loading a local editable cache.
            module.failure = "MODULE_MISSING";
            ConsoleSemantics.click(root,"Zygisk 目标应用");sync();
            awaitZygisk(activity);sync();
            var dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertTrue(dialog.isShowing());
            var decor = dialog.getWindow().getDecorView();
            assertFalse(text(decor, "保存").isEnabled());
            assertNotNull(text(decor, "无法读取应用列表"));
            assertModuleRows(root, false);
            assertEquals(0, module.writes.get());
            text(decor, "取消").performClick();
        } finally {
            gate.countDown();
            controller.pause().stop().destroy();
        }
    }

    @Test public void groupedModelRowStillOpensModelChooserWhenAvailable() throws Exception {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        useFakeZygiskModule(activity, new FakeZygiskModule());
        controller.setup();
        try {
            var root = activity.getWindow().getDecorView();
            go(root,"高级设置");
            awaitZygisk(activity);sync();
            // The completion can arrive while the old page transition defers render.
            // Drain both the navigation and the module worker before asserting live rows.
            settleMotion();
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity, "render");
            awaitZygisk(activity);sync();
            var zygisk = org.robolectric.util.ReflectionHelpers.<ReleaseZygisk>getField(activity, "zygisk");
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity, "render");
            assertModuleRows(root, true);
            assertAdvancedGroups(root);
            go(root,"伪装机型");
            var dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertTrue(dialog.isShowing());
            assertFalse(dialog instanceof android.app.AlertDialog);
            var decor = dialog.getWindow().getDecorView();
            for (var candidate : ZygiskTargetManager.Model.values()) {
                var choice = (android.widget.RadioButton) text(decor, candidate.label);
                assertNotNull(candidate.label, choice);
                assertEquals(candidate == ZygiskTargetManager.Model.ONEPLUS, choice.isChecked());
                assertTrue(choice.createAccessibilityNodeInfo().isCheckable());
            }
            assertNotNull(text(decor, "取消"));
            text(decor, "取消").performClick(); // Never write a model profile.
            assertFalse(dialog.isShowing());
            assertEquals(ZygiskTargetManager.Model.ONEPLUS,
                    zygisk.moduleState(activity,()->{}).configuration().model());
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void iconPreviewModeAndLibraryStatusAreGroupedAndPreserveFocusOnRefresh() {
        var controller=Robolectric.buildActivity(ReleaseActivity.class);
        var activity=controller.get();activity.getPreferences(0).edit().putInt("release_console_tab",3).commit();
        NotificationIconCatalog.setMode(activity,NotificationIconCatalog.Mode.ORIGINAL);controller.setup();
        try{
            var root=activity.getWindow().getDecorView();go(root,"通知图标");
            show(root,"通知预览","ANIP 适配图标","预览其他应用","图标库");
            order(root,"通知预览","ANIP 适配图标","预览其他应用","图标库");
            assertTrue(LegacySettingsProbe.closerGroup(root,"通知预览","ANIP 适配图标","图标库"));
            assertTrue(LegacySettingsProbe.closerGroup(root,"通知预览","预览其他应用","图标库"));
            int anip=ConsoleSemantics.id(root,"ANIP 适配图标");
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity,"render");sync();
            assertEquals(anip,ConsoleSemantics.id(root,"ANIP 适配图标"));
            select(root,"ANIP 适配图标");assertEquals(NotificationIconCatalog.Mode.ANIP,NotificationIconCatalog.mode(activity));
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity,"render");sync();
            assertEquals(anip,ConsoleSemantics.id(root,"ANIP 适配图标"));
            assertEquals(Boolean.TRUE,LegacySettingsProbe.selected(root,"ANIP 适配图标"));
            show(root,"图标着色");order(root,"ANIP 适配图标","图标着色","预览其他应用");
            go(root,"图标库");show(root,"更新状态","下载线路","更新记录","更新图标库","上次成功","上次尝试");
            order(root,"更新状态","更新图标库","下载线路","更新记录","上次成功","上次尝试");
            assertTrue(LegacySettingsProbe.closerGroup(root,"更新状态","更新图标库","下载线路"));
            assertTrue(LegacySettingsProbe.closerGroup(root,"下载线路","上次成功","更新状态"));
            assertTrue(LegacySettingsProbe.closerGroup(root,"上次成功","上次尝试","更新状态"));
            var previous=NotificationIconCatalog.proxy(activity);
            go(root,"下载线路");var dialog=org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertTrue(dialog.isShowing());text(dialog.getWindow().getDecorView(),"取消").performClick();
            assertFalse(dialog.isShowing());assertEquals(previous,NotificationIconCatalog.proxy(activity));
            activity.onBackPressed();show(root,"通知预览");
        }finally{controller.pause().stop().destroy();}
    }

    @Test @Config(qualifiers = "w320dp-h568dp-night")
    public void appearanceAndIconLibraryWrapAtLargeFontOnSmallDarkScreen() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.6f);
        var controller=Robolectric.buildActivity(ReleaseActivity.class);
        var activity=controller.get();activity.getPreferences(0).edit().putInt("release_console_tab",3).commit();
        ReleaseAppearance.set(activity,ReleaseAppearance.Mode.SYSTEM);controller.setup();
        try{
            var root=activity.getWindow().getDecorView();go(root,"外观");
            show(root,"主题模式","自定义壁纸","选择照片");
            order(root,"主题模式","跟随系统","浅色","深色","自定义壁纸");
            assertTrue(LegacySettingsProbe.closerGroup(root,"主题模式","深色","自定义壁纸"));
            assertEquals(Boolean.TRUE,LegacySettingsProbe.selected(root,"跟随系统"));
            for(var mode:ReleaseAppearance.Mode.values()){
                LegacySettingsProbe.assertRadio(root,mode.label);
                var art=LegacySettingsProbe.tagBounds(root,"classic_theme_preview_"+mode.name());
                assertEquals(.86f,art.height()/art.width(),.02f);
                assertTrue(art.right<=LegacySettingsProbe.bounds(root,mode.label).left);
            }
            activity.onBackPressed();go(root,"通知图标");show(root,"刚刚");
            var time=LegacySettingsProbe.bounds(root,"刚刚");
            assertTrue(time.width()>0);assertEquals(1,LegacySettingsProbe.lineCount(root,"刚刚"));
            assertTrue(time.right<=root.getWidth()-10*activity.getResources().getDisplayMetrics().density);
            go(root,"图标库");show(root,"更新状态","下载线路","更新记录","上次成功","上次尝试");
            order(root,"更新状态","下载线路","更新记录","上次成功","上次尝试");
            assertTrue(LegacySettingsProbe.bounds(root,"更新图标库").height()>0);
            assertTrue(LegacySettingsProbe.bounds(root,"下载线路").width()>0);
        }finally{controller.pause().stop().destroy();org.robolectric.RuntimeEnvironment.setFontScale(1f);}
    }

    @Test public void aboutRestoresOriginalBrandAndSingleAcknowledgmentsCard() {
        var controller=Robolectric.buildActivity(ReleaseActivity.class);
        var activity=controller.get();activity.getPreferences(0).edit().putInt("release_console_tab",3).commit();controller.setup();
        try{
            var root=activity.getWindow().getDecorView();go(root,"关于");show(root,"OPush","版本","兼容 SDK 版本","项目主页","致谢","MiPushFramework","Geist","OPPO Sans");hide(root,"界面字体","OPPO Sans 4.0");
            hide(root,"设计与组件");
            assertTrue(LegacySettingsProbe.closerGroup(root,"版本","兼容 SDK 版本","Geist"));
            assertTrue(LegacySettingsProbe.closerGroup(root,"MiPushFramework","Geist","项目主页"));
            order(root,"OPush","版本","兼容 SDK 版本","项目主页","致谢","Geist","MiPushFramework","OPPO Sans");
            float dp=activity.getResources().getDisplayMetrics().density;
            assertEquals(root.getWidth()/2f,LegacySettingsProbe.bounds(root,"OPush").centerX(),3*dp);
            assertTrue(LegacySettingsProbe.bounds(root,"版本").top-LegacySettingsProbe.bounds(root,"OPush").bottom>=24*dp);
        }finally{controller.pause().stop().destroy();}
    }

    @Test @Config(qualifiers = "w450dp-h800dp-notnight")
    public void themePreviewTilesAreExclusiveAndPersistSelectionThroughTheSettingsEntry() {
        var controller=Robolectric.buildActivity(ReleaseActivity.class);
        var activity=controller.get();activity.getPreferences(0).edit().putInt("release_console_tab",3).commit();
        ReleaseAppearance.set(activity,ReleaseAppearance.Mode.SYSTEM);controller.setup();
        try{
            var root=activity.getWindow().getDecorView();go(root,"外观");
            assertEquals(Boolean.TRUE,LegacySettingsProbe.selected(root,"跟随系统"));
            var system=LegacySettingsProbe.actionBounds(root,"跟随系统");
            for(var label:new String[]{"跟随系统","浅色","深色"}){
                LegacySettingsProbe.assertRadio(root,label);
                var tile=LegacySettingsProbe.actionBounds(root,label);
                assertEquals(system.top,tile.top,1f);assertEquals(system.width(),tile.width(),2f);
                var mode=java.util.Arrays.stream(ReleaseAppearance.Mode.values()).filter(m->m.label.equals(label)).findFirst().orElseThrow();
                var art=LegacySettingsProbe.tagBounds(root,"classic_theme_preview_"+mode.name());
                assertEquals(.86f,art.height()/art.width(),.02f);
                assertTrue(art.bottom<=LegacySettingsProbe.bounds(root,label).top);
            }
            go(root,"深色");assertEquals(ReleaseAppearance.Mode.DARK,ReleaseAppearance.get(activity));
            // Appearance recreates the Activity instead of mutating a detached old radio.
            assertEquals(ReleaseAppearance.Mode.DARK,ReleaseAppearance.get(org.robolectric.RuntimeEnvironment.getApplication()));
            controller.recreate();sync();var newRoot=controller.get().getWindow().getDecorView();
            assertEquals(Boolean.TRUE,LegacySettingsProbe.selected(newRoot,"深色"));
            assertEquals(Boolean.FALSE,LegacySettingsProbe.selected(newRoot,"跟随系统"));
        }finally{controller.pause().stop().destroy();}
    }

    private static void assertGithubLink(ReleaseActivity activity, View root, String title, String path) {
        open(root, title);
        var intent = org.robolectric.Shadows.shadowOf(activity).getNextStartedActivity();
        assertNotNull(title, intent);
        assertEquals(android.content.Intent.ACTION_VIEW, intent.getAction());
        assertEquals("https://github.com/" + path, intent.getDataString());
    }

    @Test public void regionPickerStagesChangesUntilSaved() {
        var controller=Robolectric.buildActivity(ReleaseActivity.class);var activity=controller.get();
        prepareRegionSettings(activity);controller.setup();
        try{
            var root=activity.getWindow().getDecorView();go(root,"高级设置");
            var previousDialog=org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertFalse(LegacySettingsProbe.radio(root,"中国大陆"));go(root,"推送区域");
            assertSame(previousDialog,org.robolectric.shadows.ShadowDialog.getLatestDialog());
            assertEquals("已展开",LegacySettingsProbe.state(root,"推送区域"));
            hide(root,"切换区域后需重新登记设备。","保存");
            for(var region:ServiceRegion.Selection.values()){
                show(root,region.label);
                assertEquals(region==ServiceRegion.Selection.CHINA,LegacySettingsProbe.selected(root,region.label));
                assertTrue(LegacySettingsProbe.radio(root,region.label));
            }
            select(root,"欧洲");assertEquals(ServiceRegion.Selection.CHINA,ServiceRegion.selection(activity));
            hide(root,"切换区域后需重新登记设备。");show(root,"保存");
            int id=LegacySettingsProbe.radioId(root,"欧洲");
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1700));
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity,"render");sync();
            assertEquals(id,LegacySettingsProbe.radioId(root,"欧洲"));
            assertEquals(Boolean.TRUE,LegacySettingsProbe.selected(root,"欧洲"));
            assertAdvancedGroups(root);assertEquals(ServiceRegion.Selection.CHINA,ServiceRegion.selection(activity));
            go(root,"取消");hide(root,"欧洲");assertEquals("已折叠",LegacySettingsProbe.state(root,"推送区域"));
            go(root,"推送区域");assertEquals(Boolean.TRUE,LegacySettingsProbe.selected(root,"中国大陆"));
            select(root,"海外");select(root,"欧洲");assertEquals(Boolean.FALSE,LegacySettingsProbe.selected(root,"海外"));
            select(root,"中国大陆");hide(root,"保存");select(root,"欧洲");go(root,"保存");
            hide(root,"保存");assertEquals(ServiceRegion.Selection.EUROPE,ServiceRegion.selection(activity));
            go(root,"推送区域");assertEquals(Boolean.TRUE,LegacySettingsProbe.selected(root,"欧洲"));go(root,"推送区域");
        }finally{controller.pause().stop().destroy();}
    }

    @Test public void regionPickerDropsDraftOnCollapseOrPageExit() {
        var controller=Robolectric.buildActivity(ReleaseActivity.class);var activity=controller.get();
        prepareRegionSettings(activity);controller.setup();
        try{
            var root=activity.getWindow().getDecorView();go(root,"高级设置","推送区域");select(root,"欧洲");go(root,"推送区域");
            hide(root,"欧洲");assertEquals(ServiceRegion.Selection.CHINA,ServiceRegion.selection(activity));
            go(root,"推送区域");assertEquals(Boolean.TRUE,LegacySettingsProbe.selected(root,"中国大陆"));select(root,"海外");
            activity.onBackPressed();go(root,"高级设置");hide(root,"海外");go(root,"推送区域");
            assertEquals(Boolean.TRUE,LegacySettingsProbe.selected(root,"中国大陆"));select(root,"欧洲");
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity,"switchTab",org.robolectric.util.ReflectionHelpers.ClassParameter.from(int.class,0));
            go(root,"设置","高级设置");hide(root,"欧洲");go(root,"推送区域");
            assertEquals(Boolean.TRUE,LegacySettingsProbe.selected(root,"中国大陆"));
            assertEquals(ServiceRegion.Selection.CHINA,ServiceRegion.selection(activity));go(root,"推送区域");
        }finally{controller.pause().stop().destroy();}
    }

    @Test public void regionPickerRetainsDraftAfterEnrollmentConflictAndRetries() {
        var controller=Robolectric.buildActivity(ReleaseActivity.class);var activity=controller.get();
        prepareRegionSettings(activity);
        var running=org.robolectric.util.ReflectionHelpers.<java.util.concurrent.atomic.AtomicBoolean>getStaticField(ReleaseSetup.class,"running");
        controller.setup();
        try{
            var root=activity.getWindow().getDecorView();go(root,"高级设置","推送区域");select(root,"欧洲");
            int id=LegacySettingsProbe.radioId(root,"欧洲");running.set(true);go(root,"保存");
            show(root,"正在登记设备，请稍后再试");assertEquals(id,LegacySettingsProbe.radioId(root,"欧洲"));
            assertEquals(Boolean.TRUE,LegacySettingsProbe.selected(root,"欧洲"));
            assertEquals(ServiceRegion.Selection.CHINA,ServiceRegion.selection(activity));
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity,"render");show(root,"正在登记设备，请稍后再试");
            assertEquals(id,LegacySettingsProbe.radioId(root,"欧洲"));
            running.set(false);go(root,"保存");assertEquals(ServiceRegion.Selection.EUROPE,ServiceRegion.selection(activity));hide(root,"保存");
        }finally{running.set(false);controller.pause().stop().destroy();}
    }

    @Test @Config(qualifiers = "w320dp-h568dp-night")
    public void regionPickerUsesParentScrollAndComfortableTargetsInSmallDarkLayout() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.6f);
        var controller=Robolectric.buildActivity(ReleaseActivity.class);var activity=controller.get();
        prepareRegionSettings(activity);controller.setup();
        try{
            var root=activity.getWindow().getDecorView();go(root,"高级设置","推送区域");
            assertTrue(android.graphics.Color.luminance(activity.getColor(R.color.opush_ground_soft))<.03);
            assertEquals(Boolean.TRUE,LegacySettingsProbe.selected(root,"中国大陆"));
            for(var region:ServiceRegion.Selection.values())assertTrue(LegacySettingsProbe.radio(root,region.label));
            assertTrue(LegacySettingsProbe.scroll(root,true,150f));sync();
            var offset=LegacySettingsProbe.horizontalScroll(root);assertNotNull(offset);assertTrue(offset>0);
            LegacySettingsProbe.assertRadio(root,"欧洲");select(root,"欧洲");show(root,"保存");
            assertTrue(LegacySettingsProbe.bounds(root,"保存").height()>0);
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity,"render");sync();
            assertEquals(offset,LegacySettingsProbe.horizontalScroll(root));
            assertEquals(Boolean.TRUE,LegacySettingsProbe.selected(root,"欧洲"));
        }finally{controller.pause().stop().destroy();org.robolectric.RuntimeEnvironment.setFontScale(1f);}
    }

    @Test @Config(qualifiers = "w450dp-h800dp-notnight")
    public void regionPickerPlacesFourLocalIconsInOneRowAtNormalWidth() {
        var controller=Robolectric.buildActivity(ReleaseActivity.class);var activity=controller.get();
        prepareRegionSettings(activity);controller.setup();
        try{
            var root=activity.getWindow().getDecorView();go(root,"高级设置","推送区域");
            assertEquals(R.drawable.ic_region_automatic,ReleaseSettings.regionIcon(ServiceRegion.Selection.AUTOMATIC));
            assertEquals(R.drawable.ic_region_china,ReleaseSettings.regionIcon(ServiceRegion.Selection.CHINA));
            assertEquals(R.drawable.ic_region_overseas,ReleaseSettings.regionIcon(ServiceRegion.Selection.OVERSEAS));
            assertEquals(R.drawable.ic_region_europe,ReleaseSettings.regionIcon(ServiceRegion.Selection.EUROPE));
            var first=LegacySettingsProbe.radioBounds(root,"自动");float previous=-1;
            for(var region:ServiceRegion.Selection.values()){
                LegacySettingsProbe.assertRadio(root,region.label);var b=LegacySettingsProbe.radioBounds(root,region.label);
                assertEquals(first.top,b.top,1f);assertTrue(b.left>previous);assertEquals(first.width(),b.width(),2f);
                previous=b.right;
            }
            assertTrue(previous<=root.getWidth());assertNull(LegacySettingsProbe.horizontalScroll(root));
        }finally{controller.pause().stop().destroy();}
    }

    @Test public void regionMotionReversesWithoutRecreatingOptionsAndDoesNotReplayOnRefresh() throws Exception {
        var controller=Robolectric.buildActivity(ReleaseActivity.class);var activity=controller.get();
        prepareRegionSettings(activity);controller.setup();
        try{
            var root=activity.getWindow().getDecorView();go(root,"高级设置");
            android.provider.Settings.Global.putFloat(activity.getContentResolver(),android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,1f);
            float collapsed=LegacySettingsProbe.bounds(root,"通知委托").top;
            clock.manual(true);
            clock.tapLabel("推送区域");clock.advance(80);
            float partial=LegacySettingsProbe.bounds(root,"通知委托").top;
            int id=LegacySettingsProbe.radioId(root,"欧洲");assertTrue(id>0);
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity,"render");clock.advance(16);
            assertEquals(id,LegacySettingsProbe.radioId(root,"欧洲"));
            clock.tapLabel("推送区域");clock.advance(80);
            float reversing=LegacySettingsProbe.bounds(root,"通知委托").top;
            assertTrue("Reversal starts at current geometry",reversing<=partial+48);
            clock.tapLabel("推送区域");clock.advance(400);
            float expanded=LegacySettingsProbe.bounds(root,"通知委托").top;
            assertTrue(expanded>collapsed);assertTrue(expanded>=partial);assertEquals(id,LegacySettingsProbe.radioId(root,"欧洲"));
            clock.manual(false);sync();hide(root,"保存");
            select(root,"欧洲");show(root,"保存");int save=ConsoleSemantics.id(root,"保存");
            select(root,"海外");assertEquals(save,ConsoleSemantics.id(root,"保存"));
            select(root,"中国大陆");hide(root,"保存");
            select(root,"欧洲");assertEquals(ServiceRegion.Selection.CHINA,ServiceRegion.selection(activity));
            go(root,"取消");hide(root,"欧洲","保存");
            assertEquals(collapsed,LegacySettingsProbe.bounds(root,"通知委托").top,2f);
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity,"render");sync();hide(root,"欧洲");
            go(root,"推送区域");assertEquals(Boolean.TRUE,LegacySettingsProbe.selected(root,"中国大陆"));hide(root,"保存");
            activity.onBackPressed();hide(root,"欧洲");
        }finally{clock.manual(false);controller.pause().stop().destroy();}
    }

    @Test public void regionMotionSnapsToFinalStateWhenSystemAnimationsAreDisabled() {
        var controller=Robolectric.buildActivity(ReleaseActivity.class);var activity=controller.get();
        prepareRegionSettings(activity);android.provider.Settings.Global.putFloat(activity.getContentResolver(),android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,0f);controller.setup();
        try{
            var root=activity.getWindow().getDecorView();go(root,"高级设置");clock.manual(true);clock.tapLabel("推送区域");clock.advance(32);
            assertEquals("已展开",LegacySettingsProbe.state(root,"推送区域"));
            assertEquals(Boolean.TRUE,LegacySettingsProbe.selected(root,"中国大陆"));
            clock.tapRadio("欧洲");clock.advance(32);assertTrue(ConsoleSemantics.has(root,"保存"));
            clock.tapRadio("中国大陆");clock.advance(32);assertFalse(ConsoleSemantics.has(root,"保存"));
            clock.tapLabel("推送区域");clock.advance(32);assertEquals("已折叠",LegacySettingsProbe.state(root,"推送区域"));
            assertFalse(LegacySettingsProbe.radio(root,"欧洲"));assertEquals(ServiceRegion.Selection.CHINA,ServiceRegion.selection(activity));
        }finally{clock.manual(false);android.provider.Settings.Global.putFloat(activity.getContentResolver(),android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,1f);controller.pause().stop().destroy();}
    }

    private static void prepareRegionSettings(ReleaseActivity activity) {
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        activity.getSharedPreferences("enrollment_state", 0).edit()
                .putString("region_selection", "CN").putString("service_region", "CN").commit();
    }

    @Test public void homeServiceSwitchControlsServiceState() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        activity.getSharedPreferences(ReleaseServiceController.STATE, 0).edit()
                .putBoolean("enabled", true).commit();
        controller.setup();
        try {
            var root = activity.getWindow().getDecorView();
            sync();assertEquals(Boolean.TRUE,ConsoleSemantics.checked(root,"推送服务"));
            assertTrue(ConsoleSemantics.click(root,"推送服务"));
            assertFalse(activity.getSharedPreferences(ReleaseServiceController.STATE, 0)
                    .getBoolean("enabled", true));
            sync();
            assertEquals(Boolean.FALSE,ConsoleSemantics.checked(root,"推送服务"));
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void recreatingPreservesSubpageAndItsBackDestination() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        controller.get().getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        controller.setup();
        try {
            go(controller.get().getWindow().getDecorView(), "通知图标", "图标库");
            controller.recreate();sync();
            var activity = controller.get();
            var root = activity.getWindow().getDecorView();
            assertTrue(ConsoleSemantics.has(root, "下载线路"));
            go(root, "返回");
            assertTrue(ConsoleSemantics.has(root, "预览其他应用"));
            assertTrue(ConsoleSemantics.has(root, "推送通知预览"));
            assertFalse(ConsoleSemantics.has(root, "下载线路"));
            activity.onBackPressed();sync();
            assertTrue(ConsoleSemantics.has(root, "设备与权限"));
        } finally {
            controller.pause().stop().destroy();
        }
    }

    static void open(View root, String... destinations) {
        for (String destination : destinations) {
            var target = find(root, view -> {
                var name = view.getContentDescription();
                return view.isClickable() && name != null
                        && (destination.contentEquals(name) || name.toString().startsWith(destination + "，"));
            });
            if (target != null) assertTrue(destination,target.performClick());
            else assertTrue("Missing clickable destination: " + destination,ConsoleSemantics.click(root,destination));
        }
    }

    static void settleMotion() {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(
                java.time.Duration.ofMillis(ReleaseUi.MOTION_PAGE_MS + 120L));
    }

    static CharSequence displayedText(View view) {
        if (view instanceof org.tiqian.android.view.CjkTextView body) return body.getContent().getContent().getText();
        return view instanceof TextView text ? text.getText() : "";
    }

    private static View text(View root, String value) {
        return find(root, view -> value.contentEquals(displayedText(view)));
    }

    static int count(View view, String value) {
        return countViews(view,value)+ConsoleSemantics.count(view,value);
    }
    private static int countViews(View view,String value){
        if(view.getVisibility()!=View.VISIBLE)return 0;
        int total=value.contentEquals(displayedText(view))?1:0;
        if(view instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++)total+=countViews(g.getChildAt(i),value);
        return total;
    }

    private static View find(View view, Predicate<View> matches) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (matches.test(view)) return view;
        if (view instanceof ViewGroup group) {
            for (int index = 0; index < group.getChildCount(); index++) {
                var result = find(group.getChildAt(index), matches);
                if (result != null) return result;
            }
        }
        return null;
    }
}
