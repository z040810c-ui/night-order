package cn.deepseek.rumian.logic;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CoverageCalculatorTest {

    private static final long START = 1_000_000L;
    private static final long END = START + 7 * 3600_000L;

    @Test public void fullSingleSessionCompletes() {
        CoverageCalculator.Coverage c = CoverageCalculator.compute(START, END,
                Arrays.asList(new CoverageCalculator.Session(START, END, "PLAN")));
        assertTrue(c.complete());
        assertEquals("COMPLETED", CoverageCalculator.settleStatus(c));
        assertEquals(7 * 3600_000L, c.coverageMs);
        assertEquals(START, c.actualStart);
        assertEquals(END, c.actualEnd);
    }

    @Test public void overlappingSessionsCountedOnce() {
        List<CoverageCalculator.Session> s = new ArrayList<>();
        s.add(new CoverageCalculator.Session(START, START + 3600_000L, "MANUAL"));
        s.add(new CoverageCalculator.Session(START + 1800_000L, END, "PLAN"));
        CoverageCalculator.Coverage c = CoverageCalculator.compute(START, END, s);
        assertEquals(7 * 3600_000L, c.coverageMs);
        assertTrue(c.complete());
    }

    @Test public void handoffWithSmallGapCompletes() {
        List<CoverageCalculator.Session> s = new ArrayList<>();
        s.add(new CoverageCalculator.Session(START, START + 3 * 3600_000L, "MANUAL"));
        s.add(new CoverageCalculator.Session(START + 3 * 3600_000L + 60_000L, END, "PLAN"));
        CoverageCalculator.Coverage c = CoverageCalculator.compute(START, END, s);
        assertEquals(60_000L, c.maxGapMs);
        assertTrue(c.complete());
    }

    @Test public void handoffGapTooLargeIsAnomaly() {
        List<CoverageCalculator.Session> s = new ArrayList<>();
        s.add(new CoverageCalculator.Session(START, START + 3 * 3600_000L, "MANUAL"));
        s.add(new CoverageCalculator.Session(START + 3 * 3600_000L + 10 * 60_000L, END, "PLAN"));
        CoverageCalculator.Coverage c = CoverageCalculator.compute(START, END, s);
        assertFalse(c.complete());
        assertEquals("ANOMALY", CoverageCalculator.settleStatus(c));
    }

    @Test public void lateStartNotComplete() {
        CoverageCalculator.Coverage c = CoverageCalculator.compute(START, END,
                Arrays.asList(new CoverageCalculator.Session(START + 30 * 60_000L, END, "PLAN")));
        assertTrue(c.hasCoverage);
        assertFalse(c.complete());
        assertEquals("ANOMALY", CoverageCalculator.settleStatus(c));
    }

    @Test public void earlySessionClipped() {
        CoverageCalculator.Coverage c = CoverageCalculator.compute(START, END,
                Arrays.asList(new CoverageCalculator.Session(START - 3600_000L, END + 3600_000L, "PLAN")));
        assertEquals(START, c.actualStart);
        assertEquals(END, c.actualEnd);
        assertTrue(c.complete());
    }

    @Test public void noCoverageIsMissed() {
        CoverageCalculator.Coverage c = CoverageCalculator.compute(START, END,
                new ArrayList<>());
        assertFalse(c.hasCoverage);
        assertEquals("MISSED", CoverageCalculator.settleStatus(c));
    }

    @Test public void authorizedShortEntryStillCompletes() {
        List<long[]> excluded = new ArrayList<>();
        excluded.add(new long[]{START + 2 * 3600_000L, START + 2 * 3600_000L + 60_000L});
        CoverageCalculator.Coverage c = CoverageCalculator.compute(START, END,
                Arrays.asList(new CoverageCalculator.Session(START, END, "PLAN")), excluded);
        assertTrue(c.complete());
        assertEquals(60_000L, c.maxGapMs);
    }

    @Test public void authorizedLongEntryIsAnomaly() {
        List<long[]> excluded = new ArrayList<>();
        excluded.add(new long[]{START + 2 * 3600_000L, START + 2 * 3600_000L + 10 * 60_000L});
        CoverageCalculator.Coverage c = CoverageCalculator.compute(START, END,
                Arrays.asList(new CoverageCalculator.Session(START, END, "PLAN")), excluded);
        assertFalse(c.complete());
        assertEquals("ANOMALY", CoverageCalculator.settleStatus(c));
    }

    @Test public void missingEntryEndTreatedAsUntrusted() {
        List<long[]> excluded = new ArrayList<>();
        excluded.add(new long[]{START + 3600_000L, END}); // 缺失结束：延长到窗口结束
        CoverageCalculator.Coverage c = CoverageCalculator.compute(START, END,
                Arrays.asList(new CoverageCalculator.Session(START, END, "PLAN")), excluded);
        assertFalse(c.complete());
    }
}
