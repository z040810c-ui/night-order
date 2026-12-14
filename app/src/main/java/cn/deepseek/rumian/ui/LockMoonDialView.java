package cn.deepseek.rumian.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.view.View;
import android.view.animation.LinearInterpolator;

import java.util.Calendar;
import java.util.Locale;

/**
 * 锁机界面主视觉：月环星轨指针时钟。
 * - 外圈：暖香槟呼吸光晕、8 颗星尘、白噪音播放水波微晕及今晚守护进度光弧；
 * - 内盘：哑光黑曜石表盘、60 刻度（12/3/6/9 暖金主时标）、NIGHT ORDER 签名、6 点位等宽数字副窗；
 * - 指针：实时平滑走针的雕刻剑形时针/分针 + 暖香槟扫秒针；床头极简模式收敛为低亮度夜光指针盘。
 */
public class LockMoonDialView extends View {

    // 8 颗固定种子星尘：[基础角度(deg), 半径倍数(相对主环), 大小(dp), 闪烁相位偏移]
    private static final float[][] STARS = {
            {-52f, 1.09f, 1.4f, 0.0f},
            {18f,  1.12f, 1.7f, 1.1f},
            {64f,  1.07f, 1.2f, 2.3f},
            {116f, 1.11f, 1.5f, 3.4f},
            {154f, 1.08f, 1.1f, 4.2f},
            {208f, 1.12f, 1.6f, 5.0f},
            {-124f, 1.09f, 1.3f, 1.8f},
            {-88f, 1.14f, 1.2f, 2.9f}
    };

    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dialBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint playHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint secPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF arcRect = new RectF();
    private final Matrix gradMatrix = new Matrix();
    private final Path handPath = new Path();
    private final Calendar cal = Calendar.getInstance();

    private float targetProgress = 0.08f;
    private float currentProgress = 0.08f;
    private boolean playing = false;
    private float playingBlend = 0f;
    private boolean minimalMode = false;
    private float minimalBlend = 0f;

    private float phase = 0f;
    private ValueAnimator anim;
    private Shader centerGlowShader;
    private float lastGlowRadius = -1f;

    public LockMoonDialView(Context c) {
        super(c);
        glowPaint.setStyle(Paint.Style.FILL);
        starPaint.setStyle(Paint.Style.FILL);

        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(dp(1.2f));

        dialBgPaint.setStyle(Paint.Style.FILL);

        innerRingPaint.setStyle(Paint.Style.STROKE);
        innerRingPaint.setStrokeWidth(Math.max(1f, dp(0.75f)));

        tickPaint.setStyle(Paint.Style.STROKE);
        tickPaint.setStrokeCap(Paint.Cap.ROUND);

        playHaloPaint.setStyle(Paint.Style.STROKE);
        playHaloPaint.setStrokeWidth(dp(7.0f));

        arcGlowPaint.setStyle(Paint.Style.STROKE);
        arcGlowPaint.setStrokeCap(Paint.Cap.ROUND);
        arcGlowPaint.setStrokeWidth(dp(9.0f));

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setStrokeWidth(dp(2.6f));

        dotPaint.setStyle(Paint.Style.FILL);

        textPaint.setTextAlign(Paint.Align.CENTER);

        handShadowPaint.setStyle(Paint.Style.FILL);
        handShadowPaint.setColor(0x52000000);

        handPaint.setStyle(Paint.Style.FILL);

        secPaint.setStyle(Paint.Style.STROKE);
        secPaint.setStrokeCap(Paint.Cap.ROUND);
        secPaint.setStrokeWidth(dp(1.1f));
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    public void setProgress(float ratio) {
        float clamped = Math.max(0.03f, Math.min(1f, ratio));
        if (Math.abs(clamped - targetProgress) > 0.002f) {
            targetProgress = clamped;
            if (anim == null || !anim.isRunning()) {
                currentProgress = targetProgress;
                invalidate();
            }
        }
    }

    public void setPlaying(boolean playing) {
        if (this.playing != playing) {
            this.playing = playing;
            invalidate();
        }
    }

    public void setMinimalMode(boolean minimal) {
        if (this.minimalMode != minimal) {
            this.minimalMode = minimal;
            invalidate();
        }
    }

    private void ensureAnimator() {
        if (anim == null) {
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(6000);
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setRepeatMode(ValueAnimator.RESTART);
            anim.setInterpolator(new LinearInterpolator());
            anim.addUpdateListener(a -> {
                phase = (float) a.getAnimatedValue();
                currentProgress += (targetProgress - currentProgress) * 0.14f;
                playingBlend += ((playing ? 1f : 0f) - playingBlend) * 0.10f;
                minimalBlend += ((minimalMode ? 1f : 0f) - minimalBlend) * 0.12f;
                if (isShown()) invalidate();
            });
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ensureAnimator();
        if (getVisibility() == VISIBLE && !anim.isStarted()) {
            anim.start();
        }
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
    protected void onDetachedFromWindow() {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int defSize = Math.round(dp(284));
        int minSize = Math.round(dp(220));
        int wMode = MeasureSpec.getMode(widthMeasureSpec);
        int wSize = MeasureSpec.getSize(widthMeasureSpec);
        int hMode = MeasureSpec.getMode(heightMeasureSpec);
        int hSize = MeasureSpec.getSize(heightMeasureSpec);

        int size = defSize;
        if (wMode == MeasureSpec.EXACTLY) {
            size = wSize;
        } else if (wMode == MeasureSpec.AT_MOST && wSize > 0) {
            size = Math.min(defSize, Math.max(minSize, wSize - Math.round(dp(40))));
        }
        if (hMode == MeasureSpec.EXACTLY) {
            setMeasuredDimension(size, hSize);
        } else if (hMode == MeasureSpec.AT_MOST && hSize > 0) {
            int finalSize = Math.min(size, hSize);
            setMeasuredDimension(finalSize, finalSize);
        } else {
            setMeasuredDimension(size, size);
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cx = w / 2f;
        float cy = h / 2f;
        float minDim = Math.min(w, h);
        float radius = minDim * 0.435f;
        float dialR = radius - dp(12f);
        float glowRadius = minDim * 0.495f;
        float activeFactor = 1f - minimalBlend;

        if (centerGlowShader == null || Math.abs(lastGlowRadius - glowRadius) > 1f) {
            lastGlowRadius = glowRadius;
            centerGlowShader = new RadialGradient(cx, cy, glowRadius,
                    new int[]{0x28E4C590, 0x0AE4C590, 0x00000000},
                    new float[]{0f, 0.60f, 1f},
                    Shader.TileMode.CLAMP);
        }

        // 1. 底层暖香槟呼吸光晕（6 秒慢呼吸，极简态收敛）
        double twoPi = Math.PI * 2.0;
        float breathWave = (float) (0.5 + 0.5 * Math.sin(phase * twoPi));
        float glowAlpha = (0.56f + 0.44f * breathWave + playingBlend * 0.16f) * (0.12f + 0.88f * activeFactor);
        glowPaint.setShader(centerGlowShader);
        glowPaint.setAlpha(Math.round(255f * Math.max(0f, Math.min(1f, glowAlpha))));
        c.drawCircle(cx, cy, glowRadius, glowPaint);
        glowPaint.setShader(null);
        glowPaint.setAlpha(255);

        // 2. 外圈 8 颗缓慢闪烁星尘（极简态淡出）
        if (activeFactor > 0.04f) {
            for (float[] s : STARS) {
                double rad = Math.toRadians(s[0] + phase * 6.0);
                float sr = radius * s[1];
                float sx = (float) (cx + Math.cos(rad) * sr);
                float sy = (float) (cy + Math.sin(rad) * sr);
                float twinkle = (float) (0.35 + 0.65 * (0.5 + 0.5 * Math.sin(phase * twoPi * 2.0 + s[3])));
                int a = Math.round(135f * twinkle * activeFactor);
                starPaint.setColor((a << 24) | 0x00E4C590);
                c.drawCircle(sx, sy, dp(s[2]) * 0.55f, starPaint);
            }
        }

        // 3. 白噪音播放时外环柔和波纹微晕
        if (playingBlend > 0.02f && activeFactor > 0.04f) {
            float wave = (float) (0.5 + 0.5 * Math.sin(phase * twoPi * 3.0));
            float rippleR = radius + dp(4.5f + wave * 3.0f);
            int haloAlpha = Math.round((22f + 20f * wave) * playingBlend * activeFactor);
            playHaloPaint.setColor((haloAlpha << 24) | 0x00E4C590);
            c.drawCircle(cx, cy, rippleR, playHaloPaint);
        }

        // 4. 外圈睡眠守护表圈 + 暖香槟进度光弧与星点
        int trackAlpha = Math.round(34f * (0.35f + 0.65f * activeFactor));
        trackPaint.setColor((trackAlpha << 24) | 0x00FFFFFF);
        c.drawCircle(cx, cy, radius, trackPaint);

        if (activeFactor > 0.04f) {
            arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius);
            float startAngle = -90f;
            float sweepAngle = Math.max(12f, currentProgress * 360f);

            int arcGlowA = Math.round(38f * activeFactor);
            arcGlowPaint.setColor((arcGlowA << 24) | 0x00E4C590);
            c.drawArc(arcRect, startAngle, sweepAngle, false, arcGlowPaint);

            float stopFrac = Math.max(0.05f, Math.min(1f, sweepAngle / 360f));
            SweepGradient sg = new SweepGradient(cx, cy,
                    new int[]{0xFFB99558, 0xFFE4C590, 0xFFF2DAB0},
                    new float[]{0f, stopFrac * 0.6f, stopFrac});
            gradMatrix.setRotate(startAngle, cx, cy);
            sg.setLocalMatrix(gradMatrix);
            arcPaint.setShader(sg);
            arcPaint.setAlpha(Math.round(235f * activeFactor));
            c.drawArc(arcRect, startAngle, sweepAngle, false, arcPaint);
            arcPaint.setShader(null);
            arcPaint.setAlpha(255);

            double endRad = Math.toRadians(startAngle + sweepAngle);
            float ex = (float) (cx + Math.cos(endRad) * radius);
            float ey = (float) (cy + Math.sin(endRad) * radius);
            int haloA = Math.round((78f + 35f * breathWave) * activeFactor);
            dotPaint.setColor((haloA << 24) | 0x00E4C590);
            c.drawCircle(ex, ey, dp(6.5f), dotPaint);
            int coreA = Math.round(235f * activeFactor);
            dotPaint.setColor((coreA << 24) | 0x00F2DAB0);
            c.drawCircle(ex, ey, dp(2.8f), dotPaint);
            dotPaint.setColor((coreA << 24) | 0x00FFFFFF);
            c.drawCircle(ex, ey, dp(1.25f), dotPaint);
        }

        // 5. 内盘暗夜腕表表盘：哑光黑曜石底 + 内发丝环
        dialBgPaint.setColor(lerpColor(0xCC0A0C12, 0xE0050609, minimalBlend));
        c.drawCircle(cx, cy, dialR, dialBgPaint);

        int innerAlpha = Math.round(24f * (0.45f + 0.55f * activeFactor));
        innerRingPaint.setColor((innerAlpha << 24) | 0x00FFFFFF);
        c.drawCircle(cx, cy, dialR, innerRingPaint);

        // 6. 60 精密刻度（12/3/6/9 暖香槟主时标在极简态仍保留微光；其余刻度极简态淡出）
        float tickOuterR = dialR - dp(5f);
        for (int i = 0; i < 60; i++) {
            boolean cardinal = (i % 15 == 0);
            boolean hourMark = (i % 5 == 0) && !cardinal;
            if (!cardinal && activeFactor <= 0.04f) continue;

            double rad = Math.toRadians(-90.0 + i * 6.0);
            float cos = (float) Math.cos(rad);
            float sin = (float) Math.sin(rad);

            float len;
            if (cardinal) {
                len = dp(10f);
                tickPaint.setStrokeWidth(dp(2.2f));
                int a = Math.round(220f * (0.45f + 0.55f * activeFactor));
                tickPaint.setColor((a << 24) | 0x00E4C590);
            } else if (hourMark) {
                len = dp(7f);
                tickPaint.setStrokeWidth(dp(1.5f));
                int a = Math.round(145f * activeFactor);
                tickPaint.setColor((a << 24) | 0x00E8E2D8);
            } else {
                len = dp(3f);
                tickPaint.setStrokeWidth(dp(0.85f));
                int a = Math.round(46f * activeFactor);
                tickPaint.setColor((a << 24) | 0x00FFFFFF);
            }
            float x1 = cx + cos * (tickOuterR - len);
            float y1 = cy + sin * (tickOuterR - len);
            float x2 = cx + cos * tickOuterR;
            float y2 = cy + sin * tickOuterR;
            c.drawLine(x1, y1, x2, y2, tickPaint);
        }

        // 7. 12 点下方微签名：NIGHT ORDER（极简态淡出）
        if (activeFactor > 0.04f) {
            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            textPaint.setTextSize(dp(8.5f));
            textPaint.setLetterSpacing(0.16f);
            textPaint.setFontFeatureSettings(null);
            int sigAlpha = Math.round(90f * activeFactor);
            textPaint.setColor((sigAlpha << 24) | 0x00E4C590);
            c.drawText("NIGHT ORDER", cx, cy - dialR * 0.34f, textPaint);
            textPaint.setLetterSpacing(0f);
        }

        // 实时获取本地时间用于小数字副窗与指针
        cal.setTimeInMillis(System.currentTimeMillis());
        int h24 = cal.get(Calendar.HOUR_OF_DAY);
        int min = cal.get(Calendar.MINUTE);
        int sec = cal.get(Calendar.SECOND);
        int ms = cal.get(Calendar.MILLISECOND);

        // 8. 6 点上方小数字副窗（HH:mm，半夜一眼秒读）
        textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        textPaint.setTextSize(dp(12.5f));
        textPaint.setFontFeatureSettings("tnum");
        int subTimeAlpha = Math.round(82f + 54f * activeFactor); // 0x52 .. 0x88
        textPaint.setColor((subTimeAlpha << 24) | 0x00EAE5DC);
        String timeStr = String.format(Locale.US, "%02d:%02d", h24, min);
        c.drawText(timeStr, cx, cy + dialR * 0.43f, textPaint);

        // 9. 雕刻剑形指针（时针、分针带暗影；极简态降亮至微光夜光感，秒针淡出）
        float secVal = sec + ms / 1000f;
        float minVal = min + secVal / 60f;
        float hourVal = (h24 % 12) + minVal / 60f;

        float hourAngle = hourVal * 30f;
        float minAngle = minVal * 6f;
        float secAngle = secVal * 6f;

        int hourColor = lerpColor(0xA6E4DFD5, 0xFFF4F0E6, activeFactor);
        int minColor = lerpColor(0xB2EAE5DC, 0xFFFAF7F0, activeFactor);

        drawSwordHand(c, cx, cy, hourAngle, dialR * 0.49f, dialR * 0.11f, dp(3.0f), hourColor);
        drawSwordHand(c, cx, cy, minAngle, dialR * 0.73f, dialR * 0.14f, dp(2.3f), minColor);

        // 10. 暖香槟扫秒针（极简态淡出）
        if (activeFactor > 0.04f) {
            int secAlpha = Math.round(235f * activeFactor);
            secPaint.setColor((secAlpha << 24) | 0x00E4C590);
            c.save();
            c.rotate(secAngle, cx, cy);
            c.drawLine(cx, cy + dialR * 0.18f, cx, cy - dialR * 0.80f, secPaint);
            c.restore();
        }

        // 11. 中心精密轴帽
        int capAlpha = Math.round(160f + 95f * activeFactor);
        dotPaint.setColor((capAlpha << 24) | 0x00E4C590);
        c.drawCircle(cx, cy, dp(4.2f), dotPaint);
        dotPaint.setColor(0xFF0A0C12);
        c.drawCircle(cx, cy, dp(1.8f), dotPaint);
    }

    private void drawSwordHand(Canvas c, float cx, float cy, float angleDeg,
                               float length, float tail, float halfW, int color) {
        handPath.reset();
        handPath.moveTo(0f, -length);
        handPath.lineTo(halfW, -length * 0.18f);
        handPath.lineTo(halfW * 0.70f, tail);
        handPath.lineTo(-halfW * 0.70f, tail);
        handPath.lineTo(-halfW, -length * 0.18f);
        handPath.close();

        float shadowOff = dp(1.5f);
        c.save();
        c.translate(cx + shadowOff, cy + shadowOff);
        c.rotate(angleDeg);
        c.drawPath(handPath, handShadowPaint);
        c.restore();

        c.save();
        c.translate(cx, cy);
        c.rotate(angleDeg);
        handPaint.setColor(color);
        c.drawPath(handPath, handPaint);
        c.restore();
    }

    private static int lerpColor(int a, int b, float t) {
        int aa = (a >>> 24) & 0xFF, ar = (a >>> 16) & 0xFF, ag = (a >>> 8) & 0xFF, ab = a & 0xFF;
        int ba = (b >>> 24) & 0xFF, br = (b >>> 16) & 0xFF, bg = (b >>> 8) & 0xFF, bb = b & 0xFF;
        int ra = Math.round(aa + (ba - aa) * t);
        int rr = Math.round(ar + (br - ar) * t);
        int rg = Math.round(ag + (bg - ag) * t);
        int rb = Math.round(ab + (bb - ab) * t);
        return (ra << 24) | (rr << 16) | (rg << 8) | rb;
    }
}
