package cn.deepseek.rumian.logic;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * 睡眠窗口计算（纯逻辑，阶段二 M0）。
 *
 * 规则：
 * - sleepDate = 计划入睡日（本地日期）；
 * - bed_min/wake_min 为本地墙钟分钟；
 * - bed < wake 为同日窗口，bed > wake 为跨午夜窗口；bed == wake 非法；
 * - 当前窗口取“包含 now 的 D 日窗口”或“D-1 日跨午夜窗口”；
 * - 时间计算使用 java.time，不使用毫秒硬加，避免 DST 错误。
 */
public final class SleepWindow {

    public final String sleepDate;      // yyyy-MM-dd
    public final long startTs;
    public final long endTs;
    public final long durationMs;
    public final boolean crossMidnight;

    private SleepWindow(String sleepDate, long startTs, long endTs, boolean cross) {
        this.sleepDate = sleepDate;
        this.startTs = startTs;
        this.endTs = endTs;
        this.durationMs = endTs - startTs;
        this.crossMidnight = cross;
    }

    public static SleepWindow create(String sleepDate, long startTs, long endTs, boolean cross) {
        if (sleepDate == null || endTs <= startTs) return null;
        return new SleepWindow(sleepDate, startTs, endTs, cross);
    }

    public boolean contains(long ts) { return ts >= startTs && ts < endTs; }

    public static boolean valid(int bedMin, int wakeMin) {
        return bedMin >= 0 && bedMin < 1440 && wakeMin >= 0 && wakeMin < 1440 && bedMin != wakeMin;
    }

    /** 指定 sleepDate 的窗口。 */
    public static SleepWindow forDate(int bedMin, int wakeMin, LocalDate date, ZoneId zone) {
        if (!valid(bedMin, wakeMin)) return null;
        LocalDateTime bed = LocalDateTime.of(date, LocalTime.of(bedMin / 60, bedMin % 60));
        int durationMin = (wakeMin - bedMin + 1440) % 1440;
        if (durationMin == 0) return null;
        boolean cross = bedMin > wakeMin;
        ZonedDateTime start = resolveLocal(bed, zone);
        ZonedDateTime end = resolveLocal(bed.plusMinutes(durationMin), zone);
        return new SleepWindow(date.toString(), start.toInstant().toEpochMilli(),
                end.toInstant().toEpochMilli(), cross);
    }

    /** 包含 now 的窗口；先查 D 日，再查 D-1 跨午夜。无则 null。 */
    public static SleepWindow current(int bedMin, int wakeMin, long nowMs, ZoneId zone) {
        Instant now = Instant.ofEpochMilli(nowMs);
        LocalDate today = now.atZone(zone).toLocalDate();
        SleepWindow todayW = forDate(bedMin, wakeMin, today, zone);
        if (todayW != null && todayW.contains(nowMs)) return todayW;
        SleepWindow prevW = forDate(bedMin, wakeMin, today.minusDays(1), zone);
        if (prevW != null && prevW.contains(nowMs)) return prevW;
        return null;
    }

    /** 严格在 now 之后的下一个窗口。 */
    public static SleepWindow next(int bedMin, int wakeMin, long nowMs, ZoneId zone) {
        Instant now = Instant.ofEpochMilli(nowMs);
        LocalDate today = now.atZone(zone).toLocalDate();
        SleepWindow todayW = forDate(bedMin, wakeMin, today, zone);
        if (todayW != null && todayW.startTs > nowMs) return todayW;
        SleepWindow tomorrow = forDate(bedMin, wakeMin, today.plusDays(1), zone);
        if (tomorrow != null) return tomorrow;
        return forDate(bedMin, wakeMin, today.plusDays(2), zone);
    }

    /**
     * DST 处理（显式）：
     * - GAP：本地时间不存在 → java.time 自动前移；
     * - OVERLAP：本地时间重复 → 取较早 offset（atZone 的默认解析行为，文档锁定）。
     * 调用方可通过返回的绝对时间戳做覆盖计算。
     */
    private static ZonedDateTime resolveLocal(LocalDateTime local, ZoneId zone) {
        return local.atZone(zone);
    }

    @Override public String toString() {
        return "SleepWindow{" + sleepDate + " [" + startTs + "," + endTs + ") cross=" + crossMidnight + "}";
    }
}
