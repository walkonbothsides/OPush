package com.coloros.mcs;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Insets;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.WindowInsets;
import android.widget.FrameLayout;

/** Full-window extension of the COUI background into transparent system bars.
 * The safe-area page itself owns the identical tinted wallpaper for backdrop
 * effects. This drawable extends its center crop (clamped at bitmap edges)
 * rather than moving the crop or putting an unrelated strip behind the bars. */
final class CouiWindowBackdrop extends Drawable {
    private static final int SAFE_TYPES = WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout();
    private static final int WALLPAPER_WASH = Math.round(.73f * 255);
    private final Paint basePaint = new Paint();
    private final Paint wallpaperPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint washPaint = new Paint();
    private final Matrix crop = new Matrix();
    private int pageColor;
    private Insets safeArea = Insets.NONE;
    private Bitmap bitmap;
    private BitmapShader shader;

    CouiWindowBackdrop(int color) {
        setPageColor(color);
    }

    /** Starting fallback until the exact Compose scheme is reported. */
    static int defaultColor(Context context) {
        return (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES ? Color.BLACK : 0xfff0f1f2;
    }

    /** The View holder consumes only the area it physically reserved. The
     * descendants receive insets relative to that safe area, with the IME and
     * other independent insets still available. In particular, COUI's native
     * TopAppBar applies top system insets even when its horizontal inset option
     * is disabled; passing the original insets would duplicate its top padding. */
    static WindowInsets applySafeArea(FrameLayout frame, WindowInsets insets) {
        Insets safe = insets.getInsets(SAFE_TYPES);
        if (frame.getBackground() instanceof CouiWindowBackdrop backdrop)
            backdrop.setSafeArea(safe);
        if (frame.getPaddingLeft() != safe.left || frame.getPaddingTop() != safe.top
                || frame.getPaddingRight() != safe.right || frame.getPaddingBottom() != safe.bottom) {
            frame.setPadding(safe.left, safe.top, safe.right, safe.bottom);
        }
        return insets.inset(safe.left, safe.top, safe.right, safe.bottom);
    }

    void setPageColor(int color) {
        if (pageColor == color && basePaint.getColor() == color) return;
        pageColor = color;
        basePaint.setColor(color);
        washPaint.setColor(color);
        washPaint.setAlpha(WALLPAPER_WASH);
        invalidateSelf();
    }

    void setSafeArea(Insets area) {
        if (safeArea.equals(area)) return;
        safeArea = area;
        updateCrop();
        invalidateSelf();
    }

    void setWallpaper(Bitmap image) {
        if (bitmap == image) return;
        bitmap = image;
        shader = image == null ? null : new BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        wallpaperPaint.setShader(shader);
        updateCrop();
        invalidateSelf();
    }

    @Override protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        updateCrop();
    }

    private void updateCrop() {
        if (shader == null) return;
        Rect bounds = getBounds();
        int width = Math.max(1, bounds.width() - safeArea.left - safeArea.right);
        int height = Math.max(1, bounds.height() - safeArea.top - safeArea.bottom);
        float scale = Math.max((float) width / bitmap.getWidth(), (float) height / bitmap.getHeight());
        crop.setScale(scale, scale);
        crop.postTranslate(bounds.left + safeArea.left + Math.round((width - bitmap.getWidth() * scale) / 2f),
                bounds.top + safeArea.top + Math.round((height - bitmap.getHeight() * scale) / 2f));
        shader.setLocalMatrix(crop);
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        canvas.drawRect(bounds, basePaint);
        if (shader != null) {
            canvas.drawRect(bounds, wallpaperPaint);
            canvas.drawRect(bounds, washPaint);
        }
    }

    @Override public void setAlpha(int alpha) {
        // The window backdrop is an opaque screen surface, never a transition layer.
    }

    @Override public void setColorFilter(ColorFilter filter) {
        // The window backdrop should retain the theme's own color.
    }

    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
