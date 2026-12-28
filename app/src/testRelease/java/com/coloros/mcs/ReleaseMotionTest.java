package com.coloros.mcs;

import static org.junit.Assert.*;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.LayerDrawable;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioButton;
import android.widget.TextView;
import java.time.Duration;
import org.junit.Test;
import org.junit.Rule;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ReleaseMotionTest {
    // These legacy layout and motion assertions exercise the explicitly selected Classic style.
    @org.junit.Before public void selectClassicStyle() {
        ReleaseAppearance.setStyle(org.robolectric.RuntimeEnvironment.getApplication(), ReleaseAppearance.Style.CLASSIC);
    }

    @Rule public MotionProbe probe = new MotionProbe();
    @Test public void statusPageOmitsRemovedPingAndRuntimeSummary() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().clear().commit();
        controller.create().start().resume().visible();
        probe.settle();
        try {
            var root = activity.getWindow().getDecorView();
            assertFalse(ConsoleSemantics.has(root, "即时心跳"));
            assertFalse(ConsoleSemantics.has(root, "当前运行摘要"));
            assertFalse(ConsoleSemantics.has(root, "会话阶段"));
            assertTrue(ConsoleSemantics.has(root, "重启服务"));
        } finally {
            probe.settle();
            controller.pause().stop().destroy();
        }
    }

    @Test public void statusRegionOpensAdvancedAndReturnsToOriginalScroll() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().clear().putInt("release_console_tab", 0).commit();
        activity.getSharedPreferences("enrollment_state", 0).edit()
                .putString("region_selection", "CN").putString("service_region", "CN").commit();
        ReleaseSettingsLayoutTest.useFakeZygiskModule(activity, new ReleaseSettingsLayoutTest.FakeZygiskModule());
        controller.create().start().resume().visible();
        probe.settle();
        try {
            var root = activity.getWindow().getDecorView();
            var ui = new ReleaseUi(activity);
            int width = ui.dp(320), height = ui.dp(360);
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, width, height);
            var scroll = ReflectionHelpers.<android.widget.ScrollView>getField(activity, "scroll");
            scroll.scrollTo(0, ui.dp(45));
            int original = scroll.getScrollY();
            assertTrue(original > 0);
            assertTrue(probe.clickable(root,"连接区域"));
            assertEquals("打开高级设置",probe.clickLabel(root,"连接区域"));
            assertFalse(probe.clickable(root,"长连接时长"));
            assertTrue(probe.click(root,"连接区域"));
            ReleaseSettingsLayoutTest.settleMotion();
            probe.settle();
            assertEquals(3, (int) ReflectionHelpers.<Integer>getField(activity, "selectedTab"));
            var settings = ReflectionHelpers.<ReleaseSettings>getField(activity, "settings");
            assertEquals(ReleaseSettings.Page.ADVANCED, settings.page);
            assertTrue(probe.has(root, "推送区域"));
            assertFalse(probe.has(root,"欧洲"));
            assertEquals(ServiceRegion.Selection.CHINA, ServiceRegion.selection(activity));
            activity.onBackPressed();
            ReleaseSettingsLayoutTest.settleMotion();
            probe.settle();
            assertEquals(0, (int) ReflectionHelpers.<Integer>getField(activity, "selectedTab"));
            assertEquals(ReleaseSettings.Page.HOME, settings.page);
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, width, height);
            var restored = ReflectionHelpers.<android.widget.ScrollView>getField(activity, "scroll");
            ReflectionHelpers.callInstanceMethod(restored.getViewTreeObserver(), "dispatchOnPreDraw");
            assertEquals(original, restored.getScrollY());
            assertTrue(probe.has(root,"连接区域"));
            assertEquals(ServiceRegion.Selection.CHINA, ServiceRegion.selection(activity));
            // An ordinary settings entry still returns to the settings home, not status.
            ReleaseSettingsLayoutTest.open(root, "设置", "高级设置");
            ReleaseSettingsLayoutTest.settleMotion();
            probe.settle();
            activity.onBackPressed();
            ReleaseSettingsLayoutTest.settleMotion();
            probe.settle();
            assertEquals(3, (int) ReflectionHelpers.<Integer>getField(activity, "selectedTab"));
            assertEquals(ReleaseSettings.Page.HOME, settings.page);
        } finally {
            probe.settle();
            controller.pause().stop().destroy();
        }
    }

    @Test public void filterChangeKeepsHeaderAndListHostsInPlace() {
        var context = RuntimeEnvironment.getApplication();
        var manager = Shadows.shadowOf(context.getPackageManager());
        for (String app : new String[]{"synthetic.motion.tpns", "synthetic.motion.other"}) {
            var info = new PackageInfo();
            info.packageName = app;
            var service = new ServiceInfo();
            service.packageName = app;
            service.name = app.endsWith("tpns")
                    ? "com.tencent.android.tpush.service.XGPushService"
                    : "synthetic.motion.other.PushService";
            info.services = new ServiceInfo[]{service};
            manager.installPackage(info);
            var match = new ResolveInfo();
            match.serviceInfo = service;
            manager.addResolveInfoForIntent(new Intent(RegistrationCallbackFrame.ACTION), match);
        }
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().clear()
                .putInt("release_console_tab", 1).commit();
        controller.create().start().resume().visible();
        probe.settle();
        try {
            var root = activity.getWindow().getDecorView();
            int chip=probe.id(root,"TPNS 1");
            int search=probe.id(root,"应用名称或包名");
            var host=probe.owner(root,"TPNS 1");
            assertTrue(chip>=0 && search>=0);
            assertTrue(probe.has(root,"synthetic.motion.tpns"));
            assertTrue(probe.has(root,"synthetic.motion.other"));

            assertTrue(probe.click(root,"TPNS 1"));
            probe.settle();

            assertEquals(chip,probe.id(root,"TPNS 1"));
            assertEquals(search,probe.id(root,"应用名称或包名"));
            assertSame(host,probe.owner(root,"TPNS 1"));
            assertTrue(probe.has(root,"synthetic.motion.tpns"));
            assertFalse(probe.has(root,"synthetic.motion.other"));
        } finally {
            probe.settle();
            controller.pause().stop().destroy();
        }
    }

    @Test public void customDialogUsesReleaseWindowMotion() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().clear()
                .putInt("release_console_tab", 3).commit();
        controller.create().start().resume().visible();
        probe.settle();
        try {
            var root = activity.getWindow().getDecorView();
            assertTrue(probe.click(root,"通知图标"));
            ReleaseSettingsLayoutTest.settleMotion(); probe.settle();
            assertTrue(probe.click(root,"图标库"));
            ReleaseSettingsLayoutTest.settleMotion(); probe.settle();
            assertTrue(probe.click(root,"下载线路"));
            var dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertNotNull(dialog);
            assertNotNull(dialog.getWindow());
            assertEquals(R.style.ReleaseDialogAnimation,
                    dialog.getWindow().getAttributes().windowAnimations);
        } finally {
            probe.settle();
            controller.pause().stop().destroy();
        }
    }

    @Test public void zygiskDialogUsesGentleTallMotionAndPreSizedWindow() throws Exception {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().clear()
                .putInt("release_console_tab", 3).commit();
        ReleaseSettingsLayoutTest.useFakeZygiskModule(activity, new ReleaseSettingsLayoutTest.FakeZygiskModule());
        controller.create().start().resume().visible();
        probe.settle();
        try {
            var root = activity.getWindow().getDecorView();
            ReleaseSettingsLayoutTest.open(root, "高级设置");
            ReleaseSettingsLayoutTest.settleMotion();
            probe.settle();
            ReleaseSettingsLayoutTest.awaitZygisk(activity);
            ReleaseSettingsLayoutTest.open(root, "Zygisk 目标应用");
            var dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertNotNull(dialog);
            var attributes = dialog.getWindow().getAttributes();
            assertEquals(R.style.ReleaseTallDialogAnimation, attributes.windowAnimations);
            assertEquals(Gravity.CENTER, attributes.gravity);
            int expected = Math.min(Math.round(560 * activity.getResources()
                    .getDisplayMetrics().density), activity.getResources()
                    .getDisplayMetrics().widthPixels - Math.round(32 * activity.getResources()
                    .getDisplayMetrics().density));
            assertEquals(expected, attributes.width);
        } finally {
            probe.settle();
            controller.pause().stop().destroy();
        }
    }

    @Test public void clientDetailsKeepsOutgoingPageUntilMotionEnds() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        String app = "synthetic.motion.client";
        var info = new PackageInfo();
        info.packageName = app;
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.packageName = app;
        info.applicationInfo.nonLocalizedLabel = "动效应用";
        Shadows.shadowOf(context.getPackageManager()).installPackage(info);
        ClientRegistrationStore.state(context, app, "").edit()
                .putString("client_package", app)
                .putString("result", "APP_REGISTRATION_ACCEPTED")
                .putString("registration_id", "motion-registration")
                .putString("signer", "synthetic").commit();
        var match = new ResolveInfo();
        match.serviceInfo = new ServiceInfo();
        match.serviceInfo.packageName = app;
        match.serviceInfo.name = app + ".PushService";
        Shadows.shadowOf(context.getPackageManager()).addResolveInfoForIntent(
                new Intent(RegistrationCallbackFrame.ACTION), match);

        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().clear()
                .putInt("release_console_tab", 1).commit();
        controller.create().start().resume().visible();
        probe.settle();
        try {
            var root = activity.getWindow().getDecorView();
            root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 1080, 1920);
            probe.settle();
            assertTrue(probe.click(root,"动效应用"));
            assertTrue(ReflectionHelpers.getField(activity, "outgoingPage") instanceof android.widget.ScrollView);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(
                    Duration.ofMillis(ReleaseUi.MOTION_PAGE_MS + 120L));
            assertNull(ReflectionHelpers.getField(activity, "outgoingPage"));
        } finally {
            probe.settle();
            controller.pause().stop().destroy();
        }
    }

    @Test public void openingSettingsDuringLogTransitionStartsSubpageMotion() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().clear().putInt("release_console_tab", 2).commit();
        controller.create().start().resume().visible();
        probe.settle();
        try {
            var root = activity.getWindow().getDecorView();
            assertTrue(probe.click(root,"设置"));
            root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 1080, 1920);
            View settings = ReflectionHelpers.getField(activity, "scroll");
            View titleBar = ReflectionHelpers.getField(activity, "header");
            assertEquals(settings.getAlpha(), titleBar.getAlpha(), .01f);
            assertEquals(settings.getTranslationX(), titleBar.getTranslationX(), .5f);
            assertNotNull(ReflectionHelpers.getField(activity, "outgoingPage"));
            ReleaseSettingsLayoutTest.open(root, "通知图标");
            assertSame(settings, ReflectionHelpers.getField(activity, "outgoingPage"));
            ReleaseSettingsLayoutTest.settleMotion();
            probe.settle();
            assertNull(ReflectionHelpers.getField(activity, "outgoingPage"));
            View incoming = ReflectionHelpers.getField(activity, "scroll");
            assertEquals(1f, incoming.getAlpha(), 0f);
            assertEquals(0f, incoming.getTranslationX(), 0f);
        } finally {
            probe.settle();
            controller.pause().stop().destroy();
        }
    }

    @Test public void advancedNavigationTapSurvivesRefreshBetweenDownAndUp() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().clear().putInt("release_console_tab", 3).commit();
        ReleaseSettingsLayoutTest.useFakeZygiskModule(activity, new ReleaseSettingsLayoutTest.FakeZygiskModule());
        controller.create().start().resume().visible();
        probe.settle();
        try {
            ReleaseSettingsLayoutTest.settleMotion();
            probe.settle();
            layoutNavigation(activity);
            var root = activity.getWindow().getDecorView();
            probe.settle();
            int target=probe.id(root,"高级设置");
            assertTrue(target>=0);
            int[] point=probe.center(root,"高级设置");
            long downTime = android.os.SystemClock.uptimeMillis();
            assertTrue(dispatchTap(activity, android.view.MotionEvent.ACTION_DOWN, downTime, point));
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(110));
            assertTrue("Actual DOWN should engage touch guard",
                    ReflectionHelpers.<Boolean>getField(activity, "settingsTouchActive"));
            var service = activity.getSharedPreferences(ReleaseServiceController.STATE, 0);
            service.edit().putBoolean("enabled", !service.getBoolean("enabled", true)).commit();
            ReflectionHelpers.callInstanceMethod(activity, "render");
            assertEquals(target,probe.id(root,"高级设置"));
            assertTrue(ReflectionHelpers.<Boolean>getField(activity, "refreshDeferredByTouch"));
            dispatchTap(activity, android.view.MotionEvent.ACTION_UP, downTime, point);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            probe.settle();
            var settings = ReflectionHelpers.<ReleaseSettings>getField(activity, "settings");
            assertEquals("Refresh must not swallow an in-progress actual tap",
                    ReleaseSettings.Page.ADVANCED, settings.page);
        } finally {
            probe.settle();
            controller.pause().stop().destroy();
        }
    }

    @Test public void repeatedAdvancedEntryKeepsCurrentPageAndClickTargetThroughRefresh() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().clear().putInt("release_console_tab", 3).commit();
        ReleaseSettingsLayoutTest.useFakeZygiskModule(activity, new ReleaseSettingsLayoutTest.FakeZygiskModule());
        controller.create().start().resume().visible();
        probe.settle();
        try {
            var main = Shadows.shadowOf(Looper.getMainLooper());
            var root = activity.getWindow().getDecorView();
            var settings = ReflectionHelpers.<ReleaseSettings>getField(activity, "settings");
            ReleaseSettingsLayoutTest.settleMotion();
            probe.settle();
            for (int i = 0; i < 36; i++) {
                // Every fourth cycle re-enters during the previous return motion.
                if (i > 0 && i % 4 == 0) main.idleFor(Duration.ofMillis(310));
                else ReleaseSettingsLayoutTest.settleMotion();
                probe.settle();
                layoutNavigation(activity);
                assertEquals("home " + i, ReleaseSettings.Page.HOME, settings.page);
                int row = ConsoleSemantics.id(root,"高级设置");assertTrue(row>=0);
                ReflectionHelpers.callInstanceMethod(activity, "render");
                assertEquals("unchanged home must not recreate live row",row,ConsoleSemantics.id(root,"高级设置"));
                layoutNavigation(activity);
                tapWithRefresh(activity, "高级设置", i % 3 == 0 ? 30 : 0);
                assertEquals("entry " + i, ReleaseSettings.Page.ADVANCED, settings.page);
                if (i % 4 == 1) {
                    // Immediate system Back even if entry animation hasn't settled.
                    activity.onBackPressed();
                } else {
                    ReleaseSettingsLayoutTest.settleMotion();
                    probe.settle();
                    layoutNavigation(activity);
                    int region=ConsoleSemantics.id(root,"推送区域");assertTrue(region>=0);
                    int targets=ConsoleSemantics.id(root,"Zygisk 目标应用");assertTrue(targets>=0);
                    ReflectionHelpers.callInstanceMethod(activity, "render");
                    assertEquals(region,ConsoleSemantics.id(root,"推送区域"));
                    // Model callback may legitimately change the target row once.
                    if(ConsoleSemantics.enabled(root,"Zygisk 目标应用"))assertEquals(targets,ConsoleSemantics.id(root,"Zygisk 目标应用"));
                    tapWithRefresh(activity,"返回",10);
                }
                assertEquals("return " + i, ReleaseSettings.Page.HOME, settings.page);
            }
            ReleaseSettingsLayoutTest.settleMotion();
            probe.settle();
            assertQuiescentNavigation(activity);
            // Navigate another settings page, then return and enter Advanced again.
            ReleaseSettingsLayoutTest.open(root, "通知图标");
            ReleaseSettingsLayoutTest.settleMotion();
            probe.settle();
            activity.onBackPressed();
            ReleaseSettingsLayoutTest.settleMotion();
            probe.settle();
            layoutNavigation(activity);
            tapWithRefresh(activity,"高级设置",20);
            assertEquals(ReleaseSettings.Page.ADVANCED, settings.page);
            activity.onBackPressed();
            ReleaseSettingsLayoutTest.settleMotion();
            probe.settle();
            assertQuiescentNavigation(activity);
        } finally {
            probe.settle();
            controller.pause().stop().destroy();
        }
    }

    @Test @Config(qualifiers = "zh-rCN-w400dp-h800dp") public void statusShortcutAndAdvancedControlsSurviveTouchAndCancelledGesture() throws Exception {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().clear().putInt("release_console_tab", 0).commit();
        ReleaseSettingsLayoutTest.useFakeZygiskModule(activity, new ReleaseSettingsLayoutTest.FakeZygiskModule());
        controller.create().start().resume().visible();
        probe.settle();
        try {
            var root = activity.getWindow().getDecorView();
            var settings = ReflectionHelpers.<ReleaseSettings>getField(activity, "settings");
            for (int i = 0; i < 12; i++) {
                ReleaseSettingsLayoutTest.settleMotion();
                probe.settle();
                layoutRealWindow(activity);
                tapWithRefresh(activity, "连接区域", 15);
                assertEquals(ReleaseSettings.Page.ADVANCED, settings.page);
                ReleaseSettingsLayoutTest.settleMotion();
            probe.settle();
                ReleaseSettingsLayoutTest.awaitZygisk(activity);
                ReflectionHelpers.callInstanceMethod(activity, "render");
                layoutRealWindow(activity);
                if (i == 0) {
                    // Force changed remainder data during a legitimate clickable model row.
                    probe.settle();
                    int model=probe.id(root,"伪装机型");
                    assertTrue(ConsoleSemantics.enabled(root,"伪装机型"));
                    int[] point=probe.center(root,"伪装机型");
                    long time=android.os.SystemClock.uptimeMillis();
                    assertTrue(dispatchTap(activity, android.view.MotionEvent.ACTION_DOWN,time,point));
                    activity.getSharedPreferences("zygisk_targets",0).edit()
                            .putString("value","synthetic.changed\n").commit();
                    ReflectionHelpers.callInstanceMethod(activity,"render");
                    assertEquals(model,probe.id(root,"伪装机型"));
                    dispatchTap(activity,android.view.MotionEvent.ACTION_UP,time,point);
                    Shadows.shadowOf(Looper.getMainLooper()).idle();
                    var dialog=org.robolectric.shadows.ShadowDialog.getLatestDialog();
                    assertTrue(dialog.isShowing());
                    dialog.dismiss(); // Never choose or write a profile.
                    ReleaseSettingsLayoutTest.settleMotion();
                    probe.settle();
                    point=probe.center(root,"推送区域");
                    time=android.os.SystemClock.uptimeMillis();
                    dispatchTap(activity,android.view.MotionEvent.ACTION_DOWN,time,point);
                    ReflectionHelpers.callInstanceMethod(activity,"render");
                    dispatchTap(activity,android.view.MotionEvent.ACTION_CANCEL,time,point);
                    Shadows.shadowOf(Looper.getMainLooper()).idle();
                    probe.settle();
                    assertFalse(ReflectionHelpers.<Boolean>getField(activity,"settingsTouchActive"));
                    assertFalse(ReflectionHelpers.<Boolean>getField(activity,"refreshDeferredByTouch"));
                    assertFalse(probe.has(root,"欧洲"));
                    tapWithRefresh(activity,"推送区域",12);
                    probe.settle();
                    assertTrue(probe.has(root,"欧洲"));
                }
                activity.onBackPressed();
                ReleaseSettingsLayoutTest.settleMotion();
                probe.settle();
                assertEquals(0, (int) ReflectionHelpers.<Integer>getField(activity, "selectedTab"));
                assertEquals(ReleaseSettings.Page.HOME, settings.page);
                assertQuiescentNavigation(activity);
            }
        } finally {
            probe.settle();
            controller.pause().stop().destroy();
        }
    }

    private static void assertQuiescentNavigation(ReleaseActivity activity) {
        assertNull(ReflectionHelpers.getField(activity, "outgoingPage"));
        assertNull(ReflectionHelpers.getField(activity, "outgoingHeader"));
        assertNull(ReflectionHelpers.getField(activity, "outgoingOverlay"));
        View scroll = ReflectionHelpers.getField(activity, "scroll");
        assertSame(ReflectionHelpers.getField(activity, "body"), scroll.getParent());
        assertEquals(0f, scroll.getTranslationX(), .01f);
        assertEquals(1f, scroll.getAlpha(), .01f);
        assertFalse(ReflectionHelpers.<Boolean>getField(activity, "settingsTouchActive"));
    }

    private void tapWithRefresh(ReleaseActivity activity,String label,int delayMs){
        probe.settle();
        int[] point=probe.center(activity.getWindow().getDecorView(),label);
        long t=android.os.SystemClock.uptimeMillis();
        assertTrue("Actual DOWN for "+label+" at "+java.util.Arrays.toString(point),
                dispatchTap(activity,android.view.MotionEvent.ACTION_DOWN,t,point));
        if(delayMs>0)Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(delayMs));
        ReflectionHelpers.callInstanceMethod(activity,"render");
        dispatchTap(activity,android.view.MotionEvent.ACTION_UP,t,point);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        probe.settle();
    }

    private static void layoutRealWindow(ReleaseActivity activity) {
        // Use actual simulated display bounds rather than an artificially tall scroll
        // viewport that lies outside its Window's global visible area.
        View root = activity.getWindow().getDecorView();
        var metrics = activity.getResources().getDisplayMetrics();
        int width = metrics.widthPixels, height = metrics.heightPixels;
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, width, height);
    }

    private static void layoutNavigation(ReleaseActivity activity) {
        View root = activity.getWindow().getDecorView();
        root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 1080, 1920);
    }

    private static boolean dispatchTap(ReleaseActivity activity, int action, long downTime, int[] point) {
        var event = android.view.MotionEvent.obtain(downTime, android.os.SystemClock.uptimeMillis(),
                action, point[0], point[1], 0);
        try { return activity.dispatchTouchEvent(event); }
        finally { event.recycle(); }
    }

    @Test public void settingsSubpageKeepsFirstLayoutThroughTransition() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().clear()
                .putInt("release_console_tab", 3).commit();
        controller.create().start().resume().visible();
        probe.settle();
        try {
            var root = activity.getWindow().getDecorView();
            root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 1080, 1920);
            ReleaseSettingsLayoutTest.open(root, "通知图标");
            assertNotNull(ReflectionHelpers.getField(activity, "outgoingPage"));
            View body = ReflectionHelpers.getField(activity, "body");
            View header = ReflectionHelpers.getField(activity, "header");
            View page = ReflectionHelpers.getField(activity, "scroll");
            assertNotNull(ReflectionHelpers.getField(activity, "outgoingHeader"));
            assertEquals(1080f, header.getTranslationX(), .5f);
            assertEquals(header.getTranslationX(), page.getTranslationX(), .5f);
            String connection=ReleaseDashboardState.read(activity).connectionHeadline();
            assertFalse(ConsoleSemantics.has(header,connection));
            root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 1080, 1920);
            int firstTop = body.getTop();
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(
                    Duration.ofMillis(ReleaseUi.MOTION_PAGE_MS + 120L));
            assertNull(ReflectionHelpers.getField(activity, "outgoingPage"));
            assertEquals(firstTop, body.getTop());
            assertNull(ReflectionHelpers.getField(activity, "outgoingHeader"));
            assertEquals(0f, header.getTranslationX(), .5f);
            assertEquals(0f, page.getTranslationX(), .5f);
        } finally {
            probe.settle();
            controller.pause().stop().destroy();
        }
    }

    @Test public void settingsWallpaperKeepsItsCropAcrossHeaderChanges() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        controller.create().start().resume().visible();
        probe.settle();
        try {
            ReleaseWallpaperController wallpaper = ReflectionHelpers.getField(activity, "wallpaper");
            var bitmap = android.graphics.Bitmap.createBitmap(160, 90,
                    android.graphics.Bitmap.Config.ARGB_8888);
            ReflectionHelpers.callInstanceMethod(wallpaper, "update",
                    ReflectionHelpers.ClassParameter.from(android.graphics.Bitmap.class, bitmap));
            ViewGroup layer = ReflectionHelpers.getField(wallpaper, "layer");
            View header = ReflectionHelpers.getField(activity, "header");
            assertNull(header.getBackground());
            var image = (android.widget.ImageView) layer.getChildAt(0);
            var decor = activity.getWindow().getDecorView();
            int width = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY);
            int height = View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY);
            decor.measure(width, height);
            decor.layout(0, 0, 1080, 1920);
            var crop = new android.graphics.Matrix(image.getImageMatrix());
            int[] before = new int[2];
            image.getLocationInWindow(before);
            assertTrue(image.getHeight() > 0);
            ReleaseSettingsLayoutTest.open(decor, "通知图标");
            decor.measure(width, height);
            decor.layout(0, 0, 1080, 1920);
            int[] after = new int[2];
            image.getLocationInWindow(after);
            assertArrayEquals(before, after);
            View subpageHeader = ReflectionHelpers.getField(activity, "header");
            assertNull(subpageHeader.getBackground());
            assertEquals(crop, image.getImageMatrix());
        } finally {
            probe.settle();
            controller.pause().stop().destroy();
        }
    }

    @Test public void returningDuringSettingsTransitionRestoresNavigationChrome() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().clear()
                .putInt("release_console_tab", 3).commit();
        controller.create().start().resume().visible();
        probe.settle();
        try {
            var root = activity.getWindow().getDecorView();
            root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 1080, 1920);
            ReleaseSettingsLayoutTest.open(root, "通知图标");
            activity.onBackPressed();
            ReleaseSettingsLayoutTest.settleMotion();
            probe.settle();

            var navigation = (View) ReflectionHelpers.getField(activity, "navigationContainer");
            var activeHeader=(View)ReflectionHelpers.getField(activity,"header");
            assertEquals(View.VISIBLE, navigation.getVisibility());
            assertEquals(1f, navigation.getAlpha(), .01f);
            assertEquals(0f, navigation.getTranslationY(), .5f);
            assertFalse(ConsoleSemantics.has(activeHeader,"返回"));
            assertEquals(1f,activeHeader.getAlpha(),.01f);
            assertEquals(0f,activeHeader.getTranslationY(),.5f);
        } finally {
            probe.settle();
            controller.pause().stop().destroy();
        }
    }

    @Test public void iconModeSelectionAnimatesWithoutRebuildingSettings() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().clear()
                .putInt("release_console_tab", 3).commit();
        controller.create().start().resume().visible();
        probe.settle();
        try {
            var root = activity.getWindow().getDecorView();
            ReleaseSettingsLayoutTest.open(root, "通知图标");
            root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 1080, 1920);
            probe.settle();
            String label="ANIP 适配图标";
            String pill="classic-icon-pill";
            int group=probe.tagId(root,"classic-icon-modes");
            int original=probe.tagId(root,pill);
            assertTrue(group>=0 && original>=0);
            float before=probe.tagBounds(root,pill).getLeft();
            probe.pause();
            assertTrue(probe.click(root,label));
            assertEquals(NotificationIconCatalog.Mode.ANIP,NotificationIconCatalog.mode(activity));
            probe.advance(96);
            float middle=probe.tagBounds(root,pill).getLeft();
            assertEquals(group,probe.tagId(root,"classic-icon-modes"));
            assertEquals(original,probe.tagId(root,pill));
            probe.advance(380);
            float after=probe.tagBounds(root,pill).getLeft();
            assertTrue("Shared pill must traverse position: "+before+" -> "+middle+" -> "+after,
                    before<middle && middle<after);
            assertEquals(after,probe.bounds(root,label).getLeft(),1.5f);
            assertTrue(probe.selected(root,label));
        } finally {
            probe.settle();
            controller.pause().stop().destroy();
        }
    }

    @Test public void statusTextUpdatesInPlaceAcrossRefreshes() {
        var context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences(CnSessionService.STATE, 0).edit()
                .putString("phase", "CONNECTING").commit();
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().clear()
                .putInt("release_console_tab", 0).commit();
        controller.create().start().resume().visible();
        probe.settle();
        try {
            var root = activity.getWindow().getDecorView();
            String before="正在建立连接";
            assertTrue(probe.has(root,before));
            int headline=probe.id(root,before);
            var owner=probe.owner(root,before);
            String descriptionBefore=ReleaseDashboardState.read(activity).sessionDescription();
            assertFalse(descriptionBefore.isEmpty());
            assertTrue(probe.has(root,descriptionBefore));
            int descriptionId=probe.id(root,descriptionBefore);
            context.getSharedPreferences(CnSessionService.STATE, 0).edit()
                    .putString("phase", "BACKOFF")
                    .putInt("consecutive_failures", 2)
                    .putLong("retry_delay_ms", 5000).commit();
            ReflectionHelpers.callInstanceMethod(activity, "render");
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(
                    ReleaseUi.MOTION_TEXT_OUT_MS + ReleaseUi.MOTION_TEXT_IN_MS + 120L));

            probe.settle();
            String after="连接中断，正在重试";
            assertTrue(probe.has(root,after));
            assertEquals(headline,probe.id(root,after));
            assertSame(owner,probe.owner(root,after));
            String descriptionAfter="第 2 次连续失败，计划 5 秒后重试。";
            assertTrue(probe.has(root,descriptionAfter));
            assertEquals(descriptionId,probe.id(root,descriptionAfter));
            assertTrue(root.isAttachedToWindow());
        } finally {
            probe.settle();
            controller.pause().stop().destroy();
        }
    }

    private static View text(View view, String value) {
        if (view instanceof TextView text && value.contentEquals(text.getText())) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                var match = text(group.getChildAt(i), value);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static View description(View view, String value) {
        if (value.contentEquals(view.getContentDescription() == null
                ? "" : view.getContentDescription())) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                var match = description(group.getChildAt(i), value);
                if (match != null) return match;
            }
        }
        return null;
    }
}
