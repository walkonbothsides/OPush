package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.view.View;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "zh-rCN-w400dp-h844dp-notnight")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public class ReleaseAppFiltersTest {
    // These legacy layout and motion assertions exercise the explicitly selected Classic style.
    @org.junit.Before public void selectClassicStyle() {
        ReleaseAppearance.setStyle(org.robolectric.RuntimeEnvironment.getApplication(), ReleaseAppearance.Style.CLASSIC);
    }

    @Rule public RealComposeClock compose = new RealComposeClock();

    @Test public void statusRowAndProviderRowToggleIndependentlyWithoutAnAllChip() throws Exception {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        var pm = Shadows.shadowOf(activity.getPackageManager());
        for (String app : new String[]{"synthetic.tpns", "synthetic.unknown"}) {
            var info = new PackageInfo();
            info.packageName = app;
            var service = new ServiceInfo();
            service.packageName = app;
            service.name = app.endsWith("tpns") ? "com.tencent.android.tpush.service.XGPushService"
                    : "synthetic.unknown.PushService";
            info.services = new ServiceInfo[]{service};
            pm.installPackage(info);
            var match = new ResolveInfo();
            match.serviceInfo = service;
            pm.addResolveInfoForIntent(new Intent(RegistrationCallbackFrame.ACTION), match);
        }
        var prefs = activity.getPreferences(0);
        prefs.edit().clear().putInt("release_console_tab", 1).commit();
        controller.create().start().resume().visible();
        try {
            compose.awaitComposition();
            var root = activity.getWindow().getDecorView();
            var active = ClientDetailsProbe.bounds(root, "已注册 0");
            var inactive = ClientDetailsProbe.bounds(root, "未注册 2");
            assertEquals(active.centerY(), inactive.centerY(), 1);
            assertEquals(active.centerY(), ClientDetailsProbe.bounds(root, "已暂停 0").centerY(), 1);
            assertEquals(active.centerY(), ClientDetailsProbe.bounds(root, "通知关闭 0").centerY(), 1);
            assertFalse(ConsoleSemantics.has(root, "全部 2"));
            assertTrue(ClientDetailsProbe.bounds(root, "TPNS 1").top > active.bottom);
            for (int width : new int[]{360, 390, 480}) {
                int pixels = Math.round(width * activity.getResources().getDisplayMetrics().density);
                int height = Math.round(844 * activity.getResources().getDisplayMetrics().density);
                root.measure(View.MeasureSpec.makeMeasureSpec(pixels, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
                root.layout(0, 0, pixels, height);
                compose.awaitComposition();
                var a = ClientDetailsProbe.bounds(root, "已注册 0");
                var b = ClientDetailsProbe.bounds(root, "通知关闭 0");
                assertEquals(a.centerY(), b.centerY(), 1);
                assertTrue(a.width() < b.width());
                assertTrue(ClientDetailsProbe.bounds(root, "TPNS 1").width()
                        < ClientDetailsProbe.bounds(root, "未识别 1").width());
                assertTrue(b.right <= pixels + 1);
                var image = android.graphics.Bitmap.createBitmap(pixels,height,android.graphics.Bitmap.Config.ARGB_8888);
                root.draw(new android.graphics.Canvas(image));
                var output = new java.io.File("build/reports/app-filters-" + width + ".png");
                output.getParentFile().mkdirs();
                try (var stream = new java.io.FileOutputStream(output)) {
                    assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,stream));
                }
                image.recycle();
            }
            int id = ConsoleSemantics.id(root,"已注册 0");
            int editorId = ConsoleSemantics.id(root,"应用名称或包名");
            ClientDetailsProbe.setText(root,"应用名称或包名"," UNKNOWN ");
            ReflectionHelpers.callInstanceMethod(activity,"render");
            compose.awaitComposition();
            assertEquals(editorId,ConsoleSemantics.id(root,"应用名称或包名"));
            assertEquals(id,ConsoleSemantics.id(root,"已注册 0"));
            assertFalse(ConsoleSemantics.has(root,"synthetic.tpns"));
            assertTrue(ConsoleSemantics.has(root,"synthetic.unknown"));
            assertTrue(ConsoleSemantics.click(root,"TPNS 1"));
            compose.awaitComposition();
            assertTrue(ConsoleSemantics.has(root,"没有匹配的应用"));
            ClientDetailsProbe.setText(root,"应用名称或包名","TPNS");
            compose.awaitComposition();
            assertTrue(ConsoleSemantics.has(root,"synthetic.tpns"));
            assertFalse(ConsoleSemantics.has(root,"synthetic.unknown"));
            ClientDetailsProbe.setText(root,"应用名称或包名","");
            assertTrue(ConsoleSemantics.click(root,"已注册 0"));
            compose.awaitComposition();
            assertTrue(ConsoleSemantics.has(root,"没有匹配的应用"));
            assertTrue(ConsoleSemantics.click(root,"已注册 0"));
            compose.awaitComposition();
            assertFalse(ConsoleSemantics.has(root,"没有匹配的应用"));
            assertEquals("ALL",prefs.getString("release_console_filter",""));
            assertTrue(ConsoleSemantics.has(root,"synthetic.tpns"));
            assertFalse(ConsoleSemantics.has(root,"synthetic.unknown"));
            assertTrue(ConsoleSemantics.click(root,"TPNS 1"));
            compose.awaitComposition();
            assertTrue(ConsoleSemantics.has(root,"synthetic.tpns"));
            assertTrue(ConsoleSemantics.has(root,"synthetic.unknown"));
        } finally { controller.pause().stop().destroy(); }
    }

    @Test public void legacyActiveSelectionRestoresAsRegistered() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab",1)
                .putString("release_console_filter","ACTIVE").commit();
        controller.create().start().resume().visible();
        try {
            compose.awaitComposition();
            var root = activity.getWindow().getDecorView();
            assertTrue(ConsoleSemantics.has(root,"已注册 0"));
            assertTrue(ClientDetailsProbe.selected(root,"已注册 0"));
            assertTrue(ConsoleSemantics.click(root,"已注册 0"));
            assertEquals("ALL",activity.getPreferences(0).getString("release_console_filter",""));
        } finally { controller.pause().stop().destroy(); }
    }
}
