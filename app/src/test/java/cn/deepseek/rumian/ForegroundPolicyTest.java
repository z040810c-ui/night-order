package cn.deepseek.rumian;

import org.junit.Test;

import static org.junit.Assert.*;

public class ForegroundPolicyTest {

    @Test public void usageKeepOnlyActiveWithoutAccessibilityAndWithUsagePerm() {
        assertFalse(ForegroundApp.shouldUseUsageKeep(true, false));
        assertFalse(ForegroundApp.shouldUseUsageKeep(true, true));
        assertFalse(ForegroundApp.shouldUseUsageKeep(false, false));
        assertTrue(ForegroundApp.shouldUseUsageKeep(false, true));
    }

    @Test public void a11yFallbackWindowShortensWhenConnected() {
        assertEquals(ForegroundApp.A11Y_CONNECTED_FALLBACK_MS,
                ForegroundApp.a11yFallbackFreshMs(true));
        assertEquals(ForegroundApp.A11Y_FRESH_MS,
                ForegroundApp.a11yFallbackFreshMs(false));
        assertTrue(ForegroundApp.a11yFallbackFreshMs(true) < ForegroundApp.a11yFallbackFreshMs(false));
    }
}
