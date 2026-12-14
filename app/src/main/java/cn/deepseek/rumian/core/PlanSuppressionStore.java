package cn.deepseek.rumian.core;

import android.content.Context;
import android.content.SharedPreferences;

import cn.deepseek.rumian.data.PlanRuntimeDao;

/** 计划窗口抑制：SP 是 crash-safe 兜底，DB runtime 是读模型；终态记录才是最终权威。 */
public final class PlanSuppressionStore {

    public static final String SP = "rumian_prefs";
    public static final String K_DATE = "plan_suppress_sleep_date";
    public static final String K_REASON = "plan_suppress_reason";

    private PlanSuppressionStore() {}

    public static void suppress(Context c, String sleepDate, String reason, long now) {
        if (sleepDate == null) return;
        SharedPreferences.Editor e = c.getApplicationContext()
                .getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
                .putString(K_DATE, sleepDate)
                .putString(K_REASON, reason);
        e.commit();
        try {
            new PlanRuntimeDao(c).setSuppression(sleepDate, reason, now);
        } catch (Throwable ignored) {
            // DB 不可用时保留 SP 保守抑制
        }
    }

    public static String suppressedDate(Context c) {
        try {
            return c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE)
                    .getString(K_DATE, null);
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean isSuppressed(Context c, String sleepDate) {
        return sleepDate != null && sleepDate.equals(suppressedDate(c));
    }

    public static void clear(Context c) {
        c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE)
                .edit().remove(K_DATE).remove(K_REASON).commit();
    }
}
