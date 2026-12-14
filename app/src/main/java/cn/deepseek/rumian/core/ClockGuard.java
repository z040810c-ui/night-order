package cn.deepseek.rumian.core;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.util.Log;

import java.util.TimeZone;

import cn.deepseek.rumian.data.AuditDao;
import cn.deepseek.rumian.data.ClockEventDao;
import cn.deepseek.rumian.logic.MonthKey;

/** 时间/时区变化监听（v4 §9.3）：记录事件、重算手动锁定剩余，不因此解锁。 */
public final class ClockGuard {

    private static boolean registered = false;
    private static ClockEventReceiver receiver;

    private ClockGuard() {}

    public static synchronized void register(Context c) {
        if (registered) return;
        try {
            receiver = new ClockEventReceiver();
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_TIME_CHANGED);
            f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
            f.addAction(Intent.ACTION_DATE_CHANGED);
            if (Build.VERSION.SDK_INT >= 33) {
                c.getApplicationContext().registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                c.getApplicationContext().registerReceiver(receiver, f);
            }
            registered = true;
        } catch (Throwable t) {
            Log.e("rumian", "ClockGuard register failed", t);
        }
    }

    private static final class ClockEventReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent intent) {
            String action = intent == null ? "" : intent.getAction();
            String anomaly = "TIMEZONE_CHANGED".equals(action) ? "TZ_CHANGE"
                    : "DATE_CHANGED".equals(action) ? "DATE_CHANGED" : "TIME_CHANGED";
            long wall = System.currentTimeMillis();
            long elapsed = android.os.SystemClock.elapsedRealtime();
            String tz = TimeZone.getDefault().getID();
            try {
                new ClockEventDao(c).append(anomaly, wall, elapsed, tz,
                        MonthKey.of(wall, tz), MonthKey.of(wall, tz));
                new AuditDao(c).append("CLOCK_EVENT", null,
                        anomaly + " wall=" + wall + " elapsed=" + elapsed + " tz=" + tz);
            } catch (Throwable ignored) {}
            // 同启动实例内：elapsed 权威，只记录、不改变剩余
            ManualLock.onClockChanged(c.getApplicationContext());
        }
    }
}
