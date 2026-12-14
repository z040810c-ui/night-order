package cn.deepseek.rumian.core;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

import cn.deepseek.rumian.LockService;
import cn.deepseek.rumian.Strict;

/**
 * 独立紧急恢复（阶段 1 · 0.2 步）。
 *
 * 依赖白名单：SharedPreferences、PackageManager、ActivityManager、Root（可选，仅 unsuspend）。
 * 明确禁止：读写 unlock_requests / monthly_quota / quota_state；不依赖数据库；
 *          不依赖 LockService 存活；不依赖无障碍服务。
 *
 * 恢复顺序严格按 v4 §8.3：R0 写 flag → R1 清运行时锁 → R2 停服务 → R4 unsuspend（可选）
 * → R5 写审计 → R6 设置 grace → R7 清 flag。
 * 中途崩溃后：只要 recovery_flag 存在，下一次 finalizeFromFlag() 会继续收敛（全部步骤幂等）。
 */
public final class RecoveryManager {

    public static final String FLAG_KEY = "recovery_flag";
    private static final String SP_NAME = "rumian_prefs";   // 与 v2.7 Prefs 使用同一存储，不新增依赖

    // 与 v2.7 Prefs 保持一致的键名（此处只做 SP 级读写，不走业务层）
    private static final String K_MANUAL = "manual_until";
    private static final String K_BYPASS = "bypass_until";
    private static final String K_STRICT = "strict_enabled";
    private static final String K_START = "start_min";
    private static final String K_END = "end_min";
    private static final String K_SESSION = "lock_session_id";
    private static final String K_TASK = "lock_task_id";

    private static final Object LOCK = new Object();
    private static boolean running = false;

    public enum Phase { CLEAR, CLEAN, FINISH, DONE }

    public static final class Result {
        public boolean success;
        public boolean flagWritten;
        public boolean runtimeCleared;
        public boolean serviceStopped;
        public boolean strictRecovered;
        public boolean graceApplied;
        public boolean flagCleared;
        public String message = "";
        public final List<String> steps = new ArrayList<>();

        public String summary() {
            StringBuilder sb = new StringBuilder();
            for (String s : steps) sb.append(s).append("; ");
            return sb.toString();
        }
    }

    private RecoveryManager() {}

    public static boolean isRecoveryInProgress(Context c) {
        try {
            return sp(c).getString(FLAG_KEY, null) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(SP_NAME, Context.MODE_PRIVATE);
    }

    /**
     * 执行恢复。
     *
     * @param caller 调用来源描述（仅用于审计与日志，不参与任何判断）
     */
    public static Result recover(Context c, String caller) {
        synchronized (LOCK) {
            Result r = new Result();
            if (running) {
                r.message = "恢复正在进行中";
                return r;
            }
            running = true;
            try {
                return recoverInner(c.getApplicationContext(), caller, r);
            } finally {
                running = false;
            }
        }
    }

    private static Result recoverInner(Context c, String caller, Result r) {
        SharedPreferences p = sp(c);
        long now = System.currentTimeMillis();
        String runId = java.util.UUID.randomUUID().toString();
        String sleepDate = currentSleepDate(c, now);
        boolean runtimeCleared = false;

        // R0/R1 与 manual 锁创建共享 RecoveryGate：避免“检查 recovery_flag -> 新建 manual”被 R1 误清。
        synchronized (RecoveryGate.LOCK) {
            // R0: 写 flag（先落盘，再动锁状态）；flag 携带 run_id，供崩溃后重建凭证。
            String flag = now + "|IN_PROGRESS|CLEAR|" + sanitize(caller) + "|" + runId;
            r.flagWritten = p.edit().putString(FLAG_KEY, flag).commit();
            r.steps.add("R0 flag=" + r.flagWritten);
            RecoveryLog.write(c, "RECOVERY", "R0 begin caller=" + caller + " run=" + runId
                    + " flagWritten=" + r.flagWritten);
            if (!r.flagWritten) {
                r.message = "无法写入恢复标志（存储异常），未修改锁定状态";
                RecoveryLog.write(c, "RECOVERY", "R0 FAILED, abort without touching lock state");
                return r;
            }
            journalStart(c, runId, flag, caller, sleepDate, now);

            // 先用 flag 覆盖 CLEAN 阶段
            p.edit().putString(FLAG_KEY, now + "|IN_PROGRESS|CLEAN|" + sanitize(caller)
                    + "|" + runId).commit();

            // R1: 只清理“R0 快照代次匹配”的 runtime，防止误清 R0 之后新建的 MANUAL。
            long gen0 = LockStateStore.generation(c);
            boolean runtimeClearedLocal = LockStateStore.clearRuntimeIfGeneration(c, gen0);
            runtimeCleared = runtimeClearedLocal;
            SystemEntryManager.onEmergencyRecovery(c);
            r.runtimeCleared = runtimeCleared;
            if (!runtimeCleared) {
                journalAdvance(c, runId, "STARTED", "ABORTED", "ABORTED", null, null);
                r.steps.add("R1 runtimeCleared=false GENERATION_MISMATCH");
                r.message = "运行时状态已变化，恢复未执行清理（请重试）";
                RecoveryLog.write(c, "RECOVERY", "R1 ABORT generation mismatch run=" + runId
                        + " gen=" + gen0);
                return r;
            }
            journalAdvance(c, runId, "STARTED", "R1_CLEARED", "PENDING", now, null);
            // 系统入口放行优先级低于恢复：立即回 IDLE，禁止恢复后残留放行
            if (RecoveryFaults.enabled(c, RecoveryFaults.CRASH_AFTER_CLEAR)) {
                RecoveryLog.write(c, "RECOVERY", "FAULT crash_after_clear: killing process after authoritative clear");
                android.os.Process.killProcess(android.os.Process.myPid());
            }
            r.steps.add("R1 runtimeCleared=" + runtimeCleared);
            RecoveryLog.write(c, "RECOVERY", "R1 clearRuntime=" + runtimeCleared
                    + " gen=" + gen0
                    + " manual=" + p.getLong(K_MANUAL, 0L)
                    + " duration=" + p.getLong("lock_duration_ms", 0L));
        }

        // R2: 停服务（best-effort，不依赖其存活）
        try {
            if (!RecoveryFaults.enabled(c, RecoveryFaults.STOP_SERVICE)) {
                c.stopService(new Intent(c, LockService.class));
                r.serviceStopped = true;
            }
        } catch (Throwable t) {
            r.serviceStopped = false;
        }
        // 即使 stopService 失败/服务未死，也同步撤掉 Overlay（权威状态已清，遮罩不得残留）
        boolean overlayGone = true;
        try {
            overlayGone = LockService.hideOverlaySync(1200);
            if (!overlayGone) overlayGone = LockService.hideOverlaySync(800);
        } catch (Throwable ignored) {}
        r.steps.add("R2 serviceStopped=" + r.serviceStopped + " overlayGone=" + overlayGone);
        RecoveryLog.write(c, "RECOVERY", "R2 stopService=" + r.serviceStopped
                + " overlayGone=" + overlayGone);

        // R3: 收掉锁屏页（E4），避免恢复后仍停留在锁定界面
        try {
            cn.deepseek.rumian.ManualLockActivity.finishCurrent();
            cn.deepseek.rumian.LockBaseActivity.finishCurrent();
            r.steps.add("R3 lockActivityClosed=true");
        } catch (Throwable t) {
            r.steps.add("R3 lockActivityClosed=false");
            RecoveryLog.write(c, "RECOVERY", "R3 finish lock activity failed: " + t);
        }

        // R4: 严格模式 unsuspend + 解除可选设备管理器防卸载保护（均 best-effort）
        try {
            cn.deepseek.rumian.NightOrderDeviceAdmin.disable(c);
        } catch (Throwable ignored) {}
        try {
            if (p.getBoolean(K_STRICT, false)) {
                Strict.disable(c);
                r.strictRecovered = true;
                r.steps.add("R4 strictUnsuspend=attempted");
                RecoveryLog.write(c, "RECOVERY", "R4 strict unsuspend attempted");
            }
        } catch (Throwable t) {
            RecoveryLog.write(c, "RECOVERY", "R4 strict unsuspend failed: " + t);
        }

        // R5: 结束会话（best-effort；DB 不可用不影响基础恢复），再写审计（审计失败只写文件）
        try {
            cn.deepseek.rumian.data.LockSessionDao sessionDao =
                    new cn.deepseek.rumian.data.LockSessionDao(c);
            long active = sessionDao.findActiveId();
            if (active > 0) {
                sessionDao.endIfActive(active, now, "EMERGENCY_RECOVERY");
            }
            r.steps.add("R5 sessionClosed=true");
        } catch (Throwable t) {
            r.steps.add("R5 sessionClosed=false");
            RecoveryLog.write(c, "RECOVERY", "R5 session close failed: " + t);
        }
        try {
            if (RecoveryFaults.enabled(c, RecoveryFaults.DB)) {
                throw new IllegalStateException("fault_db");
            }
            new cn.deepseek.rumian.data.AuditDao(c).append("RECOVERY",
                    null, "caller=" + sanitize(caller) + " " + r.summary());
            r.steps.add("R5 dbAudit=ok");
        } catch (Throwable t) {
            r.steps.add("R5 dbAudit=failed");
            RecoveryLog.write(c, "RECOVERY", "R5 db audit failed: " + t);
        }
        RecoveryLog.write(c, "RECOVERY", "R5 audit before=" + r.summary());

        // R6: grace（恢复后本时间窗不再重新锁定）
        try {
            r.graceApplied = applyGrace(c);
            r.steps.add("R6 grace=" + r.graceApplied);
        } catch (Throwable t) {
            RecoveryLog.write(c, "RECOVERY", "R6 grace failed: " + t);
            r.steps.add("R6 grace=false");
        }

        // R7: 先写 R7_PENDING 凭证，再移除 flag；移除后复核才写 R7_VERIFIED / SETTLED。
        journalAdvance(c, runId, "R1_CLEARED", "R7_PENDING", "PENDING", null, null);
        r.flagCleared = p.edit().remove(FLAG_KEY).commit();
        boolean verify = r.flagCleared
                && p.getString(FLAG_KEY, null) == null
                && !LockStateStore.isRuntimeLocked(c);
        if (verify) {
            journalAdvance(c, runId, "R7_PENDING", "R7_VERIFIED", "VERIFIED", null, now);
            try {
                cn.deepseek.rumian.core.PlanSuppressionStore.suppress(c, sleepDate,
                        "INTERRUPTED_RECOVERY", now);
            } catch (Throwable ignored) {}
            settleRecoveryRecord(c, sleepDate, now);
            journalAdvance(c, runId, "R7_VERIFIED", "SETTLED", "SETTLED", null, now);
        } else {
            journalAdvance(c, runId, "R7_PENDING", "ABORTED", "ABORTED", null, null);
        }
        r.steps.add("R7 flagCleared=" + r.flagCleared + " verify=" + verify
                + " run=" + runId);
        RecoveryLog.write(c, "RECOVERY", "R7 done success=" + runtimeCleared + " " + r.summary());

        r.success = runtimeCleared;
        r.message = runtimeCleared ? "已解除运行时锁定" : "运行时锁定清除失败，请使用 ADB/重启兜底";
        return r;
    }

    /**
     * 崩溃后的收敛入口：只要 flag 存在就继续清理（全部步骤幂等，不依赖 DB/服务/root）。
     * 由 Application / BootReceiver / MainActivity 启动时调用。
     */
    public static void finalizeFromFlag(Context c) {
        SharedPreferences p = sp(c);
        String flag;
        try {
            flag = p.getString(FLAG_KEY, null);
        } catch (Throwable t) {
            return;
        }
        if (flag == null) return;
        synchronized (LOCK) {
            if (running) return;
            running = true;
            try {
                RecoveryLog.write(c, "RECOVERY", "finalizeFromFlag flag=" + flag);
                String runId = runIdFromFlag(flag);
                if (runId == null || runId.length() < 8) runId = "legacy:" + Integer.toHexString(flag.hashCode());
                String sleepDate = currentSleepDate(c, System.currentTimeMillis());
                synchronized (RecoveryGate.LOCK) {
                    journalStart(c, runId, flag, "finalize", sleepDate, System.currentTimeMillis());
                    long gen = LockStateStore.generation(c);
                    boolean cleared = LockStateStore.clearRuntimeIfGeneration(c, gen);
                    journalAdvance(c, runId, "STARTED", "R1_CLEARED", "PENDING",
                            System.currentTimeMillis(), null);
                    SystemEntryManager.onEmergencyRecovery(c);
                    try { c.stopService(new Intent(c, LockService.class)); } catch (Throwable ignored) {}
                    try { LockService.hideOverlaySync(1200); } catch (Throwable ignored) {}
                    try { cn.deepseek.rumian.ManualLockActivity.finishCurrent(); } catch (Throwable ignored) {}
                    try { cn.deepseek.rumian.LockBaseActivity.finishCurrent(); } catch (Throwable ignored) {}
                    try {
                        cn.deepseek.rumian.NightOrderDeviceAdmin.disable(c);
                    } catch (Throwable ignored) {}
                    try {
                        if (p.getBoolean(K_STRICT, false)) Strict.disable(c);
                    } catch (Throwable ignored) {}
                    try { applyGrace(c); } catch (Throwable ignored) {}
                    try {
                        cn.deepseek.rumian.data.LockSessionDao dao =
                                new cn.deepseek.rumian.data.LockSessionDao(c);
                        long now = System.currentTimeMillis();
                        long active;
                        int guard = 0;
                        while ((active = dao.findActiveId()) > 0 && guard++ < 10) {
                            dao.endIfActive(active, now, "EMERGENCY_RECOVERY");
                        }
                        new cn.deepseek.rumian.data.AuditDao(c).append("RECOVERY",
                                null, "finalizeFromFlag caller=" + flag + " cleared=" + cleared);
                    } catch (Throwable ignored) {}
                    p.edit().remove(FLAG_KEY).commit();
                    if (cleared && p.getString(FLAG_KEY, null) == null
                            && !LockStateStore.isRuntimeLocked(c)) {
                        journalAdvance(c, runId, "R1_CLEARED", "R7_PENDING", "PENDING",
                                null, null);
                        journalAdvance(c, runId, "R7_PENDING", "R7_VERIFIED", "VERIFIED",
                                null, System.currentTimeMillis());
                        try {
                            cn.deepseek.rumian.core.PlanSuppressionStore.suppress(
                                    c, sleepDate, "INTERRUPTED_RECOVERY", System.currentTimeMillis());
                        } catch (Throwable ignored) {}
                        settleRecoveryRecord(c, sleepDate, System.currentTimeMillis());
                        journalAdvance(c, runId, "R7_VERIFIED", "SETTLED", "SETTLED", null, null);
                    }
                    RecoveryLog.write(c, "RECOVERY", "finalize done cleared=" + cleared
                            + " run=" + runId);
                }
            } finally {
                running = false;
            }
        }
    }

    // ---------------- 阶段二 M0：recovery journal（DB 不可用时只跳过，不影响阶段一） ----------------

    private static void journalStart(Context c, String runId, String flag, String caller,
                                     String sleepDate, long now) {
        try {
            new cn.deepseek.rumian.data.RecoveryRunDao(c)
                    .ensureStarted(runId, flag, caller, sleepDate, now);
        } catch (Throwable t) {
            RecoveryLog.write(c, "RECOVERY", "journal start skipped: " + t);
        }
    }

    private static void journalAdvance(Context c, String runId, String from, String to,
                                       String result, Long r1Ts, Long r7Ts) {
        try {
            new cn.deepseek.rumian.data.RecoveryRunDao(c)
                    .updatePhase(runId, from, to, result, r1Ts, r7Ts, System.currentTimeMillis());
        } catch (Throwable t) {
            RecoveryLog.write(c, "RECOVERY", "journal advance skipped " + from + "->" + to + ": " + t);
        }
    }

    private static String currentSleepDate(Context c, long now) {
        try {
            cn.deepseek.rumian.logic.SleepWindow w =
                    cn.deepseek.rumian.logic.SleepSchedulePolicy.currentWindow(
                            cn.deepseek.rumian.Prefs.startMin(c),
                            cn.deepseek.rumian.Prefs.endMin(c),
                            cn.deepseek.rumian.Prefs.daysMask(c),
                            cn.deepseek.rumian.Prefs.weekendEnabled(c),
                            cn.deepseek.rumian.Prefs.weekendStartMin(c),
                            cn.deepseek.rumian.Prefs.weekendEndMin(c),
                            cn.deepseek.rumian.Prefs.skipDate(c),
                            cn.deepseek.rumian.Prefs.delayDate(c),
                            cn.deepseek.rumian.Prefs.delayMin(c),
                            now, java.time.ZoneId.systemDefault());
            return w == null ? null : w.sleepDate;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String runIdFromFlag(String flag) {
        if (flag == null) return null;
        String[] parts = flag.split("\\|");
        return parts.length > 0 ? parts[parts.length - 1] : null;
    }

    /** M2：恢复正式结算时写 INTERRUPTED_RECOVERY（不覆盖 CANCELLED）。 */
    private static void settleRecoveryRecord(Context c, String sleepDate, long now) {
        if (sleepDate == null) return;
        try {
            cn.deepseek.rumian.data.SleepPlanDao.Row plan =
                    new cn.deepseek.rumian.data.SleepPlanDao(c).defaultPlan();
            if (plan == null) return;
            cn.deepseek.rumian.logic.SleepWindow w =
                    cn.deepseek.rumian.logic.SleepSchedulePolicy.windowForDate(
                            java.time.LocalDate.parse(sleepDate),
                            plan.bedMin, plan.wakeMin, plan.daysMask,
                            cn.deepseek.rumian.Prefs.weekendEnabled(c),
                            cn.deepseek.rumian.Prefs.weekendStartMin(c),
                            cn.deepseek.rumian.Prefs.weekendEndMin(c),
                            "",
                            cn.deepseek.rumian.Prefs.delayDate(c),
                            cn.deepseek.rumian.Prefs.delayMin(c),
                            java.time.ZoneId.systemDefault());
            if (w == null) return;
            cn.deepseek.rumian.data.SleepRecordDao dao =
                    new cn.deepseek.rumian.data.SleepRecordDao(c);
            dao.ensure(plan.id, sleepDate, w.startTs, w.endTs, now);
            dao.markInterruptedRecovery(plan.id, sleepDate, now, now);
            try {
                cn.deepseek.rumian.core.PlanLockCoordinator.revokeForWindow(c, plan.id, sleepDate,
                        "INTERRUPTED_RECOVERY", "INTERRUPTED_RECOVERY");
            } catch (Throwable ignored) {}
        } catch (Throwable t) {
            RecoveryLog.write(c, "RECOVERY", "settle record failed: " + t);
        }
    }

    /** 恢复后本时间窗不再重新锁定（写 bypass，不触碰额度/配置）。 */
    private static boolean applyGrace(Context c) {        SharedPreferences p = sp(c);
        // 用户可关闭“恢复后临时放行”；关闭后恢复成功即重新启用正常锁定。
        if (!p.getBoolean("recovery_grace_enabled", true)) return false;
        long now = System.currentTimeMillis();
        if (!inWindowNow(p)) return false;
        long end = nextOccurrence(p.getInt(K_START, 23 * 60), p.getInt(K_END, 7 * 60), K_END);
        if (end <= now) return false;
        return p.edit().putLong(K_BYPASS, end).commit();
    }

    // ---------------- 时间窗工具（只读 SP，不依赖业务层） ----------------

    private static boolean inWindowNow(SharedPreferences p) {
        int start = p.getInt(K_START, 23 * 60);
        int end = p.getInt(K_END, 7 * 60);
        if (start == end) return false;
        Calendar cal = Calendar.getInstance();
        int m = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        return start < end ? (m >= start && m < end) : (m >= start || m < end);
    }

    private static long nextOccurrence(int start, int end, String ignore) {
        int target = end;
        Calendar now = Calendar.getInstance();
        Calendar t = Calendar.getInstance();
        t.set(Calendar.HOUR_OF_DAY, target / 60);
        t.set(Calendar.MINUTE, target % 60);
        t.set(Calendar.SECOND, 0);
        t.set(Calendar.MILLISECOND, 0);
        if (!t.after(now)) t.add(Calendar.DAY_OF_YEAR, 1);
        return t.getTimeInMillis();
    }

    /**
     * 仅 debug 单测/自动化使用：模拟 recovery_flag 存在（release 恒返回 false）。
     */
    public static boolean setFlagForTest(Context c) {
        if (!cn.deepseek.rumian.BuildConfig.DEBUG) return false;
        try {
            return sp(c).edit().putString(FLAG_KEY,
                    System.currentTimeMillis() + "|IN_PROGRESS|CLEAR|debug-test").commit();
        } catch (Throwable t) {
            return false;
        }
    }

    private static String sanitize(String s) {
        if (s == null) return "unknown";
        String t = s.replace('|', '/').replace('\n', ' ');
        return t.length() > 80 ? t.substring(0, 80) : t;
    }
}
