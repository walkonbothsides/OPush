package com.coloros.mcs;

import static org.junit.Assert.*;
import android.view.View;
import android.view.ViewGroup;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers="zh-rCN-w400dp-h760dp-notnight")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
public class ReleaseIconRefreshTest {
    @org.junit.Rule public ControlComposeProbe ui = new ControlComposeProbe();
    @Test public void compactLibraryShowsOnlyRelevantTimesAndDisablesBusyAction() {
        var app = org.robolectric.RuntimeEnvironment.getApplication();
        long now = System.currentTimeMillis();
        app.getSharedPreferences(NotificationIconCatalog.STATE, 0).edit()
                .putString("status", "ready").putLong("last_success", now)
                .putLong("last_attempt", now).commit();
        var state = ReleaseDashboardState.read(app);
        var ready = ConsoleForm.iconUpdate("已是最新", state, () -> {});
        assertTrue(ready.getDetail().startsWith("上次更新  今天"));
        assertFalse(ready.getDetail().contains("上次尝试"));
        assertTrue(ready.getEnabled());
        ReflectionHelpers.setField(state, "iconStatus", "updating");
        assertFalse(ConsoleForm.iconUpdate("正在更新", state, () -> {}).getEnabled());
        for (String failure : new String[]{"update_failed", "interrupted"}) {
            ReflectionHelpers.setField(state, "iconStatus", failure);
            var retry = ConsoleForm.iconUpdate("更新失败", state, () -> {});
            assertTrue(retry.getDetail().contains("上次尝试"));
            assertTrue(retry.getDetail().contains("上次成功"));
            assertTrue(retry.getEnabled());
        }
    }

    @Test public void removedStatusRowsStayGoneAndProxyDialogsUseAppStyle() {
        ReflectionHelpers.setStaticField(NotificationIconCatalog.class, "current", null);
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        ReleaseAppearance.setStyle(activity,ReleaseAppearance.Style.CLASSIC);
        android.provider.Settings.Global.putFloat(activity.getContentResolver(),android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,0f);
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        activity.getSharedPreferences(NotificationIconCatalog.STATE, 0).edit()
                .putString("status", "updating").putString("detail", "fetch: TimeoutException").commit();
        controller.create().start().resume().visible();
        try {
            ui.idle();
            ui.click("通知图标");ui.click("图标库");
            ui.exists("更新状态");
            ui.absent("上次更新已中断，可重试");
            ui.exists("更新中断");
            ui.absent("fetch: TimeoutException");
            ui.absent("ANIP 图标匹配");
            ui.absent("按包名匹配，无需应用列表授权");
            ui.absent("应用列表权限");
            ui.enabled("更新图标库",true);
            ui.click("下载线路");
            var choice = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertNotNull(choice);
            assertNotNull(description(choice.getWindow().getDecorView(),"gh-proxy.com"));
            description(choice.getWindow().getDecorView(), "gh-proxy.com").performClick();
            assertEquals("https://gh-proxy.com", NotificationIconCatalog.proxy(activity));
            ui.idle();ui.click("下载线路");
            choice = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            description(choice.getWindow().getDecorView(), "自定义").performClick();
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            var custom = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            var input = findInput(custom.getWindow().getDecorView());
            assertNotNull(input);
            input.setText("https://example.com/proxy/");
            text(custom.getWindow().getDecorView(), "保存").performClick();
            assertEquals("https://example.com/proxy", NotificationIconCatalog.proxy(activity));
        } finally {
            controller.pause().stop().destroy();
        }
    }

    private android.widget.EditText findInput(View view) {
        if (view instanceof android.widget.EditText input) return input;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            var found = findInput(group.getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    private View description(View view, String value) {
        var description = view.getContentDescription();
        if (description != null && value.contentEquals(description)) return view;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            var found = description(group.getChildAt(i), value);
            if (found != null) return found;
        }
        return null;
    }

    private View text(View view, String value) {
        if (view instanceof android.widget.TextView label && value.contentEquals(label.getText())) return view;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            var found = text(group.getChildAt(i), value);
            if (found != null) return found;
        }
        return null;
    }
}
