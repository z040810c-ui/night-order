package cn.deepseek.rumian;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 应用列表、白名单标签、启动、以及"永远不动"的保护名单。 */
public final class Packages {

    public static final class App {
        public final String pkg;
        public final String label;
        public final Drawable icon;
        public final boolean system;

        App(String p, String l, Drawable i) { this(p, l, i, false); }

        App(String p, String l, Drawable i, boolean sys) {
            pkg = p; label = l; icon = i; system = sys;
        }
    }

    /** 这些包永远不锁、不 suspend：保证永远有入口（含 ColorOS 系统设置分包）。 */
    private static final Set<String> ALWAYS_ALLOWED = new HashSet<>(Arrays.asList(
            "com.android.settings",
            "com.android.settings.intelligence",
            "com.android.phone",
            "com.android.dialer",
            "com.android.incallui",
            "com.android.systemui",
            "com.android.inputmethod.latin",
            "com.android.deskclock",
            "com.google.android.dialer",
            "com.android.permissioncontroller",
            // ColorOS / Oplus 常见系统及设置二级模块包
            "com.coloros.settings",
            "com.oplus.settings",
            "com.oplus.wirelesssettings",
            "com.oplus.battery",
            "com.oplus.notificationmanager",
            "com.oplus.uxdesign",
            "com.oplus.wallpapers",
            "com.oplus.appdetail",
            "com.oplus.securitypermission",
            "com.coloros.securitypermission",
            "com.oplus.phonemanagerlite",
            "com.coloros.gamesettings",
            "com.coloros.alarmclock",
            "com.coloros.phonemanager",
            "com.coloros.sau",
            "com.coloros.safecenter",
            "com.oplus.safecenter",
            "com.coloros.securityguard",
            // root 管理器
            "me.weishu.kernelsu",
            "com.topjohnwu.magisk",
            "me.bmax.apatch"
    ));

    private static final Set<String> SETTINGS_FAMILY = new HashSet<>(Arrays.asList(
            "com.android.settings",
            "com.android.settings.intelligence",
            "com.coloros.settings",
            "com.oplus.settings",
            "com.oplus.wirelesssettings",
            "com.oplus.battery",
            "com.oplus.notificationmanager",
            "com.oplus.uxdesign",
            "com.oplus.wallpapers",
            "com.oplus.safecenter",
            "com.coloros.safecenter",
            "com.oplus.securitypermission",
            "com.coloros.securitypermission",
            "com.oplus.appdetail",
            "com.oplus.phonemanager",
            "com.oplus.phonemanagerlite",
            "com.coloros.phonemanager",
            "com.coloros.gamesettings"
    ));

    /** 是否属于系统设置及其 ColorOS 分包家族。 */
    public static boolean isSettingsFamily(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        int colon = pkg.indexOf(':');
        String base = colon > 0 ? pkg.substring(0, colon) : pkg;
        return SETTINGS_FAMILY.contains(base);
    }

    private Packages() {}

    public static boolean alwaysAllowed(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        if (ALWAYS_ALLOWED.contains(pkg)) return true;
        // 系统 UI 相关不处理
        return pkg.startsWith("com.android.systemui");
    }

    /** 统一"永远允许"判定：受审查系统组件 + 输入法；null/未知一律 false。 */
    public static boolean isAlwaysAllowed(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        if (alwaysAllowed(pkg)) return true;
        return isIme(c, pkg);
    }

    private static volatile Set<String> launcherCache = null;
    private static volatile long launcherCacheTs = 0;

    private static volatile Set<String> imeCache = null;
    private static volatile long imeTs = 0;

    /** 输入法包名：绝对不能 suspend，否则没法输解锁码。 */
    public static boolean isIme(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        int colon = pkg.indexOf(':');
        String base = colon > 0 ? pkg.substring(0, colon) : pkg;
        if (cn.deepseek.rumian.logic.BlockPolicy.isKnownImePackage(base)) return true;
        long now = System.currentTimeMillis();
        Set<String> set = imeCache;
        if (set == null || now - imeTs > 60_000L) {
            Set<String> tmp = new HashSet<>();
            try {
                Intent i = new Intent("android.view.InputMethod");
                List<ResolveInfo> ris = c.getPackageManager().queryIntentServices(i, 0);
                for (ResolveInfo ri : ris) {
                    if (ri.serviceInfo != null) tmp.add(ri.serviceInfo.packageName);
                }
            } catch (Exception ignored) {}
            try {
                android.view.inputmethod.InputMethodManager imm =
                        (android.view.inputmethod.InputMethodManager)
                                c.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    try {
                        for (android.view.inputmethod.InputMethodInfo info : imm.getEnabledInputMethodList()) {
                            if (info != null) tmp.add(info.getPackageName());
                        }
                    } catch (Exception ignored) {}
                    try {
                        for (android.view.inputmethod.InputMethodInfo info : imm.getInputMethodList()) {
                            if (info != null) tmp.add(info.getPackageName());
                        }
                    } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {}
            try {
                String defIme = android.provider.Settings.Secure.getString(
                        c.getContentResolver(), android.provider.Settings.Secure.DEFAULT_INPUT_METHOD);
                if (defIme != null) {
                    int slash = defIme.indexOf('/');
                    String defPkg = slash > 0 ? defIme.substring(0, slash) : defIme;
                    if (!defPkg.isEmpty()) tmp.add(defPkg);
                }
            } catch (Exception ignored) {}
            tmp.add("com.oplus.securitykeyboard");
            tmp.add("com.coloros.securitykeyboard");
            imeCache = tmp;
            imeTs = now;
            set = tmp;
        }
        return set.contains(base);
    }

    /** ColorOS/AOSP 应用分身、多用户、意图选择器：允许其短暂显示，不能被锁面覆盖。 */
    public static boolean isChooser(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        // 实测 ColorOS 应用分身选择器包名；AOSP resolver 兜底。
        if (pkg.equals("com.oplus.multiapp") || pkg.startsWith("com.oplus.multiapp:")
                || pkg.equals("com.coloros.multiapp") || pkg.startsWith("com.coloros.multiapp:")
                || pkg.equals("com.android.intentresolver")
                || pkg.startsWith("com.android.intentresolver:")) {
            return true;
        }
        return false;
    }

    public static boolean isLauncher(Context c, String pkg) {
        if (pkg == null) return false;
        long now = System.currentTimeMillis();
        Set<String> set = launcherCache;
        if (set == null || now - launcherCacheTs > 60_000L) {
            Set<String> tmp = new HashSet<>();
            try {
                Intent i = new Intent(Intent.ACTION_MAIN);
                i.addCategory(Intent.CATEGORY_HOME);
                List<ResolveInfo> ris = c.getPackageManager().queryIntentActivities(i, 0);
                for (ResolveInfo ri : ris) {
                    if (ri.activityInfo != null) tmp.add(ri.activityInfo.packageName);
                }
            } catch (Exception ignored) {}
            launcherCache = tmp;
            launcherCacheTs = now;
            set = tmp;
        }
        return set.contains(pkg);
    }

    public static List<App> listLaunchable(Context c) {
        List<App> out = new ArrayList<>();
        try {
            PackageManager pm = c.getPackageManager();
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> ris = pm.queryIntentActivities(i, 0);
            Set<String> seen = new HashSet<>();
            String self = c.getPackageName();
            for (ResolveInfo ri : ris) {
                if (ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(self) || !seen.add(pkg)) continue;
                ApplicationInfo ai;
                try { ai = pm.getApplicationInfo(pkg, 0); } catch (Exception e) { continue; }
                out.add(new App(pkg, pm.getApplicationLabel(ai).toString(), pm.getApplicationIcon(ai)));
            }
            Collections.sort(out, (a, b) -> a.label.compareToIgnoreCase(b.label));
        } catch (Exception ignored) {}
        return out;
    }

    /** 白名单候选应用：列出所有桌面可启动应用，排除本应用、桌面 Launcher、输入法与核心保护系统组件。 */
    public static List<App> listWhitelistCandidates(Context c) {
        List<App> out = new ArrayList<>();
        try {
            PackageManager pm = c.getPackageManager();
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> ris = pm.queryIntentActivities(i, 0);
            Set<String> seen = new HashSet<>();
            String self = c.getPackageName();
            for (ResolveInfo ri : ris) {
                if (ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(self) || !seen.add(pkg)) continue;
                if (isLauncher(c, pkg) || isIme(c, pkg) || alwaysAllowed(pkg)) continue;
                ApplicationInfo ai;
                try { ai = pm.getApplicationInfo(pkg, 0); } catch (Exception e) { continue; }
                out.add(new App(pkg, pm.getApplicationLabel(ai).toString(), pm.getApplicationIcon(ai)));
            }
            Collections.sort(out, (a, b) -> a.label.compareToIgnoreCase(b.label));
        } catch (Exception ignored) {}
        return out;
    }

    public static List<App> listUserApps(Context c) {
        List<App> out = new ArrayList<>();
        PackageManager pm = c.getPackageManager();
        String self = c.getPackageName();
        for (ApplicationInfo ai : pm.getInstalledApplications(PackageManager.GET_META_DATA)) {
            if (ai.packageName.equals(self)) continue;
            if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
            if (pm.getLaunchIntentForPackage(ai.packageName) == null) continue;
            out.add(new App(ai.packageName,
                    pm.getApplicationLabel(ai).toString(),
                    pm.getApplicationIcon(ai)));
        }
        Collections.sort(out, (a, b) -> a.label.compareToIgnoreCase(b.label));
        return out;
    }

    /** 所有已安装应用（含系统应用），供白名单选择器分组展示。 */
    public static List<App> listAllApps(Context c) {
        List<App> out = new ArrayList<>();
        PackageManager pm = c.getPackageManager();
        String self = c.getPackageName();
        for (ApplicationInfo ai : pm.getInstalledApplications(PackageManager.GET_META_DATA)) {
            if (ai.packageName.equals(self)) continue;
            try {
                boolean sys = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                        || (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
                out.add(new App(ai.packageName,
                        pm.getApplicationLabel(ai).toString(),
                        pm.getApplicationIcon(ai), sys));
            } catch (Exception ignored) {}
        }
        Collections.sort(out, (a, b) -> a.label.compareToIgnoreCase(b.label));
        return out;
    }

    public static boolean isSystem(Context c, String pkg) {
        try {
            ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, 0);
            return (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                    || (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
        } catch (Exception e) {
            return false;
        }
    }

    public static String labelOf(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    public static Drawable iconOf(Context c, String pkg) {
        try {
            return c.getPackageManager().getApplicationIcon(pkg);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 启动应用：只走系统 Intent（当前用户空间正确解析，避免双开/分身错实例）。
     * 移除 root am start 双通道：
     *   - 双通道（am start + startActivity）会启动两个实例 / RESET_TASK 重置任务（问题 C）；
     *   - am start --user 0 硬编码用户空间，与白名单的包名模型（无 userId 维度）叠加后
     *     导致双开场景启动到错误实例（问题 D）。
     * 失败时不做静默降级：交由调用方提示。
     */
    public static boolean launch(Context c, String pkg) {
        try {
            Intent i = c.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            c.startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
