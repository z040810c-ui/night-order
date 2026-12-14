package cn.deepseek.rumian.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;

/**
 * 运行时锁状态（E1，权威层）。只允许 LockManager / RecoveryManager / BootReceiver 调用。
 * 使用同步 commit()，避免进程崩溃时丢失状态。
 */
public final class LockStateStore {

    private static final String SP = "rumian_prefs";
    public static final String K_MANUAL = "manual_until";
    public static final String K_BYPASS = "bypass_until";
    private static final String K_DURATION = "lock_duration_ms";
    private static final String K_START_ELAPSED = "lock_start_elapsed";
    private static final String K_END_WALL = "lock_end_wall";
    private static final String K_BOOT_TOKEN = "lock_boot_token";
    private static final String K_TASK_ID = "lock_task_id";
    private static final String K_SESSION_ID = "lock_session_id";
    private static final String K_LAST_PID = "last_pid";
    private static final String K_LAST_BOOT_TOKEN = "last_boot_token";
    private static final String K_CREATED_WALL = "lock_created_wall";
    private static final String K_SAVED_REM = "lock_saved_remaining_ms";
    private static final String K_ANOMALY = "lock_anomaly_count";
    private static final String K_BOOT_RECOVERY = "lock_boot_recovery_count";
    private static final String K_LIFETIME_RECOVERED = "lock_lifetime_recovered";
    private static final String K_LAST_ELAPSED = "last_elapsed_ms";
    private static final String K_LAST_WALL = "last_wall_ms";
    private static final String K_GENERATION = "lock_runtime_generation";

    private LockStateStore() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    // ---------------- 运行时锁状态 ----------------

    public static boolean isRuntimeLocked(Context c) {
        SharedPreferences p = sp(c);
        long now = System.currentTimeMillis();
        long bypass = p.getLong(K_BYPASS, 0L);
        if (bypass > now) return false;
        return p.getLong(K_MANUAL, 0L) > now;
    }

    public static long manualUntil(Context c) { return sp(c).getLong(K_MANUAL, 0L); }
    public static long sessionId(Context c) { return sp(c).getLong(K_SESSION_ID, -1L); }
    /** runtime 代次：每次创建/清理/切换递增，用于 R1 条件清理。 */
    public static long generation(Context c) { return sp(c).getLong(K_GENERATION, 0L); }
    public static long endWall(Context c) { return sp(c).getLong(K_END_WALL, 0L); }
    public static long durationMs(Context c) { return sp(c).getLong(K_DURATION, 0L); }
    public static long startElapsed(Context c) { return sp(c).getLong(K_START_ELAPSED, 0L); }
    public static String taskId(Context c) { return sp(c).getString(K_TASK_ID, null); }
    public static String bootTokenOfLock(Context c) { return sp(c).getString(K_BOOT_TOKEN, null); }

    /** 写入手动锁定运行时状态（commit 同步）。 */
    public static synchronized boolean applyManualLock(Context c, long durationMs, long startElapsed,
                                          long endWall, String bootToken,
                                          String taskId, long sessionId) {
        long createdWall = endWall - durationMs;
        long nextGen = generation(c) + 1;
        return sp(c).edit()
                .putLong(K_MANUAL, endWall)
                .putLong(K_DURATION, durationMs)
                .putLong(K_START_ELAPSED, startElapsed)
                .putLong(K_END_WALL, endWall)
                .putString(K_BOOT_TOKEN, bootToken)
                .putString(K_TASK_ID, taskId)
                .putLong(K_SESSION_ID, sessionId)
                .putLong(K_CREATED_WALL, createdWall)
                .putLong(K_SAVED_REM, durationMs)
                .putInt(K_ANOMALY, 0)
                .putInt(K_BOOT_RECOVERY, 0)
                .putBoolean(K_LIFETIME_RECOVERED, false)
                .putLong(K_GENERATION, nextGen)
                .commit();
    }

    public static long createdWall(Context c) { return sp(c).getLong(K_CREATED_WALL, 0L); }
    /** saved_remaining_ms；<0 表示不可用（从未成功持久化）。 */
    public static long savedRemaining(Context c) { return sp(c).getLong(K_SAVED_REM, -1L); }
    public static void setSavedRemaining(Context c, long v) {
        sp(c).edit().putLong(K_SAVED_REM, v).commit();
    }
    public static int anomalyCount(Context c) { return sp(c).getInt(K_ANOMALY, 0); }
    public static void setAnomalyCount(Context c, int v) {
        sp(c).edit().putInt(K_ANOMALY, v).commit();
    }
    public static int bootRecoveryCount(Context c) { return sp(c).getInt(K_BOOT_RECOVERY, 0); }
    public static void setBootRecoveryCount(Context c, int v) {
        sp(c).edit().putInt(K_BOOT_RECOVERY, v).commit();
    }
    public static boolean lifetimeRecovered(Context c) {
        return sp(c).getBoolean(K_LIFETIME_RECOVERED, false);
    }
    public static void setLifetimeRecovered(Context c, boolean v) {
        sp(c).edit().putBoolean(K_LIFETIME_RECOVERED, v).commit();
    }
    public static long lastElapsedSeen(Context c) { return sp(c).getLong(K_LAST_ELAPSED, 0L); }
    public static long lastWallSeen(Context c) { return sp(c).getLong(K_LAST_WALL, 0L); }
    public static void setLastSeen(Context c, long elapsed, long wall) {
        sp(c).edit().putLong(K_LAST_ELAPSED, elapsed).putLong(K_LAST_WALL, wall).commit();
    }
    public static String lastBootToken(Context c) { return sp(c).getString(K_LAST_BOOT_TOKEN, null); }

    /** 清运行时锁（恢复/解锁用）。commit 同步；runtime generation 递增。 */
    public static synchronized boolean clearRuntime(Context c) {
        long nextGen = generation(c) + 1;
        long next = nextGen;
        // 先写 nextGen-1 的等价 generation 增量；若原值已是 max 则保持原值+1 语义。
        // 这里直接把新值写为旧值+1，保证每次清理都推进 generation。
        return clearRuntimeInternal(c, next);
    }

    /** 只有 generation 匹配时才清理；用于 Recovery R1，避免误清 R0 之后新建的 MANUAL。 */
    public static synchronized boolean clearRuntimeIfGeneration(Context c, long expectedGeneration) {
        if (generation(c) != expectedGeneration) return false;
        long next = generation(c) + 1;
        return clearRuntimeInternal(c, next);
    }

    private static boolean clearRuntimeInternal(Context c, long nextGeneration) {
        boolean ok = sp(c).edit()
                .putLong(K_MANUAL, 0L)
                .putLong(K_BYPASS, 0L)
                .remove(K_SESSION_ID)
                .remove(K_TASK_ID)
                .remove(K_CREATED_WALL)
                .remove(K_SAVED_REM)
                .remove(K_ANOMALY)
                .remove(K_BOOT_RECOVERY)
                .remove(K_LIFETIME_RECOVERED)
                .remove(K_DURATION)
                .remove(K_START_ELAPSED)
                .remove(K_END_WALL)
                .putLong(K_GENERATION, nextGeneration)
                .commit();
        return ok && sp(c).getLong(K_MANUAL, 0L) == 0L;
    }

    // ---------------- preimage（解锁前快照，≤1KB） ----------------

    public static String capture(Context c) {
        SharedPreferences p = sp(c);
        return "manual=" + p.getLong(K_MANUAL, 0L)
                + ";bypass=" + p.getLong(K_BYPASS, 0L)
                + ";dur=" + p.getLong(K_DURATION, 0L)
                + ";startEl=" + p.getLong(K_START_ELAPSED, 0L)
                + ";endWall=" + p.getLong(K_END_WALL, 0L)
                + ";created=" + p.getLong(K_CREATED_WALL, 0L)
                + ";saved=" + p.getLong(K_SAVED_REM, -1L)
                + ";anomaly=" + p.getInt(K_ANOMALY, 0)
                + ";recovery=" + p.getInt(K_BOOT_RECOVERY, 0)
                + ";lifetime=" + p.getBoolean(K_LIFETIME_RECOVERED, false)
                + ";token=" + safe(p.getString(K_BOOT_TOKEN, ""))
                + ";task=" + safe(p.getString(K_TASK_ID, ""))
                + ";session=" + p.getLong(K_SESSION_ID, -1L)
                + ";gen=" + p.getLong(K_GENERATION, 0L);
    }

    public static boolean restore(Context c, String preimage) {
        if (preimage == null || preimage.isEmpty()) return false;
        try {
            long manual = 0, bypass = 0, dur = 0, startEl = 0, endWall = 0, session = -1;
            long created = 0, saved = -1, gen = 0;
            int anomaly = 0, recovery = 0;
            boolean lifetime = false;
            String token = "", task = "";
            for (String pair : preimage.split(";")) {
                int i = pair.indexOf('=');
                if (i <= 0) continue;
                String k = pair.substring(0, i);
                String v = pair.substring(i + 1);
                switch (k) {
                    case "manual": manual = Long.parseLong(v); break;
                    case "bypass": bypass = Long.parseLong(v); break;
                    case "dur": dur = Long.parseLong(v); break;
                    case "startEl": startEl = Long.parseLong(v); break;
                    case "endWall": endWall = Long.parseLong(v); break;
                    case "created": created = Long.parseLong(v); break;
                    case "saved": saved = Long.parseLong(v); break;
                    case "anomaly": anomaly = Integer.parseInt(v); break;
                    case "recovery": recovery = Integer.parseInt(v); break;
                    case "lifetime": lifetime = Boolean.parseBoolean(v); break;
                    case "token": token = v; break;
                    case "task": task = v; break;
                    case "session": session = Long.parseLong(v); break;
                    case "gen": gen = Long.parseLong(v); break;
                }
            }
            return sp(c).edit()
                    .putLong(K_MANUAL, manual)
                    .putLong(K_BYPASS, bypass)
                    .putLong(K_DURATION, dur)
                    .putLong(K_START_ELAPSED, startEl)
                    .putLong(K_END_WALL, endWall)
                    .putLong(K_CREATED_WALL, created)
                    .putLong(K_SAVED_REM, saved)
                    .putInt(K_ANOMALY, anomaly)
                    .putInt(K_BOOT_RECOVERY, recovery)
                    .putBoolean(K_LIFETIME_RECOVERED, lifetime)
                    .putString(K_BOOT_TOKEN, token)
                    .putString(K_TASK_ID, task)
                    .putLong(K_SESSION_ID, session)
                    .putLong(K_GENERATION, gen)
                    .commit();
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------- 启动实例 / 进程死亡证据 ----------------

    /**
     * 记录本次进程启动，返回"上次进程是否已死亡"。
     * 新进程启动时旧进程的 Overlay 窗口已被系统回收，可作为 E3 的 PROCESS_DEAD_CONFIRMED 证据。
     */
    public static boolean markProcessStart(Context c) {
        SharedPreferences p = sp(c);
        int lastPid = p.getInt(K_LAST_PID, -1);
        int myPid = android.os.Process.myPid();
        String token = currentBootToken();
        String lastToken = p.getString(K_LAST_BOOT_TOKEN, null);
        boolean died = lastPid > 0 && lastPid != myPid && token.equals(lastToken);
        p.edit().putInt(K_LAST_PID, myPid).putString(K_LAST_BOOT_TOKEN, token).commit();
        return died;
    }

    /** 启动实例标识：优先 BOOT_COUNT，不可读时返回 unknown（阶段 5 再升级推断）。 */
    public static String currentBootToken() {
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                int count = Settings.Global.getInt(
                        NightOrderApp.get().getContentResolver(),
                        Settings.Global.BOOT_COUNT, -1);
                if (count >= 0) return "bc:" + count;
            }
        } catch (Throwable ignored) {}
        return "unknown";
    }

    private static String safe(String s) {
        if (s == null) return "";
        return s.replace(';', '_').replace('=', '_');
    }
}
