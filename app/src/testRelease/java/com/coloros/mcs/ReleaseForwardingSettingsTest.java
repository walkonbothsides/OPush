package com.coloros.mcs;

import static org.junit.Assert.*;

import android.content.Context;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.Predicate;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 32)
public class ReleaseForwardingSettingsTest {
    @Test public void singlePageDropdownAndMasterRequireSavedConfiguration() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        activity.getSharedPreferences("notification_forwarding", Context.MODE_PRIVATE).edit().clear().commit();
        controller.setup();
        try {
            var root = activity.getWindow().getDecorView();
            View forwarding = text(root, "通知转发");
            var card = card(forwarding);
            var home = (LinearLayout) card.getParent();
            assertEquals(2, home.indexOfChild(card));
            assertEquals(5, home.getChildCount());
            assertSame(home.getChildAt(0), card(text(root, "推送服务")));
            assertSame(home.getChildAt(4), card(text(root, "高级设置")));
            assertNotNull(description(root, "通知转发，未配置"));

            ReleaseSettingsLayoutTest.open(root, "通知转发");
            ReleaseSettingsLayoutTest.settleMotion();
            var settings = ReflectionHelpers.<ReleaseSettings>getField(activity, "settings");
            assertEquals(ReleaseSettings.Page.FORWARDING, settings.page);
            var overview = ReflectionHelpers.<ReleaseForwardingSettings>getField(settings, "forwarding");
            CompoundButton master = ReflectionHelpers.getField(overview, "masterToggle");
            assertFalse(master.isChecked());
            assertFalse(master.isEnabled());
            assertNotNull(text(root, "服务器地址"));
            assertNotNull(text(root, "ntfy 配置"));
            assertNull(text(root, "启用渠道"));
            assertEquals(1, countSwitches(ReflectionHelpers.getField(overview, "overviewContent")));
            assertEquals(1, NotificationForwarding.channels(activity).size());
            assertEquals(NotificationForwarding.NTFY_ID, NotificationForwarding.selectedChannel(activity));
            View chooser = description(root, "转发渠道，ntfy，点按选择");
            assertNotNull(chooser);
            assertTrue(chooser.isClickable());
            // Actual anchored dropdown contains the real provider, checked; same-page choice.
            root.measure(View.MeasureSpec.makeMeasureSpec(438, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(860, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 438, 860);
            assertTrue(chooser.performClick());
            var menu = ReflectionHelpers.<android.widget.PopupMenu>getField(overview, "menu");
            assertNotNull(menu);
            assertEquals(1, menu.getMenu().size());
            assertEquals("ntfy", menu.getMenu().getItem(0).getTitle().toString());
            assertTrue(menu.getMenu().getItem(0).isChecked());
            assertTrue(menu.getMenu().performIdentifierAction(1, 0));
            menu.dismiss();
            assertEquals(ReleaseSettings.Page.FORWARDING, settings.page);
            assertFalse(NotificationForwarding.masterEnabled(activity));

            var page = ntfyPage(overview);
            EditText server = ReflectionHelpers.getField(page, "server");
            EditText topic = ReflectionHelpers.getField(page, "topic");
            EditText token = ReflectionHelpers.getField(page, "token");
            View error = ReflectionHelpers.getField(page, "error");
            assertEquals("https://ntfy.sh", server.getText().toString());
            assertEquals("", topic.getText().toString());
            assertEquals("", token.getText().toString());
            assertTrue(token.getTransformationMethod() instanceof PasswordTransformationMethod);
            assertFalse(token.isSaveEnabled());
            assertFalse(token.isSaveFromParentEnabled());
            assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO, token.getImportantForAutofill());
            assertNotNull(find(root, view -> ReleaseSettingsLayoutTest.displayedText(view).toString()
                    .contains("公开主题不等于私密")));
            assertNull(find(root, view -> ReleaseSettingsLayoutTest.displayedText(view).toString()
                    .contains("私有主题可填写该服务器提供的访问令牌")));
            assertNull(find(root, view -> ReleaseSettingsLayoutTest.displayedText(view).toString()
                    .contains("保存配置会关闭自动转发")));
            LinearLayout configCard = ReflectionHelpers.getField(page, "configCard");
            assertSame(text(root, "保存配置"), configCard.getChildAt(configCard.getChildCount() - 1));

            // The official default is only a draft, never a configured or active destination.
            assertFalse(page.dirty());
            assertFalse(NotificationForwarding.settings(activity).configured());
            assertEquals("", NotificationForwarding.settings(activity).server());
            assertNotNull(text(root, "未配置 · 请先填写并保存"));
            text(root, "保存配置").performClick();
            assertEquals(View.VISIBLE, error.getVisibility());
            assertFalse(NotificationForwarding.masterEnabled(activity));
            assertFalse(master.isEnabled());
            assertEquals("", NotificationForwarding.settings(activity).topic());
            ReflectionHelpers.callInstanceMethod(activity, "render");
            assertSame(server, ReflectionHelpers.getField(page, "server"));
            assertEquals("https://ntfy.sh", server.getText().toString());
            assertEquals("", topic.getText().toString());

            server.setText("http://ntfy.invalid");
            topic.setText("demo");
            text(root, "保存配置").performClick();
            assertEquals(View.VISIBLE, error.getVisibility());
            assertFalse(NotificationForwarding.settings(activity).configured());
            assertFalse(master.isEnabled());
            assertEquals("http://ntfy.invalid", server.getText().toString());

            server.setText("https://ntfy.invalid:8443");
            topic.setText("synthetic_topic");
            text(root, "保存配置").performClick();
            var saved = NotificationForwarding.settings(activity);
            assertEquals("https://ntfy.invalid:8443/", saved.server());
            assertEquals("synthetic_topic", saved.topic());
            assertTrue(saved.configured());
            assertFalse(saved.enabled());
            assertFalse(NotificationForwarding.masterEnabled(activity));
            assertEquals(View.GONE, error.getVisibility());
            assertTrue(master.isEnabled());
            assertFalse(master.isChecked());

            master.performClick(); // Synthetic config only; no receipt or network.
            assertTrue(NotificationForwarding.masterEnabled(activity));
            ReleaseSettingsLayoutTest.settleMotion();
            topic.setText("edited_topic");
            ReflectionHelpers.callInstanceMethod(activity, "render");
            assertSame(chooser, description(root, "转发渠道，ntfy，点按选择"));
            assertSame(topic, ReflectionHelpers.getField(page, "topic"));
            assertEquals("edited_topic", topic.getText().toString());
            assertEquals("synthetic_topic", NotificationForwarding.settings(activity).topic());
            assertTrue(NotificationForwarding.masterEnabled(activity));
            // Same provider selection cannot disable or implicitly redirect forwarding.
            assertTrue(chooser.performClick());
            menu = ReflectionHelpers.getField(overview, "menu");
            assertTrue(menu.getMenu().performIdentifierAction(1, 0));
            menu.dismiss();
            assertTrue(NotificationForwarding.masterEnabled(activity));
            assertEquals("edited_topic", topic.getText().toString());

            text(root, "保存配置").performClick();
            assertFalse(NotificationForwarding.masterEnabled(activity));
            assertEquals("edited_topic", NotificationForwarding.settings(activity).topic());
            assertTrue(master.isEnabled());

            topic.setText("unsaved");
            assertFalse(master.isEnabled());
            token.setText("synthetic-unsaved-token");
            activity.onBackPressed();
            ReleaseSettingsLayoutTest.settleMotion();
            assertEquals("", token.getText().toString());
            assertFalse(NotificationForwarding.settings(activity).hasToken());
            assertEquals(ReleaseSettings.Page.HOME, settings.page);
            assertNotNull(description(root, "通知转发，已关闭"));
            ReleaseSettingsLayoutTest.open(root, "通知转发");
            ReleaseSettingsLayoutTest.settleMotion();
            EditText reopened = ReflectionHelpers.getField(page, "topic");
            assertNotSame(topic, reopened);
            assertEquals("edited_topic", reopened.getText().toString());
            assertFalse(NotificationForwarding.masterEnabled(activity));
            ReflectionHelpers.<CompoundButton>getField(overview, "masterToggle").performClick();
            assertTrue(NotificationForwarding.masterEnabled(activity));
        } finally {
            controller.pause().stop().destroy();
        }
    }

    private static int countSwitches(View root) {
        int count = root instanceof CompoundButton ? 1 : 0;
        if (root instanceof ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++) count += countSwitches(group.getChildAt(i));
        return count;
    }

    @Test @Config(qualifiers = "w320dp-h568dp-night")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void privateTokenIsNotPrefilledAndConfigFitsSmallDarkLargeFontWindow() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        activity.getSharedPreferences("notification_forwarding", Context.MODE_PRIVATE).edit().clear().commit();
        NotificationForwarding.save(activity, "https://ntfy.invalid", "synthetic-private",
                "synthetic-token", false, new NotificationForwarding.TokenVault() {
                    @Override public String seal(String token) { return "synthetic-sealed-value"; }
                    @Override public String open(String value) { throw new AssertionError("UI must not decrypt token"); }
                });
        var configuration = new android.content.res.Configuration(activity.getResources().getConfiguration());
        configuration.fontScale = 1.35f;
        activity.getResources().updateConfiguration(configuration, activity.getResources().getDisplayMetrics());
        controller.setup();
        try {
            var root = activity.getWindow().getDecorView();
            ReleaseSettingsLayoutTest.open(root, "通知转发");
            ReleaseSettingsLayoutTest.settleMotion();
            var settings = ReflectionHelpers.<ReleaseSettings>getField(activity, "settings");
            var overview = ReflectionHelpers.<ReleaseForwardingSettings>getField(settings, "forwarding");
            var page = ntfyPage(overview);
            EditText token = ReflectionHelpers.getField(page, "token");
            EditText server = ReflectionHelpers.getField(page, "server");
            EditText topic = ReflectionHelpers.getField(page, "topic");
            assertEquals("", token.getText().toString());
            assertEquals("https://ntfy.invalid/", server.getText().toString());
            assertEquals("synthetic-private", topic.getText().toString());
            assertTrue(NotificationForwarding.settings(activity).hasToken());
            assertEquals("已保存 · 同服务器留空保留", token.getHint().toString());
            assertFalse(page.dirty());
            assertNull(text(root, "synthetic-token"));
            assertNull(text(root, "synthetic-sealed-value"));
            assertNotNull(text(root, "清除已保存令牌"));
            int width = new ReleaseUi(activity).dp(320), height = new ReleaseUi(activity).dp(568);
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, width, height);
            for (EditText field : new EditText[]{server, topic, token}) {
                assertTrue(field.getMeasuredWidth() > 0);
                assertTrue(field.getMeasuredWidth() <= ((View) field.getParent()).getMeasuredWidth());
            }
            var scroll = ReflectionHelpers.<android.widget.ScrollView>getField(activity, "scroll");
            assertTrue(scroll.getChildAt(0).getMeasuredHeight() > scroll.getMeasuredHeight());
            text(root, "清除已保存令牌").performClick();
            assertTrue(NotificationForwarding.settings(activity).hasToken());
            assertNotNull(text(root, "撤销清除令牌"));
            assertEquals("保存后清除令牌", token.getHint().toString());
            text(root, "保存配置").performClick();
            assertFalse(NotificationForwarding.settings(activity).hasToken());
            assertFalse(NotificationForwarding.settings(activity).enabled());
            assertEquals("", token.getText().toString());
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void singlePageRestoresAfterRecreationWithoutUnsavedCredentials() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        activity.getSharedPreferences("notification_forwarding", Context.MODE_PRIVATE).edit().clear().commit();
        NotificationForwarding.save(activity, "https://ntfy.invalid", "synthetic-topic", "", false);
        controller.setup();
        try {
            var root = activity.getWindow().getDecorView();
            ReleaseSettingsLayoutTest.open(root, "通知转发");
            ReleaseSettingsLayoutTest.settleMotion();
            var settings = ReflectionHelpers.<ReleaseSettings>getField(activity, "settings");
            var page = ntfyPage(ReflectionHelpers.getField(settings, "forwarding"));
            EditText topic = ReflectionHelpers.getField(page, "topic");
            EditText token = ReflectionHelpers.getField(page, "token");
            topic.setText("unsaved-topic");
            token.setText("synthetic-unsaved-token");
            controller.recreate();
            var recreated = controller.get();
            var restored = ReflectionHelpers.<ReleaseSettings>getField(recreated, "settings");
            assertEquals(ReleaseSettings.Page.FORWARDING, restored.page);
            assertNotNull(description(recreated.getWindow().getDecorView(), "转发渠道，ntfy，点按选择"));
            assertEquals("", token.getText().toString());
            var restoredPage = ntfyPage(ReflectionHelpers.getField(restored, "forwarding"));
            assertEquals("", ReflectionHelpers.<EditText>getField(restoredPage, "token").getText().toString());
            assertEquals("synthetic-topic", ReflectionHelpers.<EditText>getField(restoredPage, "topic").getText().toString());
            assertFalse(NotificationForwarding.settings(recreated).hasToken());
            assertFalse(NotificationForwarding.masterEnabled(recreated));
            recreated.onBackPressed();
            ReleaseSettingsLayoutTest.settleMotion();
            assertEquals(ReleaseSettings.Page.HOME, restored.page);
            assertNotNull(description(recreated.getWindow().getDecorView(), "通知转发，已关闭"));
        } finally {
            controller.pause().stop().destroy();
        }
    }

    private static ReleaseNtfySettings ntfyPage(ReleaseForwardingSettings overview) {
        return (ReleaseNtfySettings) ReflectionHelpers.<java.util.Map<String,
                ReleaseForwardingSettings.ChannelPage>>getField(overview, "pages").get(NotificationForwarding.NTFY_ID);
    }

    private static ReleaseStoneLayout card(View view) {
        while (view != null && !(view instanceof ReleaseStoneLayout))
            view = view.getParent() instanceof View parent ? parent : null;
        assertNotNull(view);
        return (ReleaseStoneLayout) view;
    }

    private static View text(View root, String value) {
        return find(root, view -> value.contentEquals(ReleaseSettingsLayoutTest.displayedText(view)));
    }

    private static View description(View root, String value) {
        return find(root, view -> value.contentEquals(view.getContentDescription() == null
                ? "" : view.getContentDescription()));
    }

    private static View find(View root, Predicate<View> test) {
        if (root.getVisibility() != View.VISIBLE) return null;
        if (test.test(root)) return root;
        if (root instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            var found = find(group.getChildAt(i), test);
            if (found != null) return found;
        }
        return null;
    }
}
