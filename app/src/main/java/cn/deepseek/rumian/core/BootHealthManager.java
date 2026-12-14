package cn.deepseek.rumian.core;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import cn.deepseek.rumian.HealthProbeReceiver;
import cn.deepseek.rumian.LockService;
import cn.deepseek.rumian.data.AuditDao;
import cn.deepseek.rumian.logic.HealthSchedule;

/**
 * D5 开机健康检查编排（v4 §8 / §10）。
 *
 * 检查点 +20/80/170/260/320s；每点失败最多重启服务 1 次并 5s 后重探；整轮重启 ≤4 次；
 * 最终点仍不健康 → fail-safe（清运行时锁、停服务、审计、通知；不建请求、不扣额度；DB 不可用也执行）。
 */
public final class BootHealthManager {

    public static final String ACTION_CHECK = "cn.deepseek.rumian.HEALTH_CHECK";
    public static final String EXTRA_INDEX = "index";
    public static final String EXTRA_FAST = "fast";

    private static final String SP = "rumian_prefs";
    private static final String K_EPOCH = "health_boot_epoch";
    private static final String K_DONE = "health_done";
    private static final String K_RESTARTS = "health_restarts";
    private static final String K_ATTEMPTS = "health_attempts";
    private static final String K_LAST = "health_last";

    private BootHealthManager() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    public static void schedule(Context c) {
        scheduleAt(c, HealthSchedule.delays());
    }

    /** 仅 debug 自动化：2/4/6/8/10 秒快速检查。 */
    public static void scheduleForTest(Context c) {
        scheduleAt(c, new int[]{2, 4, 6, 8, 10});
    }

    private static void scheduleAt(Context c, int[] delays) {
        try {
            if (RecoveryManager.isRecoveryInProgress(c)) return;
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            String token = BootSessionManager.sparkToken(c);
            sp(c).edit()
                    .putString(K_EPOCH, token)
                    .putBoolean(K_DONE, false)
                    .putBoolean("health_failsafe_done", false)
                    .putInt(K_RESTARTS, 0)
                    .putInt(K_ATTEMPTS, 0)
                    .commit();
            long base = SystemClock.elapsedRealtime();
            for (int i = 0; i < delays.length; i++) {
                Intent intent = new Intent(c, HealthProbeReceiver.class)
                        .setAction(ACTION_CHECK)
                        .putExtra(EXTRA_INDEX, i);
                int flags = PendingIntent.FLAG_UPDATE_CURRENT
                        | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
                PendingIntent pi = PendingIntent.getBroadcast(c, 1000 + i, intent, flags);
                am.cancel(pi);
                try {
                    am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                            base + delays[i] * 1000L, pi);
                } catch (Throwable t) {
                    am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, base + delays[i] * 1000L, pi);
                }
            }
            RecoveryLog.write(c, "HEALTH", "scheduled " + delays.length + " checkpoints token=" + token);
        } catch (Throwable t) {
            Log.e("rumian", "health schedule failed", t);
            RecoveryLog.write(c, "HEALTH", "schedule failed: " + t);
        }
    }

    public static void cancel(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            for (int i = 0; i < HealthSchedule.DELAYS_SECONDS.length; i++) {
                Intent intent = new Intent(c, HealthProbeReceiver.class).setAction(ACTION_CHECK);
                int flags = PendingIntent.FLAG_UPDATE_CURRENT
                        | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
                PendingIntent pi = PendingIntent.getBroadcast(c, 1000 + i, intent, flags);
                am.cancel(pi);
            }
        } catch (Throwable ignored) {}
    }

    public static boolean isDone(Context c) {
        return sp(c).getBoolean(K_DONE, false);
    }

    public static String lastResult(Context c) {
        return sp(c).getString(K_LAST, "");
    }

    /** 由 HealthProbeReceiver 调用（后台线程）。 */
    public static void onCheckpoint(Context c, int index) {
        Context app = c.getApplicationContext();
        if (RecoveryManager.isRecoveryInProgress(app)) {
            RecoveryLog.write(app, "HEALTH", "skip checkpoint " + index + " (recovery in progress)");
            return;
        }
        if (isDone(app)) return;

        boolean finalCheck = index >= HealthSchedule.FINAL_INDEX;
        HealthProbe.Result r = HealthProbe.check(app);
        int attempts = sp(app).getInt(K_ATTEMPTS, 0) + 1;
        sp(app).edit().putInt(K_ATTEMPTS, attempts).commit();

        if (!r.healthy()) {
            int restarts = sp(app).getInt(K_RESTARTS, 0);
            if (restarts < HealthSchedule.MAX_RESTARTS) {
                LockService.start(app);   // 一次服务重启尝试
                sp(app).edit().putInt(K_RESTARTS, restarts + 1).commit();
                try { Thread.sleep(HealthSchedule.RETRY_DELAY_SECONDS * 1000L); }
                catch (InterruptedException ignored) {}
                r = HealthProbe.check(app);
                RecoveryLog.write(app, "HEALTH", "checkpoint " + index + " restarted service, retry=" + r);
            }
        }

        sp(app).edit().putString(K_LAST,
                "checkpoint=" + index + " " + r + " attempts=" + attempts).commit();
        audit(app, "HEALTH_CHECK", "checkpoint=" + index + " ok=" + r.healthy() + " " + r);

        if (finalCheck) {
            if (r.healthy()) {
                sp(app).edit().putBoolean(K_DONE, true).commit();
                audit(app, "HEALTH_OK", "all checkpoints passed; " + r);
                RecoveryLog.write(app, "HEALTH", "OK final=" + r);
            } else {
                failSafe(app, "final_check_unhealthy " + r);
            }
        }
    }

    /** fail-safe：多次检查与重启尝试后仍不健康时执行（D5=A）。 */
    public static void failSafe(Context c, String reason) {
        synchronized (RecoveryGate.LOCK) {
            failSafeInner(c, reason);
        }
    }

    private static void failSafeInner(Context c, String reason) {
        Context app = c.getApplicationContext();
        try {
            // M0：计划引擎开启时，先建立窗口抑制并撤销 PLAN 授权，再清理 runtime。
            if (PlanEngine.isEnabled(app)) {
                try {
                    cn.deepseek.rumian.data.PlanRuntimeDao rt =
                            new cn.deepseek.rumian.data.PlanRuntimeDao(app);
                    cn.deepseek.rumian.data.PlanRuntimeDao.Row row = rt.get();
                    if (row != null && row.sleepDate != null && row.planId > 0) {
                        PlanSuppressionStore.suppress(app, row.sleepDate, "HEALTH_FAILSAFE",
                                System.currentTimeMillis());
                        try {
                            cn.deepseek.rumian.data.SleepRecordDao recDao =
                                    new cn.deepseek.rumian.data.SleepRecordDao(app);
                            long bed = row.plannedBedTs == null ? System.currentTimeMillis() : row.plannedBedTs;
                            long wake = row.plannedWakeTs == null ? bed + 1 : row.plannedWakeTs;
                            recDao.ensure(row.planId, row.sleepDate, bed, wake,
                                    System.currentTimeMillis());
                            recDao.markAnomaly(row.planId, row.sleepDate,
                                    "HEALTH_FAILSAFE", System.currentTimeMillis());
                        } catch (Throwable ignored) {}
                        PlanLockCoordinator.revokeForWindow(app, row.planId, row.sleepDate,
                                "HEALTH_FAILSAFE", "HEALTH_FAILSAFE");
                    }
                } catch (Throwable ignored) {}
            }
            long sessionId = LockStateStore.sessionId(app);
            boolean cleared = LockStateStore.clearRuntime(app);
            try { LockService.stop(app); } catch (Throwable ignored) {}
            // 关闭所有活动会话（best-effort；DB 不可用也继续）
            try {
                cn.deepseek.rumian.data.LockSessionDao dao = new cn.deepseek.rumian.data.LockSessionDao(app);
                long now = System.currentTimeMillis();
                long active;
                int guard = 0;
                while ((active = dao.findActiveId()) > 0 && guard++ < 10) {
                    dao.endIfActive(active, now, "BOOT_FAILSAFE");
                }
            } catch (Throwable t) {
                RecoveryLog.write(app, "HEALTH", "fail-safe session close failed: " + t);
            }
            sp(app).edit().putBoolean("health_failsafe_done", true)
                    .putBoolean(K_DONE, true).commit();
            audit(app, "BOOT_FAILSAFE", reason + " cleared=" + cleared);
            RecoveryLog.write(app, "HEALTH", "FAILSAFE reason=" + reason + " cleared=" + cleared);
            notifyFailSafe(app);
        } catch (Throwable t) {
            Log.e("rumian", "fail-safe failed", t);
            RecoveryLog.write(app, "HEALTH", "FAILSAFE error: " + t);
        }
    }

    public static void failSafeForTest(Context c) {
        failSafe(c, "debug_triggered");
    }

    private static void audit(Context c, String action, String detail) {
        try {
            new AuditDao(c).append(action, null, detail);
        } catch (Throwable t) {
            RecoveryLog.write(c, "HEALTH", "audit failed(" + action + "): " + t);
        }
    }

    private static void notifyFailSafe(Context c) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            String ch = "rumian_health";
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel(
                        ch, "锁机健康检查", NotificationManager.IMPORTANCE_HIGH));
            }
            Notification n = new Notification.Builder(c, ch)
                    .setContentTitle("锁机未能正常启动")
                    .setContentText("已临时解除本次锁定。请检查悬浮窗/电池/后台权限。")
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setAutoCancel(true)
                    .build();
            nm.notify(2, n);
        } catch (Throwable t) {
            RecoveryLog.write(c, "HEALTH", "notify failed: " + t);
        }
    }
}
