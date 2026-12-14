package cn.deepseek.rumian;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import cn.deepseek.rumian.core.CrashInjector;
import cn.deepseek.rumian.core.LockManager;
import cn.deepseek.rumian.core.LockStateStore;
import cn.deepseek.rumian.core.QuotaManager;
import cn.deepseek.rumian.core.Reconciler;
import cn.deepseek.rumian.data.AuditDao;
import cn.deepseek.rumian.data.LockSessionDao;
import cn.deepseek.rumian.data.UnlockRequestDao;
import cn.deepseek.rumian.logic.EvidenceSnapshot;

/**
 * 仅 debug 构建：ADB 辅助测试壳（阶段 1 步骤 2 用）。
 * extras: cmd=lock|unlock|state|reconcile|quota|setcrash|clearcrash
 *         minutes=<n> crash=<point>
 * 不进入 release APK。
 */
public class LockDebugActivity extends Activity {

    private static final String TAG = "NightOrderDebug";
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        handle(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // 若上一条命令尚未 finish，延迟处理避免覆盖
        ui.postDelayed(() -> handle(intent), 120);
    }

    private void handle(Intent intent) {
        String cmd = intent == null ? "" : intent.getStringExtra("cmd");
        if (cmd == null) cmd = "state";
        String crash = intent == null ? null : intent.getStringExtra("crash");
        int minutes = intent == null ? 30 : intent.getIntExtra("minutes", 30);
        String out;
        try {
            out = run(cmd, crash, minutes);
        } catch (Throwable t) {
            out = "cmd=" + cmd + " EXCEPTION " + t;
        }
        Log.i(TAG, out);
        appendFile(out);
        ui.postDelayed(this::finish, 250);
    }

    private String run(String cmd, String crash, int minutes) {
        Context c = getApplicationContext();
        switch (cmd) {
            case "setcrash": {
                SharedPreferences sp = c.getSharedPreferences("rumian_prefs", Context.MODE_PRIVATE);
                sp.edit().putString(CrashInjector.K, crash == null ? "" : crash).commit();
                return "setcrash=" + crash;
            }
            case "clearcrash": {
                SharedPreferences sp = c.getSharedPreferences("rumian_prefs", Context.MODE_PRIVATE);
                sp.edit().putString(CrashInjector.K, "").commit();
                return "clearcrash";
            }
            case "lock": {
                long sid = LockManager.startManualLock(c, minutes * 60_000L, LockManager.Source.DEBUG);
                return "lock session=" + sid + " runtimeLocked=" + LockStateStore.isRuntimeLocked(c)
                        + " session=" + new LockSessionDao(c).findActiveId()
                        + " manualUntil=" + LockStateStore.manualUntil(c);
            }
            case "unlock": {
                if (crash != null && !crash.isEmpty()) {
                    SharedPreferences sp = c.getSharedPreferences("rumian_prefs", Context.MODE_PRIVATE);
                    sp.edit().putString(CrashInjector.K, crash).commit();
                }
                LockManager.Result r = LockManager.forceUnlockNow(c, LockManager.Source.DEBUG);
                return "unlock " + r + " runtimeLocked=" + LockStateStore.isRuntimeLocked(c);
            }
            case "reconcile": {
                Reconciler.run(c, false);
                return "reconcile done";
            }
            case "quota":
                return "quota " + QuotaManager.quota(c);
            case "state": {
                EvidenceSnapshot ev = LockManager.collect(c);
                UnlockRequestDao dao = new UnlockRequestDao(c);
                StringBuilder sb = new StringBuilder();
                sb.append("running=").append(LockStateStore.isRuntimeLocked(c))
                        .append(" manualUntil=").append(LockStateStore.manualUntil(c))
                        .append(" bypass=").append(c.getSharedPreferences("rumian_prefs", Context.MODE_PRIVATE)
                                .getLong("bypass_until", 0L))
                        .append(" session=").append(new LockSessionDao(c).findActiveId())
                        .append(" quota=").append(QuotaManager.quota(c))
                        .append(" evidence=").append(ev.compact())
                        .append(" auditCount=").append(new AuditDao(c).count());
                for (UnlockRequestDao.Row row : dao.listNonTerminal()) {
                    sb.append(" | nonTerminal=").append(row.requestId).append("/").append(row.state)
                            .append("/").append(row.phase).append("/retry=").append(row.retryCount);
                }
                return sb.toString();
            }
            default:
                return "unknown cmd=" + cmd;
        }
    }

    private void appendFile(String line) {
        try {
            java.io.File f = new java.io.File(getFilesDir(), "debug-actions.log");
            long ts = System.currentTimeMillis();
            try (java.io.FileWriter w = new java.io.FileWriter(f, true)) {
                w.write(ts + " " + line + "\n");
            }
        } catch (Throwable ignored) {}
    }
}
