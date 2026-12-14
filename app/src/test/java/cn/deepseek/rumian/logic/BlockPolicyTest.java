package cn.deepseek.rumian.logic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class BlockPolicyTest {

    @Test public void selfNeverBlocked() {
        BlockPolicy.Decision d = BlockPolicy.decide(true, false, false, false, false);
        assertFalse(d.block);
        assertEquals(BlockPolicy.Reason.SELF, d.reason);
    }

    @Test public void unknownForegroundBlocked() {
        BlockPolicy.Decision d = BlockPolicy.decide(false, false, false, true, true);
        assertTrue(d.block);
        assertEquals(BlockPolicy.Reason.UNKNOWN_FG, d.reason);
    }

    @Test public void entryAllowedWins() {
        BlockPolicy.Decision d = BlockPolicy.decide(false, true, true, false, false);
        assertFalse(d.block);
        assertEquals(BlockPolicy.Reason.ENTRY_ALLOWED, d.reason);
    }

    @Test public void alwaysAllowedAndWhitelist() {
        assertFalse(BlockPolicy.decide(false, true, false, true, false).block);
        assertFalse(BlockPolicy.decide(false, true, false, false, true).block);
        assertEquals(BlockPolicy.Reason.ALWAYS_ALLOWED,
                BlockPolicy.decide(false, true, false, true, false).reason);
        assertEquals(BlockPolicy.Reason.WHITELIST,
                BlockPolicy.decide(false, true, false, false, true).reason);
    }

    @Test public void normalAppBlocked() {
        BlockPolicy.Decision d = BlockPolicy.decide(false, true, false, false, false);
        assertTrue(d.block);
        assertEquals(BlockPolicy.Reason.BLOCKED, d.reason);
    }

    @Test public void systemUiIsTransientNotUserExit() {
        assertTrue(BlockPolicy.isTransientSystemUi("com.android.systemui"));
        assertTrue(BlockPolicy.isTransientSystemUi("com.android.systemui:notification"));
        assertFalse(BlockPolicy.isTransientSystemUi("com.android.settings"));
        assertFalse(BlockPolicy.isTransientSystemUi(null));
        assertFalse(BlockPolicy.isTransientSystemUi(""));
    }

    @Test public void sandboxOnlyBlocksTargetApp() {
        assertTrue(BlockPolicy.shouldBlockSandbox("com.foo", "com.foo"));
        assertFalse(BlockPolicy.shouldBlockSandbox("com.android.launcher", "com.foo"));
        assertFalse(BlockPolicy.shouldBlockSandbox(null, "com.foo"));
        assertFalse(BlockPolicy.shouldBlockSandbox("com.foo", null));
    }

    @Test public void transientSystemOverlaysMatchedAndNormalAppsExcluded() {
        assertTrue(BlockPolicy.isTransientSystemOverlay("com.android.systemui"));
        assertTrue(BlockPolicy.isTransientSystemOverlay("com.android.systemui:notification"));
        assertTrue(BlockPolicy.isTransientSystemOverlay("android"));
        assertTrue(BlockPolicy.isTransientSystemOverlay("android:ui"));
        assertTrue(BlockPolicy.isTransientSystemOverlay("com.coloros.screenrecorder"));
        assertTrue(BlockPolicy.isTransientSystemOverlay("com.oplus.screenrecorder:ui"));
        assertTrue(BlockPolicy.isTransientSystemOverlay("com.oplus.smartsidebar"));
        assertTrue(BlockPolicy.isTransientSystemOverlay("com.coloros.floatassistant"));
        assertTrue(BlockPolicy.isTransientSystemOverlay("com.miui.screenrecorder"));
        assertTrue(BlockPolicy.isTransientSystemOverlay("com.miui.freeform"));
        assertTrue(BlockPolicy.isTransientSystemOverlay("com.vivo.screenrecorder"));
        assertTrue(BlockPolicy.isTransientSystemOverlay("com.vivo.floatball"));
        assertTrue(BlockPolicy.isTransientSystemOverlay("com.hihonor.screenrecorder"));
        assertTrue(BlockPolicy.isTransientSystemOverlay("com.samsung.android.app.smartcapture"));

        assertFalse(BlockPolicy.isTransientSystemOverlay("com.tencent.mm"));
        assertFalse(BlockPolicy.isTransientSystemOverlay("com.whatsapp"));
        assertFalse(BlockPolicy.isTransientSystemOverlay("com.android.settings"));
        assertFalse(BlockPolicy.isTransientSystemOverlay(null));
        assertFalse(BlockPolicy.isTransientSystemOverlay(""));
    }

    @Test public void knownImePackagesMatchedSafely() {
        assertTrue(BlockPolicy.isKnownImePackage("com.baidu.input"));
        assertTrue(BlockPolicy.isKnownImePackage("com.baidu.input_oppo"));
        assertTrue(BlockPolicy.isKnownImePackage("com.sohu.inputmethod.sogou"));
        assertTrue(BlockPolicy.isKnownImePackage("com.sohu.inputmethod.sogou.xiaomi:push"));
        assertTrue(BlockPolicy.isKnownImePackage("com.iflytek.inputmethod"));
        assertTrue(BlockPolicy.isKnownImePackage("com.tencent.wetype"));
        assertTrue(BlockPolicy.isKnownImePackage("com.google.android.inputmethod.latin"));
        assertTrue(BlockPolicy.isKnownImePackage("com.vivo.secime.service"));
        assertTrue(BlockPolicy.isKnownImePackage("com.miui.securityinputmethod"));
        assertTrue(BlockPolicy.isKnownImePackage("com.oplus.securitykeyboard"));

        assertFalse(BlockPolicy.isKnownImePackage("com.tencent.mm"));
        assertFalse(BlockPolicy.isKnownImePackage("com.tencent.mobileqq"));
        assertFalse(BlockPolicy.isKnownImePackage("com.ss.android.ugc.aweme"));
        assertFalse(BlockPolicy.isKnownImePackage(null));
        assertFalse(BlockPolicy.isKnownImePackage(""));
    }

    @Test public void ignoredA11yClassesFiltered() {
        assertTrue(BlockPolicy.isIgnoredA11yClass("android.widget.Toast"));
        assertTrue(BlockPolicy.isIgnoredA11yClass("android.widget.Toast$TN"));
        assertTrue(BlockPolicy.isIgnoredA11yClass("android.inputmethodservice.SoftInputWindow"));
        assertTrue(BlockPolicy.isIgnoredA11yClass("com.foo.InputMethodPopup"));

        assertFalse(BlockPolicy.isIgnoredA11yClass("com.tencent.mm.ui.LauncherUI"));
        assertFalse(BlockPolicy.isIgnoredA11yClass(null));
        assertFalse(BlockPolicy.isIgnoredA11yClass(""));
    }

    @Test public void unauthorizedLaunchBounceOnlyTargetsBlockedApps() {
        // 音乐卡片点开未授权应用 -> 必须立刻退回
        assertTrue(BlockPolicy.shouldBounceUnauthorizedLaunch(
                true, true, false, false,
                false, false, false, false, false, false, false, false));

        // 只要是系统设置/电话/输入法/白名单/桌面/瞬态/自身，绝不误退
        assertFalse(BlockPolicy.shouldBounceUnauthorizedLaunch(
                true, true, false, false,
                false, false, false, true, false, false, false, false));
        assertFalse(BlockPolicy.shouldBounceUnauthorizedLaunch(
                true, true, false, false,
                false, false, false, false, true, false, false, false));
        assertFalse(BlockPolicy.shouldBounceUnauthorizedLaunch(
                true, true, false, false,
                false, true, false, false, false, false, false, false));
        assertFalse(BlockPolicy.shouldBounceUnauthorizedLaunch(
                true, true, false, false,
                false, false, true, false, false, false, false, false));
        assertFalse(BlockPolicy.shouldBounceUnauthorizedLaunch(
                true, true, false, false,
                false, false, false, false, false, true, false, false));
        assertFalse(BlockPolicy.shouldBounceUnauthorizedLaunch(
                true, true, false, false,
                false, false, false, false, false, false, true, false));
        assertFalse(BlockPolicy.shouldBounceUnauthorizedLaunch(
                true, true, false, false,
                false, false, false, false, false, false, false, true));
        assertFalse(BlockPolicy.shouldBounceUnauthorizedLaunch(
                true, true, false, false,
                true, false, false, false, false, false, false, false));

        // 应急界面/白名单启动宽限/未锁机/遮罩未显示 -> 不退回
        assertFalse(BlockPolicy.shouldBounceUnauthorizedLaunch(
                true, true, true, false,
                false, false, false, false, false, false, false, false));
        assertFalse(BlockPolicy.shouldBounceUnauthorizedLaunch(
                true, true, false, true,
                false, false, false, false, false, false, false, false));
        assertFalse(BlockPolicy.shouldBounceUnauthorizedLaunch(
                false, true, false, false,
                false, false, false, false, false, false, false, false));
        assertFalse(BlockPolicy.shouldBounceUnauthorizedLaunch(
                true, false, false, false,
                false, false, false, false, false, false, false, false));
    }
}
