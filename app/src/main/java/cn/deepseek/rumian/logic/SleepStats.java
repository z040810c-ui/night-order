package cn.deepseek.rumian.logic;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * M2 统计（纯逻辑）：只接受真实 sleep_records；暂停日跳过；异常单列。
 * 终态优先级：CANCELLED > INTERRUPTED_RECOVERY > ANOMALY > COMPLETED > MISSED。
 */
public final class SleepStats {

    public static final class Record {
        public final String sleepDate;
        public final String status;
        public Record(String sleepDate, String status) {
            this.sleepDate = sleepDate;
            this.status = status;
        }
    }

    public static final class Summary {
        public int completed;
        public int cancelled;
        public int interruptedRecovery;
        public int missed;
        public int anomaly;
        public int pausedSkipped;
        public int streak;
        public double completionRate;
        public String todayStatus = "—";
        public boolean hasData;

        @Override public String toString() {
            return "Summary{completed=" + completed + ",cancelled=" + cancelled
                    + ",recovery=" + interruptedRecovery + ",missed=" + missed
                    + ",anomaly=" + anomaly + ",paused=" + pausedSkipped
                    + ",rate=" + completionRate + ",streak=" + streak + "}";
        }
    }

    private SleepStats() {}

    /** @param pausedDates 真实处于暂停的 sleep_date（来自 pause 时间线，不能由缺记录推断） */
    public static Summary summarize(List<Record> records, Set<String> pausedDates) {
        Summary s = new Summary();
        Map<String, String> byDate = new HashMap<>();
        if (records != null) {
            for (Record r : records) {
                if (r == null || r.sleepDate == null || r.status == null) continue;
                byDate.put(r.sleepDate, r.status);
            }
        }
        Set<String> pause = pausedDates == null ? new HashSet<>() : pausedDates;
        for (Map.Entry<String, String> e : byDate.entrySet()) {
            switch (e.getValue()) {
                case "COMPLETED": s.completed++; break;
                case "CANCELLED": s.cancelled++; break;
                case "INTERRUPTED_RECOVERY": s.interruptedRecovery++; break;
                case "MISSED": s.missed++; break;
                case "ANOMALY": s.anomaly++; break;
                default: break;
            }
        }
        int denom = s.completed + s.cancelled + s.interruptedRecovery + s.missed;
        s.completionRate = denom == 0 ? 0d : (s.completed * 1.0 / denom);
        s.hasData = denom > 0 || s.anomaly > 0;
        s.todayStatus = byDate.containsKey(LocalDate.now().toString())
                ? byDate.get(LocalDate.now().toString()) : "—";
        s.streak = streak(byDate, pause);
        return s;
    }

    /** 从最早记录到最近记录逐日计算；暂停日跳过；异常/取消/恢复/缺失打断。 */
    private static int streak(Map<String, String> byDate, Set<String> paused) {
        if (byDate.isEmpty()) return 0;
        List<String> dates = new ArrayList<>(byDate.keySet());
        dates.sort(String::compareTo);
        LocalDate start = LocalDate.parse(dates.get(0));
        LocalDate end = LocalDate.parse(dates.get(dates.size() - 1));
        int best = 0, cur = 0;
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            String key = d.toString();
            if (paused.contains(key)) continue; // 跳过：不增不减不断
            String status = byDate.get(key);
            if (status == null) { cur = 0; continue; }
            if ("COMPLETED".equals(status)) {
                cur++;
                best = Math.max(best, cur);
            } else {
                cur = 0; // CANCELLED/RECOVERY/MISSED/ANOMALY 均打断
            }
        }
        return best;
    }
}
