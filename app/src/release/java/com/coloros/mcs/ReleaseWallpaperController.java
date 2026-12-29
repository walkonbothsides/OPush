package com.coloros.mcs;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

/** Custom console wallpaper: picker, preview dialog, persisted bitmap and window layer. */
final class ReleaseWallpaperController {
    static final int REQUEST_PICK = 509;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();

    private final Activity activity;
    private final ReleaseUi ui;
    private final FrameLayout windowFrame;
    private final BooleanSupplier appearanceVisible;
    private final Runnable onChange;

    private Bitmap wallpaper;
    private View layer;
    private Uri pending;
    private boolean busy;
    private boolean loading;
    private boolean loadFailed;
    private int previewGeneration;

    ReleaseWallpaperController(Activity activity, ReleaseUi ui, FrameLayout windowFrame,
            BooleanSupplier appearanceVisible, Runnable onChange) {
        this.activity = activity;
        this.ui = ui;
        this.windowFrame = windowFrame;
        this.appearanceVisible = appearanceVisible;
        this.onChange = onChange;
    }

    Uri pending() {
        return pending;
    }

    void restorePending(Uri photo) {
        preview(photo);
    }

    /** The card shown on the appearance settings page. */
    private ConsoleWallpaper composeCard;
    private final ConsoleWallpaperPreview couiPreview = new ConsoleWallpaperPreview();

    ConsoleWallpaperPreview couiPresenter() { return couiPreview; }

    private boolean useCouiPreview() {
        return ReleaseAppearance.style(activity) == ReleaseAppearance.Style.COUI && appearanceVisible.getAsBoolean();
    }

    Bitmap imageForColorOs() { return wallpaper; }
    boolean editableForColorOs() { return !busy && !loading; }
    boolean clearableForColorOs() { return wallpaper!=null || loadFailed; }
    String statusForColorOs() { return loading?"正在读取壁纸…":busy?"正在处理壁纸…":loadFailed?"无法读取已保存的壁纸":wallpaper==null?"当前使用默认背景":"已设置自定义壁纸"; }
    void chooseForColorOs() { if(editableForColorOs()) choose(); }
    void clearForColorOs() { if(editableForColorOs() && clearableForColorOs()) store(null); }

    void addCard(LinearLayout host) {
        composeCard = new ConsoleWallpaper(activity, this::choose, () -> store(null));
        composeCard.update(wallpaper, busy, loading, loadFailed);
        host.addView(composeCard.getView(), ui.matchWrap());
    }

    boolean refreshCard(LinearLayout host) {
        if (composeCard == null || composeCard.getView().getParent() != host) return false;
        composeCard.update(wallpaper, busy, loading, loadFailed);
        return true;
    }

    private void addPreview(LinearLayout host, Bitmap bitmap) {
        var thumbnail = new RoundedPreview(activity, ui.dp(12));
        thumbnail.setImageBitmap(bitmap);
        thumbnail.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        thumbnail.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        host.addView(thumbnail, new LinearLayout.LayoutParams(-1, ui.dp(160)));
    }

    /**
     * ImageView configures its drawable matrix after setting its frame. A hardware outline
     * captured earlier may clip the entire preview to stale or empty bounds. Clip at draw
     * time, using the same current transform ImageView uses for the bitmap itself.
     */
    private static final class RoundedPreview extends ImageView {
        private final RectF imageBounds = new RectF();
        private final Path clip = new Path();
        private final float radius;

        RoundedPreview(Activity activity, float radius) {
            super(activity);
            this.radius = radius;
        }

        @Override protected void onDraw(Canvas canvas) {
            var drawable = getDrawable();
            if (drawable == null || drawable.getBounds().isEmpty()) {
                super.onDraw(canvas);
                return;
            }
            imageBounds.set(drawable.getBounds());
            getImageMatrix().mapRect(imageBounds);
            imageBounds.offset(getPaddingLeft(), getPaddingTop());
            if (imageBounds.isEmpty()) {
                super.onDraw(canvas);
                return;
            }
            float corner = Math.min(radius, Math.min(imageBounds.width(), imageBounds.height()) / 2f);
            clip.rewind();
            clip.addRoundRect(imageBounds, corner, corner, Path.Direction.CW);
            int saved = canvas.save();
            try {
                canvas.clipPath(clip);
                super.onDraw(canvas);
            } finally {
                canvas.restoreToCount(saved);
            }
        }
    }

    private ImageView image(Bitmap bitmap, ImageView.ScaleType scaleType) {
        var image = new ImageView(activity);
        image.setImageBitmap(bitmap);
        image.setScaleType(scaleType);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }

    private void update(Bitmap bitmap) {
        wallpaper = bitmap;
        if (layer != null) windowFrame.removeView(layer);
        layer = null;
        if (windowFrame.getBackground() instanceof CouiWindowBackdrop backdrop) {
            // The COUI page already renders the wallpaper into its sampled layer.
            // Extend that closely matched crop into the transparent system bars.
            backdrop.setWallpaper(bitmap);
            return;
        }
        if (bitmap != null) {
            var frame = new FrameLayout(activity);
            frame.addView(image(bitmap, ImageView.ScaleType.CENTER_CROP),
                    new FrameLayout.LayoutParams(-1, -1));
            frame.setForeground(new ColorDrawable(
                    androidx.core.graphics.ColorUtils.setAlphaComponent(ui.GROUND_SOFT, 164)));
            layer = frame;
            windowFrame.addView(layer, 0, new FrameLayout.LayoutParams(-1, -1));
        }
    }

    void load() {
        loading = true;
        var context = activity.getApplicationContext();
        WORKER.execute(() -> {
            Bitmap bitmap = null;
            boolean failed = false;
            try {
                bitmap = ReleaseWallpaper.load(context);
            } catch (RuntimeException | java.io.IOException failure) {
                failed = true;
            }
            Bitmap result = bitmap;
            boolean unreadable = failed;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                loading = false;
                loadFailed = unreadable;
                update(result);
                onChange.run();
            });
        });
    }

    void choose() {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                var picker = new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES)
                        .setType("image/*");
                try {
                    activity.startActivityForResult(picker, REQUEST_PICK);
                    return;
                } catch (android.content.ActivityNotFoundException unavailable) { }
            }
            var picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
                    .addCategory(Intent.CATEGORY_OPENABLE);
            activity.startActivityForResult(picker, REQUEST_PICK);
        } catch (RuntimeException unavailable) {
            toast("无法打开照片选择器");
        }
    }

    void preview(Uri photo) {
        pending = photo;
        int request = ++previewGeneration;
        busy = true;
        onChange.run();
        var context = activity.getApplicationContext();
        WORKER.execute(() -> {
            Bitmap bitmap = null;
            try {
                bitmap = ReleaseWallpaper.decode(context, photo);
            } catch (RuntimeException | java.io.IOException ignored) { }
            Bitmap result = bitmap;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed() || request != previewGeneration) return;
                busy = false;
                if (!appearanceVisible.getAsBoolean()) {
                    pending = null;
                    onChange.run();
                    return;
                }
                onChange.run();
                if (result == null) {
                    pending = null;
                    showError("无法读取这张照片，请选择其他照片。");
                } else {
                    showPreview(result, request);
                }
            });
        });
    }

    private void showPreview(Bitmap bitmap, int request) {
        if (useCouiPreview()) {
            couiPreview.show(bitmap, () -> {
                if (request != previewGeneration) return;
                pending = null;
                choose();
            }, () -> {
                if (request != previewGeneration || busy) return;
                pending = null;
                store(bitmap);
            }, () -> {
                if (request == previewGeneration) pending = null;
            });
            return;
        }
        var surface = ReleaseDialog.create(activity, ui, "壁纸预览", null);
        addPreview(surface.card, bitmap);
        surface.card.addView(ui.gap(12));
        var replace = ui.button("换一张", false);
        replace.setOnClickListener(view -> {
            if (request != previewGeneration) return;
            pending = null;
            surface.dialog.dismiss();
            choose();
        });
        var apply = ui.button("应用壁纸", true);
        apply.setOnClickListener(view -> {
            if (request != previewGeneration || busy) return;
            pending = null;
            surface.dialog.dismiss();
            store(bitmap);
        });
        surface.dialog.setOnDismissListener(dialog -> {
            if (request == previewGeneration) pending = null;
        });
        surface.card.addView(ReleaseDialog.actions(activity, ui, replace, apply), ui.matchWrap());
        var cancel = ui.button("取消", false);
        cancel.setOnClickListener(view -> {
            if (request == previewGeneration) pending = null;
            surface.dialog.dismiss();
        });
        surface.card.addView(ui.gap(8));
        surface.card.addView(cancel, ui.matchWrap());
        surface.present();
    }

    private void store(Bitmap bitmap) {
        busy = true;
        onChange.run();
        var context = activity.getApplicationContext();
        WORKER.execute(() -> {
            try {
                if (bitmap == null) ReleaseWallpaper.clear(context);
                else ReleaseWallpaper.save(context, bitmap);
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    busy = false;
                    loadFailed = false;
                    update(bitmap);
                    onChange.run();
                });
            } catch (RuntimeException error) {
                reportStoreFailure(bitmap);
            } catch (java.io.IOException error) {
                reportStoreFailure(bitmap);
            }
        });
    }

    private void reportStoreFailure(Bitmap bitmap) {
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            busy = false;
            onChange.run();
            showError(bitmap == null ? "无法恢复默认壁纸，请重试。"
                    : "无法保存壁纸，请检查可用空间后重试。");
        });
    }

    private void showError(String message) {
        if (useCouiPreview()) {
            couiPreview.showError(message, this::choose, () -> {});
            return;
        }
        var surface = ReleaseDialog.create(activity, ui, "自定义壁纸", message);
        var cancel = ui.button("返回外观", false);
        cancel.setOnClickListener(view -> surface.dialog.dismiss());
        var retry = ui.button("重新选择", true);
        retry.setOnClickListener(view -> {
            surface.dialog.dismiss();
            choose();
        });
        surface.card.addView(ReleaseDialog.actions(activity, ui, cancel, retry), ui.matchWrap());
        surface.present();
    }

    private void toast(String message) {
        android.widget.Toast.makeText(activity, message, android.widget.Toast.LENGTH_SHORT).show();
    }
}
