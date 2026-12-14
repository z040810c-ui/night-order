package cn.deepseek.rumian;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.widget.RemoteViews;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import cn.deepseek.rumian.core.LockManager;
import cn.deepseek.rumian.core.PlanEngine;
import cn.deepseek.rumian.core.QuotaManager;
import cn.deepseek.rumian.core.RecoveryManager;
import cn.deepseek.rumian.data.SleepPlanDao;
import cn.deepseek.rumian.data.SleepRecordDao;
import cn.deepseek.rumian.logic.SleepStats;

/** 桌面极简凝光小组件：一眼看今晚作息窗口、早睡连胜天数、解锁额度，支持一键锁 30 分钟。 */
public class NightOrderWidgetProvider extends AppWidgetProvider {

    public static final String ACTION_LOCK_30 = "cn.deepseek.rumian.WIDGET_LOCK_30";

    public static void requestUpdate(Context c) {
        if (c == null) return;
        try {
            Context app = c.getApplicationContext();
            AppWidgetManager mgr = AppWidgetManager.getInstance(app);
            ComponentName cn = new ComponentName(app, NightOrderWidgetProvider.class);
            int[] ids = mgr.getAppWidgetIds(cn);
            if (ids != null && ids.length > 0) {
                updateAll(app, mgr, ids);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (intent != null && ACTION_LOCK_30.equals(intent.getAction())) {
            if (RecoveryManager.isRecoveryInProgress(context)) {
                Toast.makeText(context, "恢复进行中", Toast.LENGTH_SHORT).show();
                return;
            }
            if (!Prefs.lockedNow(context) && Settings.canDrawOverlays(context)) {
                long sid = LockManager.startManualLock(context, 30 * 60_000L, LockManager.Source.LOCK_PAGE);
                if (sid >= 0) {
                    Toast.makeText(context, "已立即锁定 30 分钟", Toast.LENGTH_SHORT).show();
                }
            } else {
                Intent open = new Intent(context,
                        Prefs.lockedNow(context) ? EmergencyUnlockActivity.class : MainActivity.class);
                open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try { context.startActivity(open); } catch (Throwable ignored) {}
            }
            requestUpdate(context);
        }
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        updateAll(context, appWidgetManager, appWidgetIds);
    }

    private static void updateAll(Context c, AppWidgetManager mgr, int[] ids) {
        String windowText = Prefs.fmt(Prefs.startMin(c)) + " – " + Prefs.fmt(Prefs.endMin(c));
        String statusText;
        if (Prefs.lockedNow(c)) statusText = "入眠守护生效中";
        else if (Prefs.isTonightSkipped(c)) statusText = "已设置仅跳过今晚";
        else if (Prefs.overlay(c) || Prefs.strict(c)) statusText = "自动守护待机 · " + windowText;
        else statusText = "自动锁机未开启";

        int streak = 0;
        String quotaText = "3/3";
        try {
            List<SleepStats.Record> rows = new ArrayList<>();
            for (SleepRecordDao.Row r : new SleepRecordDao(c).recent(60)) {
                rows.add(new SleepStats.Record(r.sleepDate, r.status));
            }
            SleepPlanDao.Row plan = new SleepPlanDao(c).defaultPlan();
            Set<String> paused = PlanEngine.pausedDates(c, plan, 60);
            SleepStats.Summary sum = SleepStats.summarize(rows, paused);
            streak = sum.streak;
            QuotaManager.Quota q = QuotaManager.quota(c);
            quotaText = q.remaining + "/" + q.limit;
        } catch (Throwable ignored) {
            Set<String> empty = new HashSet<>();
            empty.clear();
        }

        PendingIntent openPi = PendingIntent.getActivity(
                c, 740,
                new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent lockPi = PendingIntent.getBroadcast(
                c, 741,
                new Intent(c, NightOrderWidgetProvider.class).setAction(ACTION_LOCK_30),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        for (int id : ids) {
            RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_night_order);
            rv.setTextViewText(R.id.widget_status, statusText);
            rv.setTextViewText(R.id.widget_meta,
                    "连睡 " + streak + " 天  ·  本月解锁额度 " + quotaText);
            rv.setTextViewText(R.id.widget_btn_lock, Prefs.lockedNow(c) ? "查看锁定" : "锁 30 分");
            rv.setOnClickPendingIntent(R.id.widget_root, openPi);
            rv.setOnClickPendingIntent(R.id.widget_btn_lock, lockPi);
            mgr.updateAppWidget(id, rv);
        }
    }
}
