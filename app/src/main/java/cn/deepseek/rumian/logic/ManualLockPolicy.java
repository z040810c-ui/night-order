package cn.deepseek.rumian.logic;

/**
 * 手动锁定任务生命周期（v4 §7.3，纯 Java 可单测）。
 *
 * 核心规则：
 * - 同一启动实例：用 elapsedRealtime 计算剩余，墙钟回拨/前跳都不改变锁定时长；
 * - 新启动实例/无法确认：墙钟 + saved_remaining 双约束，墙钟回退不得延长任务；
 * - 连续重启 + 墙钟异常达阈值 → TERMINATE(CLOCK_ANOMALY)，走自动解锁语义；
 * - saved_remaining 缺失只允许兜底一次，再次缺失 → 终止，避免反复重置。
 */
public final class ManualLockPolicy {

    public static final long MAX_TASK_LIFETIME_MS = 12L * 3600_000L;
    public static final long CLOCK_BACK_TOLERANCE_MS = 120_000L;
    public static final long FORWARD_JUMP_THRESHOLD_MS = 600_000L;
    public static final long FORWARD_MIN_KEEP_MS = 300_000L;
    public static final int MAX_ANOMALY_BEFORE_TERMINATE = 2;
    public static final int MAX_BOOT_RECOVERY_BEFORE_TERMINATE = 2;

    public static final class State {
        public long createdWall;
        public long durationMs;
        public long startElapsed;
        public long endWall;
        public long savedRemainingMs;      // <0 表示不可用
        public boolean lifetimeRecovered;
        public int anomalyCount;
        public int bootRecoveryCount;
    }

    public static final class Decision {
        public long remainingMs;
        public boolean expire;             // 正常到期（不扣额度）
        public boolean terminate;          // 异常终止（不扣额度，审计）
        public String anomaly;             // null 表示无异常
        public String reason;
        public long newSavedRemainingMs;
        public int newAnomalyCount;
        public int newBootRecoveryCount;
        public boolean newLifetimeRecovered;
        public boolean persist;

        @Override public String toString() {
            return "rem=" + remainingMs + " expire=" + expire + " terminate=" + terminate
                    + " anomaly=" + anomaly + " reason=" + reason;
        }
    }

    private ManualLockPolicy() {}

    /**
     * @param sameBoot 是否确认同一启动实例
     * @param newBoot  是否确认新启动实例（sameBoot=false 时用于区分 UNVERIFIED）
     */
    public static Decision decide(State s, long nowWall, long nowElapsed, boolean sameBoot, boolean newBoot) {
        Decision d = new Decision();
        d.newAnomalyCount = s.anomalyCount;
        d.newBootRecoveryCount = s.bootRecoveryCount;
        d.newLifetimeRecovered = s.lifetimeRecovered;
        if (s.durationMs <= 0 || s.createdWall <= 0) {
            d.remainingMs = 0;
            d.expire = true;
            d.reason = "no_task";
            return d;
        }
        long duration = Math.min(s.durationMs, MAX_TASK_LIFETIME_MS);

        if (sameBoot) {
            long used = Math.max(0, nowElapsed - s.startElapsed);
            long rem = duration - used;
            d.remainingMs = clamp(rem, 0, duration);
            if (d.remainingMs <= 0) d.expire = true;
            d.newSavedRemainingMs = d.remainingMs;
            d.persist = d.remainingMs > 0;
            d.reason = "same_boot_elapsed";
            return d;
        }

        // 新实例 / UNVERIFIED：墙钟 + saved_remaining
        d.newBootRecoveryCount = s.bootRecoveryCount + (newBoot ? 1 : 0);
        long wallRem = s.endWall - nowWall;
        boolean clockBack = nowWall < s.createdWall - CLOCK_BACK_TOLERANCE_MS;
        boolean forwardJump = (nowWall - s.endWall) > FORWARD_JUMP_THRESHOLD_MS;
        boolean savedAvailable = s.savedRemainingMs >= 0;

        long rem;
        if (clockBack) {
            d.newAnomalyCount += 1;
            d.anomaly = "BOOT_CLOCK_BACK";
            rem = savedAvailable ? Math.min(s.savedRemainingMs, duration) : duration;
            if (d.newAnomalyCount >= MAX_ANOMALY_BEFORE_TERMINATE) {
                d.terminate = true;
                d.remainingMs = 0;
                d.newSavedRemainingMs = 0;
                d.persist = true;
                d.reason = "CLOCK_ANOMALY";
                return d;
            }
        } else if (forwardJump) {
            d.newAnomalyCount += 1;
            d.anomaly = "BOOT_CLOCK_FORWARD";
            long floor = savedAvailable ? Math.min(s.savedRemainingMs, FORWARD_MIN_KEEP_MS) : FORWARD_MIN_KEEP_MS;
            rem = Math.max(wallRem, floor);
        } else {
            rem = wallRem;
        }

        if (!savedAvailable) {
            if (s.lifetimeRecovered) {
                d.terminate = true;
                d.remainingMs = 0;
                d.newSavedRemainingMs = 0;
                d.persist = true;
                d.reason = "LIFETIME_RECOVER_USED";
                return d;
            }
            d.newLifetimeRecovered = true;
        }

        d.remainingMs = clamp(rem, 0, duration);
        if (d.remainingMs <= 0) d.expire = true;
        if (d.newBootRecoveryCount >= MAX_BOOT_RECOVERY_BEFORE_TERMINATE
                && d.anomaly != null && !d.terminate) {
            d.terminate = true;
            d.remainingMs = 0;
            d.newSavedRemainingMs = 0;
            d.persist = true;
            d.reason = "REPEATED_REBOOT_ANOMALY";
            return d;
        }
        d.newSavedRemainingMs = d.remainingMs;
        d.persist = true;
        d.reason = clockBack ? "boot_wall_back" : forwardJump ? "boot_wall_forward" : "boot_wall";
        return d;
    }

    /**
     * 仅计算剩余时间（不修改异常/重启计数）。
     * 用于 tick/显示：异常计数只在进程启动的 reconcile 中推进一次，避免每次 tick 重复累计。
     */
    public static Decision remaining(State s, long nowWall, long nowElapsed, boolean sameBoot) {
        Decision d = new Decision();
        d.newAnomalyCount = s.anomalyCount;
        d.newBootRecoveryCount = s.bootRecoveryCount;
        d.newLifetimeRecovered = s.lifetimeRecovered;
        if (s.durationMs <= 0 || s.createdWall <= 0) {
            d.remainingMs = 0;
            d.expire = true;
            d.reason = "no_task";
            return d;
        }
        long duration = Math.min(s.durationMs, MAX_TASK_LIFETIME_MS);
        if (sameBoot) {
            long used = Math.max(0, nowElapsed - s.startElapsed);
            d.remainingMs = clamp(duration - used, 0, duration);
            d.expire = d.remainingMs <= 0;
            d.reason = "same_boot_elapsed";
            return d;
        }
        long wallRem = s.endWall - nowWall;
        boolean savedAvailable = s.savedRemainingMs >= 0;
        if (nowWall < s.createdWall - CLOCK_BACK_TOLERANCE_MS) {
            d.remainingMs = clamp(savedAvailable ? Math.min(s.savedRemainingMs, duration) : duration,
                    0, duration);
            d.anomaly = "BOOT_CLOCK_BACK";
            d.reason = "boot_wall_back";
        } else if ((nowWall - s.endWall) > FORWARD_JUMP_THRESHOLD_MS) {
            long floor = savedAvailable ? Math.min(s.savedRemainingMs, FORWARD_MIN_KEEP_MS)
                    : FORWARD_MIN_KEEP_MS;
            d.remainingMs = clamp(Math.max(wallRem, floor), 0, duration);
            d.anomaly = "BOOT_CLOCK_FORWARD";
            d.reason = "boot_wall_forward";
        } else {
            d.remainingMs = clamp(wallRem, 0, duration);
            d.reason = "boot_wall";
        }
        d.expire = d.remainingMs <= 0;
        return d;
    }

    public static long clamp(long v, long min, long max) {
        return Math.max(min, Math.min(max, v));
    }
}
