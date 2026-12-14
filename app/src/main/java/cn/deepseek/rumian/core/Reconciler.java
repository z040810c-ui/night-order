package cn.deepseek.rumian.core;

import android.content.Context;
import android.util.Log;

import cn.deepseek.rumian.data.AuditDao;
import cn.deepseek.rumian.data.UnlockRequestDao;

/** 崩溃/重启后的请求对账：按 v4 §4.2/§4.3 收敛所有非终态请求。 */
public final class Reconciler {

    private Reconciler() {}

    public static void run(Context c, boolean processDied) {
        Context app = c.getApplicationContext();
        LockManager.setProcessDied(processDied);
        try {
            RecoveryManager.finalizeFromFlag(app);
        } catch (Throwable t) {
            Log.e("rumian", "reconciler recovery finalize failed", t);
        }
        UnlockRequestDao dao = new UnlockRequestDao(app);
        for (UnlockRequestDao.Row row : dao.listNonTerminal()) {
            try {
                LockManager.resume(app, row);
            } catch (Throwable t) {
                Log.e("rumian", "reconcile failed " + row.requestId, t);
                new AuditDao(app).append("RECONCILE_ERROR", row.requestId, String.valueOf(t));
            }
        }
    }
}
