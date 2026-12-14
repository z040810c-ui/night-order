package cn.deepseek.rumian;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import cn.deepseek.rumian.core.RecoveryLog;
import cn.deepseek.rumian.core.RecoveryManager;

/**
 * 仅 debug 构建存在的测试壳。
 * 1) 普通启动：拉起 RecoveryActivity（验证 UI 流程；延迟 finish 避免过渡动画卡住）；
 * 2) 带 extra auto=true：直接调用 RecoveryManager（ADB 辅助验证恢复引擎）。
 * 不进入 release APK。
 */
public class RecoveryDebugActivity extends Activity {

    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        boolean auto = getIntent() != null && getIntent().getBooleanExtra("auto", false);
        if (auto) {
            new Thread(() -> {
                RecoveryManager.Result r = RecoveryManager.recover(this, "debug-adb");
                Log.i("rumian", "AUTO_RECOVERY success=" + r.success + " steps=" + r.summary());
                RecoveryLog.write(this, "DEBUG", "AUTO_RECOVERY success=" + r.success + " " + r.summary());
                runOnUiThread(this::finish);
            }, "auto-recovery").start();
            return;
        }
        startActivity(new Intent(this, RecoveryActivity.class));
        // 等 RecoveryActivity 的窗口过渡完成后再结束这个测试壳，避免过渡卡住导致输入无效
        ui.postDelayed(this::finish, 1200);
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
