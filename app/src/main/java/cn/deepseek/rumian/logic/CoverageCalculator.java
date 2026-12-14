package cn.deepseek.rumian.logic;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * M2 覆盖计算：session 与计划窗口求交、合并重叠/相接、并集 coverage。
 * 纯逻辑；不读写数据库。
 */
public final class CoverageCalculator {

    public static final long START_GRACE_MS = 120_000L;
    public static final long END_GRACE_MS = 60_000L;
    public static final long MAX_GAP_MS = 180_000L;

    public static final class Session {
        public final long startTs;
        public final long endTs; // 0/<=start 表示进行中，按窗口结束处理
        public final String source;

        public Session(long startTs, long endTs, String source) {
            this.startTs = startTs;
            this.endTs = endTs;
            this.source = source;
        }
    }

    public static final class Coverage {
        public boolean hasCoverage;
        public long actualStart;
        public long actualEnd;
        public long coverageMs;
        public long maxGapMs;
        public boolean startOk;
        public boolean endOk;
        public boolean gapOk;
        public int sessionCount;

        public boolean complete() {
            return hasCoverage && startOk && endOk && gapOk;
        }

        @Override public String toString() {
            return "Coverage{start=" + actualStart + ",end=" + actualEnd
                    + ",ms=" + coverageMs + ",gap=" + maxGapMs
                    + ",startOk=" + startOk + ",endOk=" + endOk + ",gapOk=" + gapOk
                    + ",sessions=" + sessionCount + "}";
        }
    }

    private CoverageCalculator() {}

    public static Coverage compute(long plannedStart, long plannedWake, List<Session> sessions) {
        return compute(plannedStart, plannedWake, sessions, null);
    }

    /**
     * @param exclusions 授权离屏区间 [start,end)；缺失结束证据由调用方按不可信处理（延伸到窗口结束）。
     */
    public static Coverage compute(long plannedStart, long plannedWake, List<Session> sessions,
                                   List<long[]> exclusions) {
        Coverage out = new Coverage();
        if (plannedWake <= plannedStart) return out;
        List<long[]> clipped = new ArrayList<>();
        if (sessions != null) {
            out.sessionCount = sessions.size();
            for (Session s : sessions) {
                if (s == null) continue;
                long start = Math.max(s.startTs, plannedStart);
                long end = s.endTs <= s.startTs ? plannedWake : Math.min(s.endTs, plannedWake);
                if (end > start) clipped.add(new long[]{start, end});
            }
        }
        if (clipped.isEmpty()) return out;
        Collections.sort(clipped, Comparator.comparingLong(a -> a[0]));
        List<long[]> merged = new ArrayList<>();
        for (long[] cur : clipped) {
            if (merged.isEmpty()) {
                merged.add(new long[]{cur[0], cur[1]});
            } else {
                long[] last = merged.get(merged.size() - 1);
                if (cur[0] <= last[1]) {
                    if (cur[1] > last[1]) last[1] = cur[1];
                } else {
                    merged.add(new long[]{cur[0], cur[1]});
                }
            }
        }
        List<long[]> segments = subtract(merged, exclusions, plannedStart, plannedWake);
        if (segments.isEmpty()) return out;
        long coverage = 0;
        long maxGap = 0;
        for (int i = 0; i < segments.size(); i++) {
            long[] m = segments.get(i);
            coverage += m[1] - m[0];
            if (i > 0) maxGap = Math.max(maxGap, m[0] - segments.get(i - 1)[1]);
        }
        out.hasCoverage = true;
        out.actualStart = segments.get(0)[0];
        out.actualEnd = segments.get(segments.size() - 1)[1];
        out.coverageMs = coverage;
        out.maxGapMs = maxGap;
        out.startOk = out.actualStart <= plannedStart + START_GRACE_MS;
        out.endOk = out.actualEnd >= plannedWake - END_GRACE_MS;
        out.gapOk = maxGap <= MAX_GAP_MS;
        return out;
    }

    /** 从合并后的覆盖中减去授权离屏区间。 */
    private static List<long[]> subtract(List<long[]> merged, List<long[]> exclusions,
                                         long plannedStart, long plannedWake) {
        if (exclusions == null || exclusions.isEmpty()) return merged;
        List<long[]> cuts = new ArrayList<>();
        for (long[] e : exclusions) {
            if (e == null) continue;
            long s = Math.max(e[0], plannedStart);
            long en = Math.min(e[1], plannedWake);
            if (en > s) cuts.add(new long[]{s, en});
        }
        if (cuts.isEmpty()) return merged;
        Collections.sort(cuts, Comparator.comparingLong(a -> a[0]));
        List<long[]> out = new ArrayList<>();
        for (long[] seg : merged) {
            long cur = seg[0];
            for (long[] cut : cuts) {
                if (cut[1] <= cur || cut[0] >= seg[1]) continue;
                if (cut[0] > cur) out.add(new long[]{cur, Math.min(cut[0], seg[1])});
                cur = Math.max(cur, cut[1]);
                if (cur >= seg[1]) break;
            }
            if (cur < seg[1]) out.add(new long[]{cur, seg[1]});
        }
        return out;
    }

    /** 结算状态（无终止事件时）：完成条件全满足 -> COMPLETED；有覆盖但不足 -> ANOMALY；无覆盖 -> MISSED。 */
    public static String settleStatus(Coverage c) {
        if (c == null || !c.hasCoverage) return "MISSED";
        return c.complete() ? "COMPLETED" : "ANOMALY";
    }
}
