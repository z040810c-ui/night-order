package cn.deepseek.rumian.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.LinearLayout;

/**
 * 双主题克制容器卡片：
 * - 暗夜月影：低饱和黑曜石表面 (#11161F) + 细微发丝边框，去除塑料顶部反光条；
 * - 晨雾凝光：纯净白底 (#FFFFFF) + 柔和微阴影与极细描边，轻盈通透；
 * - 保留指尖沿 LightField 扫过时的克制边缘微光反馈。
 */
public class GlowCard extends LinearLayout implements LightField.Listener {

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint specularPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint touchEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF rr = new RectF();
    private final RectF strokeRr = new RectF();
    private final Matrix matrix = new Matrix();
    private final int[] selfLoc = new int[2];
    private final int[] rootLoc = new int[2];

    private Shader touchEdgeShader;
    private float edgeGlowRadius;

    private float press = 0f;
    private final float radius;
    private final ValueAnimator fade;
    private LightField boundField;
    private LightRoot boundRoot;
    private final boolean forceDark;

    public GlowCard(Context c) {
        this(c, false);
    }

    public GlowCard(Context c, boolean forceDark) {
        super(c);
        this.forceDark = forceDark;
        setWillNotDraw(false);
        setOrientation(VERTICAL);
        setPadding(Math.round(dp(20)), Math.round(dp(18)), Math.round(dp(20)), Math.round(dp(18)));
        radius = dp(20);

        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeWidth(Math.max(1f, dp(0.8f)));

        specularPaint.setStyle(Paint.Style.STROKE);
        specularPaint.setStrokeWidth(Math.max(1f, dp(0.75f)));

        touchEdgePaint.setStyle(Paint.Style.STROKE);
        touchEdgePaint.setStrokeWidth(Math.max(1.5f, dp(1.25f)));

        edgeGlowRadius = dp(200);
        ThemeTokens t = tokens();
        int edgePeak = t.light ? 0x558C6239 : 0x7CE4C590;
        int edgeMid = t.light ? 0x1A8C6239 : 0x24E4C590;
        touchEdgeShader = new RadialGradient(0, 0, edgeGlowRadius,
                new int[]{edgePeak, edgeMid, 0x00000000},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);

        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        if (t.light) {
            setElevation(dp(2.5f));
            if (Build.VERSION.SDK_INT >= 28) {
                setOutlineAmbientShadowColor(0x121A1815);
                setOutlineSpotShadowColor(0x161A1815);
            }
        }

        fade = ValueAnimator.ofFloat(1f, 0f);
        fade.setDuration(240);
        fade.setInterpolator(new DecelerateInterpolator());
        fade.addUpdateListener(a -> {
            press = (float) a.getAnimatedValue();
            invalidate();
        });
    }

    private ThemeTokens tokens() {
        return forceDark ? ThemeTokens.dark() : ThemeTokens.of(getContext());
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        boundRoot = LightField.findRoot(this);
        boundField = boundRoot != null ? boundRoot.getLightField() : null;
        if (boundField != null) boundField.addListener(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (fade != null) fade.cancel();
        if (boundField != null) {
            boundField.removeListener(this);
            boundField = null;
        }
        boundRoot = null;
        super.onDetachedFromWindow();
    }

    @Override
    public void onLightChanged(LightField field) {
        if (!isShown()) return;
        float intens = field.getIntensity();
        if (intens <= 0.005f) {
            invalidate();
            return;
        }
        if (boundRoot != null && getWidth() > 0 && getHeight() > 0) {
            boundRoot.getLocationInWindow(rootLoc);
            getLocationInWindow(selfLoc);
            float lx = field.getX() - (selfLoc[0] - rootLoc[0]);
            float ly = field.getY() - (selfLoc[1] - rootLoc[1]);
            float margin = edgeGlowRadius;
            if (lx >= -margin && lx <= getWidth() + margin && ly >= -margin && ly <= getHeight() + margin) {
                invalidate();
            }
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                fade.cancel();
                press = 1f;
                animate().scaleX(0.991f).scaleY(0.991f)
                        .setDuration(75)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
                invalidate();
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                animate().scaleX(1f).scaleY(1f)
                        .setDuration(260)
                        .setInterpolator(new OvershootInterpolator(1.5f))
                        .start();
                fade.start();
                break;
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        ThemeTokens t = tokens();
        rr.set(0, 0, w, h);

        fillPaint.setColor(t.surface);
        c.drawRoundRect(rr, radius, radius, fillPaint);

        if (press > 0.01f) {
            fillPaint.setColor(t.light ? 0xFF0F172A : 0xFFFFFFFF);
            fillPaint.setAlpha(Math.round(press * (t.light ? 6 : 8)));
            c.drawRoundRect(rr, radius, radius, fillPaint);
            fillPaint.setAlpha(255);
        }
        super.onDraw(c);
    }

    @Override
    protected void dispatchDraw(Canvas c) {
        super.dispatchDraw(c);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        ThemeTokens t = tokens();

        float half = edgePaint.getStrokeWidth() / 2f;
        strokeRr.set(half, half, w - half, h - half);
        edgePaint.setColor(t.border);
        c.drawRoundRect(strokeRr, radius, radius, edgePaint);

        if (!t.light) {
            specularPaint.setColor(0x1CFFFFFF);
            c.drawLine(radius, half + 0.5f, w - radius, half + 0.5f, specularPaint);
        }

        if (boundField != null && boundRoot != null && boundField.getIntensity() > 0.01f) {
            boundRoot.getLocationInWindow(rootLoc);
            getLocationInWindow(selfLoc);
            float lx = boundField.getX() - (selfLoc[0] - rootLoc[0]);
            float ly = boundField.getY() - (selfLoc[1] - rootLoc[1]);
            float margin = edgeGlowRadius;
            if (lx >= -margin && lx <= w + margin && ly >= -margin && ly <= h + margin) {
                matrix.setTranslate(lx, ly);
                touchEdgeShader.setLocalMatrix(matrix);
                touchEdgePaint.setShader(touchEdgeShader);
                touchEdgePaint.setAlpha(Math.round(boundField.getIntensity() * 220));
                c.drawRoundRect(strokeRr, radius, radius, touchEdgePaint);
                touchEdgePaint.setAlpha(255);
            }
        }
    }
}
