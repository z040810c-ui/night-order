package cn.deepseek.rumian.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;

/**
 * 现代圆润双态拨动开关（48×28dp 轨道 + 48×48dp 触控热区）：
 * 替代样式过时的原生 Switch，与当前 ThemeTokens 无缝联动，并完整暴露无障碍 checked 状态。
 */
public class NightSwitch extends View {

    public interface OnCheckedChangeListener {
        void onCheckedChanged(NightSwitch view, boolean isChecked);
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();

    private boolean checked;
    private float progress;
    private ValueAnimator anim;
    private OnCheckedChangeListener listener;

    public NightSwitch(Context c) {
        this(c, false, null);
    }

    public NightSwitch(Context c, boolean initialChecked, OnCheckedChangeListener l) {
        super(c);
        this.checked = initialChecked;
        this.progress = initialChecked ? 1f : 0f;
        this.listener = l;
        setClickable(true);
        setFocusable(true);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(Math.max(1f, dp(1f)));
        setOnClickListener(v -> toggle());
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    public boolean isChecked() {
        return checked;
    }

    public void setOnCheckedChangeListener(OnCheckedChangeListener l) {
        this.listener = l;
    }

    public void setChecked(boolean v) {
        setCheckedInternal(v, true, true);
    }

    public void setCheckedSilent(boolean v) {
        setCheckedInternal(v, false, false);
    }

    public void toggle() {
        setCheckedInternal(!checked, true, true);
    }

    private void setCheckedInternal(boolean v, boolean notify, boolean animate) {
        if (this.checked == v) {
            if (!animate) {
                progress = v ? 1f : 0f;
                invalidate();
            }
            return;
        }
        this.checked = v;
        float target = v ? 1f : 0f;
        if (anim != null) anim.cancel();
        if (animate) {
            anim = ValueAnimator.ofFloat(progress, target);
            anim.setDuration(190);
            anim.setInterpolator(new DecelerateInterpolator(1.8f));
            anim.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
        } else {
            progress = target;
            invalidate();
        }
        if (notify && listener != null) {
            listener.onCheckedChanged(this, checked);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(Math.round(dp(50)), Math.round(dp(36)));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        ThemeTokens t = ThemeTokens.of(getContext());
        float tw = dp(48);
        float th = dp(28);
        float left = (w - tw) / 2f;
        float top = (h - th) / 2f;
        trackRect.set(left, top, left + tw, top + th);
        float r = th / 2f;

        int offTrack = t.light ? 0xFFD9D4CA : 0xFF252832;
        int onTrack = t.accent;
        trackPaint.setColor(lerpColor(offTrack, onTrack, progress));
        c.drawRoundRect(trackRect, r, r, trackPaint);

        if (!t.light) {
            borderPaint.setColor(lerpColor(0x28FFFFFF, 0x00FFFFFF, progress));
            c.drawRoundRect(trackRect, r, r, borderPaint);
        }

        float pad = dp(3.5f);
        float thumbR = (th - 2f * pad) / 2f;
        float cx = left + pad + thumbR + progress * (tw - 2f * (pad + thumbR));
        float cy = top + th / 2f;

        int offThumb = t.light ? 0xFFFFFFFF : 0xFF9C978E;
        int onThumb = t.onAccent;
        thumbPaint.setColor(lerpColor(offThumb, onThumb, progress));
        c.drawCircle(cx, cy, thumbR, thumbPaint);
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(android.widget.Switch.class.getName());
        info.setCheckable(true);
        info.setChecked(checked);
    }

    private static int lerpColor(int a, int b, float t) {
        int aa = (a >>> 24) & 0xff, ar = (a >>> 16) & 0xff, ag = (a >>> 8) & 0xff, ab = a & 0xff;
        int ba = (b >>> 24) & 0xff, br = (b >>> 16) & 0xff, bg = (b >>> 8) & 0xff, bb = b & 0xff;
        return ((aa + Math.round((ba - aa) * t)) << 24)
                | ((ar + Math.round((br - ar) * t)) << 16)
                | ((ag + Math.round((bg - ag) * t)) << 8)
                | (ab + Math.round((bb - ab) * t));
    }

    @Override
    protected void onDetachedFromWindow() {
        if (anim != null) anim.cancel();
        super.onDetachedFromWindow();
    }
}
