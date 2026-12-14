package cn.deepseek.rumian;

import android.content.Context;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 模式B：root 下调 pm suspend / pm unsuspend。只碰用户安装的第三方应用。 */
public final class Strict {

    private Strict() {}

    public static Set<String> targets(Context c) {
        Set<String> white = Prefs.whitelist(c);
        Set<String> out = new HashSet<>();
        List<Packages.App> apps = Packages.listUserApps(c);
        String self = c.getPackageName();
        for (Packages.App a : apps) {
            if (a.pkg.equals(self)) continue;
            if (Packages.alwaysAllowed(a.pkg)) continue;
            if (Packages.isLauncher(c, a.pkg)) continue;
            if (Packages.isIme(c, a.pkg)) continue;
            if (white.contains(a.pkg)) continue;
            out.add(a.pkg);
        }
        return out;
    }

    /** 返回实际挂起的包数；失败返回 -1。 */
    public static int enable(Context c) {
        if (!RootShell.available()) return -1;
        Set<String> done = new HashSet<>();
        Set<String> targets = targets(c);
        Set<String> acc = new HashSet<>();
        for (String p : targets) {
            if (suspendPkg(p)) {
                acc.add(p);
                Prefs.setSuspended(c, acc);   // 逐个落盘，进程被杀也能恢复
            }
        }
        Prefs.setSuspended(c, acc);
        done.addAll(acc);
        return done.size();
    }

    public static void disable(Context c) {
        Set<String> acc = Prefs.suspended(c);
        for (String p : acc) {
            unsuspendPkg(p);
        }
        Prefs.setSuspended(c, new HashSet<>());
    }

    public static boolean restoreIfAny(Context c) {
        if (Prefs.suspended(c).isEmpty()) return false;
        disable(c);
        return true;
    }

    private static boolean suspendPkg(String pkg) {
        RootShell.Result r = RootShell.run("pm suspend --user 0 " + pkg, 12000);
        if (!r.ok() || r.out.contains("Error") || r.out.contains("Exception")) {
            r = RootShell.run("cmd package suspend --user 0 " + pkg, 12000);
        }
        return r.ok() && !r.out.contains("Error") && !r.out.contains("Exception");
    }

    private static boolean unsuspendPkg(String pkg) {
        RootShell.Result r = RootShell.run("pm unsuspend --user 0 " + pkg, 12000);
        if (!r.ok() || r.out.contains("Error")) {
            r = RootShell.run("cmd package unsuspend --user 0 " + pkg, 12000);
        }
        return r.ok();
    }

    /** 一键全部恢复（供 ADB 应急脚本参考的等价命令）。 */
    public static String adbRestoreCommand(Context c) {
        StringBuilder sb = new StringBuilder();
        for (String p : Prefs.suspended(c)) sb.append("pm unsuspend --user 0 ").append(p).append("; ");
        if (sb.length() == 0) sb.append("pm list packages -s");
        return sb.toString();
    }
}
