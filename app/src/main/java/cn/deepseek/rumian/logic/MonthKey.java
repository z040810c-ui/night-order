package cn.deepseek.rumian.logic;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * 月份键工具（纯 Java，无 Android 依赖，可在 JVM 单测）。
 * month_key 格式 yyyy-MM，按指定时区计算。
 */
public final class MonthKey {

    private MonthKey() {}

    public static String of(long epochMs, String tzId) {
        TimeZone tz = TimeZone.getTimeZone(tzId == null ? "UTC" : tzId);
        Calendar c = Calendar.getInstance(tz);
        c.setTimeInMillis(epochMs);
        int y = c.get(Calendar.YEAR);
        int m = c.get(Calendar.MONTH) + 1;
        return String.format(java.util.Locale.US, "%04d-%02d", y, m);
    }

    /** b - a，单位为月（同一年 12 进位）。 */
    public static int monthsBetween(String a, String b) {
        if (a == null || b == null) return 0;
        int ay = year(a), am = month(a);
        int by = year(b), bm = month(b);
        return (by - ay) * 12 + (bm - am);
    }

    public static boolean isValid(String key) {
        if (key == null || key.length() != 7 || key.charAt(4) != '-') return false;
        try {
            int y = Integer.parseInt(key.substring(0, 4));
            int m = Integer.parseInt(key.substring(5, 7));
            return y >= 1970 && y <= 9999 && m >= 1 && m <= 12;
        } catch (Exception e) {
            return false;
        }
    }

    public static String max(String a, String b) {
        if (a == null) return b;
        if (b == null) return a;
        return monthsBetween(a, b) >= 0 ? b : a;
    }

    public static int year(String key) { return Integer.parseInt(key.substring(0, 4)); }

    public static int month(String key) { return Integer.parseInt(key.substring(5, 7)); }
}
