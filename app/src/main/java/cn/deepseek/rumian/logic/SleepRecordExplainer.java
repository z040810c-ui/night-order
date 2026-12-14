package cn.deepseek.rumian.logic;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 Java 每日睡眠记录明细与异常原因解析器（供记录页明细面板与 JVM 单测共同使用）。
 */
public final class SleepRecordExplainer {

    public enum Tone {
        OK, WARN, AMBER, ACCENT, MUTED
    }

    public static final class Explanation {
        public final String statusLabel;
        public final Tone tone;
        public final String plannedRange;
        public final String actualRange;
        public final String coverageText;
        public final String reasonText;

        public Explanation(String statusLabel, Tone tone, String plannedRange,
                           String actualRange, String coverageText, String reasonText) {
            this.statusLabel = statusLabel;
            this.tone = tone;
            this.plannedRange = plannedRange;
            this.actualRange = actualRange;
            this.coverageText = coverageText;
            this.reasonText = reasonText;
        }
    }

    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm", Locale.US);
    private static final Pattern GAP_PATTERN = Pattern.compile("gap=(\\d+)");

    private SleepRecordExplainer() {}

    public static Explanation explain(String sleepDate, String status,
                                      long plannedBedTs, long plannedWakeTs,
                                      long actualLockStartTs, long actualLockEndTs,
                                      long coverageMs, int recoveryUsed,
                                      String anomalyReason, String note) {
        return explain(sleepDate, status, plannedBedTs, plannedWakeTs,
                actualLockStartTs, actualLockEndTs, coverageMs, recoveryUsed,
                anomalyReason, note, ZoneId.systemDefault());
    }

    public static Explanation explain(String sleepDate, String status,
                                      long plannedBedTs, long plannedWakeTs,
                                      long actualLockStartTs, long actualLockEndTs,
                                      long coverageMs, int recoveryUsed,
                                      String anomalyReason, String note, ZoneId zone) {
        ZoneId z = zone == null ? ZoneId.systemDefault() : zone;

        String plannedRange = (plannedBedTs > 0 && plannedWakeTs > 0)
                ? fmtTime(plannedBedTs, z) + " – " + fmtTime(plannedWakeTs, z)
                : "—";

        String actualRange;
        if (actualLockStartTs > 0 && actualLockEndTs > 0) {
            actualRange = fmtTime(actualLockStartTs, z) + " – " + fmtTime(actualLockEndTs, z);
        } else if (actualLockStartTs > 0) {
            actualRange = fmtTime(actualLockStartTs, z) + " – 未闭合";
        } else if (actualLockEndTs > 0) {
            actualRange = "未记录起时 – " + fmtTime(actualLockEndTs, z);
        } else {
            actualRange = "未记录";
        }

        String coverageText = formatCoverage(coverageMs, plannedBedTs, plannedWakeTs);

        String st = status == null ? "" : status.trim();
        if (st.isEmpty()) {
            return new Explanation("无记录", Tone.MUTED, plannedRange, actualRange, coverageText,
                    "该日暂无睡眠守护记录。");
        }

        switch (st) {
            case "COMPLETED": {
                String reason = (note != null && note.contains("manual_repair"))
                        ? "整晚守护已核验补正，计入连续早睡记录。"
                        : "整晚按计划完整守护，已计入连续早睡记录。";
                return new Explanation("已达标", Tone.OK, plannedRange, actualRange, coverageText, reason);
            }
            case "LOCKED":
            case "LOCKING":
            case "ACTIVE":
                return new Explanation("守护中", Tone.ACCENT, plannedRange, actualRange, coverageText,
                        "当前正处于入眠锁机守护时段内。");
            case "PENDING":
                return new Explanation("待触发", Tone.MUTED, plannedRange, actualRange, coverageText,
                        "已安排作息计划，到达入眠时间将自动锁机。");
            case "CANCELLED":
                return new Explanation("主动取消", Tone.WARN, plannedRange, actualRange, coverageText,
                        "在守护时段内主动解除了锁机，本次未计入达标。");
            case "INTERRUPTED_RECOVERY":
                return new Explanation("恢复中断", Tone.AMBER, plannedRange, actualRange, coverageText,
                        "通过紧急恢复通道提前退出了锁机守护。");
            case "MISSED":
                return new Explanation("未触发", Tone.WARN, plannedRange, actualRange, coverageText,
                        "当日未触发入眠锁机（可能未开启自动锁机、手动跳过或受系统限制）。");
            case "ANOMALY":
                return new Explanation("记录异常", Tone.WARN, plannedRange, actualRange, coverageText,
                        buildAnomalyReason(plannedBedTs, actualLockStartTs, anomalyReason, note));
            default:
                return new Explanation(st, Tone.MUTED, plannedRange, actualRange, coverageText,
                        buildAnomalyReason(plannedBedTs, actualLockStartTs, anomalyReason, note));
        }
    }

    private static String fmtTime(long ts, ZoneId zone) {
        return Instant.ofEpochMilli(ts).atZone(zone).format(HHMM);
    }

    private static String formatCoverage(long coverageMs, long plannedBedTs, long plannedWakeTs) {
        if (coverageMs <= 0) return "—";
        long totalMin = coverageMs / 60_000L;
        long h = totalMin / 60L;
        long m = totalMin % 60L;
        String dur = h > 0
                ? (m == 0 ? h + " 小时" : h + " 小时 " + m + " 分")
                : (totalMin + " 分钟");
        if (plannedWakeTs > plannedBedTs && plannedBedTs > 0) {
            long plannedMs = plannedWakeTs - plannedBedTs;
            long pct = Math.max(0L, Math.min(100L, Math.round(coverageMs * 100.0 / plannedMs)));
            return dur + " · " + pct + "%";
        }
        return dur;
    }

    private static String buildAnomalyReason(long plannedBedTs, long actualLockStartTs,
                                             String anomalyReason, String note) {
        List<String> parts = new ArrayList<>();
        String n = note == null ? "" : note;
        if (n.contains("startOk=false")) {
            if (plannedBedTs > 0 && actualLockStartTs > plannedBedTs) {
                long lateMin = (actualLockStartTs - plannedBedTs) / 60_000L;
                if (lateMin > 0) {
                    parts.add("入眠触发晚于计划时间（晚约 " + lateMin + " 分钟）");
                } else {
                    parts.add("入眠触发晚于计划时间");
                }
            } else {
                parts.add("入眠触发晚于计划时间");
            }
        }
        if (n.contains("endOk=false")) {
            parts.add("锁期覆盖未完整持续至起床时间（可能提前中断或存在未闭合离屏记录）");
        }
        if (n.contains("gapOk=false")) {
            Matcher m = GAP_PATTERN.matcher(n);
            if (m.find()) {
                try {
                    long gapMs = Long.parseLong(m.group(1));
                    if (gapMs >= 60_000L) {
                        parts.add("中途离屏或中断超过允许时长（最长约 " + (gapMs / 60_000L) + " 分钟）");
                    } else {
                        parts.add("中途离屏或中断超过允许时长");
                    }
                } catch (NumberFormatException ignored) {
                    parts.add("中途离屏或中断超过允许时长");
                }
            } else {
                parts.add("中途离屏或中断超过允许时长");
            }
        }

        if (anomalyReason != null && !anomalyReason.trim().isEmpty()) {
            String ar = anomalyReason.trim();
            if ("HEALTH_FAIL_SAFE".equals(ar)) {
                parts.add("触发健康兜底保护");
            } else if ("BOOT_RECONCILE".equals(ar)) {
                parts.add("设备重启后对账发现守护中断");
            } else if ("COVERAGE_INCOMPLETE".equals(ar)) {
                parts.add("覆盖时长不足");
            } else {
                parts.add(ar);
            }
        }

        if (parts.isEmpty()) {
            return "当日锁机覆盖未满足完整达标条件。";
        }
        return String.join("；", parts) + "。";
    }
}
