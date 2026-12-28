package com.coloros.mcs;

import static org.junit.Assert.*;
import android.graphics.Bitmap;
import android.graphics.Color;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "zh-rCN-w450dp-h800dp-notnight")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ReleaseWallpaperTest {
    // These legacy layout and motion assertions exercise the explicitly selected Classic style.
    @org.junit.Before public void selectClassicStyle() {
        ReleaseAppearance.setStyle(org.robolectric.RuntimeEnvironment.getApplication(), ReleaseAppearance.Style.CLASSIC);
    }

    @org.junit.Rule public final RealComposeClock clock=new RealComposeClock();
    private boolean composeHas(android.view.View root,String label){clock.awaitComposition();return ConsoleSemantics.has(root,label);}
    private void composeClick(android.view.View root,String label){clock.awaitComposition();assertTrue(label,ConsoleSemantics.click(root,label));clock.awaitComposition();}

    @Test public void previewShowsTheWholeWallpaperAtItsOriginalAspectRatio() {
        try(var controller=org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity.class).setup()){
            var activity=controller.get();
            var card=new ConsoleWallpaper(activity,()->{},()->{});
            activity.setContentView(card.getView());
            var photo=Bitmap.createBitmap(360,1600,Bitmap.Config.ARGB_8888);photo.eraseColor(Color.RED);
            card.update(photo,false,false,false);clock.awaitComposition();
            var root=activity.getWindow().getDecorView();
            var box=LegacySettingsProbe.bounds(root,"自定义壁纸预览");
            assertEquals(360f/1600f,box.width()/box.height(),.02f);
            assertEquals(160*activity.getResources().getDisplayMetrics().density,box.height(),1f);
            assertRedComposePreview(root);
            var landscape=Bitmap.createBitmap(1600,360,Bitmap.Config.ARGB_8888);landscape.eraseColor(0x8000ff00);
            card.update(landscape,false,false,false);clock.awaitComposition();
            var wide=LegacySettingsProbe.bounds(root,"自定义壁纸预览");
            assertEquals(1600f/360f,wide.width()/wide.height(),.06f);
            assertTrue(wide.width()>box.width());assertTrue(wide.height()<box.height());
            var pixels=renderRoot(root);
            int center=pixels.getPixel((int)wide.centerX(),(int)wide.centerY());
            int outside=pixels.getPixel((int)wide.centerX(),(int)wide.top-2);
            assertTrue(Color.green(center)>Color.red(center));
            assertNotEquals(center,outside);
            pixels.recycle();
        }
    }

    private static Bitmap renderRoot(android.view.View root){
        var p=Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);
        root.draw(new android.graphics.Canvas(p));return p;
    }
    private void assertRedComposePreview(android.view.View root) {
        clock.awaitComposition();
        var b=LegacySettingsProbe.bounds(root,"自定义壁纸预览");
        assertTrue(b.width()>0 && b.height()>0);
        var pixels=renderRoot(root);
        int center=pixels.getPixel((int)b.centerX(),(int)b.centerY());
        assertTrue("Rendered red wallpaper "+Integer.toHexString(center),Color.red(center)>200&&Color.green(center)<40&&Color.blue(center)<40);
        int corner=pixels.getPixel((int)b.left,(int)b.top);
        assertNotEquals(center,corner);
        if(b.left>4)assertNotEquals(center,pixels.getPixel((int)b.left-4,(int)b.centerY()));
        pixels.recycle();
    }

    private static Bitmap renderPreview(android.widget.ImageView preview, int width, int height) {
        preview.measure(android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY));
        preview.layout(0, 0, width, height);
        var pixels = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        preview.draw(new android.graphics.Canvas(pixels));
        return pixels;
    }

    @Test public void pickerResultRendersPixelsAndCancelApplyReloadAndClearPreserveExpectedState() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        ReleaseWallpaper.clear(context);
        java.io.File image = java.io.File.createTempFile("wallpaper-preview-test-", ".png", context.getCacheDir());
        java.io.File invalid = java.io.File.createTempFile("wallpaper-preview-invalid-", ".png", context.getCacheDir());
        try {
            var photo = Bitmap.createBitmap(640, 960, Bitmap.Config.ARGB_8888);
            photo.eraseColor(Color.RED);
            try (var out = new java.io.FileOutputStream(image)) {
                assertTrue(photo.compress(Bitmap.CompressFormat.PNG, 100, out));
            }
            photo.recycle();
            try (var out = new java.io.FileOutputStream(invalid)) { out.write(new byte[]{1, 2, 3}); }
            var decoded=ReleaseWallpaper.decode(context,contentUri(context,image));
            assertEquals(640,decoded.getWidth());assertEquals(960,decoded.getHeight());decoded.recycle();
            var first = org.robolectric.Robolectric.buildActivity(ReleaseActivity.class);
            var activity = first.get();
            activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
            first.setup();
            try {
                var root = activity.getWindow().getDecorView();
                clock.awaitComposition();ReleaseSettingsLayoutTest.open(root, "外观");clock.awaitComposition();
                ReleaseSettingsLayoutTest.settleMotion();
                await(() -> composeHas(root, "当前使用默认背景"));
                composeClick(root,"选择照片");
                var started = org.robolectric.Shadows.shadowOf(activity).getNextStartedActivityForResult();
                assertNotNull(started);
                assertEquals(ReleaseWallpaperController.REQUEST_PICK, started.requestCode);
                assertEquals(android.provider.MediaStore.ACTION_PICK_IMAGES, started.intent.getAction());
                activity.onActivityResult(ReleaseWallpaperController.REQUEST_PICK,
                        android.app.Activity.RESULT_CANCELED, null);
                assertNull(ReleaseWallpaper.load(context));

                selectFile(activity, image);
                var dialog = awaitDialog("壁纸预览");
                var decor = dialog.getWindow().getDecorView();
                assertRedPreview(insidePreview(decor));
                text(decor, "取消").performClick();
                await(() -> !dialog.isShowing());
                assertNull(ReleaseWallpaper.load(context));
                assertTrue(composeHas(root,"当前使用默认背景"));

                selectFile(activity, image);
                var applyDialog = awaitDialog("壁纸预览");
                var applyRoot = applyDialog.getWindow().getDecorView();
                assertRedPreview(insidePreview(applyRoot));
                text(applyRoot, "应用壁纸").performClick();
                await(() -> composeHas(root,"更换壁纸") && composeHas(root,"自定义壁纸预览"));
                assertRedComposePreview(root);
                assertNotNull(ReleaseWallpaper.load(context));
                var wallpaper = org.robolectric.util.ReflectionHelpers
                        .<ReleaseWallpaperController>getField(activity, "wallpaper");
                var layer = org.robolectric.util.ReflectionHelpers
                        .<android.widget.FrameLayout>getField(wallpaper, "layer");
                assertNotNull(layer);
                var background = (android.widget.ImageView) layer.getChildAt(0);
                assertEquals(android.widget.ImageView.ScaleType.CENTER_CROP, background.getScaleType());
                assertEquals(164, Color.alpha(((android.graphics.drawable.ColorDrawable) layer.getForeground()).getColor()));

                selectFile(activity, invalid);
                var error = awaitDialog("自定义壁纸");
                assertNotNull(text(error.getWindow().getDecorView(), "无法读取这张照片，请选择其他照片。"));
                text(error.getWindow().getDecorView(), "返回外观").performClick();
                await(() -> !error.isShowing());
                assertRedComposePreview(root);
                assertNotNull(ReleaseWallpaper.load(context));
            } finally {
                first.pause().stop().destroy();
            }

            var reopened = org.robolectric.Robolectric.buildActivity(ReleaseActivity.class);
            var second = reopened.get();
            second.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
            reopened.setup();
            try {
                var root = second.getWindow().getDecorView();
                clock.awaitComposition();ReleaseSettingsLayoutTest.open(root, "外观");clock.awaitComposition();
                ReleaseSettingsLayoutTest.settleMotion();
                await(() -> composeHas(root,"更换壁纸") && composeHas(root,"自定义壁纸预览"));
                assertRedComposePreview(root);
                composeClick(root,"恢复默认");
                await(() -> composeHas(root, "当前使用默认背景"));
                assertFalse(composeHas(root,"自定义壁纸预览"));
                assertNull(ReleaseWallpaper.load(context));
                var wallpaper = org.robolectric.util.ReflectionHelpers
                        .<ReleaseWallpaperController>getField(second, "wallpaper");
                assertNull(org.robolectric.util.ReflectionHelpers.getField(wallpaper, "layer"));
            } finally {
                reopened.pause().stop().destroy();
            }
        } finally {
            ReleaseWallpaper.clear(context);
            java.nio.file.Files.deleteIfExists(image.toPath());
            java.nio.file.Files.deleteIfExists(invalid.toPath());
        }
    }

    @Test public void unreadableSavedWallpaperIsNotReportedAsDefaultAndCanBeCleared() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var saved = new java.io.File(context.getNoBackupFilesDir(), "console-wallpaper.webp");
        java.nio.file.Files.write(saved.toPath(), new byte[]{1, 2, 3});
        var controller = org.robolectric.Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        controller.setup();
        try {
            var root = activity.getWindow().getDecorView();
            clock.awaitComposition();ReleaseSettingsLayoutTest.open(root, "外观");clock.awaitComposition();
            ReleaseSettingsLayoutTest.settleMotion();
            await(() -> composeHas(root,"无法读取已保存的壁纸"));
            assertFalse(composeHas(root,"当前使用默认背景"));
            assertFalse(composeHas(root,"自定义壁纸预览"));
            assertTrue(saved.isFile());
            composeClick(root,"恢复默认");
            await(() -> composeHas(root, "当前使用默认背景"));
            assertFalse(saved.exists());
        } finally {
            controller.pause().stop().destroy();
            ReleaseWallpaper.clear(context);
        }
    }

    // MuMu-1 is API32. At API33+ Android's native RuntimeShader cannot be sampled
    // by the test's software Canvas; the platform fallback still draws real pixels.
    @Config(sdk = 32, qualifiers = "zh-rCN-w450dp-h800dp-notnight")
    @Test public void couiPickerUsesNativePreviewAndKeepsCancelApplyClear() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        ReleaseWallpaper.clear(context);
        ReleaseAppearance.setStyle(context, ReleaseAppearance.Style.COUI);
        android.provider.Settings.Global.putFloat(context.getContentResolver(),
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f);
        context.getSharedPreferences(ReleaseServiceController.STATE,0).edit().putBoolean("enabled",false).commit();
        java.io.File photoFile = java.io.File.createTempFile("coui-preview-", ".png", context.getCacheDir());
        java.io.File invalid = java.io.File.createTempFile("coui-preview-invalid-", ".png", context.getCacheDir());
        try {
            var photo = Bitmap.createBitmap(640,960,Bitmap.Config.ARGB_8888);
            photo.eraseColor(Color.RED);
            try(var out=new java.io.FileOutputStream(photoFile)){assertTrue(photo.compress(Bitmap.CompressFormat.PNG,100,out));}
            photo.recycle();
            try(var out=new java.io.FileOutputStream(invalid)){out.write(new byte[]{1,2,3});}
            var controller=org.robolectric.Robolectric.buildActivity(ReleaseActivity.class);
            var activity=controller.get();
            activity.getPreferences(0).edit().putInt("release_console_tab",3).commit();
            controller.setup();
            try{
                var root=activity.getWindow().getDecorView();
                clock.awaitComposition();
                composeClick(root,"外观");ReleaseSettingsLayoutTest.settleMotion();
                await(()->composeHas(root,"当前使用默认背景"));
                selectFile(activity,photoFile);
                await(()->composeHas(root,"壁纸预览")&&composeHas(root,"应用壁纸"));
                var bounds=LegacySettingsProbe.bounds(root,"待应用壁纸预览");
                assertEquals(640f/960f,bounds.width()/bounds.height(),.02f);
                assertTrue(bounds.height()>148f);
                var pixels=renderRoot(root);
                var center=pixels.getPixel((int)bounds.centerX(),(int)bounds.centerY());
                assertTrue(Color.red(center)>200&&Color.green(center)<40&&Color.blue(center)<40);
                pixels.recycle();
                assertNull(ReleaseWallpaper.load(context));
                composeClick(root,"换一张");
                var started=org.robolectric.Shadows.shadowOf(activity).getNextStartedActivityForResult();
                assertNotNull(started);assertEquals(ReleaseWallpaperController.REQUEST_PICK,started.requestCode);
                await(()->!composeHas(root,"壁纸预览"));
                selectFile(activity,photoFile);
                await(()->composeHas(root,"应用壁纸"));
                composeClick(root,"取消");
                await(()->!composeHas(root,"壁纸预览"));
                assertNull(ReleaseWallpaper.load(context));
                selectFile(activity,photoFile);
                await(()->composeHas(root,"应用壁纸"));composeClick(root,"应用壁纸");
                await(()->composeHas(root,"已设置自定义壁纸")&&composeHas(root,"自定义壁纸预览"));
                assertNotNull(ReleaseWallpaper.load(context));
                assertRedComposePreview(root);
                selectFile(activity,invalid);
                await(()->composeHas(root,"无法读取这张照片，请选择其他照片。"));
                composeClick(root,"返回外观");
                await(()->!composeHas(root,"重新选择"));
                assertNotNull(ReleaseWallpaper.load(context));
                composeClick(root,"恢复默认背景");
                await(()->composeHas(root,"当前使用默认背景"));
                assertNull(ReleaseWallpaper.load(context));
            }finally{
                controller.pause().stop().destroy();
            }
        }finally{
            ReleaseWallpaper.clear(context);
            ReleaseAppearance.setStyle(context,ReleaseAppearance.Style.CLASSIC);
            photoFile.delete();invalid.delete();
        }
    }
    private static android.net.Uri contentUri(android.content.Context context,java.io.File file) throws java.io.IOException {
        // The system photo picker supplies a content URI. Register the real encoded bytes
        // as a stream to avoid Robolectric NativeImageDecoder's unsupported Windows FD path.
        var uri=android.net.Uri.parse("content://opush.wallpaper.test/"+file.getName());
        var bytes=java.nio.file.Files.readAllBytes(file.toPath());
        org.robolectric.Shadows.shadowOf(context.getContentResolver()).registerInputStreamSupplier(uri,()->new java.io.ByteArrayInputStream(bytes));
        return uri;
    }
    private static void selectFile(ReleaseActivity activity, java.io.File file) throws java.io.IOException {
        activity.onActivityResult(ReleaseWallpaperController.REQUEST_PICK, android.app.Activity.RESULT_OK,
                new android.content.Intent().setData(contentUri(activity,file)));
    }

    private static void assertRedPreview(android.widget.ImageView preview) {
        assertNotNull(preview);
        var bitmap = renderPreview(preview, 320, 160);
        int pixel = bitmap.getPixel(160, 80);
        assertTrue("Rendered wallpaper color " + Integer.toHexString(pixel),
                Color.red(pixel) > 200 && Color.green(pixel) < 40 && Color.blue(pixel) < 40);
        assertEquals(255, Color.alpha(pixel));
        assertEquals(0, Color.alpha(bitmap.getPixel(4, 80)));
        bitmap.recycle();
    }

    private static android.widget.ImageView insidePreview(android.view.View root) {
        if (root.getVisibility() != android.view.View.VISIBLE) return null;
        if (root instanceof android.widget.ImageView image
                && image.getScaleType() == android.widget.ImageView.ScaleType.CENTER_INSIDE
                && image.getDrawable() instanceof android.graphics.drawable.BitmapDrawable) return image;
        if (root instanceof android.view.ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                var child = insidePreview(group.getChildAt(i));
                if (child != null) return child;
            }
        }
        return null;
    }

    private static android.view.View text(android.view.View root, String label) {
        if (root.getVisibility() != android.view.View.VISIBLE) return null;
        if (label.contentEquals(ReleaseSettingsLayoutTest.displayedText(root))) return root;
        if (root instanceof android.view.ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                var child = text(group.getChildAt(i), label);
                if (child != null) return child;
            }
        }
        return null;
    }

    private android.app.Dialog awaitDialog(String label) throws Exception {
        await(() -> {
            var dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            return dialog != null && dialog.isShowing() && text(dialog.getWindow().getDecorView(), label) != null;
        });
        return org.robolectric.shadows.ShadowDialog.getLatestDialog();
    }

    private void await(java.util.function.BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < deadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(32));
            clock.awaitComposition();
            if (condition.getAsBoolean()) return;
            Thread.sleep(20);
        }
        fail("Wallpaper operation did not reach expected UI state");
    }

    @Test public void appliedWallpaperSurvivesReloadAndCanBeReplacedOrCleared() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        assertNull(ReleaseWallpaper.load(context));
        var original = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888);
        original.eraseColor(Color.BLUE);
        ReleaseWallpaper.save(context, original);
        assertEquals(32, ReleaseWallpaper.load(context).getWidth());

        var invalid = Bitmap.createBitmap(20, 12, Bitmap.Config.ARGB_8888);
        invalid.recycle();
        assertThrows(IllegalStateException.class, () -> ReleaseWallpaper.save(context, invalid));
        assertEquals(32, ReleaseWallpaper.load(context).getWidth());

        var replacement = Bitmap.createBitmap(20, 12, Bitmap.Config.ARGB_8888);
        replacement.eraseColor(Color.GREEN);
        ReleaseWallpaper.save(context, replacement);
        assertEquals(20, ReleaseWallpaper.load(context).getWidth());
        ReleaseWallpaper.clear(context);
        assertNull(ReleaseWallpaper.load(context));
    }
}
