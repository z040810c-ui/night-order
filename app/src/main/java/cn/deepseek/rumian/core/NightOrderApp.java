package cn.deepseek.rumian.core;

import android.app.Application;
import android.os.SystemClock;
import android.util.Log;

import java.util.concurrent.Executors;

import cn.deepseek.rumian.data.QuotaStateDao;

/** 应用入口：启动恢复收敛、进程死亡证据、请求对账、额度初始化。 */
public final class NightOrderApp extends Application {

    private static NightOrderApp INSTANCE;

    public static NightOrderApp get() { return INSTANCE; }

    @Override public void onCreate() {
        super.onCreate();
        INSTANCE = this;
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                boolean processDied = LockStateStore.markProcessStart(this);
                SystemEntryManager.onProcessStart(this);   // 进程死亡后不得保留入口放行
                BootSessionManager.Info boot = BootSessionManager.current(this);
                QuotaManager.ensureInitialized(this, boot);
                // M0：尽早触发数据库 v2 迁移；迁移失败只记录，不阻断阶段一锁定/恢复。
                try {
                    cn.deepseek.rumian.data.DatabaseManager.get(this).getWritableDatabase();
                } catch (Throwable t) {
                    Log.e("rumian", "db v2 init failed", t);
                }
                ManualLock.onProcessStart(this, boot);
                ClockGuard.register(this);
                RecoveryManager.finalizeFromFlag(this);
                // 顺序：迁移 → Recovery finalize → T5 全量补偿 → Reconciler。
                try {
                    UnlockSuccessSink.reconcileAll(this);
                } catch (Throwable t) {
                    Log.e("rumian", "unlock success reconcile failed", t);
                }
                try {
                    PlanEngine.reconcile(this, "APP_START");
                    cn.deepseek.rumian.PlanScheduler.reschedule(this);
                } catch (Throwable t) {
                    Log.e("rumian", "plan engine init failed", t);
                }
                Reconciler.run(this, processDied);
                Log.i("rumian", "NightOrderApp init done processDied=" + processDied
                        + " boot=" + boot
                        + " dbVersion=" + cn.deepseek.rumian.data.DatabaseManager.get(this).dbVersion());
            } catch (Throwable t) {
                Log.e("rumian", "NightOrderApp init failed", t);
                RecoveryLog.write(this, "APP", "init failed: " + t);
            }
        });
    }
}
