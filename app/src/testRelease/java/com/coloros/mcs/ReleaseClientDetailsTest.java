package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.Intent;
import android.os.Looper;
import android.text.Selection;
import android.text.Spannable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import java.time.Duration;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "zh-rCN-w400dp-h844dp-notnight")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
public class ReleaseClientDetailsTest {
    // These legacy layout and motion assertions exercise the explicitly selected Classic style.
    @org.junit.Before public void selectClassicStyle() {
        ReleaseAppearance.setStyle(org.robolectric.RuntimeEnvironment.getApplication(), ReleaseAppearance.Style.CLASSIC);
    }

    @org.junit.Rule public ClientDetailsClock compose = new ClientDetailsClock();
    private void ready() { compose.awaitComposition(); }
    private boolean has(View v, String label) { return ConsoleSemantics.has(v,label) || ClientDetailsProbe.hasEditable(v,label); }
    private void click(View v, String label) {
        assertTrue("Missing Compose action: " + label, ConsoleSemantics.click(v,label));
    }
    private void openAdvanced(View v,ReleaseActivity activity) throws Exception {
        ready(); click(v,"高级设置");
        ReleaseSettingsLayoutTest.settleMotion(); ready();
        ReleaseSettingsLayoutTest.awaitZygisk(activity); ready();
        click(v,"Zygisk 目标应用");
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test public void settingsParagraphWrapsWithoutTakingOverRowClicks() {
        var ui = new ReleaseUi(RuntimeEnvironment.getApplication());
        String value = "仅对已登记客户端生效；普通安装不要求 Root。";
        var row = ui.settingRow("高级运行", value, null, false);
        var body = (org.tiqian.android.view.CjkTextView) text(row, value);
        assertNotNull(body);
        assertEquals(3, body.getMaxLines());
        assertEquals(ui.MUTED, body.getContent().getTextColor());
        assertFalse(body.isClickable());
        assertFalse(body.isFocusable());
        body.measure(View.MeasureSpec.makeMeasureSpec(ui.dp(140), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int wrapped = body.getMeasuredHeight();
        TiqianTextKt.updateBody(body, "已连接");
        body.measure(View.MeasureSpec.makeMeasureSpec(ui.dp(140), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        assertTrue(body.getMeasuredHeight() > 0);
        assertTrue(wrapped > body.getMeasuredHeight());
    }

    @Test public void statusPageShowsCurrentConnectionRegionBelowMetrics() {
        var context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("enrollment_state", 0).edit()
                .putString("device_id", "synthetic-region-device")
                .putString("service_region", "CN")
                .putBoolean("device_enrollment_accepted", true).commit();
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        controller.get().getPreferences(0).edit().putInt("release_console_tab", 0).commit();
        controller.create().start().resume().visible();
        try {
            ready();
            var activity=controller.get();
            var root=activity.getWindow().getDecorView();
            assertTrue(has(root,"连接区域"));
            var state=ReleaseDashboardState.read(activity);
            assertEquals("CN",state.region.code);
            assertTrue(has(root,state.region.flag+" "+state.region.code));
            assertFalse(has(root,"httpdns-push-cn.heytapmobi.com"));
            var region=ClientDetailsProbe.bounds(root,"连接区域");
            var duration=ClientDetailsProbe.bounds(root,"长连接时长");
            var notices=ClientDetailsProbe.bounds(root,"近 24 小时通知");
            var registrations=ClientDetailsProbe.bounds(root,"已注册/已接入");
            assertTrue(region.top>registrations.bottom);
            assertEquals(region.top,duration.top,1f);
            assertEquals(region.left,registrations.left,1f);
            assertEquals(duration.left,notices.left,1f);
            assertTrue(region.height()>0);
            assertTrue(ClientDetailsProbe.matchingTypography(root,"近 24 小时通知","连接区域"));
            assertTrue(has(root,"—"));
            assertFalse(has(root,"策略规则"));
            assertFalse(has(root,"仅异常断开时常驻通知"));
            assertFalse(has(root,"智能折叠重复包"));
            assertFalse(has(root,"关联拉起彻底切断"));
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void registeredMetricOpensRegisteredApps() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().clear().putInt("release_console_tab", 0)
                .putString("release_console_provider", "TPNS").commit();
        controller.create().start().resume().visible();
        try {
            var root = activity.getWindow().getDecorView();
            ready();
            click(root,"已注册/已接入");
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
            assertEquals(1, activity.getPreferences(0).getInt("release_console_tab", -1));
            assertEquals("REGISTERED",
                    activity.getPreferences(0).getString("release_console_filter", ""));
            assertFalse(activity.getPreferences(0).contains("release_console_provider"));
            ready();
            assertTrue(has(root,"应用，当前页"));
            assertTrue(has(root,"已注册 0"));
            assertTrue(ClientDetailsProbe.selected(root,"已注册 0"));
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void missingPackageAndMiniProgramDisappearAutomatically() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        String app = "synthetic.missing";
        var registration = ClientRegistrationStore.state(context, app, "");
        registration.edit().putString("result", "APP_REGISTRATION_ACCEPTED")
                .putString("registration_id", "synthetic-full-registration-id").commit();
        var other = ClientRegistrationStore.state(context, app, "synthetic.mini");
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        controller.get().getPreferences(0).edit().putInt("release_console_tab", 1).commit();
        controller.create().start().resume().visible();
        try {
            var root = controller.get().getWindow().getDecorView();
            ready();
            assertFalse(has(root, app));
            assertTrue(ReleaseDashboardState.read(context).clients.isEmpty());
            assertTrue(registration.contains("registration_id"));
            assertEquals(app, other.getString("client_package", ""));
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void listShowsInstalledLabelAndPackageAndDetailsContainControlsAndFullId() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        String app = "synthetic.client";
        String id = "synthetic-full-registration-id";
        var info = new PackageInfo();
        info.packageName = app;
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.packageName = app;
        info.applicationInfo.nonLocalizedLabel = "测试应用";
        Shadows.shadowOf(context.getPackageManager()).installPackage(info);
        ClientRegistrationStore.state(context, app, "").edit()
                .putString("client_package", app).putString("mini_program", "")
                .putString("result", "APP_REGISTRATION_ACCEPTED")
                .putString("registration_id", id).putString("signer", "synthetic").commit();
        ClientRegistrationStore.noteVerifiedSubmission(context, app, "");
        assertTrue(ClientRegistrationStore.recordCallbackStatus(context, app, "", id,
                "CALLBACK_DISPATCHED", "CALLBACK_START_ACCEPTED", "none"));
        var match = new android.content.pm.ResolveInfo();
        match.serviceInfo = new android.content.pm.ServiceInfo();
        match.serviceInfo.packageName = app;
        match.serviceInfo.name = app + ".PushService";
        Shadows.shadowOf(context.getPackageManager()).addResolveInfoForIntent(
                new Intent(RegistrationCallbackFrame.ACTION), match);
        var edit = context.getSharedPreferences(NotificationLedger.STATE, 0).edit();
        NotificationLedger.append(context, edit, NotificationLedger.entry(app, "", "synthetic-message",
                app, 1, new NotificationPublisher.Result(context.getPackageName(), "local")));
        edit.commit();
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 1).commit();
        controller.create().start().resume().visible();
        try {
            ready();
            var root=activity.getWindow().getDecorView();
            assertTrue(has(root,"测试应用"));
            assertTrue(has(root,app));
            assertFalse(has(root,"应用别名与主题"));
            assertFalse(has(root,id));
            assertFalse(has(root,"暂停推送"));
            assertTrue(has(root,"活跃"));
            int activeColor=ClientDetailsProbe.textColor(root,"活跃");
            ClientDetailsProbe.setText(root,"应用名称或包名","测试应用");
            ready();
            click(root,"测试应用");
            ReleaseSettingsLayoutTest.settleMotion(); ready();
            assertTrue(has(root,"应用详情"));
            assertTrue(has(root,id));
            assertFalse(has(root,"注册回调：已提交 Android 投递请求（不代表 SDK 已收到）")); // Identifier card no longer repeats diagnostic captions.
            assertTrue(ClientDetailsProbe.heading(root,"RegistrationID"));
            assertFalse(ClientDetailsProbe.clickable(root,"RegistrationID"));
            assertTrue(has(root,id));
            String refreshedId = "synthetic-" + "long-value-".repeat(18);
            ClientRegistrationStore.state(context, app, "").edit().putString("registration_id", refreshedId).commit();
            assertTrue(ReleaseDashboardState.read(activity).clients.stream()
                    .anyMatch(client -> app.equals(client.app()) && refreshedId.equals(client.registrationId())));
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity,"render");
            ReleaseSettingsLayoutTest.settleMotion(); ready();
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity,"render");
            ready();
            assertTrue(has(root,refreshedId));
            assertTrue(ClientDetailsProbe.lineCount(root,refreshedId)>1);
            assertFalse(ClientDetailsProbe.textClipped(root,refreshedId));
            assertFalse(has(root,id));
            assertTrue(has(root,"暂停推送"));
            assertTrue(has(root,"以应用身份推送通知"));
            assertFalse(has(root,"已检测到推送接收入口；实际可用性以应用注册和投递结果为准。"));
            assertTrue(has(root,"通知设置"));
            assertTrue(has(root,"失败时由推送服务发送"));
            assertTrue(has(root,"请求重新注册"));
            assertTrue(has(root,"Zygisk 伪装"));
            assertTrue(has(root,"测试应用应用图标"));
            assertTrue(has(root,"活跃"));
            assertEquals(activeColor,ClientDetailsProbe.textColor(root,"活跃"));
            click(root,"返回");
            ReleaseSettingsLayoutTest.settleMotion(); ready();
            assertTrue(has(root,"应用"));
            assertFalse(has(root,refreshedId));
            assertFalse(has(root,"暂停推送"));
            assertTrue(has(root,"测试应用"));
            assertEquals("测试应用",ClientDetailsProbe.editableText(root,"应用名称或包名"));
        } finally { controller.pause().stop().destroy(); }
    }

    @Test public void classicAppDetailsAndAdvancedShareOneModuleProbe() throws Exception {
        sharedModuleNavigation(ReleaseAppearance.Style.CLASSIC);
    }

    @Test public void couiAppDetailsAndAdvancedShareOneModuleProbe() throws Exception {
        sharedModuleNavigation(ReleaseAppearance.Style.COUI);
    }

    private void sharedModuleNavigation(ReleaseAppearance.Style style) throws Exception {
        var context=RuntimeEnvironment.getApplication();
        ReleaseAppearance.setStyle(context,style);
        var packages = new String[]{"synthetic.shared.one","synthetic.shared.two"};
        var names = new String[]{"共享测试一","共享测试二"};
        for(int i=0;i<packages.length;i++){
            String pkg=packages[i];
            var info=new PackageInfo();
            info.packageName=pkg; info.applicationInfo=new ApplicationInfo();
            info.applicationInfo.packageName=pkg; info.applicationInfo.nonLocalizedLabel=names[i];
            Shadows.shadowOf(context.getPackageManager()).installPackage(info);
            ClientRegistrationStore.state(context,pkg,"").edit()
                    .putString("result","APP_REGISTRATION_ACCEPTED")
                    .putString("registration_id","synthetic-shared-"+i).putString("signer","synthetic").commit();
            var match=new android.content.pm.ResolveInfo();
            match.serviceInfo=new android.content.pm.ServiceInfo();
            match.serviceInfo.packageName=pkg;
            match.serviceInfo.name=pkg+".PushService";
            Shadows.shadowOf(context.getPackageManager()).addResolveInfoForIntent(
                    new Intent(RegistrationCallbackFrame.ACTION),match);
        }
        var controller=Robolectric.buildActivity(ReleaseActivity.class);
        var activity=controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab",1).commit();
        var module=new ReleaseSettingsLayoutTest.FakeZygiskModule();
        module.config+=packages[0]+"\n";
        ReleaseSettingsLayoutTest.useFakeZygiskModule(activity,module);
        controller.setup();
        try {
            var root=activity.getWindow().getDecorView();
            ready();
            for(String name:new String[]{names[0],names[1],names[0]}) {
                click(root,name);ReleaseSettingsLayoutTest.settleMotion();ready();
                ReleaseSettingsLayoutTest.awaitZygisk(activity);ready();
                assertTrue(has(root,"Zygisk 伪装"));
                assertTrue(has(root,"伪装为 一加 15"));
                assertEquals("App navigation must not re-probe",1,module.reads.get());
                activity.onBackPressed();ReleaseSettingsLayoutTest.settleMotion();ready();
            }
            click(root,"设置");ReleaseSettingsLayoutTest.settleMotion();ready();
            for(int i=0;i<2;i++){
                click(root,"高级设置");ReleaseSettingsLayoutTest.settleMotion();ready();
                ReleaseSettingsLayoutTest.awaitZygisk(activity);ready();
                assertTrue(ConsoleSemantics.enabled(root,"Zygisk 目标应用"));
                assertTrue(ConsoleSemantics.enabled(root,"伪装机型"));
                assertTrue(has(root,"1 个应用"));
                assertEquals("Advanced navigation must not re-probe",1,module.reads.get());
                activity.onBackPressed();ReleaseSettingsLayoutTest.settleMotion();ready();
            }
        } finally {controller.pause().stop().destroy();}
    }

    @Test public void zygiskAvailabilityMatchesAdjacentClientSwitchDescription() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class).create();
        try {
            var activity = controller.get();
            var ui = new ReleaseUi(activity);
            var card = ui.card();
            String description = "失败时由推送服务发送";
            card.addView(ui.clientSwitch(R.drawable.ic_client_send, "以应用身份推送通知", description,
                    true, true, (button, enabled) -> {}));
            card.addView(ui.divider());
            ReleaseZygisk zygisk = org.robolectric.util.ReflectionHelpers.getField(activity, "zygisk");
            String pkg = "synthetic.description";
            String explanation = "合成模块不可用，保留完整状态说明。" + "详细说明不应截断。".repeat(10);
            org.robolectric.util.ReflectionHelpers.setField(zygisk,"failure",
                    new ZygiskTargetManager.Failure("CONFIG_READ_FAILED",explanation));
            org.robolectric.util.ReflectionHelpers.setField(zygisk,"invalidated",false);
            org.robolectric.util.ReflectionHelpers.setField(zygisk,"checkedAt",android.os.SystemClock.elapsedRealtime());
            zygisk.addSwitch(card, ui, activity, pkg, () -> {});
            var neighbor = text(card, description);
            var note = text(card, explanation);
            assertNotNull(note);
            assertNotNull(neighbor);
            assertEquals(neighbor.getClass(), note.getClass());
            int width = ui.dp(320);
            card.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            card.layout(0, 0, width, card.getMeasuredHeight());
            var previousCopy = (View) neighbor.getParent();
            var modelCopy = (View) note.getParent();
            assertEquals(previousCopy.getLeft(), modelCopy.getLeft());
            assertEquals(neighbor.getLeft(), note.getLeft());
            assertEquals(neighbor.getTop(), note.getTop());
            assertEquals(neighbor.getPaddingStart(), note.getPaddingStart());
            assertTrue(note.getMeasuredHeight() > neighbor.getMeasuredHeight());
            assertTrue(ReleaseSettingsLayoutTest.displayedText(note).toString().endsWith(explanation));
        } finally {
            controller.destroy();
        }
    }

    @Test public void registrationIdUsesWrappedSelectableTextAndKeepsEmptyState() throws Exception {
        var context=RuntimeEnvironment.getApplication();
        String app="synthetic.registration.wrap";
        String id="synthetic-"+"long-value-".repeat(18);
        installLauncher(context,app,"注册标识测试");
        ClientRegistrationStore.state(context,app,"").edit().putString("client_package",app)
                .putString("result","APP_REGISTRATION_ACCEPTED").putString("registration_id",id)
                .putString("signer","synthetic").commit();
        var match=new android.content.pm.ResolveInfo();
        match.serviceInfo=new android.content.pm.ServiceInfo();
        match.serviceInfo.packageName=app; match.serviceInfo.name=app+".PushService";
        Shadows.shadowOf(context.getPackageManager()).addResolveInfoForIntent(
                new Intent(RegistrationCallbackFrame.ACTION),match);
        var controller=Robolectric.buildActivity(ReleaseActivity.class);
        var activity=controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab",1).commit();
        controller.create().start().resume().visible();
        try {
            ready();
            var root=activity.getWindow().getDecorView();
            click(root,"注册标识测试");
            ReleaseSettingsLayoutTest.settleMotion(); ready();
            assertTrue(has(root,id));
            assertTrue(ClientDetailsProbe.heading(root,"RegistrationID"));
            assertFalse(ClientDetailsProbe.clickable(root,"RegistrationID"));
            assertTrue(ClientDetailsProbe.lineCount(root,id)>1);
            assertFalse(ClientDetailsProbe.textClipped(root,id));

            // Real accessibility selection and copy on the mounted read-only field.
            // Verify actual clipboard bytes, not a mock of TextToolbar.
            compose.longPress(id);
            ready();
            ClientDetailsProbe.select(root,id,0,id.length()); ready();
            assertEquals(0,ClientDetailsProbe.selectionStart(root,id));
            assertEquals(id.length(),ClientDetailsProbe.selectionEnd(root,id));
            assertTrue("Read-only registration exposes Copy",ClientDetailsProbe.copy(root,id));
            var clipboard=(android.content.ClipboardManager)activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            assertNotNull(clipboard.getPrimaryClip());
            assertEquals(id,clipboard.getPrimaryClip().getItemAt(0).coerceToText(activity).toString());
            ClientDetailsProbe.tap(root,"RegistrationID");
            ClientRegistrationStore.state(context,app,"").edit().remove("registration_id").commit();
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity,"render");
            ReleaseSettingsLayoutTest.settleMotion(); ready();
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity,"render");
            ready();
            assertTrue(has(root,"未登记"));
            assertFalse(has(root,id));
            assertFalse(ClientDetailsProbe.clickable(root,"RegistrationID"));
        } finally { controller.pause().stop().destroy(); }
    }

    @Test public void reregisterButtonDefersUnregisterAndOpensSelectedClientLauncher() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        String app = "synthetic.reregister";
        String other = "synthetic.reregister.other";
        installLauncher(context, app, "重注册测试");
        ClientRegistrationStore.state(context, app, "").edit()
                .putString("client_package", app).putString("result", "APP_REGISTRATION_ACCEPTED")
                .putString("registration_id", "123456789012").putString("signer", "synthetic").commit();
        ClientRegistrationStore.state(context, other, "").edit()
                .putString("client_package", other).putString("result", "APP_REGISTRATION_ACCEPTED")
                .putString("registration_id", "210987654321").putString("signer", "synthetic").commit();
        var sdk = new android.content.pm.ResolveInfo();
        sdk.serviceInfo = new android.content.pm.ServiceInfo();
        sdk.serviceInfo.packageName = app;
        sdk.serviceInfo.name = app + ".PushService";
        Shadows.shadowOf(context.getPackageManager()).addResolveInfoForIntent(
                new Intent(RegistrationCallbackFrame.ACTION), sdk);
        var edit = context.getSharedPreferences(NotificationLedger.STATE, 0).edit();
        NotificationLedger.append(context, edit, NotificationLedger.entry(app, "", "synthetic-message",
                app, 1, new NotificationPublisher.Result(context.getPackageName(), "local")));
        edit.commit();

        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 1).commit();
        controller.create().start().resume().visible();
        try {
            var root = activity.getWindow().getDecorView();
            ready(); click(root,"重注册测试");
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ReleaseUi.MOTION_PAGE_MS + 100L));
            ready(); click(root,"请求重新注册");
            var dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertNotNull(dialog);
            var decor = dialog.getWindow().getDecorView();
            assertNotNull(text(decor, "请求重新注册？"));
            text(decor, "继续").performClick();

            var state = ClientRegistrationStore.state(context, app, "");
            assertTrue(state.getBoolean("reregister_requested", false));
            assertTrue(ClientRegistrationStore.accepted(context, app, ""));
            assertFalse(state.getBoolean("unregistered", false));
            assertTrue(ClientRegistrationStore.accepted(context, other, ""));
            assertEquals(1, new org.json.JSONObject(context.getSharedPreferences(
                    NotificationLedger.STATE, 0).getString(NotificationLedger.KEY, "{}")).length());
            ready(); assertTrue(has(root,"等待重新注册"));
            var launch = Shadows.shadowOf(activity).getNextStartedActivity();
            assertNotNull(launch);
            assertEquals(app, launch.getPackage());
            assertEquals(Intent.ACTION_MAIN, launch.getAction());
            assertTrue(launch.hasCategory(Intent.CATEGORY_LAUNCHER));
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Config(sdk = 34)
    @Test public void unacceptedRequestIsRecordedWithoutDiscardingStateAndLaunchFailureIsSeparate()
            throws Exception {
        var context = RuntimeEnvironment.getApplication();
        String app = "synthetic.pending";
        installLauncher(context, app, "等待登记");
        var state = ClientRegistrationStore.state(context, app, "");
        state.edit().putString("client_package", app).putString("result", "APP_REGISTRATION_FAILED")
                .putString("failure_class", "SyntheticFailure").commit();
        var client = new ReleaseDashboardState.Client(app, "", "", "APP_REGISTRATION_FAILED",
                false, false, false, false, "0", "", "未固定", true, false, false);
        var noLaunch = new android.content.ContextWrapper(context) {
            @Override public void startActivity(Intent intent) {
                throw new android.content.ActivityNotFoundException("synthetic");
            }
        };
        assertEquals(ReleaseClientControls.ReregistrationOutcome.RECORDED_LAUNCH_FAILED,
                ReleaseClientControls.requestReregistration(noLaunch, client));
        assertTrue(state.getBoolean("reregister_requested", false));
        assertEquals("APP_REGISTRATION_FAILED", state.getString("result", ""));
        assertEquals("SyntheticFailure", state.getString("failure_class", ""));
        assertFalse(ClientRegistrationStore.accepted(context, app, ""));
        assertFalse(state.getBoolean("unregistered", false));
    }

    @Test public void noLauncherDoesNotRecordARequest() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        String app = "synthetic.nolauncher";
        var state = ClientRegistrationStore.state(context, app, "");
        var client = new ReleaseDashboardState.Client(app, "", "", "SDK_DISCOVERED",
                false, false, false, false, "0", "", "未固定", true, false, false);
        try {
            ReleaseClientControls.requestReregistration(context, client);
            fail("No launcher should not record a request");
        } catch (IllegalStateException expected) {
            assertEquals("CLIENT_LAUNCHER", expected.getMessage());
        }
        assertFalse(state.getBoolean("reregister_requested", false));
    }

    @Test public void logSettingsOpenFromMenuAndRetainSwitchState() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 2).commit();
        controller.create().start().resume().visible();
        try {
            var root = activity.getWindow().getDecorView();
            ready();
            assertTrue(has(root,"运行日志"));
            assertFalse(has(root,"记录心跳日志"));
            click(root,"更多");
            var menu = org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView();
            ((View) text(menu, "日志记录设置").getParent()).performClick();
            var main=Shadows.shadowOf(Looper.getMainLooper());
            main.idleFor(Duration.ofMillis(600));
            ready();
            assertTrue(has(root,"保留条数"));
            assertTrue(has(root,"合并重复心跳"));
            click(root,"记录心跳日志");
            ready();
            assertFalse(ServiceEventLog.heartbeatEnabled(activity));
            assertEquals(Boolean.FALSE,ConsoleSemantics.checked(root,"记录心跳日志"));
            click(root,"返回");
            main.idleFor(Duration.ofMillis(600)); ready();
            assertTrue(has(root,"运行日志"));
            assertFalse(has(root,"记录心跳日志"));
            assertFalse(ServiceEventLog.heartbeatEnabled(activity));
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void switchingTabsKeepsHeaderHeightAndShowsVersionOnlyOnStatus() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 0).commit();
        controller.create().start().resume().visible();
        try {
            var main = Shadows.shadowOf(Looper.getMainLooper());
            main.idleFor(Duration.ofMillis(100));
            var root = activity.getWindow().getDecorView();
            ready();
            assertTrue(has(root,"OPush"));
            assertFalse(has(root,"OPush 控制台"));
            String version=activity.getPackageName()+" · "+BuildConfig.VERSION_NAME;
            assertTrue(has(root,version));
            View body=org.robolectric.util.ReflectionHelpers.getField(activity,"body");
            int statusTop=body.getTop();
            assertTrue(statusTop>0);
            click(root,"日志");
            main.idleFor(Duration.ofMillis(500)); ready();
            assertEquals(statusTop,body.getTop());
            assertTrue(has(root,"日志，当前页"));
            assertFalse(has(root,version));
            click(root,"状态");
            main.idleFor(Duration.ofMillis(500)); ready();
            assertTrue(has(root,"OPush"));
            assertFalse(has(root,"OPush 控制台"));
            assertTrue(has(root,version));
            assertEquals(statusTop,body.getTop());
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void rapidNavigationUsesLatestRequestedDestination() throws Exception {
        assertRapidNavigationDestination(false);
    }

    @Test public void rapidNavigationCanReturnToPreviousTab() throws Exception {
        assertRapidNavigationDestination(true);
    }

    private void assertRapidNavigationDestination(boolean returnToAnimatingTab) throws Exception {
        var scaleMethod = android.animation.ValueAnimator.class.getDeclaredMethod("setDurationScale", float.class);
        scaleMethod.setAccessible(true);
        var getScale = android.animation.ValueAnimator.class.getDeclaredMethod("getDurationScale");
        getScale.setAccessible(true);
        float originalScale = (float) getScale.invoke(null);
        boolean originalPaused = org.robolectric.shadows.ShadowChoreographer.isPaused();
        var originalFrameDelay = org.robolectric.shadows.ShadowChoreographer.getFrameDelay();
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        var resolver=activity.getContentResolver();
        String animatorSetting=android.provider.Settings.Global.getString(resolver,android.provider.Settings.Global.ANIMATOR_DURATION_SCALE);
        activity.getPreferences(0).edit().putInt("release_console_tab", 0).commit();
        controller.create().start().resume().visible();
        try {
            var main = Shadows.shadowOf(Looper.getMainLooper());
            main.idleFor(Duration.ofMillis(100));
            ready();
            scaleMethod.invoke(null,1f);
            android.provider.Settings.Global.putFloat(resolver,android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,1f);
            assertTrue(ReleaseUi.motionEnabled(activity));
            // Advance a finite real Compose frame horizon instead of running an endless
            // idling loop while the page animator and periodic dashboard refresh coexist.
            compose.manualFrames();
            var root = activity.getWindow().getDecorView();
            click(root,"应用");
            assertNotNull("First page transition must remain in flight",
                    org.robolectric.util.ReflectionHelpers.getField(activity,"outgoingPage"));
            compose.advance(16);
            click(root,"日志");
            compose.advance(16);
            assertEquals(2,activity.getPreferences(0).getInt("release_console_tab",-1));
            assertTrue(has(root,"日志，当前页"));
            click(root,returnToAnimatingTab ? "应用" : "设置");
            main.idleFor(Duration.ofMillis(500));
            compose.advance(400);
            ready();
            assertTrue(has(root,returnToAnimatingTab ? "应用，当前页" : "设置，当前页"));
            assertEquals(returnToAnimatingTab ? 1 : 3,
                    activity.getPreferences(0).getInt("release_console_tab", -1));
        } finally {
            android.provider.Settings.Global.putString(resolver,android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,animatorSetting);
            scaleMethod.invoke(null, originalScale);
            controller.pause().stop().destroy();
            org.robolectric.shadows.ShadowChoreographer.setPaused(originalPaused);
            org.robolectric.shadows.ShadowChoreographer.setFrameDelay(originalFrameDelay);
        }
    }

    @Test public void logSearchRestoresHeaderAndClearsQueryAfterRapidToggle() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 2).commit();
        ServiceEventLog.record(activity, "SESSION_CONNECTED");
        controller.create().start().resume().visible();
        try {
            var root = activity.getWindow().getDecorView();
            var main = Shadows.shadowOf(Looper.getMainLooper());
            main.idleFor(Duration.ofMillis(500));
            ready();
            click(root,"搜索"); ready();
            ClientDetailsProbe.setText(root,"搜索事件、应用或包名","nonexistent-event");
            ready();
            click(root,"取消"); ready(); click(root,"搜索");
            main.idleFor(Duration.ofMillis(500)); ready();
            assertEquals("",ClientDetailsProbe.editableText(root,"搜索事件、应用或包名"));
            activity.onBackPressed();
            main.idleFor(Duration.ofMillis(500)); ready();
            assertTrue(has(root,"搜索"));
            assertFalse(has(root,"搜索事件、应用或包名"));
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void logsMenuOffersTextAndDiagnosticZip() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 2).commit();
        ServiceEventLog.record(activity, "UI_PING_REQUESTED");
        controller.create().start().resume().visible();
        try {
            ready();
            var root=activity.getWindow().getDecorView();
            assertFalse(has(root,"导出诊断包"));
            click(root,"更多");
            var window=org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow();
            assertEquals(R.style.ReleaseLogMenuAnimation,window.getAttributes().windowAnimations);
            var menu=window.getDecorView();
            for(String title:java.util.List.of("日志记录设置","查看原始日志","导出日志（TXT）","导出诊断包","清空日志")){
                var label=(TextView)text(menu,title);
                assertNotNull(title,label.getCompoundDrawablesRelative()[0]);
                int color=title.equals("清空日志")?R.color.opush_log_clear:R.color.opush_ink;
                assertEquals(title,activity.getColor(color),label.getCurrentTextColor());
            }
            ((View)text(menu,"导出诊断包").getParent()).performClick();
            var intent=Shadows.shadowOf(activity).getNextStartedActivityForResult().intent;
            assertEquals(Intent.ACTION_CREATE_DOCUMENT,intent.getAction());
            assertEquals("application/zip",intent.getType());
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void partialLogSelectionSurvivesRefreshUntilDeselected() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 2).commit();
        ServiceEventLog.record(activity, "UI_PING_REQUESTED");
        controller.create().start().resume().visible();
        try {
            ready();
            var root=activity.getWindow().getDecorView();
            activity.openLogPage(ReleaseLogs.Page.RAW);
            var main=Shadows.shadowOf(Looper.getMainLooper());
            main.idleFor(Duration.ofMillis(600)); ready();
            String label="原始运行日志";
            assertTrue(has(root,label));
            int oldId=ConsoleSemantics.id(root,label);
            var bounds=ClientDetailsProbe.bounds(root,label);
            var pos=new int[2]; root.getLocationInWindow(pos);
            float x=bounds.left+10-pos[0], y=bounds.top+10-pos[1];
            long now=android.os.SystemClock.uptimeMillis();
            var down=android.view.MotionEvent.obtain(now,now,android.view.MotionEvent.ACTION_DOWN,x,y,0);
            root.dispatchTouchEvent(down); down.recycle();
            main.idleFor(Duration.ofSeconds(2));
            assertEquals(oldId,ConsoleSemantics.id(root,label));
            var up=android.view.MotionEvent.obtain(now,android.os.SystemClock.uptimeMillis(),android.view.MotionEvent.ACTION_UP,x,y,0);
            root.dispatchTouchEvent(up); up.recycle(); ready();
            ClientDetailsProbe.select(root,label,2,6); ready();
            String before=ClientDetailsProbe.editableText(root,label);
            ServiceEventLog.record(activity,"UI_ICON_REFRESH_REQUESTED");
            main.idleFor(Duration.ofSeconds(5)); ready();
            assertEquals(oldId,ConsoleSemantics.id(root,label));
            assertEquals(2,ClientDetailsProbe.selectionStart(root,label));
            assertEquals(6,ClientDetailsProbe.selectionEnd(root,label));
            assertEquals(before,ClientDetailsProbe.editableText(root,label));
            ClientDetailsProbe.select(root,label,6,6); ready();
            main.idleFor(Duration.ofSeconds(2)); ready();
            assertEquals(ServiceEventLog.read(activity),ClientDetailsProbe.editableText(root,label));
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void zygiskEditorUsesVisualAppListAndSavesSelection() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        String app = "synthetic.zygisk";
        var info = new PackageInfo();
        info.packageName = app;
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.packageName = app;
        info.applicationInfo.nonLocalizedLabel = "Zygisk 测试应用";
        info.applicationInfo.flags = 0;
        var activityInfo = new android.content.pm.ActivityInfo();
        activityInfo.packageName = app;
        activityInfo.name = app + ".MainActivity";
        activityInfo.applicationInfo = info.applicationInfo;
        var match = new android.content.pm.ResolveInfo();
        match.activityInfo = activityInfo;
        var manager = Shadows.shadowOf(context.getPackageManager());
        manager.installPackage(info);
        manager.addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER), match);

        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        var module = new ReleaseSettingsLayoutTest.FakeZygiskModule();
        module.config += app + "\n";
        ReleaseSettingsLayoutTest.useFakeZygiskModule(activity, module);
        controller.create().start().resume().visible();
        try {
            var root = activity.getWindow().getDecorView();
            assertNull(text(root, "仅异常断开时常驻通知"));
            assertNull(text(root, "五秒重复包折叠"));
            assertNull(text(root, "关联拉起切断"));
            openAdvanced(root,activity);
            var dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertNotNull(dialog);
            assertTrue(dialog.isShowing());
            var worker = (java.util.concurrent.ExecutorService)
                    org.robolectric.util.ReflectionHelpers.getField(activity, "zygiskWorker");
            worker.submit(() -> {}).get(5, java.util.concurrent.TimeUnit.SECONDS);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            var decor = dialog.getWindow().getDecorView();
            assertNotNull(text(decor, "Zygisk 目标应用"));
            assertNotNull(text(decor, "Zygisk 测试应用"));
            assertNotNull(text(decor, app));
            assertNotNull(text(decor, "已选择 1 个应用"));
            assertNull(text(decor, "每行一个应用包名"));
            assertNull(text(decor, "选择需要伪装制造商的应用。Root 不可用时仅保存本地草稿；"
                    + "保存后重启目标应用进程生效。"));
            assertNull(text(decor, "正在读取应用列表与 Zygisk 配置…"));
            assertNotNull(description(decor, "关闭 Zygisk 目标应用"));
            var toggle = description(decor, "Zygisk 测试应用，Zygisk 伪装，已开启");
            assertNotNull(toggle);
            toggle.performClick();
            assertNotNull(text(decor, "已选择 0 个应用"));

            var search = findInput(decor);
            assertNotNull(search);
            search.setText("no-match");
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertNull(text(decor, "Zygisk 测试应用"));
            assertNotNull(text(decor, "没有匹配的应用"));
            search.setText("");
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            toggle = description(decor, "Zygisk 测试应用，Zygisk 伪装，已关闭");
            assertNotNull(toggle);
            toggle.performClick();
            assertNotNull(text(decor, "已选择 1 个应用"));

            text(decor, "保存").performClick();
            worker.submit(() -> {}).get(5, java.util.concurrent.TimeUnit.SECONDS);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertFalse(dialog.isShowing());
            assertTrue(module.config.contains(app));
            assertEquals(1, module.writes.get());
            assertTrue(activity.getSharedPreferences("zygisk_targets", 0).getString("value", "").contains(app));
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void zygiskEditorHeaderCloseDismissesDialog() throws Exception {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        ReleaseSettingsLayoutTest.useFakeZygiskModule(activity, new ReleaseSettingsLayoutTest.FakeZygiskModule());
        controller.create().start().resume().visible();
        try {
            var root = activity.getWindow().getDecorView();
            openAdvanced(root,activity);
            var dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertNotNull(dialog);
            assertTrue(dialog.isShowing());
            var close = description(dialog.getWindow().getDecorView(),
                    "关闭 Zygisk 目标应用");
            assertNotNull(close);
            close.performClick();
            assertFalse(dialog.isShowing());
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void zygiskEditorDoesNotSaveLocalDraftWhenModuleDisappears() throws Exception {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        var module = new ReleaseSettingsLayoutTest.FakeZygiskModule();
        String original = module.config + "synthetic.zygisk\n";
        module.config = original;
        ReleaseSettingsLayoutTest.useFakeZygiskModule(activity, module);
        controller.create().start().resume().visible();
        try {
            var root = activity.getWindow().getDecorView();
            openAdvanced(root,activity);
            var dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            ReleaseSettingsLayoutTest.awaitZygisk(activity);
            var decor = dialog.getWindow().getDecorView();
            assertTrue(text(decor, "保存").isEnabled());
            assertEquals("synthetic.zygisk\n", activity.getSharedPreferences("zygisk_targets", 0).getString("value", ""));
            var toggle = description(decor, "synthetic.zygisk，Zygisk 伪装，已开启");
            assertNotNull(toggle);
            toggle.performClick();
            module.failure = "MODULE_DISABLED";
            text(decor, "保存").performClick();
            ReleaseSettingsLayoutTest.awaitZygisk(activity);
            assertTrue(dialog.isShowing());
            assertFalse(text(decor, "保存").isEnabled());
            assertTrue(text(decor, "取消").isEnabled());
            assertNotNull(text(decor, "模块不可用，无法确认保存结果"));
            assertEquals(original, module.config);
            assertEquals(0, module.writes.get());
            assertEquals("synthetic.zygisk\n", activity.getSharedPreferences("zygisk_targets", 0).getString("value", ""));
            ready();
            assertFalse(ConsoleSemantics.enabled(root,"Zygisk 目标应用"));
            assertFalse(ConsoleSemantics.enabled(root,"伪装机型"));
            text(decor, "取消").performClick();
        } finally {
            controller.pause().stop().destroy();
        }
    }

    private static TextView selectable(View view) {
        if (view instanceof TextView text && text.isTextSelectable()) return text;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                var match = selectable(group.getChildAt(i));
                if (match != null) return match;
            }
        }
        return null;
    }

    private static void installLauncher(android.content.Context context, String app, String label) {
        var info = new PackageInfo();
        info.packageName = app;
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.packageName = app;
        info.applicationInfo.nonLocalizedLabel = label;
        var launcher = new android.content.pm.ActivityInfo();
        launcher.packageName = app;
        launcher.name = app + ".MainActivity";
        launcher.applicationInfo = info.applicationInfo;
        info.activities = new android.content.pm.ActivityInfo[]{launcher};
        var manager = Shadows.shadowOf(context.getPackageManager());
        manager.installPackage(info);
        var resolved = new android.content.pm.ResolveInfo();
        resolved.activityInfo = launcher;
        resolved.resolvePackageName = app;
        manager.addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app), resolved);
    }

    private static View text(View view, String value) {
        return find(view, value, false);
    }

    private static View description(View view, String value) {
        return find(view, value, true);
    }

    private static View descriptionStartingWith(View view, String value) {
        var description = view.getContentDescription();
        if (description != null && description.toString().startsWith(value)) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                var match = descriptionStartingWith(group.getChildAt(i), value);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static android.widget.EditText findInput(View view) {
        if (view instanceof android.widget.EditText input) return input;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                var match = findInput(group.getChildAt(i));
                if (match != null) return match;
            }
        }
        return null;
    }

    private static View find(View view, String value, boolean description) {
        CharSequence actual = description ? view.getContentDescription()
                : ReleaseSettingsLayoutTest.displayedText(view);
        if (actual != null && value.contentEquals(actual)) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                var match = find(group.getChildAt(i), value, description);
                if (match != null) return match;
            }
        }
        return null;
    }
}
