package cn.deepseek.rumian.core;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import cn.deepseek.rumian.data.AuditDao;
import cn.deepseek.rumian.data.LockSessionDao;
import cn.deepseek.rumian.logic.ManualLockPolicy;

/**
 * 手动锁定任务生命周期（v4 §7.3 / 步骤 5）。
 *
 * 同一启动实例：elapsed 权威；新实例：墙钟 + saved_remaining 双约束；
 * 到期/异常终止都走自动解锁语义（清运行时锁、结束会话、不扣额度、写审计）。
 */
public final class ManualLock {

    private static volatile Boolean sameBootCached = null;
    private static volatile Boolean newBootCached = null;
    private static volatile long lastPersistTs = 0L;
    /** 最近一次进程启动 reconcile 的判定（仅用于诊断/测试展示）。 */
    public static volatile ManualLockPolicy.Decision lastReconcile = null;

    private ManualLock() {}

    public static void onProcessStart(Context c, BootSessionManager.Info info) {
        sameBootCached = info != null && info.sameBoot;
        newBootCached = info != null && info.newBoot;
        reconcileOnStart(c);
    }

    public static ManualLockPolicy.State loadState(Context c) {
        ManualLockPolicy.State s = new ManualLockPolicy.State();
        s.createdWall = LockStateStore.createdWall(c);
        s.durationMs = LockStateStore.durationMs(c);
        s.startElapsed = LockStateStore.startElapsed(c);
        s.endWall = LockStateStore.endWall(c);
        s.savedRemainingMs = LockStateStore.savedRemaining(c);
        s.lifetimeRecovered = LockStateStore.lifetimeRecovered(c);
        s.anomalyCount = LockStateStore.anomalyCount(c);
        s.bootRecoveryCount = LockStateStore.bootRecoveryCount(c);
        return s;
    }

    private static boolean sameBoot(Context c) {
        Boolean v = sameBootCached;
        if (v != null) return v;
        String now = BootSessionManager.sparkToken(c);
        String task = LockStateStore.bootTokenOfLock(c);
        return now != null && now.equals(task);
    }

    public static ManualLockPolicy.Decision evaluate(Context c) {
        ManualLockPolicy.State s = loadState(c);
        boolean same = sameBoot(c);
        return ManualLockPolicy.remaining(s, System.currentTimeMillis(),
                SystemClock.elapsedRealtime(), same);
    }

    public static long remainingMs(Context c) {
        if (LockStateStore.durationMs(c) <= 0) return 0L;
        return evaluate(c).remainingMs;
    }

    /** tick 入口：到期/异常终止则清锁；否则回写 saved_remaining（含异常/重启计数）。 */
    public static long checkAndApply(Context c) {
        if (LockStateStore.durationMs(c) <= 0) return 0L;
        // 防御：E1（manual_until）是权威锁态；残留生命周期不得让已解除的锁复活
        if (LockStateStore.manualUntil(c) <= System.currentTimeMillis()) {
            clearStaleTask(c, "checkAndApply");
            return 0L;
        }
        ManualLockPolicy.Decision d = evaluate(c);
        if (d.terminate || d.expire) {
            endTask(c, d);
            return 0L;
        }
        applyCounters(c, d);
        return d.remainingMs;
    }

    public static boolean isActive(Context c) {
        return checkAndApply(c) > 0L;
    }

    public static void persistIfDue(Context c) {
        long now = System.currentTimeMillis();
        if (now - lastPersistTs < 60_000L) return;
        lastPersistTs = now;
        persistNow(c);
    }

    public static void persistNow(Context c) {
        if (LockStateStore.durationMs(c) <= 0) return;
        ManualLockPolicy.Decision d = evaluate(c);
        if (d.expire) return;
        LockStateStore.setSavedRemaining(c, d.remainingMs);
    }

    public static void onClockChanged(Context c) {
        // 同启动实例内 elapsed 权威：只刷新 saved，不改变剩余
        persistNow(c);
    }

    public static void reconcileOnStart(Context c) {
        if (LockStateStore.durationMs(c) <= 0) return;
        // 防御：权威锁已解除（manual_until=0/过期）时，残留生命周期不得恢复锁定
        if (LockStateStore.manualUntil(c) <= System.currentTimeMillis()) {
            clearStaleTask(c, "reconcileOnStart");
            return;
        }
        ManualLockPolicy.State s = loadState(c);
        boolean same = sameBoot(c);
        boolean newBoot = newBootCached != null ? newBootCached
                : (LockStateStore.bootTokenOfLock(c) != null && !same);
        ManualLockPolicy.Decision d = ManualLockPolicy.decide(s, System.currentTimeMillis(),
                SystemClock.elapsedRealtime(), same, newBoot);
        lastReconcile = d;
        if (d.terminate || d.expire) {
            endTask(c, d);
            return;
        }
        applyCounters(c, d);
        new AuditDao(c).append("MANUAL_LOCK_RESUMED", null,
                "rem=" + d.remainingMs + " reason=" + d.reason
                        + " anomaly=" + d.anomaly + " saved=" + LockStateStore.savedRemaining(c));
    }

    private static void applyCounters(Context c, ManualLockPolicy.Decision d) {
        if (d.persist) {
            LockStateStore.setSavedRemaining(c, d.newSavedRemainingMs);
            LockStateStore.setAnomalyCount(c, d.newAnomalyCount);
            LockStateStore.setBootRecoveryCount(c, d.newBootRecoveryCount);
            LockStateStore.setLifetimeRecovered(c, d.newLifetimeRecovered);
        }
    }

    private static void clearStaleTask(Context c, String from) {
        boolean cleared = LockStateStore.clearRuntime(c);
        new AuditDao(c).append("MANUAL_LOCK_STALE_CLEARED", null,
                "from=" + from + " cleared=" + cleared);
        Log.i("rumian", "stale manual lock cleared from " + from);
    }

    /** 到期/异常终止：清运行时锁 + 结束会话 + 审计（不消耗额度）。 */
    private static void endTask(Context c, ManualLockPolicy.Decision d) {
        long sessionId = LockStateStore.sessionId(c);
        String reason = d.terminate ? d.reason : "MANUAL_TIMEOUT";
        boolean cleared = LockStateStore.clearRuntime(c);
        try {
            if (sessionId > 0) {
                new LockSessionDao(c).endIfActive(sessionId, System.currentTimeMillis(), reason);
            }
        } catch (Throwable t) {
            Log.e("rumian", "manual lock session end failed", t);
        }
        new AuditDao(c).append("MANUAL_LOCK_END", null,
                "reason=" + reason + " cleared=" + cleared + " anomaly=" + d.anomaly
                        + " bootRecovery=" + d.newBootRecoveryCount);
        try {
            PlanEngine.onManualLockEnded(c, sessionId, "MANUAL",
                    System.currentTimeMillis(), reason);
        } catch (Throwable ignored) {}
    }
}
