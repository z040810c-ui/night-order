package cn.deepseek.rumian.logic;

import org.junit.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SleepSchedulePolicyTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @Test public void weekdayMaskFiltersWeekend() {
        int mask = SleepSchedulePolicy.WEEKDAYS_MASK;
        assertTrue(SleepSchedulePolicy.isDayEnabled(mask, DayOfWeek.MONDAY));
        assertTrue(SleepSchedulePolicy.isDayEnabled(mask, DayOfWeek.FRIDAY));
        assertFalse(SleepSchedulePolicy.isDayEnabled(mask, DayOfWeek.SATURDAY));
        assertFalse(SleepSchedulePolicy.isDayEnabled(mask, DayOfWeek.SUNDAY));

        // 切换周六后变为开启
        int toggled = SleepSchedulePolicy.toggleDay(mask, DayOfWeek.SATURDAY);
        assertTrue(SleepSchedulePolicy.isDayEnabled(toggled, DayOfWeek.SATURDAY));

        // 只剩 1 天时不允许再取消最后一天
        int single = 1;
        assertEquals(1, SleepSchedulePolicy.toggleDay(single, DayOfWeek.MONDAY));
    }

    @Test public void skipDateOnlySkipsOneNight() {
        // 2026-11-25 is Wednesday; 23:30 - 07:00
        LocalDate wed = LocalDate.of(2026, 11, 25);
        long wedNight = ZonedDateTime.of(2026, 11, 25, 23, 45, 0, 0, ZONE).toInstant().toEpochMilli();
        assertNull(SleepSchedulePolicy.currentWindow(
                23 * 60 + 30, 7 * 60, 127, false, 30, 540,
                wed.toString(), "", 0, wedNight, ZONE));

        SleepWindow next = SleepSchedulePolicy.nextWindow(
                23 * 60 + 30, 7 * 60, 127, false, 30, 540,
                wed.toString(), "", 0, wedNight, ZONE);
        assertNotNull(next);
        assertEquals("2026-11-26", next.sleepDate);
    }

    @Test public void delay30MinutesPushesStartPastMidnightCleanly() {
        LocalDate wed = LocalDate.of(2026, 11, 25);
        long at2340 = ZonedDateTime.of(2026, 11, 25, 23, 40, 0, 0, ZONE).toInstant().toEpochMilli();
        long at0010 = ZonedDateTime.of(2026, 11, 26, 0, 10, 0, 0, ZONE).toInstant().toEpochMilli();

        assertNull(SleepSchedulePolicy.currentWindow(
                23 * 60 + 30, 7 * 60, 127, false, 30, 540,
                "", wed.toString(), 30, at2340, ZONE));

        SleepWindow w = SleepSchedulePolicy.currentWindow(
                23 * 60 + 30, 7 * 60, 127, false, 30, 540,
                "", wed.toString(), 30, at0010, ZONE);
        assertNotNull(w);
        assertEquals("2026-11-25", w.sleepDate);
    }

    @Test public void weekendScheduleUsesWeekendHoursOnFridayNight() {
        // 2026-11-27 is Friday
        long fri2345 = ZonedDateTime.of(2026, 11, 27, 23, 45, 0, 0, ZONE).toInstant().toEpochMilli();
        long sat0100 = ZonedDateTime.of(2026, 11, 28, 1, 0, 0, 0, ZONE).toInstant().toEpochMilli();

        assertNull(SleepSchedulePolicy.currentWindow(
                23 * 60 + 30, 7 * 60, 127, true, 30, 540,
                "", "", 0, fri2345, ZONE));
        SleepWindow satW = SleepSchedulePolicy.currentWindow(
                23 * 60 + 30, 7 * 60, 127, true, 30, 540,
                "", "", 0, sat0100, ZONE);
        assertNotNull(satW);
        assertEquals("2026-11-27", satW.sleepDate);
    }
}
