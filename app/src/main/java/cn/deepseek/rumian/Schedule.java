package cn.deepseek.rumian;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.Calendar;

/** 用精确闹钟在时间窗起止点把服务叫醒（兜底，主循环本身也在跑）。 */
public final class Schedule {

    public static final String ACTION_START = "cn.deepseek.rumian.ALARM_START";
    public static final String ACTION_END = "cn.deepseek.rumian.ALARM_END";
    public static final String ACTION_KEEP = "cn.deepseek.rumian.ALARM_KEEP";

    private Schedule() {}

    /** 锁机期间每 5 分钟一次保活，服务被杀也能被拉回来。 */
    public static void scheduleKeepAlive(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent it = new Intent(c, AlarmReceiver.class).setAction(ACTION_KEEP);
        PendingIntent pi = PendingIntent.getBroadcast(c, 300, it,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        long at = System.currentTimeMillis() + 5 * 60_000L;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (Exception e) {
            try { am.set(AlarmManager.RTC_WAKEUP, at, pi); } catch (Exception ignored) {}
        }
    }

    /** 服务被后台强杀或最近任务划卡清理后，在 delayMs 后快速拉回锁机服务。 */
    public static void scheduleFastRespawn(Context c, long delayMs) {
        if (c == null) return;
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent it = new Intent(c, AlarmReceiver.class).setAction(ACTION_KEEP);
        PendingIntent pi = PendingIntent.getBroadcast(c, 301, it,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        long at = System.currentTimeMillis() + Math.max(800L, delayMs);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (Exception e) {
            try { am.set(AlarmManager.RTC_WAKEUP, at, pi); } catch (Exception ignored) {}
        }
    }

    private static long nextAt(int minOfDay) {
        Calendar now = Calendar.getInstance();
        Calendar t = Calendar.getInstance();
        t.set(Calendar.HOUR_OF_DAY, minOfDay / 60);
        t.set(Calendar.MINUTE, minOfDay % 60);
        t.set(Calendar.SECOND, 0);
        t.set(Calendar.MILLISECOND, 0);
        if (!t.after(now)) t.add(Calendar.DAY_OF_YEAR, 1);
        return t.getTimeInMillis();
    }

    public static void schedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        cn.deepseek.rumian.logic.SleepWindow w = cn.deepseek.rumian.logic.SleepSchedulePolicy.nextWindow(
                Prefs.startMin(c), Prefs.endMin(c), Prefs.daysMask(c),
                Prefs.weekendEnabled(c), Prefs.weekendStartMin(c), Prefs.weekendEndMin(c),
                Prefs.skipDate(c), Prefs.delayDate(c), Prefs.delayMin(c),
                System.currentTimeMillis(), java.time.ZoneId.systemDefault());
        long[] times = w != null
                ? new long[]{w.startTs, w.endTs}
                : new long[]{nextAt(Prefs.startMin(c)), nextAt(Prefs.endMin(c))};
        String[] actions = {ACTION_START, ACTION_END};
        for (int i = 0; i < 2; i++) {
            Intent it = new Intent(c, AlarmReceiver.class).setAction(actions[i]);
            PendingIntent pi = PendingIntent.getBroadcast(
                    c, 100 + i, it,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            long at = times[i];
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                } else {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                }
            } catch (Exception e) {
                try { am.set(AlarmManager.RTC_WAKEUP, at, pi); } catch (Exception ignored) {}
            }
        }
    }

    public static void cancel(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        String[] actions = {ACTION_START, ACTION_END};
        for (int i = 0; i < 2; i++) {
            Intent it = new Intent(c, AlarmReceiver.class).setAction(actions[i]);
            PendingIntent pi = PendingIntent.getBroadcast(
                    c, 100 + i, it,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.cancel(pi);
        }
    }
}
