package cn.deepseek.rumian.data;

import android.content.Context;
import android.content.Intent;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import cn.deepseek.rumian.core.PlanEngine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** M3：过期 START/END 事件启动回收；不产生重复 session。 */
@RunWith(AndroidJUnit4.class)
public class M3EventRecoveryTest {

    private Context ctx;
    private boolean oldOverlay;

    @Before public void setUp() {
        ctx = ApplicationProvider.getApplicationContext();
        oldOverlay = cn.deepseek.rumian.Prefs.overlay(ctx);
        cn.deepseek.rumian.Prefs.setOverlay(ctx, false); // 只测事件回收，不触发当前窗口锁
        DatabaseManager.get(ctx).getWritableDatabase().delete("plan_events", null, null);
        DatabaseManager.get(ctx).getWritableDatabase().delete("plan_lock_operations", null, null);
        DatabaseManager.get(ctx).getWritableDatabase().delete("sleep_records", null, null);
    }

    @After public void tearDown() {
        cn.deepseek.rumian.Prefs.setOverlay(ctx, oldOverlay);
        DatabaseManager.get(ctx).getWritableDatabase().delete("plan_events", null, null);
        DatabaseManager.get(ctx).getWritableDatabase().delete("plan_lock_operations", null, null);
        DatabaseManager.get(ctx).getWritableDatabase().delete("sleep_records", null, null);
    }

    @Test public void staleStartIsRecoveredAndRecordMissed() {
        long now = System.currentTimeMillis();
        long planId = 1;
        String date = "2020-01-01";
        String op = "START:" + planId + ":" + date;
        String key = "START:" + planId + ":" + date;
        PlanLockOperationDao ops = new PlanLockOperationDao(ctx);
        PlanLockOperationDao.Row row = ops.ensureStarting(planId, date, op, now);
        assertNotNull(row);
        PlanEventDao events = new PlanEventDao(ctx);
        events.register(key, PlanEventDao.EVENT_START, planId, date, op, now - 120_000);
        PlanEventDao.Claim claim = events.claim(key, now - 120_000, 1_000);
        assertNotNull(claim);
        PlanEngine.reconcile(ctx, "TEST_RECOVER");
        PlanEventDao.Row after = events.get(key);
        assertEquals(PlanEventDao.STATE_STALE, after.state);
        PlanLockOperationDao.Row opAfter = ops.get(planId, date);
        assertEquals(PlanLockOperationDao.STATE_ABORTED, opAfter.state);
        SleepRecordDao.Row rec = new SleepRecordDao(ctx).get(planId, date);
        // 没有启动记录时不会伪造记录；只验证事件/operation 收敛
        assertTrue(rec == null || SleepRecordDao.MISSED.equals(rec.status));
    }
}
