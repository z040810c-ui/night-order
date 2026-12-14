package cn.deepseek.rumian.logic;

import org.junit.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SleepStatsTest {

    private static SleepStats.Record r(String date, String status) {
        return new SleepStats.Record(date, status);
    }

    @Test public void countsAndRate() {
        List<SleepStats.Record> rows = Arrays.asList(
                r("2026-11-01", "COMPLETED"),
                r("2026-11-02", "CANCELLED"),
                r("2026-11-03", "MISSED"),
                r("2026-11-04", "ANOMALY"));
        SleepStats.Summary s = SleepStats.summarize(rows, new HashSet<String>());
        assertEquals(1, s.completed);
        assertEquals(1, s.cancelled);
        assertEquals(1, s.missed);
        assertEquals(1, s.anomaly);
        assertEquals(1.0 / 3.0, s.completionRate, 1e-9); // ANOMALY 不计入分母
    }

    @Test public void pausedDaySkipsWithoutBreakingStreak() {
        List<SleepStats.Record> rows = Arrays.asList(
                r("2026-11-01", "COMPLETED"),
                r("2026-11-02", "COMPLETED"),
                // 11-03 paused（无记录）
                r("2026-11-04", "COMPLETED"));
        Set<String> paused = new HashSet<>();
        paused.add("2026-11-03");
        SleepStats.Summary s = SleepStats.summarize(rows, paused);
        assertEquals(3, s.streak);
        assertTrue(s.hasData);
    }

    @Test public void cancelledBreaksStreak() {
        List<SleepStats.Record> rows = Arrays.asList(
                r("2026-11-01", "COMPLETED"),
                r("2026-11-02", "CANCELLED"),
                r("2026-11-03", "COMPLETED"));
        SleepStats.Summary s = SleepStats.summarize(rows, new HashSet<String>());
        assertEquals(1, s.streak);
    }

    @Test public void anomalyBreaksButNotPaused() {
        List<SleepStats.Record> rows = Arrays.asList(
                r("2026-11-01", "COMPLETED"),
                r("2026-11-02", "ANOMALY"),
                r("2026-11-03", "COMPLETED"));
        SleepStats.Summary s = SleepStats.summarize(rows, new HashSet<String>());
        assertEquals(1, s.streak);
        assertEquals(1, s.anomaly);
    }

    @Test public void recoveryIsSeparateAndBreaks() {
        List<SleepStats.Record> rows = Arrays.asList(
                r("2026-11-01", "COMPLETED"),
                r("2026-11-02", "INTERRUPTED_RECOVERY"));
        SleepStats.Summary s = SleepStats.summarize(rows, new HashSet<String>());
        assertEquals(1, s.interruptedRecovery);
        assertEquals(1, s.streak);
        assertEquals(0.5, s.completionRate, 1e-9);
    }

    @Test public void emptyData() {
        SleepStats.Summary s = SleepStats.summarize(new ArrayList<>(), new HashSet<String>());
        assertEquals(0, s.completed);
        assertTrue(!s.hasData);
    }
}
