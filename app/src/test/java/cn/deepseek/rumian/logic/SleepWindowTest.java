package cn.deepseek.rumian.logic;

import org.junit.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SleepWindowTest {

    private static final ZoneId SH = ZoneId.of("Asia/Shanghai");

    private static long ts(String date, int hour, int min) {
        return LocalDate.parse(date).atTime(hour, min).atZone(SH).toInstant().toEpochMilli();
    }

    @Test public void crossMidnightAttributionToBedDate() {
        SleepWindow w = SleepWindow.forDate(23 * 60 + 30, 7 * 60, LocalDate.parse("2026-11-03"), SH);
        assertNotNull(w);
        assertTrue(w.crossMidnight);
        assertEquals("2026-11-03", w.sleepDate);
        assertEquals(ts("2026-11-03", 23, 30), w.startTs);
        assertEquals(ts("2026-11-04", 7, 0), w.endTs);
        assertEquals(7 * 60 + 30, w.durationMs / 60000L);
    }

    @Test public void sameDayWindow() {
        SleepWindow w = SleepWindow.forDate(1 * 60, 8 * 60, LocalDate.parse("2026-11-04"), SH);
        assertNotNull(w);
        assertFalse(w.crossMidnight);
        assertEquals(ts("2026-11-04", 1, 0), w.startTs);
        assertEquals(ts("2026-11-04", 8, 0), w.endTs);
    }

    @Test public void currentWindowAt0030BelongsToPreviousDate() {
        long now = ts("2026-11-04", 0, 30);
        SleepWindow w = SleepWindow.current(23 * 60 + 30, 7 * 60, now, SH);
        assertNotNull(w);
        assertEquals("2026-11-03", w.sleepDate);
    }

    @Test public void currentWindowAt0230() {
        long now = ts("2026-11-04", 2, 30);
        SleepWindow w = SleepWindow.current(23 * 60 + 30, 7 * 60, now, SH);
        assertNotNull(w);
        assertEquals("2026-11-03", w.sleepDate);
    }

    @Test public void currentWindowAt0630() {
        long now = ts("2026-11-04", 6, 30);
        SleepWindow w = SleepWindow.current(23 * 60 + 30, 7 * 60, now, SH);
        assertNotNull(w);
        assertEquals("2026-11-03", w.sleepDate);
    }

    @Test public void afterWakeHasNoCurrentWindow() {
        assertNull(SleepWindow.current(23 * 60 + 30, 7 * 60, ts("2026-11-04", 7, 1), SH));
    }

    @Test public void nextWindowAfterWake() {
        SleepWindow w = SleepWindow.next(23 * 60 + 30, 7 * 60, ts("2026-11-04", 7, 1), SH);
        assertNotNull(w);
        assertEquals("2026-11-04", w.sleepDate);
    }

    @Test public void invalidEqualMinutesRejected() {
        assertNull(SleepWindow.forDate(600, 600, LocalDate.parse("2026-11-03"), SH));
        assertFalse(SleepWindow.valid(600, 600));
    }

    @Test public void dstGapShiftsForward() {
        ZoneId ny = ZoneId.of("America/New_York");
        // 2026-03-08 02:30 不存在
        SleepWindow w = SleepWindow.forDate(2 * 60 + 30, 8 * 60, LocalDate.parse("2026-03-08"), ny);
        assertNotNull(w);
        // 前移后为 03:30 DST；仅断言开始晚于 03:00 且当天结束前
        assertTrue(w.startTs > LocalDate.parse("2026-03-08").atTime(3, 0).atZone(ny).toInstant().toEpochMilli());
    }

    @Test public void dstOverlapUsesEarlierOffset() {
        ZoneId ny = ZoneId.of("America/New_York");
        SleepWindow w = SleepWindow.forDate(1 * 60 + 30, 9 * 60, LocalDate.parse("2026-11-01"), ny);
        assertNotNull(w);
        // 取较早 offset（EDT -04:00）
        assertEquals(LocalDate.parse("2026-11-01").atTime(1, 30)
                .atZone(java.time.ZoneOffset.ofHours(-4)).toInstant().toEpochMilli(), w.startTs);
    }

    @Test public void participationPauseBeforeWindow() {
        long start = ts("2026-11-03", 23, 30);
        long wake = ts("2026-11-04", 7, 0);
        List<PlanParticipationResolver.PauseSpan> spans = new ArrayList<>();
        spans.add(new PlanParticipationResolver.PauseSpan(ts("2026-11-03", 22, 0), null, "p1"));
        PlanParticipationResolver.Result r = PlanParticipationResolver.resolve("PAUSED", start, wake, spans);
        assertEquals(PlanParticipationResolver.Participation.PAUSED, r.participation);
    }

    @Test public void participationPauseInsideWindowKeepsCurrentActive() {
        long start = ts("2026-11-03", 23, 30);
        long wake = ts("2026-11-04", 7, 0);
        // 暂停在窗口内，pause_from = 下一窗口开始，不覆盖本窗口 start
        List<PlanParticipationResolver.PauseSpan> spans = new ArrayList<>();
        spans.add(new PlanParticipationResolver.PauseSpan(ts("2026-11-04", 7, 0), null, "p1"));
        PlanParticipationResolver.Result r = PlanParticipationResolver.resolve("PAUSED", start, wake, spans);
        assertEquals(PlanParticipationResolver.Participation.ACTIVE, r.participation);
    }

    @Test public void participationResumeAt0030IsResumedInWindow() {
        long start = ts("2026-11-03", 23, 30);
        long wake = ts("2026-11-04", 7, 0);
        List<PlanParticipationResolver.PauseSpan> spans = new ArrayList<>();
        spans.add(new PlanParticipationResolver.PauseSpan(start, ts("2026-11-04", 0, 30), "p1"));
        PlanParticipationResolver.Result r = PlanParticipationResolver.resolve("ACTIVE", start, wake, spans);
        assertEquals(PlanParticipationResolver.Participation.RESUMED_IN_WINDOW, r.participation);
    }

    @Test public void participationResumeAt0200And0630() {
        long start = ts("2026-11-03", 23, 30);
        long wake = ts("2026-11-04", 7, 0);
        for (int h : new int[]{2, 6}) {
            List<PlanParticipationResolver.PauseSpan> spans = new ArrayList<>();
            spans.add(new PlanParticipationResolver.PauseSpan(start, ts("2026-11-04", h, h == 6 ? 30 : 0), "p"));
            PlanParticipationResolver.Result r = PlanParticipationResolver.resolve("ACTIVE", start, wake, spans);
            assertEquals(PlanParticipationResolver.Participation.RESUMED_IN_WINDOW, r.participation);
        }
    }

    @Test public void participationResumeAfterWakeStaysPaused() {
        long start = ts("2026-11-03", 23, 30);
        long wake = ts("2026-11-04", 7, 0);
        List<PlanParticipationResolver.PauseSpan> spans = new ArrayList<>();
        spans.add(new PlanParticipationResolver.PauseSpan(start, ts("2026-11-04", 8, 0), "p"));
        PlanParticipationResolver.Result r = PlanParticipationResolver.resolve("PAUSED", start, wake, spans);
        assertEquals(PlanParticipationResolver.Participation.PAUSED, r.participation);
    }

    @Test public void archivedNeverParticipates() {
        List<PlanParticipationResolver.PauseSpan> spans = new ArrayList<>();
        spans.add(new PlanParticipationResolver.PauseSpan(0, 100, "p"));
        PlanParticipationResolver.Result r = PlanParticipationResolver.resolve("ARCHIVED", 1000, 2000, spans);
        assertEquals(PlanParticipationResolver.Participation.NOT_SCHEDULED, r.participation);
    }

    @Test public void damagedTimelineDetection() {
        List<PlanParticipationResolver.PauseSpan> spans = new ArrayList<>();
        spans.add(new PlanParticipationResolver.PauseSpan(100, 300, "a"));
        spans.add(new PlanParticipationResolver.PauseSpan(200, 400, "b"));
        assertTrue(PlanParticipationResolver.isTimelineDamaged(spans));
        List<PlanParticipationResolver.PauseSpan> ok = new ArrayList<>();
        ok.add(new PlanParticipationResolver.PauseSpan(100, 200, "a"));
        ok.add(new PlanParticipationResolver.PauseSpan(300, 400, "b"));
        assertFalse(PlanParticipationResolver.isTimelineDamaged(ok));
    }

    @Test public void missingRecordNotInferredAsPaused() {
        // resolver 不看 record；无 pause 时 ACTIVE，统计侧不得因缺记录判暂停
        PlanParticipationResolver.Result r = PlanParticipationResolver.resolve("ACTIVE", 1000, 2000,
                PlanParticipationResolver.empty());
        assertEquals(PlanParticipationResolver.Participation.ACTIVE, r.participation);
    }
}
