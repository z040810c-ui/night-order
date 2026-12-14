package cn.deepseek.rumian.logic;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 是否拦截前台应用（纯逻辑，可单测）。
 * 未知前台一律拦截；受控系统入口放行优先于白名单；白名单只放行用户显式选择的应用。
 */
public final class BlockPolicy {

    public enum Reason { SELF, UNKNOWN_FG, ENTRY_ALLOWED, ALWAYS_ALLOWED, WHITELIST, BLOCKED }

    private static final Set<String> TRANSIENT_SYSTEM_PACKAGES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "android",
                    // ColorOS / Oplus / OnePlus
                    "com.coloros.screenrecorder",
                    "com.oplus.screenrecorder",
                    "com.coloros.floatassistant",
                    "com.oplus.floatassistant",
                    "com.coloros.smartsidebar",
                    "com.oplus.smartsidebar",
                    "com.coloros.screenshot",
                    "com.oplus.screenshot",
                    "com.oplus.gesture",
                    "com.oplus.exsystemservice",
                    "com.oplus.aod",
                    "com.coloros.aod",
                    // Xiaomi / MIUI / HyperOS
                    "com.miui.screenrecorder",
                    "com.miui.freeform",
                    "com.miui.touchassistant",
                    "com.miui.notification",
                    "com.xiaomi.mirror",
                    "com.miui.securityinputmethod",
                    // vivo / OriginOS
                    "com.vivo.screenrecorder",
                    "com.vivo.smartshot",
                    "com.vivo.floatball",
                    "com.vivo.smartmultiwindow",
                    "com.vivo.upslide",
                    "com.vivo.secime.service",
                    // Huawei / Honor
                    "com.huawei.himovie",
                    "com.hihonor.screenrecorder",
                    "com.huawei.android.FloatTasks",
                    "com.huawei.secime",
                    "com.hihonor.secime",
                    // Samsung
                    "com.samsung.android.app.smartcapture",
                    "com.samsung.android.app.cocktailbarservice"
            )));

    private static final String[] KNOWN_IME_PREFIXES = {
            "com.baidu.input",
            "com.sohu.inputmethod",
            "com.iflytek.inputmethod",
            "com.tencent.wetype",
            "com.tencent.qqpinyin",
            "com.google.android.inputmethod",
            "com.touchtype.swiftkey",
            "com.samsung.android.honeyboard",
            "com.huawei.ohos.inputmethod",
            "com.hihonor.inputmethod",
            "com.vivo.ai.ime",
            "com.vivo.secime",
            "com.miui.securityinputmethod",
            "com.oplus.securitykeyboard",
            "com.coloros.securitykeyboard",
            "com.android.inputmethod",
            "com.xinshuru.inputmethod",
            "com.komoxo.octopusime",
            "com.osfans.trime",
            "org.fcitx"
    };

    private static final String[] TRANSIENT_SYSTEM_SUFFIXES = {
            ".screenrecorder",
            ".screenshot",
            ".floatassistant",
            ".smartsidebar",
            ".floatball",
            ".securitykeyboard",
            ".secime"
    };

    public static final class Decision {
        public final boolean block;
        public final Reason reason;

        Decision(boolean block, Reason reason) {
            this.block = block;
            this.reason = reason;
        }

        @Override public String toString() { return (block ? "BLOCK" : "ALLOW") + "(" + reason + ")"; }
    }

    private BlockPolicy() {}

    public static String stripProcessSuffix(String pkg) {
        if (pkg == null) return "";
        int colon = pkg.indexOf(':');
        return colon > 0 ? pkg.substring(0, colon) : pkg;
    }

    /**
     * SystemUI（通知栏/控制中心）是全屏展开时位于所有应用之上的系统窗口：
     * 不能判为"用户离开了锁机"，也不应对其撤掉锁机界面；它只是短暂覆盖。
     */
    public static boolean isTransientSystemUi(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        return pkg.equals("com.android.systemui") || pkg.startsWith("com.android.systemui:");
    }

    /**
     * 瞬态系统浮层/系统窗口（通知栏、录屏浮窗、侧边栏、悬浮球、安全键盘等）：
     * 它们出现在用户当前页面之上，不代表用户切换离开了白名单应用。
     */
    public static boolean isTransientSystemOverlay(String pkg) {
        if (isTransientSystemUi(pkg)) return true;
        if (pkg == null || pkg.isEmpty()) return false;
        String base = stripProcessSuffix(pkg);
        if (TRANSIENT_SYSTEM_PACKAGES.contains(base)) return true;
        String lower = base.toLowerCase(Locale.US);
        boolean systemPrefix = lower.startsWith("com.android.")
                || lower.startsWith("com.coloros.")
                || lower.startsWith("com.oplus.")
                || lower.startsWith("com.miui.")
                || lower.startsWith("com.xiaomi.")
                || lower.startsWith("com.vivo.")
                || lower.startsWith("com.huawei.")
                || lower.startsWith("com.hihonor.")
                || lower.startsWith("com.samsung.");
        if (systemPrefix) {
            for (String suf : TRANSIENT_SYSTEM_SUFFIXES) {
                if (lower.endsWith(suf) || lower.contains(suf + ".")) return true;
            }
        }
        return false;
    }

    /**
     * 常见国内及国际输入法包名兜底识别（含渠道定制包如 com.baidu.input_oppo / com.sohu.inputmethod.sogou.xiaomi）。
     */
    public static boolean isKnownImePackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        String base = stripProcessSuffix(pkg).toLowerCase(Locale.US);
        for (String prefix : KNOWN_IME_PREFIXES) {
            if (base.equals(prefix)
                    || base.startsWith(prefix + ".")
                    || base.startsWith(prefix + "_")
                    || base.startsWith(prefix + "-")) {
                return true;
            }
        }
        return false;
    }

    /** 无障碍事件里可能干扰前台判定的瞬态系统窗口类名（如 Toast、输入法窗口）。 */
    public static boolean isIgnoredA11yClass(String cls) {
        if (cls == null || cls.isEmpty()) return false;
        return cls.endsWith("Toast")
                || cls.contains("Toast$TN")
                || cls.contains("InputMethod")
                || cls.contains("inputmethod")
                || cls.endsWith("SoftInputWindow");
    }

    /** 验证测试（沙盒模式）：仅拦截用户指定的单一目标应用，不拦截桌面/自身/其他应用。 */
    public static boolean shouldBlockSandbox(String pkg, String sandboxPkg) {
        if (pkg == null || pkg.isEmpty() || sandboxPkg == null || sandboxPkg.isEmpty()) {
            return false;
        }
        return pkg.equals(sandboxPkg);
    }

    /**
     * @param self          前台是本应用（锁屏/解锁/恢复页）
     * @param knownPkg      是否成功识别前台包名
     * @param entryAllowed  当前包是否是受控系统入口放行的目标
     * @param alwaysAllowed 受审查的必要系统组件
     * @param whitelisted   用户白名单
     */
    public static Decision decide(boolean self, boolean knownPkg, boolean entryAllowed,
                                  boolean alwaysAllowed, boolean whitelisted) {
        if (self) return new Decision(false, Reason.SELF);
        if (!knownPkg) return new Decision(true, Reason.UNKNOWN_FG);
        if (entryAllowed) return new Decision(false, Reason.ENTRY_ALLOWED);
        if (alwaysAllowed) return new Decision(false, Reason.ALWAYS_ALLOWED);
        if (whitelisted) return new Decision(false, Reason.WHITELIST);
        return new Decision(true, Reason.BLOCKED);
    }

    /**
     * 判断未授权第三方应用（如控制中心音乐卡片点开的播放器）是否需要毫秒级无动画退回。
     * 严格排除：自身、输入法、系统瞬态浮层、始终放行组件（含系统设置/电话）、白名单、受控入口、分身选择器与桌面。
     */
    public static boolean shouldBounceUnauthorizedLaunch(
            boolean formalLocked,
            boolean overlayShown,
            boolean emergencyVisible,
            boolean inWhitelistGrace,
            boolean isSelf,
            boolean isIme,
            boolean isTransient,
            boolean isAlwaysAllowed,
            boolean isWhitelisted,
            boolean isEntryAllowed,
            boolean isChooser,
            boolean isLauncher) {
        if (!formalLocked || !overlayShown) return false;
        if (emergencyVisible || inWhitelistGrace) return false;
        if (isSelf || isIme || isTransient || isAlwaysAllowed
                || isWhitelisted || isEntryAllowed || isChooser || isLauncher) {
            return false;
        }
        return true;
    }
}
