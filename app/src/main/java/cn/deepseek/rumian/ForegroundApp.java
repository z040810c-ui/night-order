package cn.deepseek.rumian;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.os.Process;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 取当前前台应用：优先无障碍事件 + 实时窗口查询，其次 root dumpsys，再次 UsageStats。 */
public final class ForegroundApp {

    private static final Pattern PKG_IN_DUMPSYS =
            Pattern.compile("(?:u\\d+\\s+)([A-Za-z0-9_.]+)/[A-Za-z0-9_.$]+");

    private ForegroundApp() {}

    private static volatile String a11yPkg = null;
    private static volatile long a11yTs = 0;
    private static volatile boolean emergency = false;

    /** 最近一次识别结果与来源（用于日志/真机定位，不做放行依据）。 */
    public static volatile String lastPkg = null;
    public static volatile String lastSource = "NONE";
    public static volatile long lastTs = 0;
    public static volatile long lastAgeMs = -1;

    public static final String SRC_A11Y = "A11Y";
    public static final String SRC_A11Y_WIN = "A11Y_WIN";
    public static final String SRC_ROOT = "ROOT";
    public static final String SRC_USAGE = "USAGE";
    public static final String SRC_NONE = "NONE";
    /** AUD-05：USAGE 长时间无前台事件时维持上次已知前台（不当作未知误锁）。 */
    public static final String SRC_USAGE_KEEP = "USAGE_KEEP";

    public static void setEmergencyVisible(boolean v) { emergency = v; }
    public static boolean isEmergencyVisible() {
        return emergency || EmergencyUnlockActivity.isActiveNow() || RecoveryActivity.isActiveNow();
    }

    public static void setFromA11y(String pkg) {
        a11yPkg = pkg;
        a11yTs = System.currentTimeMillis();
    }

    /** 无障碍缓存有效期（兜底态 2.5s；连通态下实时查询为主，仅留 700ms 瞬态切换桥接）。 */
    public static final long A11Y_FRESH_MS = 2500L;
    public static final long A11Y_CONNECTED_FALLBACK_MS = 700L;

    /** 纯 JVM 可测：无障碍已连通时严禁借 USAGE_KEEP 延用前一个白名单包名，防止冷启动闪屏/游戏逃逸。 */
    public static boolean shouldUseUsageKeep(boolean a11yConnected, boolean hasUsagePerm) {
        return !a11yConnected && hasUsagePerm;
    }

    /** 纯 JVM 可测：无障碍连通下仅允许极短瞬态回退，未连通时维持 2.5s 事件缓存。 */
    public static long a11yFallbackFreshMs(boolean a11yConnected) {
        return a11yConnected ? A11Y_CONNECTED_FALLBACK_MS : A11Y_FRESH_MS;
    }

    private static String viaA11y(long freshMs) {
        if (a11yPkg != null && !a11yPkg.isEmpty()
                && System.currentTimeMillis() - a11yTs < freshMs) return a11yPkg;
        return null;
    }

    public static String get(Context c) {
        long t0 = System.currentTimeMillis();
        boolean a11yOn = A11yService.isConnected();
        boolean hasUsage = hasUsagePermission(c);
        // 无障碍连通时优先实时查询最顶层窗口，避免事件缓存在手势/冷启动切换后拖延复锁
        String pkg = null;
        String source = SRC_NONE;
        if (a11yOn) {
            pkg = A11yService.queryTopAppPackage(c);
            source = SRC_A11Y_WIN;
        }
        if (pkg == null || pkg.isEmpty()) {
            pkg = viaA11y(a11yFallbackFreshMs(a11yOn));
            source = SRC_A11Y;
        }
        if (pkg == null || pkg.isEmpty()) {
            pkg = viaRoot();
            source = SRC_ROOT;
        }
        if (pkg == null || pkg.isEmpty()) {
            if (hasUsage) pkg = viaUsage(c);
            source = SRC_USAGE;
        }
        // AUD-05：仅在「无障碍未连通 + 纯 USAGE 模式」下允许维持上一已知前台，
        // 避免无障碍连通期间因冷启动空白页/游戏/SplashScreen 导致永久放行前一个白名单应用。
        if ((pkg == null || pkg.isEmpty()) && shouldUseUsageKeep(a11yOn, hasUsage)) {
            String last = lastPkg;
            if (last != null && !last.isEmpty()) {
                pkg = last;
                source = SRC_USAGE_KEEP;
            }
        }
        if (pkg != null && pkg.isEmpty()) pkg = null;
        lastPkg = pkg;
        lastSource = pkg == null ? SRC_NONE : source;
        lastTs = t0;
        if (pkg == null) {
            lastAgeMs = -1;
        } else if (SRC_A11Y.equals(source)) {
            lastAgeMs = a11yTs <= 0 ? -1 : (System.currentTimeMillis() - a11yTs);
        } else {
            lastAgeMs = 0;   // A11Y_WIN/ROOT/USAGE 为即时查询，无缓存年龄
        }
        return pkg;
    }

    public static String debug() {
        return "fg=" + lastPkg + " source=" + lastSource + " ageMs=" + lastAgeMs
                + " a11yAge=" + (a11yTs <= 0 ? -1 : (System.currentTimeMillis() - a11yTs));
    }

    /** 当前是否只能靠 root 轮询（无障碍没开、也没有使用情况权限）。 */
    public static boolean rootOnly(Context c) {
        return !A11yService.isConnected() && !hasUsagePermission(c) && RootShell.available();
    }

    public static String viaRoot() {
        if (!RootShell.available()) return null;
        RootShell.Result r = RootShell.run(
                "dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'", 5000);
        if (!r.ok() || r.out.isEmpty()) return null;
        Matcher m = PKG_IN_DUMPSYS.matcher(r.out);
        if (m.find()) return m.group(1);
        return null;
    }

    public static boolean hasUsagePermission(Context c) {
        try {
            AppOpsManager aom = c.getSystemService(AppOpsManager.class);
            int mode;
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                mode = aom.unsafeCheckOpNoThrow(
                        AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName());
            } else {
                mode = aom.checkOpNoThrow(
                        AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName());
            }
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    /** UsageStats 回看窗口：不能用 20s，否则用户停留在同一 Activity 超过 20s 会识别为 null，
     * 从而把白名单应用/输入法误判为“未知前台”并弹锁机页。 */
    public static final long USAGE_LOOKBACK_MS = 10 * 60_000L;

    public static String viaUsage(Context c) {
        try {
            UsageStatsManager usm = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
            long now = System.currentTimeMillis();
            UsageEvents ev = usm.queryEvents(now - USAGE_LOOKBACK_MS, now);
            UsageEvents.Event e = new UsageEvents.Event();
            String last = null;
            long lastTs = 0;
            String selfPkg = c.getPackageName();
            boolean allowSelf = LockBaseActivity.isResumed() || isEmergencyVisible();
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                if (e.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED
                        && e.getTimeStamp() >= lastTs) {
                    String ePkg = e.getPackageName();
                    if (ePkg == null || ePkg.isEmpty()) continue;
                    if (Packages.isIme(c, ePkg)) continue;
                    if (cn.deepseek.rumian.logic.BlockPolicy.isTransientSystemOverlay(ePkg)) continue;
                    if (selfPkg.equals(ePkg) && !allowSelf) continue;
                    lastTs = e.getTimeStamp();
                    last = ePkg;
                }
            }
            return last;
        } catch (Exception e) {
            return null;
        }
    }
}
