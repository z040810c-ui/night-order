package cn.deepseek.rumian.logic;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * 灵活作息排程纯逻辑：星期掩码（bit0=周一..bit6=周日）、周末独立时段、仅跳过今晚、推迟入睡。
 */
public final class SleepSchedulePolicy {

    public static final int ALL_DAYS_MASK = 127;
    public static final int WEEKDAYS_MASK = 31; // Mon..Fri

    private SleepSchedulePolicy() {}

    public static boolean isDayEnabled(int daysMask, DayOfWeek dow) {
        if (dow == null) return true;
        int bit = 1 << (dow.getValue() - 1);
        return (daysMask & bit) != 0;
    }

    public static int toggleDay(int daysMask, DayOfWeek dow) {
        if (dow == null) return daysMask;
        int bit = 1 << (dow.getValue() - 1);
        int next = daysMask ^ bit;
        return next == 0 ? daysMask : next; // 至少保留 1 天生效
    }

    public static boolean isWeekendSleepNight(DayOfWeek dow) {
        // 周五晚、周六晚属于休息日入眠夜
        return dow == DayOfWeek.FRIDAY || dow == DayOfWeek.SATURDAY;
    }

    /** 计算指定 sleepDate 应生效的 SleepWindow（已综合星期、周末作息、跳过与推迟；不锁则返回 null）。 */
    public static SleepWindow windowForDate(LocalDate sleepDate,
                                            int bedMin, int wakeMin, int daysMask,
                                            boolean weekendOn, int wkBedMin, int wkWakeMin,
                                            String skipDate, String delayDate, int delayMin,
                                            ZoneId zone) {
        if (sleepDate == null) return null;
        String ds = sleepDate.toString();
        if (skipDate != null && skipDate.equals(ds)) return null;
        if (!isDayEnabled(daysMask, sleepDate.getDayOfWeek())) return null;

        boolean useWeekend = weekendOn && isWeekendSleepNight(sleepDate.getDayOfWeek());
        int b = useWeekend ? wkBedMin : bedMin;
        int w = useWeekend ? wkWakeMin : wakeMin;
        SleepWindow base;
        if (useWeekend && b < w && b < 360) {
            // 周五/六晚若把入睡设在零点后（如 00:30–09:00），对应的是次日凌晨入睡、次日早上起床
            SleepWindow shifted = SleepWindow.forDate(b, w, sleepDate.plusDays(1), zone);
            base = shifted == null ? null : SleepWindow.create(ds, shifted.startTs, shifted.endTs, true);
        } else {
            base = SleepWindow.forDate(b, w, sleepDate, zone);
        }
        if (base == null) return null;

        if (delayDate != null && delayDate.equals(ds) && delayMin > 0) {
            long delayedStart = base.startTs + delayMin * 60_000L;
            long minEndGap = 15 * 60_000L;
            if (base.endTs - base.startTs > minEndGap) {
                long cappedStart = Math.min(delayedStart, base.endTs - minEndGap);
                return SleepWindow.create(base.sleepDate, cappedStart, base.endTs,
                        cappedStart > base.startTs ? true : base.crossMidnight);
            }
        }
        return base;
    }

    /** 查找包含 nowMs 的有效窗口（先查今日，再查昨日跨午夜）。 */
    public static SleepWindow currentWindow(int bedMin, int wakeMin, int daysMask,
                                            boolean weekendOn, int wkBedMin, int wkWakeMin,
                                            String skipDate, String delayDate, int delayMin,
                                            long nowMs, ZoneId zone) {
        LocalDate today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate();
        SleepWindow tw = windowForDate(today, bedMin, wakeMin, daysMask,
                weekendOn, wkBedMin, wkWakeMin, skipDate, delayDate, delayMin, zone);
        if (tw != null && tw.contains(nowMs)) return tw;

        SleepWindow pw = windowForDate(today.minusDays(1), bedMin, wakeMin, daysMask,
                weekendOn, wkBedMin, wkWakeMin, skipDate, delayDate, delayMin, zone);
        if (pw != null && pw.contains(nowMs)) return pw;
        return null;
    }

    /** 严格在 nowMs 之后的下一个有效窗口（最多向后扫 8 天）。 */
    public static SleepWindow nextWindow(int bedMin, int wakeMin, int daysMask,
                                         boolean weekendOn, int wkBedMin, int wkWakeMin,
                                         String skipDate, String delayDate, int delayMin,
                                         long nowMs, ZoneId zone) {
        LocalDate today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate();
        for (int i = 0; i < 8; i++) {
            SleepWindow w = windowForDate(today.plusDays(i), bedMin, wakeMin, daysMask,
                    weekendOn, wkBedMin, wkWakeMin, skipDate, delayDate, delayMin, zone);
            if (w != null && w.startTs > nowMs) return w;
        }
        return null;
    }
}
