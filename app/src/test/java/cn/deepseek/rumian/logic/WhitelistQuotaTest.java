package cn.deepseek.rumian.logic;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WhitelistQuotaTest {

    @Test public void unlimitedNeverExpires() {
        WhitelistQuota q = new WhitelistQuota();
        q.addUsage("com.foo", 4000);
        q.addUsage("com.foo", 4000);
        assertFalse(q.isExpired("com.foo", 0));
        assertEquals(8000L, q.usedMs("com.foo"));
    }

    @Test public void clampsStepAndExpiresAndResets() {
        WhitelistQuota q = new WhitelistQuota();
        // 单次异常大步长（休眠恢复）应被限幅到 5000ms
        q.addUsage("com.chat", 60_000L);
        assertEquals(5000L, q.usedMs("com.chat"));
        assertFalse(q.isExpired("com.chat", 10_000L));
        assertEquals(5000L, q.remainingMs("com.chat", 10_000L));

        q.addUsage("com.chat", 5000L);
        assertTrue(q.isExpired("com.chat", 10_000L));
        assertEquals(0L, q.remainingMs("com.chat", 10_000L));

        q.reset();
        assertFalse(q.isExpired("com.chat", 10_000L));
        assertEquals(0L, q.usedMs("com.chat"));
    }
}
