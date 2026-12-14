package cn.deepseek.rumian.data;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import cn.deepseek.rumian.core.LockStateStore;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** M0：event claim/lease/fencing + plan_lock_operations 唯一 + runtime_generation。 */
@RunWith(AndroidJUnit4.class)
public class M0SecurityProtocolTest {

    private Context ctx;

    @Before public void setUp() {
        ctx = ApplicationProvider.getApplicationContext();
        DatabaseManager.get(ctx).getWritableDatabase().delete("plan_events", null, null);
        DatabaseManager.get(ctx).getWritableDatabase().delete("plan_lock_operations", null, null);
    }

    @Test public void claimLeaseFencingAndConditionalSubmit() {
        PlanEventDao dao = new PlanEventDao(ctx);
        String key = "START:1:2026-11-03";
        dao.register(key, PlanEventDao.EVENT_START, 1, "2026-11-03", "START:1:2026-11-03", 1000);
        PlanEventDao.Claim c1 = dao.claim(key, 2000, 60_000);
        assertNotNull(c1);
        assertEquals(1, c1.fencingToken);
        assertNull(dao.claim(key, 2000, 60_000)); // 租约未过期不可抢占
        assertFalse(dao.markSucceeded(key, "wrong", c1.fencingToken, 2000));
        PlanEventDao.Claim c2 = dao.claim(key, 70_001, 60_000); // 租约过期可接管
        assertNotNull(c2);
        assertEquals(2, c2.fencingToken);
        assertFalse(dao.markSucceeded(key, c1.claimToken, c1.fencingToken, 70_002));
        assertTrue(dao.markSucceeded(key, c2.claimToken, c2.fencingToken, 70_002));
        assertNull(dao.claim(key, 80_000, 60_000));
    }

    @Test public void oneOperationPerWindow() {
        PlanLockOperationDao dao = new PlanLockOperationDao(ctx);
        PlanLockOperationDao.Row r1 = dao.ensureStarting(1, "2026-11-03", "START:1:2026-11-03", 1000);
        assertNotNull(r1);
        PlanLockOperationDao.Row r2 = dao.ensureStarting(1, "2026-11-03", "START:1:2026-11-03", 2000);
        assertEquals(r1.id, r2.id);
        PlanLockOperationDao.Row r3 = dao.ensureStarting(1, "2026-11-03", "START:1:2026-11-03-other", 3000);
        assertEquals(r1.id, r3.id); // 唯一约束下不会产生第二条
    }

    @Test public void runtimeGenerationGuard() {
        LockStateStore.clearRuntime(ctx);
        assertTrue(LockStateStore.applyManualLock(ctx, 60_000, 0, System.currentTimeMillis() + 60_000,
                "boot", "task", 7));
        long gen = LockStateStore.generation(ctx);
        assertFalse(LockStateStore.clearRuntimeIfGeneration(ctx, gen - 1));
        assertTrue(LockStateStore.isRuntimeLocked(ctx));
        assertTrue(LockStateStore.clearRuntimeIfGeneration(ctx, gen));
        assertFalse(LockStateStore.isRuntimeLocked(ctx));
        assertTrue(LockStateStore.generation(ctx) > gen);
    }
}
