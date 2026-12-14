package cn.deepseek.rumian;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.time.ZoneId;

import cn.deepseek.rumian.data.SleepPlanDao;
import cn.deepseek.rumian.logic.SleepSchedulePolicy;
import cn.deepseek.rumian.logic.SleepWindow;

/** M1 计划闹钟：BED/WAKE 精确闹钟 + 睡前 15/5 分钟预告闹钟。 */
public final class PlanScheduler {

    public static final String ACTION_BED = "cn.deepseek.rumian.PLAN_BED";
    public static final String ACTION_WAKE = "cn.deepseek.rumian.PLAN_WAKE";
    public static final String ACTION_REMIND_15 = "cn.deepseek.rumian.PLAN_REMIND_15";
    public static final String ACTION_REMIND_5 = "cn.deepseek.rumian.PLAN_REMIND_5";
    private static final int RC_BED = 710;
    private static final int RC_WAKE = 711;
    private static final int RC_REMIND_15 = 712;
    private static final int RC_REMIND_5 = 713;

    private PlanScheduler() {}

    public static void reschedule(Context c) {
        cancel(c);
        if (!cn.deepseek.rumian.core.PlanEngine.isEnabled(c)) return;
        SleepPlanDao.Row plan = new SleepPlanDao(c).defaultPlan();
        if (plan == null) return;
        long now = System.currentTimeMillis();
        ZoneId z = ZoneId.systemDefault();
        SleepWindow current = SleepSchedulePolicy.currentWindow(
                plan.bedMin, plan.wakeMin, plan.daysMask,
                Prefs.weekendEnabled(c), Prefs.weekendStartMin(c), Prefs.weekendEndMin(c),
                Prefs.skipDate(c), Prefs.delayDate(c), Prefs.delayMin(c), now, z);
        if (!"ACTIVE".equals(plan.status)) {
            if ("PAUSED".equals(plan.status) && current != null) {
                try {
                    cn.deepseek.rumian.data.PlanLockOperationDao.Row op =
                            new cn.deepseek.rumian.data.PlanLockOperationDao(c)
                                    .get(plan.id, current.sleepDate);
                    if (op != null && (cn.deepseek.rumian.data.PlanLockOperationDao.STATE_STARTING
                            .equals(op.state)
                            || cn.deepseek.rumian.data.PlanLockOperationDao.STATE_ACTIVE
                            .equals(op.state))) {
                        set(c, current.endTs, ACTION_WAKE, RC_WAKE, current.sleepDate);
                    }
                } catch (Throwable ignored) {}
            }
            return;
        }
        if (current != null) {
            set(c, current.endTs, ACTION_WAKE, RC_WAKE, current.sleepDate);
            if (cn.deepseek.rumian.core.PlanSuppressionStore.isSuppressed(c, current.sleepDate)) {
                SleepWindow nextAfter = SleepSchedulePolicy.nextWindow(
                        plan.bedMin, plan.wakeMin, plan.daysMask,
                        Prefs.weekendEnabled(c), Prefs.weekendStartMin(c), Prefs.weekendEndMin(c),
                        Prefs.skipDate(c), Prefs.delayDate(c), Prefs.delayMin(c),
                        current.endTs + 1000L, z);
                if (nextAfter != null) {
                    set(c, nextAfter.startTs, ACTION_BED, RC_BED, nextAfter.sleepDate);
                }
            }
            return;
        }
        SleepWindow next = SleepSchedulePolicy.nextWindow(
                plan.bedMin, plan.wakeMin, plan.daysMask,
                Prefs.weekendEnabled(c), Prefs.weekendStartMin(c), Prefs.weekendEndMin(c),
                Prefs.skipDate(c), Prefs.delayDate(c), Prefs.delayMin(c), now, z);
        if (next == null) return;
        set(c, next.startTs, ACTION_BED, RC_BED, next.sleepDate);
        set(c, next.endTs, ACTION_WAKE, RC_WAKE, next.sleepDate);
        if (Prefs.preRemind(c) && (Prefs.overlay(c) || Prefs.strict(c))) {
            long r15 = next.startTs - 15 * 60_000L;
            long r5 = next.startTs - 5 * 60_000L;
            if (r15 > now) set(c, r15, ACTION_REMIND_15, RC_REMIND_15, next.sleepDate);
            if (r5 > now) set(c, r5, ACTION_REMIND_5, RC_REMIND_5, next.sleepDate);
        }
    }

    public static void cancel(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        am.cancel(pi(c, ACTION_BED, RC_BED));
        am.cancel(pi(c, ACTION_WAKE, RC_WAKE));
        am.cancel(pi(c, ACTION_REMIND_15, RC_REMIND_15));
        am.cancel(pi(c, ACTION_REMIND_5, RC_REMIND_5));
    }

    /** 前台服务拉起失败时安排一次短延迟补救闹钟，避免只能等 5 分钟保活对齐。 */
    public static void scheduleRetryBed(Context c, long delayMs) {
        long at = System.currentTimeMillis() + Math.max(5_000L, delayMs);
        set(c, at, ACTION_BED, RC_BED, "RETRY");
    }

    private static void set(Context c, long at, String action, int rc, String sleepDate) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent p = pi(c, action, rc);
        boolean criticalNode = ACTION_BED.equals(action) || ACTION_WAKE.equals(action);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
            } else if (criticalNode) {
                PendingIntent showPi = PendingIntent.getActivity(
                        c, 700, new Intent(c, MainActivity.class),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, showPi), p);
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
            }
            android.util.Log.i("NightOrder", "EVENT=PLAN_ALARM_SET action=" + action
                    + " critical=" + criticalNode + " at=" + at + " date=" + sleepDate);
        } catch (Throwable t) {
            try { am.set(AlarmManager.RTC_WAKEUP, at, p); } catch (Throwable ignored) {}
            android.util.Log.e("NightOrder", "EVENT=PLAN_ALARM_SET_FAIL action=" + action, t);
        }
    }

    private static PendingIntent pi(Context c, String action, int rc) {
        Intent i = new Intent(c, PlanAlarmReceiver.class).setAction(action);
        return PendingIntent.getBroadcast(c, rc, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
