package cn.deepseek.rumian.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import cn.deepseek.rumian.logic.SleepStats;

/**
 * 近 28 天早睡打卡点阵月历（4 周 × 7 列）：
 * 支持点选任意日期查看当晚睡眠详情，深浅双主题下呈现清晰选中环与状态点阵。
 */
public class SleepCalendarView extends View {

    public interface OnDateSelectedListener {
        void onDateSelected(String date);
    }

    private static final String[] WEEK_LABELS = {"一", "二", "三", "四", "五", "六", "日"};

    private final Paint cellPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rr = new RectF();

    private final Map<String, String> statusByDate = new HashMap<>();
    private Set<String> pausedDates = java.util.Collections.emptySet();
    private LocalDate gridStart;
    private LocalDate gridEnd;
    private LocalDate today;
    private String selectedDate;
    private OnDateSelectedListener listener;
    private String downDate;

    public SleepCalendarView(Context c) {
        super(c);
        today = LocalDate.now();
        LocalDate thisMonday = today.with(DayOfWeek.MONDAY);
        gridStart = thisMonday.minusWeeks(3);
        gridEnd = gridStart.plusDays(27);
        selectedDate = today.toString();

        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(Math.max(1.5f, dp(1.75f)));

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textPaint.setFontFeatureSettings("tnum");
        setClickable(true);
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    public void setOnDateSelectedListener(OnDateSelectedListener l) {
        this.listener = l;
    }

    public void setSelectedDate(String date) {
        this.selectedDate = date;
        invalidate();
    }

    public String getSelectedDate() {
        return selectedDate;
    }

    public void setData(List<SleepStats.Record> records, Set<String> paused) {
        statusByDate.clear();
        if (records != null) {
            for (SleepStats.Record r : records) {
                if (r != null && r.sleepDate != null) {
                    statusByDate.put(r.sleepDate, r.status);
                }
            }
        }
        pausedDates = paused == null ? java.util.Collections.emptySet() : paused;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = Math.round(dp(236));
        setMeasuredDimension(w, h);
    }

    private String dateAt(float x, float y) {
        int w = getWidth();
        if (w <= 0) return null;
        float topOffset = dp(26);
        float headerH = dp(24);
        float rowH = dp(39);
        float gridTop = topOffset + headerH;
        float gridBot = gridTop + 4f * rowH;
        if (y < gridTop || y >= gridBot || x < 0 || x >= w) return null;

        int row = (int) ((y - gridTop) / rowH);
        int col = (int) (x / (w / 7f));
        if (row < 0 || row >= 4 || col < 0 || col >= 7) return null;
        return gridStart.plusDays(row * 7L + col).toString();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downDate = dateAt(e.getX(), e.getY());
                return downDate != null || super.onTouchEvent(e);
            case MotionEvent.ACTION_UP:
                String upDate = dateAt(e.getX(), e.getY());
                if (downDate != null && downDate.equals(upDate)) {
                    selectedDate = upDate;
                    invalidate();
                    performClick();
                    if (listener != null) listener.onDateSelected(upDate);
                    downDate = null;
                    return true;
                }
                downDate = null;
                break;
            case MotionEvent.ACTION_CANCEL:
                downDate = null;
                break;
        }
        return super.onTouchEvent(e);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        if (w <= 0) return;

        ThemeTokens t = ThemeTokens.of(getContext());

        // 顶部月份跨度与点选提示
        String span = gridStart.getMonthValue() + "月" + gridStart.getDayOfMonth() + "日 – "
                + gridEnd.getMonthValue() + "月" + gridEnd.getDayOfMonth() + "日";
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(dp(11.5f));
        textPaint.setColor(t.sub);
        c.drawText(span, dp(4), dp(14), textPaint);

        textPaint.setTextAlign(Paint.Align.RIGHT);
        textPaint.setColor(t.accentTint);
        c.drawText("今日 · " + today.getMonthValue() + "/" + today.getDayOfMonth(), w - dp(4), dp(14), textPaint);
        textPaint.setTextAlign(Paint.Align.CENTER);

        float topOffset = dp(26);
        float colW = w / 7f;
        float headerH = dp(24);
        textPaint.setTextSize(dp(11));
        textPaint.setColor(t.muted);
        for (int col = 0; col < 7; col++) {
            c.drawText(WEEK_LABELS[col], col * colW + colW / 2f, topOffset + dp(16), textPaint);
        }

        float rowH = dp(39);
        float cellSize = Math.min(colW - dp(8), dp(31));
        float cr = dp(10);

        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 7; col++) {
                LocalDate d = gridStart.plusDays(row * 7L + col);
                String ds = d.toString();
                float cx = col * colW + colW / 2f;
                float cy = topOffset + headerH + row * rowH + rowH / 2f;
                rr.set(cx - cellSize / 2f, cy - cellSize / 2f,
                        cx + cellSize / 2f, cy + cellSize / 2f);

                boolean future = d.isAfter(today);
                boolean selected = ds.equals(selectedDate);
                boolean isToday = d.equals(today);
                String st = statusByDate.get(ds);
                int fill;
                int dayTextColor;
                if (future) {
                    fill = t.light ? 0x061A1815 : 0x06FFFFFF;
                    dayTextColor = t.muted;
                } else if ("COMPLETED".equals(st)) {
                    fill = t.okSoft;
                    dayTextColor = t.ok;
                } else if ("CANCELLED".equals(st) || "INTERRUPTED_RECOVERY".equals(st)) {
                    fill = t.warnSoft;
                    dayTextColor = t.warn;
                } else if ("MISSED".equals(st) || "ANOMALY".equals(st)) {
                    fill = t.amberSoft;
                    dayTextColor = t.amber;
                } else if (pausedDates.contains(ds)) {
                    fill = t.accentSoft;
                    dayTextColor = t.accentTint;
                } else {
                    fill = t.surfaceSubtle;
                    dayTextColor = t.sub;
                }

                cellPaint.setColor(fill);
                c.drawRoundRect(rr, cr, cr, cellPaint);

                if (selected) {
                    ringPaint.setColor(t.accent);
                    ringPaint.setStrokeWidth(Math.max(1.5f, dp(1.75f)));
                    c.drawRoundRect(rr, cr, cr, ringPaint);
                } else if (isToday) {
                    ringPaint.setColor(t.borderStrong);
                    ringPaint.setStrokeWidth(Math.max(1f, dp(1.0f)));
                    c.drawRoundRect(rr, cr, cr, ringPaint);
                }

                textPaint.setTextSize(dp(12f));
                textPaint.setColor(dayTextColor);
                float base = cy - (textPaint.descent() + textPaint.ascent()) / 2f - (isToday ? dp(1.5f) : 0f);
                c.drawText(String.valueOf(d.getDayOfMonth()), cx, base, textPaint);

                if (isToday) {
                    dotPaint.setColor(t.accentTint);
                    c.drawCircle(cx, rr.bottom - dp(3.5f), dp(1.5f), dotPaint);
                }
            }
        }

        float legY = topOffset + headerH + 4f * rowH + dp(18);
        float step = (w - dp(12)) / 5f;
        drawLegend(c, t, dp(6), legY, t.ok, "达标");
        drawLegend(c, t, dp(6) + step, legY, t.warn, "取消");
        drawLegend(c, t, dp(6) + step * 2f, legY, t.amber, "异常/漏锁");
        drawLegend(c, t, dp(6) + step * 3.15f, legY, t.accentTint, "暂停");
        drawLegend(c, t, dp(6) + step * 4.05f, legY, t.muted, "无记录");
    }

    private void drawLegend(Canvas c, ThemeTokens t, float x, float y, int dotColor, String label) {
        float r = dp(3.5f);
        cellPaint.setColor(dotColor);
        c.drawCircle(x + r, y - r, r, cellPaint);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(dp(10.5f));
        textPaint.setColor(t.sub);
        c.drawText(label, x + dp(10), y, textPaint);
        textPaint.setTextAlign(Paint.Align.CENTER);
    }
}
