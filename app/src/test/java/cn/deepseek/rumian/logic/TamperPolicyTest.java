package cn.deepseek.rumian.logic;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TamperPolicyTest {

    private static final String SELF = "cn.deepseek.rumian";
    private static final String LABEL = "夜序";

    @Test public void normalSettingsAllowed() {
        assertFalse(TamperPolicy.isTamperScreen(
                "com.android.settings",
                "com.android.settings.Settings$WifiSettingsActivity",
                "WLAN 已连接", SELF, LABEL));
        assertFalse(TamperPolicy.isTamperScreen(
                "com.android.settings",
                "com.android.settings.homepage.TopLevelSettings",
                "网络和互联网 电池 无障碍 系统", SELF, LABEL));
    }

    @Test public void appInfoForceStopAndUninstallBlocked() {
        assertTrue(TamperPolicy.isTamperScreen(
                "com.android.settings",
                "com.android.settings.applications.InstalledAppDetails",
                "夜序 强行停止 卸载", SELF, LABEL));
        assertTrue(TamperPolicy.isTamperScreen(
                "com.android.settings",
                "com.android.settings.SubSettings",
                "应用信息 夜序 Force stop", SELF, LABEL));
        assertTrue(TamperPolicy.isTamperScreen(
                "com.google.android.packageinstaller",
                "com.android.packageinstaller.UninstallerActivity",
                "要卸载 夜序 吗？", SELF, LABEL));
    }

    @Test public void otherAppInfoAllowed() {
        assertFalse(TamperPolicy.isTamperScreen(
                "com.android.settings",
                "com.android.settings.applications.InstalledAppDetails",
                "Chrome 强行停止 存储", SELF, LABEL));
    }

    @Test public void accessibilityAndDateTimeAndOverlayBlocked() {
        assertTrue(TamperPolicy.isTamperScreen(
                "com.android.settings",
                "com.android.settings.accessibility.AccessibilitySettings",
                "无障碍", SELF, LABEL));
        assertTrue(TamperPolicy.isTamperScreen(
                "com.android.settings",
                "com.android.settings.datetime.DateTimeSettings",
                "日期和时间 自动设置时间", SELF, LABEL));
        assertTrue(TamperPolicy.isTamperScreen(
                "com.android.settings",
                "com.android.settings.SubSettings",
                "显示在其他应用的上层 夜序", SELF, LABEL));
    }

    @Test public void colorOsSystemSettingsSubmenuNotFalseBlocked() {
        assertFalse(TamperPolicy.isTamperScreen(
                "com.android.settings",
                "com.android.settings.SubSettings",
                "系统设置 语言与输入法 日期和时间 无障碍 OTG连接 10分钟不使用自动关闭",
                SELF, LABEL));
        assertFalse(TamperPolicy.isTamperScreen(
                "com.oplus.wirelesssettings",
                "com.android.settings.SettingsActivity",
                "WLAN 已连接 Wi-Fi 助理",
                SELF, LABEL));
        assertTrue(TamperPolicy.isTamperScreen(
                "com.oplus.safecenter",
                "com.oplus.appdetail.AppDetailsActivity",
                "夜序 强行停止 卸载",
                SELF, LABEL));
    }

    @Test public void voiceAssistantPackagesDetectedSafely() {
        assertTrue(TamperPolicy.isVoiceAssistantPackage("com.heytap.speechassist", null, null));
        assertTrue(TamperPolicy.isVoiceAssistantPackage("com.miui.voiceassist", null, null));
        assertTrue(TamperPolicy.isVoiceAssistantPackage("com.huawei.vassistant", null, null));
        assertTrue(TamperPolicy.isVoiceAssistantPackage("com.vivo.agent", null, null));

        String dyn1 = TamperPolicy.extractPackageFromComponent("com.custom.ai/.AssistantActivity");
        String dyn2 = TamperPolicy.extractPackageFromComponent("com.vendor.voice");
        assertTrue(TamperPolicy.isVoiceAssistantPackage("com.custom.ai", dyn1, dyn2));

        assertFalse(TamperPolicy.isVoiceAssistantPackage(SELF, dyn1, dyn2));
        assertFalse(TamperPolicy.isVoiceAssistantPackage("com.tencent.mm", dyn1, dyn2));
        assertFalse(TamperPolicy.isVoiceAssistantPackage("com.android.systemui", dyn1, dyn2));
        assertFalse(TamperPolicy.isVoiceAssistantPackage(null, dyn1, dyn2));
    }
}
