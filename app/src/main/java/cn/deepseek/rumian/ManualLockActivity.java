package cn.deepseek.rumian;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Set;

import cn.deepseek.rumian.ui.AuroraView;
import cn.deepseek.rumian.ui.GlowCard;
import cn.deepseek.rumian.ui.LightRoot;
import cn.deepseek.rumian.ui.ShimmerText;
import cn.deepseek.rumian.ui.UiKit;

/** 兜底锁屏：悬浮窗服务没起来时，用 Activity 先把屏幕锁住，与主锁面统一为暗夜凝光语言。 */
public class ManualLockActivity extends Activity {

    // ---- E4 证据：当前锁屏 Activity 引用 ----
    private static volatile java.lang.ref.WeakReference<ManualLockActivity> CURRENT =
            new java.lang.ref.WeakReference<>(null);

    public static boolean isVisible() {
        ManualLockActivity a = CURRENT.get();
        return a != null && !a.isFinishing();
    }

    public static void finishCurrent() {
        final ManualLockActivity a = CURRENT.get();
        if (a == null) return;
        a.runOnUiThread(() -> {
            if (!a.isFinishing()) a.finish();
        });
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView remain;
    private boolean running = true;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            long left = cn.deepseek.rumian.core.ManualLock.checkAndApply(ManualLockActivity.this);
            if (left <= 0) { finish(); return; }
            if (remain != null) {
                long s = left / 1000;
                remain.setText("还剩 " + (s / 3600) + " 小时 " + ((s % 3600) / 60) + " 分钟 "
                        + (s % 60) + " 秒");
            }
            ui.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        cn.deepseek.rumian.core.LockSurface.applyToActivity(this);
        if (cn.deepseek.rumian.core.RecoveryManager.isRecoveryInProgress(this)) {
            finish();
            return;
        }
        // AUD-03：单一锁面——Overlay 已可见接管时本兜底 Activity 不应重复出现，
        // 直接让位，避免双锁面共存。
        if (LockService.isOverlayShown()) {
            android.util.Log.i("NightOrder", "EVENT=LOCK_ACTIVITY_SKIP reason=OVERLAY_OWNER");
            finish();
            return;
        }

        LightRoot root = new LightRoot(this);
        root.addView(new AuroraView(this, AuroraView.STYLE_LOCK), new FrameLayout.LayoutParams(-1, -1));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(UiKit.dpi(this, 20), UiKit.dpi(this, 56),
                UiKit.dpi(this, 20), UiKit.dpi(this, 28));

        cn.deepseek.rumian.ui.ThemeTokens dt = cn.deepseek.rumian.ui.ThemeTokens.dark();

        // 顶部品牌胶囊
        LinearLayout brandPill = new LinearLayout(this);
        brandPill.setOrientation(LinearLayout.HORIZONTAL);
        brandPill.setGravity(Gravity.CENTER_VERTICAL);
        brandPill.setPadding(UiKit.dpi(this, 14), UiKit.dpi(this, 6),
                UiKit.dpi(this, 16), UiKit.dpi(this, 6));
        brandPill.setBackground(UiKit.glassPill(this, dt.surface, dt.border, 18));
        brandPill.addView(cn.deepseek.rumian.ui.NavIcons.view(this, cn.deepseek.rumian.ui.NavIcons.MOON, 15, dt.accent));
        TextView tag = UiKit.text(this, "夜序 · 入眠守护", 12, dt.accent);
        tag.setLetterSpacing(0.08f);
        tag.setPadding(UiKit.dpi(this, 6), 0, 0, 0);
        brandPill.addView(tag);
        col.addView(brandPill);

        ShimmerText clock = new ShimmerText(this);
        clock.setTextSize(72);
        clock.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
        clock.setGravity(Gravity.CENTER);
        clock.setPadding(0, UiKit.dpi(this, 12), 0, 0);
        col.addView(clock, new LinearLayout.LayoutParams(-1, -2));
        updateClock(clock);

        remain = UiKit.text(this, "", 14, dt.text);
        remain.setGravity(Gravity.CENTER);
        remain.setPadding(0, UiKit.dpi(this, 4), 0, UiKit.dpi(this, 6));
        col.addView(remain);

        TextView tip = UiKit.text(this, "除白名单应用外，其它都不可用", 12, dt.sub);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, 0, 0, UiKit.dpi(this, 18));
        col.addView(tip);

        Set<String> white = Prefs.whitelist(this);
        if (white.isEmpty()) {
            TextView empty = UiKit.text(this, "未添加白名单应用 · 电话与系统设置始终可用", 12, dt.muted);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, UiKit.dpi(this, 8), 0, UiKit.dpi(this, 8));
            col.addView(empty);
        } else {
            GlowCard card = new GlowCard(this, true);
            card.setPadding(UiKit.dpi(this, 12), UiKit.dpi(this, 14),
                    UiKit.dpi(this, 12), UiKit.dpi(this, 10));
            GridLayout grid = new GridLayout(this);
            grid.setColumnCount(4);
            int n = 0;
            for (String pkg : white) {
                if (n >= 8) break;
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER);
                cell.setPadding(UiKit.dpi(this, 8), UiKit.dpi(this, 10),
                        UiKit.dpi(this, 8), UiKit.dpi(this, 10));
                GradientDrawable mask = new GradientDrawable();
                mask.setColor(0xFFFFFFFF);
                mask.setCornerRadius(UiKit.dp(this, 16));
                cell.setBackground(new RippleDrawable(ColorStateList.valueOf(dt.ripple), null, mask));

                ImageView iv = new ImageView(this);
                Drawable d = Packages.iconOf(this, pkg);
                if (d != null) iv.setImageDrawable(d);
                iv.setLayoutParams(new LinearLayout.LayoutParams(UiKit.dpi(this, 42), UiKit.dpi(this, 42)));
                cell.addView(iv);

                TextView l = UiKit.text(this, Packages.labelOf(this, pkg), 11, dt.text);
                l.setGravity(Gravity.CENTER);
                l.setMaxLines(1);
                l.setEllipsize(TextUtils.TruncateAt.END);
                l.setPadding(0, UiKit.dpi(this, 6), 0, 0);
                cell.addView(l);
                cell.setOnClickListener(v -> {
                    LockService.noteWhitelistLaunch(this);
                    Packages.launch(this, pkg);
                });
                GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
                glp.width = 0;
                glp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
                grid.addView(cell, glp);
                n++;
            }
            card.addView(grid, new LinearLayout.LayoutParams(-1, -2));
            col.addView(card, new LinearLayout.LayoutParams(-1, -2));
        }

        TextView sys = UiKit.text(this, "系统入口 · 始终可用", 11.5f, dt.muted);
        sys.setPadding(0, UiKit.dpi(this, 16), 0, UiKit.dpi(this, 8));
        col.addView(sys);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.addView(sysEntry("电话", () -> {
            cn.deepseek.rumian.core.SystemEntryManager.Launch l =
                    cn.deepseek.rumian.core.SystemEntryManager.launch(
                            ManualLockActivity.this,
                            cn.deepseek.rumian.core.SystemEntryManager.ACTION_DIAL);
            if (!l.ok) android.util.Log.e("NightOrder",
                    "EVENT=ENTRY_UI_FAIL type=DIAL reason=" + l.reason);
        }));
        row.addView(sysEntry("设置", () -> {
            cn.deepseek.rumian.core.SystemEntryManager.Launch l =
                    cn.deepseek.rumian.core.SystemEntryManager.launch(
                            ManualLockActivity.this,
                            cn.deepseek.rumian.core.SystemEntryManager.ACTION_SETTINGS);
            if (!l.ok) android.util.Log.e("NightOrder",
                    "EVENT=ENTRY_UI_FAIL type=SETTINGS reason=" + l.reason);
        }));
        col.addView(row);

        LinearLayout spacer = new LinearLayout(this);
        col.addView(spacer, new LinearLayout.LayoutParams(-1, 0, 1f));

        android.widget.Button unlock = UiKit.ghost(this, "强制解锁", dt, v -> {
            cn.deepseek.rumian.core.UnlockFlow.show(this,
                    cn.deepseek.rumian.core.LockManager.Source.LOCK_PAGE,
                    (success, message) -> {
                        if (success) finish();
                    });
        });
        unlock.setTextColor(dt.warn);
        col.addView(unlock, new LinearLayout.LayoutParams(-1, -2));

        // D3=A：锁屏页底部紧急恢复入口（独立通道，不消耗次数）
        TextView recover = UiKit.text(this, "紧急恢复（独立通道 · 不消耗次数）", 12.5f, dt.accent);
        recover.setGravity(Gravity.CENTER);
        recover.setPadding(0, UiKit.dpi(this, 14), 0, 0);
        recover.setOnClickListener(v -> {
            cn.deepseek.rumian.ui.SeamlessTransition.startActivity(
                    this, v, new android.content.Intent(this, RecoveryActivity.class),
                    UiKit.dp(this, 12), dt.bg, false);
        });
        col.addView(recover, new LinearLayout.LayoutParams(-1, -2));

        root.addView(col, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        UiKit.applySafeInsets(root, col, 24, col, 24);

        ForegroundApp.setEmergencyVisible(true);   // 别让遮罩盖住自己
        CURRENT = new java.lang.ref.WeakReference<>(this);
        ui.post(tick);
    }

    @Override protected void onResume() {
        super.onResume();
        CURRENT = new java.lang.ref.WeakReference<>(this);
        ForegroundApp.setEmergencyVisible(true);
        android.util.Log.i("NightOrder", "EVENT=LOCK_ACTIVITY onResume");
    }

    @Override protected void onPause() {
        ForegroundApp.setEmergencyVisible(false);
        android.util.Log.i("NightOrder", "EVENT=LOCK_ACTIVITY onPause");
        super.onPause();
    }

    @Override protected void onStop() {
        android.util.Log.i("NightOrder", "EVENT=LOCK_ACTIVITY onStop");
        super.onStop();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        android.util.Log.i("NightOrder", "EVENT=LOCK_ACTIVITY focus=" + hasFocus);
    }

    private void updateClock(TextView clock) {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        clock.setText(String.format(java.util.Locale.US, "%02d:%02d",
                cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE)));
        ui.postDelayed(() -> { if (running) updateClock(clock); }, 10_000);
    }

    private View sysEntry(String label, Runnable r) {
        cn.deepseek.rumian.ui.ThemeTokens dt = cn.deepseek.rumian.ui.ThemeTokens.dark();
        TextView t = UiKit.text(this, label, 13, dt.text);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(UiKit.dpi(this, 20), UiKit.dpi(this, 10),
                UiKit.dpi(this, 20), UiKit.dpi(this, 10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(dt.surface);
        bg.setCornerRadius(UiKit.dp(this, 20));
        bg.setStroke(Math.max(1, UiKit.dpi(this, 0.9f)), dt.border);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(UiKit.dp(this, 20));
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(dt.ripple), bg, mask));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = UiKit.dpi(this, 6);
        lp.leftMargin = UiKit.dpi(this, 6);
        t.setLayoutParams(lp);
        t.setOnClickListener(v -> r.run());
        return t;
    }

    @Override protected void onDestroy() {
        running = false;
        ui.removeCallbacksAndMessages(null);
        if (CURRENT.get() == this) CURRENT = new java.lang.ref.WeakReference<>(null);
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        // 锁屏期间不让返回
    }
}
