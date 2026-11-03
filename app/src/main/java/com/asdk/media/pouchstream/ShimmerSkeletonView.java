package com.asdk.media.pouchstream;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.NonNull;

public class ShimmerSkeletonView extends View {

    private static final int ROWS = 4;
    private static final long DURATION_MS = 1100L;

    private static final int BASE_COLOR = 0xFF242424;
    private static final int HIGHLIGHT_COLOR = 0xFF3A3A3A;

    // Allocated once for the whole class, never per frame
    private static final int[] GRADIENT_COLORS = {BASE_COLOR, HIGHLIGHT_COLOR, BASE_COLOR};
    private static final float[] GRADIENT_POSITIONS = {0f, 0.5f, 1f};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bar = new RectF();
    private final Matrix shaderMatrix = new Matrix();
    private final float density;

    private LinearGradient shader;
    private float sweep;
    private ValueAnimator animator;
    private float phase;

    public ShimmerSkeletonView(Context context) {
        this(context, null);
    }

    public ShimmerSkeletonView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ShimmerSkeletonView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0) {
            shader = null;
            paint.setShader(null);
            return;
        }
        sweep = w * 0.35f;
        // Fixed geometry from x = 0 to x = sweep; the matrix does the moving
        shader = new LinearGradient(0f, 0f, sweep, 0f,
                GRADIENT_COLORS, GRADIENT_POSITIONS, Shader.TileMode.CLAMP);
        paint.setShader(shader);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (animator == null) {
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(DURATION_MS);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(a -> {
                phase = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        if (width <= 0f || shader == null) {
            return;
        }

        float rowPitch = 44f * density;
        float barHeight = 10f * density;
        float top = 2f * density;
        float start = -sweep + phase * (width + sweep);

        // Reuse the same gradient and matrix, only the translation changes
        shaderMatrix.setTranslate(start, 0f);
        shader.setLocalMatrix(shaderMatrix);
        paint.setShader(shader);

        for (int i = 0; i < ROWS; i++) {
            float rowTop = top + i * rowPitch;
            bar.set(0f, rowTop, width * 0.28f, rowTop + barHeight);
            canvas.drawRoundRect(bar, barHeight / 2f, barHeight / 2f, paint);
            float valueTop = rowTop + 16f * density;
            bar.set(0f, valueTop, width * 0.62f, valueTop + barHeight);
            canvas.drawRoundRect(bar, barHeight / 2f, barHeight / 2f, paint);
        }
    }
}