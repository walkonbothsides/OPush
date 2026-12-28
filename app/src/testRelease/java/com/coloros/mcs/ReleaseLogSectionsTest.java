package com.coloros.mcs;

import static org.junit.Assert.*;
import android.animation.ValueAnimator;
import android.provider.Settings;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.android.controller.ActivityController;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,qualifiers="zh-rCN-w400dp-h760dp-notnight")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ReleaseLogSectionsTest {
    @Rule public ControlComposeProbe ui = new ControlComposeProbe();
    private ActivityController<ReleaseActivity> controller(boolean motion) throws Exception {
        var c=Robolectric.buildActivity(ReleaseActivity.class);
        var a=c.get();a.getPreferences(0).edit().putInt("release_console_tab",2).commit();
        ReleaseAppearance.setStyle(a,ReleaseAppearance.Style.CLASSIC);
        Settings.Global.putFloat(a.getContentResolver(),Settings.Global.ANIMATOR_DURATION_SCALE,motion?1f:0f);
        return c;
    }
    private ReleaseLogs logs(ReleaseActivity a){return ReflectionHelpers.getField(a,"logs");}

    @Test public void sharedPillProgressReversesWithoutJumpAndCoalescesRefresh() throws Exception{
        var c=controller(true);var a=c.get();
        ServiceEventLog.record(a,"SESSION_CONNECTED");
        c.setup();
        try{
            ui.idle();
            ui.assertDeck(0f);ui.exists("连接");ui.absent("长连接");
            String originalHeadline=ReleaseDashboardState.read(a).connectionHeadline();
            ui.stopClock();
            ui.click("诊断信息");ui.frame(96);
            float half=ui.pillProgress();assertTrue("Animation in flight: "+half,half>0f&&half<1f);
            ui.assertDeck(half);
            ui.absent("连接");ui.diagnosticExists(originalHeadline);
            ui.absent("接收时间");ui.touch("推送接收");ui.absent("接收时间");
            // Observe the real snapshot while an actual dashboard change arrives mid-transition.
            ServiceEventLog.record(a,"UI_ICON_REFRESH_REQUESTED");
            a.getSharedPreferences(ReleaseServiceController.STATE,0).edit().putBoolean("enabled",true).commit();
            a.getSharedPreferences(CnSessionService.STATE,0).edit().putString("phase","BACKOFF")
                    .putBoolean("message_blocked",false).commit();
            logs(a).refresh(ReleaseDashboardState.read(a));
            ui.frame(16);ui.diagnosticExists(originalHeadline);
            float beforeReverse=ui.pillProgress();
            ui.click("运行日志");
            assertEquals(beforeReverse,ui.pillProgress(),.08f);
            ui.frame(80);
            float reverse=ui.pillProgress();assertTrue("Reverse should continue from live position",reverse<beforeReverse);
            ui.assertDeck(reverse);
            ui.click("诊断信息");assertEquals(reverse,ui.pillProgress(),.08f);
            ui.frame(460);ui.assertDeck(1f);
            ui.diagnosticExists("连接中断，正在重试");ui.absent("连接");ui.exists("长连接");
            ui.click("运行日志");ui.frame(460);ui.assertDeck(0f);
            ui.exists("连接");ui.absent("长连接");
        }finally{ui.resumeClock();c.pause().stop().destroy();}
    }

    @Test public void disabledMotionSnapsAndKeepsFilterAndScrollPanes() throws Exception{
        var c=controller(false);var a=c.get();
        c.setup();
        try{
            for(int i=0;i<50;i++)ServiceEventLog.record(a,i%2==0?"SESSION_CONNECTED":"SESSION_BACKOFF");
            logs(a).refresh(ReleaseDashboardState.read(a));ui.idle();
            ui.click("连接");ui.selected("连接");
            ui.scrollByTag("log_timeline_list",260f);ui.idle();
            float position=ui.scrollValue("log_timeline_list");
            assertTrue("Expected scrolled timeline",position>0f);
            ui.click("诊断信息");ui.idle();
            ui.assertDeck(1f);ui.absent("连接");
            // Expand actual diagnostic categories by scrolling their lazy list into view.
            for(String field:new String[]{"推送接收","通知发布","通知委托","通知图片"}){
                ui.scrollTagToLabel("log_diagnostics",field);ui.click(field);ui.idle();
            }
            ui.scrollByTag("log_diagnostics",-120f);ui.idle();
            float diagnosticPosition=ui.scrollValue("log_diagnostics");
            assertTrue("Expected a scrollable diagnostic pane",diagnosticPosition>0f);
            ui.click("运行日志");ui.idle();ui.assertDeck(0f);
            ui.selected("连接");assertEquals(position,ui.scrollValue("log_timeline_list"),.01f);
            ui.click("诊断信息");ui.idle();ui.assertDeck(1f);
            assertEquals(diagnosticPosition,ui.scrollValue("log_diagnostics"),.01f);
        }finally{c.pause().stop().destroy();}
    }

    @Test public void actualDashboardPollKeepsVisibleDiagnosticAnchor() throws Exception{
        var c=controller(false);var a=c.get();
        a.getSharedPreferences(CnNotificationReceipt.STATE,0).edit()
                .putString("notification_image_status","合成大图甲").commit();
        c.setup();
        try{
            ui.idle();ui.click("诊断信息");ui.idle();
            for(String field:new String[]{"推送接收","通知发布","通知委托","通知图片"}){
                ui.scrollTagToLabel("log_diagnostics",field);ui.click(field);ui.idle();
            }
            ui.scrollByTag("log_diagnostics",-42f);ui.idle();
            assertEquals(2,ui.groupCount("通知图片","合成大图甲"));
            float position=ui.scrollValue("log_diagnostics"),anchor=ui.position("通知图片");
            int height=ui.groupHeight("通知图片"),id=ui.id("通知图片");
            assertTrue(position>0f && position<ui.scrollMaximum("log_diagnostics"));
            a.getSharedPreferences(CnNotificationReceipt.STATE,0).edit().putString("notification_image_status","合成大图乙").commit();
            // Let the production Activity's actual 1500 ms polling callback observe durable state.
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                    .idleFor(java.time.Duration.ofMillis(1520));ui.idle();
            assertEquals(2,ui.groupCount("通知图片","合成大图乙"));
            assertEquals(height,ui.groupHeight("通知图片"));assertEquals(id,ui.id("通知图片"));
            assertEquals(position,ui.scrollValue("log_diagnostics"),.01f);
            assertEquals(anchor,ui.position("通知图片"),1f);
        }finally{c.pause().stop().destroy();}
    }
    @Test @Config(qualifiers="zh-rCN-w320dp-h568dp-night")
    public void narrowDiagnosticsShowsCompleteFieldsAndKeepsStableExpandedRows() throws Exception{
        var c=controller(false);var a=c.get();
        var config=new android.content.res.Configuration(a.getResources().getConfiguration());config.fontScale=1.35f;
        a.getResources().updateConfiguration(config,a.getResources().getDisplayMetrics());
        try{
            String exception="synthetic.example.deep."+"VeryLongFailureClass".repeat(10);
            String target="synthetic.example."+"longpackage".repeat(9);
            String summary="已启用；合成诊断示例，多应用通知委托验证失败，保留所有实际状态和各阶段信息。";

            a.getSharedPreferences(NotificationPublisher.DIAGNOSTIC_STATE,0).edit()
                    .putString("stage","SYNTHETIC_PUBLISH").putString("notify_result","SYNTHETIC_FAILURE")
                    .putString("exception_class",exception).putBoolean("delegate_query",true)
                    .putBoolean("target_channel_exists",false).putLong("updated_at",123456789L).commit();
            a.getSharedPreferences(CnNotificationReceipt.STATE,0).edit()
                    .putString("notification_image_status","合成大图状态").putString("notification_option_icon_status","合成小图状态").commit();
            c.setup();
            // This narrow fixture deliberately injects a synthetic delegation snapshot. Keep the
            // scheduled real snapshot from replacing it during long Compose test scrolling; the
            // separate motion test exercises live refresh. Explicit refresh below still uses real UI.
            ReflectionHelpers.<android.os.Handler>getField(a,"handler").removeCallbacks(ReflectionHelpers.<Runnable>getField(a,"refresh"));
            a.getSharedPreferences(ReleaseServiceController.STATE,0).edit().putBoolean("enabled",true).commit();
            a.getSharedPreferences(CnSessionService.STATE,0).edit().putString("phase","BACKOFF").putBoolean("message_blocked",false).commit();
            long retry=123456789L;
            var item=new RootNotificationDelegation.ClientDiagnostic(target,"通知频道","VERIFY_FAILED","VERIFY_DELEGATE","SyntheticException",7,0L,retry);
            ReleaseDashboardState state=ReleaseDashboardState.read(a);
            ReflectionHelpers.setField(state,"delegationDiagnostics",java.util.List.of(item));
            ReflectionHelpers.setField(state,"delegationSummary",summary);ReflectionHelpers.setField(state,"delegationStatus","VERIFY_FAILED");
            ReflectionHelpers.setField(state,"delegationEnabled",true);
            logs(a).refresh(state);ui.idle();
            ui.click("诊断信息");ui.idle();
            ui.diagnosticExists("连接中断，正在重试");assertEquals(new ReleaseUi(a).WARNING,ui.diagnosticTextColor("连接中断，正在重试"));
            ui.diagnosticPrimaryNonClickable("长连接");
            for(String label:new String[]{"连接区域","长连接时长","上次心跳","最近异常"}) ui.groupExists("长连接",label);
            ui.scrollTagToLabel("log_diagnostics","推送接收");ui.click("推送接收");
            ui.groupExists("推送接收","接收时间");ui.groupExists("推送接收","近 24 小时通知");
            ui.scrollTagToLabel("log_diagnostics","通知发布");
            ui.groupExists("通知发布","SYNTHETIC_FAILURE");ui.groupExists("通知发布","SYNTHETIC_PUBLISH");
            ui.wrapsWithoutEllipsis(exception);
            ui.scrollTagToLabel("log_diagnostics","通知委托");
            ui.exists(summary);
            if(!ui.diagnosticHas(target)){ui.click("通知委托");ui.idle();}
            ui.exists(target);
            for(String field:new String[]{"范围","通知频道","状态","设置后的回读验证失败","阶段","VERIFY_DELEGATE","错误","SyntheticException","退出码","7","计划重试",ReleaseUi.date(retry)})ui.groupExists("通知委托",field);
            ui.scrollTagToLabel("log_diagnostics","通知图片");
            ui.click("通知图片");ui.idle();
            ui.exists("合成小图状态");ui.exists("图标模式");ui.exists("强调色");
            // Deliberately move off the bottom clamp, retaining the visible image-card anchor.
            ui.scrollByTag("log_diagnostics",-42f);ui.idle();
            float position=ui.scrollValue("log_diagnostics");assertTrue(position>0f);
            assertTrue("Refresh fixture must not be bottom-clamped",position<ui.scrollMaximum("log_diagnostics"));
            int imageHeight=ui.groupHeight("通知图片");
            int card=ui.id("通知图片"), detail=ui.id("合成小图状态");
            float imageCardTop=ui.position("通知图片");
            a.getSharedPreferences(CnNotificationReceipt.STATE,0).edit().putString("notification_image_status","合成大图已更新").commit();
            logs(a).refresh(state);ui.idle();
            assertEquals(card,ui.id("通知图片"));assertEquals(detail,ui.id("合成小图状态"));
            assertEquals(2,ui.groupCount("通知图片","合成大图已更新"));
            assertEquals("Equal-height refresh fixture",imageHeight,ui.groupHeight("通知图片"));assertEquals(position,ui.scrollValue("log_diagnostics"),.01f);
            assertEquals(imageCardTop,ui.position("通知图片"),1f);
            ui.exists("合成小图状态"); // Expanded state remains after refresh.
            ui.scrollTagToLabel("log_diagnostics","通知委托");ui.exists(target);
            ui.scrollTagToLabel("log_diagnostics","通知发布");ui.wrapsWithoutEllipsis(exception);
        }finally{c.pause().stop().destroy();}
    }
}
