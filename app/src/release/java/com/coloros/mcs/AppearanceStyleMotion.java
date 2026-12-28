package com.coloros.mcs;

import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.animation.PathInterpolator;
import java.util.function.Consumer;

/** A short, one-shot visual handoff between two incarnations of the Appearance page. */
final class AppearanceStyleMotion {
    static final long FADE_MS = 240;
    private static final long CAPTURE_TIMEOUT_MS = 120;
    private static final long HANDOFF_TTL_MS = 3000;
    private static final int MAX_PIXELS = 2_000_000;
    private static long nextToken;
    private static Pending pending;

    static final class Snapshot {
        final Bitmap bitmap;
        final int width, height;
        Snapshot(Bitmap bitmap, int width, int height) {
            this.bitmap = bitmap;
            this.width = width;
            this.height = height;
        }
    }

    private record Pending(long token, Snapshot snapshot, ReleaseAppearance.Style target) {}

    // Main-thread only, process-local and bounded to one image. Never put bitmap data in the
    // saved state or on disk. A token is only consumed by the matching replacement Activity.
    static long stage(Snapshot snapshot, ReleaseAppearance.Style target) {
        long token = ++nextToken;
        pending = new Pending(token, snapshot, target);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (pending != null && pending.token == token) pending = null;
        }, HANDOFF_TTL_MS);
        return token;
    }

    static Snapshot take(long token, ReleaseAppearance.Style target) {
        Pending item = pending;
        if (token == 0L || item == null || item.token != token) return null;
        pending = null;
        return item.target == target ? item.snapshot : null;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private int captureGeneration;
    private Runnable timeout;
    private ViewGroup frame;
    private ViewTreeObserver.OnPreDrawListener preDraw;
    private BitmapDrawable overlay;
    private ValueAnimator fade;

    void capture(Window window, ViewGroup source, Consumer<Snapshot> action) {
        cancel();
        if (source == null || !source.isAttachedToWindow()
                || !source.isLaidOut() || source.getWidth() <= 0 || source.getHeight() <= 0
                || !ReleaseUi.motionEnabled(source.getContext())) {
            action.accept(null);
            return;
        }
        final int width = source.getWidth(), height = source.getHeight();
        int[] location = new int[2];
        source.getLocationInWindow(location);
        Rect bounds = new Rect(location[0], location[1], location[0] + width, location[1] + height);
        int generation = ++captureGeneration;
        timeout = () -> completeCapture(generation, null, action);
        main.postDelayed(timeout, CAPTURE_TIMEOUT_MS);
        try {
            double factor = Math.min(1.0, Math.sqrt(MAX_PIXELS / ((double) width * height)));
            Bitmap pixels = Bitmap.createBitmap(Math.max(1, (int) (width * factor)),
                    Math.max(1, (int) (height * factor)), Bitmap.Config.ARGB_8888);
            // PixelCopy samples the actual rendered surface, avoiding software Canvas drawing of
            // hardware-only COUI materials. No screen permission and no persistent captures.
            PixelCopy.request(window, bounds, pixels, result ->
                    completeCapture(generation, result == PixelCopy.SUCCESS
                            ? new Snapshot(pixels, width, height) : null, action), main);
        } catch (RuntimeException | OutOfMemoryError failure) {
            completeCapture(generation, null, action);
        }
    }

    private void completeCapture(int generation, Snapshot snapshot, Consumer<Snapshot> action) {
        if (generation != captureGeneration) return;
        captureGeneration++;
        if (timeout != null) main.removeCallbacks(timeout);
        timeout = null;
        action.accept(snapshot);
    }

    boolean isPresenting() { return frame != null; }

    void present(ViewGroup destination, Snapshot snapshot) {
        cancel();
        if (snapshot == null || destination == null || !ReleaseUi.motionEnabled(destination.getContext()))
            return;
        frame = destination;
        // Wait for final layout and put the old frame above the new frame BEFORE its first draw.
        // No scaling or sliding the new view hierarchy, so neither title nor navigation jumps.
        preDraw = () -> {
            removePreDraw();
            if (frame != destination || destination.getWidth() != snapshot.width
                    || destination.getHeight() != snapshot.height
                    || !ReleaseUi.motionEnabled(destination.getContext())) {
                cancel();
                return true;
            }
            overlay = new BitmapDrawable(destination.getResources(), snapshot.bitmap);
            overlay.setFilterBitmap(true);
            overlay.setBounds(0, 0, snapshot.width, snapshot.height);
            destination.getOverlay().add(overlay);
            destination.postOnAnimation(() -> {
                if (frame != destination || overlay == null) return;
                fade = ValueAnimator.ofInt(255, 0);
                fade.setDuration(FADE_MS);
                fade.setInterpolator(new PathInterpolator(.2f, .0f, .2f, 1f));
                fade.addUpdateListener(a -> {
                    if (overlay != null) overlay.setAlpha((Integer) a.getAnimatedValue());
                });
                fade.addListener(new android.animation.AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(android.animation.Animator a) {
                        if (fade == a) {
                            fade = null;
                            cancel();
                        }
                    }
                });
                fade.start();
            });
            return true;
        };
        destination.getViewTreeObserver().addOnPreDrawListener(preDraw);
        destination.invalidate();
    }

    private void removePreDraw() {
        if (frame != null && preDraw != null && frame.getViewTreeObserver().isAlive())
            frame.getViewTreeObserver().removeOnPreDrawListener(preDraw);
        preDraw = null;
    }

    void cancel() {
        captureGeneration++;
        if (timeout != null) main.removeCallbacks(timeout);
        timeout = null;
        removePreDraw();
        ValueAnimator previous = fade;
        fade = null;
        if (previous != null) previous.cancel();
        if (frame != null && overlay != null) frame.getOverlay().remove(overlay);
        overlay = null;
        frame = null;
    }
}