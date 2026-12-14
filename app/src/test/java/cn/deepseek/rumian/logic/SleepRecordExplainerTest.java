package cn.deepseek.rumian.logic;

import org.junit.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SleepRecordExplainerTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private static long ts(int year, int month, int day, int hour, int minute) {
        return LocalDateTime.of(year, month, day, hour, minute)
                .atZone(SHANGHAI)
                .toInstant()
                .toEpochMilli();
    }

    @Test
    public void nullOrEmptyStatus_showsEmptyExplanation() {
        SleepRecordExplainer.Explanation e = SleepRecordExplainer.explain(
                "2026-11-27", null, 0L, 0L, 0L, 0L, 0L, 0, null, null, SHANGHAI);
        assertEquals("无记录", e.statusLabel);
        assertEquals(SleepRecordExplainer.Tone.MUTED, e.tone);
        assertEquals("—", e.plannedRange);
        assertEquals("未记录", e.actualRange);
        assertEquals("—", e.coverageText);
        assertTrue(e.reasonText.contains("暂无"));
    }

    @Test
    public void completedAndManualRepair_formatsTimesAndMessage() {
        long bed = ts(2026, 11, 25, 23, 30);
        long wake = ts(2026, 11, 26, 7, 0);
        long cov = 7L * 3600_000L + 30L * 60_000L;

        SleepRecordExplainer.Explanation normal = SleepRecordExplainer.explain(
                "2026-11-25", "COMPLETED", bed, wake, bed, wake, cov, 0, null, "startOk=true", SHANGHAI);
        assertEquals("已达标", normal.statusLabel);
        assertEquals(SleepRecordExplainer.Tone.OK, normal.tone);
        assertEquals("23:30 – 07:00", normal.plannedRange);
        assertEquals("23:30 – 07:00", normal.actualRange);
        assertEquals("7 小时 30 分 · 100%", normal.coverageText);
        assertTrue(normal.reasonText.contains("完整守护"));

        SleepRecordExplainer.Explanation repaired = SleepRecordExplainer.explain(
                "2026-11-26", "COMPLETED", bed, wake, bed, wake, cov, 0, null, "manual_repair_verified", SHANGHAI);
        assertEquals("已达标", repaired.statusLabel);
        assertTrue(repaired.reasonText.contains("核验补正"));
    }

    @Test
    public void anomaly_parsesLateStartEndAndGap() {
        long bed = ts(2026, 11, 26, 23, 30);
        long wake = ts(2026, 11, 27, 7, 0);
        long actualStart = ts(2026, 11, 27, 0, 5); // 35 minutes late
        long actualEnd = ts(2026, 11, 27, 6, 40);
        long cov = 6L * 3600_000L;

        SleepRecordExplainer.Explanation e = SleepRecordExplainer.explain(
                "2026-11-26", "ANOMALY", bed, wake, actualStart, actualEnd, cov, 0,
                null, "startOk=false endOk=false gapOk=false gap=420000", SHANGHAI);
        assertEquals("记录异常", e.statusLabel);
        assertEquals(SleepRecordExplainer.Tone.WARN, e.tone);
        assertEquals("23:30 – 07:00", e.plannedRange);
        assertEquals("00:05 – 06:40", e.actualRange);
        assertTrue(e.reasonText.contains("晚约 35 分钟"));
        assertTrue(e.reasonText.contains("未完整持续至起床时间"));
        assertTrue(e.reasonText.contains("最长约 7 分钟"));
    }

    @Test
    public void anomaly_mapsKnownAnomalyReasonCodes() {
        long bed = ts(2026, 11, 26, 23, 30);
        long wake = ts(2026, 11, 27, 7, 0);

        SleepRecordExplainer.Explanation failSafe = SleepRecordExplainer.explain(
                "2026-11-26", "ANOMALY", bed, wake, 0L, 0L, 0L, 0,
                "HEALTH_FAIL_SAFE", null, SHANGHAI);
        assertTrue(failSafe.reasonText.contains("健康兜底保护"));

        SleepRecordExplainer.Explanation boot = SleepRecordExplainer.explain(
                "2026-11-26", "ANOMALY", bed, wake, 0L, 0L, 0L, 0,
                "BOOT_RECONCILE", null, SHANGHAI);
        assertTrue(boot.reasonText.contains("设备重启后对账"));
    }

    @Test
    public void otherStatuses_cancelledRecoveryMissedLockedPending() {
        long bed = ts(2026, 11, 26, 23, 30);
        long wake = ts(2026, 11, 27, 7, 0);

        assertEquals("主动取消", SleepRecordExplainer.explain(
                "2026-11-26", "CANCELLED", bed, wake, bed, ts(2026, 11, 27, 1, 0), 5400000L, 0, null, null, SHANGHAI).statusLabel);
        assertEquals(SleepRecordExplainer.Tone.AMBER, SleepRecordExplainer.explain(
                "2026-11-26", "INTERRUPTED_RECOVERY", bed, wake, bed, ts(2026, 11, 27, 2, 0), 9000000L, 1, null, null, SHANGHAI).tone);
        assertEquals("未触发", SleepRecordExplainer.explain(
                "2026-11-26", "MISSED", bed, wake, 0L, 0L, 0L, 0, null, null, SHANGHAI).statusLabel);
        assertEquals(SleepRecordExplainer.Tone.ACCENT, SleepRecordExplainer.explain(
                "2026-11-26", "LOCKED", bed, wake, bed, 0L, 0L, 0, null, null, SHANGHAI).tone);
        assertEquals("待触发", SleepRecordExplainer.explain(
                "2026-11-26", "PENDING", bed, wake, 0L, 0L, 0L, 0, null, null, SHANGHAI).statusLabel);
    }
}
