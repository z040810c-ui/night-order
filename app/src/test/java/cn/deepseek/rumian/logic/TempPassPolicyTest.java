package cn.deepseek.rumian.logic;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TempPassPolicyTest {

    @Test
    public void unusedNightIsAllowed() {
        assertTrue(TempPassPolicy.canUse("2026-11-25", "", 1_000L, 0L));
        assertTrue(TempPassPolicy.canUse("2026-11-25", "2026-11-24", 1_000L, 0L));
    }

    @Test
    public void sameNightSecondUseBlockedWithDefaultSingleLimit() {
        long until = 5_000L;
        assertFalse(TempPassPolicy.canUse("2026-11-25", "2026-11-25", 2_000L, until));
        assertFalse(TempPassPolicy.canUse("2026-11-25", "2026-11-25", 10_000L, 0L));
    }

    @Test
    public void nextNightResetsQuota() {
        assertTrue(TempPassPolicy.canUse("2026-11-26", "2026-11-25", 10_000L, 0L));
        assertEquals(3, TempPassPolicy.remainingCount("2026-11-26", "2026-11-25", 3, 3));
    }

    @Test
    public void invalidNightRejectedAndRemainingBounded() {
        assertFalse(TempPassPolicy.canUse(null, "", 1_000L, 0L));
        assertFalse(TempPassPolicy.canUse("", "", 1_000L, 0L));
        assertTrue(TempPassPolicy.isActive(1_000L, 5_000L));
        assertFalse(TempPassPolicy.isActive(5_000L, 5_000L));
        assertEquals(4_000L, TempPassPolicy.remainingMs(1_000L, 5_000L));
        assertEquals(0L, TempPassPolicy.remainingMs(6_000L, 5_000L));
    }

    @Test
    public void clampEnforcesMaxThreeTimesAndMaxTwentyMinutes() {
        assertEquals(0, TempPassPolicy.clampLimit(-2));
        assertEquals(0, TempPassPolicy.clampLimit(0));
        assertEquals(2, TempPassPolicy.clampLimit(2));
        assertEquals(3, TempPassPolicy.clampLimit(3));
        assertEquals(3, TempPassPolicy.clampLimit(10));

        assertEquals(1, TempPassPolicy.clampDurationMin(0));
        assertEquals(5, TempPassPolicy.clampDurationMin(5));
        assertEquals(20, TempPassPolicy.clampDurationMin(20));
        assertEquals(20, TempPassPolicy.clampDurationMin(45));

        assertEquals(1000L, TempPassPolicy.clampDurationMs(100L));
        assertEquals(20 * 60_000L, TempPassPolicy.clampDurationMs(35 * 60_000L));
    }

    @Test
    public void multiUseLimitAllowsUpToThreeAndBlocksFourth() {
        String night = "2026-11-27";
        assertTrue(TempPassPolicy.canUse(night, night, 0, 3, 10_000L, 0L));
        assertTrue(TempPassPolicy.canUse(night, night, 1, 3, 10_000L, 0L));
        assertTrue(TempPassPolicy.canUse(night, night, 2, 3, 10_000L, 0L));
        assertFalse(TempPassPolicy.canUse(night, night, 3, 3, 10_000L, 0L));

        assertEquals(1, TempPassPolicy.remainingCount(night, night, 2, 5)); // limit clamped to 3
        assertFalse(TempPassPolicy.canUse(night, night, 0, 0, 10_000L, 0L)); // disabled when limit=0
        assertFalse(TempPassPolicy.canUse(night, night, 1, 3, 5_000L, 10_000L)); // active blocks new start
    }
}
