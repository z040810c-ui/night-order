package cn.deepseek.rumian.core;

import org.junit.Test;

import static org.junit.Assert.*;

public class A11yKeeperTest {

    private static final String PKG = "cn.deepseek.rumian";
    private static final String CLS = "cn.deepseek.rumian.A11yService";
    private static final String GKD = "li.songe.gkd/com.google.android.accessibility.selecttospeak.SelectToSpeakServiceCompanion";

    @Test public void containsService_supportsFullShortAndEmpty() {
        assertFalse(A11yKeeper.containsService(null, PKG, CLS));
        assertFalse(A11yKeeper.containsService("", PKG, CLS));
        assertFalse(A11yKeeper.containsService(GKD, PKG, CLS));

        assertTrue(A11yKeeper.containsService(PKG + "/" + CLS, PKG, CLS));
        assertTrue(A11yKeeper.containsService(PKG + "/.A11yService", PKG, CLS));
        assertTrue(A11yKeeper.containsService(GKD + ":" + PKG + "/" + CLS, PKG, CLS));
        assertTrue(A11yKeeper.containsService(GKD + ":" + PKG + "/.A11yService", PKG, CLS));
    }

    @Test public void withoutService_preservesOtherServicesCleanly() {
        assertEquals("", A11yKeeper.withoutService(null, PKG, CLS));
        assertEquals("", A11yKeeper.withoutService(PKG + "/" + CLS, PKG, CLS));
        assertEquals("", A11yKeeper.withoutService(PKG + "/.A11yService", PKG, CLS));
        assertEquals(GKD, A11yKeeper.withoutService(GKD + ":" + PKG + "/" + CLS, PKG, CLS));
        assertEquals(GKD, A11yKeeper.withoutService(PKG + "/.A11yService:" + GKD, PKG, CLS));
    }

    @Test public void withService_appendsWithoutDuplicatesOrTrailingColons() {
        assertEquals(PKG + "/" + CLS, A11yKeeper.withService(null, PKG, CLS));
        assertEquals(PKG + "/" + CLS, A11yKeeper.withService("", PKG, CLS));
        assertEquals(PKG + "/" + CLS, A11yKeeper.withService("null", PKG, CLS));
        assertEquals(GKD + ":" + PKG + "/" + CLS, A11yKeeper.withService(GKD, PKG, CLS));

        String existing = GKD + ":" + PKG + "/" + CLS;
        assertEquals(existing, A11yKeeper.withService(existing, PKG, CLS));
        String existingShort = GKD + ":" + PKG + "/.A11yService";
        assertEquals(existingShort, A11yKeeper.withService(existingShort, PKG, CLS));
    }
}
