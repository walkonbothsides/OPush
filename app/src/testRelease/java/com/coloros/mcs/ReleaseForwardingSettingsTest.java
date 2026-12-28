package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.Context;
import android.provider.Settings;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.widget.EditText;
import android.widget.ScrollView;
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
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 35, qualifiers = "zh-rCN-w400dp-h760dp-notnight")
public class ReleaseForwardingSettingsTest {
    @Rule public ControlComposeProbe ui = new ControlComposeProbe();

    private ActivityController<ReleaseActivity> controller() {
        var controller=Robolectric.buildActivity(ReleaseActivity.class);
        var a=controller.get();
        ReleaseAppearance.setStyle(a, ReleaseAppearance.Style.CLASSIC);
        Settings.Global.putFloat(a.getContentResolver(),Settings.Global.ANIMATOR_DURATION_SCALE,0f);
        a.getPreferences(0).edit().putInt("release_console_tab",3).commit();
        a.getSharedPreferences("notification_forwarding",Context.MODE_PRIVATE).edit().clear().commit();
        return controller;
    }
    private void open(ReleaseActivity a){
        ui.click("通知转发");
        ui.idle();
        assertPage(a,ReleaseSettings.Page.FORWARDING);
    }
    private void assertPage(ReleaseActivity a,ReleaseSettings.Page page){
        assertEquals(page,ReflectionHelpers.<ReleaseSettings>getField(a,"settings").page);
    }
    private EditText editor(ReleaseActivity a,String label){
        var e=ui.editor(a.getWindow().getDecorView(),label);
        assertNotNull(label,e);
        return e;
    }
    private void refresh(ReleaseActivity a){ReflectionHelpers.callInstanceMethod(a,"render");ui.idle();}
    @Test public void singlePageDropdownAndMasterRequireSavedConfiguration(){
        var c=controller();var a=c.get();
        c.setup();
        try{
            ui.idle();
            // Three visible content groups: service, independent forwarding, then general.
            assertTrue(ui.top("推送服务")<ui.top("设备与权限"));
            assertTrue(ui.top("设备与权限")<ui.top("通知转发"));
            assertTrue(ui.top("通知转发")<ui.top("通知图标"));
            assertTrue(ui.top("通知图标")<ui.top("高级设置"));
            ui.rowWith("通知转发","未配置");
            open(a);
            ui.checked("自动转发",false);ui.enabled("自动转发",false);
            ui.exists("服务器地址");ui.exists("ntfy 配置");ui.absent("启用渠道");
            assertEquals(1,ui.switchCount());
            assertEquals(2,NotificationForwarding.channels(a).size());
            assertEquals(NotificationForwarding.NTFY_ID,NotificationForwarding.selectedChannel(a));
            ui.assertClassicChannelAlignment();
            ui.chooseNtfy();assertPage(a,ReleaseSettings.Page.FORWARDING);
            ui.assertClassicChannelAlignment();
            assertFalse(NotificationForwarding.masterEnabled(a));
            EditText server=editor(a,"服务器地址"),topic=editor(a,"Topic"),token=editor(a,"访问令牌（选填）");
            assertEquals("https://ntfy.sh",server.getText().toString());
            assertEquals("",topic.getText().toString());assertEquals("",token.getText().toString());
            assertTrue(token.getTransformationMethod() instanceof PasswordTransformationMethod);
            var font=android.graphics.Typeface.create(a.getResources().getFont(R.font.oppo_sans),400,false);
            assertEquals(font,server.getTypeface());
            assertEquals(font,topic.getTypeface());
            assertEquals(font,token.getTypeface());
            assertEquals(server.getTextSize(),topic.getTextSize(),.01f);
            assertEquals(server.getTextSize(),token.getTextSize(),.01f);
            assertFalse(server.getIncludeFontPadding());assertFalse(topic.getIncludeFontPadding());assertFalse(token.getIncludeFontPadding());
            var root=a.getWindow().getDecorView();
            assertEquals(14f,LegacySettingsProbe.textSize(root,"服务器地址"),.01f);
            assertEquals(14f,LegacySettingsProbe.textSize(root,"Topic"),.01f);
            assertEquals(14f,LegacySettingsProbe.textSize(root,"访问令牌（选填）"),.01f);
            assertFalse(token.isSaveEnabled());assertFalse(token.isSaveFromParentEnabled());
            assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO,token.getImportantForAutofill());
            assertTrue((token.getImeOptions() & android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)!=0);
            assertTrue(ui.position("保存配置")>ui.position("访问令牌（选填）"));
            ui.substring("公开主题不等于私密");
            ui.noSubstring("私有主题可填写该服务器提供的访问令牌");
            ui.noSubstring("保存配置会关闭自动转发");
            // Initial official root is a draft and must never configure/activate a destination.
            assertFalse(NotificationForwarding.settings(a).configured());
            assertEquals("",NotificationForwarding.settings(a).server());
            ui.exists("未配置 · 请先填写并保存");
            ui.click("保存配置");ui.substring("请输入有效");
            assertFalse(NotificationForwarding.masterEnabled(a));ui.enabled("自动转发",false);
            assertEquals("",NotificationForwarding.settings(a).topic());
            refresh(a);
            assertSame(server,editor(a,"服务器地址"));
            assertEquals("https://ntfy.sh",server.getText().toString());assertEquals("",topic.getText().toString());
            server.setText("http://ntfy.invalid");topic.setText("demo");
            ui.idle();ui.click("保存配置");ui.substring("请输入有效");
            assertFalse(NotificationForwarding.settings(a).configured());ui.enabled("自动转发",false);
            assertEquals("http://ntfy.invalid",server.getText().toString());
            server.setText("https://ntfy.invalid:8443");topic.setText("synthetic_topic");
            ui.idle();ui.click("保存配置");ui.idle();
            var saved=NotificationForwarding.settings(a);
            assertEquals("https://ntfy.invalid:8443/",saved.server());assertEquals("synthetic_topic",saved.topic());
            assertTrue(saved.configured());assertFalse(saved.enabled());assertFalse(NotificationForwarding.masterEnabled(a));
            ui.noSubstring("请输入有效");ui.enabled("自动转发",true);ui.checked("自动转发",false);
            ui.click("自动转发");assertTrue(NotificationForwarding.masterEnabled(a));
            int chooser=ui.id("转发渠道");
            topic.setText("edited_topic");refresh(a);
            assertEquals(chooser,ui.id("转发渠道"));assertSame(topic,editor(a,"Topic"));
            assertEquals("edited_topic",topic.getText().toString());
            assertEquals("synthetic_topic",NotificationForwarding.settings(a).topic());
            assertTrue(NotificationForwarding.masterEnabled(a));
            ui.chooseNtfy();
            assertTrue(NotificationForwarding.masterEnabled(a));assertEquals("edited_topic",topic.getText().toString());
            ui.click("保存配置");ui.idle();
            assertFalse(NotificationForwarding.masterEnabled(a));
            assertEquals("edited_topic",NotificationForwarding.settings(a).topic());ui.enabled("自动转发",true);
            topic.setText("unsaved");ui.idle();ui.enabled("自动转发",false);
            token.setText("synthetic-unsaved-token");a.onBackPressed();ui.idle();
            assertEquals("",token.getText().toString());assertFalse(NotificationForwarding.settings(a).hasToken());
            assertPage(a,ReleaseSettings.Page.HOME);ui.rowWith("通知转发","已关闭");
            open(a);
            EditText reopened=editor(a,"Topic");assertNotSame(topic,reopened);
            assertEquals("edited_topic",reopened.getText().toString());assertFalse(NotificationForwarding.masterEnabled(a));
            ui.click("自动转发");assertTrue(NotificationForwarding.masterEnabled(a));
        }finally{c.pause().stop().destroy();}
    }

    @Test @Config(qualifiers="zh-rCN-w320dp-h568dp-night")
    public void privateTokenIsNotPrefilledAndConfigFitsSmallDarkLargeFontWindow(){
        var c=controller();var a=c.get();
        NotificationForwarding.save(a,"https://ntfy.invalid","synthetic-private","synthetic-token",false,
            new NotificationForwarding.TokenVault(){
                public String seal(String token){return "synthetic-sealed-value";}
                public String open(String value){throw new AssertionError("UI must not decrypt token");}
            });
        var config=new android.content.res.Configuration(a.getResources().getConfiguration());config.fontScale=1.35f;
        a.getResources().updateConfiguration(config,a.getResources().getDisplayMetrics());
        c.setup();
        try{
            ui.idle();open(a);
            EditText server=editor(a,"服务器地址"),topic=editor(a,"Topic"),token=editor(a,"访问令牌（选填）");
            assertEquals("",token.getText().toString());assertEquals("https://ntfy.invalid/",server.getText().toString());
            assertEquals("synthetic-private",topic.getText().toString());assertTrue(NotificationForwarding.settings(a).hasToken());
            assertEquals("已保存 · 同服务器留空保留",token.getHint().toString());
            ui.absent("synthetic-token");ui.absent("synthetic-sealed-value");ui.exists("清除已保存令牌");
            View root=a.getWindow().getDecorView();int w=new ReleaseUi(a).dp(320),h=new ReleaseUi(a).dp(568);
            root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
            root.layout(0,0,w,h);
            for(EditText field:new EditText[]{server,topic,token}){
                assertTrue(field.getMeasuredWidth()>0);assertTrue(field.getMeasuredWidth()<=((View)field.getParent()).getMeasuredWidth());
            }
            var scroll=ReflectionHelpers.<ScrollView>getField(a,"scroll");
            assertTrue(scroll.getChildAt(0).getMeasuredHeight()>scroll.getMeasuredHeight());
            // The save action remains reachable by actual scroll from the top.
            scroll.fullScroll(View.FOCUS_DOWN);
            // Wait for the real Android ScrollView's smooth-scroll animation rather
            // than only waiting for Compose idleness (which doesn't drive OverScroller).
            for(int frame=0;frame<30;frame++){
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                        .idleFor(java.time.Duration.ofMillis(16));
                scroll.computeScroll();
            }
            ui.idle();
            assertTrue("Forwarding page scrolls to the saving controls",scroll.getScrollY()>0);
            var saveBounds=LegacySettingsProbe.actionBounds(root,"保存配置");
            int[] location=new int[2];scroll.getLocationInWindow(location);
            assertTrue("Save control visible after scrolling",saveBounds.centerY()>=location[1]
                    && saveBounds.centerY()<=location[1]+scroll.getHeight());
            ui.click("清除已保存令牌");assertTrue(NotificationForwarding.settings(a).hasToken());
            ui.exists("撤销清除令牌");assertEquals("保存后清除令牌",token.getHint().toString());
            ui.click("保存配置");ui.idle();
            assertFalse(NotificationForwarding.settings(a).hasToken());assertFalse(NotificationForwarding.settings(a).enabled());
            assertEquals("",token.getText().toString());
        }finally{c.pause().stop().destroy();}
    }

    @Test public void singlePageRestoresAfterRecreationWithoutUnsavedCredentials(){
        var c=controller();var a=c.get();
        NotificationForwarding.save(a,"https://ntfy.invalid","synthetic-topic","",false);
        c.setup();
        try{
            ui.idle();open(a);
            EditText old=editor(a,"访问令牌（选填）");editor(a,"Topic").setText("unsaved-topic");
            old.setText("synthetic-unsaved-token");ui.idle();
            c.recreate();var restored=c.get();ui.idle();
            assertPage(restored,ReleaseSettings.Page.FORWARDING);
            ui.rowWith("转发渠道","ntfy");assertEquals("",old.getText().toString());
            assertEquals("",editor(restored,"访问令牌（选填）").getText().toString());
            assertEquals("synthetic-topic",editor(restored,"Topic").getText().toString());
            assertFalse(NotificationForwarding.settings(restored).hasToken());assertFalse(NotificationForwarding.masterEnabled(restored));
            restored.onBackPressed();ui.idle();
            assertPage(restored,ReleaseSettings.Page.HOME);ui.rowWith("通知转发","已关闭");
        }finally{c.pause().stop().destroy();}
    }
}
