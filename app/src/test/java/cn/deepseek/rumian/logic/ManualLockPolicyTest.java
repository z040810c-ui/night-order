package cn.deepseek.rumian.logic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ManualLockPolicyTest {

    private static final long MIN = 60_000L;
    private static final long HOUR = 60 * MIN;

    private ManualLockPolicy.State state() {
        ManualLockPolicy.State s = new ManualLockPolicy.State();
        s.createdWall = 1_800_000_000_000L;
        s.durationMs = 30 * MIN;
        s.startElapsed = 1_000_000L;
        s.endWall = s.createdWall + s.durationMs;
        s.savedRemainingMs = -1;
        return s;
    }

    @Test public void sameBootUsesElapsed() {
        ManualLockPolicy.State s = state();
        ManualLockPolicy.Decision d = ManualLockPolicy.decide(
                s, s.createdWall + 10 * MIN, s.startElapsed + 10 * MIN, true, false);
        assertEquals(20 * MIN, d.remainingMs);
        assertNull(d.anomaly);
        assertEquals("same_boot_elapsed", d.reason);
    }

    @Test public void sameBootWallChangesDoNotAffect() {
        ManualLockPolicy.State s = state();
        // 墙钟被回拨 1 天，但 elapsed 只走了 5 分钟
        ManualLockPolicy.Decision d = ManualLockPolicy.decide(
                s, s.createdWall - 24 * HOUR, s.startElapsed + 5 * MIN, true, false);
        assertEquals(25 * MIN, d.remainingMs);
        assertNull(d.anomaly);   // 同启动实例内墙钟变化不改变任务
    }

    @Test public void sameBootExpires() {
        ManualLockPolicy.State s = state();
        ManualLockPolicy.Decision d = ManualLockPolicy.decide(
                s, s.createdWall + 31 * MIN, s.startElapsed + 31 * MIN, true, false);
        assertTrue(d.expire);
        assertEquals(0, d.remainingMs);
    }

    @Test public void rebootUsesWallClock() {
        ManualLockPolicy.State s = state();
        ManualLockPolicy.Decision d = ManualLockPolicy.decide(
                s, s.createdWall + 10 * MIN, 5_000L, false, true);
        assertEquals(20 * MIN, d.remainingMs);
        assertEquals("boot_wall", d.reason);
        assertEquals(1, d.newBootRecoveryCount);
    }

    @Test public void rebootWithClockBackDoesNotExtend() {
        ManualLockPolicy.State s = state();
        s.savedRemainingMs = 20 * MIN;
        ManualLockPolicy.Decision d = ManualLockPolicy.decide(
                s, s.createdWall - 24 * HOUR, 5_000L, false, true);
        assertEquals(20 * MIN, d.remainingMs);   // 不超过 saved_remaining
        assertEquals("BOOT_CLOCK_BACK", d.anomaly);
        assertEquals(1, d.newAnomalyCount);
    }

    @Test public void rebootClockBackTwiceTerminates() {
        ManualLockPolicy.State s = state();
        s.savedRemainingMs = 20 * MIN;
        s.anomalyCount = 1;
        ManualLockPolicy.Decision d = ManualLockPolicy.decide(
                s, s.createdWall - 24 * HOUR, 5_000L, false, true);
        assertTrue(d.terminate);
        assertEquals("CLOCK_ANOMALY", d.reason);
    }

    @Test public void rebootForwardJumpKeepsAtLeastFiveMinutes() {
        ManualLockPolicy.State s = state();
        s.savedRemainingMs = 20 * MIN;
        ManualLockPolicy.Decision d = ManualLockPolicy.decide(
                s, s.endWall + 30 * MIN, 5_000L, false, true);
        assertEquals(ManualLockPolicy.FORWARD_MIN_KEEP_MS, d.remainingMs);
        assertEquals("BOOT_CLOCK_FORWARD", d.anomaly);
    }

    @Test public void missingSavedOnlyOnceThenTerminates() {
        ManualLockPolicy.State s = state();
        ManualLockPolicy.Decision first = ManualLockPolicy.decide(
                s, s.createdWall + 5 * MIN, 5_000L, false, true);
        assertTrue(first.newLifetimeRecovered);
        assertFalse(first.terminate);

        ManualLockPolicy.State second = state();
        second.lifetimeRecovered = true;
        ManualLockPolicy.Decision d = ManualLockPolicy.decide(
                second, second.createdWall + 5 * MIN, 5_000L, false, true);
        assertTrue(d.terminate);
        assertEquals("LIFETIME_RECOVER_USED", d.reason);
    }

    @Test public void repeatedRebootWithAnomalyTerminates() {
        ManualLockPolicy.State s = state();
        s.savedRemainingMs = 20 * MIN;
        s.bootRecoveryCount = 1;
        s.anomalyCount = 0;
        ManualLockPolicy.Decision d = ManualLockPolicy.decide(
                s, s.createdWall - 24 * HOUR, 5_000L, false, true);
        // 第二次重启 + 墙钟回退 → 异常计数 + 重启计数双阈值
        assertTrue(d.terminate);
    }

    @Test public void clampHardLifetime() {
        ManualLockPolicy.State s = state();
        s.durationMs = 24 * HOUR;   // 超过 12h 上限
        ManualLockPolicy.Decision d = ManualLockPolicy.decide(
                s, s.createdWall + 10 * HOUR, s.startElapsed + 10 * HOUR, true, false);
        assertEquals(ManualLockPolicy.MAX_TASK_LIFETIME_MS - 10 * HOUR, d.remainingMs);
    }

    @Test public void noTaskExpires() {
        ManualLockPolicy.State s = new ManualLockPolicy.State();
        ManualLockPolicy.Decision d = ManualLockPolicy.decide(s, 0, 0, true, false);
        assertTrue(d.expire);
        assertEquals("no_task", d.reason);
    }
}
