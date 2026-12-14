package cn.deepseek.rumian.ui;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * 三柱柔和律动声波指示器：
 * - 未播放：3 根静谧低矮月灰短柱；
 * - 播放中：3 根错开相位的柔和暖香槟律动柱，开启/暂停时平滑插值过渡。
 */
public class MiniWaveView extends View {

    private static final int BAR_COUNT = 3;
    private static final float[] IDLE_HEIGHTS = {0.28f, 0.38f, 0.26f};
    private static final float[] PHASE_OFFSETS = {0.0f, 2.1f, 4.0f};
    private static final int COLOR_IDLE = 0x7A9C978E;
    private static final int COLOR_ACTIVE = 0xFFE4C590;

    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();
    private final ArgbEvaluator argb = new ArgbEvaluator();

    private boolean playing = false;
    private float activeBlend = 0f;
    private float phase = 0f;
    private ValueAnimator waveAnim;
    private ValueAnimator blendAnim;

    public MiniWaveView(Context c) {
        super(c);
        barPaint.setStyle(Paint.Style.FILL);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    public void setPlaying(boolean playing) {
        if (this.playing == playing) return;
        this.playing = playing;
        if (playing) {
            startWaveAnim();
        }
        startBlendAnim(playing ? 1f : 0f);
    }

    private void startWaveAnim() {
        if (waveAnim == null) {
            waveAnim = ValueAnimator.ofFloat(0f, 1f);
            waveAnim.setDuration(1300);
            waveAnim.setRepeatCount(ValueAnimator.INFINITE);
            waveAnim.setRepeatMode(ValueAnimator.RESTART);
            waveAnim.setInterpolator(new LinearInterpolator());
            waveAnim.addUpdateListener(a -> {
                phase = (float) a.getAnimatedValue();
                if (isShown()) invalidate();
            });
        }
        if (isAttachedToWindow() && getVisibility() == VISIBLE) {
            if (!waveAnim.isStarted()) waveAnim.start();
            else if (waveAnim.isPaused()) waveAnim.resume();
        }
    }

    private void startBlendAnim(float target) {
        if (blendAnim != null) blendAnim.cancel();
        blendAnim = ValueAnimator.ofFloat(activeBlend, target);
        blendAnim.setDuration(260);
        blendAnim.addUpdateListener(a -> {
            activeBlend = (float) a.getAnimatedValue();
            if (!playing && activeBlend <= 0.01f && waveAnim != null && waveAnim.isRunning()) {
                waveAnim.pause();
            }
            invalidate();
        });
        blendAnim.start();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (playing) startWaveAnim();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (waveAnim == null) return;
        if (visibility == VISIBLE && playing) {
            if (!waveAnim.isStarted()) waveAnim.start();
            else if (waveAnim.isPaused()) waveAnim.resume();
        } else if (waveAnim.isRunning()) {
            waveAnim.pause();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (waveAnim != null) {
            waveAnim.cancel();
            waveAnim = null;
        }
        if (blendAnim != null) {
            blendAnim.cancel();
            blendAnim = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(Math.round(dp(18)), Math.round(dp(16)));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float barW = dp(2.6f);
        float gap = dp(2.8f);
        float totalW = BAR_COUNT * barW + (BAR_COUNT - 1) * gap;
        float startX = (w - totalW) * 0.5f;
        float corner = barW * 0.5f;
        float maxH = h - dp(2f);
        float cy = h * 0.5f;

        barPaint.setColor((Integer) argb.evaluate(activeBlend, COLOR_IDLE, COLOR_ACTIVE));
        double twoPi = Math.PI * 2.0;

        for (int i = 0; i < BAR_COUNT; i++) {
            float waveRatio = (float) (0.28 + 0.66 * (0.5 + 0.5 * Math.sin(phase * twoPi + PHASE_OFFSETS[i])));
            float ratio = IDLE_HEIGHTS[i] + (waveRatio - IDLE_HEIGHTS[i]) * activeBlend;
            float barH = Math.max(barW, maxH * ratio);
            float left = startX + i * (barW + gap);
            barRect.set(left, cy - barH * 0.5f, left + barW, cy + barH * 0.5f);
            c.drawRoundRect(barRect, corner, corner, barPaint);
        }
    }
}
