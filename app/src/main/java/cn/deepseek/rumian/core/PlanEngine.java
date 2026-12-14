package cn.deepseek.rumian.core;

import android.content.Context;
import android.util.Log;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import cn.deepseek.rumian.LockService;
import cn.deepseek.rumian.PlanScheduler;
import cn.deepseek.rumian.Prefs;
import cn.deepseek.rumian.data.AuditDao;
import cn.deepseek.rumian.data.LockSessionDao;
import cn.deepseek.rumian.data.PlanEventDao;
import cn.deepseek.rumian.data.PlanLockOperationDao;
import cn.deepseek.rumian.data.PlanPauseDao;
import cn.deepseek.rumian.data.PlanRuntimeDao;
import cn.deepseek.rumian.data.SleepPlanDao;
import cn.deepseek.rumian.data.SleepRecordDao;
import cn.deepseek.rumian.data.SleepRecordSessionDao;
import cn.deepseek.rumian.logic.CoverageCalculator;
import cn.deepseek.rumian.logic.PlanParticipationResolver;
import cn.deepseek.rumian.logic.SleepWindow;

/**
 * 阶段二 M1：计划调度协调器。
 * 默认由 Prefs.overlay/strict 决定是否真正锁机；计划本身独立启用/暂停。
 */
public final class PlanEngine {

    private static final String TAG = "NightOrder";
    public static final String K_ENABLED = "plan_engine_enabled";
    private static final Object LOCK = new Object();

    private PlanEngine() {}

    public static boolean isEnabled(Context c) {
        try {
            return c.getApplicationContext()
                    .getSharedPreferences("rumian_prefs", Context.MODE_PRIVATE)
                    .getBoolean(K_ENABLED, true);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * AUD-09：计划锁开关（正式写入口，模式页使用）。
     * 关闭后 BootReceiver/AlarmReceiver/入口按阶段一逻辑运行（回退路径已在 BootReceiver 实现）。
     */
    public static void setEnabled(Context c, boolean v) {
        c.getApplicationContext().getSharedPreferences("rumian_prefs", Context.MODE_PRIVATE)
                .edit().putBoolean(K_ENABLED, v).commit();
        PlanScheduler.reschedule(c);
    }

    public static void setEnabledForTest(Context c, boolean v) {
        if (!cn.deepseek.rumian.BuildConfig.DEBUG) return;
        setEnabled(c, v);
    }

    public static void onLegacyAlarm(Context c) {
        if (!isEnabled(c)) return;
        reconcile(c, "LEGACY_ALARM");
        if (Prefs.manualActive(c) || Prefs.strict(c)) LockService.start(c);
    }

    public static void onBoot(Context c) {
        if (!isEnabled(c)) return;
        reconcile(c, "BOOT");
        if (Prefs.manualActive(c) || Prefs.strict(c)) LockService.start(c);
    }

    public static void onAlarm(Context c, String action) {
        if (!isEnabled(c)) return;
        reconcile(c, "ALARM:" + action);
    }

    public static void onManualLockEnded(Context c, long sessionId, String source,
                                         long endTs, String reason) {
        if (!isEnabled(c)) return;
        try {
            new AuditDao(c).append("PLAN_HANDOFF_TRIGGER", null,
                    "session=" + sessionId + " source=" + source
                            + " end=" + endTs + " reason=" + reason);
        } catch (Throwable ignored) {}
        reconcile(c, "MANUAL_END");
    }

    /** 主入口：BED/WAKE/启动/重启/手动结束/UI 修改后都调用；幂等。 */
    public static void reconcile(Context context, String trigger) {
        if (!isEnabled(context)) return;
        Context c = context.getApplicationContext();
        synchronized (LOCK) {
            try {
                if (RecoveryManager.isRecoveryInProgress(c)) return;
                SleepPlanDao.Row plan = new SleepPlanDao(c).defaultPlan();
                SleepPlanDao planDao = new SleepPlanDao(c);
                if (plan == null || "ARCHIVED".equals(plan.status)) {
                    PlanScheduler.cancel(c);
                    endActivePlan(c, null, "PLAN_INACTIVE");
                    return;
                }
                long now = System.currentTimeMillis();
                SleepWindow current = cn.deepseek.rumian.logic.SleepSchedulePolicy.currentWindow(
                        plan.bedMin, plan.wakeMin, plan.daysMask,
                        Prefs.weekendEnabled(c), Prefs.weekendStartMin(c), Prefs.weekendEndMin(c),
                        Prefs.skipDate(c), Prefs.delayDate(c), Prefs.delayMin(c),
                        now, ZoneId.systemDefault());
                SleepWindow next = cn.deepseek.rumian.logic.SleepSchedulePolicy.nextWindow(
                        plan.bedMin, plan.wakeMin, plan.daysMask,
                        Prefs.weekendEnabled(c), Prefs.weekendStartMin(c), Prefs.weekendEndMin(c),
                        Prefs.skipDate(c), Prefs.delayDate(c), Prefs.delayMin(c),
                        now, ZoneId.systemDefault());
                recoverStaleEvents(c, plan, current, now);
                android.util.Log.i(TAG, "EVENT=PLAN_RECONCILE trigger=" + trigger
                        + " current=" + current + " next=" + next
                        + " auto=" + (Prefs.overlay(c) || Prefs.strict(c)));
                boolean auto = Prefs.overlay(c) || Prefs.strict(c);

                if (!auto) {
                    PlanScheduler.cancel(c);
                    endActivePlan(c, current, "AUTO_OFF");
                    return;
                }
                PlanParticipationResolver.Participation participation = null;
                if (current != null) {
                    java.util.List<PlanParticipationResolver.PauseSpan> spans = new java.util.ArrayList<>();
                    for (PlanPauseDao.Row p : new PlanPauseDao(c).allFor(plan.id)) {
                        spans.add(new PlanParticipationResolver.PauseSpan(p.fromTs, p.resumeTs, p.pauseId));
                    }
                    PlanParticipationResolver.Result pr = PlanParticipationResolver.resolve(
                            plan.status, current.startTs, current.endTs, spans);
                    participation = pr.participation;
                    if (participation == PlanParticipationResolver.Participation.PAUSED
                            || participation == PlanParticipationResolver.Participation.NOT_SCHEDULED) {
                        PlanScheduler.reschedule(c);
                        return;
                    }
                }
                if (current != null) {
                    String date = current.sleepDate;
                    if (PlanSuppressionStore.isSuppressed(c, date)
                            || RecoveryManager.isRecoveryInProgress(c)) {
                        try {
                            PlanLockCoordinator.revokeForWindow(c, plan.id, date,
                                    "SUPPRESSED_WINDOW", "SUPPRESSED_WINDOW");
                        } catch (Throwable ignored) {}
                        PlanScheduler.reschedule(c);
                        return;
                    }
                    SleepRecordDao.Row rec = new SleepRecordDao(c).get(plan.id, date);
                    if (rec != null && isTerminal(rec.status)) {
                        PlanScheduler.reschedule(c);
                        return;
                    }
                    PlanLockOperationDao.Row op = new PlanLockOperationDao(c).get(plan.id, date);
                    boolean active = op != null && PlanLockOperationDao.STATE_ACTIVE.equals(op.state)
                            && op.lockSessionId != null;
                    if (!active) {
                        if (LockStateStore.isRuntimeLocked(c)) {
                            // M3 handoff：MANUAL 覆盖计划窗口 → 只关联 MANUAL session，不创建 PLAN。
                            linkManualCover(c, plan, date, current, now);
                            PlanScheduler.reschedule(c);
                            return;
                        }
                        startPlanLock(c, plan, current, now);
                    } else {
                        // 服务/遮罩被系统回收（进程死亡/重启）：用同一 operation 恢复，不新建 session。
                        try {
                            cn.deepseek.rumian.core.PlanLockCoordinator.ensureSurface(c, plan.id, date);
                        } catch (Throwable ignored) {}
                        SleepRecordDao.Row rec2 = new SleepRecordDao(c).get(plan.id, date);
                        if (rec2 != null && SleepRecordDao.PENDING.equals(rec2.status)) {
                            new SleepRecordDao(c).markLocked(plan.id, date, now);
                        }
                    }
                } else {
                    endActivePlan(c, null, "WINDOW_END");
                    settlePastRecord(c, plan, now);
                }
                PlanScheduler.reschedule(c);
            } catch (Throwable t) {
                Log.e(TAG, "PlanEngine reconcile failed trigger=" + trigger, t);
            }
        }
    }

    /** M3：MANUAL 已覆盖窗口时，把 MANUAL session 关联到当晚记录；不创建 PLAN session。 */
    private static void linkManualCover(Context c, SleepPlanDao.Row plan, String date,
                                        SleepWindow w, long now) {
        long sid = new LockSessionDao(c).findActiveId();
        if (sid <= 0) return;
        SleepRecordDao recDao = new SleepRecordDao(c);
        SleepRecordDao.Row rec = recDao.ensure(plan.id, date, w.startTs, w.endTs, now);
        if (rec == null) return;
        new SleepRecordSessionDao(c).link(rec.id, sid, "MANUAL", now, now);
        if (SleepRecordDao.PENDING.equals(rec.status)) recDao.markLocked(plan.id, date, now);
        new PlanRuntimeDao(c).setCover(plan.id, date, w.startTs, w.endTs, sid, "MANUAL", now);
        try {
            new AuditDao(c).append("PLAN_HANDOFF_MANUAL_COVER", null,
                    "date=" + date + " session=" + sid);
        } catch (Throwable ignored) {}
    }

    /** M1-R8/M3：回收过期 START/END，避免进程死亡后事件永久卡在 EXECUTING。 */
    private static void recoverStaleEvents(Context c, SleepPlanDao.Row plan,
                                           SleepWindow current, long now) {
        java.util.List<PlanEventDao.Row> events;
        try {
            events = new PlanEventDao(c).listRecoverable(now);
        } catch (Throwable t) {
            return;
        }
        PlanEventDao dao = new PlanEventDao(c);
        for (PlanEventDao.Row ev : events) {
            if (ev.sleepDate == null) continue;
            boolean currentWindow = current != null && current.sleepDate.equals(ev.sleepDate);
            try {
                if (PlanEventDao.EVENT_START.equals(ev.eventType)) {
                    if (currentWindow) continue; // 当前窗口由正常 START 路径 claim/重试
                    PlanLockOperationDao ops = new PlanLockOperationDao(c);
                    PlanLockOperationDao.Row op = ops.get(plan.id, ev.sleepDate);
                    if (op != null && !PlanLockOperationDao.STATE_ENDED.equals(op.state)
                            && !PlanLockOperationDao.STATE_ABORTED.equals(op.state)) {
                        if (op.lockSessionId != null) {
                            new LockSessionDao(c).endIfActive(op.lockSessionId, now, "STALE_START");
                            ops.end(op.id, now);
                        } else {
                            ops.revoke(op.id, "STALE_START", now);
                        }
                    }
                    dao.markStale(ev.eventKey, "STALE_START_RECOVERED", now);
                    settleRecordByCoverage(c, plan.id, ev.sleepDate, now);
                } else if (PlanEventDao.EVENT_END.equals(ev.eventType)) {
                    if (currentWindow) continue; // 窗口还没结束，等待 WAKE
                    endActivePlan(c, null, "END_RECOVERED");
                    dao.markStale(ev.eventKey, "END_RECOVERED", now);
                }
            } catch (Throwable ignored) {}
        }
    }

    private static void startPlanLock(Context c, SleepPlanDao.Row plan, SleepWindow w, long now) {        PlanEventDao events = new PlanEventDao(c);
        String key = PlanEventDao.key(PlanEventDao.EVENT_START, plan.id, w.sleepDate);
        events.register(key, PlanEventDao.EVENT_START, plan.id, w.sleepDate,
                "START:" + plan.id + ":" + w.sleepDate, now);
        PlanEventDao.Claim claim = events.claim(key, now, 60_000L);
        if (claim == null) return; // 已有执行者/已完成/租约未到期
        PlanLockOperationDao ops = new PlanLockOperationDao(c);
        PlanLockOperationDao.Row op = ops.ensureStarting(plan.id, w.sleepDate,
                "START:" + plan.id + ":" + w.sleepDate, now);
        if (op == null || PlanLockOperationDao.STATE_ABORTED.equals(op.state)
                || PlanLockOperationDao.STATE_ENDED.equals(op.state)) {
            events.markStale(key, "OP_NOT_STARTING", now);
            return;
        }
        PlanLockCoordinator.requestActivate(c, plan.id, w.sleepDate, op.operationId,
                op.authEpoch, key, claim.claimToken, claim.fencingToken);
    }

    private static void endActivePlan(Context c, SleepWindow current, String reason) {
        SleepPlanDao.Row plan = new SleepPlanDao(c).defaultPlan();
        if (plan == null) return;
        String date = current != null ? current.sleepDate : planRuntimeSleepDate(c);
        if (date == null) date = latestOperationDate(c, plan.id);
        if (date == null) return;
        PlanLockOperationDao ops = new PlanLockOperationDao(c);
        PlanLockOperationDao.Row op = ops.get(plan.id, date);
        if (op == null) return;
        long now = System.currentTimeMillis();
        if (op.lockSessionId != null) {
            LockSessionDao sessions = new LockSessionDao(c);
            LockSessionDao.Row s = sessions.get(op.lockSessionId);
            if (s != null && s.endTs == 0) {
                sessions.endIfActive(op.lockSessionId, now, reason);
                new SleepRecordSessionDao(c).closeBySession(op.lockSessionId, now, now);
            }
        }
        ops.end(op.id, now);
        new PlanRuntimeDao(c).clearActiveSession(now);
        if (op.lockSessionId != null) {
            // 计划锁的运行时锁态（T2/T4 依赖）在窗口结束时清理；不触碰 MANUAL-only 窗口。
            try {
                LockStateStore.clearRuntime(c);
            } catch (Throwable ignored) {}
            // P1：窗口自然结束（WAKE/手动触发 reconcile）必须同步撤销内存 PLAN 锁面，
            // 否则 planOverlayActive 残留会让 LockService 持续判定 active，锁屏不自动解除。
            // revokePlanLock 只清 PLAN 面（hideOverlay + 标志），不触碰手动锁/解锁事务。
            try {
                LockService.revokePlanLock(c, op.operationId, reason);
            } catch (Throwable ignored) {}
        }
        settleRecordByCoverage(c, plan.id, date, now);
    }

    private static void settlePastRecord(Context c, SleepPlanDao.Row plan, long now) {
        // M2/M3：无 PLAN operation 的 MANUAL-only 窗口也要按记录覆盖结算。
        String date = latestOperationDate(c, plan.id);
        if (date == null) date = new SleepRecordDao(c).latestDate(plan.id);
        if (date == null) return;
        settleRecordByCoverage(c, plan.id, date, now);
    }

    private static void settleRecordByCoverage(Context c, long planId, String date, long now) {
        SleepRecordDao recDao = new SleepRecordDao(c);
        SleepRecordDao.Row rec = recDao.get(planId, date);
        if (rec == null) return;
        if (!SleepRecordDao.PENDING.equals(rec.status)
                && !SleepRecordDao.LOCKED.equals(rec.status)) return; // 终态不覆盖
        java.util.List<CoverageCalculator.Session> sessions = new java.util.ArrayList<>();
        for (cn.deepseek.rumian.data.SleepRecordSessionDao.Row s
                : new cn.deepseek.rumian.data.SleepRecordSessionDao(c).allForRecord(rec.id)) {
            long end = s.endTs == null ? 0L : s.endTs;
            sessions.add(new CoverageCalculator.Session(s.startTs, end, s.source));
        }
        java.util.List<long[]> exclusions = new java.util.ArrayList<>();
        for (cn.deepseek.rumian.data.PlanEventDao.EntryBreak b
                : new cn.deepseek.rumian.data.PlanEventDao(c).entryBreaks(planId, date)) {
            long end = b.endTs == null ? rec.plannedWakeTs : b.endTs; // 缺失结束证据：按不可信延长到窗口结束
            if (end > b.startTs) exclusions.add(new long[]{b.startTs, end});
        }
        CoverageCalculator.Coverage cov = CoverageCalculator.compute(
                rec.plannedBedTs, rec.plannedWakeTs, sessions, exclusions);
        String status = CoverageCalculator.settleStatus(cov);
        if (SleepRecordDao.LOCKED.equals(rec.status) && SleepRecordDao.MISSED.equals(status)
                && cov.hasCoverage) {
            status = SleepRecordDao.ANOMALY;
        }
        recDao.settleWithCoverage(planId, date, status,
                cov.actualStart, cov.actualEnd, cov.coverageMs,
                "coverage=" + cov + " sessions=" + sessions.size(), now);
        try {
            new AuditDao(c).append("PLAN_RECORD_SETTLED", null,
                    "date=" + date + " status=" + status + " " + cov);
        } catch (Throwable ignored) {}
    }

    private static String planRuntimeSleepDate(Context c) {
        try {
            PlanRuntimeDao.Row r = new PlanRuntimeDao(c).get();
            return r == null ? null : r.sleepDate;
        } catch (Throwable t) { return null; }
    }

    private static String latestOperationDate(Context c, long planId) {
        try (android.database.Cursor cur = cn.deepseek.rumian.data.DatabaseManager.get(c)
                .getWritableDatabase().query("plan_lock_operations",
                        new String[]{"sleep_date"}, "plan_id=?",
                        new String[]{String.valueOf(planId)}, null, null,
                        "updated_ts DESC", "1")) {
            return cur.moveToFirst() ? cur.getString(0) : null;
        } catch (Throwable t) { return null; }
    }

    private static boolean isTerminal(String status) {
        return SleepRecordDao.CANCELLED.equals(status)
                || SleepRecordDao.INTERRUPTED_RECOVERY.equals(status)
                || SleepRecordDao.ANOMALY.equals(status)
                || SleepRecordDao.COMPLETED.equals(status)
                || SleepRecordDao.MISSED.equals(status);
    }

    // ---------------- 暂停/恢复（M1） ----------------

    public static boolean pause(Context c) {
        SleepPlanDao planDao = new SleepPlanDao(c);
        SleepPlanDao.Row plan = planDao.defaultPlan();
        if (plan == null) return false;
        long now = System.currentTimeMillis();
        SleepWindow cur = cn.deepseek.rumian.logic.SleepSchedulePolicy.currentWindow(
                plan.bedMin, plan.wakeMin, plan.daysMask,
                Prefs.weekendEnabled(c), Prefs.weekendStartMin(c), Prefs.weekendEndMin(c),
                Prefs.skipDate(c), Prefs.delayDate(c), Prefs.delayMin(c),
                now, ZoneId.systemDefault());
        if (cur == null) {
            // P2：窗口刚结束但 WAKE 尚未触发（op 仍 ACTIVE、锁面未撤）时暂停计划，
            // 会让 PlanScheduler 因 PAUSED 不再设闹钟而丢失 WAKE，锁屏持续不解除。
            // 先收敛窗口结束态，再记录暂停。
            try { reconcile(c, "PAUSE_AFTER_WINDOW"); } catch (Throwable ignored) {}
        }
        SleepWindow next = cn.deepseek.rumian.logic.SleepSchedulePolicy.nextWindow(
                plan.bedMin, plan.wakeMin, plan.daysMask,
                Prefs.weekendEnabled(c), Prefs.weekendStartMin(c), Prefs.weekendEndMin(c),
                Prefs.skipDate(c), Prefs.delayDate(c), Prefs.delayMin(c),
                now, ZoneId.systemDefault());
        long pauseFrom = cur != null ? cur.endTs : now;
        String pauseDate = next == null ? null : next.sleepDate;
        new PlanPauseDao(c).open(plan.id, pauseFrom, pauseDate, "USER");
        planDao.setStatus(plan.id, "PAUSED", now);
        PlanScheduler.reschedule(c);
        new AuditDao(c).append("PLAN_PAUSE", null,
                "from=" + pauseFrom + " currentWindow=" + (cur != null));
        return true;
    }

    public static boolean resume(Context c) {
        SleepPlanDao planDao = new SleepPlanDao(c);
        SleepPlanDao.Row plan = planDao.defaultPlan();
        if (plan == null) return false;
        long now = System.currentTimeMillis();
        new PlanPauseDao(c).resume(plan.id, now);
        planDao.setStatus(plan.id, "ACTIVE", now);
        new AuditDao(c).append("PLAN_RESUME", null, "at=" + now);
        reconcile(c, "RESUME");
        PlanScheduler.reschedule(c);
        return true;
    }

    public static List<PlanParticipationResolver.PauseSpan> pauseSpans(Context c, long planId) {
        List<PlanParticipationResolver.PauseSpan> out = new ArrayList<>();
        for (PlanPauseDao.Row r : new PlanPauseDao(c).allFor(planId)) {
            out.add(new PlanParticipationResolver.PauseSpan(r.fromTs, r.resumeTs, r.pauseId));
        }
        return out;
    }

    /** M2 统计：由真实暂停时间线推导最近 days 天内被暂停的 sleep_date，禁止用缺记录推断。 */
    public static java.util.Set<String> pausedDates(Context c, SleepPlanDao.Row plan, int days) {
        java.util.Set<String> out = new java.util.HashSet<>();
        if (plan == null) return out;
        List<PlanPauseDao.Row> spans = new PlanPauseDao(c).allFor(plan.id);
        java.time.LocalDate today = java.time.LocalDate.now();
        for (int i = 0; i < days; i++) {
            java.time.LocalDate d = today.minusDays(i);
            SleepWindow w = cn.deepseek.rumian.logic.SleepSchedulePolicy.windowForDate(
                    d, plan.bedMin, plan.wakeMin, plan.daysMask,
                    Prefs.weekendEnabled(c), Prefs.weekendStartMin(c), Prefs.weekendEndMin(c),
                    "", Prefs.delayDate(c), Prefs.delayMin(c),
                    ZoneId.systemDefault());
            if (w == null) continue;
            for (PlanPauseDao.Row p : spans) {
                long end = p.resumeTs == null ? Long.MAX_VALUE : p.resumeTs;
                if (p.fromTs <= w.startTs && w.startTs < end) {
                    out.add(d.toString());
                    break;
                }
            }
        }
        return out;
    }
}
