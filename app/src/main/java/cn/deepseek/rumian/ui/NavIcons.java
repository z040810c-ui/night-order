package cn.deepseek.rumian.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** 统一极简线性矢量图标库（无 Emoji，统一圆头细线风格）。 */
public final class NavIcons {

    public static final int MOON = 1;
    public static final int SHIELD = 2;
    public static final int SLIDERS = 3;
    public static final int CALENDAR = 4;
    public static final int SUN = 5;
    public static final int CLOCK = 6;
    public static final int BELL = 7;
    public static final int LOCK = 8;
    public static final int APP = 9;
    public static final int CHECK = 10;
    public static final int PHONE = 11;
    public static final int GEAR = 12;
    public static final int BACK = 13;
    public static final int PLUS = 14;
    public static final int THEME = 15;

    private NavIcons() {}

    public static void drawIcon(Canvas c, int id, float cx, float cy, float size, int color, boolean filled) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeWidth(Math.max(1.5f, size * 0.088f));

        float r = size * 0.42f;
        Path path = new Path();

        switch (id) {
            case MOON: {
                RectF outer = new RectF(cx - r, cy - r, cx + r, cy + r);
                path.addArc(outer, -45f, 245f);
                RectF inner = new RectF(cx - r * 0.28f, cy - r * 0.92f, cx + r * 0.98f, cy + r * 0.34f);
                path.arcTo(inner, 195f, -150f, false);
                path.close();
                if (filled) {
                    p.setStyle(Paint.Style.FILL);
                    p.setAlpha(48);
                    c.drawPath(path, p);
                    p.setStyle(Paint.Style.STROKE);
                    p.setAlpha(255);
                }
                c.drawPath(path, p);
                break;
            }
            case SHIELD: {
                path.moveTo(cx, cy - r);
                path.lineTo(cx + r * 0.85f, cy - r * 0.62f);
                path.lineTo(cx + r * 0.80f, cy + r * 0.08f);
                path.quadTo(cx + r * 0.65f, cy + r * 0.72f, cx, cy + r);
                path.quadTo(cx - r * 0.65f, cy + r * 0.72f, cx - r * 0.80f, cy + r * 0.08f);
                path.lineTo(cx - r * 0.85f, cy - r * 0.62f);
                path.close();
                if (filled) {
                    p.setStyle(Paint.Style.FILL);
                    p.setAlpha(42);
                    c.drawPath(path, p);
                    p.setStyle(Paint.Style.STROKE);
                    p.setAlpha(255);
                }
                c.drawPath(path, p);
                c.drawLine(cx - r * 0.32f, cy + r * 0.02f, cx - r * 0.06f, cy + r * 0.28f, p);
                c.drawLine(cx - r * 0.06f, cy + r * 0.28f, cx + r * 0.36f, cy - r * 0.18f, p);
                break;
            }
            case SLIDERS: {
                float y1 = cy - r * 0.56f;
                float y2 = cy;
                float y3 = cy + r * 0.56f;
                c.drawLine(cx - r, y1, cx + r, y1, p);
                c.drawLine(cx - r, y2, cx + r, y2, p);
                c.drawLine(cx - r, y3, cx + r, y3, p);
                float kr = r * 0.22f;
                Paint kp = new Paint(p);
                kp.setStyle(Paint.Style.FILL);
                c.drawCircle(cx - r * 0.35f, y1, kr, kp);
                c.drawCircle(cx + r * 0.38f, y2, kr, kp);
                c.drawCircle(cx - r * 0.12f, y3, kr, kp);
                break;
            }
            case CALENDAR: {
                RectF box = new RectF(cx - r * 0.9f, cy - r * 0.75f, cx + r * 0.9f, cy + r * 0.9f);
                if (filled) {
                    p.setStyle(Paint.Style.FILL);
                    p.setAlpha(38);
                    c.drawRoundRect(box, r * 0.28f, r * 0.28f, p);
                    p.setStyle(Paint.Style.STROKE);
                    p.setAlpha(255);
                }
                c.drawRoundRect(box, r * 0.28f, r * 0.28f, p);
                c.drawLine(cx - r * 0.45f, cy - r, cx - r * 0.45f, cy - r * 0.52f, p);
                c.drawLine(cx + r * 0.45f, cy - r, cx + r * 0.45f, cy - r * 0.52f, p);
                c.drawLine(cx - r * 0.9f, cy - r * 0.22f, cx + r * 0.9f, cy - r * 0.22f, p);
                Paint dp = new Paint(p);
                dp.setStyle(Paint.Style.FILL);
                c.drawCircle(cx, cy + r * 0.34f, r * 0.16f, dp);
                break;
            }
            case SUN: {
                float sr = r * 0.48f;
                c.drawCircle(cx, cy, sr, p);
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4.0;
                    float sx = (float) (cx + Math.cos(a) * r * 0.75f);
                    float sy = (float) (cy + Math.sin(a) * r * 0.75f);
                    float ex = (float) (cx + Math.cos(a) * r);
                    float ey = (float) (cy + Math.sin(a) * r);
                    c.drawLine(sx, sy, ex, ey, p);
                }
                break;
            }
            case CLOCK: {
                c.drawCircle(cx, cy, r * 0.92f, p);
                c.drawLine(cx, cy - r * 0.48f, cx, cy, p);
                c.drawLine(cx, cy, cx + r * 0.38f, cy + r * 0.24f, p);
                break;
            }
            case BELL: {
                path.moveTo(cx - r * 0.72f, cy + r * 0.48f);
                path.lineTo(cx - r * 0.56f, cy - r * 0.15f);
                path.quadTo(cx - r * 0.52f, cy - r * 0.84f, cx, cy - r * 0.84f);
                path.quadTo(cx + r * 0.52f, cy - r * 0.84f, cx + r * 0.56f, cy - r * 0.15f);
                path.lineTo(cx + r * 0.72f, cy + r * 0.48f);
                path.close();
                c.drawPath(path, p);
                c.drawLine(cx - r * 0.86f, cy + r * 0.48f, cx + r * 0.86f, cy + r * 0.48f, p);
                c.drawArc(new RectF(cx - r * 0.22f, cy + r * 0.48f, cx + r * 0.22f, cy + r * 0.88f), 0, 180, false, p);
                break;
            }
            case LOCK: {
                RectF body = new RectF(cx - r * 0.72f, cy - r * 0.14f, cx + r * 0.72f, cy + r * 0.86f);
                c.drawRoundRect(body, r * 0.22f, r * 0.22f, p);
                RectF arc = new RectF(cx - r * 0.42f, cy - r * 0.86f, cx + r * 0.42f, cy + r * 0.18f);
                c.drawArc(arc, 180f, 180f, false, p);
                break;
            }
            case APP: {
                float gap = r * 0.18f;
                float cell = r * 0.72f;
                float cr = r * 0.22f;
                c.drawRoundRect(new RectF(cx - gap - cell, cy - gap - cell, cx - gap, cy - gap), cr, cr, p);
                c.drawRoundRect(new RectF(cx + gap, cy - gap - cell, cx + gap + cell, cy - gap), cr, cr, p);
                c.drawRoundRect(new RectF(cx - gap - cell, cy + gap, cx - gap, cy + gap + cell), cr, cr, p);
                c.drawRoundRect(new RectF(cx + gap, cy + gap, cx + gap + cell, cy + gap + cell), cr, cr, p);
                break;
            }
            case CHECK: {
                c.drawLine(cx - r * 0.65f, cy + r * 0.05f, cx - r * 0.12f, cy + r * 0.56f, p);
                c.drawLine(cx - r * 0.12f, cy + r * 0.56f, cx + r * 0.68f, cy - r * 0.48f, p);
                break;
            }
            case PHONE: {
                path.moveTo(cx - r * 0.62f, cy - r * 0.74f);
                path.lineTo(cx - r * 0.22f, cy - r * 0.74f);
                path.lineTo(cx - r * 0.12f, cy - r * 0.30f);
                path.lineTo(cx - r * 0.36f, cy - r * 0.12f);
                path.quadTo(cx - r * 0.10f, cy + r * 0.26f, cx + r * 0.12f, cy + r * 0.36f);
                path.lineTo(cx + r * 0.30f, cy + r * 0.12f);
                path.lineTo(cx + r * 0.74f, cy + r * 0.22f);
                path.lineTo(cx + r * 0.74f, cy + r * 0.62f);
                path.quadTo(cx + r * 0.74f, cy + r * 0.85f, cx + r * 0.36f, cy + r * 0.82f);
                path.quadTo(cx - r * 0.78f, cy + r * 0.50f, cx - r * 0.82f, cy - r * 0.36f);
                path.quadTo(cx - r * 0.85f, cy - r * 0.74f, cx - r * 0.62f, cy - r * 0.74f);
                c.drawPath(path, p);
                break;
            }
            case GEAR: {
                c.drawCircle(cx, cy, r * 0.36f, p);
                c.drawCircle(cx, cy, r * 0.80f, p);
                break;
            }
            case BACK: {
                c.drawLine(cx + r * 0.25f, cy - r * 0.68f, cx - r * 0.35f, cy, p);
                c.drawLine(cx - r * 0.35f, cy, cx + r * 0.25f, cy + r * 0.68f, p);
                break;
            }
            case PLUS: {
                c.drawLine(cx - r * 0.66f, cy, cx + r * 0.66f, cy, p);
                c.drawLine(cx, cy - r * 0.66f, cx, cy + r * 0.66f, p);
                break;
            }
            case THEME: {
                c.drawCircle(cx, cy, r * 0.84f, p);
                RectF half = new RectF(cx - r * 0.56f, cy - r * 0.56f, cx + r * 0.56f, cy + r * 0.56f);
                Paint fp = new Paint(p);
                fp.setStyle(Paint.Style.FILL);
                c.drawArc(half, -90f, 180f, true, fp);
                break;
            }
        }
    }

    public static IconView view(Context c, int iconId, int sizeDp, int color) {
        return new IconView(c, iconId, sizeDp, color);
    }

    public static final class IconView extends View {
        private int iconId;
        private int color;
        private final int sizeDp;
        private boolean filled;

        public IconView(Context c, int iconId, int sizeDp, int color) {
            super(c);
            this.iconId = iconId;
            this.sizeDp = sizeDp;
            this.color = color;
        }

        public void setIcon(int iconId, int color) {
            this.iconId = iconId;
            this.color = color;
            invalidate();
        }

        public void setColor(int color) {
            this.color = color;
            invalidate();
        }

        public void setFilled(boolean filled) {
            this.filled = filled;
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int px = Math.round(sizeDp * getResources().getDisplayMetrics().density);
            setMeasuredDimension(px, px);
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            drawIcon(c, iconId, w / 2f, h / 2f, Math.min(w, h) * 0.84f, color, filled);
        }
    }
}
