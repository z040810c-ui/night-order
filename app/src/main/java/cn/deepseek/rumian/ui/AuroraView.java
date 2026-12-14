package cn.deepseek.rumian.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * 双主题氛围画布：
 * - 支持「暗夜月影」（深黑曜石+克制月光微晕）与「晨雾凝光」（雾白微光）自适应切换；
 * - 锁屏页面（STYLE_LOCK）恒定保持静谧暗夜护眼色调。
 */
public class AuroraView extends View implements LightField.Listener {

    public static final int STYLE_MAIN = 0;
    public static final int STYLE_LOCK = 1;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix matrix = new Matrix();

    private AgslAuroraHelper agsl;
    private boolean agslTried = false;

    private int w = 0, h = 0;
    private int style = STYLE_MAIN;
    private boolean lastLight = false;

    private Shader baseGrad, glowMoon, glowSlate, touchGlow;
    private float touchShaderR = -1f;
    private LightField boundField;

    public AuroraView(Context c) {
        this(c, STYLE_MAIN);
    }

    public AuroraView(Context c, int style) {
        super(c);
        this.style = style;
    }

    public AuroraView(Context c, AttributeSet a) {
        super(c, a);
    }

    public void setStyle(int style) {
        if (this.style != style) {
            this.style = style;
            buildFallbackShaders();
            invalidate();
        }
    }

    private boolean effectiveLight() {
        return style == STYLE_MAIN && ThemeTokens.isLight(getContext());
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        boundField = LightField.find(this);
        if (boundField != null) boundField.addListener(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (boundField != null) {
            boundField.removeListener(this);
            boundField = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    public void onLightChanged(LightField field) {
        invalidate();
    }

    @Override
    protected void onSizeChanged(int nw, int nh, int ow, int oh) {
        super.onSizeChanged(nw, nh, ow, oh);
        w = nw;
        h = nh;
        buildFallbackShaders();
    }

    private void buildFallbackShaders() {
        if (w <= 0 || h <= 0) return;
        boolean light = effectiveLight();
        lastLight = light;
        if (light) {
            baseGrad = new LinearGradient(0, 0, 0, h,
                    new int[]{0xFFF9F7F2, 0xFFF5F3EE, 0xFFF2EFE9},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            glowMoon = new RadialGradient(0, 0, w * 0.90f,
                    new int[]{0x148C6239, 0x058C6239, 0x00F5F3EE},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
            glowSlate = new RadialGradient(0, 0, w * 0.85f,
                    new int[]{0x0D157F5E, 0x00F5F3EE},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP);
            touchShaderR = Math.max(w * 0.36f, 200f);
            touchGlow = new RadialGradient(0, 0, touchShaderR,
                    new int[]{0x128C6239, 0x00F5F3EE},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP);
        } else {
            baseGrad = new LinearGradient(0, 0, 0, h,
                    new int[]{0xFF0A0B0F, 0xFF07080B, 0xFF050608},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            glowMoon = new RadialGradient(0, 0, w * 0.85f,
                    new int[]{0x14E4C590, 0x05E4C590, 0x0007080B},
                    new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);
            glowSlate = new RadialGradient(0, 0, w * 0.95f,
                    new int[]{0x161E2028, 0x06101318, 0x0007080B},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
            touchShaderR = Math.max(w * 0.38f, 210f);
            touchGlow = new RadialGradient(0, 0, touchShaderR,
                    new int[]{0x18E4C590, 0x0007080B},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP);
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        boolean light = effectiveLight();
        if (w <= 0 || h <= 0) {
            c.drawColor(light ? 0xFFF5F3EE : 0xFF07080B);
            return;
        }
        if (light != lastLight) buildFallbackShaders();

        float tx = boundField != null ? boundField.getX() : -1000f;
        float ty = boundField != null ? boundField.getY() : -1000f;
        float ta = boundField != null ? boundField.getIntensity() : 0f;
        float shift = boundField != null ? boundField.getShift() : 0f;

        if (!agslTried) {
            agslTried = true;
            agsl = AgslAuroraHelper.tryCreate();
        }
        if (agsl != null && agsl.draw(c, w, h, tx, ty, ta, shift, style, light)) {
            return;
        }

        paint.setShader(baseGrad);
        c.drawRect(0, 0, w, h, paint);

        float ax = w * (0.28f + shift * 0.14f);
        float ay = h * 0.12f;
        matrix.setTranslate(ax, ay);
        glowSlate.setLocalMatrix(matrix);
        paint.setShader(glowSlate);
        c.drawCircle(ax, ay, w * 0.95f, paint);

        float mx = w * 0.50f;
        float my = h * 0.16f;
        matrix.setTranslate(mx, my);
        glowMoon.setLocalMatrix(matrix);
        paint.setShader(glowMoon);
        c.drawCircle(mx, my, w * 0.85f, paint);

        if (ta > 0.01f && touchGlow != null) {
            matrix.setTranslate(tx, ty);
            touchGlow.setLocalMatrix(matrix);
            paint.setShader(touchGlow);
            paint.setAlpha(Math.round(ta * 255));
            c.drawCircle(tx, ty, touchShaderR, paint);
            paint.setAlpha(255);
        }
        paint.setShader(null);
    }

    public void stop() {
        if (boundField != null) {
            boundField.removeListener(this);
            boundField = null;
        }
    }
}
