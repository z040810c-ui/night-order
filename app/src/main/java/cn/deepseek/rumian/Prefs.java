package cn.deepseek.rumian;

import android.content.Context;
import android.content.SharedPreferences;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Set;

import cn.deepseek.rumian.logic.SleepSchedulePolicy;
import cn.deepseek.rumian.logic.SleepWindow;

/** 所有配置都落在 SharedPreferences，服务与界面共享。 */
public final class Prefs {

    private static final String NAME = "rumian_prefs";

    public static final String K_OVERLAY = "overlay_enabled";   // 模式A
    public static final String K_STRICT = "strict_enabled";     // 模式B（需 root）
    public static final String K_START = "start_min";           // 0-1439
    public static final String K_END = "end_min";
    public static final String K_WHITE = "whitelist";
    public static final String K_CODE = "code";
    public static final String K_MAX_HOURS = "max_hours";
    public static final String K_SANDBOX_PKG = "sandbox_pkg";
    public static final String K_SANDBOX_UNTIL = "sandbox_until";
    public static final String K_SUSPENDED = "suspended_pkgs";
    public static final String K_BYPASS_UNTIL = "bypass_until";
    public static final String K_LAST_STRICT = "last_strict";
    public static final String K_LOCK_HOME = "lock_home";
    public static final String K_COVER_KEYGUARD = "cover_keyguard";
    public static final String K_KEYGUARD_PERM_CONFIRMED = "keyguard_perm_confirmed";
    public static final String K_DND = "auto_dnd";
    public static final String K_MANUAL_UNTIL = "manual_until";
    public static final String K_DAILY_LIMIT = "daily_limit";
    public static final String K_OFF_DAY = "off_day";
    public static final String K_OFF_COUNT = "off_count";
    public static final String K_RECOVERY_GRACE = "recovery_grace_enabled";

    // v3 新增：防破功 / 灵活排程 / 跳过与推迟 / 睡前预告 / 白名单限时
    public static final String K_ANTI_TAMPER = "anti_tamper";
    public static final String K_DAYS_MASK = "days_mask";
    public static final String K_WEEKEND_ON = "weekend_enabled";
    public static final String K_WEEKEND_START = "weekend_start_min";
    public static final String K_WEEKEND_END = "weekend_end_min";
    public static final String K_SKIP_DATE = "skip_date";
    public static final String K_DELAY_DATE = "delay_date";
    public static final String K_DELAY_MIN = "delay_min";
    public static final String K_PRE_REMIND = "pre_remind";
    public static final String K_WHITE_LIMIT_MIN = "whitelist_limit_min";

    // v4 双主题外观：0 跟随系统，1 暗夜月影（默认），2 晨雾凝光
    public static final String K_THEME_MODE = "theme_mode";
    public static final int THEME_AUTO = 0;
    public static final int THEME_DARK = 1;
    public static final int THEME_LIGHT = 2;

    // v4.1 夜间临时放行（可调次数 ≤ 3 次/晚 · 单次 ≤ 20 分钟，自动复锁）
    public static final String K_TEMP_PASS_UNTIL = "temp_pass_until";
    public static final String K_TEMP_PASS_NIGHT = "temp_pass_night";
    public static final String K_TEMP_PASS_COUNT = "temp_pass_count";
    public static final String K_TEMP_PASS_LIMIT = "temp_pass_limit";
    public static final String K_TEMP_PASS_DUR_MIN = "temp_pass_dur_min";

    private Prefs() {}

    public static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static boolean overlay(Context c) { return sp(c).getBoolean(K_OVERLAY, false); }
    public static boolean strict(Context c) { return sp(c).getBoolean(K_STRICT, false); }

    public static void setOverlay(Context c, boolean v) {
        sp(c).edit().putBoolean(K_OVERLAY, v).apply();
    }
    public static void setStrict(Context c, boolean v) {
        sp(c).edit().putBoolean(K_STRICT, v).apply();
    }

    public static int startMin(Context c) { return sp(c).getInt(K_START, 23 * 60 + 30); }
    public static int endMin(Context c) { return sp(c).getInt(K_END, 7 * 60); }
    public static void setWindow(Context c, int start, int end) {
        sp(c).edit().putInt(K_START, start).putInt(K_END, end).apply();
    }

    public static int daysMask(Context c) { return sp(c).getInt(K_DAYS_MASK, SleepSchedulePolicy.ALL_DAYS_MASK); }
    public static void setDaysMask(Context c, int mask) {
        int clamped = mask <= 0 ? SleepSchedulePolicy.ALL_DAYS_MASK : (mask & 127);
        sp(c).edit().putInt(K_DAYS_MASK, clamped).apply();
    }

    public static boolean weekendEnabled(Context c) { return sp(c).getBoolean(K_WEEKEND_ON, false); }
    public static void setWeekendEnabled(Context c, boolean v) { sp(c).edit().putBoolean(K_WEEKEND_ON, v).apply(); }
    public static int weekendStartMin(Context c) { return sp(c).getInt(K_WEEKEND_START, 30); }
    public static int weekendEndMin(Context c) { return sp(c).getInt(K_WEEKEND_END, 9 * 60); }
    public static void setWeekendWindow(Context c, int start, int end) {
        sp(c).edit().putInt(K_WEEKEND_START, start).putInt(K_WEEKEND_END, end).apply();
    }

    public static String skipDate(Context c) { return sp(c).getString(K_SKIP_DATE, ""); }
    public static void setSkipDate(Context c, String d) { sp(c).edit().putString(K_SKIP_DATE, d == null ? "" : d).apply(); }

    public static String delayDate(Context c) { return sp(c).getString(K_DELAY_DATE, ""); }
    public static int delayMin(Context c) { return sp(c).getInt(K_DELAY_MIN, 0); }
    public static void setDelay(Context c, String d, int min) {
        sp(c).edit().putString(K_DELAY_DATE, d == null ? "" : d).putInt(K_DELAY_MIN, Math.max(0, min)).apply();
    }

    public static boolean preRemind(Context c) { return sp(c).getBoolean(K_PRE_REMIND, true); }
    public static void setPreRemind(Context c, boolean v) { sp(c).edit().putBoolean(K_PRE_REMIND, v).apply(); }

    public static boolean antiTamper(Context c) { return sp(c).getBoolean(K_ANTI_TAMPER, true); }
    public static void setAntiTamper(Context c, boolean v) { sp(c).edit().putBoolean(K_ANTI_TAMPER, v).apply(); }

    public static int whiteLimitMin(Context c) { return sp(c).getInt(K_WHITE_LIMIT_MIN, 0); }
    public static void setWhiteLimitMin(Context c, int min) {
        sp(c).edit().putInt(K_WHITE_LIMIT_MIN, Math.max(0, min)).apply();
    }

    public static int themeMode(Context c) { return sp(c).getInt(K_THEME_MODE, THEME_DARK); }
    public static void setThemeMode(Context c, int mode) {
        int m = (mode >= THEME_AUTO && mode <= THEME_LIGHT) ? mode : THEME_DARK;
        sp(c).edit().putInt(K_THEME_MODE, m).commit();
    }

    public static long tempPassUntil(Context c) { return sp(c).getLong(K_TEMP_PASS_UNTIL, 0L); }
    public static String tempPassNight(Context c) { return sp(c).getString(K_TEMP_PASS_NIGHT, ""); }

    public static int tempPassLimit(Context c) {
        return cn.deepseek.rumian.logic.TempPassPolicy.clampLimit(
                sp(c).getInt(K_TEMP_PASS_LIMIT, cn.deepseek.rumian.logic.TempPassPolicy.DEFAULT_LIMIT_PER_NIGHT));
    }

    public static void setTempPassLimit(Context c, int limit) {
        sp(c).edit().putInt(K_TEMP_PASS_LIMIT,
                cn.deepseek.rumian.logic.TempPassPolicy.clampLimit(limit)).apply();
    }

    public static int tempPassDurationMin(Context c) {
        return cn.deepseek.rumian.logic.TempPassPolicy.clampDurationMin(
                sp(c).getInt(K_TEMP_PASS_DUR_MIN, cn.deepseek.rumian.logic.TempPassPolicy.DEFAULT_DURATION_MIN));
    }

    public static void setTempPassDurationMin(Context c, int minutes) {
        sp(c).edit().putInt(K_TEMP_PASS_DUR_MIN,
                cn.deepseek.rumian.logic.TempPassPolicy.clampDurationMin(minutes)).apply();
    }

    public static int tempPassUsedTonight(Context c) {
        String night = targetNightDate(c);
        String storedNight = tempPassNight(c);
        int rawCount = sp(c).getInt(K_TEMP_PASS_COUNT, -1);
        if (rawCount < 0) {
            rawCount = (night != null && !night.isEmpty() && night.equals(storedNight)) ? 1 : 0;
        }
        return cn.deepseek.rumian.logic.TempPassPolicy.usedCountForNight(night, storedNight, rawCount);
    }

    public static int tempPassRemainingTonight(Context c) {
        return cn.deepseek.rumian.logic.TempPassPolicy.remainingCount(
                targetNightDate(c), tempPassNight(c), tempPassUsedTonight(c), tempPassLimit(c));
    }

    public static boolean isTempPassActive(Context c) {
        return cn.deepseek.rumian.logic.TempPassPolicy.isActive(
                System.currentTimeMillis(), tempPassUntil(c));
    }

    public static boolean canUseTempPassTonight(Context c) {
        return cn.deepseek.rumian.logic.TempPassPolicy.canUse(
                targetNightDate(c), tempPassNight(c),
                tempPassUsedTonight(c), tempPassLimit(c),
                System.currentTimeMillis(), tempPassUntil(c));
    }

    public static void startTempPass(Context c, String nightDate, long durationMs) {
        long clampedMs = cn.deepseek.rumian.logic.TempPassPolicy.clampDurationMs(durationMs);
        long until = System.currentTimeMillis() + clampedMs;
        int prevUsed = (nightDate != null && !nightDate.isEmpty() && nightDate.equals(tempPassNight(c)))
                ? tempPassUsedTonight(c)
                : 0;
        sp(c).edit()
                .putLong(K_TEMP_PASS_UNTIL, until)
                .putString(K_TEMP_PASS_NIGHT, nightDate == null ? "" : nightDate)
                .putInt(K_TEMP_PASS_COUNT, prevUsed + 1)
                .commit();
    }

    public static void endTempPassNow(Context c) {
        sp(c).edit().putLong(K_TEMP_PASS_UNTIL, 0L).commit();
    }

    /** 今晚对应要操作的 sleepDate（先看当前是否在窗内，否则取未来 24h 内即将开始的那晚或今天）。 */
    public static String targetNightDate(Context c) {
        long now = System.currentTimeMillis();
        ZoneId z = ZoneId.systemDefault();
        SleepWindow cur = SleepSchedulePolicy.currentWindow(
                startMin(c), endMin(c), daysMask(c),
                weekendEnabled(c), weekendStartMin(c), weekendEndMin(c),
                "", delayDate(c), delayMin(c), now, z);
        if (cur != null) return cur.sleepDate;
        SleepWindow nxt = SleepSchedulePolicy.nextWindow(
                startMin(c), endMin(c), daysMask(c),
                weekendEnabled(c), weekendStartMin(c), weekendEndMin(c),
                "", delayDate(c), delayMin(c), now, z);
        if (nxt != null && nxt.startTs - now < 24 * 3600_000L) return nxt.sleepDate;
        return LocalDate.now(z).toString();
    }

    public static boolean isTonightSkipped(Context c) {
        String s = skipDate(c);
        return s != null && !s.isEmpty() && s.equals(targetNightDate(c));
    }

    public static int tonightDelayMin(Context c) {
        String d = delayDate(c);
        return (d != null && !d.isEmpty() && d.equals(targetNightDate(c))) ? delayMin(c) : 0;
    }

    public static Set<String> whitelist(Context c) {
        Set<String> s = sp(c).getStringSet(K_WHITE, null);
        return s == null ? new HashSet<>() : new HashSet<>(s);
    }
    public static void setWhitelist(Context c, Set<String> s) {
        sp(c).edit().putStringSet(K_WHITE, new HashSet<>(s)).apply();
    }

    public static String code(Context c) { return sp(c).getString(K_CODE, "0000"); }
    public static void setCode(Context c, String v) { sp(c).edit().putString(K_CODE, v).apply(); }

    public static int maxHours(Context c) { return sp(c).getInt(K_MAX_HOURS, 12); }
    public static void setMaxHours(Context c, int v) { sp(c).edit().putInt(K_MAX_HOURS, v).apply(); }

    public static String sandboxPkg(Context c) { return sp(c).getString(K_SANDBOX_PKG, null); }
    public static long sandboxUntil(Context c) { return sp(c).getLong(K_SANDBOX_UNTIL, 0L); }
    public static void setSandbox(Context c, String pkg, long until) {
        sp(c).edit().putString(K_SANDBOX_PKG, pkg).putLong(K_SANDBOX_UNTIL, until).apply();
    }

    public static Set<String> suspended(Context c) {
        Set<String> s = sp(c).getStringSet(K_SUSPENDED, null);
        return s == null ? new HashSet<>() : new HashSet<>(s);
    }
    public static void setSuspended(Context c, Set<String> s) {
        sp(c).edit().putStringSet(K_SUSPENDED, new HashSet<>(s)).apply();
    }

    public static long bypassUntil(Context c) { return sp(c).getLong(K_BYPASS_UNTIL, 0L); }
    public static void setBypassUntil(Context c, long v) { sp(c).edit().putLong(K_BYPASS_UNTIL, v).commit(); }

    public static boolean recoveryGraceEnabled(Context c) {
        return sp(c).getBoolean(K_RECOVERY_GRACE, true);
    }
    public static void setRecoveryGraceEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean(K_RECOVERY_GRACE, v).apply();
    }

    public static boolean lockHome(Context c) { return sp(c).getBoolean(K_LOCK_HOME, true); }
    public static void setLockHome(Context c, boolean v) { sp(c).edit().putBoolean(K_LOCK_HOME, v).apply(); }

    public static boolean coverKeyguard(Context c) { return sp(c).getBoolean(K_COVER_KEYGUARD, true); }
    public static void setCoverKeyguard(Context c, boolean v) { sp(c).edit().putBoolean(K_COVER_KEYGUARD, v).apply(); }

    public static boolean keyguardPermConfirmed(Context c) { return sp(c).getBoolean(K_KEYGUARD_PERM_CONFIRMED, false); }
    public static void setKeyguardPermConfirmed(Context c, boolean v) { sp(c).edit().putBoolean(K_KEYGUARD_PERM_CONFIRMED, v).apply(); }

    public static boolean autoDnd(Context c) { return sp(c).getBoolean(K_DND, true); }
    public static void setAutoDnd(Context c, boolean v) { sp(c).edit().putBoolean(K_DND, v).apply(); }

    public static long manualUntil(Context c) { return sp(c).getLong(K_MANUAL_UNTIL, 0L); }
    public static void setManualUntil(Context c, long v) { sp(c).edit().putLong(K_MANUAL_UNTIL, v).commit(); }
    public static boolean manualActive(Context c) { return manualUntil(c) > System.currentTimeMillis(); }

    /** 时间段判断，支持跨零点。start==end 视为不生效。 */
    public static boolean inWindow(int nowMin, int start, int end) {
        if (start == end) return false;
        if (start < end) return nowMin >= start && nowMin < end;
        return nowMin >= start || nowMin < end;
    }

    public static boolean inWindowNow(Context c) {
        long now = System.currentTimeMillis();
        return SleepSchedulePolicy.currentWindow(
                startMin(c), endMin(c), daysMask(c),
                weekendEnabled(c), weekendStartMin(c), weekendEndMin(c),
                skipDate(c), delayDate(c), delayMin(c),
                now, ZoneId.systemDefault()) != null;
    }

    public static String fmt(int minOfDay) {
        int h = (minOfDay / 60) % 24;
        int m = minOfDay % 60;
        return String.format(java.util.Locale.US, "%02d:%02d", h, m);
    }

    public static int dailyLimit(Context c) { return sp(c).getInt(K_DAILY_LIMIT, 1); }
    public static void setDailyLimit(Context c, int v) { sp(c).edit().putInt(K_DAILY_LIMIT, v).apply(); }

    private static String today() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        return String.format(java.util.Locale.US, "%04d%02d%02d",
                cal.get(java.util.Calendar.YEAR),
                cal.get(java.util.Calendar.MONTH) + 1,
                cal.get(java.util.Calendar.DAY_OF_MONTH));
    }

    public static int offCountToday(Context c) {
        String day = sp(c).getString(K_OFF_DAY, "");
        if (!day.equals(today())) return 0;
        return sp(c).getInt(K_OFF_COUNT, 0);
    }

    public static void incOffCount(Context c) {
        String day = today();
        int n = offCountToday(c) + 1;
        sp(c).edit().putString(K_OFF_DAY, day).putInt(K_OFF_COUNT, n).apply();
    }

    /** 距离下一个有效开始时间是否在 60 分钟内。 */
    public static boolean inPreLockHour(Context c) {
        if (!(overlay(c) || strict(c))) return false;
        long now = System.currentTimeMillis();
        SleepWindow next = SleepSchedulePolicy.nextWindow(
                startMin(c), endMin(c), daysMask(c),
                weekendEnabled(c), weekendStartMin(c), weekendEndMin(c),
                skipDate(c), delayDate(c), delayMin(c),
                now, ZoneId.systemDefault());
        if (next == null) return false;
        long diff = next.startTs - now;
        return diff > 0 && diff <= 60 * 60_000L;
    }

    /** 现在是否处于锁定状态（手动锁机或自动时间窗内）。 */
    public static boolean lockedNow(Context c) {
        if (manualActive(c)) return true;
        return (overlay(c) || strict(c)) && inWindowNow(c);
    }

    /** 下一个 "每天的这个时刻" 的时间戳。 */
    public static long nextOccurrence(int minOfDay) {
        java.util.Calendar now = java.util.Calendar.getInstance();
        java.util.Calendar t = java.util.Calendar.getInstance();
        t.set(java.util.Calendar.HOUR_OF_DAY, minOfDay / 60);
        t.set(java.util.Calendar.MINUTE, minOfDay % 60);
        t.set(java.util.Calendar.SECOND, 0);
        t.set(java.util.Calendar.MILLISECOND, 0);
        if (!t.after(now)) t.add(java.util.Calendar.DAY_OF_YEAR, 1);
        return t.getTimeInMillis();
    }
}
