package cn.deepseek.rumian.logic;

import java.util.Collections;
import java.util.List;

/**
 * 计划参与资格判定（纯逻辑，M0）。
 *
 * 权威关系：
 * - plan.status = 当前操作意图（ACTIVE/PAUSED/ARCHIVED）；
 * - pause 时间线 = 暂停历史的权威；
 * - ARCHIVED 绝对不参与；
 * - 暂停/恢复的调度与统计必须共用本结果。
 */
public final class PlanParticipationResolver {

    public enum Participation { ACTIVE, PAUSED, RESUMED_IN_WINDOW, NOT_SCHEDULED }

    public static final class PauseSpan {
        public final long fromTs;
        public final Long resumeTs; // null = 仍未恢复
        public final String pauseId;

        public PauseSpan(long fromTs, Long resumeTs, String pauseId) {
            this.fromTs = fromTs;
            this.resumeTs = resumeTs;
            this.pauseId = pauseId;
        }

        public PauseSpan(long fromTs, long resumeTs, String pauseId) {
            this(fromTs, Long.valueOf(resumeTs), pauseId);
        }
    }

    public static final class Result {
        public final Participation participation;
        public final boolean repairNeeded;
        public final String reason;

        Result(Participation p, boolean repair, String reason) {
            this.participation = p;
            this.repairNeeded = repair;
            this.reason = reason;
        }

        @Override public String toString() {
            return participation + (repairNeeded ? "(repair)" : "") + " reason=" + reason;
        }
    }

    private PlanParticipationResolver() {}

    /**
     * @param planStatus  ACTIVE/PAUSED/ARCHIVED
     * @param plannedStart 窗口开始（绝对时间）
     * @param plannedWake  窗口结束（绝对时间）
     * @param pauseSpans   该计划全部暂停区间
     */
    public static Result resolve(String planStatus, long plannedStart, long plannedWake,
                                 List<PauseSpan> pauseSpans) {
        if ("ARCHIVED".equals(planStatus)) {
            return new Result(Participation.NOT_SCHEDULED, false, "ARCHIVED");
        }
        if (plannedWake <= plannedStart) {
            return new Result(Participation.NOT_SCHEDULED, true, "INVALID_WINDOW");
        }
        PauseSpan covering = findCovering(plannedStart, pauseSpans);
        if (covering != null) {
            if (covering.resumeTs == null) {
                return new Result(Participation.PAUSED, !"PAUSED".equals(planStatus), "PAUSE_OPEN");
            }
            if (covering.resumeTs >= plannedWake) {
                return new Result(Participation.PAUSED, !"PAUSED".equals(planStatus), "PAUSE_UNTIL_END");
            }
            if (covering.resumeTs > plannedStart && covering.resumeTs < plannedWake) {
                return new Result(Participation.RESUMED_IN_WINDOW,
                        !"ACTIVE".equals(planStatus), "RESUME_IN_WINDOW");
            }
        }
        // 状态与时间线冲突：
        // - 若存在从“下一窗口开始（>= plannedWake）”才生效的未结束暂停，则这是“窗口内暂停”，
        //   当前窗口仍应 ACTIVE（暂停从下一晚生效）；
        // - 否则 PAUSED 但没有覆盖本窗口的暂停区间，按 PAUSED 保守处理并标记修复。
        if ("PAUSED".equals(planStatus)) {
            for (PauseSpan s : pauseSpans == null ? Collections.<PauseSpan>emptyList() : pauseSpans) {
                if (s != null && s.resumeTs == null && s.fromTs >= plannedWake) {
                    return new Result(Participation.ACTIVE, false, "PAUSE_NEXT_WINDOW");
                }
            }
            return new Result(Participation.PAUSED, true, "STATUS_PAUSED_WITHOUT_SPAN");
        }
        return new Result(Participation.ACTIVE, false, "ACTIVE");
    }

    /** 找覆盖窗口开始的暂停区间；若多个，取最晚开始的（防御损坏数据）。 */
    private static PauseSpan findCovering(long plannedStart, List<PauseSpan> spans) {
        if (spans == null || spans.isEmpty()) return null;
        PauseSpan best = null;
        for (PauseSpan s : spans) {
            if (s == null) continue;
            long end = s.resumeTs == null ? Long.MAX_VALUE : s.resumeTs;
            if (s.fromTs <= plannedStart && plannedStart < end) {
                if (best == null || s.fromTs >= best.fromTs) best = s;
            }
        }
        return best;
    }

    /** 损坏时间线检测：重叠、倒序、未闭合多段。返回 true 表示需要审计/修复。 */
    public static boolean isTimelineDamaged(List<PauseSpan> spans) {
        if (spans == null || spans.size() < 2) return false;
        List<PauseSpan> copy = new java.util.ArrayList<>(spans);
        copy.sort((a, b) -> Long.compare(a.fromTs, b.fromTs));
        for (int i = 1; i < copy.size(); i++) {
            PauseSpan prev = copy.get(i - 1);
            PauseSpan cur = copy.get(i);
            long prevEnd = prev.resumeTs == null ? Long.MAX_VALUE : prev.resumeTs;
            if (prevEnd > cur.fromTs) return true;
            if (cur.resumeTs != null && cur.resumeTs < cur.fromTs) return true;
        }
        return false;
    }

    public static List<PauseSpan> empty() { return Collections.emptyList(); }
}
