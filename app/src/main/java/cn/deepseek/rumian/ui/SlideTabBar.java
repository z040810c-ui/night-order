package cn.deepseek.rumian.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

/**
 * 双主题图标+文字悬浮胶囊导航栏：
 * - 带统一极简矢量图标与 11sp 清晰短文案；
 * - 切换时选中胶囊保持柔和弹簧滑动动效，并在深浅双主题下自动适配对比度与阴影。
 */
public class SlideTabBar extends View {

    public interface Listener { void onTab(int index); }

    private static final int[] DEFAULT_ICONS = {
            NavIcons.MOON, NavIcons.SHIELD, NavIcons.SLIDERS, NavIcons.CALENDAR
    };

    private final String[] labels;
    private final int[] icons;
    private final Paint bgP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokeP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillEdgeP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final RectF pillRect = new RectF();

    private int selected = 0;
    private float pillL = 0, pillR = 0;
    private ValueAnimator anim;
    private Listener listener;

    private float tabW;
    private boolean dragging = false;
    private float dragCenter = 0;

    public SlideTabBar(Context c, String[] labels) {
        this(c, labels, DEFAULT_ICONS);
    }

    public SlideTabBar(Context c, String[] labels, int[] icons) {
        super(c);
        this.labels = labels;
        this.icons = icons != null ? icons : DEFAULT_ICONS;
        setClickable(true);
        textP.setTextAlign(Paint.Align.CENTER);
        textP.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        strokeP.setStyle(Paint.Style.STROKE);
        strokeP.setStrokeWidth(Math.max(1f, dp(0.9f)));
        pillEdgeP.setStyle(Paint.Style.STROKE);
        pillEdgeP.setStrokeWidth(Math.max(1f, dp(0.85f)));

        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                float r = view.getHeight() / 2f;
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
            }
        });
        if (ThemeTokens.isLight(c)) {
            setElevation(dp(10));
            if (Build.VERSION.SDK_INT >= 28) {
                setOutlineAmbientShadowColor(0x161A1815);
                setOutlineSpotShadowColor(0x1E1A1815);
            }
        } else {
            setElevation(dp(12));
        }
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    public void setListener(Listener l) { this.listener = l; }

    private float pillInset() { return dp(5f); }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (w <= 0 || h <= 0) return;
        tabW = w / (float) labels.length;
        if (pillR == 0) setSelected(selected, false);
    }

    public void setSelected(int idx, boolean animate) {
        selected = idx;
        if (tabW <= 0) return;
        float targetL = idx * tabW + pillInset();
        float targetR = (idx + 1) * tabW - pillInset();
        if (!animate) {
            pillL = targetL;
            pillR = targetR;
            invalidate();
            return;
        }
        final float fromL = pillL;
        final float fromR = pillR;
        if (anim != null) anim.cancel();
        final boolean movingRight = targetL > fromL;
        final DecelerateInterpolator leadInterp = new DecelerateInterpolator(2.2f);
        final OvershootInterpolator trailInterp = new OvershootInterpolator(1.25f);

        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(380);
        anim.addUpdateListener(a -> {
            float raw = (float) a.getAnimatedValue();
            float fast = leadInterp.getInterpolation(raw);
            float spring = trailInterp.getInterpolation(raw);
            if (movingRight) {
                pillR = fromR + (targetR - fromR) * fast;
                pillL = fromL + (targetL - fromL) * spring;
            } else {
                pillL = fromL + (targetL - fromL) * fast;
                pillR = fromR + (targetR - fromR) * spring;
            }
            float minL = pillInset() * 0.6f;
            float maxR = getWidth() - pillInset() * 0.6f;
            if (pillL < minL) pillL = minL;
            if (pillR > maxR) pillR = maxR;
            invalidate();
        });
        anim.start();
    }

    public int getSelected() { return selected; }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        ThemeTokens t = ThemeTokens.of(getContext());
        float r = h / 2f - dp(0.5f);

        rect.set(0, 0, w, h);
        bgP.setColor(t.tabBarBg);
        c.drawRoundRect(rect, r, r, bgP);

        float strokeHalf = strokeP.getStrokeWidth() / 2f;
        rect.inset(strokeHalf, strokeHalf);
        strokeP.setColor(t.border);
        c.drawRoundRect(rect, r, r, strokeP);

        float inset = pillInset();
        pillRect.set(pillL, inset, pillR, h - inset);
        float pr = Math.max(1f, (h - 2f * inset) / 2f);
        pillP.setColor(t.tabPillBg);
        c.drawRoundRect(pillRect, pr, pr, pillP);

        pillRect.inset(pillEdgeP.getStrokeWidth() / 2f, pillEdgeP.getStrokeWidth() / 2f);
        pillEdgeP.setColor(t.tabPillBorder);
        c.drawRoundRect(pillRect, pr, pr, pillEdgeP);

        float iconSize = dp(19);
        float iconCy = h * 0.37f;
        float textBaseline = h * 0.78f;
        textP.setTextSize(dp(11));

        for (int i = 0; i < labels.length; i++) {
            boolean sel = i == selected;
            int iconColor = sel ? (t.light ? t.onAccent : t.accent) : t.sub;
            int labelColor = sel ? (t.light ? t.onAccent : t.accent) : t.sub;
            float cx = tabW * i + tabW / 2f;

            int iconId = i < icons.length ? icons[i] : NavIcons.MOON;
            NavIcons.drawIcon(c, iconId, cx, iconCy, iconSize, iconColor, sel);

            textP.setColor(labelColor);
            textP.setTypeface(Typeface.create(sel ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
            c.drawText(labels[i], cx, textBaseline, textP);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                dragCenter = e.getX();
                animate().scaleX(0.988f).scaleY(0.988f).setDuration(70).start();
                dragTo(dragCenter);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragging) {
                    dragCenter = e.getX();
                    dragTo(dragCenter);
                }
                return true;
            case MotionEvent.ACTION_UP:
                animate().scaleX(1f).scaleY(1f)
                        .setInterpolator(new OvershootInterpolator(1.8f))
                        .setDuration(240).start();
                dragging = false;
                int idx = (int) (e.getX() / Math.max(1f, tabW));
                if (idx < 0) idx = 0;
                if (idx >= labels.length) idx = labels.length - 1;
                setSelected(idx, true);
                if (listener != null) listener.onTab(idx);
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                animate().scaleX(1f).scaleY(1f).setDuration(200).start();
                setSelected(selected, true);
                return true;
        }
        return super.onTouchEvent(e);
    }

    private void dragTo(float cx) {
        if (tabW <= 0) return;
        float half = (tabW - 2f * pillInset()) / 2f;
        pillL = Math.max(pillInset(), Math.min(getWidth() - pillInset() - 2f * half, cx - half));
        pillR = pillL + 2f * half;
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (anim != null) anim.cancel();
        super.onDetachedFromWindow();
    }
}
