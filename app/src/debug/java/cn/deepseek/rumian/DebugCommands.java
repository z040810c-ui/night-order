package cn.deepseek.rumian;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import cn.deepseek.rumian.core.CrashInjector;
import cn.deepseek.rumian.core.LockManager;
import cn.deepseek.rumian.core.LockStateStore;
import cn.deepseek.rumian.core.QuotaManager;
import cn.deepseek.rumian.core.Reconciler;
import cn.deepseek.rumian.core.RecoveryManager;
import cn.deepseek.rumian.data.AuditDao;
import cn.deepseek.rumian.data.LockSessionDao;
import cn.deepseek.rumian.data.UnlockRequestDao;
import cn.deepseek.rumian.logic.EvidenceSnapshot;

/** 仅 debug：ADB 测试命令实现，Activity 与 BroadcastReceiver 共用。 */
public final class DebugCommands {

    private DebugCommands() {}

    public static String run(Context context, Intent intent) {
        Context c = context.getApplicationContext();
        String cmd = intent == null ? "" : intent.getStringExtra("cmd");
        if (cmd == null) cmd = "state";
        String crash = intent == null ? null : intent.getStringExtra("crash");
        String arg = intent == null ? null : intent.getStringExtra("arg");
        int minutes = intent == null ? 30 : intent.getIntExtra("minutes", 30);
        try {
            return runInner(c, cmd, crash, minutes, arg);
        } catch (Throwable t) {
            return "cmd=" + cmd + " EXCEPTION " + t;
        }
    }

    private static String runInner(Context c, String cmd, String crash, int minutes, String arg) {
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
                        + " manualUntil=" + LockStateStore.manualUntil(c)
                        + " quota=" + QuotaManager.quota(c);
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
            case "flagtest": {
                boolean set = RecoveryManager.setFlagForTest(c);
                long sid = LockManager.startManualLock(c, 30 * 60_000L, LockManager.Source.DEBUG);
                boolean blocked = sid < 0;
                boolean wasInProgress = RecoveryManager.isRecoveryInProgress(c);
                RecoveryManager.finalizeFromFlag(c);
                return "flagtest set=" + set + " blocked=" + blocked
                        + " wasInProgress=" + wasInProgress
                        + " flagAfter=" + RecoveryManager.isRecoveryInProgress(c)
                        + " runtimeLocked=" + LockStateStore.isRuntimeLocked(c);
            }
            case "setflag": {
                boolean ok = RecoveryManager.setFlagForTest(c);
                return "setflag=" + ok + " inProgress=" + RecoveryManager.isRecoveryInProgress(c);
            }
            case "fault": {
                String name = crash == null ? "" : crash;
                cn.deepseek.rumian.core.RecoveryFaults.set(c, name);
                return "fault=" + cn.deepseek.rumian.core.RecoveryFaults.current(c);
            }
            case "faultclear":
                cn.deepseek.rumian.core.RecoveryFaults.set(c, "");
                return "fault=cleared";
            case "entrystate":
                return "entrystate " + cn.deepseek.rumian.core.SystemEntryManager.debugState(c);
            case "entrysettings": {
                cn.deepseek.rumian.core.SystemEntryManager.Launch l =
                        cn.deepseek.rumian.core.SystemEntryManager.launch(c,
                                cn.deepseek.rumian.core.SystemEntryManager.ACTION_SETTINGS);
                return "entrysettings " + l.ok + " " + l.reason + " pkg=" + l.targetPkg
                        + " act=" + l.targetActivity + " id=" + l.entryId;
            }
            case "entrydial": {
                cn.deepseek.rumian.core.SystemEntryManager.Launch l =
                        cn.deepseek.rumian.core.SystemEntryManager.launch(c,
                                cn.deepseek.rumian.core.SystemEntryManager.ACTION_DIAL);
                return "entrydial " + l.ok + " " + l.reason + " pkg=" + l.targetPkg
                        + " act=" + l.targetActivity + " id=" + l.entryId;
            }
            case "entryfail":
                cn.deepseek.rumian.core.SystemEntryManager.failForTest(c);
                return "entryfail " + cn.deepseek.rumian.core.SystemEntryManager.debugState(c);
            case "entryidle":
                cn.deepseek.rumian.core.SystemEntryManager.forceIdle(c, "debug");
                return "entryidle";
            case "health":
                return "health " + cn.deepseek.rumian.core.HealthProbe.check(c);
            case "bootprobe":
                cn.deepseek.rumian.core.BootHealthManager.scheduleForTest(c);
                return "bootprobe scheduled fast checkpoints last="
                        + cn.deepseek.rumian.core.BootHealthManager.lastResult(c);
            case "healthlast":
                return "healthlast done=" + cn.deepseek.rumian.core.BootHealthManager.isDone(c)
                        + " last=" + cn.deepseek.rumian.core.BootHealthManager.lastResult(c);
            case "failsafe":
                cn.deepseek.rumian.core.BootHealthManager.failSafeForTest(c);
                return "failsafe triggered runtimeLocked=" + LockStateStore.isRuntimeLocked(c);
            case "simulateboot": {
                // ADB 辅助：模拟"新启动实例"，验证墙钟 + saved_remaining 路径（非真实重启）
                cn.deepseek.rumian.core.BootSessionManager.Info bi =
                        new cn.deepseek.rumian.core.BootSessionManager.Info();
                bi.sameBoot = false;
                bi.newBoot = true;
                bi.bootToken = "sim:" + System.currentTimeMillis();
                cn.deepseek.rumian.core.ManualLock.onProcessStart(c, bi);
                return "simulateboot " + cn.deepseek.rumian.core.ManualLock.evaluate(c)
                        + " lastReconcile=" + cn.deepseek.rumian.core.ManualLock.lastReconcile;
            }
            case "bootcount":
                return "bootcount " + cn.deepseek.rumian.core.BootSessionManager.readBootCount(c);
            case "manual": {
                cn.deepseek.rumian.logic.ManualLockPolicy.Decision d =
                        cn.deepseek.rumian.core.ManualLock.evaluate(c);
                return "manual rem=" + d.remainingMs + " decision=" + d
                        + " saved=" + LockStateStore.savedRemaining(c)
                        + " anomalyCount=" + LockStateStore.anomalyCount(c)
                        + " bootRecovery=" + LockStateStore.bootRecoveryCount(c)
                        + " createdWall=" + LockStateStore.createdWall(c)
                        + " endWall=" + LockStateStore.endWall(c)
                        + " startElapsed=" + LockStateStore.startElapsed(c);
            }
            case "boot":
                return "boot " + cn.deepseek.rumian.core.BootSessionManager.current(c);
            case "surface":
                return "surface " + cn.deepseek.rumian.core.LockSurface.measure(c);
            case "quota":
                return "quota " + QuotaManager.quota(c);
            case "recover": {
                cn.deepseek.rumian.core.RecoveryManager.Result rr =
                        cn.deepseek.rumian.core.RecoveryManager.recover(c, "debug");
                return "recover success=" + rr.success + " " + rr.summary();
            }
            case "planhandoff": {
                // M3 调试：MANUAL 覆盖窗口 -> 手动结束 -> PLAN 接管
                long sid = LockManager.startManualLock(c, 60_000L, LockManager.Source.DEBUG);
                long now = System.currentTimeMillis();
                java.time.ZonedDateTime z = java.time.Instant.ofEpochMilli(now)
                        .atZone(java.time.ZoneId.systemDefault());
                int bed = z.getHour() * 60 + z.getMinute();
                int wake = (bed + 2) % 1440;
                cn.deepseek.rumian.data.SleepPlanDao dao =
                        new cn.deepseek.rumian.data.SleepPlanDao(c);
                cn.deepseek.rumian.data.SleepPlanDao.Row plan = dao.defaultPlan();
                dao.updateWindow(plan.id, bed, wake, now);
                Prefs.setWindow(c, bed, wake);
                Prefs.setOverlay(c, true);
                cn.deepseek.rumian.core.PlanEngine.reconcile(c, "HANDOFF_COVER");
                LockStateStore.clearRuntime(c);
                try {
                    new cn.deepseek.rumian.data.LockSessionDao(c)
                            .endIfActive(sid, System.currentTimeMillis(), "DEBUG_HANDOFF");
                } catch (Throwable ignored) {}
                cn.deepseek.rumian.core.PlanEngine.onManualLockEnded(c, sid, "MANUAL",
                        System.currentTimeMillis(), "DEBUG");
                try { Thread.sleep(800); } catch (InterruptedException ignored) {}
                return "planhandoff sid=" + sid + " " + new cn.deepseek.rumian.data.PlanRuntimeDao(c).get().phase;
            }
            case "planrecords": {
                StringBuilder sb = new StringBuilder("planrecords");
                for (cn.deepseek.rumian.data.SleepRecordDao.Row r
                        : new cn.deepseek.rumian.data.SleepRecordDao(c).recent(5)) {
                    sb.append(" [").append(r.sleepDate).append(":").append(r.status)
                            .append(" plan=").append(r.plannedBedTs).append("-").append(r.plannedWakeTs)
                            .append(" actual=");
                    try (android.database.Cursor cur = cn.deepseek.rumian.data.DatabaseManager.get(c)
                            .getWritableDatabase().query("sleep_records",
                                    new String[]{"actual_lock_start_ts", "actual_lock_end_ts", "coverage_ms"},
                                    "id=?", new String[]{String.valueOf(r.id)}, null, null, null)) {
                        if (cur.moveToFirst()) {
                            sb.append(cur.isNull(0) ? "-" : cur.getLong(0)).append("-")
                                    .append(cur.isNull(1) ? "-" : cur.getLong(1)).append(" cov=")
                                    .append(cur.isNull(2) ? "-" : cur.getLong(2));
                        }
                    } catch (Throwable ignored) {}
                    sb.append("]");
                }
                return sb.toString();
            }
            case "planstats": {
                java.util.List<cn.deepseek.rumian.logic.SleepStats.Record> rows = new java.util.ArrayList<>();
                for (cn.deepseek.rumian.data.SleepRecordDao.Row r
                        : new cn.deepseek.rumian.data.SleepRecordDao(c).recent(60)) {
                    rows.add(new cn.deepseek.rumian.logic.SleepStats.Record(r.sleepDate, r.status));
                }
                return "planstats " + cn.deepseek.rumian.logic.SleepStats.summarize(
                        rows, new java.util.HashSet<String>());
            }
            case "planbreaks": {
                cn.deepseek.rumian.data.SleepPlanDao.Row plan =
                        new cn.deepseek.rumian.data.SleepPlanDao(c).defaultPlan();
                if (plan == null) return "planbreaks no-plan";
                java.time.ZonedDateTime z = java.time.Instant.ofEpochMilli(System.currentTimeMillis())
                        .atZone(java.time.ZoneId.systemDefault());
                cn.deepseek.rumian.logic.SleepWindow w =
                        cn.deepseek.rumian.logic.SleepWindow.current(plan.bedMin, plan.wakeMin,
                                System.currentTimeMillis(), java.time.ZoneId.systemDefault());
                if (w == null) return "planbreaks no-window";
                StringBuilder sb = new StringBuilder("planbreaks");
                for (cn.deepseek.rumian.data.PlanEventDao.EntryBreak b
                        : new cn.deepseek.rumian.data.PlanEventDao(c).entryBreaks(plan.id, w.sleepDate)) {
                    sb.append("[").append(b.startTs).append("-")
                            .append(b.endTs == null ? "OPEN" : b.endTs)
                            .append(":").append(b.source).append("]");
                }
                return sb.toString();
            }
            case "planstate": {
                cn.deepseek.rumian.data.SleepPlanDao.Row plan =
                        new cn.deepseek.rumian.data.SleepPlanDao(c).defaultPlan();
                cn.deepseek.rumian.data.PlanRuntimeDao.Row rt =
                        new cn.deepseek.rumian.data.PlanRuntimeDao(c).get();
                StringBuilder sb = new StringBuilder("planstate enabled=")
                        .append(cn.deepseek.rumian.core.PlanEngine.isEnabled(c));
                if (plan != null) sb.append(" id=").append(plan.id)
                        .append(" bed=").append(plan.bedMin).append(" wake=").append(plan.wakeMin)
                        .append(" status=").append(plan.status);
                if (rt != null) sb.append(" rtPhase=").append(rt.phase)
                        .append(" date=").append(rt.sleepDate)
                        .append(" op=").append(rt.lastStartOperationId)
                        .append(" suppress=").append(rt.suppressedSleepDate);
                try {
                    cn.deepseek.rumian.data.PlanLockOperationDao op =
                            new cn.deepseek.rumian.data.PlanLockOperationDao(c);
                    java.util.List<cn.deepseek.rumian.data.PlanLockOperationDao.Row> none = null;
                    if (rt != null && rt.sleepDate != null) {
                        cn.deepseek.rumian.data.PlanLockOperationDao.Row row =
                                op.get(rt.planId, rt.sleepDate);
                        if (row != null) sb.append(" opState=").append(row.state)
                                .append(" opEpoch=").append(row.authEpoch)
                                .append(" opSession=").append(row.lockSessionId);
                    }
                } catch (Throwable ignored) {}
                try {
                    sb.append(" activeSession=").append(new cn.deepseek.rumian.data.LockSessionDao(c).findActiveId());
                } catch (Throwable ignored) {}
                sb.append(" suppressSP=").append(cn.deepseek.rumian.core.PlanSuppressionStore
                        .suppressedDate(c));
                return sb.toString();
            }
            case "plantest": {
                // 调试：把计划设为“现在开始、2 分钟后结束”，开启自动锁机并触发 reconcile
                long now = System.currentTimeMillis();
                java.time.ZonedDateTime z = java.time.Instant.ofEpochMilli(now)
                        .atZone(java.time.ZoneId.systemDefault());
                int bed = z.getHour() * 60 + z.getMinute();
                int wake = (bed + 2) % 1440;
                cn.deepseek.rumian.data.SleepPlanDao dao =
                        new cn.deepseek.rumian.data.SleepPlanDao(c);
                cn.deepseek.rumian.data.SleepPlanDao.Row plan = dao.defaultPlan();
                if (plan == null) return "plantest no-plan";
                dao.updateWindow(plan.id, bed, wake, now);
                Prefs.setWindow(c, bed, wake);
                Prefs.setOverlay(c, true);
                LockService.start(c);
                cn.deepseek.rumian.core.PlanEngine.reconcile(c, "DEBUG_PLANTEST");
               return "plantest bed=" + bed + " wake=" + wake;
            }
            case "planpause":
                return "planpause=" + cn.deepseek.rumian.core.PlanEngine.pause(c);
            case "planresume":
                return "planresume=" + cn.deepseek.rumian.core.PlanEngine.resume(c);
            case "planreconcile":
                cn.deepseek.rumian.core.PlanEngine.reconcile(c, "DEBUG");
                return "planreconcile " + new cn.deepseek.rumian.data.PlanRuntimeDao(c).get().phase;
            case "planenabled": {
                boolean v = !cn.deepseek.rumian.core.PlanEngine.isEnabled(c);
                cn.deepseek.rumian.core.PlanEngine.setEnabledForTest(c, v);
                return "planenabled=" + v;
            }
            case "whiteadd": {
                if (arg == null || arg.isEmpty()) return "whiteadd need arg=pkg";
                java.util.Set<String> w = new java.util.HashSet<>(Prefs.whitelist(c));
                w.add(arg);
                Prefs.setWhitelist(c, w);
                return "whiteadd=" + arg + " size=" + w.size();
            }
            case "whiteremove": {
                if (arg == null || arg.isEmpty()) return "whiteremove need arg=pkg";
                java.util.Set<String> w = new java.util.HashSet<>(Prefs.whitelist(c));
                w.remove(arg);
                Prefs.setWhitelist(c, w);
                return "whiteremove=" + arg + " size=" + w.size();
            }
            case "whitelist":
                return "whitelist " + Prefs.whitelist(c);
            case "imecheck": {
                String ime = arg;
                if (ime == null || ime.isEmpty()) {
                    String cur = android.provider.Settings.Secure.getString(
                            c.getContentResolver(), android.provider.Settings.Secure.DEFAULT_INPUT_METHOD);
                    ime = cur == null ? "" : cur.split("/")[0];
                }
                return "imecheck pkg=" + ime + " isIme=" + Packages.isIme(c, ime)
                        + " alwaysAllowed=" + Packages.isAlwaysAllowed(c, ime);
            }
            case "bypassclear":
                Prefs.setBypassUntil(c, 0L);
                return "bypassclear bypass=" + Prefs.bypassUntil(c);
            case "state": {                EvidenceSnapshot ev = LockManager.collect(c);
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
}
