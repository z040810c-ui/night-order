package cn.deepseek.rumian.data;

import android.content.Context;
import android.content.Intent;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import cn.deepseek.rumian.core.PlanLockCoordinator;
import cn.deepseek.rumian.core.PlanSuppressionStore;
import cn.deepseek.rumian.core.UnlockSuccessSink;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** M0：T5 sink 固定归属/取消；coordinator 授权校验与 revoke epoch。 */
@RunWith(AndroidJUnit4.class)
public class M0T5AndCoordinatorTest {

    private Context ctx;
    private SQLiteDatabase db;
    private int oldBed, oldWake;
    private String oldStatus;

    @Before public void setUp() {
        ctx = ApplicationProvider.getApplicationContext();
        db = DatabaseManager.get(ctx).getWritableDatabase();
        db.delete("unlock_attributions", null, null);
        db.delete("sleep_records", null, null);
        db.delete("sleep_record_sessions", null, null);
        db.delete("plan_lock_operations", null, null);
        db.delete("plan_events", null, null);
        PlanSuppressionStore.clear(ctx);
        SleepPlanDao.Row plan = new SleepPlanDao(ctx).defaultPlan();
        assertNotNull(plan);
        oldBed = plan.bedMin;
        oldWake = plan.wakeMin;
        oldStatus = plan.status;
    }

    @After public void tearDown() {
        try {
            SleepPlanDao.Row plan = new SleepPlanDao(ctx).defaultPlan();
            if (plan != null) {
                new SleepPlanDao(ctx).updateWindow(plan.id, oldBed, oldWake, System.currentTimeMillis());
                new SleepPlanDao(ctx).setStatus(plan.id, oldStatus, System.currentTimeMillis());
            }
        } catch (Throwable ignored) {}
        PlanSuppressionStore.clear(ctx);
        db.delete("unlock_attributions", null, null);
        db.delete("sleep_records", null, null);
        db.delete("sleep_record_sessions", null, null);
        db.delete("plan_lock_operations", null, null);
        db.delete("plan_events", null, null);
    }

    @Test public void unlockSinkFixesAttributionAndCancelsOnce() {
        SleepPlanDao planDao = new SleepPlanDao(ctx);
        SleepPlanDao.Row plan = planDao.defaultPlan();
        long now = System.currentTimeMillis();
        // 当前北京时间 23:30 窗口内；用计划参数保证测试任意时间都能产生当前窗口
        java.time.ZonedDateTime z = java.time.Instant.ofEpochMilli(now)
                .atZone(java.time.ZoneId.systemDefault());
        int bed = z.getHour() * 60 + z.getMinute(); // 从现在开始
        int wake = (bed + 60) % 1440;               // 一小时后结束，跨午夜也合法
        assertTrue(planDao.updateWindow(plan.id, bed, wake, now));
        String requestId = "m0-t5-" + now;
        db.execSQL("INSERT INTO unlock_requests(request_id,state,source,month_key,quota_reserved," +
                        "refunded,failed_restore,retry_count,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
                new Object[]{requestId, "SUCCEEDED", "LOCK_PAGE", "2026-11", 1, 0, 0, 0, now});
        UnlockSuccessSink.onSucceeded(ctx, requestId);
        UnlockAttributionDao.Row attr = new UnlockAttributionDao(ctx).get(requestId);
        assertNotNull(attr);
        assertEquals("CURRENT_WINDOW_AT_SUCCESS", attr.basis);
        SleepRecordDao.Row rec = new SleepRecordDao(ctx).get(attr.planId, attr.sleepDate);
        assertNotNull(rec);
        assertEquals(SleepRecordDao.CANCELLED, rec.status);
        // 幂等
        UnlockSuccessSink.onSucceeded(ctx, requestId);
        SleepRecordDao.Row again = new SleepRecordDao(ctx).get(attr.planId, attr.sleepDate);
        assertEquals(SleepRecordDao.CANCELLED, again.status);
    }

    @Test public void coordinatorRejectsWrongFencingAndRevokesEpoch() {
        long now = System.currentTimeMillis();
        String sleepDate = "2026-11-03";
        String op = "START:1:" + sleepDate;
        String key = "START:1:" + sleepDate;
        PlanLockOperationDao ops = new PlanLockOperationDao(ctx);
        PlanLockOperationDao.Row row = ops.ensureStarting(1, sleepDate, op, now);
        PlanEventDao events = new PlanEventDao(ctx);
        events.register(key, PlanEventDao.EVENT_START, 1, sleepDate, op, now);
        PlanEventDao.Claim claim = events.claim(key, now, 60_000);
        assertNotNull(claim);
        Intent good = new Intent();
        good.putExtra(PlanLockCoordinator.EXTRA_OPERATION, op);
        good.putExtra(PlanLockCoordinator.EXTRA_AUTH_EPOCH, row.authEpoch);
        good.putExtra(PlanLockCoordinator.EXTRA_EVENT_KEY, key);
        good.putExtra(PlanLockCoordinator.EXTRA_CLAIM, claim.claimToken);
        good.putExtra(PlanLockCoordinator.EXTRA_FENCING, claim.fencingToken);
        good.putExtra(PlanLockCoordinator.EXTRA_PLAN_ID, 1L);
        good.putExtra(PlanLockCoordinator.EXTRA_SLEEP_DATE, sleepDate);
        assertTrue(PlanLockCoordinator.verifyForSurface(ctx, good));

        Intent bad = new Intent(good);
        bad.putExtra(PlanLockCoordinator.EXTRA_FENCING, claim.fencingToken + 1);
        assertFalse(PlanLockCoordinator.verifyForSurface(ctx, bad));

        PlanLockCoordinator.revokeForWindow(ctx, 1, sleepDate, "T5_CANCELLED", "CANCELLED");
        PlanLockOperationDao.Row after = ops.get(1, sleepDate);
        assertEquals(PlanLockOperationDao.STATE_ABORTED, after.state);
        assertTrue(after.authEpoch > row.authEpoch);
        assertFalse(PlanLockCoordinator.verifyForSurface(ctx, good));
        assertTrue(PlanSuppressionStore.isSuppressed(ctx, sleepDate));
    }
}
