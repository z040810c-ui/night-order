package cn.deepseek.rumian.core;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.provider.Settings;
import android.util.Log;

import java.util.UUID;

import cn.deepseek.rumian.ForegroundApp;
import cn.deepseek.rumian.logic.SystemEntryPolicy;

/**
 * 系统入口（设置/电话）统一实现与受控放行状态机。
 *
 * 职责：
 * - 解析并启动目标（设置 ACTION_SETTINGS；电话 ACTION_DIAL，不直接拨号）；
 * - 记录 entry_id/目标包名/Activity/时间；
 * - IDLE→LAUNCHING→ACTIVE→RETURNING→IDLE 受控放行，超时收敛；
 * - LockService.shouldBlock 只放行当前放行目标，不做无限白名单；
 * - 紧急恢复优先级最高：强制回 IDLE。
 */
public final class SystemEntryManager {

    public static final String TAG = "NightOrder";
    public static final String ACTION_SETTINGS = "SETTINGS";
    public static final String ACTION_DIAL = "DIAL";

    private static final String SP = "rumian_prefs";
    private static final String K_STATE = "entry_state";
    private static final String K_ID = "entry_id";
    private static final String K_TYPE = "entry_type";
    private static final String K_PKG = "entry_target_pkg";
    private static final String K_ACT = "entry_target_activity";
    private static final String K_START = "entry_start_ms";
    private static final String K_UPDATED = "entry_updated_ms";
    private static final String K_DEADLINE = "entry_deadline_ms";
    private static final String K_FAIL = "entry_last_error";

    /** 启动超时后、前台识别失败时的受控宽限：只放行原目标包，最多 60s 后自动收回。 */
    public static final long LAUNCH_GRACE_MS = 60_000L;

    public static final class Launch {
        public boolean ok;
        public String reason = "";
        public String entryId = "";
        public String targetPkg = "";
        public String targetActivity = "";
    }

    private SystemEntryManager() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    public static Launch launch(Context c, String type) {
        Context app = c.getApplicationContext();
        Launch out = new Launch();
        if (RecoveryManager.isRecoveryInProgress(app)) {
            out.reason = "RECOVERY_IN_PROGRESS";
            return out;
        }
        Intent intent;
        if (ACTION_DIAL.equals(type)) {
            intent = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:"));
        } else if (ACTION_SETTINGS.equals(type)) {
            intent = new Intent(Settings.ACTION_SETTINGS);
        } else {
            out.reason = "BAD_TYPE";
            return out;
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        ResolveInfo ri;
        try {
            ri = app.getPackageManager().resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY);
        } catch (Throwable t) {
            out.reason = "RESOLVE_EXCEPTION:" + t;
            sp(app).edit().putString(K_FAIL, out.reason).commit();
            Log.e(TAG, "EVENT=ENTRY_LAUNCH_FAIL type=" + type + " reason=" + out.reason);
            return out;
        }
        if (ri == null || ri.activityInfo == null) {
            out.reason = "UNRESOLVABLE";
            sp(app).edit().putString(K_FAIL, out.reason).commit();
            Log.e(TAG, "EVENT=ENTRY_LAUNCH_FAIL type=" + type + " reason=UNRESOLVABLE");
            return out;
        }
        SharedPreferences p = sp(app);
        long now = System.currentTimeMillis();
        // 仅当上一条入口尚未回 IDLE 时才闭合，避免 IDLE 下反复刷新上一条已闭合记录的 updated_ts
        int prevOrd = p.getInt(K_STATE, SystemEntryPolicy.State.IDLE.ordinal());
        if (prevOrd != SystemEntryPolicy.State.IDLE.ordinal()) {
            recordEntryEnd(app, p, "superseded");
        }

        out.targetPkg = ri.activityInfo.packageName;
        out.targetActivity = ri.activityInfo.name;
        out.entryId = UUID.randomUUID().toString();

        p.edit()
                .putInt(K_STATE, SystemEntryPolicy.State.LAUNCHING.ordinal())
                .putString(K_ID, out.entryId)
                .putString(K_TYPE, type)
                .putString(K_PKG, out.targetPkg)
                .putString(K_ACT, out.targetActivity)
                .putLong(K_START, now)
                .putLong(K_UPDATED, now)
                .putLong(K_DEADLINE, 0L)
                .remove(K_FAIL)
                .commit();
        Log.i(TAG, "EVENT=ENTRY_LAUNCH type=" + type + " entry=" + out.entryId
                + " target=" + out.targetPkg + "/" + out.targetActivity + " state=LAUNCHING");

        // 立即撤掉锁屏遮罩：目标应用启动期间不得被锁机页覆盖（bound ≤8s，见状态机）
        boolean overlayHidden = true;
        try { overlayHidden = LockManager.hideOverlaysForUi(app); } catch (Throwable ignored) {}
        Log.i(TAG, "EVENT=ENTRY_OVERLAY_HIDDEN type=" + type + " entry=" + out.entryId
                + " hidden=" + overlayHidden);
        recordEntryStart(app, out.entryId, type);

        try {
            int req = ACTION_DIAL.equals(type) ? 902 : 903;
            boolean ok = LockSurface.startActivityFromOverlay(app, intent, req);
            out.ok = ok;
            out.reason = ok ? "STARTED" : "START_BLOCKED";
            if (!ok) {
                forceIdle(app, "start_blocked");
            }
        } catch (Throwable t) {
            out.reason = "START_FAILED:" + t;
            forceIdle(app, "start_failed");
            sp(app).edit().putString(K_FAIL, out.reason).commit();
            Log.e(TAG, "EVENT=ENTRY_LAUNCH_FAIL type=" + type + " reason=" + out.reason);
        }
        return out;
    }

    /** LockService 每拍调用：推进状态机并记录迁移日志。 */
    public static void onForeground(Context c, String fgPkg) {
        SharedPreferences p = sp(c);
        int ord = p.getInt(K_STATE, SystemEntryPolicy.State.IDLE.ordinal());
        SystemEntryPolicy.State st;
        try { st = SystemEntryPolicy.State.values()[ord]; }
        catch (Throwable t) { st = SystemEntryPolicy.State.IDLE; }
        if (st == SystemEntryPolicy.State.IDLE) return;

        SystemEntryPolicy.Input in = new SystemEntryPolicy.Input();
        in.state = st;
        in.targetPkg = p.getString(K_PKG, null);
        String entryType = p.getString(K_TYPE, null);
        in.fgPkg = (ACTION_SETTINGS.equals(entryType) && in.targetPkg != null
                && cn.deepseek.rumian.Packages.isSettingsFamily(fgPkg))
                ? in.targetPkg : fgPkg;
        in.entryStartMs = p.getLong(K_START, 0L);
        in.updatedMs = p.getLong(K_UPDATED, 0L);
        in.nowMs = System.currentTimeMillis();
        SystemEntryPolicy.Output out = SystemEntryPolicy.next(in);
        if (out.state != st) {
            long updated = (st == SystemEntryPolicy.State.ACTIVE
                    && out.state == SystemEntryPolicy.State.RETURNING)
                    ? in.nowMs : p.getLong(K_UPDATED, in.nowMs);
            SharedPreferences.Editor ed = p.edit()
                    .putInt(K_STATE, out.state.ordinal())
                    .putLong(K_UPDATED, updated);
            if (out.state == SystemEntryPolicy.State.IDLE) {
                recordEntryEnd(c, p, "returned");
                ed.remove(K_ID);
            }
            ed.commit();
            if (out.event != null) {
                Log.i(TAG, "EVENT=" + out.event + " entry=" + p.getString(K_ID, "")
                        + " type=" + entryType
                        + " target=" + in.targetPkg + " fg=" + fgPkg
                        + " state=" + out.state);
            }
        }
        // 启动超时但目标可能已经在前台（识别源不可靠）：进入受控宽限，只放行原目标包，60s 后收回
        if ("ENTRY_LAUNCH_TIMEOUT".equals(out.event)) {
            long deadline = System.currentTimeMillis() + LAUNCH_GRACE_MS;
            p.edit().putInt(K_STATE, SystemEntryPolicy.State.ACTIVE.ordinal())
                    .putLong(K_UPDATED, System.currentTimeMillis())
                    .putLong(K_DEADLINE, deadline).commit();
            Log.i(TAG, "EVENT=ENTRY_GRACE_ACTIVE entry=" + p.getString(K_ID, "")
                    + " target=" + in.targetPkg + " fg=" + fgPkg
                    + " deadlineInMs=" + LAUNCH_GRACE_MS + " reason=launch_timeout");
            return;
        }
        // 正常确认目标在前台：取消宽限截止
        if (out.state == SystemEntryPolicy.State.ACTIVE && in.targetPkg != null
                && in.targetPkg.equals(fgPkg)) {
            p.edit().putLong(K_DEADLINE, 0L).commit();
        }
    }

    /** 是否处于"入口启动中"过渡（受 8s 上限约束）。过渡期允许任意前台短暂放行，防止锁机页抢盖。 */
    public static boolean isLaunching(Context c) {
        SharedPreferences p = sp(c);
        int ord = p.getInt(K_STATE, SystemEntryPolicy.State.IDLE.ordinal());
        if (ord != SystemEntryPolicy.State.LAUNCHING.ordinal()) return false;
        long start = p.getLong(K_START, 0L);
        if (start > 0 && System.currentTimeMillis() - start > SystemEntryPolicy.LAUNCH_TIMEOUT_MS) {
            return false;
        }
        return true;
    }

    /** 是否有入口处于启动/激活状态（用于忽略本应用自身导致的前台事件污染）。 */
    public static boolean isActive(Context c) {
        int ord = sp(c).getInt(K_STATE, SystemEntryPolicy.State.IDLE.ordinal());
        return ord == SystemEntryPolicy.State.LAUNCHING.ordinal()
                || ord == SystemEntryPolicy.State.ACTIVE.ordinal();
    }

    /** 当前包是否在受控放行范围内（只放行目标包，且必须放行窗口未过期）。 */
    public static boolean isAllowed(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        SharedPreferences p = sp(c);
        int ord = p.getInt(K_STATE, SystemEntryPolicy.State.IDLE.ordinal());
        SystemEntryPolicy.State st;
        try { st = SystemEntryPolicy.State.values()[ord]; }
        catch (Throwable t) { return false; }
        if (st != SystemEntryPolicy.State.LAUNCHING && st != SystemEntryPolicy.State.ACTIVE) return false;
        boolean matchesTarget = pkg.equals(p.getString(K_PKG, null))
                || (ACTION_SETTINGS.equals(p.getString(K_TYPE, null))
                && cn.deepseek.rumian.Packages.isSettingsFamily(pkg));
        if (!matchesTarget) return false;
        long now = System.currentTimeMillis();
        long deadline = p.getLong(K_DEADLINE, 0L);
        if (deadline > 0 && now > deadline) {
            forceIdle(c, "launch_grace_expired");
            return false;
        }
        long start = p.getLong(K_START, 0L);
        if (start > 0 && now - start > SystemEntryPolicy.MAX_RELEASE_MS) {
            forceIdle(c, "max_release_expired");
            return false;
        }
        return true;
    }

    /** 进程启动时清理上一进程遗留的入口放行状态（进程死亡后不能永久放行）。 */
    public static void onProcessStart(Context c) {
        SharedPreferences p = sp(c);
        int ord = p.getInt(K_STATE, SystemEntryPolicy.State.IDLE.ordinal());
        long now = System.currentTimeMillis();
        if (ord != SystemEntryPolicy.State.IDLE.ordinal()) {
            Log.i(TAG, "EVENT=ENTRY_STALE_CLEARED entry=" + p.getString(K_ID, "")
                    + " state=" + ord + " reason=process_restart");
            recordEntryEnd(c, p, "process_restart");
            p.edit().putInt(K_STATE, SystemEntryPolicy.State.IDLE.ordinal()).remove(K_ID).commit();
        }
        try {
            new cn.deepseek.rumian.data.PlanEventDao(c).closeAllOpenEntries(now);
        } catch (Throwable ignored) {}
    }

    /** 测试用：模拟"启动失败"的收敛（进入 LAUNCHING 后立即强制 IDLE）。 */
    public static void failForTest(Context c) {
        sp(c).edit().putInt(K_STATE, SystemEntryPolicy.State.LAUNCHING.ordinal())
                .putString(K_PKG, "test.bogus")
                .putLong(K_START, System.currentTimeMillis())
                .putLong(K_UPDATED, System.currentTimeMillis()).commit();
        forceIdle(c, "test_launch_failed");
    }

    public static void forceIdle(Context c, String reason) {
        SharedPreferences p = sp(c);
        int ord = p.getInt(K_STATE, SystemEntryPolicy.State.IDLE.ordinal());
        if (ord != SystemEntryPolicy.State.IDLE.ordinal()) {
            Log.i(TAG, "EVENT=ENTRY_FORCE_IDLE entry=" + p.getString(K_ID, "")
                    + " reason=" + reason);
            recordEntryEnd(c, p, reason);
        }
        p.edit().putInt(K_STATE, SystemEntryPolicy.State.IDLE.ordinal()).remove(K_ID).commit();
    }

    // ---------------- M3：授权离屏证据（system entry 不伪造覆盖） ----------------

    private static void recordEntryStart(Context c, String entryId, String source) {
        try {
            cn.deepseek.rumian.data.SleepPlanDao.Row plan =
                    new cn.deepseek.rumian.data.SleepPlanDao(c).defaultPlan();
            if (plan == null) return;
            cn.deepseek.rumian.logic.SleepWindow w =
                    cn.deepseek.rumian.logic.SleepSchedulePolicy.currentWindow(
                            plan.bedMin, plan.wakeMin, plan.daysMask,
                            cn.deepseek.rumian.Prefs.weekendEnabled(c),
                            cn.deepseek.rumian.Prefs.weekendStartMin(c),
                            cn.deepseek.rumian.Prefs.weekendEndMin(c),
                            cn.deepseek.rumian.Prefs.skipDate(c),
                            cn.deepseek.rumian.Prefs.delayDate(c),
                            cn.deepseek.rumian.Prefs.delayMin(c),
                            System.currentTimeMillis(), java.time.ZoneId.systemDefault());
            if (w == null) return;
            new cn.deepseek.rumian.data.PlanEventDao(c)
                    .entryStart(entryId, plan.id, w.sleepDate, source, System.currentTimeMillis());
        } catch (Throwable ignored) {}
    }

    private static void recordEntryEnd(Context c, SharedPreferences p, String reason) {
        try {
            String id = p.getString(K_ID, null);
            if (id == null || id.isEmpty()) return;
            new cn.deepseek.rumian.data.PlanEventDao(c).entryEnd(id, System.currentTimeMillis());
        } catch (Throwable ignored) {}
    }

    /** 紧急恢复优先级高于系统入口：立即结束放行。 */
    public static void onEmergencyRecovery(Context c) {
        forceIdle(c, "emergency_recovery");
    }

    public static String debugState(Context c) {
        SharedPreferences p = sp(c);
        int ord = p.getInt(K_STATE, 0);
        String st = ord >= 0 && ord < SystemEntryPolicy.State.values().length
                ? SystemEntryPolicy.State.values()[ord].name() : "?";
        long deadline = p.getLong(K_DEADLINE, 0L);
        return "state=" + st + " entry=" + p.getString(K_ID, "-")
                + " type=" + p.getString(K_TYPE, "-")
                + " target=" + p.getString(K_PKG, "-") + "/" + p.getString(K_ACT, "-")
                + " graceLeftMs=" + (deadline > 0 ? Math.max(0, deadline - System.currentTimeMillis()) : 0)
                + " fgNow=" + ForegroundApp.get(c)
                + " fail=" + p.getString(K_FAIL, "-");
    }

    /** 测试/调试：直接设置状态（仅 debug 命令使用）。 */
    static void setStateForTest(Context c, SystemEntryPolicy.State st, String pkg, long startMs) {
        sp(c).edit()
                .putInt(K_STATE, st.ordinal())
                .putString(K_PKG, pkg)
                .putLong(K_START, startMs)
                .putLong(K_UPDATED, startMs)
                .commit();
    }
}
