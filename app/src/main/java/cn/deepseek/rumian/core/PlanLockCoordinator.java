package cn.deepseek.rumian.core;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import cn.deepseek.rumian.LockService;
import cn.deepseek.rumian.data.LockSessionDao;
import cn.deepseek.rumian.data.PlanEventDao;
import cn.deepseek.rumian.data.PlanLockOperationDao;
import cn.deepseek.rumian.data.PlanRuntimeDao;
import cn.deepseek.rumian.data.SleepPlanDao;
import cn.deepseek.rumian.data.SleepRecordDao;
import cn.deepseek.rumian.data.SleepRecordSessionDao;
import cn.deepseek.rumian.logic.PlanParticipationResolver;
import cn.deepseek.rumian.logic.SleepWindow;

/**
 * M0 计划锁授权协调器（异步）。
 *
 * 约束：
 * - 所有 PLAN 锁面创建必须经过本协调器；
 * - 主线程只排队/校验/派发，不阻塞等待 Service 生命周期；
 * - Service 在创建锁面前再次核验 DB 授权；
 * - 撤销命令进入同一主线程队列，撤销后新 ACTIVATE 必败。
 */
public final class PlanLockCoordinator {

    private static final String TAG = "NightOrder";
    public static final String ACTION_PLAN_START = "cn.deepseek.rumian.PLAN_START";
    public static final String ACTION_PLAN_RESUME = "cn.deepseek.rumian.PLAN_RESUME";

    public static final String EXTRA_OPERATION = "plan_operation";
    public static final String EXTRA_AUTH_EPOCH = "plan_auth_epoch";
    public static final String EXTRA_EVENT_KEY = "plan_event_key";
    public static final String EXTRA_CLAIM = "plan_claim";
    public static final String EXTRA_FENCING = "plan_fencing";
    public static final String EXTRA_PLAN_ID = "plan_id";
    public static final String EXTRA_SLEEP_DATE = "plan_sleep_date";

    public static final class Command {
        public final String commandId = UUID.randomUUID().toString();
        public String operationId;
        public int authEpoch;
        public String eventKey;
        public String claimToken;
        public int fencingToken;
        public long planId;
        public String sleepDate;
        public String state = "QUEUED";
        public long createdAt = System.currentTimeMillis();
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<String, Command> COMMANDS = new ConcurrentHashMap<>();
    private static volatile String lastResumeOp = null;
    private static volatile long lastResumeAt = 0L;

    private PlanLockCoordinator() {}

    public static String requestActivate(Context context, long planId, String sleepDate,
                                         String operationId, int authEpoch,
                                         String eventKey, String claimToken, int fencingToken) {
        Command cmd = new Command();
        cmd.planId = planId;
        cmd.sleepDate = sleepDate;
        cmd.operationId = operationId;
        cmd.authEpoch = authEpoch;
        cmd.eventKey = eventKey;
        cmd.claimToken = claimToken;
        cmd.fencingToken = fencingToken;
        COMMANDS.put(cmd.commandId, cmd);
        Context app = context.getApplicationContext();
        if (Looper.myLooper() == Looper.getMainLooper()) {
            onActivateOnMain(app, cmd);
        } else {
            MAIN.post(() -> onActivateOnMain(app, cmd));
        }
        return cmd.commandId;
    }

    private static void onActivateOnMain(Context c, Command cmd) {
        if (!"QUEUED".equals(cmd.state)) return;
        if (System.currentTimeMillis() - cmd.createdAt > 60_000L) {
            cmd.state = "OBSOLETE";
            return;
        }
        cmd.state = "RUNNING";
        try {
            PlanLockOperationDao ops = new PlanLockOperationDao(c);
            PlanLockOperationDao.Row op = ops.byOperation(cmd.operationId);
            if (op == null || !(PlanLockOperationDao.STATE_STARTING.equals(op.state)
                    || PlanLockOperationDao.STATE_ACTIVE.equals(op.state))
                    || op.authEpoch != cmd.authEpoch) {
                cmd.state = "FAILED";
                return;
            }
            if (PlanSuppressionStore.isSuppressed(c, cmd.sleepDate)) {
                cmd.state = "OBSOLETE";
                return;
            }
            SleepRecordDao.Row rec = new SleepRecordDao(c).get(cmd.planId, cmd.sleepDate);
            if (rec != null && (SleepRecordDao.CANCELLED.equals(rec.status)
                    || SleepRecordDao.INTERRUPTED_RECOVERY.equals(rec.status)
                    || SleepRecordDao.ANOMALY.equals(rec.status)
                    || SleepRecordDao.COMPLETED.equals(rec.status)
                    || SleepRecordDao.MISSED.equals(rec.status))) {
                cmd.state = "OBSOLETE";
                return;
            }
            PlanEventDao.Row ev = new PlanEventDao(c).get(cmd.eventKey);
            if (ev == null || !PlanEventDao.STATE_EXECUTING.equals(ev.state)
                    || !cmd.claimToken.equals(ev.claimToken)
                    || ev.fencingToken != cmd.fencingToken) {
                cmd.state = "FAILED";
                return;
            }
            // 交给 Service：Service 会在 onStartCommand 中再次核验 DB
            boolean ok = LockService.startPlannedLock(c, cmd.operationId, cmd.authEpoch,
                    cmd.eventKey, cmd.claimToken, cmd.fencingToken, cmd.planId, cmd.sleepDate);
            if (!ok) {
                cmd.state = "FAILED";
                new PlanEventDao(c).markRetry(cmd.eventKey, cmd.claimToken,
                        cmd.fencingToken, "FGS_START_FAILED", System.currentTimeMillis());
                cn.deepseek.rumian.PlanScheduler.scheduleRetryBed(c, 15_000L);
            }
        } catch (Throwable t) {
            Log.e(TAG, "PlanLockCoordinator activate failed", t);
            cmd.state = "FAILED";
        }
    }

    /** 进程重启/服务被杀后，用同一个 ACTIVE operation 恢复锁面（不新建 session）。 */
    public static boolean ensureSurface(Context c, long planId, String sleepDate) {
        long now = System.currentTimeMillis();
        if (cn.deepseek.rumian.Prefs.isTempPassActive(c) || now < cn.deepseek.rumian.Prefs.bypassUntil(c)) {
            return false;
        }
        PlanLockOperationDao.Row op = new PlanLockOperationDao(c).get(planId, sleepDate);
        if (op == null || !PlanLockOperationDao.STATE_ACTIVE.equals(op.state)
                || op.lockSessionId == null) return false;
        if (LockService.isServiceAlive() && LockService.isPlanOverlayActive()) return false;
        if (op.operationId.equals(lastResumeOp) && now - lastResumeAt < 5000L) return false;
        lastResumeOp = op.operationId;
        lastResumeAt = now;
        return LockService.startPlannedResume(c, op.operationId, op.authEpoch, planId, sleepDate);
    }

    public static boolean verifyResume(Context c, Intent intent) {
        try {
            String opId = intent.getStringExtra(EXTRA_OPERATION);
            int epoch = intent.getIntExtra(EXTRA_AUTH_EPOCH, -1);
            long planId = intent.getLongExtra(EXTRA_PLAN_ID, -1);
            String sleepDate = intent.getStringExtra(EXTRA_SLEEP_DATE);
            if (opId == null || sleepDate == null) return false;
            if (PlanSuppressionStore.isSuppressed(c, sleepDate)) return false;
            PlanLockOperationDao.Row op = new PlanLockOperationDao(c).byOperation(opId);
            if (op == null || !PlanLockOperationDao.STATE_ACTIVE.equals(op.state)
                    || op.authEpoch != epoch || op.lockSessionId == null) return false;
            LockSessionDao.Row s = new LockSessionDao(c).get(op.lockSessionId);
            if (s == null || s.endTs != 0) return false;
            SleepRecordDao.Row rec = new SleepRecordDao(c).get(planId, sleepDate);
            return rec == null || !SleepRecordDao.CANCELLED.equals(rec.status)
                    && !SleepRecordDao.INTERRUPTED_RECOVERY.equals(rec.status)
                    && !SleepRecordDao.ANOMALY.equals(rec.status)
                    && !SleepRecordDao.COMPLETED.equals(rec.status)
                    && !SleepRecordDao.MISSED.equals(rec.status);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Service 在创建 PLAN 锁面前再次核验（DB 授权 + 抑制 + 事件身份）。 */
    public static boolean verifyForSurface(Context c, Intent intent) {        try {
            String opId = intent.getStringExtra(EXTRA_OPERATION);
            int epoch = intent.getIntExtra(EXTRA_AUTH_EPOCH, -1);
            String eventKey = intent.getStringExtra(EXTRA_EVENT_KEY);
            String claim = intent.getStringExtra(EXTRA_CLAIM);
            int fencing = intent.getIntExtra(EXTRA_FENCING, -1);
            long planId = intent.getLongExtra(EXTRA_PLAN_ID, -1);
            String sleepDate = intent.getStringExtra(EXTRA_SLEEP_DATE);
            if (opId == null || eventKey == null || claim == null || sleepDate == null) return false;
            if (PlanSuppressionStore.isSuppressed(c, sleepDate)) return false;
            PlanLockOperationDao.Row op = new PlanLockOperationDao(c).byOperation(opId);
            if (op == null || op.state == null || op.authEpoch != epoch) return false;
            if (!PlanLockOperationDao.STATE_STARTING.equals(op.state)
                    && !PlanLockOperationDao.STATE_ACTIVE.equals(op.state)) return false;
            PlanEventDao.Row ev = new PlanEventDao(c).get(eventKey);
            if (ev == null || !PlanEventDao.STATE_EXECUTING.equals(ev.state)) return false;
            if (!claim.equals(ev.claimToken) || ev.fencingToken != fencing) return false;
            SleepRecordDao.Row rec = new SleepRecordDao(c).get(planId, sleepDate);
            if (rec != null && (SleepRecordDao.CANCELLED.equals(rec.status)
                    || SleepRecordDao.INTERRUPTED_RECOVERY.equals(rec.status)
                    || SleepRecordDao.ANOMALY.equals(rec.status)
                    || SleepRecordDao.COMPLETED.equals(rec.status)
                    || SleepRecordDao.MISSED.equals(rec.status))) return false;
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "verifyForSurface failed", t);
            return false;
        }
    }

    /** Service 锁面创建成功后的回调：后台完成 DB 确认。 */
    public static void onSurfaceCreated(Context c, Intent intent) {
        final Context app = c.getApplicationContext();
        final String opId = intent.getStringExtra(EXTRA_OPERATION);
        final int epoch = intent.getIntExtra(EXTRA_AUTH_EPOCH, -1);
        final long planId = intent.getLongExtra(EXTRA_PLAN_ID, -1);
        final String sleepDate = intent.getStringExtra(EXTRA_SLEEP_DATE);
        final String eventKey = intent.getStringExtra(EXTRA_EVENT_KEY);
        final String claim = intent.getStringExtra(EXTRA_CLAIM);
        final int fencing = intent.getIntExtra(EXTRA_FENCING, -1);
        new Thread(() -> completeActivation(app, opId, epoch, planId, sleepDate,
                eventKey, claim, fencing), "plan-activate-db").start();
    }

    private static void completeActivation(Context c, String opId, int epoch, long planId,
                                           String sleepDate, String eventKey,
                                           String claim, int fencing) {
        try {
            long now = System.currentTimeMillis();
            PlanLockOperationDao ops = new PlanLockOperationDao(c);
            PlanLockOperationDao.Row op = ops.byOperation(opId);
            if (op == null || op.authEpoch != epoch
                    || (!PlanLockOperationDao.STATE_STARTING.equals(op.state)
                    && !PlanLockOperationDao.STATE_ACTIVE.equals(op.state))) {
                revokeSurface(c, opId, "AUTH_LOST");
                return;
            }
            if (op.lockSessionId == null) {
                SleepPlanDao.Row plan = new SleepPlanDao(c).byId(planId);
                if (plan == null) { revokeSurface(c, opId, "NO_PLAN"); return; }
                SleepWindow w = cn.deepseek.rumian.logic.SleepSchedulePolicy.windowForDate(
                        LocalDate.parse(sleepDate), plan.bedMin, plan.wakeMin, plan.daysMask,
                        cn.deepseek.rumian.Prefs.weekendEnabled(c),
                        cn.deepseek.rumian.Prefs.weekendStartMin(c),
                        cn.deepseek.rumian.Prefs.weekendEndMin(c),
                        "",
                        cn.deepseek.rumian.Prefs.delayDate(c),
                        cn.deepseek.rumian.Prefs.delayMin(c),
                        ZoneId.systemDefault());
                if (w == null) { revokeSurface(c, opId, "BAD_WINDOW"); return; }
                SleepRecordDao recDao = new SleepRecordDao(c);
                SleepRecordDao.Row rec = recDao.ensure(planId, sleepDate, w.startTs, w.endTs, now);
                if (rec == null) { revokeSurface(c, opId, "NO_RECORD"); return; }
                long session = new LockSessionDao(c).start(now, w.endTs,
                        cn.deepseek.rumian.core.BootSessionManager.sparkToken(c), "PLAN", opId);
                new SleepRecordSessionDao(c).link(rec.id, session, "PLAN", now, now);
                ops.activate(op.id, session, now, now);
                new PlanRuntimeDao(c).setActivePlan(planId, sleepDate, "LOCKING",
                        w.startTs, w.endTs, session, now);
                new PlanRuntimeDao(c).setLastStartOperationId(opId, now);
                // 让阶段一 T2/T4 仍能以“运行时锁”识别 PLAN 锁（会话已存在，不新建）。
                LockStateStore.applyManualLock(c, Math.max(1L, w.endTs - now),
                        android.os.SystemClock.elapsedRealtime(), w.endTs,
                        cn.deepseek.rumian.core.BootSessionManager.sparkToken(c), opId, session);
            }
            if (eventKey != null && claim != null) {
                new PlanEventDao(c).markSucceeded(eventKey, claim, fencing, now);
            }
        } catch (Throwable t) {            Log.e(TAG, "completeActivation failed", t);
            revokeSurface(c, opId, "DB_CONFIRM_FAILED");
        }
    }

    /** 当前窗口是否存在 ACTIVE/STARTING 的 PLAN 锁（供手动锁拒绝判断）。 */
    public static boolean isPlanActive(Context c) {
        try {
            SleepPlanDao.Row plan = new SleepPlanDao(c).defaultPlan();
            if (plan == null) return false;
            cn.deepseek.rumian.logic.SleepWindow w =
                    cn.deepseek.rumian.logic.SleepSchedulePolicy.currentWindow(
                            plan.bedMin, plan.wakeMin, plan.daysMask,
                            cn.deepseek.rumian.Prefs.weekendEnabled(c),
                            cn.deepseek.rumian.Prefs.weekendStartMin(c),
                            cn.deepseek.rumian.Prefs.weekendEndMin(c),
                            cn.deepseek.rumian.Prefs.skipDate(c),
                            cn.deepseek.rumian.Prefs.delayDate(c),
                            cn.deepseek.rumian.Prefs.delayMin(c),
                            System.currentTimeMillis(), java.time.ZoneId.systemDefault());
            if (w == null) return false;
            PlanLockOperationDao.Row op = new PlanLockOperationDao(c).get(plan.id, w.sleepDate);
            return op != null && (PlanLockOperationDao.STATE_STARTING.equals(op.state)
                    || PlanLockOperationDao.STATE_ACTIVE.equals(op.state));
        } catch (Throwable t) {
            return false;
        }
    }

    /** 撤销某窗口的 PLAN 授权，并把撤销投递到主线程队列。 */
    public static void revokeForWindow(Context context, long planId, String sleepDate,
                                       String reason, String suppressionReason) {
        Context c = context.getApplicationContext();
        try {
            PlanSuppressionStore.suppress(c, sleepDate, suppressionReason, System.currentTimeMillis());
            PlanLockOperationDao ops = new PlanLockOperationDao(c);
            PlanLockOperationDao.Row op = ops.get(planId, sleepDate);
            if (op == null) return;
            long now = System.currentTimeMillis();
            if (PlanLockOperationDao.STATE_ABORTED.equals(op.state)
                    || PlanLockOperationDao.STATE_ENDED.equals(op.state)) return;
            if (ops.revoke(op.id, reason, now)) {
                PlanLockOperationDao.Row after = ops.byOperation(op.operationId);
                new PlanRuntimeDao(c).clearActiveSession(now);
                if (after != null) revokeSurface(c, op.operationId, reason);
            } else {
                // 已 ABORTED/ENDED 的窗口也要清掉可能残留的 runtime 槽
                new PlanRuntimeDao(c).clearActiveSession(now);
            }
        } catch (Throwable t) {
            Log.e(TAG, "revokeForWindow failed", t);
        }
    }

    private static void revokeSurface(Context c, String opId, String reason) {
        MAIN.post(() -> {
            try {
                LockService.revokePlanLock(c, opId, reason);
            } catch (Throwable t) {
                Log.e(TAG, "revokeSurface failed", t);
            }
        });
    }
}
