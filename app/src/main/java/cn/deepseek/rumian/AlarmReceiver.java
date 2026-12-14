package cn.deepseek.rumian;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 时间窗起止的兜底唤醒。 */
public class AlarmReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        try {
            cn.deepseek.rumian.core.A11yKeeper.ensureAliveAsync(c, "ALARM");
            // v4 §8.2：恢复进行中只重排闹钟，不触发锁定动作
            if (cn.deepseek.rumian.core.RecoveryManager.isRecoveryInProgress(c)) {
                Schedule.schedule(c);
                return;
            }
            // M0：计划引擎开启时由阶段二调度接管；默认关闭，阶段一行为不变。
            if (cn.deepseek.rumian.core.PlanEngine.isEnabled(c)) {
                cn.deepseek.rumian.core.PlanEngine.onLegacyAlarm(c);
                return;
            }
            boolean keep = intent != null && Schedule.ACTION_KEEP.equals(intent.getAction());
            boolean want = Prefs.overlay(c) || Prefs.strict(c) || Prefs.manualActive(c)
                    || Prefs.sandboxUntil(c) > System.currentTimeMillis();
            if (want) {
                LockService.start(c);
                if (keep) Schedule.scheduleKeepAlive(c);
            }
            Schedule.schedule(c);   // 排下一次起止点
        } catch (Exception ignored) {}
    }
}
