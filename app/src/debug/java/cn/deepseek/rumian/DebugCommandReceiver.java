package cn.deepseek.rumian;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** 仅 debug：ADB 广播命令入口（崩溃后不会被系统重新投递，适合崩溃注入测试）。 */
public class DebugCommandReceiver extends BroadcastReceiver {

    public static final String ACTION = "cn.deepseek.rumian.DEBUG";

    @Override public void onReceive(Context c, Intent intent) {
        final PendingResult pr = goAsync();
        new Thread(() -> {
            String out;
            try {
                out = DebugCommands.run(c, intent);
            } catch (Throwable t) {
                out = "receiver EXCEPTION " + t;
            }
            Log.i("NightOrderDebug", out);
            try {
                java.io.File f = new java.io.File(c.getFilesDir(), "debug-actions.log");
                try (java.io.FileWriter w = new java.io.FileWriter(f, true)) {
                    w.write(System.currentTimeMillis() + " " + out + "\n");
                }
            } catch (Throwable ignored) {}
            pr.finish();
        }, "debug-cmd").start();
    }
}
