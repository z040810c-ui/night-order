package cn.deepseek.rumian;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** root shell 封装：多条候选命令尝试，成功才缓存，失败可重试。 */
public final class RootShell {

    public static final class Result {
        public final int code;
        public final String out;
        Result(int code, String out) { this.code = code; this.out = out; }
        public boolean ok() { return code == 0; }
        @Override public String toString() { return "code=" + code + " out=" + out; }
    }

    private static volatile Boolean cached = null;
    private static volatile String lastError = "";

    private RootShell() {}

    public static synchronized boolean available() {
        if (cached != null && cached) return true;
        Result r = run("id", 15000);
        boolean ok = r.out != null && (r.out.contains("uid=0") || r.out.trim().startsWith("uid=0"));
        if (ok) cached = true;
        else lastError = r.out;
        return ok;
    }

    public static String lastError() { return lastError; }

    /** 强制重新检测（用户刚在 KernelSU 里授权后点一下）。 */
    public static synchronized boolean recheck() {
        cached = null;
        return available();
    }

    public static Result run(String cmd) { return run(cmd, 25000); }

    public static Result run(String cmd, int timeoutMs) {
        String[] candidates = {
                null,        // su -c
                "/system/bin/su",
                "/sbin/su",
                "/system/xbin/su"
        };
        Result last = null;
        for (String bin : candidates) {
            Result r = exec(bin, cmd, timeoutMs);
            last = r;
            if (r.ok() && !looksFail(r.out)) return r;
        }
        return last == null ? new Result(-1, "no su") : last;
    }

    private static boolean looksFail(String out) {
        if (out == null) return true;
        return out.contains("Permission denied")
                || out.contains("not found")
                || out.contains("No such file")
                || out.contains("Error:")
                || out.contains("Exception");
    }

    private static Result exec(String suBin, String cmd, int timeoutMs) {
        Process p = null;
        try {
            ProcessBuilder pb = suBin == null
                    ? new ProcessBuilder("su", "-c", cmd)
                    : new ProcessBuilder(suBin, "-c", cmd);
            pb.redirectErrorStream(true);
            p = pb.start();
            final Process fp = p;
            StringBuilder sb = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(fp.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line).append('\n');
                } catch (Exception ignored) {}
            });
            reader.setDaemon(true);
            reader.start();
            try (OutputStreamWriter w = new OutputStreamWriter(p.getOutputStream(), StandardCharsets.UTF_8)) {
                w.write("");
            } catch (Exception ignored) {}
            boolean done = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!done) {
                p.destroy();
                reader.join(500);
                return new Result(-2, sb + "\n[timeout]");
            }
            reader.join(800);
            int exit = p.exitValue();
            return new Result(exit, sb.toString().trim());
        } catch (Exception e) {
            if (p != null) p.destroy();
            return new Result(-1, "exec failed: " + e);
        }
    }

    /**
     * 用 root 把自己重新打开为无障碍服务（更新/强停/被杀成故障态后重绑）。
     */
    public static boolean enableAccessibility(android.content.Context c) {
        if (!available() || c == null) return false;
        String pkg = c.getPackageName();
        String cls = A11yService.class.getName();
        Result cur = run("settings get secure enabled_accessibility_services", 8000);
        String list = cur.out == null ? "" : cur.out.trim();
        if ("null".equalsIgnoreCase(list)) list = "";

        boolean already = cn.deepseek.rumian.core.A11yKeeper.containsService(list, pkg, cls);
        if (already && !A11yService.isConnected()) {
            // 若系统列仍在但服务已断连（Crashed services），先摘除再写回以强制重新绑定
            String stripped = cn.deepseek.rumian.core.A11yKeeper.withoutService(list, pkg, cls);
            run("settings put secure enabled_accessibility_services "
                    + (stripped.isEmpty() ? "\"\"" : stripped), 8000);
            try { Thread.sleep(150L); } catch (InterruptedException ignored) {}
        }

        String next = cn.deepseek.rumian.core.A11yKeeper.withService(list, pkg, cls);
        run("settings put secure enabled_accessibility_services " + next, 8000);
        run("settings put secure accessibility_enabled 1", 8000);
        return true;
    }

    /** Root 一键自动配齐核心权限（悬浮窗、无障碍、使用情况、精确闹钟、电池白名单与免Root自愈权限）。 */
    public static boolean grantCorePermissions(android.content.Context c) {
        if (!available() || c == null) return false;
        String pkg = c.getPackageName();
        run("appops set " + pkg + " SYSTEM_ALERT_WINDOW allow", 5000);
        run("appops set " + pkg + " GET_USAGE_STATS allow", 5000);
        run("appops set " + pkg + " SCHEDULE_EXACT_ALARM allow", 5000);
        run("pm grant " + pkg + " android.permission.WRITE_SECURE_SETTINGS", 5000);
        run("dumpsys deviceidle whitelist +" + pkg, 5000);
        return enableAccessibility(c);
    }

    public static boolean grantRemembered() { return cached != null && cached; }
}
