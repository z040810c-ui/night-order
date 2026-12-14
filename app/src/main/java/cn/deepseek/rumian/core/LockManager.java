package cn.deepseek.rumian.core;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;

import java.util.UUID;

import cn.deepseek.rumian.LockService;
import cn.deepseek.rumian.LockBaseActivity;
import cn.deepseek.rumian.ManualLockActivity;
import cn.deepseek.rumian.data.AuditDao;
import cn.deepseek.rumian.data.DatabaseManager;
import cn.deepseek.rumian.data.LockSessionDao;
import cn.deepseek.rumian.data.QuotaDao;
import cn.deepseek.rumian.data.UnlockRequestDao;
import cn.deepseek.rumian.logic.EvidenceSnapshot;
import cn.deepseek.rumian.logic.OverlayEvidence;
import cn.deepseek.rumian.logic.UnlockStateMachine;

/**
 * 锁定/解锁唯一入口（阶段 1 步骤 2）。
 *
 * T1 落库 PENDING → T2 只读校验 → T3 事务预留额度 + RESERVED →
 * T4.0 preimage → T4.1 清运行时 → T4.2 结束会话 → T4.3 撤遮罩 → T4.4 收 Activity →
 * T4.5 证据判定（成功则 SUCCEEDED，否则恢复 preimage + 退款 + FAILED）。
 */
public final class LockManager {

    public enum Source { DEBUG, OVERLAY, LOCK_PAGE, NOTIFICATION, HOME }

    public static final class Result {
        public boolean success;
        public String code;
        public String detail;
        @Override public String toString() { return code + " ok=" + success + " " + detail; }
    }

    private static volatile boolean processDied = false;

    private LockManager() {}

    public static void setProcessDied(boolean v) { processDied = v; }

    public static String newRequestId() { return UUID.randomUUID().toString(); }

    // ---------------- 证据（E1–E5） ----------------

    public static EvidenceSnapshot collect(Context c) {
        EvidenceSnapshot ev = new EvidenceSnapshot();
        ev.runtimeUnlocked = !LockStateStore.isRuntimeLocked(c);
        ev.serviceAlive = LockService.isServiceAlive();
        ev.heartbeatAgeMs = LockService.heartbeatAgeMs();
        ev.lockActivityVisible = ManualLockActivity.isVisible();

        if (ev.serviceAlive) {
            if (LockService.isOverlayAttached()) {
                ev.overlay = OverlayEvidence.ATTACHED_SHOWN;
            } else if (LockService.overlayError() != null && LockService.lastRemoveOk() <= 0) {
                ev.overlay = OverlayEvidence.UNKNOWN;
            } else {
                ev.overlay = OverlayEvidence.NOT_ATTACHED;
            }
        } else if (processDied) {
            ev.overlay = OverlayEvidence.PROCESS_DEAD_CONFIRMED;
        } else {
            // 服务未运行但进程存活：onDestroy 应已 remove；有错误则未知
            ev.overlay = LockService.overlayError() == null
                    ? OverlayEvidence.NOT_ATTACHED : OverlayEvidence.UNKNOWN;
        }
        return ev;
    }

    /** UI 层临时撤遮罩（恢复页/解锁页需要）；真正的解绑仍由 T4 流程负责。 */
    public static boolean hideOverlaysForUi(Context c) {
        return LockService.hideOverlaySync(600);
    }

    // ---------------- 锁定 ----------------

    public static long startManualLock(Context c, long durationMs, Source src) {
        Context app = c.getApplicationContext();
        long sessionId;
        boolean ok;
        // 与 Recovery R0/R1 共享串行门：检查恢复标志与写 session/runtime 不能被 R1 插入。
        synchronized (RecoveryGate.LOCK) {
            // v4 §8.2：恢复进行中禁止创建新锁定
            if (RecoveryManager.isRecoveryInProgress(app)) {
                new AuditDao(app).append("LOCK_BLOCKED", null,
                        "reason=RECOVERY_IN_PROGRESS source=" + src);
                return -1L;
            }
            if (PlanLockCoordinator.isPlanActive(app)) {
                new AuditDao(app).append("LOCK_BLOCKED", null,
                        "reason=PLAN_LOCK_ACTIVE source=" + src);
                return -1L;
            }
            // AUD-04：重复「立即锁机」幂等——手动锁生效期间直接拒绝，
            // 不新开 session、不覆盖锁期、不重复扣额度。
            if (LockStateStore.isRuntimeLocked(app)) {
                new AuditDao(app).append("LOCK_BLOCKED", null,
                        "reason=ALREADY_LOCKED source=" + src);
                return -1L;
            }
            QuotaManager.ensureInitialized(app);
            if (durationMs <= 0) durationMs = 30 * 60_000L;
            durationMs = Math.min(durationMs, 12 * 3600_000L);
            long now = System.currentTimeMillis();
            long endWall = now + durationMs;
            String token = BootSessionManager.sparkToken(app);
            String taskId = UUID.randomUUID().toString();

            sessionId = new LockSessionDao(app).start(now, endWall, token, src.name(), taskId);
            ok = LockStateStore.applyManualLock(app, durationMs,
                    SystemClock.elapsedRealtime(), endWall, token, taskId, sessionId);
            if (ok) {
                BootSessionManager.Info bi = new BootSessionManager.Info();
                bi.sameBoot = true;
                bi.newBoot = false;
                ManualLock.onProcessStart(app, bi);
            }
            new AuditDao(app).append("LOCK_START", null,
                    "session=" + sessionId + " source=" + src + " duration=" + durationMs + " ok=" + ok);
        }
        if (!ok) return -1;

        LockService.start(app);
        if (android.provider.Settings.canDrawOverlays(app)) {
            // A+：透明任务锚点 + Overlay 唯一锁面。
            // 延迟 380ms 静默挂起锚点，让主菜单退场微缩与锁机页入夜淡入连成一体，消除中途黑闪。
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                if (LockStateStore.isRuntimeLocked(app) && !RecoveryManager.isRecoveryInProgress(app)) {
                    LockBaseActivity.start(app);
                }
            }, 380L);
        } else {
            // 没有悬浮窗权限时只能退回完整锁屏 Activity。
            try {
                Intent i = new Intent(app, ManualLockActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                app.startActivity(i);
            } catch (Throwable t) {
                Log.e("rumian", "start fallback lock activity failed", t);
            }
        }
        return sessionId;
    }

    // ---------------- 强制解锁 ----------------

    public static Result forceUnlockNow(Context c, Source src) {
        return requestForceUnlock(c, src, newRequestId());
    }

    public static Result requestForceUnlock(Context c, Source src, String requestId) {
        final Context app = c.getApplicationContext();
        Result res = new Result();
        UnlockRequestDao reqDao = new UnlockRequestDao(app);
        QuotaManager.ensureInitialized(app);

        UnlockRequestDao.Row existing = reqDao.get(requestId);
        if (existing != null) return resultOf(existing);
        if (QuotaManager.quota(app).remaining <= 0) {
            res.code = "QUOTA_EXHAUSTED";
            res.detail = "remaining=0";
            return res;
        }

        long sessionId = new LockSessionDao(app).findActiveId();
        boolean runtimeLocked = LockStateStore.isRuntimeLocked(app);
        String month = QuotaManager.effectiveMonth(app);
        long now = System.currentTimeMillis();

        // T1
        try {
            reqDao.insertPending(requestId, src.name(), month, sessionId, null, now);
        } catch (Throwable t) {
            res.code = "DB_ERROR";
            res.detail = "insert pending: " + t;
            return res;
        }

        // T2
        if (!runtimeLocked || sessionId < 0) {
            reqDao.markFailed(requestId, "NO_ACTIVE_LOCK", false, now);
            new AuditDao(app).append("UNLOCK_FAILED", requestId, "NO_ACTIVE_LOCK");
            res.code = "NO_ACTIVE_LOCK";
            res.detail = "runtimeLocked=" + runtimeLocked + " session=" + sessionId;
            return res;
        }

        // T3：额度预留 + 请求状态同一事务
        DatabaseManager dm = DatabaseManager.get(app);
        boolean reserved;
        try {
            reserved = dm.tx(() -> {
                if (!new QuotaDao(app).tryReserve(month, QuotaManager.LIMIT)) return false;
                if (!reqDao.markReserved(requestId, System.currentTimeMillis())) {
                    throw new IllegalStateException("markReserved failed");
                }
                return true;
            });
        } catch (Throwable t) {
            reserved = false;
            Log.e("rumian", "T3 failed", t);
        }
        if (!reserved) {
            reqDao.markFailed(requestId, "QUOTA_OR_DB", false, now);
            new AuditDao(app).append("UNLOCK_FAILED", requestId, "T3 reserve failed");
            res.code = "QUOTA_EXHAUSTED";
            res.detail = "reserve failed";
            return res;
        }
        new AuditDao(app).append("QUOTA_RESERVED", requestId, "month=" + month);

        UnlockRequestDao.Row row = reqDao.get(requestId);
        return runT4(app, row);
    }

    // ---------------- T4 执行（初始 + 对账恢复共用） ----------------

    static Result runT4(Context c, UnlockRequestDao.Row row) {
        Result res = new Result();
        UnlockRequestDao reqDao = new UnlockRequestDao(c);
        String requestId = row.requestId;
        String preimage = row.preimageJson;

        try {
            // T4.0 preimage
            CrashInjector.maybeCrash(c, CrashInjector.BEFORE_T40);
            if (preimage == null || preimage.isEmpty()) {
                preimage = LockStateStore.capture(c);
                android.content.ContentValues v = new android.content.ContentValues();
                v.put("preimage_json", preimage);
                DatabaseManager.get(c).getWritableDatabase().update("unlock_requests", v,
                        "request_id=?", new String[]{requestId});
            }
            reqDao.updatePhase(requestId, "T40");
            CrashInjector.maybeCrash(c, CrashInjector.AFTER_T40);

            // T4.1 清运行时锁
            if (LockStateStore.isRuntimeLocked(c)) {
                boolean cleared = LockStateStore.clearRuntime(c);
                if (!cleared) return failWithRestore(c, reqDao, row, preimage, "CLEAR_RUNTIME_FAILED");
            }
            reqDao.updatePhase(requestId, "T41");
            new AuditDao(c).append("T4_RUNTIME_CLEARED", requestId, LockManager.collect(c).compact());
            CrashInjector.maybeCrash(c, CrashInjector.AFTER_T41);

            // T4.2 结束会话（并发裁决）
            boolean ended;
            if (row.lockSessionId > 0) {
                ended = new LockSessionDao(c).endIfActive(row.lockSessionId,
                        System.currentTimeMillis(), "FORCE_UNLOCK");
            } else {
                ended = true;
            }
            if (!ended) {
                return failRefund(c, reqDao, row, "ALREADY_ENDED");
            }
            reqDao.updatePhase(requestId, "T42");
            CrashInjector.maybeCrash(c, CrashInjector.AFTER_T42);

            // T4.3–T4.5 在解锁保护锁内执行，避免 LockService.tickLight() 在 T4.3-T4.5 空档期重新拉起遮罩
            LockService.setUnlockInProgress(true);
            try {
                // T4.3 撤遮罩（同步验证）
                boolean hidden = LockService.hideOverlaySync(1200);
                if (!hidden || LockService.isOverlayAttached()) {
                    return failWithRestore(c, reqDao, row, preimage, "OVERLAY_STUCK");
                }
                reqDao.updatePhase(requestId, "T43");
                CrashInjector.maybeCrash(c, CrashInjector.AFTER_T43);

                // T4.4 收 Activity（含 A+ 透明锚点）
                ManualLockActivity.finishCurrent();
                LockBaseActivity.finishCurrent();
                long until = SystemClock.elapsedRealtime() + 400;
                while (ManualLockActivity.isVisible() && SystemClock.elapsedRealtime() < until) {
                    try { Thread.sleep(50); } catch (InterruptedException ignored) {}
                }
                reqDao.updatePhase(requestId, "T44");
                CrashInjector.maybeCrash(c, CrashInjector.AFTER_T44);

                // T4.5 证据判定
                CrashInjector.maybeCrash(c, CrashInjector.BEFORE_T5);
                EvidenceSnapshot ev = collect(c);
                boolean ok = !LockStateStore.isRuntimeLocked(c) && ev.overlayGone();
                if (!ok) {
                    Log.e("rumian", "T4.5 evidence failed " + ev.compact());
                    return failWithRestore(c, reqDao, row, preimage, "EVIDENCE_FAILED");
                }
                if (reqDao.markSucceeded(requestId, System.currentTimeMillis())) {
                    CrashInjector.maybeCrash(c, CrashInjector.AFTER_T5_MARK);
                    new AuditDao(c).append("UNLOCK_OK", requestId, ev.compact());
                    try {
                        UnlockSuccessSink.onSucceeded(c, requestId);
                    } catch (Throwable t) {
                        Log.e("rumian", "UnlockSuccessSink failed", t);
                    }
                    res.success = true;
                    res.code = "SUCCEEDED";
                    res.detail = ev.compact();
                    return res;
                }
                return failRefund(c, reqDao, row, "MARK_SUCCEEDED_FAILED");
            } finally {
                LockService.setUnlockInProgress(false);
            }
        } catch (Throwable t) {
            Log.e("rumian", "T4 exception", t);
            return failWithRestore(c, reqDao, row, preimage, "T4_EXCEPTION:" + t);
        }
    }

    private static Result failWithRestore(Context c, UnlockRequestDao reqDao,
                                          UnlockRequestDao.Row row, String preimage, String reason) {
        boolean restored = preimage != null && !preimage.isEmpty()
                && LockStateStore.restore(c, preimage);
        if (!restored) reqDao.markFailedRestore(row.requestId);
        Result r = failRefund(c, reqDao, row, reason + (restored ? "" : ":RESTORE_FAILED"));
        new AuditDao(c).append("UNLOCK_ROLLBACK", row.requestId,
                "reason=" + reason + " restored=" + restored);
        return r;
    }

    private static Result failRefund(Context c, UnlockRequestDao reqDao,
                                     UnlockRequestDao.Row row, String reason) {
        Result r = new Result();
        boolean refunded = false;
        try {
            if (row.quotaReserved) {
                refunded = DatabaseManager.get(c).tx(
                        () -> new QuotaDao(c).refund(row.monthKey));
            }
        } catch (Throwable t) {
            Log.e("rumian", "refund failed", t);
        }
        reqDao.markFailed(row.requestId, reason, refunded, System.currentTimeMillis());
        new AuditDao(c).append("UNLOCK_FAILED", row.requestId,
                "reason=" + reason + " refunded=" + refunded);
        r.success = false;
        r.code = "FAILED";
        r.detail = reason + " refunded=" + refunded;
        return r;
    }

    private static Result resultOf(UnlockRequestDao.Row row) {
        Result r = new Result();
        r.code = row.state;
        r.success = "SUCCEEDED".equals(row.state);
        r.detail = "existing request state=" + row.state + " phase=" + row.phase;
        return r;
    }

    // ---------------- 对账恢复 ----------------

    public static void resume(Context c, UnlockRequestDao.Row row) {
        EvidenceSnapshot ev = collect(c);
        UnlockStateMachine.State state;
        UnlockStateMachine.Phase phase;
        try {
            state = UnlockStateMachine.State.valueOf(row.state);
            phase = UnlockStateMachine.Phase.valueOf(row.phase == null ? "NONE" : row.phase);
        } catch (Throwable t) {
            new AuditDao(c).append("RECONCILE_SKIP", row.requestId, "bad state/phase");
            return;
        }
        UnlockStateMachine.Outcome out = UnlockStateMachine.reconcile(
                state, phase, row.quotaReserved,
                !LockStateStore.isRuntimeLocked(c), ev.overlayGone(),
                row.failedRestore, row.retryCount);

        UnlockRequestDao reqDao = new UnlockRequestDao(c);
        new AuditDao(c).append("RECONCILE", row.requestId,
                "outcome=" + out + " " + ev.compact());

        switch (out) {
            case SUCCEED: {
                // 补做未完成的收尾，再置 SUCCEEDED
                if (row.lockSessionId > 0) {
                    new LockSessionDao(c).endIfActive(row.lockSessionId,
                            System.currentTimeMillis(), "FORCE_UNLOCK");
                }
                LockService.hideOverlaySync(1200);
                ManualLockActivity.finishCurrent();
                LockBaseActivity.finishCurrent();
                if (reqDao.markSucceeded(row.requestId, System.currentTimeMillis())) {
                    CrashInjector.maybeCrash(c, CrashInjector.AFTER_T5_MARK);
                    new AuditDao(c).append("UNLOCK_OK_RECONCILED", row.requestId, ev.compact());
                    try {
                        UnlockSuccessSink.onSucceeded(c, row.requestId);
                    } catch (Throwable t) {
                        Log.e("rumian", "UnlockSuccessSink resume failed", t);
                    }
                }
                break;
            }
            case RETRY_T4: {
                reqDao.bumpRetry(row.requestId);
                UnlockRequestDao.Row fresh = reqDao.get(row.requestId);
                runT4(c, fresh == null ? row : fresh);
                break;
            }
            case RELOCK_AND_FAIL: {
                String pre = row.preimageJson;
                boolean restored = pre != null && LockStateStore.restore(c, pre);
                if (!restored) reqDao.markFailedRestore(row.requestId);
                failRefund(c, reqDao, row, "RELOCK_AND_FAIL");
                break;
            }
            case FAIL_REFUND: {
                // 请求未成功且运行时已解锁：把关联会话一并收口，避免遗留 open session
                if (!LockStateStore.isRuntimeLocked(c)) {
                    if (row.lockSessionId > 0) {
                        new LockSessionDao(c).endIfActive(row.lockSessionId,
                                System.currentTimeMillis(), "RECONCILE_REFUND");
                    } else {
                        long active = new LockSessionDao(c).findActiveId();
                        if (active > 0) {
                            new LockSessionDao(c).endIfActive(active,
                                    System.currentTimeMillis(), "RECONCILE_REFUND");
                        }
                    }
                }
                failRefund(c, reqDao, row, "RECONCILE_REFUND");
                break;
            }
            case KEEP:
            default:
                break;
        }
    }
}
