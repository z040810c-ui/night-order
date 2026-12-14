package cn.deepseek.rumian.core;

import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import cn.deepseek.rumian.ForegroundApp;
import cn.deepseek.rumian.Packages;

/** 本地统计最近一晚睡前黄金时段（约 21:00–00:30 / 近 24 小时晚间）前台耗时 Top 3 应用，零联网。 */
public final class BedtimeUsageAnalyzer {

    public static final class AppUsage {
        public final String pkg;
        public final String label;
        public final int minutes;
        public final int sharePct;

        AppUsage(String pkg, String label, int minutes, int sharePct) {
            this.pkg = pkg;
            this.label = label;
            this.minutes = minutes;
            this.sharePct = sharePct;
        }
    }

    private BedtimeUsageAnalyzer() {}

    public static List<AppUsage> topBedtimeApps(Context c) {
        List<AppUsage> out = new ArrayList<>();
        if (c == null || !ForegroundApp.hasUsagePermission(c)) return out;
        try {
            UsageStatsManager usm = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return out;
            long now = System.currentTimeMillis();
            long start = now - 24 * 3600_000L;
            // 若昨晚 21:00 到今日 02:00 的窗口在过去 24h 内，优先定位到该睡前时段
            Calendar cal = Calendar.getInstance();
            if (cal.get(Calendar.HOUR_OF_DAY) < 21) {
                cal.add(Calendar.DAY_OF_YEAR, -1);
            }
            cal.set(Calendar.HOUR_OF_DAY, 21);
            cal.set(Calendar.MINUTE, 0);
            cal.set(Calendar.SECOND, 0);
            long nightStart = cal.getTimeInMillis();
            long nightEnd = Math.min(now, nightStart + 5 * 3600_000L);
            if (nightEnd - nightStart >= 30 * 60_000L) {
                start = nightStart;
                now = nightEnd;
            }

            List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, now);
            if (stats == null || stats.isEmpty()) return out;

            String self = c.getPackageName();
            Map<String, Long> totals = new HashMap<>();
            long sumAll = 0L;
            for (UsageStats s : stats) {
                if (s == null || s.getPackageName() == null) continue;
                String pkg = s.getPackageName();
                long fg = s.getTotalTimeInForeground();
                if (fg < 60_000L) continue; // 不足 1 分钟忽略
                if (pkg.equals(self) || Packages.isLauncher(c, pkg)
                        || Packages.isAlwaysAllowed(c, pkg)) continue;
                long prev = totals.getOrDefault(pkg, 0L);
                long merged = Math.max(prev, fg);
                totals.put(pkg, merged);
            }
            for (long v : totals.values()) sumAll += v;
            if (sumAll <= 0) return out;

            List<Map.Entry<String, Long>> sorted = new ArrayList<>(totals.entrySet());
            Collections.sort(sorted, (a, b) -> Long.compare(b.getValue(), a.getValue()));
            int limit = Math.min(3, sorted.size());
            for (int i = 0; i < limit; i++) {
                String pkg = sorted.get(i).getKey();
                long ms = sorted.get(i).getValue();
                int mins = Math.max(1, (int) (ms / 60_000L));
                int pct = Math.max(1, Math.min(100, (int) Math.round(ms * 100.0 / sumAll)));
                out.add(new AppUsage(pkg, Packages.labelOf(c, pkg), mins, pct));
            }
        } catch (Throwable ignored) {}
        return out;
    }
}
