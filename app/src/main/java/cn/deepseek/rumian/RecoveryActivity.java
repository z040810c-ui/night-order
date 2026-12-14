package cn.deepseek.rumian;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import cn.deepseek.rumian.core.RecoveryLog;
import cn.deepseek.rumian.core.RecoveryManager;
import cn.deepseek.rumian.ui.AuroraView;
import cn.deepseek.rumian.ui.GlowCard;
import cn.deepseek.rumian.ui.LightRoot;
import cn.deepseek.rumian.ui.ThemeTokens;
import cn.deepseek.rumian.ui.UiKit;

/**
 * 独立紧急恢复页（阶段 1 · 0.2 步）。
 *
 * 安全规则（v4 §8.6）：
 * - 不信任任何外部参数：忽略全部 extras，只记录；
 * - 清单声明 signature 级权限，外部应用无法拉起；
 * - onCreate/onNewIntent 不执行任何恢复动作；
 * - 必须「继续」+ 二次确认弹窗后才调用 RecoveryManager。
 */
public class RecoveryActivity extends Activity {

    private static final String ACTION = "cn.deepseek.rumian.RECOVERY";
    private static volatile boolean activeNow = false;

    public static boolean isActiveNow() { return activeNow; }

    private TextView status;
    private boolean busy = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        cn.deepseek.rumian.ui.AppTransitions.applyModalEnter(this);
        activeNow = true;
        UiKit.enableEdgeToEdge(this);

        // 恢复页必须可见：临时撤遮罩并放行，离开后锁定会自动恢复
        ForegroundApp.setEmergencyVisible(true);
        cn.deepseek.rumian.core.LockManager.hideOverlaysForUi(this);

        // 外部参数只记录，不使用
        String caller = resolveCaller();
        if (getIntent() != null && getIntent().getExtras() != null) {
            RecoveryLog.write(this, "RECOVERY_UI", "EXTERNAL_PARAM_IGNORED caller=" + caller);
        }
        RecoveryLog.write(this, "RECOVERY_UI", "open caller=" + caller);

        LightRoot root = new LightRoot(this);
        root.addView(new AuroraView(this, AuroraView.STYLE_LOCK), new FrameLayout.LayoutParams(-1, -1));

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_VERTICAL);
        col.setPadding(UiKit.dpi(this, 20), UiKit.dpi(this, 48),
                UiKit.dpi(this, 20), UiKit.dpi(this, 36));

        GlowCard card = new GlowCard(this, true);
        card.setPadding(UiKit.dpi(this, 22), UiKit.dpi(this, 26),
                UiKit.dpi(this, 22), UiKit.dpi(this, 24));

        ThemeTokens dt = ThemeTokens.dark();
        TextView title = UiKit.text(this, "紧急恢复", 26, dt.text);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        title.setGravity(Gravity.CENTER);
        card.addView(title);

        TextView sub = UiKit.text(this, "独立于锁机服务的系统恢复通道", 13, dt.accent);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, UiKit.dpi(this, 8), 0, UiKit.dpi(this, 18));
        card.addView(sub);

        card.addView(UiKit.hairline(this));

        LinearLayout noteBox = new LinearLayout(this);
        noteBox.setOrientation(LinearLayout.VERTICAL);
        noteBox.setPadding(0, UiKit.dpi(this, 12), 0, UiKit.dpi(this, 6));
        String[] notes = {
                "• 立即解除当前运行时锁定（含自动时间窗与手动锁定）",
                "• 不消耗每月普通强制解锁次数",
                "• 本次恢复会被记录到审计日志",
                "• 恢复后本时间窗不再重新锁定（避免立刻被盖住）",
                "• 若严格模式曾开启，会尝试恢复被挂起的应用",
                "• 这是安全通道，请仅在确实需要时使用"
        };
        for (String n : notes) {
            TextView t = UiKit.text(this, n, 13, dt.sub);
            t.setPadding(0, UiKit.dpi(this, 4), 0, UiKit.dpi(this, 4));
            noteBox.addView(t);
        }
        card.addView(noteBox);

        status = UiKit.text(this, "", 12.5f, dt.amber);
        status.setPadding(0, UiKit.dpi(this, 12), 0, 0);
        card.addView(status);

        android.widget.Button go = UiKit.primary(this, "继续", dt, v -> confirmStepOne());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 52));
        lp.topMargin = UiKit.dpi(this, 20);
        card.addView(go, lp);

        android.widget.Button back = UiKit.ghost(this, "返回", dt, v -> finish());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.topMargin = UiKit.dpi(this, 12);
        card.addView(back, blp);

        col.addView(card, new LinearLayout.LayoutParams(-1, -2));
        sv.addView(col);
        root.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        UiKit.applySafeInsets(root, col, 24, col, 24);

        // 启动时若检测到未完成恢复，仅提示，不自动执行
        if (RecoveryManager.isRecoveryInProgress(this)) {
            status.setText("检测到上次恢复未完成，点击继续将完成收敛");
        }
    }

    private void confirmStepOne() {
        new AlertDialog.Builder(this)
                .setTitle("确认进入紧急恢复？")
                .setMessage("接下来还需要再次确认。\n\n本次操作会立即解除当前锁定，并记录审计；不会消耗普通强制解锁次数。")
                .setPositiveButton("下一步", (d, w) -> confirmStepTwo())
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmStepTwo() {
        new AlertDialog.Builder(this)
                .setTitle("最终确认")
                .setMessage("现在执行紧急恢复？\n\n执行后将解除锁定。")
                .setPositiveButton("执行恢复", (d, w) -> runRecovery())
                .setNegativeButton("取消", null)
                .show();
    }

    private void runRecovery() {
        if (busy) return;
        busy = true;
        status.setText("正在恢复…");
        new Thread(() -> {
            boolean ok;
            String msg;
            try {
                RecoveryManager.Result r = RecoveryManager.recover(this, "RecoveryActivity");
                ok = r.success;
                msg = r.message + "\n\n步骤：" + r.summary();
            } catch (Throwable t) {
                ok = false;
                msg = "恢复过程异常：" + t;
                RecoveryLog.write(RecoveryActivity.this, "RECOVERY_UI", "exception " + t);
            }
            final boolean fok = ok;
            final String fmsg = msg;
            runOnUiThread(() -> {
                busy = false;
                status.setText(fmsg);
                if (fok) {
                    // 恢复成功后同步清理残留的解锁/锁屏页，再回到桌面；下次点开应用图标直达主界面
                    EmergencyUnlockActivity.finishCurrent();
                    ManualLockActivity.finishCurrent();
                    LockBaseActivity.finishCurrent();
                    Toast.makeText(this, "已解除锁定，返回桌面", Toast.LENGTH_SHORT).show();
                    goHome();
                } else {
                    Toast.makeText(this, "恢复未完成，请查看说明", Toast.LENGTH_LONG).show();
                    new AlertDialog.Builder(this)
                            .setTitle("恢复未完成")
                            .setMessage(fmsg)
                            .setPositiveButton("关闭", (d, w) -> finish())
                            .show();
                }
            });
        }, "recovery").start();
    }

    /** 返回系统桌面：清掉本任务栈并启动 Launcher。 */
    private void goHome() {
        if (cn.deepseek.rumian.core.RecoveryFaults.enabled(this,
                cn.deepseek.rumian.core.RecoveryFaults.LAUNCHER)) {
            RecoveryLog.write(this, "RECOVERY_UI", "FAULT launcher: simulated goHome failure");
            Toast.makeText(this, "已解除锁定，但返回桌面失败，请手动返回", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        try {
            android.content.Intent home = new android.content.Intent(android.content.Intent.ACTION_MAIN);
            home.addCategory(android.content.Intent.CATEGORY_HOME);
            home.setFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                    | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(home);
        } catch (Throwable t) {
            RecoveryLog.write(this, "RECOVERY_UI", "goHome failed: " + t);
            try {
                startActivity(new android.content.Intent(android.content.Intent.ACTION_MAIN)
                        .addCategory(android.content.Intent.CATEGORY_HOME)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable ignored) {}
        }
        finishAndRemoveTask();
    }

    private String resolveCaller() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                String p = getLaunchedFromPackage();
                if (p != null) return p;
            }
        } catch (Throwable ignored) {}
        try {
            android.net.Uri ref = getReferrer();
            if (ref != null) return ref.toString();
        } catch (Throwable ignored) {}
        return "unknown";
    }

    @Override protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        // 不因新 Intent 执行任何动作
        if (intent != null && intent.getExtras() != null) {
            RecoveryLog.write(this, "RECOVERY_UI", "EXTERNAL_PARAM_IGNORED onNewIntent");
        }
    }

    @Override protected void onResume() {
        super.onResume();
        activeNow = true;
        ForegroundApp.setEmergencyVisible(true);
    }

    @Override protected void onPause() {
        activeNow = false;
        super.onPause();
    }

    @Override protected void onDestroy() {
        activeNow = false;
        if (!EmergencyUnlockActivity.isActiveNow()) {
            ForegroundApp.setEmergencyVisible(false);
        }
        super.onDestroy();
    }

    @Override public void finish() {
        super.finish();
        cn.deepseek.rumian.ui.AppTransitions.applyModalExit(this);
    }
}
