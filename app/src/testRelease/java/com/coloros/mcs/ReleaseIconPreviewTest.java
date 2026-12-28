package com.coloros.mcs;

import static org.junit.Assert.*;

import android.app.Dialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.RadioButton;
import android.widget.TextView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33, qualifiers = "w360dp-h640dp-xxhdpi")
public class ReleaseIconPreviewTest {
    // These legacy layout and motion assertions exercise the explicitly selected Classic style.
    @org.junit.Before public void selectClassicStyle() {
        ReleaseAppearance.setStyle(org.robolectric.RuntimeEnvironment.getApplication(), ReleaseAppearance.Style.CLASSIC);
    }

    @Test public void previewShowsAllModesAndWaitsForTheFirstNotification() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        String app = "synthetic.icon.preview";
        var info = new PackageInfo();
        info.packageName = app;
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.packageName = app;
        info.applicationInfo.nonLocalizedLabel = "预览应用";
        Shadows.shadowOf(context.getPackageManager()).installPackage(info);
        int iconColor = 0xffda3762;
        Shadows.shadowOf(context.getPackageManager()).setApplicationIcon(app, new ColorDrawable(iconColor));
        var activityInfo = new ActivityInfo();
        activityInfo.packageName = app;
        activityInfo.applicationInfo = info.applicationInfo;
        activityInfo.nonLocalizedLabel = "预览应用";
        var match = new ResolveInfo();
        match.activityInfo = activityInfo;
        Shadows.shadowOf(context.getPackageManager()).addResolveInfoForIntent(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), match);
        context.getSharedPreferences(NotificationIconCatalog.STATE, 0).edit()
                .putLong("last_success", System.currentTimeMillis())
                .putLong("last_attempt", System.currentTimeMillis())
                .putString("status", "ready").commit();
        NotificationIconCatalog.setMode(context, NotificationIconCatalog.Mode.ORIGINAL);

        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().clear()
                .putInt("release_console_tab", 3).commit();
        controller.create().start().resume().visible();
        Dialog dialog = null;
        try {
            var root = activity.getWindow().getDecorView();
            ReleaseSettingsLayoutTest.open(root, "通知图标", "预览其他应用");
            dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertNotNull(dialog);
            var dialogRoot = dialog.getWindow().getDecorView();
            assertNotNull(text(dialogRoot, "图标预览"));
            assertNotNull(text(dialogRoot, "原始图标"));
            assertNotNull(text(dialogRoot, "应用图标"));
            assertNotNull(text(dialogRoot, "ANIP 图标"));
            for (String label : new String[]{"原始图标", "应用图标", "ANIP 图标"}) {
                var button = (RadioButton) text(dialogRoot, label);
                assertNotNull(button);
                assertNull(button.getButtonDrawable());
                for (var drawable : button.getCompoundDrawables()) assertNull(drawable);
                for (var drawable : button.getCompoundDrawablesRelative()) assertNull(drawable);
            }
            await(() -> text(dialogRoot, "原始图标 · 等待通知") != null);
            assertNotNull(text(dialogRoot, "预览应用"));
            assertNotNull(text(dialogRoot, app));
            assertNotNull(text(dialogRoot, "推送通知预览"));
            var time = text(dialogRoot, "刚刚");
            assertNotNull(time);
            assertEquals(1, time.getMaxLines());
            assertEquals(new ReleaseUi(activity).dp(10), ((View) time.getParent()).getPaddingEnd());
            assertNotNull(description(dialogRoot, "模拟通知图标，原始图标，等待通知"));

            text(dialogRoot, "应用图标").performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300));
            assertNotNull(text(dialogRoot, "应用图标 · 应用资源"));
            var preview = (ImageView) description(dialogRoot, "模拟通知图标，应用图标，应用资源");
            assertEquals(View.VISIBLE, preview.getVisibility());
            assertNull(preview.getColorFilter());
            var bitmap = ((BitmapDrawable) preview.getDrawable()).getBitmap();
            assertEquals(iconColor, bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 2));

            text(dialogRoot, "ANIP 图标").performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300));
            assertNotNull(text(dialogRoot, "ANIP 图标 · 未匹配"));
            assertNotNull(description(dialogRoot, "模拟通知图标，ANIP 图标，未匹配"));
        } finally {
            if (dialog != null) dialog.dismiss();
            controller.pause().stop().destroy();
        }
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + 3_000_000_000L;
        while (System.nanoTime() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            if (condition.getAsBoolean()) return;
            Thread.sleep(20);
        }
        fail("Condition not reached");
    }

    private static TextView text(View view, String value) {
        if (view instanceof TextView text && value.contentEquals(text.getText())) return text;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            var found = text(group.getChildAt(i), value);
            if (found != null) return found;
        }
        return null;
    }

    private static View description(View view, String value) {
        if (value.contentEquals(view.getContentDescription() == null
                ? "" : view.getContentDescription())) return view;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            var found = description(group.getChildAt(i), value);
            if (found != null) return found;
        }
        return null;
    }

    private interface BooleanSupplier {
        boolean getAsBoolean();
    }
}
