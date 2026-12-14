package cn.deepseek.rumian.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.TextView;

/** 星光凝光扫光文字：保持高对比星光白基底，柔和冰蓝高光流过。 */
public class ShimmerText extends TextView {

    private LinearGradient grad;
    private final Matrix m = new Matrix();
    private float phase = 0f;
    private int w;
    private ValueAnimator anim;

    public ShimmerText(Context c) {
        super(c);
        setTextColor(0xFFF4F7FF);
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(5200);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setRepeatMode(ValueAnimator.RESTART);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(a -> {
            phase = (float) a.getAnimatedValue();
            if (isShown()) invalidate();
        });
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (anim != null && !anim.isStarted()) anim.start();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (anim == null) return;
        if (visibility == VISIBLE) {
            if (!anim.isStarted()) anim.start();
            else if (anim.isPaused()) anim.resume();
        } else if (anim.isRunning()) {
            anim.pause();
        }
    }

    @Override
    protected void onSizeChanged(int nw, int nh, int ow, int oh) {
        super.onSizeChanged(nw, nh, ow, oh);
        w = nw;
        grad = new LinearGradient(0, 0, Math.max(1, w), 0,
                new int[]{0xFFEEF3FF, 0xFFFFFFFF, 0xFFB8CDFF, 0xFFEEF3FF},
                new float[]{0f, 0.42f, 0.58f, 1f}, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (grad != null && getPaint() != null) {
            float shift = (phase * 2.2f - 0.6f) * w;
            m.setTranslate(shift, 0);
            grad.setLocalMatrix(m);
            getPaint().setShader(grad);
        }
        super.onDraw(c);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (anim != null) anim.cancel();
    }
}
