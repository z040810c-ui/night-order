package cn.deepseek.rumian.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import cn.deepseek.rumian.BuildConfig;

/** 仅 debug 生效的崩溃注入，用于验证 T4 各崩溃点的对账规则。 */
public final class CrashInjector {

    public static final String K = "crash_point";
    public static final String BEFORE_T40 = "BEFORE_T40";
    public static final String AFTER_T40 = "AFTER_T40";
    public static final String AFTER_T41 = "AFTER_T41";
    public static final String AFTER_T42 = "AFTER_T42";
    public static final String AFTER_T43 = "AFTER_T43";
    public static final String AFTER_T44 = "AFTER_T44";
    public static final String BEFORE_T5 = "BEFORE_T5";
    public static final String AFTER_T5_MARK = "AFTER_T5_MARK";

    private CrashInjector() {}

    public static void maybeCrash(Context c, String point) {
        if (!BuildConfig.DEBUG) return;
        try {
            SharedPreferences sp = c.getSharedPreferences("rumian_prefs", Context.MODE_PRIVATE);
            String target = sp.getString(K, "");
            if (point.equals(target)) {
                sp.edit().putString(K, "").commit();
                Log.e("rumian", "CRASH_INJECTED at " + point);
                android.os.Process.killProcess(android.os.Process.myPid());
            }
        } catch (Throwable ignored) {}
    }
}
