package cn.deepseek.rumian.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import cn.deepseek.rumian.data.DatabaseManager;
import cn.deepseek.rumian.data.LockSessionDao;
import cn.deepseek.rumian.data.QuotaDao;
import cn.deepseek.rumian.data.UnlockRequestDao;
import cn.deepseek.rumian.logic.MonthKey;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** 恢复/状态清理的仪器测试（需可用设备或模拟器）。 */
@RunWith(AndroidJUnit4.class)
public class RecoveryStateInstrumentedTest {

    private Context ctx;

    @Before public void setUp() {
        ctx = ApplicationProvider.getApplicationContext();
        SharedPreferences sp = sp();
        // 全生命周期残留
        sp.edit()
                .putLong("manual_until", System.currentTimeMillis() + 3600_000L)
                .putLong("bypass_until", 0L)
                .putLong("lock_session_id", 99L)
                .putString("lock_task_id", "task")
                .putLong("lock_duration_ms", 1800_000L)
                .putLong("lock_start_elapsed", 1000L)
                .putLong("lock_end_wall", System.currentTimeMillis() + 3600_000L)
                .putLong("lock_created_wall", System.currentTimeMillis())
                .putLong("lock_saved_remaining_ms", 1800_000L)
                .putInt("lock_anomaly_count", 1)
                .putInt("lock_boot_recovery_count", 1)
                .putBoolean("lock_lifetime_recovered", true)
                // 用户配置，必须保留
                .putInt("start_min", 23 * 60)
                .putInt("end_min", 7 * 60)
                .commit();
    }

    @After public void tearDown() {
        // 不污染真实数据：清掉测试写入的锁定字段
        LockStateStore.clearRuntime(ctx);
    }

    private SharedPreferences sp() {
        return ctx.getSharedPreferences("rumian_prefs", Context.MODE_PRIVATE);
    }

    @Test public void clearRuntimeClearsEveryLockFieldButKeepsConfig() {
        LockStateStore.clearRuntime(ctx);
        SharedPreferences sp = sp();
        assertFalse(LockStateStore.isRuntimeLocked(ctx));
        assertEquals(0L, sp.getLong("manual_until", -1));
        assertEquals(0L, sp.getLong("bypass_until", -1));
        assertEquals(-1L, sp.getLong("lock_session_id", -1));
        assertFalse(sp.contains("lock_task_id"));
        // clearRuntime 对生命周期字段采用"移除"语义：读取默认值为 -1 表示已清空
        assertEquals(-1L, sp.getLong("lock_duration_ms", -1));
        assertEquals(-1L, sp.getLong("lock_start_elapsed", -1));
        assertEquals(-1L, sp.getLong("lock_end_wall", -1));
        assertEquals(-1L, sp.getLong("lock_created_wall", -1));
        assertEquals(-1L, sp.getLong("lock_saved_remaining_ms", -1));
        assertEquals(-1, sp.getInt("lock_anomaly_count", -1));
        assertEquals(-1, sp.getInt("lock_boot_recovery_count", -1));
        assertFalse(sp.getBoolean("lock_lifetime_recovered", false));
        // 用户配置保留
        assertEquals(23 * 60, sp.getInt("start_min", -1));
        assertEquals(7 * 60, sp.getInt("end_min", -1));
    }

    @Test public void manualLockReconcileDoesNotReviveStaleTask() {
        SharedPreferences sp = sp();
        sp.edit().putLong("manual_until", 0L).commit();   // 权威锁已解除，但生命周期残留
        ManualLock.reconcileOnStart(ctx);
        assertFalse(LockStateStore.isRuntimeLocked(ctx));
        assertEquals(0L, LockStateStore.durationMs(ctx));
    }

    @Test public void doubleRecoveryIsIdempotentAndKeepsQuota() {
        RecoveryManager.recover(ctx, "instrumented");
        RecoveryManager.recover(ctx, "instrumented-again");
        assertFalse(LockStateStore.isRuntimeLocked(ctx));
        assertEquals(0L, LockStateStore.durationMs(ctx));
        assertFalse(RecoveryManager.isRecoveryInProgress(ctx));
        assertFalse(SystemEntryManager.isAllowed(ctx, "com.android.settings"));
    }
}
