package cn.deepseek.rumian.core;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import cn.deepseek.rumian.RecoveryActivity;
import cn.deepseek.rumian.ui.ThemeTokens;
import cn.deepseek.rumian.ui.UiKit;

/**
 * 统一强制解锁交互（阶段 1 步骤 3）：
 * 额度展示 → 长按 3 秒 → 二次确认 → LockManager.requestForceUnlock（后台线程）。
 * 所有入口（锁屏页 / 悬浮窗 / 通知页）共用，避免各写一套。
 */
public final class UnlockFlow {

    public interface Done {
        void onResult(boolean success, String message);
    }

    private static final long HOLD_MS = 3000L;

    private UnlockFlow() {}

    public static void show(final Activity act, final LockManager.Source src, final Done done) {
        if (act == null || act.isFinishing()) return;
        if (RecoveryManager.isRecoveryInProgress(act)) {
            Toast.makeText(act, "恢复进行中，请稍候", Toast.LENGTH_SHORT).show();
            if (done != null) done.onResult(false, "恢复进行中");
            return;
        }

        final QuotaManager.Quota quota = QuotaManager.quota(act);

        ThemeTokens t = ThemeTokens.of(act);
        LinearLayout col = UiKit.glassDialogBox(act);

        TextView title = UiKit.text(act, "强制解锁", 22, t.text);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setGravity(Gravity.CENTER);
        col.addView(title);

        TextView quotaLine = UiKit.text(act,
                quota.remaining > 0
                        ? "本月剩余 " + quota.remaining + " / " + quota.limit + " 次强制解锁"
                        : "本月强制解锁次数已用完",
                14, quota.remaining > 0 ? t.accentTint : t.warn);
        quotaLine.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        quotaLine.setGravity(Gravity.CENTER);
        quotaLine.setPadding(0, UiKit.dpi(act, 10), 0, UiKit.dpi(act, 4));
        col.addView(quotaLine);

        TextView hint = UiKit.text(act,
                "按住下方按钮 3 秒，再确认一次；解锁成功才会扣 1 次。\n紧急恢复不消耗次数（见页面底部）。",
                12, t.sub);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, UiKit.dpi(act, 6), 0, UiKit.dpi(act, 14));
        col.addView(hint);

        final ProgressBar bar = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(0);
        GradientDrawable track = new GradientDrawable();
        track.setColor(t.divider);
        track.setCornerRadius(UiKit.dp(act, 4));
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(t.accent);
        fill.setCornerRadius(UiKit.dp(act, 4));
        ClipDrawable clip = new ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable ld = new LayerDrawable(new Drawable[]{track, clip});
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        bar.setProgressDrawable(ld);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, UiKit.dpi(act, 6));
        bp.bottomMargin = UiKit.dpi(act, 14);
        col.addView(bar, bp);

        final AlertDialog dialog = new AlertDialog.Builder(act).setView(col).create();

        final Button hold = UiKit.primary(act, "按住 3 秒解除", null);
        hold.setEnabled(quota.remaining > 0);
        if (quota.remaining <= 0) hold.setAlpha(0.45f);

        final Handler ui = new Handler(Looper.getMainLooper());
        final long[] downAt = {0L};
        final Runnable[] progress = new Runnable[1];
        progress[0] = () -> {
            if (downAt[0] <= 0) return;
            long elapsed = SystemClock.elapsedRealtime() - downAt[0];
            if (!hold.isEnabled()) return;
            int pct = (int) Math.min(100, (elapsed * 100L) / HOLD_MS);
            bar.setProgress(pct);
            long left = Math.max(0, (HOLD_MS - elapsed + 999) / 1000);
            hold.setText("继续按住… " + left + " 秒");
            if (elapsed >= HOLD_MS) {
                downAt[0] = 0;
                bar.setProgress(100);
                hold.setText("按住 3 秒解除");
                hold.setEnabled(false);
                dialog.dismiss();
                confirm(act, src, quota, done);
                return;
            }
            ui.postDelayed(progress[0], 50);
        };
        hold.setOnTouchListener((v, e) -> {
            if (!hold.isEnabled()) return true;
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                downAt[0] = SystemClock.elapsedRealtime();
                bar.setProgress(0);
                hold.animate().scaleX(0.96f).scaleY(0.96f).setDuration(80).start();
                ui.post(progress[0]);
                return true;
            }
            if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
                downAt[0] = 0;
                bar.setProgress(0);
                hold.animate().scaleX(1f).scaleY(1f).setDuration(240).start();
                ui.removeCallbacks(progress[0]);
                hold.setText("按住 3 秒解除");
                return true;
            }
            return true;
        });
        col.addView(hold, new LinearLayout.LayoutParams(-1, UiKit.dpi(act, 52)));

        Button cancel = UiKit.ghost(act, "取消", v -> dialog.dismiss());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = UiKit.dpi(act, 10);
        col.addView(cancel, lp);

        // D3=A：恢复入口（独立通道，不消耗次数）
        TextView recover = UiKit.text(act, "紧急恢复（独立通道 · 不消耗次数）", 13, ThemeTokens.of(act).accentTint);
        recover.setGravity(Gravity.CENTER);
        recover.setPadding(0, UiKit.dpi(act, 16), 0, UiKit.dpi(act, 4));
        recover.setOnClickListener(v -> {
            dialog.dismiss();
            act.startActivity(new Intent(act, RecoveryActivity.class));
        });
        col.addView(recover);

        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(d -> ui.removeCallbacks(progress[0]));
        dialog.show();
        UiKit.makeGlassDialogWindow(dialog);
    }

    private static void confirm(Activity act, LockManager.Source src,
                                QuotaManager.Quota quota, Done done) {
        new AlertDialog.Builder(act)
                .setTitle("确认解除本次锁定？")
                .setMessage("将消耗 1 次强制解锁（本月剩余 " + quota.remaining + " 次）。\n\n"
                        + "解锁后会记录审计；若解锁失败会自动退还次数。")
                .setPositiveButton("确认解锁", (d, w) -> execute(act, src, done))
                .setNegativeButton("取消", null)
                .show();
    }

    private static void execute(final Activity act, final LockManager.Source src, final Done done) {
        final AlertDialog progress = new AlertDialog.Builder(act)
                .setMessage("正在解锁…").setCancelable(false).create();
        progress.show();
        new Thread(() -> {
            LockManager.Result r;
            try {
                r = LockManager.forceUnlockNow(act.getApplicationContext(), src);
            } catch (Throwable t) {
                r = new LockManager.Result();
                r.code = "EXCEPTION";
                r.detail = String.valueOf(t);
            }
            final LockManager.Result fr = r;
            act.runOnUiThread(() -> {
                if (!act.isFinishing()) progress.dismiss();
                String msg = fr.success
                        ? "已解除本次锁定"
                        : ("未解除：" + codeText(fr.code) + "\n" + fr.detail);
                if (fr.success) {
                    act.setResult(Activity.RESULT_OK);
                    act.finish();
                } else {
                    Toast.makeText(act, codeText(fr.code), Toast.LENGTH_LONG).show();
                }
                if (done != null) done.onResult(fr.success, msg);
            });
        }, "force-unlock").start();
    }

    private static String codeText(String code) {
        if (code == null) return "未知错误";
        switch (code) {
            case "SUCCEEDED": return "已解除";
            case "NO_ACTIVE_LOCK": return "当前没有可解除的锁定";
            case "QUOTA_EXHAUSTED": return "本月次数已用完";
            case "FAILED": return "解锁失败，次数已退还";
            case "PENDING": case "RESERVED": return "解锁处理中，请稍后重试";
            default: return code;
        }
    }
}
