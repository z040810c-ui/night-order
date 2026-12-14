package cn.deepseek.rumian.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.util.Locale;

/** 底部抽屉式时间选择器：统一深浅双主题外观，并在提交前主动 clearFocus 保证键盘输入即时落盘。 */
public final class TimeWheelSheet {

    public interface OnTimePicked {
        void onPicked(int hour, int minute);
    }

    private TimeWheelSheet() {}

    public static void show(Context c, String title, int initHour, int initMin, OnTimePicked cb) {
        ThemeTokens t = ThemeTokens.of(c);

        LinearLayout sheet = new LinearLayout(c);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(UiKit.dpi(c, 22), UiKit.dpi(c, 12), UiKit.dpi(c, 22), UiKit.dpi(c, 24));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(t.surface);
        float topR = UiKit.dp(c, 26);
        bg.setCornerRadii(new float[]{topR, topR, topR, topR, 0f, 0f, 0f, 0f});
        bg.setStroke(Math.max(1, UiKit.dpi(c, 0.8f)), t.border);
        sheet.setBackground(bg);

        // 顶部把手条
        View handle = new View(c);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setColor(t.muted);
        handleBg.setAlpha(95);
        handleBg.setCornerRadius(UiKit.dp(c, 3));
        handle.setBackground(handleBg);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(UiKit.dpi(c, 38), UiKit.dpi(c, 4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = UiKit.dpi(c, 14);
        sheet.addView(handle, hlp);

        TextView titleView = UiKit.sectionTitle(c, title);
        titleView.setTextSize(17);
        titleView.setGravity(Gravity.CENTER);
        titleView.setPadding(0, 0, 0, UiKit.dpi(c, 12));
        sheet.addView(titleView);

        LinearLayout pickers = new LinearLayout(c);
        pickers.setOrientation(LinearLayout.HORIZONTAL);
        pickers.setGravity(Gravity.CENTER);
        pickers.setPadding(0, UiKit.dpi(c, 4), 0, UiKit.dpi(c, 16));

        NumberPicker hp = new NumberPicker(c);
        hp.setMinValue(0);
        hp.setMaxValue(23);
        hp.setValue(Math.max(0, Math.min(23, initHour)));
        hp.setFormatter(i -> String.format(Locale.US, "%02d", i));
        styleNumberPicker(hp, t);

        TextView colon = UiKit.text(c, ":", 24, t.sub);
        colon.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        colon.setPadding(UiKit.dpi(c, 16), 0, UiKit.dpi(c, 16), 0);

        NumberPicker mp = new NumberPicker(c);
        mp.setMinValue(0);
        mp.setMaxValue(59);
        mp.setValue(Math.max(0, Math.min(59, initMin)));
        mp.setFormatter(i -> String.format(Locale.US, "%02d", i));
        styleNumberPicker(mp, t);

        pickers.addView(hp, new LinearLayout.LayoutParams(UiKit.dpi(c, 112), -2));
        pickers.addView(colon);
        pickers.addView(mp, new LinearLayout.LayoutParams(UiKit.dpi(c, 112), -2));
        sheet.addView(pickers);

        LinearLayout btnRow = new LinearLayout(c);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        Button cancelBtn = UiKit.ghost(c, "取消", null);
        Button okBtn = UiKit.primary(c, "确定", null);

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, UiKit.dpi(c, 48), 1f);
        clp.rightMargin = UiKit.dpi(c, 10);
        btnRow.addView(cancelBtn, clp);
        btnRow.addView(okBtn, new LinearLayout.LayoutParams(0, UiKit.dpi(c, 48), 1.4f));
        sheet.addView(btnRow);

        AlertDialog dlg = new AlertDialog.Builder(c)
                .setView(sheet)
                .create();

        cancelBtn.setOnClickListener(v -> dlg.dismiss());
        okBtn.setOnClickListener(v -> {
            hp.clearFocus();
            mp.clearFocus();
            if (cb != null) cb.onPicked(hp.getValue(), mp.getValue());
            dlg.dismiss();
        });

        dlg.show();
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setDimAmount(t.light ? 0.36f : 0.62f);
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    private static void styleNumberPicker(NumberPicker np, ThemeTokens t) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                np.setTextColor(t.text);
                np.setTextSize(22f * np.getResources().getDisplayMetrics().scaledDensity);
                np.setSelectionDividerHeight(0);
            }
        } catch (Throwable ignored) {}
        for (int i = 0; i < np.getChildCount(); i++) {
            View child = np.getChildAt(i);
            if (child instanceof EditText) {
                EditText et = (EditText) child;
                et.setTextColor(t.text);
                et.setTextSize(22f);
                et.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            }
        }
        try {
            Field f = NumberPicker.class.getDeclaredField("mSelectorWheelPaint");
            f.setAccessible(true);
            Object paintObj = f.get(np);
            if (paintObj instanceof Paint) {
                ((Paint) paintObj).setColor(t.text);
            }
        } catch (Throwable ignored) {}
    }
}
