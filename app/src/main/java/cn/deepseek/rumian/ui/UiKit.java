package cn.deepseek.rumian.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/** 统一双主题视觉语言与控件工厂。 */
public final class UiKit {

    public static final int BG = 0xFF080B10;
    public static final int TEXT = 0xFFF3F5F8;
    public static final int SUB = 0xFF8E99AB;
    public static final int MUTED = 0xFF5B6578;
    public static final int C1 = 0xFFE8C99B;
    public static final int C2 = 0xFF5E54F3;
    public static final int OK = 0xFF4CD6A8;
    public static final int C3 = 0xFFF0A96B;
    public static final int WARN = 0xFFF27D7D;

    private UiKit() {}

    public static float dp(Context c, float v) {
        return v * c.getResources().getDisplayMetrics().density;
    }

    public static int dpi(Context c, float v) {
        return Math.round(dp(c, v));
    }

    public static TextView text(Context c, String s, float size, int color) {
        TextView tv = new TextView(c);
        tv.setText(s);
        tv.setTextSize(size);
        tv.setTextColor(color);
        tv.setLineSpacing(dpi(c, 2.5f), 1f);
        return tv;
    }

    public static TextView label(Context c, String s) {
        ThemeTokens t = ThemeTokens.of(c);
        TextView tv = text(c, s, 12, t.sub);
        tv.setLetterSpacing(0.06f);
        return tv;
    }

    public static TextView sectionTitle(Context c, String s) {
        ThemeTokens t = ThemeTokens.of(c);
        TextView tv = text(c, s, 15.5f, t.text);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setLetterSpacing(-0.01f);
        return tv;
    }

    public static void tabular(TextView tv) {
        if (tv != null) {
            tv.setFontFeatureSettings("tnum");
        }
    }

    /** 开启 Edge-to-Edge 透明系统栏，并根据双主题自动切换深色/浅色系统栏图标。 */
    public static void enableEdgeToEdge(Activity act) {
        if (act == null) return;
        try {
            ThemeTokens t = ThemeTokens.of(act);
            Window w = act.getWindow();
            w.setBackgroundDrawable(new ColorDrawable(t.bg));
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= 29) {
                w.setNavigationBarContrastEnforced(false);
                w.setStatusBarContrastEnforced(false);
            }
            if (Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false);
            }
            applySystemBarAppearance(act);
            w.getDecorView().post(() -> applySystemBarAppearance(act));
        } catch (Throwable ignored) {}
    }

    public static void applySystemBarAppearance(Activity act) {
        if (act == null) return;
        try {
            boolean light = ThemeTokens.isLight(act);
            Window w = act.getWindow();
            if (Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController ctrl = w.getInsetsController();
                if (ctrl != null) {
                    int flags = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    ctrl.setSystemBarsAppearance(light ? flags : 0, flags);
                }
            } else {
                int vis = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
                if (light) {
                    if (Build.VERSION.SDK_INT >= 23) vis |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (Build.VERSION.SDK_INT >= 26) vis |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                w.getDecorView().setSystemUiVisibility(vis);
            }
        } catch (Throwable ignored) {}
    }

    /** 统一为顶部与底部容器注入安全区高度，避免状态栏压标题或导航栏贴手势条。 */
    public static void applySafeInsets(View root, final View topView, final int extraTopDp,
                                       final View bottomView, final int extraBottomDp) {
        if (root == null) return;
        final int tExtra = dpi(root.getContext(), extraTopDp);
        final int bExtra = dpi(root.getContext(), extraBottomDp);
        final int tLeft = topView != null ? topView.getPaddingLeft() : 0;
        final int tRight = topView != null ? topView.getPaddingRight() : 0;
        final int tBot = topView != null ? topView.getPaddingBottom() : 0;
        final int bLeft = bottomView != null ? bottomView.getPaddingLeft() : 0;
        final int bTop = bottomView != null ? bottomView.getPaddingTop() : 0;
        final int bRight = bottomView != null ? bottomView.getPaddingRight() : 0;

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int topInset = 0;
            int botInset = 0;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets sys = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets nav = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.navigationBars());
                topInset = sys.top;
                botInset = nav.bottom;
            } else {
                topInset = insets.getSystemWindowInsetTop();
                botInset = insets.getSystemWindowInsetBottom();
            }
            if (topView != null) {
                topView.setPadding(tLeft, topInset + tExtra, tRight, tBot);
            }
            if (bottomView != null) {
                bottomView.setPadding(bLeft, bTop, bRight, botInset + bExtra);
            }
            return insets;
        });
        root.requestApplyInsets();
    }

    public static Button primary(Context c, String s, View.OnClickListener l) {
        return primary(c, s, ThemeTokens.of(c), l);
    }

    public static Button primary(Context c, String s, ThemeTokens t, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(t.onAccent);
        b.setTextSize(15);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setLetterSpacing(0.03f);
        b.setGravity(Gravity.CENTER);

        GradientDrawable content = new GradientDrawable();
        content.setColor(t.accent);
        content.setCornerRadius(dp(c, 16));

        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(c, 16));
        Drawable ripple = new RippleDrawable(ColorStateList.valueOf(t.light ? 0x33FFFFFF : 0x38000000), content, mask);
        b.setBackground(ripple);
        b.setStateListAnimator(null);
        b.setPadding(dpi(c, 20), dpi(c, 12), dpi(c, 20), dpi(c, 12));
        b.setOnTouchListener(pressScale());
        b.setOnClickListener(l);
        return b;
    }

    public static Button ghost(Context c, String s, View.OnClickListener l) {
        return ghost(c, s, ThemeTokens.of(c), l);
    }

    public static Button ghost(Context c, String s, ThemeTokens t, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(t.text);
        b.setTextSize(14);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setLetterSpacing(0.02f);
        b.setGravity(Gravity.CENTER);

        GradientDrawable content = new GradientDrawable();
        content.setColor(t.surfaceElevated);
        content.setCornerRadius(dp(c, 16));
        content.setStroke(Math.max(1, dpi(c, 0.85f)), t.border);

        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(c, 16));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(t.ripple), content, mask));
        b.setStateListAnimator(null);
        b.setPadding(dpi(c, 16), dpi(c, 10), dpi(c, 16), dpi(c, 10));
        b.setOnTouchListener(pressScale());
        b.setOnClickListener(l);
        return b;
    }

    private static View.OnTouchListener pressScale() {
        return (v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.animate().scaleX(0.965f).scaleY(0.965f)
                            .setDuration(75)
                            .setInterpolator(new DecelerateInterpolator())
                            .start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.animate().scaleX(1f).scaleY(1f)
                            .setDuration(240)
                            .setInterpolator(new OvershootInterpolator(1.8f))
                            .start();
                    break;
            }
            return false;
        };
    }

    public static LinearLayout rowItem(Context c, String title, String subtitle, View.OnClickListener l) {
        return rowItemWithIcon(c, 0, title, subtitle, l);
    }

    public static LinearLayout rowItemWithIcon(Context c, int iconId, String title, String subtitle,
                                               View.OnClickListener l) {
        ThemeTokens t = ThemeTokens.of(c);
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dpi(c, 48));
        row.setPadding(dpi(c, 4), dpi(c, 12), dpi(c, 4), dpi(c, 12));

        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(c, 14));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(t.ripple), null, mask));

        if (iconId > 0) {
            NavIcons.IconView iv = NavIcons.view(c, iconId, 19, t.sub);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-2, -2);
            ilp.rightMargin = dpi(c, 12);
            row.addView(iv, ilp);
        }

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t1 = text(c, title, 15, t.text);
        col.addView(t1);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView t2 = text(c, subtitle, 12, t.sub);
            t2.setPadding(0, dpi(c, 2), 0, 0);
            col.addView(t2);
        }
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView arrow = text(c, "›", 20, t.muted);
        arrow.setPadding(dpi(c, 10), 0, dpi(c, 2), 0);
        row.addView(arrow);
        row.setOnClickListener(l);
        return row;
    }

    public static LinearLayout rowItemValue(Context c, String title, String value, View.OnClickListener l) {
        return rowItemValueWithIcon(c, 0, title, value, l);
    }

    public static LinearLayout rowItemValueWithIcon(Context c, int iconId, String title, String value,
                                                    View.OnClickListener l) {
        ThemeTokens t = ThemeTokens.of(c);
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dpi(c, 48));
        row.setPadding(dpi(c, 4), dpi(c, 12), dpi(c, 4), dpi(c, 12));

        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(c, 14));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(t.ripple), null, mask));

        if (iconId > 0) {
            NavIcons.IconView iv = NavIcons.view(c, iconId, 19, t.sub);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-2, -2);
            ilp.rightMargin = dpi(c, 12);
            row.addView(iv, ilp);
        }

        TextView t1 = text(c, title, 15, t.text);
        row.addView(t1, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView val = text(c, value, 15, t.accentTint);
        val.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tabular(val);
        val.setPadding(dpi(c, 8), 0, dpi(c, 6), 0);
        row.addView(val);

        TextView arrow = text(c, "›", 20, t.muted);
        arrow.setPadding(dpi(c, 2), 0, dpi(c, 2), 0);
        row.addView(arrow);
        row.setOnClickListener(l);
        return row;
    }

    public static View hairline(Context c) {
        ThemeTokens t = ThemeTokens.of(c);
        View v = new View(c);
        int h = Math.max(1, dpi(c, 0.75f));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, h);
        p.leftMargin = dpi(c, 4);
        p.rightMargin = dpi(c, 4);
        p.topMargin = dpi(c, 2);
        p.bottomMargin = dpi(c, 2);
        v.setLayoutParams(p);
        v.setBackgroundColor(t.divider);
        return v;
    }

    public static View divider(Context c) {
        return hairline(c);
    }

    public static Switch styledSwitch(Context c, boolean checked, CompoundButton.OnCheckedChangeListener l) {
        ThemeTokens t = ThemeTokens.of(c);
        Switch sw = new Switch(c);
        sw.setChecked(checked);
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        int onTrack = t.accent;
        int offTrack = t.light ? 0xFFD9D4CA : 0xFF252832;
        int onThumb = t.onAccent;
        int offThumb = t.light ? 0xFFFFFFFF : 0xFF9C978E;
        sw.setThumbTintList(new ColorStateList(states, new int[]{onThumb, offThumb}));
        sw.setTrackTintList(new ColorStateList(states, new int[]{onTrack, offTrack}));
        sw.setShowText(false);
        sw.setOnCheckedChangeListener(l);
        return sw;
    }

    public static LinearLayout glassDialogBox(Context c) {
        ThemeTokens t = ThemeTokens.of(c);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dpi(c, 22), dpi(c, 22), dpi(c, 22), dpi(c, 18));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(t.surface);
        bg.setCornerRadius(dp(c, 24));
        bg.setStroke(Math.max(1, dpi(c, 0.9f)), t.border);
        box.setBackground(bg);
        return box;
    }

    public static void makeGlassDialogWindow(AlertDialog dialog) {
        if (dialog == null || dialog.getWindow() == null) return;
        ThemeTokens t = ThemeTokens.of(dialog.getContext());
        Window w = dialog.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setDimAmount(t.light ? 0.36f : 0.62f);
    }

    public static Drawable glassPill(Context c, int fillColor, int strokeColor, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fillColor);
        g.setCornerRadius(dp(c, radiusDp));
        if (strokeColor != 0) {
            g.setStroke(Math.max(1, dpi(c, 0.85f)), strokeColor);
        }
        return g;
    }

    public static Drawable glassLayerPill(Context c, int topFill, int botFill, int stroke, float radiusDp) {
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{topFill, botFill});
        bg.setCornerRadius(dp(c, radiusDp));
        bg.setStroke(Math.max(1, dpi(c, 0.85f)), stroke);
        return new LayerDrawable(new Drawable[]{bg});
    }

    public static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }
}
