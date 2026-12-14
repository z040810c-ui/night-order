package cn.deepseek.rumian.logic;

/**
 * 启动实例识别（v4 §7.1，纯 Java 可单测）。
 *
 * 优先级：BOOT_COUNT（可读时权威）→ elapsedRealtime 单调性 → 墙钟/elapsed 一致性；
 * 全部不可判定时返回 UNVERIFIED（调用方按"新实例"保守处理，禁止复用旧 elapsed）。
 */
public final class BootIdentityPolicy {

    public enum Identity { SAME_BOOT, NEW_BOOT, UNVERIFIED }

    public static final long ELAPSED_RESET_THRESHOLD_MS = 5_000L;
    public static final long CONSISTENCY_TOLERANCE_MS = 600_000L;   // 10 分钟
    public static final long WALL_ROLLBACK_TOLERANCE_MS = 120_000L; // 2 分钟
    public static final long LONG_UPTIME_MS = 24L * 3600_000L;
    public static final long LONG_WALL_MS = 6L * 3600_000L;

    public static final class Inputs {
        public boolean bootCountAvailable;
        public int lastBootCount;
        public int nowBootCount;
        public long lastElapsed;
        public long nowElapsed;
        public long lastWall;
        public long nowWall;
    }

    public static final class Result {
        public Identity identity;
        public String anomaly;      // null 表示无异常
        public String reason;       // 判定依据，供审计

        @Override public String toString() {
            return identity + " anomaly=" + anomaly + " reason=" + reason;
        }
    }

    private BootIdentityPolicy() {}

    public static Result decide(Inputs in) {
        Result r = new Result();

        if (in.bootCountAvailable && in.lastBootCount >= 0 && in.nowBootCount >= 0) {
            if (in.nowBootCount != in.lastBootCount) {
                r.identity = Identity.NEW_BOOT;
                r.reason = "boot_count_changed " + in.lastBootCount + "->" + in.nowBootCount;
                return r;
            }
            if (in.lastElapsed > 0 && in.nowElapsed < in.lastElapsed - ELAPSED_RESET_THRESHOLD_MS) {
                r.identity = Identity.UNVERIFIED;
                r.anomaly = "BOOTCOUNT_ELAPSED_CONFLICT";
                r.reason = "boot_count same but elapsed reset";
                return r;
            }
            r.identity = Identity.SAME_BOOT;
            r.reason = "boot_count_same";
            return r;
        }

        // BOOT_COUNT 不可读：只能靠 elapsed + 墙钟推断
        if (in.lastElapsed <= 0 && in.lastWall <= 0) {
            r.identity = Identity.UNVERIFIED;
            r.reason = "no_history";
            return r;
        }
        if (in.lastElapsed > 0 && in.nowElapsed < in.lastElapsed - ELAPSED_RESET_THRESHOLD_MS) {
            r.identity = Identity.NEW_BOOT;
            r.reason = "elapsed_reset";
            return r;
        }

        long wallDelta = in.nowWall - in.lastWall;
        long elapsedDelta = in.nowElapsed - in.lastElapsed;

        if (in.lastElapsed > 0 && elapsedDelta > LONG_UPTIME_MS) {
            r.identity = Identity.UNVERIFIED;
            r.anomaly = "LONG_UPTIME_AMBIGUOUS";
            r.reason = "elapsedDelta=" + elapsedDelta;
            return r;
        }
        if (wallDelta > LONG_WALL_MS && elapsedDelta >= 0 && elapsedDelta < wallDelta / 2) {
            r.identity = Identity.UNVERIFIED;
            r.anomaly = "WALL_ELAPSED_MISMATCH";
            r.reason = "wallDelta=" + wallDelta + " elapsedDelta=" + elapsedDelta;
            return r;
        }
        if (wallDelta < -WALL_ROLLBACK_TOLERANCE_MS) {
            r.identity = Identity.UNVERIFIED;
            r.anomaly = "WALL_ROLLBACK";
            r.reason = "wallDelta=" + wallDelta;
            return r;
        }
        if (Math.abs(wallDelta - elapsedDelta) <= CONSISTENCY_TOLERANCE_MS) {
            r.identity = Identity.SAME_BOOT;
            r.reason = "wall_elapsed_consistent";
            return r;
        }
        r.identity = Identity.UNVERIFIED;
        r.anomaly = "INCONSISTENT";
        r.reason = "wallDelta=" + wallDelta + " elapsedDelta=" + elapsedDelta;
        return r;
    }
}
