package cn.deepseek.rumian.core;

import android.content.Context;
import android.content.SharedPreferences;

import cn.deepseek.rumian.BuildConfig;

/**
 * 仅 Debug/Test 生效的恢复故障注入（release 恒 false）。
 * 用于验证：Service 停止失败、DB 不可用、Launcher 启动失败、清理后崩溃。
 */
public final class RecoveryFaults {

    public static final String K = "fault_rec";
    public static final String STOP_SERVICE = "stop_service";
    public static final String DB = "db";
    public static final String LAUNCHER = "launcher";
    public static final String CRASH_AFTER_CLEAR = "crash_after_clear";

    private RecoveryFaults() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("rumian_prefs", Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c, String name) {
        if (!BuildConfig.DEBUG) return false;
        try {
            return name.equals(sp(c).getString(K, ""));
        } catch (Throwable t) {
            return false;
        }
    }

    public static void set(Context c, String name) {
        if (!BuildConfig.DEBUG) return;
        sp(c).edit().putString(K, name == null ? "" : name).commit();
    }

    public static String current(Context c) {
        if (!BuildConfig.DEBUG) return "release";
        return sp(c).getString(K, "");
    }
}
