package cn.deepseek.rumian;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** M1：计划 BED/WAKE 闹钟 + 睡前 15/5 分钟预告入口。 */
public class PlanAlarmReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        try {
            String action = intent == null ? "" : intent.getAction();
            android.util.Log.i("NightOrder", "EVENT=PLAN_ALARM_RECEIVED action=" + action);
            if (PlanScheduler.ACTION_REMIND_15.equals(action)
                    || PlanScheduler.ACTION_REMIND_5.equals(action)) {
                if (Prefs.preRemind(context)
                        && (Prefs.overlay(context) || Prefs.strict(context))
                        && !Prefs.lockedNow(context)
                        && !Prefs.isTonightSkipped(context)) {
                    int mins = PlanScheduler.ACTION_REMIND_5.equals(action) ? 5 : 15;
                    cn.deepseek.rumian.core.BedtimeNotifier.showReminder(
                            context, mins, Prefs.startMin(context), Prefs.endMin(context));
                }
                return;
            }
            if (!cn.deepseek.rumian.core.PlanEngine.isEnabled(context)) return;
            android.os.PowerManager.WakeLock wl = null;
            try {
                android.os.PowerManager pm =
                        (android.os.PowerManager) context.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wl = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,
                            "NightOrder:PlanAlarm");
                    wl.acquire(10_000L);
                }
            } catch (Throwable ignored) {}
            try {
                cn.deepseek.rumian.core.PlanEngine.onAlarm(context, action);
            } finally {
                if (wl != null) {
                    try {
                        if (wl.isHeld()) wl.release();
                    } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable t) {
            android.util.Log.e("NightOrder", "PLAN_ALARM error", t);
        }
    }
}
