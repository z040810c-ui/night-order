package cn.deepseek.rumian.logic;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 锁机防破功界面判定（纯逻辑，无 Android 依赖，可直接做 JVM 单元测试）。
 *
 * 原则：锁机期间放行普通系统设置（Wi-Fi、蓝牙、音量、亮度等），
 * 仅拦截指向本应用自身强停/卸载、无障碍开关、悬浮窗关闭、修改系统时间及停用设备管理器的高危页面。
 */
public final class TamperPolicy {

    private static final Set<String> PROTECTED_PACKAGES = new HashSet<>(Arrays.asList(
            "com.android.settings",
            "com.coloros.settings",
            "com.oplus.settings",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.oplus.appdetail",
            "com.oplus.safecenter",
            "com.oplus.securitypermission",
            "com.android.permissioncontroller",
            "com.miui.securitycenter"
    ));

    /** 各主流系统语音助手包名（ColorOS / HyperOS / HarmonyOS / OriginOS / OneUI / Google 等）。 */
    private static final Set<String> VOICE_ASSISTANT_PACKAGES = new HashSet<>(Arrays.asList(
            "com.heytap.speechassist",
            "com.coloros.speechassist",
            "com.oplus.speechassist",
            "com.oplus.breeno",
            "com.heytap.breeno",
            "com.miui.voiceassist",
            "com.huawei.vassistant",
            "com.hihonor.vassistant",
            "com.vivo.agent",
            "com.bbk.agent",
            "com.samsung.android.bixby.agent",
            "com.google.android.googlequicksearchbox",
            "com.google.android.apps.googleassistant",
            "com.flyme.voiceassistant"
    ));

    private TamperPolicy() {}

    public static boolean isSettingsOrInstaller(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        String p = pkg.toLowerCase(Locale.US);
        return PROTECTED_PACKAGES.contains(p);
    }

    public static boolean isTamperScreen(String pkg, String cls, String visibleText,
                                         String selfPkg, String selfLabel) {
        if (!isSettingsOrInstaller(pkg)) return false;

        String p = pkg.toLowerCase(Locale.US);
        String c = cls == null ? "" : cls.toLowerCase(Locale.US);
        String t = visibleText == null ? "" : visibleText.toLowerCase(Locale.US);
        String sp = selfPkg == null ? "" : selfPkg.toLowerCase(Locale.US);
        String sl = selfLabel == null ? "" : selfLabel.toLowerCase(Locale.US);

        boolean hasSelf = (!sl.isEmpty() && t.contains(sl)) || (!sp.isEmpty() && t.contains(sp));

        // 显式放行设置主页（避免主页菜单里出现“无障碍”入口文字导致误杀）
        boolean isTopDashboard = c.contains("toplevelsettings")
                || c.contains("settingshomepage")
                || (t.contains("网络") && t.contains("电池") && !hasSelf);
        if (isTopDashboard) return false;

        // 1. 卸载 / 安装器界面针对本应用
        if (p.contains("packageinstaller") || p.contains("appdetail")) {
            return hasSelf && (c.contains("uninstall") || t.contains("卸载") || t.contains("uninstall")
                    || t.contains("删除") || t.contains("停用"));
        }

        // 2. 应用详情页（强行停止 / 卸载 / 清除数据）
        boolean appInfoClass = c.contains("installedappdetails") || c.contains("appinfo")
                || c.contains("appmanage") || c.contains("appdetail");
        boolean appInfoActionText = t.contains("强行停止") || t.contains("force stop")
                || t.contains("卸载") || t.contains("uninstall")
                || t.contains("清除数据") || t.contains("clear data");
        if (hasSelf && (appInfoClass || appInfoActionText)) {
            return true;
        }

        // 3. 无障碍服务设置页（防止锁期关闭无障碍；排除设置父级菜单目录误判）
        if (c.contains("accessibility")) {
            return true;
        }
        if ((t.contains("无障碍") || t.contains("accessibility"))
                && (hasSelf || t.contains("已下载") || t.contains("downloaded")
                || t.contains("使用服务") || t.contains("use service"))) {
            return true;
        }

        // 4. 悬浮窗授权页针对本应用
        if ((c.contains("drawoverlay") || c.contains("overlay")) && hasSelf) {
            return true;
        }
        if (hasSelf && (t.contains("显示在其他应用") || t.contains("悬浮窗")
                || t.contains("appear on top") || t.contains("display over other apps"))) {
            return true;
        }

        // 5. 日期与时间设置（防止篡改时间窗；排除含无障碍/语言/手势的父级“系统设置”菜单）
        boolean isSubmenuIndex = t.contains("无障碍") || t.contains("accessibility")
                || t.contains("语言") || t.contains("手势");
        if (c.contains("datetime") || (!isSubmenuIndex && (t.contains("日期和时间")
                || t.contains("date & time") || t.contains("date and time"))
                && (t.contains("自动") || t.contains("时区")
                || t.contains("time zone") || t.contains("automatic")))) {
            return true;
        }

        // 6. 设备管理器停用页
        if (c.contains("deviceadmin") && (hasSelf || t.contains("停用") || t.contains("deactivate"))) {
            return true;
        }
        if (hasSelf && (t.contains("设备管理") || t.contains("device admin"))) {
            return true;
        }

        return false;
    }

    /** 从 Settings.Secure 组件串（如 pkg/.Cls 或 pkg）中提取纯包名。 */
    public static String extractPackageFromComponent(String component) {
        if (component == null) return null;
        String s = component.trim();
        if (s.isEmpty()) return null;
        int slash = s.indexOf('/');
        String pkg = slash > 0 ? s.substring(0, slash).trim() : s;
        if (pkg.isEmpty() || !pkg.contains(".")) return null;
        return pkg;
    }

    /**
     * 判断包名是否属于已知或系统当前默认语音助手。
     */
    public static boolean isVoiceAssistantPackage(String pkg, String... dynamicAssistantPkgs) {
        if (pkg == null || pkg.isEmpty()) return false;
        if (VOICE_ASSISTANT_PACKAGES.contains(pkg)) return true;
        if (dynamicAssistantPkgs != null) {
            for (String dyn : dynamicAssistantPkgs) {
                if (dyn != null && !dyn.isEmpty() && dyn.equals(pkg)) {
                    return true;
                }
            }
        }
        return false;
    }
}
