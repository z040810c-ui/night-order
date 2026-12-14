package cn.deepseek.rumian.logic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class BootIdentityPolicyTest {

    private static final long HOUR = 3_600_000L;
    private static final long DAY = 86_400_000L;

    private BootIdentityPolicy.Inputs base() {
        BootIdentityPolicy.Inputs in = new BootIdentityPolicy.Inputs();
        in.bootCountAvailable = false;
        in.lastBootCount = -1;
        in.nowBootCount = -1;
        in.lastElapsed = 10 * DAY;
        in.nowElapsed = 10 * DAY + HOUR;
        in.lastWall = 1_800_000_000_000L;
        in.nowWall = 1_800_000_000_000L + HOUR;
        return in;
    }

    @Test public void bootCountChangedIsNewBoot() {
        BootIdentityPolicy.Inputs in = base();
        in.bootCountAvailable = true;
        in.lastBootCount = 100;
        in.nowBootCount = 101;
        BootIdentityPolicy.Result r = BootIdentityPolicy.decide(in);
        assertEquals(BootIdentityPolicy.Identity.NEW_BOOT, r.identity);
        assertNull(r.anomaly);
    }

    @Test public void bootCountSameIsSameBoot() {
        BootIdentityPolicy.Inputs in = base();
        in.bootCountAvailable = true;
        in.lastBootCount = 100;
        in.nowBootCount = 100;
        BootIdentityPolicy.Result r = BootIdentityPolicy.decide(in);
        assertEquals(BootIdentityPolicy.Identity.SAME_BOOT, r.identity);
    }

    @Test public void bootCountSameButElapsedResetIsUnverified() {
        BootIdentityPolicy.Inputs in = base();
        in.bootCountAvailable = true;
        in.lastBootCount = 100;
        in.nowBootCount = 100;
        in.nowElapsed = 1_000L;
        BootIdentityPolicy.Result r = BootIdentityPolicy.decide(in);
        assertEquals(BootIdentityPolicy.Identity.UNVERIFIED, r.identity);
        assertEquals("BOOTCOUNT_ELAPSED_CONFLICT", r.anomaly);
    }

    @Test public void elapsedResetMeansNewBoot() {
        BootIdentityPolicy.Inputs in = base();
        in.nowElapsed = 2_000L;
        BootIdentityPolicy.Result r = BootIdentityPolicy.decide(in);
        assertEquals(BootIdentityPolicy.Identity.NEW_BOOT, r.identity);
        assertEquals("elapsed_reset", r.reason);
    }

    @Test public void consistentWallAndElapsedMeansSameBoot() {
        BootIdentityPolicy.Inputs in = base();
        BootIdentityPolicy.Result r = BootIdentityPolicy.decide(in);
        assertEquals(BootIdentityPolicy.Identity.SAME_BOOT, r.identity);
    }

    @Test public void wallRollbackIsUnverified() {
        BootIdentityPolicy.Inputs in = base();
        in.nowWall = in.lastWall - DAY;
        BootIdentityPolicy.Result r = BootIdentityPolicy.decide(in);
        assertEquals(BootIdentityPolicy.Identity.UNVERIFIED, r.identity);
        assertEquals("WALL_ROLLBACK", r.anomaly);
    }

    @Test public void longUptimeIsUnverified() {
        BootIdentityPolicy.Inputs in = base();
        in.nowElapsed = in.lastElapsed + 25 * HOUR;
        in.nowWall = in.lastWall + 25 * HOUR;
        BootIdentityPolicy.Result r = BootIdentityPolicy.decide(in);
        assertEquals(BootIdentityPolicy.Identity.UNVERIFIED, r.identity);
        assertEquals("LONG_UPTIME_AMBIGUOUS", r.anomaly);
    }

    @Test public void wallElapsedMismatchIsUnverified() {
        BootIdentityPolicy.Inputs in = base();
        in.nowWall = in.lastWall + 7 * HOUR;
        in.nowElapsed = in.lastElapsed + HOUR;
        BootIdentityPolicy.Result r = BootIdentityPolicy.decide(in);
        assertEquals(BootIdentityPolicy.Identity.UNVERIFIED, r.identity);
        assertEquals("WALL_ELAPSED_MISMATCH", r.anomaly);
    }

    @Test public void noHistoryIsUnverified() {
        BootIdentityPolicy.Inputs in = base();
        in.lastElapsed = 0;
        in.lastWall = 0;
        BootIdentityPolicy.Result r = BootIdentityPolicy.decide(in);
        assertEquals(BootIdentityPolicy.Identity.UNVERIFIED, r.identity);
        assertNotNull(r.reason);
    }
}
