package cn.deepseek.rumian.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.view.View;

import java.util.Calendar;
import java.util.Locale;

/**
 * 首页主视觉：24 小时精密腕表式睡眠表盘。
 * 上顶点 00:00、右侧 06:00、下方 12:00、左侧 18:00，配 24 小时精细刻度、渐变守护弧与等宽数字排版。
 */
public class SleepArcHeroView extends View {

    private final Paint dialBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();
    private final RectF pillRect = new RectF();
    private final Matrix gradMatrix = new Matrix();

    private int bedMin = 23 * 60 + 30;
    private int wakeMin = 7 * 60;
    private boolean autoOn = false;
    private boolean lockedNow = false;
    private String countdownLabel = "待机中";

    public SleepArcHeroView(Context c) {
        super(c);
        dialBgPaint.setStyle(Paint.Style.FILL);
        innerRingPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeCap(Paint.Cap.ROUND);
        tickPaint.setStyle(Paint.Style.STROKE);
        tickPaint.setStrokeCap(Paint.Cap.ROUND);
        pillBgPaint.setStyle(Paint.Style.FILL);
        pillStrokePaint.setStyle(Paint.Style.STROKE);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setFontFeatureSettings("tnum");
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    public void setState(int bedMin, int wakeMin, boolean autoOn, boolean lockedNow, String countdownLabel) {
        this.bedMin = ((bedMin % 1440) + 1440) % 1440;
        this.wakeMin = ((wakeMin % 1440) + 1440) % 1440;
        this.autoOn = autoOn;
        this.lockedNow = lockedNow;
        this.countdownLabel = countdownLabel == null ? "" : countdownLabel;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = Math.round(dp(248));
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        ThemeTokens t = ThemeTokens.of(getContext());
        float cx = w / 2f;
        float cy = h / 2f;
        float radius = Math.min(w * 0.36f, h * 0.34f);

        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius);

        // 内盘微质感底圆与精密内圈
        dialBgPaint.setColor(t.light ? 0xFFFDFBF7 : 0xFF0C0E13);
        c.drawCircle(cx, cy, radius - dp(4.5f), dialBgPaint);

        innerRingPaint.setStrokeWidth(Math.max(1f, dp(0.75f)));
        innerRingPaint.setColor(t.divider);
        c.drawCircle(cx, cy, radius - dp(12.5f), innerRingPaint);

        // 外环底轨
        trackPaint.setStrokeWidth(dp(8.5f));
        trackPaint.setColor(t.arcTrack);
        c.drawCircle(cx, cy, radius, trackPaint);

        // 24 小时精密刻度：4 向主刻度 + 20 细小时刻度
        for (int hour = 0; hour < 24; hour++) {
            boolean major = (hour % 6 == 0);
            double rad = Math.toRadians(-90.0 + hour * 15.0);
            float innerR = radius + dp(7.5f);
            float outerR = radius + dp(major ? 13.5f : 10.5f);
            tickPaint.setStrokeWidth(dp(major ? 1.4f : 0.9f));
            tickPaint.setColor(major ? t.sub : ((t.muted & 0x00FFFFFF) | 0x66000000));
            float x1 = (float) (cx + Math.cos(rad) * innerR);
            float y1 = (float) (cy + Math.sin(rad) * innerR);
            float x2 = (float) (cx + Math.cos(rad) * outerR);
            float y2 = (float) (cy + Math.sin(rad) * outerR);
            c.drawLine(x1, y1, x2, y2, tickPaint);
        }

        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textPaint.setTextSize(dp(10f));
        textPaint.setLetterSpacing(0.04f);
        textPaint.setColor(t.muted);
        String[] cardinals = {"00", "06", "12", "18"};
        for (int i = 0; i < 4; i++) {
            double rad = Math.toRadians(-90.0 + i * 90.0);
            float lx = (float) (cx + Math.cos(rad) * (radius + dp(23f)));
            float ly = (float) (cy + Math.sin(rad) * (radius + dp(23f)))
                    - (textPaint.descent() + textPaint.ascent()) / 2f;
            c.drawText(cardinals[i], lx, ly, textPaint);
        }
        textPaint.setLetterSpacing(0f);

        // 睡眠区间弧段：00:00 在 -90°，顺时针 1440 分钟 = 360°
        int durMin = wakeMin - bedMin;
        if (durMin <= 0) durMin += 1440;
        float startAngle = -90f + (bedMin / 1440f) * 360f;
        float sweepAngle = (durMin / 1440f) * 360f;

        int startColor;
        int endColor;
        if (lockedNow) {
            startColor = t.ok;
            endColor = t.light ? 0xFF28A47C : 0xFF7BE8C2;
        } else if (autoOn) {
            startColor = t.light ? 0xFF7C5530 : 0xFFC7A267;
            endColor = t.light ? 0xFFB8864D : 0xFFF0D7A6;
        } else {
            startColor = t.muted;
            endColor = t.muted;
        }

        if (autoOn || lockedNow) {
            glowPaint.setStrokeWidth(dp(17));
            glowPaint.setColor((endColor & 0x00FFFFFF) | (t.light ? 0x1E000000 : 0x26000000));
            c.drawArc(arcRect, startAngle, sweepAngle, false, glowPaint);
        }

        arcPaint.setStrokeWidth(dp(8.5f));
        if (autoOn || lockedNow) {
            float stopFrac = Math.max(0.05f, Math.min(1f, sweepAngle / 360f));
            SweepGradient sg = new SweepGradient(cx, cy,
                    new int[]{startColor, endColor, endColor},
                    new float[]{0f, stopFrac, 1f});
            gradMatrix.setRotate(startAngle, cx, cy);
            sg.setLocalMatrix(gradMatrix);
            arcPaint.setShader(sg);
        } else {
            arcPaint.setShader(null);
            arcPaint.setColor(t.muted);
        }
        c.drawArc(arcRect, startAngle, sweepAngle, false, arcPaint);
        arcPaint.setShader(null);

        // 入眠/起床端点头尾圆点
        drawDotOnRing(c, cx, cy, radius, startAngle, dp(4.5f), t.surface);
        drawDotOnRing(c, cx, cy, radius, startAngle, dp(2.4f), startColor);
        drawDotOnRing(c, cx, cy, radius, startAngle + sweepAngle, dp(4.5f), t.surface);
        drawDotOnRing(c, cx, cy, radius, startAngle + sweepAngle, dp(2.4f), endColor);

        // 当前时间指针点
        Calendar cal = Calendar.getInstance();
        int nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        float nowAngle = -90f + (nowMin / 1440f) * 360f;
        int nowColor = lockedNow ? t.ok : (autoOn ? t.accentTint : t.sub);
        drawDotOnRing(c, cx, cy, radius - dp(12.5f), nowAngle, dp(3.4f), t.surface);
        drawDotOnRing(c, cx, cy, radius - dp(12.5f), nowAngle, dp(2.1f), nowColor);

        // 中心主排版：时间窗 + 睡眠时长 + 状态胶囊
        String timeRange = String.format(Locale.US, "%02d:%02d – %02d:%02d",
                bedMin / 60, bedMin % 60, wakeMin / 60, wakeMin % 60);
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textPaint.setTextSize(dp(22.5f));
        textPaint.setLetterSpacing(-0.02f);
        textPaint.setColor(t.text);
        c.drawText(timeRange, cx, cy - dp(9), textPaint);
        textPaint.setLetterSpacing(0f);

        int durH = durMin / 60;
        int durM = durMin % 60;
        String durStr = durM == 0 ? ("计划睡眠 " + durH + " 小时")
                : ("计划睡眠 " + durH + " 小时 " + durM + " 分");
        textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        textPaint.setTextSize(dp(11.5f));
        textPaint.setColor(t.sub);
        c.drawText(durStr, cx, cy + dp(13), textPaint);

        if (!countdownLabel.isEmpty()) {
            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            textPaint.setTextSize(dp(10.5f));
            float tw = textPaint.measureText(countdownLabel);
            float padH = dp(10);
            float pillH = dp(22);
            float pillW = tw + padH * 2f;
            float pillTop = cy + dp(25);
            pillRect.set(cx - pillW / 2f, pillTop, cx + pillW / 2f, pillTop + pillH);

            int pillFill = lockedNow ? t.okSoft : (autoOn ? t.accentSoft : t.surfaceSubtle);
            int pillStroke = lockedNow ? ((t.ok & 0x00FFFFFF) | 0x44000000)
                    : (autoOn ? t.accentBorder : t.border);
            int pillTxt = lockedNow ? t.ok : (autoOn ? t.accentTint : t.sub);

            pillBgPaint.setColor(pillFill);
            c.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, pillBgPaint);
            pillStrokePaint.setStrokeWidth(Math.max(1f, dp(0.75f)));
            pillStrokePaint.setColor(pillStroke);
            c.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, pillStrokePaint);

            textPaint.setColor(pillTxt);
            float baseY = pillTop + pillH / 2f - (textPaint.descent() + textPaint.ascent()) / 2f;
            c.drawText(countdownLabel, cx, baseY, textPaint);
        }
    }

    private void drawDotOnRing(Canvas c, float cx, float cy, float r, float angleDeg, float dotR, int color) {
        double rad = Math.toRadians(angleDeg);
        float x = (float) (cx + Math.cos(rad) * r);
        float y = (float) (cy + Math.sin(rad) * r);
        dotPaint.setColor(color);
        c.drawCircle(x, y, dotR, dotPaint);
    }
}
