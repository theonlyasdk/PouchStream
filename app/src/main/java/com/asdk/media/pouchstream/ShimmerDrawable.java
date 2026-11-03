package com.asdk.media.pouchstream;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.animation.LinearInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Loading placeholder for media thumbnails: a dark rounded rectangle with a
 * soft highlight that sweeps across. Drawn INSIDE the thumbnail ImageView, so
 * the shimmer is exactly thumbnail-sized (77x48dp, 4dp corners from the shape).
 * One instance animates one row; stopped explicitly by the adapter.
 */
public class ShimmerDrawable extends Drawable {

    private static final int COLOR_BASE = 0xFF1E1E1E;
    private static final int COLOR_SHINE = 0x30FFFFFF;

    private final float cornerRadius;
    private final ValueAnimator animator;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rectF = new RectF();
    private final Path clipPath = new Path();
    private float phase;

    public ShimmerDrawable(float cornerRadiusPx) {
        this.cornerRadius = cornerRadiusPx;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(1150);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setRepeatMode(ValueAnimator.RESTART);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(animation -> {
            phase = (float) animation.getAnimatedValue();
            invalidateSelf();
        });
    }

    public void start() {
        if (!animator.isRunning()) {
            animator.start();
        }
    }

    public void stop() {
        animator.cancel();
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) {
            return;
        }
        rectF.set(bounds);
        clipPath.reset();
        clipPath.addRoundRect(rectF, cornerRadius, cornerRadius, Path.Direction.CW);
        int save = canvas.save();
        canvas.clipPath(clipPath);
        paint.setShader(null);
        paint.setColor(COLOR_BASE);
        canvas.drawRect(rectF, paint);

        // Soft moving highlight band, transparent -> white -> transparent.
        float band = Math.max(rectF.width() * 0.55f, 1f);
        float x = -band + (rectF.width() + 2 * band) * phase;
        paint.setShader(new LinearGradient(x, rectF.centerY(), x + band, rectF.centerY(),
                new int[]{0, COLOR_SHINE, 0}, null, Shader.TileMode.CLAMP));
        canvas.drawRect(rectF, paint);
        paint.setShader(null);
        canvas.restoreToCount(save);
    }

    @Override
    public void setAlpha(int alpha) {
        // Fixed look; matches the static placeholder underneath bg_media_thumb.
    }

    /**
     * Binds the animation lifetime to visibility: ImageView calls this on
     * attach/detach, so a destroyed screen can never leave an infinite
     * ValueAnimator registered with the Choreographer.
     */
    @Override
    public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        if (visible) {
            start();
        }
        else {
            stop();
        }
        return changed;
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        // Not tintable.
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
