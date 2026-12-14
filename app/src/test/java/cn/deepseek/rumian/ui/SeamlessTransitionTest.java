package cn.deepseek.rumian.ui;

import org.junit.Test;

import static org.junit.Assert.*;

public class SeamlessTransitionTest {

    @Test public void versionThresholdMatchesColorOsSpec() {
        assertFalse(SeamlessTransition.isVersionEligible(0));
        assertFalse(SeamlessTransition.isVersionEligible(37000));
        assertTrue(SeamlessTransition.isVersionEligible(37001));
        assertTrue(SeamlessTransition.isVersionEligible(38001));
        assertTrue(SeamlessTransition.isVersionEligible(40001));
    }

    @Test public void fallbackCallsAreSafeWithoutOplusFramework() {
        assertFalse(SeamlessTransition.finishCurrentAnimation());
        SeamlessTransition.setForceLeashAlphaOut(null, true);
        String label = SeamlessTransition.statusLabel();
        assertNotNull(label);
        assertFalse(label.trim().isEmpty());
    }
}
