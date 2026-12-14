package cn.deepseek.rumian;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

import cn.deepseek.rumian.core.RecoveryManager;
import cn.deepseek.rumian.logic.BlockPolicy;
import cn.deepseek.rumian.logic.TamperPolicy;

/**
 * 无障碍服务：
 * 1) 窗口切换瞬间识别前台，并支持实时查询 getWindows()/rootInActiveWindow，避免停留在应用内时缓存过期；
 * 2) 过滤输入法/录屏/悬浮球等瞬态或无源事件，防止误把白名单应用踢回锁屏；
 * 3) 锁机期间启用防破功保护（仅检查系统设置/安装器页面，普通设置正常可用）。
 */
public class A11yService extends AccessibilityService {

    private static volatile boolean connected = false;
    private static volatile A11yService INSTANCE = null;

    private long lastTamperActionAt = 0L;
    private long lastVoiceActionAt = 0L;
    private long lastUnauthorizedBounceAt = 0L;
    private long lastRespawnAt = 0L;
    private long lastAssistantFetchAt = 0L;
    private volatile String[] cachedAssistants = new String[2];
    private long lastScanAt = 0L;
    private long lastPlanCheckAt = 0L;
    private long lastContentRefreshAt = 0L;
    private final java.util.concurrent.ExecutorService bgExec =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    public static boolean isConnected() { return connected; }

    /**
     * 实时查询当前最顶层交互应用包名（过滤本应用透明锁面/输入法/系统瞬态浮层）。
     * 用于在白名单应用内长时间打字/阅读无窗口切换时持续确认真实前台。
     */
    public static String queryTopAppPackage(Context c) {
        A11yService svc = INSTANCE;
        if (svc == null) return null;
        String selfPkg = svc.getPackageName();
        try {
            List<AccessibilityWindowInfo> wins = svc.getWindows();
            if (wins != null && !wins.isEmpty()) {
                String bestPkg = null;
                int bestScore = Integer.MIN_VALUE;
                for (AccessibilityWindowInfo w : wins) {
                    if (w == null || w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                    AccessibilityNodeInfo root = null;
                    String pkg = null;
                    try {
                        root = w.getRoot();
                        if (root != null && root.getPackageName() != null) {
                            pkg = root.getPackageName().toString();
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        if (root != null) {
                            try { root.recycle(); } catch (Throwable ignored) {}
                        }
                    }
                    if (pkg == null || pkg.isEmpty()) continue;
                    if (selfPkg.equals(pkg)) continue;
                    if (Packages.isIme(svc, pkg)) continue;
                    if (BlockPolicy.isTransientSystemOverlay(pkg)) continue;

                    int score = w.getLayer();
                    if (w.isActive()) score += 100_000;
                    if (w.isFocused()) score += 50_000;
                    if (score > bestScore) {
                        bestScore = score;
                        bestPkg = pkg;
                    }
                }
                if (bestPkg != null) return bestPkg;
            }
        } catch (Throwable ignored) {}

        AccessibilityNodeInfo activeRoot = null;
        try {
            activeRoot = svc.getRootInActiveWindow();
            if (activeRoot != null && activeRoot.getPackageName() != null) {
                String pkg = activeRoot.getPackageName().toString();
                if (!pkg.isEmpty() && !selfPkg.equals(pkg)
                        && !Packages.isIme(svc, pkg)
                        && !BlockPolicy.isTransientSystemOverlay(pkg)) {
                    return pkg;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (activeRoot != null) {
                try { activeRoot.recycle(); } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        connected = true;
        INSTANCE = this;
        final Context app = getApplicationContext();
        bgExec.execute(() -> {
            try {
                cn.deepseek.rumian.core.PlanEngine.reconcile(app, "A11Y_CONNECTED");
                PlanScheduler.reschedule(app);
            } catch (Throwable ignored) {}
        });
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        maybeReconcilePlanOnEvent();
        maybeRespawnLockService();
        int type = event.getEventType();

        // TYPE_WINDOW_CONTENT_CHANGED：优先拦截语音助手，再做防破功与无障碍保鲜
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            CharSequence p = event.getPackageName();
            if (p != null) {
                String pStr = p.toString();
                if (maybeBlockVoiceAssistant(pStr)) return;
                if (TamperPolicy.isSettingsOrInstaller(pStr)) {
                    maybeBlockTamper(pStr, event, true);
                }
                long nowElapsed = SystemClock.elapsedRealtime();
                // 白天未锁机（LockService 未运行）时不读取 window source，降低功耗与系统清理风险
                if (LockService.isServiceAlive()
                        && nowElapsed - lastContentRefreshAt >= 1000L
                        && !getPackageName().equals(pStr)
                        && !Packages.isIme(this, pStr)
                        && !BlockPolicy.isTransientSystemOverlay(pStr)) {
                    AccessibilityNodeInfo src = null;
                    try {
                        src = event.getSource();
                        AccessibilityWindowInfo win = src == null ? null : src.getWindow();
                        if (win != null && win.getType() == AccessibilityWindowInfo.TYPE_APPLICATION
                                && pStr.equals(ForegroundApp.lastPkg)) {
                            lastContentRefreshAt = nowElapsed;
                            ForegroundApp.setFromA11y(pStr);
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        if (src != null) {
                            try { src.recycle(); } catch (Throwable ignored) {}
                        }
                    }
                }
            }
            return;
        }

        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            // 语音助手多为系统浮层（非 TYPE_APPLICATION），必须在窗口类型过滤前第一时间拦截
            CharSequence rawPkg = event.getPackageName();
            if (rawPkg != null && maybeBlockVoiceAssistant(rawPkg.toString())) {
                return;
            }
            boolean hasAppWin = false;
            boolean unknownWin = false;
            AccessibilityNodeInfo src = null;
            try {
                src = event.getSource();
                AccessibilityWindowInfo win = src == null ? null : src.getWindow();
                if (win != null) {
                    if (win.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) {
                        android.util.Log.i("NightOrder", "EVENT=A11Y_NON_APP_WINDOW_IGNORED winType="
                                + win.getType() + " pkg=" + event.getPackageName());
                        return;
                    }
                    hasAppWin = true;
                } else {
                    unknownWin = true;
                }
            } catch (Throwable ignored) {
                unknownWin = true;
            } finally {
                if (src != null) {
                    try { src.recycle(); } catch (Throwable ignored) {}
                }
            }

            CharSequence cls = event.getClassName();
            if (cls != null && BlockPolicy.isIgnoredA11yClass(cls.toString())) {
                android.util.Log.i("NightOrder", "EVENT=A11Y_CLASS_IGNORED pkg="
                        + event.getPackageName() + " cls=" + cls);
                return;
            }
            CharSequence pkg = event.getPackageName();
            if (pkg != null) {
                String pkgStr = pkg.toString();
                if (cn.deepseek.rumian.BuildConfig.DEBUG) {
                    android.util.Log.d("NightOrder",
                            "EVENT=A11Y_WINDOW type=" + type + " pkg=" + pkgStr + " appWin=" + hasAppWin);
                }
                if (getPackageName().equals(pkgStr)) {
                    android.util.Log.i("NightOrder", "EVENT=A11Y_SELF_IGNORED pkg=" + pkgStr);
                    return;
                }
                if (Packages.isIme(this, pkgStr)) {
                    android.util.Log.i("NightOrder", "EVENT=A11Y_IME_IGNORED pkg=" + pkgStr);
                    return;
                }
                if (BlockPolicy.isTransientSystemOverlay(pkgStr)) {
                    android.util.Log.i("NightOrder", "EVENT=A11Y_TRANSIENT_IGNORED pkg=" + pkgStr);
                    return;
                }
                // 无 source/window 的状态事件经常是悬浮窗/系统弹窗/输入法候选框；先用实时窗口核验，不让它污染当前前台
                if (unknownWin) {
                    String liveTop = queryTopAppPackage(this);
                    if (liveTop != null && !liveTop.equals(pkgStr)) {
                        android.util.Log.i("NightOrder", "EVENT=A11Y_SOURCELESS_IGNORED eventPkg="
                                + pkgStr + " liveTop=" + liveTop);
                        ForegroundApp.setFromA11y(liveTop);
                        return;
                    }
                }
                ForegroundApp.setFromA11y(pkgStr);
                LockService.notifyFgChanged();

                if (TamperPolicy.isSettingsOrInstaller(pkgStr)) {
                    maybeBlockTamper(pkgStr, event, false);
                }
                maybeBounceUnauthorizedLaunch(pkgStr);
            } else {
                android.util.Log.i("NightOrder", "EVENT=A11Y_NULL_SOURCE_IGNORED");
            }
        }
    }

    private boolean isFormalLockActive() {
        if (RecoveryManager.isRecoveryInProgress(this)) return false;
        if (System.currentTimeMillis() < Prefs.bypassUntil(this)) return false;
        if (Prefs.isTempPassActive(this)) return false;
        if (Prefs.manualActive(this)) return true;
        return (Prefs.overlay(this) || Prefs.strict(this))
                && Prefs.inWindowNow(this)
                && !cn.deepseek.rumian.core.PlanSuppressionStore.isSuppressed(
                        this, Prefs.targetNightDate(this));
    }

    private String[] getSystemAssistants() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastAssistantFetchAt >= 60_000L) {
            lastAssistantFetchAt = now;
            String a1 = null;
            String a2 = null;
            try {
                a1 = TamperPolicy.extractPackageFromComponent(
                        android.provider.Settings.Secure.getString(getContentResolver(), "assistant"));
            } catch (Throwable ignored) {}
            try {
                a2 = TamperPolicy.extractPackageFromComponent(
                        android.provider.Settings.Secure.getString(
                                getContentResolver(), "voice_interaction_service"));
            } catch (Throwable ignored) {}
            cachedAssistants = new String[]{a1, a2};
        }
        return cachedAssistants;
    }

    private boolean maybeBlockVoiceAssistant(String pkgStr) {
        if (pkgStr == null || pkgStr.isEmpty()) return false;
        // 优先纯内存匹配包名，99.9% 普通事件直接返回，避免高频读取 SharedPreferences
        if (!TamperPolicy.isVoiceAssistantPackage(pkgStr, getSystemAssistants())) return false;
        if (!Prefs.antiTamper(this)) return false;
        if (!isFormalLockActive()) return false;

        long now = SystemClock.elapsedRealtime();
        if (now - lastVoiceActionAt >= 400L) {
            lastVoiceActionAt = now;
            android.util.Log.w("NightOrder", "EVENT=A11Y_VOICE_ASSISTANT_BLOCKED pkg=" + pkgStr);
            try { performGlobalAction(GLOBAL_ACTION_BACK); } catch (Throwable ignored) {}
            LockService.forceRelockFromTamper(this, "锁机期间已拦截语音助手");
        }
        return true;
    }

    private void maybeBounceUnauthorizedLaunch(String pkgStr) {
        boolean bounce = BlockPolicy.shouldBounceUnauthorizedLaunch(
                isFormalLockActive(),
                LockService.isOverlayShown(),
                ForegroundApp.isEmergencyVisible(),
                LockService.isInWhitelistGrace(),
                getPackageName().equals(pkgStr),
                Packages.isIme(this, pkgStr),
                BlockPolicy.isTransientSystemOverlay(pkgStr),
                Packages.isAlwaysAllowed(this, pkgStr),
                Prefs.whitelist(this).contains(pkgStr),
                cn.deepseek.rumian.core.SystemEntryManager.isAllowed(this, pkgStr),
                Packages.isChooser(this, pkgStr),
                Packages.isLauncher(this, pkgStr));
        if (!bounce) return;

        long now = SystemClock.elapsedRealtime();
        if (now - lastUnauthorizedBounceAt < 450L) return;
        lastUnauthorizedBounceAt = now;
        android.util.Log.w("NightOrder", "EVENT=A11Y_UNAUTHORIZED_LAUNCH_BOUNCED pkg=" + pkgStr);
        try { performGlobalAction(GLOBAL_ACTION_BACK); } catch (Throwable ignored) {}
        LockBaseActivity.startNoAnim(this);
    }

    private void maybeRespawnLockService() {
        if (LockService.isServiceAlive()) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastRespawnAt < 2000L) return;
        if (!isFormalLockActive()) return;
        lastRespawnAt = now;
        android.util.Log.w("NightOrder", "EVENT=A11Y_RESPAWN_LOCK_SERVICE");
        LockService.start(this);
        Schedule.scheduleFastRespawn(this, 1500L);
    }

    private void maybeBlockTamper(String pkg, AccessibilityEvent event, boolean throttleContent) {
        if (!Prefs.antiTamper(this)) return;
        if (!LockService.isFormalLockedNow()) return;
        if (ForegroundApp.isEmergencyVisible()) return;
        if (RecoveryManager.isRecoveryInProgress(this)) return;

        long now = SystemClock.elapsedRealtime();
        if (throttleContent && now - lastScanAt < 250L) return;
        if (now - lastTamperActionAt < 600L) return;
        lastScanAt = now;

        String cls = event.getClassName() == null ? "" : event.getClassName().toString();
        String text = collectVisibleText(event);
        if (TamperPolicy.isTamperScreen(pkg, cls, text, getPackageName(), "夜序")) {
            lastTamperActionAt = now;
            android.util.Log.w("NightOrder", "EVENT=ANTI_TAMPER_BLOCK pkg=" + pkg + " cls=" + cls);
            try { performGlobalAction(GLOBAL_ACTION_BACK); } catch (Throwable ignored) {}
            LockService.forceRelockFromTamper(this);
        }
    }

    private String collectVisibleText(AccessibilityEvent event) {
        StringBuilder sb = new StringBuilder();
        try {
            if (event.getText() != null) {
                for (CharSequence cs : event.getText()) {
                    if (cs != null) sb.append(cs).append(' ');
                }
            }
            if (event.getContentDescription() != null) {
                sb.append(event.getContentDescription()).append(' ');
            }
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                try {
                    int[] budget = {36};
                    walkNode(root, 0, budget, sb);
                } finally {
                    try { root.recycle(); } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {}
        return sb.toString();
    }

    private void walkNode(AccessibilityNodeInfo node, int depth, int[] budget, StringBuilder sb) {
        if (node == null || depth > 5 || budget[0] <= 0) return;
        budget[0]--;
        CharSequence t = node.getText();
        if (t != null && t.length() > 0 && t.length() <= 60) {
            sb.append(t).append(' ');
        }
        CharSequence cd = node.getContentDescription();
        if (cd != null && cd.length() > 0 && cd.length() <= 60) {
            sb.append(cd).append(' ');
        }
        int n = Math.min(node.getChildCount(), 12);
        for (int i = 0; i < n && budget[0] > 0; i++) {
            AccessibilityNodeInfo ch = node.getChild(i);
            if (ch != null) {
                walkNode(ch, depth + 1, budget, sb);
                try { ch.recycle(); } catch (Throwable ignored) {}
            }
        }
    }

    /** 每 10 秒检查一次是否已进入/离开入眠窗口，补齐 ColorOS 后台闹钟延迟触发场景。 */
    private void maybeReconcilePlanOnEvent() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastPlanCheckAt < 10_000L) return;
        lastPlanCheckAt = now;
        try {
            if (!cn.deepseek.rumian.core.PlanEngine.isEnabled(this)) return;
            if (RecoveryManager.isRecoveryInProgress(this)) return;
            boolean inWin = Prefs.inWindowNow(this);
            boolean autoOn = Prefs.overlay(this) || Prefs.strict(this);
            boolean needEnter = autoOn && inWin && !LockService.isFormalLockedNow()
                    && !Prefs.isTempPassActive(this)
                    && System.currentTimeMillis() >= Prefs.bypassUntil(this)
                    && !cn.deepseek.rumian.core.PlanSuppressionStore.isSuppressed(
                    this, Prefs.targetNightDate(this));
            boolean needExit = !inWin && LockService.isPlanOverlayActive();
            if (!needEnter && !needExit) return;
            final String trig = needEnter ? "A11Y_WINDOW_ENTER" : "A11Y_WINDOW_EXIT";
            final Context app = getApplicationContext();
            bgExec.execute(() -> {
                try {
                    cn.deepseek.rumian.core.PlanEngine.reconcile(app, trig);
                } catch (Throwable ignored) {}
            });
        } catch (Throwable ignored) {}
    }

    @Override public void onInterrupt() {}

    @Override public boolean onUnbind(android.content.Intent intent) {
        connected = false;
        if (INSTANCE == this) INSTANCE = null;
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        connected = false;
        if (INSTANCE == this) INSTANCE = null;
        try {
            if (isFormalLockActive() || cn.deepseek.rumian.core.A11yKeeper.hasWriteSecureSettings(this)) {
                android.util.Log.w("NightOrder", "EVENT=A11Y_DESTROYED_SCHEDULE_HEAL");
                Schedule.scheduleFastRespawn(getApplicationContext(), 1500L);
            }
        } catch (Throwable ignored) {}
        bgExec.shutdownNow();
        super.onDestroy();
    }
}
