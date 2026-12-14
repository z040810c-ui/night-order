package cn.deepseek.rumian.logic;

/**
 * 额度月份推进策略（v4 §6.2，纯 Java 可单测）。
 *
 * 规则要点：
 * - 月份只进不退；倒退/同启动实例内跳变 → 沿用最后确认月份（不获得新额度）；
 * - 正常跨月（含长期未启动跨多个月）→ 进入当前月份额度；
 * - 重启后无法用 elapsed 校验时，仅按墙钟前进合理性判断，并标记 UNVERIFIED_ADVANCE。
 */
public final class QuotaPolicy {

    public static final long ROLLBACK_TOLERANCE_MS = 120_000L;   // 2 分钟
    public static final long JUMP_TOLERANCE_MS = 600_000L;       // 10 分钟

    public enum Kind { SAME_MONTH, ADVANCE, ANOMALY_KEEP_LAST }

    public static final class Inputs {
        public String lastConfirmedMonth;
        public long lastConfirmedWall;
        public long lastConfirmedElapsed;
        public String nowMonth;
        public long nowWall;
        public long nowElapsed;
        public boolean sameBoot;              // 由 BootIdentityPolicy 给出（SAME 才为 true）
        public boolean bootIdentityUnverified;
        public long rollbackToleranceMs = ROLLBACK_TOLERANCE_MS;
        public long jumpToleranceMs = JUMP_TOLERANCE_MS;
    }

    public static final class Decision {
        public Kind kind;
        public String effectiveMonth;
        public String anomaly;      // null 表示无异常
        public String note;         // 说明（写入审计/统计）

        @Override public String toString() {
            return kind + " effective=" + effectiveMonth + " anomaly=" + anomaly + " note=" + note;
        }
    }

    private QuotaPolicy() {}

    public static Decision decide(Inputs in) {
        Decision d = new Decision();
        if (in.lastConfirmedMonth == null || !MonthKey.isValid(in.lastConfirmedMonth)) {
            d.kind = Kind.ADVANCE;
            d.effectiveMonth = in.nowMonth;
            d.note = "first_run_initialize";
            return d;
        }
        int monthsDelta = MonthKey.monthsBetween(in.lastConfirmedMonth, in.nowMonth);
        long wallDelta = in.nowWall - in.lastConfirmedWall;
        long elapsedDelta = in.nowElapsed - in.lastConfirmedElapsed;

        if (monthsDelta < 0) {
            d.kind = Kind.ANOMALY_KEEP_LAST;
            d.effectiveMonth = in.lastConfirmedMonth;
            d.anomaly = "MONTH_ROLLBACK";
            d.note = "monthsDelta=" + monthsDelta;
            return d;
        }
        if (monthsDelta == 0) {
            d.kind = Kind.SAME_MONTH;
            d.effectiveMonth = in.lastConfirmedMonth;
            return d;
        }

        // 前进：先排除墙钟倒退
        if (wallDelta < -in.rollbackToleranceMs) {
            d.kind = Kind.ANOMALY_KEEP_LAST;
            d.effectiveMonth = in.lastConfirmedMonth;
            d.anomaly = "WALL_ROLLBACK_ADVANCE_CLAIM";
            d.note = "wallDelta=" + wallDelta;
            return d;
        }

        if (in.sameBoot) {
            if (elapsedDelta < 0) {
                d.kind = Kind.ANOMALY_KEEP_LAST;
                d.effectiveMonth = in.lastConfirmedMonth;
                d.anomaly = "ELAPSED_BACKWARD";
                d.note = "elapsedDelta=" + elapsedDelta;
                return d;
            }
            if (Math.abs(wallDelta - elapsedDelta) > in.jumpToleranceMs) {
                d.kind = Kind.ANOMALY_KEEP_LAST;
                d.effectiveMonth = in.lastConfirmedMonth;
                d.anomaly = "MONTH_JUMP_SAME_BOOT";
                d.note = "wallDelta=" + wallDelta + " elapsedDelta=" + elapsedDelta;
                return d;
            }
        }

        // 正常前进（跨 1 个月或跨多个月、长期未启动）
        d.kind = Kind.ADVANCE;
        d.effectiveMonth = in.nowMonth;
        if (in.bootIdentityUnverified) {
            d.anomaly = "UNVERIFIED_ADVANCE";
            d.note = "boot identity unverified; wall-based advance accepted";
        } else if (monthsDelta > 1) {
            d.note = "long_gap_months=" + monthsDelta;
        } else {
            d.note = "normal_advance";
        }
        return d;
    }
}
