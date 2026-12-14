package cn.deepseek.rumian;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import cn.deepseek.rumian.core.BootHealthManager;

/** D5 健康检查闹钟入口（非导出，仅本应用 AlarmManager 触发）。 */
public class HealthProbeReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        final PendingResult pr = goAsync();
        final int index = intent == null ? 0 : intent.getIntExtra(BootHealthManager.EXTRA_INDEX, 0);
        new Thread(() -> {
            try {
                BootHealthManager.onCheckpoint(c, index);
            } catch (Throwable t) {
                cn.deepseek.rumian.core.RecoveryLog.write(c, "HEALTH",
                        "receiver exception: " + t);
            } finally {
                pr.finish();
            }
        }, "health-check").start();
    }
}
