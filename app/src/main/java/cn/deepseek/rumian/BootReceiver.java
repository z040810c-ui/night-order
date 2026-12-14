package cn.deepseek.rumian;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机/升级后：先无条件恢复所有 suspend，再重启服务与闹钟。 */
public class BootReceiver extends BroadcastReceiver {

    /**
     * AUD-09：开机决策（纯逻辑，可 JVM 单测）。
     * 0=恢复收敛（finalize）；1=计划锁（PlanEngine 接管）；2=阶段一（overlay/strict/manual）；
     * 3=无动作。
     */
    public static int decideBootPath(boolean recoveryInProgress, boolean planEnabled,
                                     boolean overlay, boolean strict, boolean manualActive) {
        if (recoveryInProgress) return 0;
        if (planEnabled) return 1;
        if (overlay || strict || manualActive) return 2;
        return 3;
    }

    @Override public void onReceive(Context c, Intent intent) {
        try {
            Strict.disable(c);                 // 开机第一件事：全部恢复
            Prefs.setBypassUntil(c, 0);
            cn.deepseek.rumian.core.A11yKeeper.ensureAliveAsync(c, "BOOT", true);  // 顺手把无障碍修回来
        } catch (Exception ignored) {}
        try {
            int path = decideBootPath(
                    cn.deepseek.rumian.core.RecoveryManager.isRecoveryInProgress(c),
                    cn.deepseek.rumian.core.PlanEngine.isEnabled(c),
                    Prefs.overlay(c), Prefs.strict(c), Prefs.manualActive(c));
            if (path == 0) {
                // 恢复未完成：收敛恢复状态，不启动锁定流程
                cn.deepseek.rumian.core.RecoveryManager.finalizeFromFlag(c);
            } else if (path == 1) {
                cn.deepseek.rumian.core.PlanEngine.onBoot(c);
            } else if (path == 2) {
                LockService.start(c);
                Schedule.schedule(c);
                // D5：开机后 20/80/170/260/320s 健康检查（含真实 addView 探针）
                cn.deepseek.rumian.core.BootHealthManager.schedule(c);
            }
        } catch (Exception ignored) {}
    }
}
