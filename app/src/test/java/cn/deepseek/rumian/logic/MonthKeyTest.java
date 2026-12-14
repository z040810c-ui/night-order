package cn.deepseek.rumian.logic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MonthKeyTest {

    @Test public void formatsMonthInTimezone() {
        // 2026-11-03 12:00 Asia/Shanghai = 2026-11-03 04:00 UTC
        long ts = 1793688000000L;
        assertEquals("2026-11", MonthKey.of(ts, "Asia/Shanghai"));
    }

    @Test public void monthsBetweenNormal() {
        assertEquals(0, MonthKey.monthsBetween("2026-11", "2026-11"));
        assertEquals(1, MonthKey.monthsBetween("2026-10", "2026-11"));
        assertEquals(2, MonthKey.monthsBetween("2026-01", "2026-03"));
        assertEquals(-1, MonthKey.monthsBetween("2026-11", "2026-10"));
    }

    @Test public void monthsBetweenAcrossYear() {
        assertEquals(2, MonthKey.monthsBetween("2026-12", "2027-02"));
        assertEquals(-2, MonthKey.monthsBetween("2027-02", "2026-12"));
        assertEquals(14, MonthKey.monthsBetween("2026-01", "2027-03"));
    }

    @Test public void maxWorks() {
        assertEquals("2026-11", MonthKey.max("2026-11", "2026-10"));
        assertEquals("2027-01", MonthKey.max("2026-12", "2027-01"));
        assertEquals("2026-05", MonthKey.max(null, "2026-05"));
    }

    @Test public void validity() {
        assertTrue(MonthKey.isValid("2026-11"));
        assertFalse(MonthKey.isValid(null));
        assertFalse(MonthKey.isValid("2026-13"));
        assertFalse(MonthKey.isValid("202611"));
        assertFalse(MonthKey.isValid("abcd-ef"));
    }
}
