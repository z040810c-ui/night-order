package cn.deepseek.rumian.core;

import android.content.Context;
import android.util.Log;

import java.time.ZoneId;
import java.util.List;

import cn.deepseek.rumian.Prefs;
import cn.deepseek.rumian.data.AuditDao;
import cn.deepseek.rumian.data.PlanLockOperationDao;
import cn.deepseek.rumian.data.SleepPlanDao;
import cn.deepseek.rumian.data.SleepRecordDao;
import cn.deepseek.rumian.data.SleepRecordSessionDao;
import cn.deepseek.rumian.data.UnlockAttributionDao;
import cn.deepseek.rumian.data.UnlockRequestDao;
import cn.deepseek.rumian.logic.SleepSchedulePolicy;
import cn.deepseek.rumian.logic.SleepWindow;

/**
 * 阶段二 T5 成功后唯一结算出口（M0）。
 * 只做记录归属固定、取消记录、抑制；不改阶段一 T1–T5。
 */
public final class UnlockSuccessSink {

    private static final String TAG = "NightOrder";

    private UnlockSuccessSink() {}

    public static void onSucceeded(Context context, String requestId) {
        if (requestId == null) return;
        Context c = context.getApplicationContext();
        try {
            UnlockRequestDao reqDao = new UnlockRequestDao(c);
            UnlockRequestDao.Row req = reqDao.get(requestId);
            if (req == null || !"SUCCEEDED".equals(req.state)) return;
            UnlockAttributionDao attrDao = new UnlockAttributionDao(c);
            UnlockAttributionDao.Row attr = attrDao.get(requestId);
            if (attr == null) {
                attr = fixAttribution(c, req);
                if (attr == null) {
                    new AuditDao(c).append("UNLOCK_NO_RECORD", requestId,
                            "no session link and no current plan window");
                    return;
                }
            }
            if (attr.planId == null || attr.sleepDate == null) {
                new AuditDao(c).append("UNLOCK_NO_RECORD", requestId, "attribution unknown");
                return;
            }
            PlanSuppressionStore.suppress(c, attr.sleepDate, "CANCELLED", System.currentTimeMillis());
            SleepRecordDao recDao = new SleepRecordDao(c);
            SleepRecordDao.Row rec = recDao.get(attr.planId, attr.sleepDate);
            if (rec != null && (SleepRecordDao.CANCELLED.equals(rec.status)
                    || SleepRecordDao.INTERRUPTED_RECOVERY.equals(rec.status)
                    || SleepRecordDao.COMPLETED.equals(rec.status)
                    || SleepRecordDao.MISSED.equals(rec.status)
                    || SleepRecordDao.ANOMALY.equals(rec.status))) {
                if (SleepRecordDao.CANCELLED.equals(rec.status)) return; // 幂等
                new AuditDao(c).append("UNLOCK_RECORD_ALREADY_TERMINAL", requestId,
                        "status=" + rec.status + " sleepDate=" + attr.sleepDate);
                return;
            }
            if (rec == null) {
                SleepWindow w = currentWindow(c, attr.sleepDate);
                if (w == null) {
                    new AuditDao(c).append("UNLOCK_NO_RECORD", requestId,
                            "record missing and window unavailable " + attr.sleepDate);
                    return;
                }
                recDao.cancelOrCreate(attr.planId, attr.sleepDate, w.startTs, w.endTs,
                        requestId, System.currentTimeMillis());
            } else {
                recDao.cancel(attr.planId, attr.sleepDate, requestId,
                        System.currentTimeMillis(), System.currentTimeMillis());
            }
            try {
                new SleepRecordSessionDao(c).closeBySession(req.lockSessionId,
                        System.currentTimeMillis(), System.currentTimeMillis());
            } catch (Throwable ignored) {}
            PlanLockCoordinator.revokeForWindow(c, attr.planId, attr.sleepDate,
                    "T5_CANCELLED", "CANCELLED");
            new AuditDao(c).append("UNLOCK_RECORD_CANCELLED", requestId,
                    "plan=" + attr.planId + " date=" + attr.sleepDate + " basis=" + attr.basis);
        } catch (Throwable t) {
            Log.e(TAG, "UnlockSuccessSink failed " + requestId, t);
        }
    }

    private static UnlockAttributionDao.Row fixAttribution(Context c, UnlockRequestDao.Row req) {
        long now = System.currentTimeMillis();
        UnlockAttributionDao attrDao = new UnlockAttributionDao(c);
        UnlockAttributionDao.Row attr = null;
        // 1) session 关联优先
        if (req.lockSessionId > 0) {
            long recordId = new SleepRecordSessionDao(c).recordForSession(req.lockSessionId);
            if (recordId > 0) {
                SleepRecordDao.Row rec = new SleepRecordDao(c).byId(recordId);
                if (rec != null) {
                    attrDao.insert(req.requestId, rec.planId, rec.sleepDate, null,
                            "SESSION_LINK", now);
                    attr = attrDao.get(req.requestId);
                }
            }
        }
        if (attr != null) return attr;
        // 2) 成功时的当前计划窗口（按完整排程策略含周末/推迟只固定一次；启动补偿不重新推导）
        SleepPlanDao planDao = new SleepPlanDao(c);
        SleepPlanDao.Row plan = planDao.defaultPlan();
        if (plan == null) return null;
        SleepWindow w = SleepSchedulePolicy.currentWindow(
                plan.bedMin, plan.wakeMin, plan.daysMask,
                Prefs.weekendEnabled(c), Prefs.weekendStartMin(c), Prefs.weekendEndMin(c),
                "", Prefs.delayDate(c), Prefs.delayMin(c), now, ZoneId.systemDefault());
        if (w == null) return null;
        PlanLockOperationDao ops = new PlanLockOperationDao(c);
        PlanLockOperationDao.Row op = ops.get(plan.id, w.sleepDate);
        String operationId = op == null ? null : op.operationId;
        attrDao.insert(req.requestId, plan.id, w.sleepDate, operationId,
                "CURRENT_WINDOW_AT_SUCCESS", now);
        return attrDao.get(req.requestId);
    }

    private static SleepWindow currentWindow(Context c, String sleepDate) {
        SleepPlanDao.Row plan = new SleepPlanDao(c).defaultPlan();
        if (plan == null) return null;
        long now = System.currentTimeMillis();
        SleepWindow w = SleepSchedulePolicy.currentWindow(
                plan.bedMin, plan.wakeMin, plan.daysMask,
                Prefs.weekendEnabled(c), Prefs.weekendStartMin(c), Prefs.weekendEndMin(c),
                "", Prefs.delayDate(c), Prefs.delayMin(c), now, ZoneId.systemDefault());
        if (w != null && w.sleepDate.equals(sleepDate)) return w;
        // 用 sleep_date 重建窗口（历史归属已固定；不改变归属）
        return SleepSchedulePolicy.windowForDate(
                java.time.LocalDate.parse(sleepDate),
                plan.bedMin, plan.wakeMin, plan.daysMask,
                Prefs.weekendEnabled(c), Prefs.weekendStartMin(c), Prefs.weekendEndMin(c),
                "", Prefs.delayDate(c), Prefs.delayMin(c), ZoneId.systemDefault());
    }

    /** 启动补偿：所有 SUCCEEDED 请求；sink 内部幂等，不按 7 天正确性边界。 */
    public static void reconcileAll(Context context) {
        Context c = context.getApplicationContext();
        try {
            List<UnlockRequestDao.Row> rows = new UnlockRequestDao(c).listSucceeded();
            for (UnlockRequestDao.Row r : rows) {
                onSucceeded(c, r.requestId);
            }
        } catch (Throwable t) {
            Log.e(TAG, "UnlockSuccessSink.reconcileAll failed", t);
        }
    }
}
