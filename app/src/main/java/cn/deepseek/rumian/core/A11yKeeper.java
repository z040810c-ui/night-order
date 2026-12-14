package cn.deepseek.rumian.core;

import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import cn.deepseek.rumian.A11yService;
import cn.deepseek.rumian.RootShell;

/**
 * 无障碍服务（A11yService）状态诊断与自动自愈核心。
 *
 * 解决 ColorOS/Android 上两类典型掉线：
 * 1) Athena/系统清理把服务杀成 Crashed services（设置列表仍在但未绑定）——若仅写入原串不会重绑，
 *    必须先摘除再写回以触发系统重新绑定；
 * 2) 无 Root 机型一次性授予 WRITE_SECURE_SETTINGS（或 Root 自动授权）后，可在锁机/唤醒/回前台时
 *    秒级无感恢复，无需用户反复进系统设置重开。
 */
public final class A11yKeeper {

    public enum State {
        CONNECTED,
        CRASHED_OR_UNBOUND,
        DISABLED
    }

    private static final String TAG = "NightOrder";
    private static final long MIN_HEAL_INTERVAL_MS = 15_000L;
    private static final Object HEAL_LOCK = new Object();
    private static final ExecutorService HEAL_EXEC = Executors.newSingleThreadExecutor();

    private static volatile long lastHealAttemptElapsed = -MIN_HEAL_INTERVAL_MS;

    private A11yKeeper() {}

    /** 纯 JVM 可测：判断 enabled_accessibility_services 列表串中是否已包含目标服务（兼容全名与短名）。 */
    public static boolean containsService(String current, String pkg, String clsFull) {
        if (current == null || pkg == null || pkg.isEmpty() || clsFull == null || clsFull.isEmpty()) {
            return false;
        }
        String fullComp = fullComponent(pkg, clsFull);
        String shortComp = shortComponent(pkg, clsFull);
        for (String token : current.split(":")) {
            String t = token == null ? "" : token.trim();
            if (t.isEmpty()) continue;
            if (t.equals(fullComp) || (shortComp != null && t.equals(shortComp))) {
                return true;
            }
        }
        return false;
    }

    /** 纯 JVM 可测：从列表中安全移除本应用无障碍服务，保留用户其他服务（如 GKD 等）。 */
    public static String withoutService(String current, String pkg, String clsFull) {
        if (current == null || current.trim().isEmpty()) return "";
        String fullComp = fullComponent(pkg, clsFull);
        String shortComp = shortComponent(pkg, clsFull);
        List<String> kept = new ArrayList<>();
        for (String token : current.split(":")) {
            String t = token == null ? "" : token.trim();
            if (t.isEmpty() || "null".equalsIgnoreCase(t)) continue;
            if (t.equals(fullComp) || (shortComp != null && t.equals(shortComp))) continue;
            kept.add(t);
        }
        return String.join(":", kept);
    }

    /** 纯 JVM 可测：向列表末尾写入标准全名组件，已存在时不重复追加。 */
    public static String withService(String current, String pkg, String clsFull) {
        String fullComp = fullComponent(pkg, clsFull);
        if (containsService(current, pkg, clsFull)) {
            List<String> clean = new ArrayList<>();
            for (String token : current.split(":")) {
                String t = token == null ? "" : token.trim();
                if (!t.isEmpty() && !"null".equalsIgnoreCase(t)) clean.add(t);
            }
            return clean.isEmpty() ? fullComp : String.join(":", clean);
        }
        String base = withoutService(current, pkg, clsFull);
        return base.isEmpty() ? fullComp : base + ":" + fullComp;
    }

    private static String fullComponent(String pkg, String clsFull) {
        return pkg + "/" + clsFull;
    }

    private static String shortComponent(String pkg, String clsFull) {
        if (pkg != null && clsFull != null && clsFull.startsWith(pkg + ".")) {
            return pkg + "/" + clsFull.substring(pkg.length());
        }
        return null;
    }

    public static boolean hasWriteSecureSettings(Context c) {
        if (c == null) return false;
        try {
            return c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static State getState(Context c) {
        if (A11yService.isConnected()) return State.CONNECTED;
        if (c == null) return State.DISABLED;
        try {
            String list = Settings.Secure.getString(
                    c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (containsService(list, c.getPackageName(), A11yService.class.getName())) {
                return State.CRASHED_OR_UNBOUND;
            }
        } catch (Throwable ignored) {}
        return State.DISABLED;
    }

    public static String selfHealCapabilityLabel(Context c) {
        if (hasWriteSecureSettings(c)) return "WRITE_SECURE_SETTINGS 免Root秒恢复";
        if (RootShell.grantRemembered()) return "Root 自动恢复";
        return "需配合自启动/系统设置或ADB一次性授权";
    }

    public static void ensureAliveAsync(Context c, String reason) {
        ensureAliveAsync(c, reason, false);
    }

    public static void ensureAliveAsync(Context c, String reason, boolean force) {
        if (c == null || A11yService.isConnected()) return;
        long now = SystemClock.elapsedRealtime();
        if (!force && now - lastHealAttemptElapsed < MIN_HEAL_INTERVAL_MS) return;
        lastHealAttemptElapsed = now;
        final Context app = c.getApplicationContext();
        final String why = reason == null ? "UNKNOWN" : reason;
        HEAL_EXEC.execute(() -> healNowSync(app, why));
    }

    public static boolean healNowSync(Context c, String reason) {
        if (c == null) return false;
        if (A11yService.isConnected()) return true;
        final Context app = c.getApplicationContext();
        final String pkg = app.getPackageName();
        final String cls = A11yService.class.getName();

        synchronized (HEAL_LOCK) {
            if (A11yService.isConnected()) return true;

            if (hasWriteSecureSettings(app)) {
                try {
                    ContentResolver cr = app.getContentResolver();
                    String cur = Settings.Secure.getString(
                            cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                    if ("null".equalsIgnoreCase(cur)) cur = "";
                    boolean wasListed = containsService(cur, pkg, cls);
                    if (wasListed) {
                        Settings.Secure.putString(
                                cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                                withoutService(cur, pkg, cls));
                        try { Thread.sleep(150L); } catch (InterruptedException ignored) {}
                    }
                    Settings.Secure.putString(
                            cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                            withService(cur, pkg, cls));
                    Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
                    Log.w(TAG, "EVENT=A11Y_SELF_HEAL via=WRITE_SECURE_SETTINGS reason="
                            + reason + " toggled=" + wasListed);
                    return true;
                } catch (Throwable t) {
                    Log.e(TAG, "EVENT=A11Y_SELF_HEAL_ERR via=WRITE_SECURE_SETTINGS", t);
                }
            }

            if (RootShell.available()) {
                RootShell.run("pm grant " + pkg + " android.permission.WRITE_SECURE_SETTINGS", 5000);
                boolean ok = RootShell.enableAccessibility(app);
                Log.w(TAG, "EVENT=A11Y_SELF_HEAL via=ROOT reason=" + reason + " ok=" + ok);
                return ok;
            }
            return false;
        }
    }
}
