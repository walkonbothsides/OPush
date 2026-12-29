package com.coloros.mcs;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.os.Build;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "zh-rCN-w411dp-h900dp-notnight")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class CouiWindowBackdropTest {
    @Test @Config(sdk = {32, 35, 37})
    public void tallCutoutAndNavigationInsetsBelongToOneOwner() {
        var frame = new FrameLayout(RuntimeEnvironment.getApplication());
        frame.setBackground(new CouiWindowBackdrop(Color.BLACK));
        var input = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 110, 0, 0))
                .setVisible(WindowInsets.Type.statusBars(), true)
                .setInsets(WindowInsets.Type.displayCutout(), Insets.of(24, 126, 14, 0))
                .setVisible(WindowInsets.Type.displayCutout(), true)
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 48))
                .setVisible(WindowInsets.Type.navigationBars(), true)
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 340))
                .setVisible(WindowInsets.Type.ime(), true)
                .build();
        for (int i = 0; i < 2; i++) {
            var child = CouiWindowBackdrop.applySafeArea(frame, input);
            assertEquals(24, frame.getPaddingLeft());
            assertEquals(126, frame.getPaddingTop());
            assertEquals(14, frame.getPaddingRight());
            assertEquals(48, frame.getPaddingBottom());
            assertEquals(Insets.NONE, child.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()));
            assertEquals(Insets.of(0, 0, 0, 292), child.getInsets(WindowInsets.Type.ime()));
            assertTrue(child.isVisible(WindowInsets.Type.ime()));
        }
        // Rotation / gesture-vs-three-button changes replace the safe area,
        // rather than accumulating a second set of bars.
        var gesture = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 48, 0, 0))
                .setVisible(WindowInsets.Type.statusBars(), true)
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 24))
                .setVisible(WindowInsets.Type.navigationBars(), true)
                .build();
        var child = CouiWindowBackdrop.applySafeArea(frame, gesture);
        assertEquals(48, frame.getPaddingTop());
        assertEquals(24, frame.getPaddingBottom());
        assertEquals(0, frame.getPaddingLeft());
        assertEquals(0, frame.getPaddingRight());
        assertEquals(Insets.NONE, child.getInsets(WindowInsets.Type.systemBars()));
    }

    @Test public void fullWindowBackgroundExtendsWallpaperCropAndRestoresThemeColor() {
        var backdrop = new CouiWindowBackdrop(Color.BLACK);
        backdrop.setBounds(0, 0, 20, 40);
        backdrop.setSafeArea(Insets.of(0, 10, 0, 10));
        var wallpaper = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888);
        wallpaper.eraseColor(Color.RED);
        var paint = new android.graphics.Paint();
        paint.setColor(Color.BLUE);
        new Canvas(wallpaper).drawRect(0, 10, 20, 20, paint);
        var result = Bitmap.createBitmap(20, 40, Bitmap.Config.ARGB_8888);
        var canvas = new Canvas(result);
        backdrop.setWallpaper(wallpaper);
        backdrop.draw(canvas);
        // Safe-page crop is 20x20. The areas beyond it continue its nearest
        // edge color, not Classic's unrelated background.
        assertEquals(result.getPixel(10, 10), result.getPixel(10, 0));
        assertEquals(result.getPixel(10, 29), result.getPixel(10, 39));
        assertTrue(Color.red(result.getPixel(10, 0)) > Color.blue(result.getPixel(10, 0)));
        assertTrue(Color.blue(result.getPixel(10, 39)) > Color.red(result.getPixel(10, 39)));
        backdrop.setWallpaper(null);
        backdrop.setPageColor(0xfff0f1f2);
        backdrop.draw(canvas);
        assertEquals(0xfff0f1f2, result.getPixel(10, 0));
        assertEquals(0xfff0f1f2, result.getPixel(10, 39));
    }

    @Test @Config(sdk = {32, 35})
    public void activityUsesTransparentCouiBarsButPreservesClassicSurface() {
        var app = RuntimeEnvironment.getApplication();
        ReleaseAppearance.set(app, ReleaseAppearance.Mode.DARK);
        app.getSharedPreferences(ReleaseServiceController.STATE, Context.MODE_PRIVATE)
                .edit().putBoolean("enabled", false).commit();
        ReleaseAppearance.setStyle(app, ReleaseAppearance.Style.COUI);
        try (var controller = Robolectric.buildActivity(ReleaseActivity.class).setup()) {
            var activity = controller.get();
            FrameLayout frame = ReflectionHelpers.getField(activity, "appearanceFrame");
            assertTrue(frame.getBackground() instanceof CouiWindowBackdrop);
            assertEquals(Color.TRANSPARENT, activity.getWindow().getStatusBarColor());
            assertEquals(Color.TRANSPARENT, activity.getWindow().getNavigationBarColor());
            assertFalse(activity.getWindow().isStatusBarContrastEnforced());
            assertTrue(activity.getWindow().isNavigationBarContrastEnforced());
            assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS,
                    activity.getWindow().getAttributes().layoutInDisplayCutoutMode);
            assertEquals(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
                    activity.getWindow().getAttributes().softInputMode & WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST);
            activity.setCouiWindowBackground(Color.BLACK);
            var image = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
            frame.getBackground().setBounds(0, 0, 4, 4);
            frame.getBackground().draw(new Canvas(image));
            assertEquals(Color.BLACK, image.getPixel(1, 1));
        }
        ReleaseAppearance.setStyle(app, ReleaseAppearance.Style.CLASSIC);
        try (var controller = Robolectric.buildActivity(ReleaseActivity.class).setup()) {
            var activity = controller.get();
            FrameLayout frame = ReflectionHelpers.getField(activity, "appearanceFrame");
            assertFalse(frame.getBackground() instanceof CouiWindowBackdrop);
            if (Build.VERSION.SDK_INT < 35) {
                assertEquals(activity.getColor(R.color.opush_ground_soft), activity.getWindow().getStatusBarColor());
                assertEquals(activity.getColor(R.color.opush_ground_soft), activity.getWindow().getNavigationBarColor());
            }
        }
    }
}
