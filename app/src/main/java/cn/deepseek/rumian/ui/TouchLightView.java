package cn.deepseek.rumian.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** 指尖光：手指按到哪里，光就跟到哪里，松开时散开淡出。 */
public class TouchLightView extends View {

    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix m = new Matrix();

    private float x = -999, y = -999;
    private float radius;
    private float alpha = 0f;
    private Shader shader;
    private float shaderRadius = -1;
    private android.animation.ValueAnimator release;

    public TouchLightView(Context c) {
        super(c);
        setClickable(false);
        setFocusable(false);
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    public void observe(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                if (release != null) release.cancel();
                float dx = ev.getX() - x;
                float dy = ev.getY() - y;
                float speed = (x < 0) ? 0 : (float) Math.sqrt(dx * dx + dy * dy);
                x = ev.getX();
                y = ev.getY();
                radius = dp(68) + Math.min(dp(26), speed * 0.8f);
                alpha = 1f;
                invalidate();
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (alpha <= 0.01f) break;
                final float startR = radius;
                release = android.animation.ValueAnimator.ofFloat(1f, 0f);
                release.setDuration(420);
                release.setInterpolator(new DecelerateInterpolator());
                release.addUpdateListener(a -> {
                    alpha = (float) a.getAnimatedValue();
                    radius = startR + (1f - alpha) * dp(26);
                    invalidate();
                });
                release.start();
                break;
        }
    }

    private Shader shaderFor(float r) {
        if (shader == null || Math.abs(r - shaderRadius) > 0.5f) {
            shaderRadius = r;
            shader = new RadialGradient(0, 0, r,
                    new int[]{0x1FFFFFFF, 0x109DB4FF, 0x045B8CFF, 0x00000000},
                    new float[]{0f, 0.34f, 0.68f, 1f}, Shader.TileMode.CLAMP);
        }
        return shader;
    }

    @Override protected void onDraw(Canvas c) {
        if (alpha <= 0.01f || radius <= 0) return;
        m.setTranslate(x, y);
        Shader s = shaderFor(radius);
        s.setLocalMatrix(m);
        halo.setShader(s);
        halo.setAlpha((int) (alpha * 255));
        c.drawCircle(x, y, radius, halo);
    }

    public void stop() {
        if (release != null) release.cancel();
        alpha = 0f;
        invalidate();
    }
}
