package cn.deepseek.rumian.core;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import cn.deepseek.rumian.MainActivity;
import cn.deepseek.rumian.Prefs;
import cn.deepseek.rumian.R;

/** 睡前温柔预告通知（提前 15 / 5 分钟提醒收尾，减少整点一刀切的逆反感）。 */
public final class BedtimeNotifier {

    public static final String CHANNEL_REMIND = "rumian_remind";
    private static final int NOTIFY_ID = 720;

    private BedtimeNotifier() {}

    public static void ensureChannel(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL_REMIND) == null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_REMIND, "入眠预告", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("在自动锁机开始前温柔提醒准备收尾");
            nm.createNotificationChannel(ch);
        }
    }

    public static void showReminder(Context c, int minsLeft, int bedMin, int wakeMin) {
        try {
            ensureChannel(c);
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            if (nm == null) return;
            PendingIntent pi = PendingIntent.getActivity(
                    c, 721, new Intent(c, MainActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            String title = minsLeft <= 5
                    ? "还有 " + minsLeft + " 分钟进入入眠守护"
                    : "再过 " + minsLeft + " 分钟将自动锁机";
            String body = "今晚时段 " + Prefs.fmt(bedMin) + " – " + Prefs.fmt(wakeMin)
                    + "，可以开始准备收尾消息啦。";

            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, CHANNEL_REMIND)
                    : new Notification.Builder(c);
            b.setSmallIcon(R.drawable.ic_stat_night_order)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            nm.notify(NOTIFY_ID, b.build());
            android.util.Log.i("NightOrder", "EVENT=BEDTIME_REMIND_SHOWN minsLeft=" + minsLeft);
        } catch (Throwable ignored) {}
    }
}
