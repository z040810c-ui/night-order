package cn.deepseek.rumian.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;

import cn.deepseek.rumian.logic.BootIdentityPolicy;

/**
 * 启动实例识别（v4 §7.1 / §9）。
 *
 * 优先级：BOOT_COUNT（可读即权威）→ elapsed 重置/墙钟一致性 → UNVERIFIED（按新实例保守处理，禁止复用旧 elapsed）。
 * 同时持久化 last_pid / last_elapsed / last_wall 供下次判定。
 */
public final class BootSessionManager {

    public static final class Info {
        public String bootToken = "unknown";
        public boolean bootCountAvailable;
        public boolean sameBoot;
        public boolean newBoot;
        public boolean unverified;
        public String anomaly;
        public String reason;
        @Override public String toString() {
            return "token=" + bootToken + " same=" + sameBoot + " new=" + newBoot
                    + " unverified=" + unverified + " anomaly=" + anomaly + " reason=" + reason;
        }
    }

    private BootSessionManager() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("rumian_prefs", Context.MODE_PRIVATE);
    }

    /** 读取 BOOT_COUNT；不可读返回 -1。 */
    public static int readBootCount(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
            }
        } catch (Throwable ignored) {}
        return -1;
    }

    public static Info current(Context c) {
        SharedPreferences p = sp(c);
        Info info = new Info();
        long nowWall = System.currentTimeMillis();
        long nowElapsed = SystemClock.elapsedRealtime();
        int bc = readBootCount(c);
        String prevToken = p.getString("last_boot_token", null);
        long lastElapsed = p.getLong("last_elapsed_ms", 0L);
        long lastWall = p.getLong("last_wall_ms", 0L);

        if (bc >= 0) {
            info.bootCountAvailable = true;
            info.bootToken = "bc:" + bc;
            if (prevToken != null && prevToken.startsWith("bc:")) {
                info.sameBoot = prevToken.equals(info.bootToken);
                info.newBoot = !info.sameBoot;
                info.reason = "boot_count";
            } else {
                // 升级/首次记录：按进程内 elapsed 推断（无历史则视为新实例）
                info.newBoot = lastElapsed <= 0;
                info.sameBoot = !info.newBoot;
                info.reason = "boot_count_first_seen";
            }
        } else {
            BootIdentityPolicy.Inputs in = new BootIdentityPolicy.Inputs();
            in.bootCountAvailable = false;
            in.lastElapsed = lastElapsed;
            in.nowElapsed = nowElapsed;
            in.lastWall = lastWall;
            in.nowWall = nowWall;
            BootIdentityPolicy.Result r = BootIdentityPolicy.decide(in);
            info.bootToken = "unknown";
            info.sameBoot = r.identity == BootIdentityPolicy.Identity.SAME_BOOT;
            info.newBoot = r.identity == BootIdentityPolicy.Identity.NEW_BOOT;
            info.unverified = r.identity == BootIdentityPolicy.Identity.UNVERIFIED;
            info.anomaly = r.anomaly;
            info.reason = r.reason;
            if (info.unverified) {
                // 保守：UNVERIFIED 按新实例处理（禁止复用旧 elapsed）
                info.newBoot = true;
            }
        }

        p.edit()
                .putString("last_boot_token", info.bootToken)
                .putLong("last_elapsed_ms", nowElapsed)
                .putLong("last_wall_ms", nowWall)
                .commit();
        return info;
    }

    /** 记录当前时刻（用于 elapsed/墙钟基线刷新，不改变判定）。 */
    public static void touch(Context c) {
        sp(c).edit()
                .putLong("last_elapsed_ms", SystemClock.elapsedRealtime())
                .putLong("last_wall_ms", System.currentTimeMillis())
                .putString("last_boot_token",
                        sparkToken(c))
                .commit();
    }

    public static String sparkToken(Context c) {
        int bc = readBootCount(c);
        return bc >= 0 ? "bc:" + bc : "unknown";
    }
}
