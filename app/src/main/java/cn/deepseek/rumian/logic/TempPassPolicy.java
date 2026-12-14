package cn.deepseek.rumian.logic;

/**
 * 夜间临时放行（应急救急）策略：
 * - 每晚可用次数可调，默认 1 次，最高不超过 3 次（0 表示关闭）；
 * - 单次时长上限可调，默认 5 分钟，最高不超过 20 分钟；
 * - 不扣减月度强制解锁额度，倒计时结束后自动恢复锁机守护。
 */
public final class TempPassPolicy {

    public static final int MIN_LIMIT_PER_NIGHT = 0;
    public static final int DEFAULT_LIMIT_PER_NIGHT = 1;
    public static final int MAX_LIMIT_PER_NIGHT = 3;

    public static final int MIN_DURATION_MIN = 1;
    public static final int DEFAULT_DURATION_MIN = 5;
    public static final int MAX_DURATION_MIN = 20;

    public static final long DEFAULT_DURATION_MS = DEFAULT_DURATION_MIN * 60_000L;
    public static final long MAX_DURATION_MS = MAX_DURATION_MIN * 60_000L;

    private TempPassPolicy() {}

    public static int clampLimit(int limit) {
        return Math.max(MIN_LIMIT_PER_NIGHT, Math.min(MAX_LIMIT_PER_NIGHT, limit));
    }

    public static int clampDurationMin(int minutes) {
        return Math.max(MIN_DURATION_MIN, Math.min(MAX_DURATION_MIN, minutes));
    }

    public static long clampDurationMs(long ms) {
        return Math.max(1000L, Math.min(MAX_DURATION_MS, ms));
    }

    public static boolean isActive(long nowMs, long activeUntilMs) {
        return activeUntilMs > nowMs;
    }

    public static long remainingMs(long nowMs, long activeUntilMs) {
        return Math.max(0L, activeUntilMs - nowMs);
    }

    public static int usedCountForNight(String nightDate, String storedNightDate, int storedCount) {
        if (nightDate == null || nightDate.isEmpty() || !nightDate.equals(storedNightDate)) {
            return 0;
        }
        return Math.max(0, storedCount);
    }

    public static int remainingCount(String nightDate, String storedNightDate,
                                     int storedCount, int limitPerNight) {
        int limit = clampLimit(limitPerNight);
        int used = usedCountForNight(nightDate, storedNightDate, storedCount);
        return Math.max(0, limit - used);
    }

    public static boolean canUse(String nightDate, String storedNightDate,
                                 int storedCount, int limitPerNight,
                                 long nowMs, long activeUntilMs) {
        if (nightDate == null || nightDate.isEmpty()) return false;
        if (isActive(nowMs, activeUntilMs)) return false;
        return remainingCount(nightDate, storedNightDate, storedCount, limitPerNight) > 0;
    }

    /** 兼容旧版默认（每晚 1 次）调用签名。 */
    public static boolean canUse(String nightDate, String usedNightDate,
                                 long nowMs, long activeUntilMs) {
        int used = (nightDate != null && !nightDate.isEmpty() && nightDate.equals(usedNightDate)) ? 1 : 0;
        return canUse(nightDate, usedNightDate, used, DEFAULT_LIMIT_PER_NIGHT, nowMs, activeUntilMs);
    }
}
