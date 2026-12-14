package cn.deepseek.rumian.logic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class QuotaPolicyTest {

    private static final long DAY = 86_400_000L;

    private QuotaPolicy.Inputs base() {
        QuotaPolicy.Inputs in = new QuotaPolicy.Inputs();
        in.lastConfirmedMonth = "2026-10";
        in.lastConfirmedWall = 1_800_000_000_000L;
        in.lastConfirmedElapsed = 1_000_000L;
        in.nowMonth = "2026-11";
        in.nowWall = in.lastConfirmedWall + 31 * DAY;
        in.nowElapsed = in.lastConfirmedElapsed + 31 * DAY;
        return in;
    }

    @Test public void firstRunInitializes() {
        QuotaPolicy.Inputs in = base();
        in.lastConfirmedMonth = null;
        QuotaPolicy.Decision d = QuotaPolicy.decide(in);
        assertEquals(QuotaPolicy.Kind.ADVANCE, d.kind);
        assertEquals("2026-11", d.effectiveMonth);
        assertEquals("first_run_initialize", d.note);
    }

    @Test public void sameMonthKeeps() {
        QuotaPolicy.Inputs in = base();
        in.nowMonth = "2026-10";
        QuotaPolicy.Decision d = QuotaPolicy.decide(in);
        assertEquals(QuotaPolicy.Kind.SAME_MONTH, d.kind);
        assertEquals("2026-10", d.effectiveMonth);
    }

    @Test public void normalAdvanceSameBoot() {
        QuotaPolicy.Inputs in = base();
        in.sameBoot = true;
        QuotaPolicy.Decision d = QuotaPolicy.decide(in);
        assertEquals(QuotaPolicy.Kind.ADVANCE, d.kind);
        assertEquals("2026-11", d.effectiveMonth);
    }

    @Test public void longOfflineTwoMonthsAdvance() {
        QuotaPolicy.Inputs in = base();
        in.nowMonth = "2027-01";
        in.nowWall = in.lastConfirmedWall + 92 * DAY;
        in.nowElapsed = 5_000L;         // 重启后 elapsed 很小，不参与判断
        in.sameBoot = false;
        QuotaPolicy.Decision d = QuotaPolicy.decide(in);
        assertEquals(QuotaPolicy.Kind.ADVANCE, d.kind);
        assertEquals("2027-01", d.effectiveMonth);
        assertEquals("long_gap_months=3", d.note);
    }

    @Test public void monthRollbackKeepsLast() {
        QuotaPolicy.Inputs in = base();
        in.nowMonth = "2026-09";
        in.nowWall = in.lastConfirmedWall - 31 * DAY;
        QuotaPolicy.Decision d = QuotaPolicy.decide(in);
        assertEquals(QuotaPolicy.Kind.ANOMALY_KEEP_LAST, d.kind);
        assertEquals("2026-10", d.effectiveMonth);
        assertEquals("MONTH_ROLLBACK", d.anomaly);
    }

    @Test public void sameBootJumpRejected() {
        QuotaPolicy.Inputs in = base();
        in.sameBoot = true;
        in.nowMonth = "2027-01";                       // 声称前进 3 个月
        in.nowWall = in.lastConfirmedWall + 90 * DAY;
        in.nowElapsed = in.lastConfirmedElapsed + 3_600_000L;  // 实际只过了 1 小时
        QuotaPolicy.Decision d = QuotaPolicy.decide(in);
        assertEquals(QuotaPolicy.Kind.ANOMALY_KEEP_LAST, d.kind);
        assertEquals("2026-10", d.effectiveMonth);
        assertEquals("MONTH_JUMP_SAME_BOOT", d.anomaly);
    }

    @Test public void rebootWallRollbackRejected() {
        QuotaPolicy.Inputs in = base();
        in.sameBoot = false;
        in.nowWall = in.lastConfirmedWall - 3 * DAY;
        QuotaPolicy.Decision d = QuotaPolicy.decide(in);
        assertEquals(QuotaPolicy.Kind.ANOMALY_KEEP_LAST, d.kind);
        assertEquals("WALL_ROLLBACK_ADVANCE_CLAIM", d.anomaly);
    }

    @Test public void unverifiedBootAdvanceMarked() {
        QuotaPolicy.Inputs in = base();
        in.sameBoot = false;
        in.bootIdentityUnverified = true;
        QuotaPolicy.Decision d = QuotaPolicy.decide(in);
        assertEquals(QuotaPolicy.Kind.ADVANCE, d.kind);
        assertEquals("2026-11", d.effectiveMonth);
        assertEquals("UNVERIFIED_ADVANCE", d.anomaly);
    }

    @Test public void sameBootElapsedBackwardRejected() {
        QuotaPolicy.Inputs in = base();
        in.sameBoot = true;
        in.nowElapsed = in.lastConfirmedElapsed - 1000;
        QuotaPolicy.Decision d = QuotaPolicy.decide(in);
        assertEquals(QuotaPolicy.Kind.ANOMALY_KEEP_LAST, d.kind);
        assertEquals("ELAPSED_BACKWARD", d.anomaly);
    }

    @Test public void decisionNotNull() {
        assertNotNull(QuotaPolicy.decide(base()));
        assertNull(QuotaPolicy.decide(base()).anomaly);
    }
}
