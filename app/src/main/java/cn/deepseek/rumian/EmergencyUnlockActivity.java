package cn.deepseek.rumian;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

import cn.deepseek.rumian.core.LockManager;
import cn.deepseek.rumian.core.RecoveryManager;
import cn.deepseek.rumian.core.UnlockFlow;
import cn.deepseek.rumian.logic.TempPassPolicy;
import cn.deepseek.rumian.ui.AuroraView;
import cn.deepseek.rumian.ui.GlowCard;
import cn.deepseek.rumian.ui.LightRoot;
import cn.deepseek.rumian.ui.ThemeTokens;
import cn.deepseek.rumian.ui.UiKit;

/**
 * 悬浮窗/通知进入的解除锁定分流页：
 * 1) 第一档「临时放行（自动复锁）」：每晚次数与单次上限在设置中可调（至多 3 次 / 至长 20 分钟），不扣月度额度；
 * 2) 第二档「强制解锁（彻底解除今晚）」：长按 3 秒 + 二次确认，扣减月度额度并取消当晚；
 * 3) 底部保留独立「紧急恢复」逃生通道。
 */
public class EmergencyUnlockActivity extends Activity {

    private static final int[] DURATION_PRESETS = {3, 5, 10, 15, 20};
    private static volatile boolean activeNow = false;
    private static volatile long resumeSeq = 0L;
    private static volatile java.lang.ref.WeakReference<EmergencyUnlockActivity> CURRENT =
            new java.lang.ref.WeakReference<>(null);

    public static boolean isActiveNow() { return activeNow; }
    public static long getResumeSeq() { return resumeSeq; }

    public static void finishCurrent() {
        EmergencyUnlockActivity a = CURRENT.get();
        if (a == null) return;
        a.runOnUiThread(() -> {
            if (!a.isFinishing()) a.finish();
        });
    }

    private boolean unlocked = false;
    private int selectedDurMin = TempPassPolicy.DEFAULT_DURATION_MIN;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        cn.deepseek.rumian.ui.AppTransitions.applyModalEnter(this);
        CURRENT = new java.lang.ref.WeakReference<>(this);
        resumeSeq++;
        UiKit.enableEdgeToEdge(this);

        // 先放行并撤遮罩，确保解锁页/对话框可见
        ForegroundApp.setEmergencyVisible(true);
        LockManager.hideOverlaysForUi(this);

        if (RecoveryManager.isRecoveryInProgress(this)) {
            Toast.makeText(this, "恢复进行中", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        LightRoot root = new LightRoot(this);
        root.addView(new AuroraView(this, AuroraView.STYLE_LOCK), new FrameLayout.LayoutParams(-1, -1));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(UiKit.dpi(this, 20), UiKit.dpi(this, 48),
                UiKit.dpi(this, 20), UiKit.dpi(this, 36));

        GlowCard card = new GlowCard(this, true);
        card.setPadding(UiKit.dpi(this, 22), UiKit.dpi(this, 26),
                UiKit.dpi(this, 22), UiKit.dpi(this, 24));

        ThemeTokens dt = ThemeTokens.dark();
        TextView title = UiKit.text(this, "中途有事 · 解除锁定", 22, dt.text);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        title.setGravity(Gravity.CENTER);
        card.addView(title);

        TextView sub = UiKit.text(this, "临时救急不破功；彻底解除将消耗本月额度", 12.5f, dt.sub);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, UiKit.dpi(this, 6), 0, UiKit.dpi(this, 20));
        card.addView(sub);

        final int limit = Prefs.tempPassLimit(this);
        final int remaining = Prefs.tempPassRemainingTonight(this);
        final int maxDurMin = Prefs.tempPassDurationMin(this);
        final boolean canTemp = Prefs.canUseTempPassTonight(this);
        selectedDurMin = maxDurMin;

        final Button tempBtn = UiKit.primary(this,
                canTemp ? ("临时放行 " + selectedDurMin + " 分钟（自动复锁）")
                        : (limit <= 0 ? "已关闭夜间临时放行" : "今晚临时放行次数已用完"),
                dt, null);
        UiKit.tabular(tempBtn);

        if (canTemp) {
            List<Integer> options = buildDurationOptions(maxDurMin);
            if (options.size() > 1) {
                LinearLayout chipRow = new LinearLayout(this);
                chipRow.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams crp = new LinearLayout.LayoutParams(-1, -2);
                crp.bottomMargin = UiKit.dpi(this, 10);

                final List<TextView> chips = new ArrayList<>();
                for (int i = 0; i < options.size(); i++) {
                    final int mins = options.get(i);
                    TextView chip = UiKit.text(this, mins + " 分", 12, dt.sub);
                    chip.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
                    chip.setGravity(Gravity.CENTER);
                    chip.setSingleLine(true);
                    UiKit.tabular(chip);
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, UiKit.dpi(this, 36), 1f);
                    if (i < options.size() - 1) clp.rightMargin = UiKit.dpi(this, 6);
                    chip.setLayoutParams(clp);
                    chips.add(chip);
                    chipRow.addView(chip);
                }
                Runnable repaint = () -> {
                    for (int i = 0; i < options.size(); i++) {
                        boolean sel = options.get(i) == selectedDurMin;
                        TextView chip = chips.get(i);
                        GradientDrawable bg = new GradientDrawable();
                        bg.setCornerRadius(UiKit.dp(this, 11));
                        if (sel) {
                            bg.setColor(dt.accentSoft);
                            bg.setStroke(Math.max(1, UiKit.dpi(this, 1f)), dt.accentBorder);
                            chip.setTextColor(dt.accent);
                        } else {
                            bg.setColor(dt.surfaceElevated);
                            bg.setStroke(Math.max(1, UiKit.dpi(this, 0.75f)), dt.border);
                            chip.setTextColor(dt.sub);
                        }
                        chip.setBackground(bg);
                    }
                    tempBtn.setText("临时放行 " + selectedDurMin + " 分钟（自动复锁）");
                };
                for (int i = 0; i < options.size(); i++) {
                    final int mins = options.get(i);
                    chips.get(i).setOnClickListener(v -> {
                        selectedDurMin = mins;
                        repaint.run();
                    });
                }
                repaint.run();
                card.addView(chipRow, crp);
            }
        } else {
            tempBtn.setEnabled(false);
            tempBtn.setAlpha(0.45f);
        }

        tempBtn.setOnClickListener(v -> confirmTempPass(remaining));
        card.addView(tempBtn, new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 52)));

        String hintStr = limit <= 0
                ? "已在「规律与设置」关闭临时放行 · 如确有需要请在非锁期开启"
                : ("今晚剩余 " + remaining + " / " + limit + " 次 · 单次上限 " + maxDurMin + " 分钟 · 不扣月度额度");
        TextView tempHint = UiKit.text(this, hintStr, 11.5f, dt.muted);
        tempHint.setGravity(Gravity.CENTER);
        UiKit.tabular(tempHint);
        tempHint.setPadding(0, UiKit.dpi(this, 8), 0, UiKit.dpi(this, 18));
        card.addView(tempHint);

        View divider = new View(this);
        divider.setBackgroundColor(dt.divider);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(-1, Math.max(1, UiKit.dpi(this, 0.75f)));
        divLp.bottomMargin = UiKit.dpi(this, 18);
        card.addView(divider, divLp);

        Button open = UiKit.ghost(this, "强制解锁（彻底解除今晚）", dt, v -> openFlow());
        open.setTextColor(dt.warn);
        card.addView(open, new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 50)));

        ViewGroup.MarginLayoutParams lp = new ViewGroup.MarginLayoutParams(-1, UiKit.dpi(this, 48));
        lp.topMargin = UiKit.dpi(this, 10);
        Button back = UiKit.ghost(this, "返回锁屏", dt, v -> returnToLock());
        card.addView(back, lp);

        TextView recover = UiKit.text(this, "紧急恢复（独立通道 · 不消耗次数）", 12.5f, dt.accent);
        recover.setGravity(Gravity.CENTER);
        recover.setPadding(0, UiKit.dpi(this, 20), 0, 0);
        recover.setOnClickListener(v -> cn.deepseek.rumian.ui.SeamlessTransition.startActivity(
                this, card, new Intent(this, RecoveryActivity.class),
                UiKit.dp(this, 24), dt.bg, true));
        card.addView(recover);

        TextView hint = UiKit.text(this, "恢复通道不依赖锁机服务；两次确认后立即生效", 11.5f, dt.muted);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, UiKit.dpi(this, 6), 0, 0);
        card.addView(hint);

        col.addView(card, new LinearLayout.LayoutParams(-1, -2));
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        UiKit.applySystemBarAppearance(this);
        UiKit.applySafeInsets(root, col, 24, col, 24);
    }

    private static List<Integer> buildDurationOptions(int maxDurMin) {
        List<Integer> out = new ArrayList<>();
        for (int p : DURATION_PRESETS) {
            if (p <= maxDurMin) out.add(p);
        }
        if (!out.contains(maxDurMin)) {
            out.add(maxDurMin);
        }
        return out;
    }

    private void confirmTempPass(int remainingBefore) {
        if (!Prefs.canUseTempPassTonight(this)) {
            Toast.makeText(this, "今晚临时放行次数已用完", Toast.LENGTH_SHORT).show();
            return;
        }
        final int durMin = TempPassPolicy.clampDurationMin(
                Math.min(selectedDurMin, Prefs.tempPassDurationMin(this)));
        final int leftAfter = Math.max(0, remainingBefore - 1);
        new AlertDialog.Builder(this)
                .setTitle("临时放行 " + durMin + " 分钟？")
                .setMessage("放行期间可正常使用全部应用，" + durMin + " 分钟后自动重新锁机，不扣本月解锁额度。（本次后今晚剩余 " + leftAfter + " 次）")
                .setPositiveButton("立即放行", (d, w) -> {
                    String night = Prefs.targetNightDate(this);
                    Prefs.startTempPass(this, night, durMin * 60_000L);
                    unlocked = true;
                    ForegroundApp.setEmergencyVisible(false);
                    LockService.start(this);
                    NightOrderWidgetProvider.requestUpdate(this);
                    Toast.makeText(this, "已临时放行 " + durMin + " 分钟，到点自动复锁", Toast.LENGTH_LONG).show();
                    goHome();
                    finish();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void goHome() {
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            home.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(home);
        } catch (Throwable ignored) {}
    }

    private void openFlow() {
        UnlockFlow.show(this, LockManager.Source.OVERLAY, (success, message) -> {
            if (success) {
                unlocked = true;
                Toast.makeText(this, "已解除本次锁定", Toast.LENGTH_LONG).show();
                finish();
            }
        });
    }

    @Override protected void onResume() {
        super.onResume();
        CURRENT = new java.lang.ref.WeakReference<>(this);
        if (unlocked || !isStillLockedNow()) {
            activeNow = false;
            ForegroundApp.setEmergencyVisible(false);
            Intent main = new Intent(this, MainActivity.class);
            main.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            try { startActivity(main); } catch (Throwable ignored) {}
            finish();
            return;
        }
        activeNow = true;
        resumeSeq++;
        ForegroundApp.setEmergencyVisible(true);
    }

    private boolean isStillLockedNow() {
        long now = System.currentTimeMillis();
        if (RecoveryManager.isRecoveryInProgress(this)) return false;
        if (Prefs.isTempPassActive(this) || now < Prefs.bypassUntil(this)) return false;
        if (LockService.isFormalLockedNow()) return true;
        if (cn.deepseek.rumian.core.ManualLock.isActive(this)) return true;
        if (cn.deepseek.rumian.core.LockStateStore.isRuntimeLocked(this)) return true;
        if (Prefs.sandboxUntil(this) > now) return true;
        if (cn.deepseek.rumian.core.PlanLockCoordinator.isPlanActive(this)) return true;
        boolean autoOn = Prefs.overlay(this) || Prefs.strict(this);
        return !cn.deepseek.rumian.core.PlanEngine.isEnabled(this)
                && autoOn && Prefs.inWindowNow(this)
                && !cn.deepseek.rumian.core.PlanSuppressionStore.isSuppressed(
                        this, Prefs.targetNightDate(this));
    }

    @Override protected void onDestroy() {
        if (CURRENT.get() == this) CURRENT = new java.lang.ref.WeakReference<>(null);
        super.onDestroy();
    }

    @Override protected void onPause() {
        activeNow = false;
        if (!RecoveryActivity.isActiveNow()) {
            ForegroundApp.setEmergencyVisible(false);
        }
        super.onPause();
    }

    private void returnToLock() {
        if (!unlocked) {
            ForegroundApp.setEmergencyVisible(false);
            LockService.restoreLockAfterUnlockCancel();
        }
        finish();
    }

    @Override public void onBackPressed() {
        returnToLock();
    }

    @Override public void finish() {
        super.finish();
        cn.deepseek.rumian.ui.AppTransitions.applyModalExit(this);
    }
}
