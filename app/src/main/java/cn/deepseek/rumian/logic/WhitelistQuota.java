package cn.deepseek.rumian.logic;

import java.util.HashMap;
import java.util.Map;

/**
 * 锁期内白名单应用限时配额跟踪（纯内存逻辑：单次锁期累计，结束自动清零）。
 */
public final class WhitelistQuota {

    private static final long MAX_STEP_MS = 5000L;
    private final Map<String, Long> usedMsByPkg = new HashMap<>();

    public synchronized void addUsage(String pkg, long deltaMs) {
        if (pkg == null || pkg.isEmpty() || deltaMs <= 0) return;
        long clamped = Math.min(deltaMs, MAX_STEP_MS);
        long prev = usedMsByPkg.getOrDefault(pkg, 0L);
        usedMsByPkg.put(pkg, prev + clamped);
    }

    public synchronized long usedMs(String pkg) {
        if (pkg == null) return 0L;
        return usedMsByPkg.getOrDefault(pkg, 0L);
    }

    public synchronized long remainingMs(String pkg, long limitMs) {
        if (limitMs <= 0) return Long.MAX_VALUE;
        return Math.max(0L, limitMs - usedMs(pkg));
    }

    public synchronized boolean isExpired(String pkg, long limitMs) {
        if (limitMs <= 0) return false;
        return usedMs(pkg) >= limitMs;
    }

    public synchronized void reset() {
        usedMsByPkg.clear();
    }
}
