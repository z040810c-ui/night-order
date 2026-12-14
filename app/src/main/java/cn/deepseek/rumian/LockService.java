package cn.deepseek.rumian;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import cn.deepseek.rumian.ui.AuroraView;
import cn.deepseek.rumian.ui.GlowCard;
import cn.deepseek.rumian.ui.ShimmerText;
import cn.deepseek.rumian.ui.UiKit;

public class LockService extends Service {

    public static final String CHANNEL = "rumian_lock";
    /** 白名单启动过渡放行窗口；Launcher 不受该窗口影响。 */
    public static final long WHITELIST_LAUNCH_GRACE_MS = 8000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private final AtomicBoolean fgInFlight = new AtomicBoolean(false);

    private WindowManager wm;
    private View overlay;
    private WindowManager.LayoutParams lp;
    private boolean overlayAttached = false;
    private boolean overlayShown = false;
    /** 白名单应用期间保留窗口但透明/不拦截触摸，避免回桌面时重新 addView 露出桌面。 */
    private boolean overlaySuspended = false;
    // 阶段二 M0：PLAN 锁面归属（与阶段一手动/窗口遮罩区分）
    private volatile boolean planOverlayActive = false;
    private volatile String planOperationId = null;
    private volatile int planAuthEpoch = -1;

    // ---- 证据模型 E2/E3 对外状态（阶段 1 步骤 2）----
    private static volatile LockService INSTANCE = null;
    private static volatile boolean unlockInProgress = false;
    public static volatile long lastTickTs = 0L;
    public static volatile long lastRemoveOkTs = 0L;
    public static volatile String lastOverlayError = null;
    public static volatile String lastStartError = null;

    public static void setUnlockInProgress(boolean v) { unlockInProgress = v; }

    public static boolean isServiceAlive() { return INSTANCE != null; }
    public static boolean isPlanOverlayActive() { return INSTANCE != null && INSTANCE.planOverlayActive; }
    public static boolean isOverlayAttached() { return INSTANCE != null && INSTANCE.overlayAttached; }
    public static boolean isOverlayShown() { return INSTANCE != null && INSTANCE.overlayShown; }
    public static long heartbeatAgeMs() {
        long t = lastTickTs;
        return t <= 0 ? Long.MAX_VALUE : (System.currentTimeMillis() - t);
    }
    public static long lastRemoveOk() { return lastRemoveOkTs; }
    public static String overlayError() { return lastOverlayError; }
    public static String startError() { return lastStartError; }

    /** 同步撤遮罩并验证；返回 true 表示已确认不再 attach。供 LockManager/Recovery 调用。 */
    public static boolean hideOverlaySync(long timeoutMs) {
        final LockService svc = INSTANCE;
        if (svc == null) return true;                 // 服务不在：窗口不可能存在
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            svc.hideOverlay();
            return !svc.overlayAttached;
        }
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        final boolean[] ok = {false};
        svc.handler.post(() -> {
            try {
                svc.hideOverlay();
                ok[0] = !svc.overlayAttached;
            } finally {
                latch.countDown();
            }
        });
        try { latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS); }
        catch (InterruptedException ignored) {}
        return ok[0];
    }
    private int allowedTicks = 0;
    private TextView remainView;
    private LinearLayout codeBox;
    private int whiteHash = 0;

    private final cn.deepseek.rumian.logic.WhitelistQuota whitelistQuota =
            new cn.deepseek.rumian.logic.WhitelistQuota();
    private final java.util.Map<String, TextView> whiteQuotaViews = new java.util.HashMap<>();
    private long lastWhiteTrackTs = 0L;
    private long lastQuotaToastTs = 0L;
    private boolean lastWidgetActive = false;
    private boolean lastNotifTempPass = false;

    private LinearLayout breathPanel;
    private View breathOrb;
    private TextView breathPhaseView;
    private TextView breathToggleBtn;
    private boolean breathRunning = false;
    private long breathEndAt = 0L;
    private android.animation.ValueAnimator breathAnim;

    // v2.5.0 精密月相指针表盘 + 丝滑入夜动画 + 白噪音交互声景抽屉与触感反馈
    private cn.deepseek.rumian.audio.SleepNoiseController sleepNoise;
    private LinearLayout overlayContentCol, topMetaRow, ritualsCardView, noisePickerRow, noiseSubRow, whiteSectionView, toolsRowView, dangerWrapView;
    private cn.deepseek.rumian.ui.LockMoonDialView moonDialView;
    private cn.deepseek.rumian.ui.MiniWaveView noiseWaveView;
    private View noiseChevronView;
    private TextView topMetaView, minimalHintView;
    private TextView noisePresetView, noiseSubLabelView, noiseToggleBtn, noiseTimerBtn;
    private final java.util.Map<cn.deepseek.rumian.audio.SleepNoiseDsp.Preset, TextView> noisePresetChips = new java.util.LinkedHashMap<>();
    private boolean noisePickerExpanded = false;
    private long noiseFeedbackUntilEl = 0L;
    private String noiseFeedbackText = null;
    private Boolean lastNoiseUiPlaying = null;
    private boolean hasWhitelistApps = false;
    private View overlayScrimView;
    private int currentScrimColor = 0x2203050A;
    private android.animation.ValueAnimator scrimColorAnim;
    private boolean minimalClockMode = false;
    private volatile int cachedStreakDays = 0;
    private long lastAlarmFetchAt = 0L;
    private String cachedNextAlarmText = null;
    private long manualSessionStartTs = 0L;

    public static boolean isFormalLockedNow() {
        LockService svc = INSTANCE;
        return svc != null && svc.formalLockNow && svc.activeNow;
    }

    public static final class NoiseUiState {
        public final cn.deepseek.rumian.audio.SleepNoiseDsp.Preset preset;
        public final boolean playing;
        public final String timerLabel;
        public NoiseUiState(cn.deepseek.rumian.audio.SleepNoiseDsp.Preset preset, boolean playing, String timerLabel) {
            this.preset = preset;
            this.playing = playing;
            this.timerLabel = timerLabel;
        }
    }

    public interface NoiseObserver {
        void onNoiseChanged(NoiseUiState s);
    }

    private static final java.util.Set<NoiseObserver> NOISE_OBSERVERS =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    public static void registerNoiseObserver(NoiseObserver obs) {
        if (obs != null) NOISE_OBSERVERS.add(obs);
    }

    public static void unregisterNoiseObserver(NoiseObserver obs) {
        if (obs != null) NOISE_OBSERVERS.remove(obs);
    }

    public static NoiseUiState getNoiseUiState() {
        LockService svc = INSTANCE;
        if (svc != null && svc.sleepNoise != null) {
            return new NoiseUiState(svc.sleepNoise.getPreset(), svc.sleepNoise.isPlaying(), svc.sleepNoise.getTimerLabel());
        }
        return new NoiseUiState(cn.deepseek.rumian.audio.SleepNoiseDsp.Preset.RAIN, false, "手表托管");
    }

    private static void dispatchNoiseObservers(NoiseUiState st) {
        java.util.List<NoiseObserver> copy;
        synchronized (NOISE_OBSERVERS) {
            copy = new java.util.ArrayList<>(NOISE_OBSERVERS);
        }
        for (NoiseObserver o : copy) {
            try { o.onNoiseChanged(st); } catch (Throwable ignored) {}
        }
    }

    public static void companionToggleNoise(Context c) {
        LockService svc = INSTANCE;
        if (svc == null) { start(c); return; }
        svc.handler.post(() -> {
            if (svc.sleepNoise != null) svc.sleepNoise.toggle();
        });
    }

    public static void companionSelectPreset(Context c, cn.deepseek.rumian.audio.SleepNoiseDsp.Preset preset) {
        LockService svc = INSTANCE;
        if (svc == null || preset == null) return;
        svc.handler.post(() -> {
            if (svc.sleepNoise != null) svc.sleepNoise.selectPreset(preset, true);
        });
    }

    public static void companionCycleTimer(Context c) {
        LockService svc = INSTANCE;
        if (svc == null) return;
        svc.handler.post(() -> {
            if (svc.sleepNoise != null) svc.sleepNoise.cycleTimer();
        });
    }

    public static String companionTopMetaText() {
        LockService svc = INSTANCE;
        if (svc == null) return "夜序 · 入眠守护";
        return svc.buildTopMetaString();
    }

    public static String companionRemainText(Context c) {
        long now = System.currentTimeMillis();
        LockService svc = INSTANCE;
        long startTs = svc != null ? svc.manualSessionStartTs : 0L;
        return computeRemainTextStatic(c, now);
    }

    public static float companionProgressRatio(Context c) {
        long now = System.currentTimeMillis();
        LockService svc = INSTANCE;
        long startTs = svc != null ? svc.manualSessionStartTs : 0L;
        return computeProgressRatioStatic(c, now, startTs);
    }

    public static void forceRelockFromTamper(Context c) {
        forceRelockFromTamper(c, "锁机期间禁止修改保护设置");
    }

    public static void forceRelockFromTamper(Context c, String toastMsg) {
        LockService svc = INSTANCE;
        if (svc == null) {
            start(c);
            return;
        }
        final String msg = (toastMsg == null || toastMsg.isEmpty())
                ? "锁机期间禁止修改保护设置" : toastMsg;
        svc.handler.post(() -> {
            cn.deepseek.rumian.core.SystemEntryManager.onEmergencyRecovery(svc);
            svc.suppressUntil = 0L;
            if (svc.activeNow) svc.showOverlay();
            Toast.makeText(svc, msg, Toast.LENGTH_SHORT).show();
        });
    }

    private boolean shouldAutoRespawn() {
        if (unlockInProgress) return false;
        if (cn.deepseek.rumian.core.RecoveryManager.isRecoveryInProgress(this)) return false;
        if (System.currentTimeMillis() < Prefs.bypassUntil(this)) return false;
        if (Prefs.sandboxUntil(this) > System.currentTimeMillis()) return true;
        if (Prefs.manualActive(this)) return true;
        boolean autoOn = Prefs.overlay(this) || Prefs.strict(this);
        return autoOn && Prefs.inWindowNow(this)
                && !cn.deepseek.rumian.core.PlanSuppressionStore.isSuppressed(
                        this, Prefs.targetNightDate(this));
    }

    private volatile String fgPkg = null;
    private volatile boolean fgReady = false;
    private android.content.BroadcastReceiver screenReceiver = null;
    private boolean strictRunning = false;
    private boolean ticking = false;
    private boolean sandboxNow = false;
    private boolean formalLockNow = false;
    private boolean activeNow = false;
    private long suppressUntil = 0;
    private long allowedSince = 0;
    private long shownAt = 0;
    private boolean dndOn = false;
    private int dndPrev = -1;
    public static boolean isInWhitelistGrace() {
        LockService svc = INSTANCE;
        return svc != null && System.currentTimeMillis() < svc.suppressUntil;
    }

    private volatile long overlayLostFocusAt = 0L;
    private long lastReattachAt = 0L;
    private final Runnable reattachOverlayTask = () -> {
        if (!overlayAttached || overlaySuspended || !activeNow) return;
        if (ForegroundApp.isEmergencyVisible() || isKeyguardLocked()) return;
        long nowEl = android.os.SystemClock.elapsedRealtime();
        if (nowEl - lastReattachAt < 600L) return;
        lastReattachAt = nowEl;
        android.util.Log.i("NightOrder", "EVENT=OVERLAY_REATTACH_FRESH");
        swapOverlayAtomically();
    };

    private void swapOverlayAtomically() {
        if (cn.deepseek.rumian.core.RecoveryManager.isRecoveryInProgress(this)) return;
        if (!Settings.canDrawOverlays(this)) return;
        stopBreathingGuide();
        final View oldOverlay = overlayAttached ? overlay : null;
        whiteQuotaViews.clear();
        overlay = null;
        moonDialView = null;
        lastNoiseUiPlaying = null;
        noiseChevronView = null;
        remainView = null;
        codeBox = null;
        breathPanel = null;
        breathOrb = null;
        breathPhaseView = null;
        breathToggleBtn = null;
        buildOverlay();
        updateOverlayText();
        WindowManager.LayoutParams nextLp = baseParams();
        nextLp.alpha = 1f;
        try {
            wm.addView(overlay, nextLp);
            lp = nextLp;
            overlayAttached = true;
            overlaySuspended = false;
            overlayShown = true;
            overlayLostFocusAt = 0L;
            if (oldOverlay != null) {
                handler.postDelayed(() -> {
                    try { wm.removeView(oldOverlay); } catch (Throwable ignored) {}
                }, 80L);
            }
        } catch (Throwable t) {
            lastOverlayError = "swap: " + t;
            overlay = oldOverlay;
            overlayAttached = oldOverlay != null;
        }
    }

    private void scheduleReattachOverlayFresh(String reason) {
        android.util.Log.i("NightOrder", "EVENT=OVERLAY_REATTACH_SCHEDULED reason=" + reason);
        handler.removeCallbacks(reattachOverlayTask);
        handler.postDelayed(reattachOverlayTask, 150L);
    }

    private boolean isKeyguardLocked() {
        try {
            android.app.KeyguardManager km =
                    (android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            return km != null && km.isKeyguardLocked();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 提前结束临时放行并立即恢复锁面。 */
    public static void endTempPassAndRelock(Context c) {
        Prefs.endTempPassNow(c);
        LockService svc = INSTANCE;
        if (svc == null) {
            LockBaseActivity.start(c);
            start(c);
            return;
        }
        svc.handler.post(() -> {
            svc.suppressUntil = 0L;
            svc.allowedTicks = 0;
            boolean want = Prefs.overlay(svc) || Prefs.strict(svc);
            boolean planEngine = cn.deepseek.rumian.core.PlanEngine.isEnabled(svc);
            boolean inWindow = !planEngine && Prefs.inWindowNow(svc);
            boolean manual = cn.deepseek.rumian.core.ManualLock.isActive(svc);
            boolean formalLock = manual || (want && inWindow) || svc.planOverlayActive;
            boolean stillBypass = System.currentTimeMillis() < Prefs.bypassUntil(svc);
            if (formalLock && !stillBypass && Settings.canDrawOverlays(svc)) {
                svc.activeNow = true;
                svc.fgReady = true;
                LockBaseActivity.start(svc);
                svc.showOverlay();
                svc.shownAt = System.currentTimeMillis();
            }
            svc.handler.removeCallbacks(svc.tick);
            svc.handler.post(svc.tick);
        });
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            lastTickTs = System.currentTimeMillis();
            boolean active = false;
            try {
                active = tickLight();
            } catch (Throwable ignored) {}
            long delay = active
                    ? (overlaySuspended ? 120 : (ForegroundApp.rootOnly(LockService.this) ? 520 : 260))
                    : (Prefs.isTempPassActive(LockService.this) ? 500 : 1200);
            handler.postDelayed(this, delay);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        INSTANCE = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        createChannel();
        sleepNoise = new cn.deepseek.rumian.audio.SleepNoiseController(this, () -> {
            updateNoiseViews();
            dispatchNoiseObservers(getNoiseUiState());
        });
        refreshStreakAsync();
        // 旋转/分屏等配置变化：按新几何重建遮罩，避免旧窗口尺寸盖不满
        registerComponentCallbacks(new android.content.ComponentCallbacks() {
            @Override public void onConfigurationChanged(android.content.res.Configuration newConfig) {
                handler.post(() -> {
                    if (!overlayAttached) return;
                    boolean wasSuspended = overlaySuspended;
                    discardOverlay();
                    if (activeNow && !wasSuspended) showOverlay();
                });
            }
            @Override public void onLowMemory() {}
        });
        fgCallback = () -> {
            if (!activeNow) return;
            try {
                String p = ForegroundApp.get(this);
                if (p != null) fgPkg = p;
                fgReady = true;
                applyFg();
            } catch (Throwable ignored) {}
        };
        screenReceiver = new android.content.BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                String act = intent == null ? null : intent.getAction();
                if (Intent.ACTION_SCREEN_OFF.equals(act)) {
                    handler.post(() -> {
                        stopBreathingGuide();
                        discardOverlay();
                        if (activeNow && Prefs.coverKeyguard(LockService.this)
                                && !cn.deepseek.rumian.core.RecoveryManager.isRecoveryInProgress(LockService.this)) {
                            cn.deepseek.rumian.KeyguardLockActivity.launchSilent(LockService.this);
                        }
                    });
                    return;
                }
                if (Intent.ACTION_CLOSE_SYSTEM_DIALOGS.equals(act)) {
                    String reason = intent.getStringExtra("reason");
                    if ("globalactions".equals(reason) || "dream".equals(reason)) {
                        handler.post(() -> {
                            if (overlayAttached && !overlaySuspended && activeNow) {
                                scheduleReattachOverlayFresh("CLOSE_" + reason);
                            }
                        });
                    }
                    return;
                }
                if (Intent.ACTION_USER_PRESENT.equals(act)) {
                    cn.deepseek.rumian.KeyguardLockActivity.finishCurrent();
                    handler.post(() -> {
                        if (overlayAttached) discardOverlay();
                        handler.removeCallbacks(tick);
                        handler.post(tick);
                    });
                    return;
                }
                if (Intent.ACTION_SCREEN_ON.equals(act)
                        && activeNow
                        && Prefs.coverKeyguard(LockService.this)
                        && isKeyguardLocked()
                        && !cn.deepseek.rumian.KeyguardLockActivity.isVisible()
                        && !cn.deepseek.rumian.core.RecoveryManager.isRecoveryInProgress(LockService.this)) {
                    cn.deepseek.rumian.KeyguardLockActivity.launchSilent(LockService.this);
                }
                handler.removeCallbacks(tick);
                handler.post(tick);
                if (planOverlayActive && !Prefs.inWindowNow(LockService.this)) {
                    exec.execute(() -> {
                        try {
                            cn.deepseek.rumian.core.PlanEngine.reconcile(
                                    getApplicationContext(), "SCREEN_ON_WAKE");
                        } catch (Throwable ignored) {}
                    });
                }
            }
        };
        android.content.IntentFilter sf = new android.content.IntentFilter();
        sf.addAction(Intent.ACTION_SCREEN_ON);
        sf.addAction(Intent.ACTION_SCREEN_OFF);
        sf.addAction(Intent.ACTION_USER_PRESENT);
        sf.addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenReceiver, sf, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(screenReceiver, sf);
            }
        } catch (Throwable ignored) {}
    }

    private static volatile Runnable fgCallback = null;

    /** 无障碍服务发现窗口变化时调用，锁页可以立刻出现。 */
    public static void notifyFgChanged() {
        Runnable r = fgCallback;
        if (r != null) new Handler(Looper.getMainLooper()).post(r);
    }

    /**
     * 锁屏页（ManualLockActivity）点击白名单后调用：短暂放行 3s，
     * 与 Overlay 白名单格子（addAppCell）行为一致，避免前台识别过渡期
     * 把自身/未知前台判为 BLOCK 而弹回遮罩锁屏（问题 C 的第二种锁屏）。
     * 服务不在（兜底锁屏模式）时无遮罩可弹，无需处理。
     */
    public static void noteWhitelistLaunch(Context c) {
        LockService svc = INSTANCE;
        if (svc == null) return;
        svc.handler.post(() -> svc.suppressUntil =
                System.currentTimeMillis() + WHITELIST_LAUNCH_GRACE_MS);
    }

    /** A+ 任务锚点回到前台：立即让 Overlay 接管，不做 Activity bringToFront。 */
    public static void noteAnchorResumed() {
        LockService svc = INSTANCE;
        if (svc == null) return;
        svc.handler.post(() -> {
            if (svc.activeNow) {
                svc.fgReady = true;
                svc.applyFg();
            }
        });
    }

    /** 用户在强制解锁页点击「取消 / 返回锁屏」时立即清掉短暂抑制并恢复锁面与锚点。 */
    public static void restoreLockAfterUnlockCancel() {
        LockService svc = INSTANCE;
        if (svc == null) return;
        svc.handler.post(() -> {
            svc.suppressUntil = 0L;
            if (svc.activeNow) {
                LockBaseActivity.start(svc);
                svc.fgReady = true;
                svc.showOverlay();
                svc.shownAt = System.currentTimeMillis();
                svc.allowedTicks = 0;
            }
        });
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        startForegroundSafe();
        cn.deepseek.rumian.core.A11yKeeper.ensureAliveAsync(this, "LOCK_START");
        if (intent != null && intent.getAction() != null && sleepNoise != null) {
            String na = intent.getAction();
            if (cn.deepseek.rumian.audio.SleepNoiseController.ACTION_TOGGLE.equals(na)) {
                sleepNoise.toggle();
                return START_STICKY;
            } else if (cn.deepseek.rumian.audio.SleepNoiseController.ACTION_NEXT.equals(na)) {
                sleepNoise.nextPreset();
                return START_STICKY;
            } else if (cn.deepseek.rumian.audio.SleepNoiseController.ACTION_PREV.equals(na)) {
                sleepNoise.prevPreset();
                return START_STICKY;
            } else if (cn.deepseek.rumian.audio.SleepNoiseController.ACTION_STOP.equals(na)) {
                sleepNoise.stopAll();
                return START_STICKY;
            }
        }
        if (!ticking) { ticking = true; handler.post(tick); }
        // 阶段二 M0：PLAN 启动必须经过 PlanLockCoordinator；Service 在创建锁面前再次核验。
        if (intent != null && cn.deepseek.rumian.core.PlanLockCoordinator.ACTION_PLAN_START
                .equals(intent.getAction())) {
            try {
                if (cn.deepseek.rumian.core.PlanLockCoordinator.verifyForSurface(this, intent)) {
                    activatePlanSurface(intent);
                } else {
                    android.util.Log.w("NightOrder", "EVENT=PLAN_SURFACE_REJECTED reason=AUTH");
                    stopPlanOnlyIfIdle();
                }
            } catch (Throwable t) {
                android.util.Log.e("NightOrder", "plan surface failed", t);
            }
        } else if (intent != null && cn.deepseek.rumian.core.PlanLockCoordinator.ACTION_PLAN_RESUME
                .equals(intent.getAction())) {
            try {
                if (cn.deepseek.rumian.core.PlanLockCoordinator.verifyResume(this, intent)) {
                    activatePlanSurface(intent);
                } else {
                    android.util.Log.w("NightOrder", "EVENT=PLAN_RESUME_REJECTED");
                }
            } catch (Throwable t) {
                android.util.Log.e("NightOrder", "plan resume failed", t);
            }
        }
        try {
            Schedule.schedule(this);
            Schedule.scheduleKeepAlive(this);
        } catch (Throwable t) {
            android.util.Log.e("rumian", "schedule failed", t);
        }
        return START_STICKY;
    }

    private void activatePlanSurface(Intent intent) {
        String op = intent.getStringExtra(cn.deepseek.rumian.core.PlanLockCoordinator.EXTRA_OPERATION);
        int epoch = intent.getIntExtra(cn.deepseek.rumian.core.PlanLockCoordinator.EXTRA_AUTH_EPOCH, -1);
        if (op == null) return;
        planOperationId = op;
        planAuthEpoch = epoch;
        planOverlayActive = true;
        boolean suppressedByUser = Prefs.isTempPassActive(this)
                || System.currentTimeMillis() < Prefs.bypassUntil(this);
        if (!suppressedByUser) {
            if (overlay == null) buildOverlay();
            if (!overlayAttached) showOverlay();
            overlayShown = true;
            cn.deepseek.rumian.LockBaseActivity.start(this);
        }
        android.util.Log.i("NightOrder", "EVENT=PLAN_SURFACE_CREATED op=" + op + " epoch=" + epoch
                + " suppressedByUser=" + suppressedByUser);
        cn.deepseek.rumian.core.PlanLockCoordinator.onSurfaceCreated(this, intent);
    }

    /** 撤销 PLAN 锁面：只撤 PLAN，不影响手动锁会话/页面。 */
    public static void revokePlanLock(Context c, String operationId, String reason) {
        LockService svc = INSTANCE;
        if (svc == null) return;
        svc.handler.post(() -> {
            try {
                if (!svc.planOverlayActive) return;
                if (operationId != null && svc.planOperationId != null
                        && !operationId.equals(svc.planOperationId)) return;
                svc.planOverlayActive = false;
                svc.planOperationId = null;
                svc.planAuthEpoch = -1;
                svc.hideOverlay();
                if (!Prefs.manualActive(svc) && !svc.planOverlayActive) {
                    cn.deepseek.rumian.LockBaseActivity.finishCurrent();
                }
                android.util.Log.i("NightOrder", "EVENT=PLAN_SURFACE_REVOKED reason=" + reason);
            } catch (Throwable ignored) {}
        });
    }

    private void stopPlanOnlyIfIdle() {
        if (planOverlayActive) return;
        if (Prefs.manualActive(this)) return;
        if (Prefs.inWindowNow(this)) return;
        stopSelf();
    }

    public static boolean startPlannedLock(Context c, String operationId, int authEpoch,
                                           String eventKey, String claimToken, int fencingToken,
                                           long planId, String sleepDate) {
        Intent i = new Intent(c, LockService.class);
        i.setAction(cn.deepseek.rumian.core.PlanLockCoordinator.ACTION_PLAN_START);
        i.putExtra(cn.deepseek.rumian.core.PlanLockCoordinator.EXTRA_OPERATION, operationId);
        i.putExtra(cn.deepseek.rumian.core.PlanLockCoordinator.EXTRA_AUTH_EPOCH, authEpoch);
        i.putExtra(cn.deepseek.rumian.core.PlanLockCoordinator.EXTRA_EVENT_KEY, eventKey);
        i.putExtra(cn.deepseek.rumian.core.PlanLockCoordinator.EXTRA_CLAIM, claimToken);
        i.putExtra(cn.deepseek.rumian.core.PlanLockCoordinator.EXTRA_FENCING, fencingToken);
        i.putExtra(cn.deepseek.rumian.core.PlanLockCoordinator.EXTRA_PLAN_ID, planId);
        i.putExtra(cn.deepseek.rumian.core.PlanLockCoordinator.EXTRA_SLEEP_DATE, sleepDate);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
            return true;
        } catch (Throwable t) {
            android.util.Log.e("NightOrder", "startPlannedLock failed", t);
            return false;
        }
    }

    /** 进程重启/服务被杀后，用同一个 ACTIVE operation 恢复 PLAN 锁面（不新建 session）。 */
    public static boolean startPlannedResume(Context c, String operationId, int authEpoch,
                                             long planId, String sleepDate) {
        Intent i = new Intent(c, LockService.class);
        i.setAction(cn.deepseek.rumian.core.PlanLockCoordinator.ACTION_PLAN_RESUME);
        i.putExtra(cn.deepseek.rumian.core.PlanLockCoordinator.EXTRA_OPERATION, operationId);
        i.putExtra(cn.deepseek.rumian.core.PlanLockCoordinator.EXTRA_AUTH_EPOCH, authEpoch);
        i.putExtra(cn.deepseek.rumian.core.PlanLockCoordinator.EXTRA_PLAN_ID, planId);
        i.putExtra(cn.deepseek.rumian.core.PlanLockCoordinator.EXTRA_SLEEP_DATE, sleepDate);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
            return true;
        } catch (Throwable t) {
            android.util.Log.e("NightOrder", "startPlannedResume failed", t);
            return false;
        }
    }

    private void startForegroundSafe() {
        try {
            Notification.Builder b = new Notification.Builder(this, CHANNEL);
            PendingIntent pi = PendingIntent.getActivity(this, 0,
                    new Intent(this, MainActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            b.setContentTitle("入眠锁运行中")
                    .setContentText(Prefs.fmt(Prefs.startMin(this)) + " – " + Prefs.fmt(Prefs.endMin(this)))
                    .setSmallIcon(R.drawable.ic_stat_night_order)
                    .setContentIntent(pi)
                    .setOngoing(true);
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(1, b.build(),
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(1, b.build());
            }
        } catch (Throwable t) {
            android.util.Log.e("rumian", "startForeground failed", t);
            try {
                Notification.Builder b2 = new Notification.Builder(this, CHANNEL);
                b2.setContentTitle("入眠锁运行中")
                        .setSmallIcon(R.drawable.ic_stat_night_order)
                        .setOngoing(true);
                startForeground(1, b2.build());
            } catch (Throwable t2) {
                android.util.Log.e("rumian", "fallback startForeground failed", t2);
            }
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL, "入眠锁", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private void updateForegroundNotification(boolean tempPass) {
        if (tempPass == lastNotifTempPass) return;
        lastNotifTempPass = tempPass;
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm == null) return;
            Notification.Builder b = new Notification.Builder(this, CHANNEL);
            PendingIntent pi = PendingIntent.getActivity(this, 0,
                    new Intent(this, MainActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            if (tempPass) {
                long until = Prefs.tempPassUntil(this);
                String msg;
                if (until > 0L) {
                    java.util.Calendar cal = java.util.Calendar.getInstance();
                    cal.setTimeInMillis(until);
                    String untilStr = String.format(java.util.Locale.US, "%02d:%02d",
                            cal.get(java.util.Calendar.HOUR_OF_DAY),
                            cal.get(java.util.Calendar.MINUTE));
                    msg = "夜间临时放行期间，将于 " + untilStr + " 自动恢复入眠守护";
                } else {
                    msg = "夜间临时放行期间，倒计时结束后将恢复入眠守护";
                }
                b.setContentTitle("临时放行中 · 到点自动复锁")
                        .setContentText(msg);
            } else {
                b.setContentTitle("入眠锁运行中")
                        .setContentText(Prefs.fmt(Prefs.startMin(this)) + " – " + Prefs.fmt(Prefs.endMin(this)));
            }
            b.setSmallIcon(R.drawable.ic_stat_night_order)
                    .setContentIntent(pi)
                    .setOngoing(true);
            nm.notify(1, b.build());
        } catch (Throwable ignored) {}
    }

    /** @return 当前是否处于锁定状态（用于决定轮询频率）。 */
    private boolean tickLight() {
        long now = System.currentTimeMillis();
        // v4 §8.2：恢复进行中禁止创建/保留锁定遮罩
        if (cn.deepseek.rumian.core.RecoveryManager.isRecoveryInProgress(this)) {
            activeNow = false;
            if (sleepNoise != null) sleepNoise.stopAll();
            discardOverlay();
            applyDnd(false);
            return false;
        }
        // T4 事务撤遮罩与结算期间暂停接管，避免 tickLight 在 T4.3-T4.5 空档抢盖遮罩导致回滚
        if (unlockInProgress) {
            activeNow = false;
            return false;
        }
        boolean want = Prefs.overlay(this) || Prefs.strict(this);
        // M1：计划引擎开启后，时间窗口锁由 PlanEngine 协调；阶段一窗口判定关闭，避免绕过授权。
        boolean planEngine = cn.deepseek.rumian.core.PlanEngine.isEnabled(this);
        boolean inWindow = planEngine ? false : Prefs.inWindowNow(this);
        // 手动锁定剩余由生命周期统一裁决（同实例 elapsed / 重启用墙钟+saved）
        boolean manual = cn.deepseek.rumian.core.ManualLock.isActive(this);
        cn.deepseek.rumian.core.ManualLock.persistIfDue(this);
        sandboxNow = Prefs.sandboxUntil(this) > now;
        formalLockNow = manual || (want && inWindow) || planOverlayActive;
        boolean active = formalLockNow || sandboxNow;
        boolean tempPass = Prefs.isTempPassActive(this);
        boolean bypass = (now < Prefs.bypassUntil(this)) || tempPass;
        activeNow = active && !bypass;
        if (activeNow && !A11yService.isConnected()) {
            cn.deepseek.rumian.core.A11yKeeper.ensureAliveAsync(this, "LOCK_TICK");
        }
        boolean tempPassEnded = lastNotifTempPass && !(tempPass && formalLockNow) && activeNow;
        updateForegroundNotification(tempPass && formalLockNow);
        if (activeNow != lastWidgetActive) {
            lastWidgetActive = activeNow;
            NightOrderWidgetProvider.requestUpdate(this);
        }

        boolean strictWanted = Prefs.strict(this) && (manual || inWindow) && !bypass;
        if (strictWanted && !strictRunning) startStrict();
        if (strictRunning && !strictWanted) stopStrict();
        if (strictRunning) watchdog(now);

        if (!activeNow) {
            manualSessionStartTs = 0L;
            whitelistQuota.reset();
            lastWhiteTrackTs = 0L;
            stopBreathingGuide();
            if (sleepNoise != null) sleepNoise.stopAll();
            LockBaseActivity.finishCurrent();
            cn.deepseek.rumian.KeyguardLockActivity.finishCurrent();
            discardOverlay();
            applyDnd(false);
            return false;
        }
        if (manualSessionStartTs == 0L) manualSessionStartTs = now;

        // 息屏或系统锁屏界面未解锁期间把遮罩撤掉，避免 Keyguard / 关机菜单下残留卡死触控通道
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if ((pm != null && !pm.isInteractive()) || isKeyguardLocked()) {
                lastWhiteTrackTs = 0L;
                stopBreathingGuide();
                cn.deepseek.rumian.core.ManualLock.persistNow(this);
                discardOverlay();
                return true;
            }
        } catch (Throwable ignored) {}

        applyDnd(Prefs.autoDnd(this));

        if (!Settings.canDrawOverlays(this)) return true;

        if (tempPassEnded && !overlayShown) {
            allowedTicks = 0;
            LockBaseActivity.start(this);
            showOverlay();
            shownAt = now;
        }

        if (fgInFlight.compareAndSet(false, true)) {
            exec.submit(() -> {
                try {
                    fgPkg = ForegroundApp.get(this);
                    fgReady = true;
                } catch (Throwable ignored) {
                } finally {
                    fgInFlight.set(false);
                }
            });
        }
        if (fgReady) applyFg();
        return true;
    }

    private void applyFg() {
        long now = System.currentTimeMillis();
        // 输入法窗口不是“离开白名单应用”：不能因为 IME 前台事件撤遮罩/弹锁页。
        if (Packages.isIme(this, fgPkg)) {
            android.util.Log.i("NightOrder", "EVENT=APPLY_FG_IME_IGNORED " + ForegroundApp.debug());
            return;
        }
        if (cn.deepseek.rumian.logic.BlockPolicy.isTransientSystemOverlay(fgPkg)
                && !LockBaseActivity.isResumed()) {
            android.util.Log.i("NightOrder", "EVENT=APPLY_FG_TRANSIENT_KEEP " + ForegroundApp.debug()
                    + " shown=" + overlayShown);
            return;
        }
        cn.deepseek.rumian.core.SystemEntryManager.onForeground(this, fgPkg);
        boolean self = fgPkg != null && getPackageName().equals(fgPkg);
        boolean transitioning = cn.deepseek.rumian.core.SystemEntryManager.isLaunching(this);
        if (formalLockNow && activeNow && !overlayShown && !transitioning && !self
                && fgPkg != null && Prefs.whitelist(this).contains(fgPkg)
                && !Packages.isAlwaysAllowed(this, fgPkg)
                && !cn.deepseek.rumian.core.SystemEntryManager.isAllowed(this, fgPkg)) {
            long step = lastWhiteTrackTs > 0 ? Math.max(0L, Math.min(5000L, now - lastWhiteTrackTs)) : 0L;
            whitelistQuota.addUsage(fgPkg, step);
            lastWhiteTrackTs = now;
        } else {
            lastWhiteTrackTs = 0L;
        }
        // Overlay 自身获得焦点时也会被某些 ROM 报成前台；不能因此把锁面 suspend。
        // self + Overlay 已显示 → 继续锁；ManualLockActivity 兜底时 emergency=true，不抢遮罩。
        boolean block = LockBaseActivity.isResumed()
                || (self && overlayShown && !ForegroundApp.isEmergencyVisible())
                || shouldBlock(fgPkg);
        android.util.Log.i("NightOrder", "EVENT=APPLY_FG " + ForegroundApp.debug()
                + " block=" + block + " shown=" + overlayShown + " attached=" + overlayAttached
                + " transitioning=" + transitioning
                + " entryState=" + cn.deepseek.rumian.core.SystemEntryManager.debugState(this));
        if (block) {
            allowedTicks = 0;
            showOverlay();
            shownAt = now;
        } else {
            allowedTicks++;
            // 入口启动过渡期：立即隐藏，避免目标 Activity 被锁屏页抢盖；其余仍用防抖
            if (transitioning) {
                hideOverlay();
            } else if (allowedTicks >= 3 && now - shownAt >= 700) {
                // 白名单应用：不要 removeView，保持一个透明不可触摸的窗口；
                // 回桌面时只需恢复 alpha/flags，避免 Launcher 先露出再等 addView。
                suspendOverlay();
            }
        }
    }

    private void watchdog(long now) {
        long startTs = Prefs.sp(this).getLong("strict_start_ts", 0);
        long limit = Prefs.maxHours(this) * 3600_000L;
        if (startTs > 0 && now - startTs > limit) {
            stopStrict();
            Prefs.setBypassUntil(this, now + 3 * 3600_000L);
        }
    }

    /**
     * 锁定时「只有白名单能打开」：统一经 BlockPolicy 判定。
     * 未知前台一律拦截；受控系统入口放行优先；必要系统组件/输入法/用户白名单按统一名单。
     */
    private boolean shouldBlock(String pkg) {
        // AUD-01：白名单点击的抑制窗口（suppressUntil，3s）不覆盖 Launcher——
        // 抑制期间按 HOME 回桌面仍走 LAUNCHER_RETURN 拦截，避免 3s 绕过窗口。
        if (System.currentTimeMillis() < suppressUntil && !Packages.isLauncher(this, pkg)) return false;
        if (ForegroundApp.isEmergencyVisible()) return false;
        // 入口启动过渡期（≤8s）：允许短暂放行，防止前台识别尚未更新时锁机页抢盖目标应用。
        // 问题 A：从系统入口返回桌面时前台仍处于过渡期，若一并放行，桌面会在过渡期内完全可操作
        // （最长 8s）。因此过渡期放行不覆盖 Launcher：回到桌面立即重新接管。
        if (cn.deepseek.rumian.core.SystemEntryManager.isLaunching(this)
                && !Packages.isLauncher(this, pkg)) {
            android.util.Log.i("NightOrder", "EVENT=SHOULD_BLOCK " + ForegroundApp.debug()
                    + " decision=ALLOW(ENTRY_TRANSITION)"
                    + " entryState=" + cn.deepseek.rumian.core.SystemEntryManager.debugState(this));
            return false;
        }
        if (sandboxNow && !formalLockNow) {
            return cn.deepseek.rumian.logic.BlockPolicy.shouldBlockSandbox(pkg, Prefs.sandboxPkg(this));
        }
        // SystemUI 通知栏/录屏浮窗/侧边栏等瞬态系统层展开期间：保持当前锁面状态，
        // 锁屏时下拉不撤锁；在白名单应用内弹通知/浮窗时绝不强行弹锁。
        if (cn.deepseek.rumian.logic.BlockPolicy.isTransientSystemOverlay(pkg)) {
            android.util.Log.i("NightOrder", "EVENT=SHOULD_BLOCK " + ForegroundApp.debug()
                    + " decision=" + (overlayShown ? "BLOCK" : "ALLOW")
                    + "(TRANSIENT_KEEP_STATE shown=" + overlayShown + ")");
            return overlayShown;
        }
        // ColorOS 分身/多用户/系统 Intent 选择器：用户必须能停留并选择，
        // 不能被锁面反复抢回；选择完成后回到锚点/目标应用，锁面由 A+ 锚点恢复。
        if (Packages.isChooser(this, pkg)) {
            android.util.Log.i("NightOrder", "EVENT=SHOULD_BLOCK " + ForegroundApp.debug()
                    + " decision=ALLOW(CLONE_CHOOSER)");
            return false;
        }
        // 桌面/最近任务手势回到 Launcher：必须重新接管，不能把 home 当作白名单/系统放行。
        // 注意：受控系统入口/必要系统包优先，避免 ColorOS Settings 等被误判为 Launcher。
        boolean entry = cn.deepseek.rumian.core.SystemEntryManager.isAllowed(this, pkg);
        boolean always = Packages.isAlwaysAllowed(this, pkg);
        if (!entry && !always && Packages.isLauncher(this, pkg)) {
            if (!Prefs.lockHome(this)) {
                android.util.Log.i("NightOrder", "EVENT=SHOULD_BLOCK " + ForegroundApp.debug()
                        + " decision=ALLOW(LAUNCHER_SETTING_OFF)");
                return false;
            }
            android.util.Log.i("NightOrder", "EVENT=SHOULD_BLOCK " + ForegroundApp.debug()
                    + " decision=BLOCK(LAUNCHER_RETURN)");
            return true;
        }
        boolean known = pkg != null && !pkg.isEmpty();
        boolean white = known && Prefs.whitelist(this).contains(pkg);
        if (formalLockNow && white && !always && !entry) {
            long limMs = Prefs.whiteLimitMin(this) * 60_000L;
            if (limMs > 0 && whitelistQuota.isExpired(pkg, limMs)) {
                android.util.Log.i("NightOrder", "EVENT=SHOULD_BLOCK " + ForegroundApp.debug()
                        + " decision=BLOCK(WHITELIST_TIME_EXPIRED)");
                long now = System.currentTimeMillis();
                if (now - lastQuotaToastTs > 4000L) {
                    lastQuotaToastTs = now;
                    handler.post(() -> Toast.makeText(this,
                            "该应用本次锁期限时已用完，早点休息", Toast.LENGTH_SHORT).show());
                }
                return true;
            }
        }
        // AUD-07：接通 BlockPolicy 的 SELF 分支——本应用前台精确放行
        // （emergency 全局兜底保留，覆盖恢复页等非本应用包名的自面前景）。
        boolean self = known && getPackageName().equals(pkg);
        cn.deepseek.rumian.logic.BlockPolicy.Decision d =
                cn.deepseek.rumian.logic.BlockPolicy.decide(self, known, entry, always, white);
        android.util.Log.i("NightOrder", "EVENT=SHOULD_BLOCK " + ForegroundApp.debug()
                + " entryAllowed=" + entry + " alwaysAllowed=" + always + " white=" + white
                + " decision=" + d);
        return d.block;
    }

    private void startStrict() {
        strictRunning = true;
        Prefs.sp(this).edit().putLong("strict_start_ts", System.currentTimeMillis()).apply();
        new Thread(() -> {
            int n = Strict.enable(this);
            if (n < 0) handler.post(() ->
                    Toast.makeText(this, "严格模式需要 root，已退回遮罩模式", Toast.LENGTH_LONG).show());
        }, "rumian-strict-enable").start();
    }

    private void stopStrict() {
        strictRunning = false;
        Prefs.sp(this).edit().remove("strict_start_ts").apply();
        new Thread(() -> Strict.disable(this), "rumian-strict-disable").start();
    }

    private void applyDnd(boolean want) {
        if (want == dndOn) return;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        try {
            if (want) {
                if (!nm.isNotificationPolicyAccessGranted()) return;
                dndPrev = nm.getCurrentInterruptionFilter();
                dndOn = true;
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY);
            } else {
                dndOn = false;
                int restore = dndPrev > 0 ? dndPrev : NotificationManager.INTERRUPTION_FILTER_ALL;
                nm.setInterruptionFilter(restore);
            }
        } catch (Exception ignored) {}
    }

    // ---------------- 锁屏遮罩 ----------------

    private void showOverlay() {
        if (cn.deepseek.rumian.core.RecoveryManager.isRecoveryInProgress(this)) {
            discardOverlay();
            return;
        }
        if (overlay == null) buildOverlay();
        refreshWhitelistIfChanged();
        updateOverlayText();
        final boolean fromSuspend = overlayAttached && overlaySuspended;
        final boolean shouldAnimate = !overlayAttached || overlaySuspended || !overlayShown;
        if (fromSuspend) {
            try {
                lp.alpha = 1f;
                lp.flags &= ~(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
                wm.updateViewLayout(overlay, lp);
                overlaySuspended = false;
                overlayShown = true;
                if (shouldAnimate) animateOverlayEnter(true);
                android.util.Log.i("NightOrder", "EVENT=OVERLAY_RESUME");
                return;
            } catch (Exception e) {
                lastOverlayError = "resume: " + e;
                hideOverlay();
            }
        }
        if (!overlayAttached) {
            lp = baseParams();
            lp.alpha = 1f;
            try {
                wm.addView(overlay, lp);
                overlayAttached = true;
                overlaySuspended = false;
                lastOverlayError = null;
                android.util.Log.i("NightOrder", "EVENT=OVERLAY_SHOW fg=" + fgPkg
                        + " entryState=" + cn.deepseek.rumian.core.SystemEntryManager.debugState(this));
            } catch (Exception e) {
                lastOverlayError = String.valueOf(e);
                android.util.Log.e("NightOrder", "EVENT=OVERLAY_SHOW_FAIL error=" + e);
                return;
            }
        }
        overlayShown = true;
        if (shouldAnimate) {
            animateOverlayEnter(false);
        } else if (overlay != null) {
            overlay.setAlpha(1f);
        }
        // AUD-03：单一锁面——Overlay 接管后回收兜底锁屏 Activity，
        // 避免双锁面共存与解锁/切换过渡闪烁。
        cn.deepseek.rumian.ManualLockActivity.finishCurrent();
    }

    private void animateOverlayEnter(boolean fromSuspend) {
        if (overlay == null) return;
        overlay.animate().cancel();
        overlay.setAlpha(0f);
        overlay.setScaleX(1f);
        overlay.setScaleY(1f);
        long fadeDur = fromSuspend ? 240L : 400L;
        overlay.animate()
                .alpha(1f)
                .setDuration(fadeDur)
                .setInterpolator(new android.view.animation.PathInterpolator(0.16f, 1f, 0.3f, 1f))
                .start();
        if (overlayContentCol != null) {
            overlayContentCol.animate().cancel();
            overlayContentCol.setAlpha(0f);
            overlayContentCol.setScaleX(0.96f);
            overlayContentCol.setScaleY(0.96f);
            overlayContentCol.setTranslationY(dp(16));
            long colDur = fromSuspend ? 280L : 460L;
            overlayContentCol.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(0f)
                    .setDuration(colDur)
                    .setInterpolator(new android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f))
                    .start();
        }
    }

    /** 白名单应用期间：窗口保留、透明、不可触摸，回锁机时可直接恢复。 */
    private void suspendOverlay() {
        if (overlay == null || !overlayAttached) return;
        if (overlaySuspended) return;
        try {
            lp.alpha = 0f;
            lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            wm.updateViewLayout(overlay, lp);
            overlaySuspended = true;
            overlayShown = false;
            android.util.Log.i("NightOrder", "EVENT=OVERLAY_SUSPEND");
        } catch (Exception e) {
            lastOverlayError = "suspend: " + e;
            hideOverlay();
        }
    }

    private void hideOverlayAnimated(final Runnable onDone) {
        if (overlay == null || !overlayAttached) {
            hideOverlay();
            if (onDone != null) onDone.run();
            return;
        }
        overlay.animate().cancel();
        overlay.animate()
                .alpha(0f)
                .scaleX(1.02f)
                .scaleY(1.02f)
                .setDuration(180L)
                .setInterpolator(new android.view.animation.AccelerateInterpolator(1.3f))
                .withEndAction(() -> {
                    hideOverlay();
                    if (onDone != null) onDone.run();
                })
                .start();
    }

    /** 隐藏时直接把窗口移除，避免残留半透明窗口盖在其他页面（比如解除锁定页）上。 */
    private void hideOverlay() {
        if (overlay != null) {
            overlay.animate().cancel();
            overlay.setScaleX(1f);
            overlay.setScaleY(1f);
        }
        if (overlay != null && overlayAttached) {
            try {
                wm.removeView(overlay);
                lastRemoveOkTs = System.currentTimeMillis();
                android.util.Log.i("NightOrder", "EVENT=OVERLAY_HIDE fg=" + fgPkg
                        + " entryState=" + cn.deepseek.rumian.core.SystemEntryManager.debugState(this));
            } catch (Exception e) {
                lastOverlayError = "removeView: " + e;
                android.util.Log.e("NightOrder", "EVENT=OVERLAY_HIDE_FAIL error=" + e);
            }
        }
        overlayAttached = false;
        overlayShown = false;
        overlaySuspended = false;
    }

    private void discardOverlay() {
        stopBreathingGuide();
        if (scrimColorAnim != null) {
            scrimColorAnim.cancel();
            scrimColorAnim = null;
        }
        if (overlay != null && overlayAttached) {
            try {
                wm.removeView(overlay);
                lastRemoveOkTs = System.currentTimeMillis();
            } catch (Exception e) {
                lastOverlayError = "discard: " + e;
            }
        }
        overlayAttached = false;
        overlayShown = false;
        overlaySuspended = false;
        minimalClockMode = false;
        hasWhitelistApps = false;
        noisePickerExpanded = false;
        noiseFeedbackUntilEl = 0L;
        noiseFeedbackText = null;
        lastNoiseUiPlaying = null;
        currentScrimColor = 0x2203050A;
        overlay = null;
        overlayScrimView = null;
        overlayContentCol = null;
        topMetaRow = null;
        topMetaView = null;
        moonDialView = null;
        remainView = null;
        minimalHintView = null;
        ritualsCardView = null;
        noiseWaveView = null;
        noisePickerRow = null;
        noiseSubRow = null;
        noisePresetView = null;
        noiseChevronView = null;
        noiseSubLabelView = null;
        noiseToggleBtn = null;
        noiseTimerBtn = null;
        whiteSectionView = null;
        toolsRowView = null;
        dangerWrapView = null;
        codeBox = null;
        breathPanel = null;
        breathOrb = null;
        breathPhaseView = null;
        breathToggleBtn = null;
        noisePresetChips.clear();
        whiteQuotaViews.clear();
    }

    private WindowManager.LayoutParams baseParams() {
        return cn.deepseek.rumian.core.LockSurface.overlayParams(this);
    }

    private int dp(float v) { return UiKit.dpi(this, v); }

    private int statusBarHeight() {
        return cn.deepseek.rumian.core.LockSurface.statusBarHeight(this);
    }

    private int realTopInset() {
        try {
            if (Build.VERSION.SDK_INT >= 30 && wm != null) {
                return wm.getCurrentWindowMetrics().getWindowInsets()
                        .getInsetsIgnoringVisibility(
                                android.view.WindowInsets.Type.statusBars()
                                        | android.view.WindowInsets.Type.displayCutout())
                        .top;
            }
        } catch (Throwable ignored) {}
        return statusBarHeight();
    }

    private int navBarHeight() {
        try {
            if (Build.VERSION.SDK_INT >= 30 && wm != null) {
                return wm.getCurrentWindowMetrics().getWindowInsets()
                        .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars())
                        .bottom;
            }
        } catch (Throwable ignored) {}
        return dp(18);
    }

    private void buildOverlay() {
        cn.deepseek.rumian.ui.LightRoot root = new cn.deepseek.rumian.ui.LightRoot(this) {
            @Override public void onWindowFocusChanged(boolean hasFocus) {
                super.onWindowFocusChanged(hasFocus);
                if (!hasFocus) {
                    if (overlayAttached && !overlaySuspended && activeNow) {
                        overlayLostFocusAt = android.os.SystemClock.elapsedRealtime();
                    }
                } else if (overlayLostFocusAt > 0L) {
                    long lostDuration = android.os.SystemClock.elapsedRealtime() - overlayLostFocusAt;
                    overlayLostFocusAt = 0L;
                    if (lostDuration >= 500L && overlayAttached && !overlaySuspended && activeNow) {
                        scheduleReattachOverlayFresh("FOCUS_REGAINED");
                    }
                }
            }
        };
        AuroraView aurora = new AuroraView(this, AuroraView.STYLE_LOCK);
        root.addView(aurora, new FrameLayout.LayoutParams(-1, -1));

        // 深夜 OLED 轻柔月光压暗层（释放 AuroraView AGSL 月晕光场；床头极简态平滑加深至 0xE4020306）
        overlayScrimView = new View(this);
        currentScrimColor = 0x2203050A;
        overlayScrimView.setBackgroundColor(currentScrimColor);
        root.addView(overlayScrimView, new FrameLayout.LayoutParams(-1, -1));

        root.setOnClickListener(v -> {
            if (minimalClockMode) setMinimalClockMode(false);
        });

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(24), statusBarHeight() + realTopInset() + dp(18), dp(24), navBarHeight() + dp(14));
        overlayContentCol = col;

        cn.deepseek.rumian.ui.ThemeTokens dt = cn.deepseek.rumian.ui.ThemeTokens.dark();

        // 1. 顶部居中状态栏（补偿 -statusBarHeight，远离系统状态栏，无边框胶囊）
        topMetaRow = new LinearLayout(this);
        topMetaRow.setOrientation(LinearLayout.HORIZONTAL);
        topMetaRow.setGravity(Gravity.CENTER);
        topMetaRow.addView(cn.deepseek.rumian.ui.NavIcons.view(this, cn.deepseek.rumian.ui.NavIcons.MOON, 13, dt.accent));
        topMetaView = UiKit.text(this, "夜序 · 入眠守护", 12f, dt.sub);
        topMetaView.setLetterSpacing(0.04f);
        topMetaView.setGravity(Gravity.CENTER_VERTICAL);
        topMetaView.setMaxLines(1);
        topMetaView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        topMetaView.setPadding(dp(6), 0, 0, 0);
        topMetaRow.addView(topMetaView);
        col.addView(topMetaRow, new LinearLayout.LayoutParams(-1, -2));
        updateTopMetaView();

        // 黄金纵向重心：表盘上方轻量留白，下方主弹性留白
        View upperSpacer = new View(this);
        col.addView(upperSpacer, new LinearLayout.LayoutParams(-1, 0, 0.45f));

        // 2. 中央主视觉：精密月环星轨指针时钟（轻点切换夜光极简床头态）
        moonDialView = new cn.deepseek.rumian.ui.LockMoonDialView(this);
        LinearLayout.LayoutParams dhlp = new LinearLayout.LayoutParams(dp(284), dp(284));
        dhlp.gravity = Gravity.CENTER_HORIZONTAL;
        moonDialView.setOnClickListener(v -> {
            pulseTap(moonDialView);
            setMinimalClockMode(!minimalClockMode);
        });
        col.addView(moonDialView, dhlp);

        remainView = new TextView(this);
        remainView.setTextColor(dt.sub);
        remainView.setTextSize(12.5f);
        remainView.setGravity(Gravity.CENTER);
        remainView.setPadding(0, dp(12), 0, 0);
        col.addView(remainView, new LinearLayout.LayoutParams(-1, -2));

        minimalHintView = UiKit.text(this, "轻触屏幕恢复", 11.5f, dt.muted);
        minimalHintView.setAlpha(0.65f);
        minimalHintView.setGravity(Gravity.CENTER);
        minimalHintView.setPadding(0, dp(10), 0, 0);
        minimalHintView.setVisibility(View.GONE);
        col.addView(minimalHintView);

        // 主夜空呼吸留白区
        View topSpacer = new View(this);
        col.addView(topSpacer, new LinearLayout.LayoutParams(-1, 0, 1f));

        // 3. 交互式助眠灵动胶囊（磨砂黑曜石底 + 声波微动效 + 可展开声景选择抽屉 + 全面触感反馈）
        ritualsCardView = new LinearLayout(this);
        ritualsCardView.setOrientation(LinearLayout.VERTICAL);
        updateRitualCardSurface(false);
        ritualsCardView.setPadding(dp(16), dp(12), dp(16), dp(12));

        LinearLayout noiseMainRow = new LinearLayout(this);
        noiseMainRow.setOrientation(LinearLayout.HORIZONTAL);
        noiseMainRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout noiseTrigger = new LinearLayout(this);
        noiseTrigger.setOrientation(LinearLayout.HORIZONTAL);
        noiseTrigger.setGravity(Gravity.CENTER_VERTICAL);
        noiseTrigger.setPadding(dp(4), dp(6), dp(8), dp(6));
        noiseTrigger.setMinimumHeight(dp(38));
        GradientDrawable trigMask = new GradientDrawable();
        trigMask.setColor(0xFFFFFFFF);
        trigMask.setCornerRadius(dp(16));
        noiseTrigger.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x22FFFFFF), null, trigMask));

        noiseWaveView = new cn.deepseek.rumian.ui.MiniWaveView(this);
        LinearLayout.LayoutParams nwvLp = new LinearLayout.LayoutParams(-2, -2);
        nwvLp.rightMargin = dp(10);
        noiseTrigger.addView(noiseWaveView, nwvLp);

        noisePresetView = UiKit.text(this, "细雨轻落", 14f, dt.text);
        noisePresetView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        noiseTrigger.addView(noisePresetView);

        noiseChevronView = createChevronView(dt.muted);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(dp(14), dp(14));
        chLp.leftMargin = dp(7);
        noiseTrigger.addView(noiseChevronView, chLp);

        noiseTrigger.setOnClickListener(v -> {
            pulseTap(noiseTrigger);
            toggleNoisePicker();
        });
        noiseMainRow.addView(noiseTrigger, new LinearLayout.LayoutParams(0, -2, 1f));

        noiseToggleBtn = UiKit.text(this, "播放", 12.5f, dt.text);
        noiseToggleBtn.setGravity(Gravity.CENTER);
        noiseToggleBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        noiseToggleBtn.setPadding(dp(14), dp(6), dp(14), dp(6));
        noiseToggleBtn.setOnClickListener(v -> {
            pulseTap(noiseToggleBtn);
            if (sleepNoise != null) sleepNoise.toggle();
        });
        noiseMainRow.addView(noiseToggleBtn);

        View vDiv = new View(this);
        vDiv.setBackgroundColor(0x1AFFFFFF);
        LinearLayout.LayoutParams vdlp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(16));
        vdlp.leftMargin = dp(10);
        vdlp.rightMargin = dp(10);
        noiseMainRow.addView(vDiv, vdlp);

        breathToggleBtn = UiKit.text(this, "呼吸", 12.5f, dt.sub);
        breathToggleBtn.setGravity(Gravity.CENTER);
        breathToggleBtn.setPadding(dp(8), dp(6), dp(8), dp(6));
        breathToggleBtn.setMinimumHeight(dp(36));
        GradientDrawable brMask = new GradientDrawable();
        brMask.setColor(0xFFFFFFFF);
        brMask.setCornerRadius(dp(14));
        breathToggleBtn.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x22FFFFFF), null, brMask));
        breathToggleBtn.setOnClickListener(v -> {
            pulseTap(breathToggleBtn);
            toggleBreathingGuide();
        });
        noiseMainRow.addView(breathToggleBtn);
        ritualsCardView.addView(noiseMainRow);

        // 可展开 4 声景选择抽屉（点击声景标题平滑展开，不再静默盲切）
        noisePickerRow = new LinearLayout(this);
        noisePickerRow.setOrientation(LinearLayout.HORIZONTAL);
        noisePickerRow.setGravity(Gravity.CENTER_VERTICAL);
        noisePickerRow.setPadding(0, dp(10), 0, dp(2));
        noisePickerRow.setVisibility(View.GONE);
        noisePresetChips.clear();
        cn.deepseek.rumian.audio.SleepNoiseDsp.Preset[] allPresets =
                cn.deepseek.rumian.audio.SleepNoiseDsp.Preset.values();
        for (int i = 0; i < allPresets.length; i++) {
            final cn.deepseek.rumian.audio.SleepNoiseDsp.Preset preset = allPresets[i];
            TextView chip = UiKit.text(this, shortPresetLabel(preset), 12f, dt.sub);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(4), dp(8), dp(4), dp(8));
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            chip.setOnClickListener(v -> {
                pulseTap(chip);
                if (sleepNoise != null) {
                    showNoiseFeedback("正在播放 · " + preset.subtitle);
                    sleepNoise.selectPreset(preset, true);
                }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) clp.leftMargin = dp(6);
            noisePickerRow.addView(chip, clp);
            noisePresetChips.put(preset, chip);
        }
        ritualsCardView.addView(noisePickerRow);

        // 播放状态与手表/定时同步子行
        noiseSubRow = new LinearLayout(this);
        noiseSubRow.setOrientation(LinearLayout.HORIZONTAL);
        noiseSubRow.setGravity(Gravity.CENTER_VERTICAL);
        noiseSubRow.setPadding(0, dp(9), 0, 0);
        noiseSubRow.setVisibility(View.GONE);
        noiseSubLabelView = UiKit.text(this, "系统媒体已同步 · 睡着自动停播", 11f, dt.muted);
        noiseSubRow.addView(noiseSubLabelView, new LinearLayout.LayoutParams(0, -2, 1f));

        noiseTimerBtn = UiKit.text(this, "手表托管 ›", 11.5f, dt.accent);
        noiseTimerBtn.setPadding(dp(8), dp(4), dp(4), dp(4));
        GradientDrawable tMask = new GradientDrawable();
        tMask.setColor(0xFFFFFFFF);
        tMask.setCornerRadius(dp(12));
        noiseTimerBtn.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x24E4C590), null, tMask));
        noiseTimerBtn.setOnClickListener(v -> {
            pulseTap(noiseTimerBtn);
            if (sleepNoise != null) {
                sleepNoise.cycleTimer();
                showNoiseFeedback("已切为：" + sleepNoise.getTimerLabel());
            }
        });
        noiseSubRow.addView(noiseTimerBtn);
        ritualsCardView.addView(noiseSubRow);

        breathPanel = new LinearLayout(this);
        breathPanel.setOrientation(LinearLayout.HORIZONTAL);
        breathPanel.setGravity(Gravity.CENTER);
        breathPanel.setClipChildren(false);
        breathPanel.setClipToPadding(false);
        breathPanel.setPadding(0, dp(10), 0, dp(2));
        breathPanel.setVisibility(View.GONE);
        breathOrb = new View(this);
        GradientDrawable orbBg = new GradientDrawable();
        orbBg.setShape(GradientDrawable.OVAL);
        orbBg.setColors(new int[]{dt.ok, dt.accent});
        orbBg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        orbBg.setGradientRadius(dp(10));
        breathOrb.setBackground(orbBg);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(dp(16), dp(16));
        olp.rightMargin = dp(10);
        breathPanel.addView(breathOrb, olp);
        breathPhaseView = UiKit.text(this, "吸气 · 4 秒", 12.5f, dt.text);
        breathPhaseView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        breathPanel.addView(breathPhaseView);
        ritualsCardView.addView(breathPanel);

        col.addView(ritualsCardView, new LinearLayout.LayoutParams(-1, -2));

        // 4. 悬浮无卡片白名单（空时不占空间、不显示提示文字）
        whiteSectionView = new LinearLayout(this);
        whiteSectionView.setOrientation(LinearLayout.VERTICAL);
        whiteSectionView.setGravity(Gravity.CENTER_HORIZONTAL);
        Set<String> curWhite = Prefs.whitelist(this);
        if (curWhite.isEmpty()) {
            hasWhitelistApps = false;
            whiteQuotaViews.clear();
            whiteSectionView.setVisibility(View.GONE);
        } else {
            hasWhitelistApps = true;
            whiteSectionView.setPadding(0, dp(18), 0, 0);
            GridLayout grid = new GridLayout(this);
            grid.setColumnCount(4);
            whiteSectionView.addView(grid, new LinearLayout.LayoutParams(-1, -2));
            fillWhitelist(grid);
        }
        col.addView(whiteSectionView, new LinearLayout.LayoutParams(-1, -2));

        // 5. 安静无边框底栏：电话 · 设置 · 床头时钟 + 极淡临时解除入口
        toolsRowView = new LinearLayout(this);
        toolsRowView.setOrientation(LinearLayout.HORIZONTAL);
        toolsRowView.setGravity(Gravity.CENTER);
        toolsRowView.setPadding(0, dp(20), 0, 0);
        addMinimalAction(toolsRowView, "电话", cn.deepseek.rumian.ui.NavIcons.PHONE, new Runnable() {
            @Override public void run() {
                cn.deepseek.rumian.core.SystemEntryManager.Launch l =
                        cn.deepseek.rumian.core.SystemEntryManager.launch(LockService.this,
                                cn.deepseek.rumian.core.SystemEntryManager.ACTION_DIAL);
                if (!l.ok) android.util.Log.e("NightOrder", "EVENT=ENTRY_UI_FAIL type=DIAL reason=" + l.reason);
            }
        });
        addDotSeparator(toolsRowView);
        addMinimalAction(toolsRowView, "设置", cn.deepseek.rumian.ui.NavIcons.GEAR, new Runnable() {
            @Override public void run() {
                cn.deepseek.rumian.core.SystemEntryManager.Launch l =
                        cn.deepseek.rumian.core.SystemEntryManager.launch(LockService.this,
                                cn.deepseek.rumian.core.SystemEntryManager.ACTION_SETTINGS);
                if (!l.ok) android.util.Log.e("NightOrder", "EVENT=ENTRY_UI_FAIL type=SETTINGS reason=" + l.reason);
            }
        });
        addDotSeparator(toolsRowView);
        addMinimalAction(toolsRowView, "床头时钟", cn.deepseek.rumian.ui.NavIcons.CLOCK, () -> setMinimalClockMode(true));
        col.addView(toolsRowView, new LinearLayout.LayoutParams(-1, -2));

        dangerWrapView = new LinearLayout(this);
        dangerWrapView.setOrientation(LinearLayout.VERTICAL);
        dangerWrapView.setGravity(Gravity.CENTER_HORIZONTAL);
        dangerWrapView.setPadding(0, dp(6), 0, 0);
        TextView subtleUnlock = UiKit.text(this, "临时解除锁定", 12f, 0xFF6E7684);
        subtleUnlock.setGravity(Gravity.CENTER);
        subtleUnlock.setPadding(dp(20), dp(11), dp(20), dp(10));
        GradientDrawable unlockMask = new GradientDrawable();
        unlockMask.setColor(0xFFFFFFFF);
        unlockMask.setCornerRadius(dp(18));
        subtleUnlock.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x18FFFFFF), null, unlockMask));
        subtleUnlock.setOnClickListener(v -> {
            pulseTap(subtleUnlock);
            final long seqBefore = EmergencyUnlockActivity.getResumeSeq();
            suppressUntil = System.currentTimeMillis() + 3_000;
            ForegroundApp.setEmergencyVisible(true);   // 先放行，否则遮罩会盖住解除页
            Intent i = new Intent(this, EmergencyUnlockActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
            boolean ok = cn.deepseek.rumian.core.LockSurface.startActivityFromOverlay(this, i, 901);
            if (!ok) {
                RootShell.run("am start -n " + getPackageName() + "/.EmergencyUnlockActivity", 6000);
            }
            hideOverlayAnimated(null);
            handler.postDelayed(() -> {
                if (EmergencyUnlockActivity.getResumeSeq() == seqBefore
                        && !EmergencyUnlockActivity.isActiveNow()
                        && !RecoveryActivity.isActiveNow()
                        && activeNow) {
                    ForegroundApp.setEmergencyVisible(false);
                    if (!overlayShown) showOverlay();
                    Toast.makeText(this, "请在系统权限管理中为「夜序」开启「后台弹出界面」", Toast.LENGTH_LONG).show();
                }
            }, 1800L);
        });
        dangerWrapView.addView(subtleUnlock, new LinearLayout.LayoutParams(-2, -2));
        col.addView(dangerWrapView, new LinearLayout.LayoutParams(-1, -2));

        root.addView(col, new FrameLayout.LayoutParams(-1, -1));
        root.bringLightToFront();
        overlay = root;
        whiteHash = Prefs.whitelist(this).hashCode();
        updateNoiseViews();
        setMinimalClockMode(minimalClockMode);
    }

    private void pulseTap(View v) {
        if (v == null) return;
        v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        v.animate().cancel();
        v.animate()
                .scaleX(0.93f)
                .scaleY(0.93f)
                .setDuration(85L)
                .withEndAction(() -> v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(190L)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f))
                        .start())
                .start();
    }

    private String shortPresetLabel(cn.deepseek.rumian.audio.SleepNoiseDsp.Preset p) {
        if (p == null) return "";
        switch (p) {
            case RAIN: return "细雨";
            case OCEAN: return "海浪";
            case PINK: return "暖噪";
            case BREEZE: return "微风";
            default: return p.title;
        }
    }

    private void showNoiseFeedback(String msg) {
        noiseFeedbackText = msg;
        noiseFeedbackUntilEl = android.os.SystemClock.elapsedRealtime() + 2000L;
        if (noiseSubLabelView != null && msg != null) {
            noiseSubLabelView.setText(msg);
        }
        handler.postDelayed(() -> {
            if (android.os.SystemClock.elapsedRealtime() >= noiseFeedbackUntilEl) {
                noiseFeedbackText = null;
                updateNoiseViews();
            }
        }, 2050L);
    }

    private View createChevronView(final int color) {
        return new View(this) {
            private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Path path = new android.graphics.Path();
            {
                paint.setStyle(android.graphics.Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1.5f));
                paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                paint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
                paint.setColor(color);
            }
            @Override protected void onDraw(android.graphics.Canvas c) {
                float w = getWidth(), h = getHeight();
                if (w <= 0 || h <= 0) return;
                path.reset();
                path.moveTo(w * 0.24f, h * 0.36f);
                path.lineTo(w * 0.50f, h * 0.64f);
                path.lineTo(w * 0.76f, h * 0.36f);
                c.drawPath(path, paint);
            }
        };
    }

    private void toggleNoisePicker() {
        noisePickerExpanded = !noisePickerExpanded;
        if (ritualsCardView != null) {
            android.transition.TransitionManager.beginDelayedTransition(ritualsCardView);
        }
        if (noisePickerRow != null) {
            noisePickerRow.setVisibility(noisePickerExpanded ? View.VISIBLE : View.GONE);
        }
        if (noiseChevronView != null) {
            noiseChevronView.animate()
                    .rotation(noisePickerExpanded ? 180f : 0f)
                    .setDuration(220L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.8f))
                    .start();
        }
    }

    private void updateRitualCardSurface(boolean playing) {
        if (ritualsCardView == null) return;
        GradientDrawable ritualBg = new GradientDrawable();
        ritualBg.setColor(0xD411141D);
        ritualBg.setCornerRadius(dp(24));
        ritualBg.setStroke(Math.max(1, dp(0.8f)), playing ? 0x46E4C590 : 0x20FFFFFF);
        ritualsCardView.setBackground(ritualBg);
    }

    private final Runnable breathTick = new Runnable() {
        @Override public void run() {
            if (!breathRunning || breathPanel == null || breathPhaseView == null || breathOrb == null) return;
            long now = android.os.SystemClock.elapsedRealtime();
            if (now >= breathEndAt) {
                stopBreathingGuide();
                return;
            }
            // 19 秒 4-7-8 循环：0..4 吸气, 4..11 屏息, 11..19 呼气
            long sec = ((now / 1000L) % 19L);
            if (sec < 4) {
                breathPhaseView.setText("慢慢吸气 · " + (4 - sec) + "s");
                float f = (sec + 1) / 4f;
                breathOrb.animate().scaleX(0.75f + 0.45f * f).scaleY(0.75f + 0.45f * f).setDuration(900).start();
            } else if (sec < 11) {
                breathPhaseView.setText("轻柔屏息 · " + (11 - sec) + "s");
                breathOrb.animate().scaleX(1.20f).scaleY(1.20f).setDuration(500).start();
            } else {
                breathPhaseView.setText("放松呼气 · " + (19 - sec) + "s");
                float f = (19 - sec) / 8f;
                breathOrb.animate().scaleX(0.75f + 0.45f * f).scaleY(0.75f + 0.45f * f).setDuration(900).start();
            }
            handler.postDelayed(this, 1000L);
        }
    };

    private void toggleBreathingGuide() {
        if (breathRunning) {
            stopBreathingGuide();
            return;
        }
        if (breathPanel == null || breathToggleBtn == null) return;
        if (ritualsCardView != null) {
            android.transition.TransitionManager.beginDelayedTransition(ritualsCardView);
        }
        breathRunning = true;
        breathEndAt = android.os.SystemClock.elapsedRealtime() + 3 * 60_000L;
        breathPanel.setVisibility(View.VISIBLE);
        breathToggleBtn.setText("关闭");
        breathToggleBtn.setTextColor(cn.deepseek.rumian.ui.ThemeTokens.dark().accent);
        handler.removeCallbacks(breathTick);
        handler.post(breathTick);
    }

    private void stopBreathingGuide() {
        breathRunning = false;
        handler.removeCallbacks(breathTick);
        if (breathAnim != null) { breathAnim.cancel(); breathAnim = null; }
        if (ritualsCardView != null && breathPanel != null && breathPanel.getVisibility() == View.VISIBLE) {
            android.transition.TransitionManager.beginDelayedTransition(ritualsCardView);
        }
        if (breathPanel != null) breathPanel.setVisibility(View.GONE);
        if (breathToggleBtn != null) {
            breathToggleBtn.setText("呼吸");
            breathToggleBtn.setTextColor(cn.deepseek.rumian.ui.ThemeTokens.dark().sub);
        }
    }

    private void setMinimalClockMode(boolean minimal) {
        minimalClockMode = minimal;
        int vis = minimal ? View.GONE : View.VISIBLE;
        if (topMetaRow != null) topMetaRow.setVisibility(vis);
        if (ritualsCardView != null) ritualsCardView.setVisibility(vis);
        if (whiteSectionView != null) {
            whiteSectionView.setVisibility(!minimal && hasWhitelistApps ? View.VISIBLE : View.GONE);
        }
        if (toolsRowView != null) toolsRowView.setVisibility(vis);
        if (dangerWrapView != null) dangerWrapView.setVisibility(vis);
        if (minimalHintView != null) minimalHintView.setVisibility(minimal ? View.VISIBLE : View.GONE);
        if (moonDialView != null) moonDialView.setMinimalMode(minimal);

        int targetScrim = minimal ? 0xE4020306 : 0x2203050A;
        if (overlayScrimView != null && currentScrimColor != targetScrim) {
            if (scrimColorAnim != null) scrimColorAnim.cancel();
            final int startColor = currentScrimColor;
            scrimColorAnim = android.animation.ValueAnimator.ofObject(
                    new android.animation.ArgbEvaluator(), startColor, targetScrim);
            scrimColorAnim.setDuration(260L);
            scrimColorAnim.addUpdateListener(a -> {
                currentScrimColor = (Integer) a.getAnimatedValue();
                if (overlayScrimView != null) overlayScrimView.setBackgroundColor(currentScrimColor);
            });
            scrimColorAnim.start();
        }
        if (remainView != null) {
            remainView.animate().alpha(minimal ? 0.45f : 1.0f).setDuration(260L).start();
        }
    }

    private void updateNoiseViews() {
        if (sleepNoise == null || noisePresetView == null) return;
        cn.deepseek.rumian.ui.ThemeTokens dt = cn.deepseek.rumian.ui.ThemeTokens.dark();
        cn.deepseek.rumian.audio.SleepNoiseDsp.Preset p = sleepNoise.getPreset();
        boolean playing = sleepNoise.isPlaying();

        noisePresetView.setText(p.title);
        if (noiseWaveView != null) noiseWaveView.setPlaying(playing);
        if (moonDialView != null) moonDialView.setPlaying(playing);

        if (lastNoiseUiPlaying == null || lastNoiseUiPlaying != playing) {
            lastNoiseUiPlaying = playing;
            updateRitualCardSurface(playing);
            if (ritualsCardView != null && ritualsCardView.isLaidOut()) {
                android.transition.TransitionManager.beginDelayedTransition(ritualsCardView);
            }
            if (noiseToggleBtn != null) {
                noiseToggleBtn.setText(playing ? "暂停" : "播放");
                noiseToggleBtn.setTextColor(playing ? dt.accent : dt.text);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(playing ? dt.accentSoft : 0x1CFFFFFF);
                bg.setCornerRadius(dp(16));
                if (playing) bg.setStroke(Math.max(1, dp(0.9f)), dt.accentBorder);
                GradientDrawable mask = new GradientDrawable();
                mask.setColor(0xFFFFFFFF);
                mask.setCornerRadius(dp(16));
                noiseToggleBtn.setBackground(new android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf(playing ? 0x33E4C590 : 0x26FFFFFF),
                        bg, mask));
            }
        }

        if (noiseSubRow != null) {
            noiseSubRow.setVisibility(playing ? View.VISIBLE : View.GONE);
        }
        if (noiseSubLabelView != null) {
            if (noiseFeedbackText != null
                    && android.os.SystemClock.elapsedRealtime() < noiseFeedbackUntilEl) {
                noiseSubLabelView.setText(noiseFeedbackText);
            } else {
                noiseSubLabelView.setText(p.subtitle + " · 系统媒体已同步");
            }
        }
        if (noiseTimerBtn != null) {
            noiseTimerBtn.setText(sleepNoise.getTimerLabel() + " ›");
        }
        for (java.util.Map.Entry<cn.deepseek.rumian.audio.SleepNoiseDsp.Preset, TextView> e :
                noisePresetChips.entrySet()) {
            TextView chip = e.getValue();
            if (chip == null) continue;
            boolean selected = (e.getKey() == p);
            chip.setTextColor(selected ? dt.accent : dt.sub);
            GradientDrawable cbg = new GradientDrawable();
            cbg.setColor(selected ? dt.accentSoft : 0x12FFFFFF);
            cbg.setCornerRadius(dp(14));
            if (selected) cbg.setStroke(Math.max(1, dp(0.8f)), dt.accentBorder);
            GradientDrawable cmask = new GradientDrawable();
            cmask.setColor(0xFFFFFFFF);
            cmask.setCornerRadius(dp(14));
            chip.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(selected ? 0x2EE4C590 : 0x20FFFFFF),
                    cbg, cmask));
        }
    }

    private String buildTopMetaString() {
        StringBuilder sb = new StringBuilder();
        if (cachedStreakDays > 0) {
            sb.append("入眠守护 · 第 ").append(cachedStreakDays).append(" 天");
        } else {
            sb.append("夜序 · 入眠守护");
        }
        if (cachedNextAlarmText != null && !cachedNextAlarmText.isEmpty()) {
            sb.append(" · ").append(cachedNextAlarmText);
        }
        return sb.toString();
    }

    private void updateTopMetaView() {
        if (topMetaView == null) return;
        topMetaView.setText(buildTopMetaString());
    }

    private void refreshStreakAsync() {
        exec.execute(() -> {
            try {
                java.util.List<cn.deepseek.rumian.logic.SleepStats.Record> rows = new java.util.ArrayList<>();
                cn.deepseek.rumian.data.SleepRecordDao rdao =
                        new cn.deepseek.rumian.data.SleepRecordDao(this);
                for (cn.deepseek.rumian.data.SleepRecordDao.Row r : rdao.recent(60)) {
                    rows.add(new cn.deepseek.rumian.logic.SleepStats.Record(r.sleepDate, r.status));
                }
                cn.deepseek.rumian.data.SleepPlanDao.Row plan =
                        new cn.deepseek.rumian.data.SleepPlanDao(this).defaultPlan();
                java.util.Set<String> paused =
                        cn.deepseek.rumian.core.PlanEngine.pausedDates(this, plan, 60);
                cn.deepseek.rumian.logic.SleepStats.Summary s =
                        cn.deepseek.rumian.logic.SleepStats.summarize(rows, paused);
                cachedStreakDays = s.streak;
                handler.post(this::updateTopMetaView);
            } catch (Throwable ignored) {}
        });
    }

    private void refreshNextSystemAlarm() {
        if (topMetaView == null) return;
        long nowEl = android.os.SystemClock.elapsedRealtime();
        if (nowEl - lastAlarmFetchAt >= 30_000L) {
            lastAlarmFetchAt = nowEl;
            String label = null;
            try {
                android.app.AlarmManager am =
                        (android.app.AlarmManager) getSystemService(ALARM_SERVICE);
                if (am != null) {
                    android.app.AlarmManager.AlarmClockInfo info = am.getNextAlarmClock();
                    if (info != null && info.getTriggerTime() > System.currentTimeMillis()) {
                        java.util.Calendar cal = java.util.Calendar.getInstance();
                        cal.setTimeInMillis(info.getTriggerTime());
                        label = String.format(java.util.Locale.US, "闹钟 %02d:%02d",
                                cal.get(java.util.Calendar.HOUR_OF_DAY),
                                cal.get(java.util.Calendar.MINUTE));
                    }
                }
            } catch (Throwable ignored) {}
            cachedNextAlarmText = label;
            updateTopMetaView();
        }
    }

    private void addMinimalAction(LinearLayout row, String label, int iconId, Runnable action) {
        cn.deepseek.rumian.ui.ThemeTokens dt = cn.deepseek.rumian.ui.ThemeTokens.dark();
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.HORIZONTAL);
        cell.setGravity(Gravity.CENTER_VERTICAL);
        cell.setPadding(dp(10), dp(10), dp(10), dp(10));
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(16));
        cell.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x1CFFFFFF), null, mask));
        cell.addView(cn.deepseek.rumian.ui.NavIcons.view(this, iconId, 14, dt.muted));

        TextView tv = UiKit.text(this, label, 12.5f, dt.sub);
        tv.setPadding(dp(5), 0, 0, 0);
        cell.addView(tv);
        cell.setOnClickListener(v -> {
            pulseTap(cell);
            action.run();
        });
        row.addView(cell);
    }

    private void addDotSeparator(LinearLayout row) {
        TextView dot = UiKit.text(this, "·", 12f, 0x33FFFFFF);
        dot.setPadding(dp(4), 0, dp(4), 0);
        row.addView(dot);
    }

    private void launchExternal(Intent i) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (Throwable t) {
            RootShell.run("am start -a " + i.getAction(), 6000);
        }
    }

    private void fillWhitelist(GridLayout grid) {
        whiteQuotaViews.clear();
        Set<String> white = Prefs.whitelist(this);
        if (white.isEmpty()) {
            TextView empty = UiKit.text(this, "白名单为空；电话与设置仍可用", 12, UiKit.SUB);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(8), 0, dp(8));
            GridLayout.LayoutParams elp = new GridLayout.LayoutParams();
            elp.width = GridLayout.LayoutParams.MATCH_PARENT;
            elp.columnSpec = GridLayout.spec(0, 4, 1f);
            grid.addView(empty, elp);
            return;
        }
        int n = 0;
        for (String pkg : white) {
            if (n >= 8) break;
            addAppCell(grid, pkg);
            n++;
        }
    }

    private void refreshWhitelistIfChanged() {
        int h = Prefs.whitelist(this).hashCode();
        if (h == whiteHash) return;
        whiteHash = h;
        discardOverlay();
        buildOverlay();
    }

    private void addAppCell(GridLayout grid, String pkg) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(dp(8), dp(10), dp(8), dp(10));
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(16));
        cell.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x28FFFFFF), null, mask));

        ImageView iv = new ImageView(this);
        Drawable d = Packages.iconOf(this, pkg);
        if (d != null) {
            // 护眼深夜柔光滤镜：压低夜间刺眼高白图标的亮度与过饱和刺眼感
            android.graphics.ColorMatrix cm = new android.graphics.ColorMatrix();
            cm.setSaturation(0.80f);
            cm.postConcat(new android.graphics.ColorMatrix(new float[]{
                    0.76f, 0f, 0f, 0f, 0f,
                    0f, 0.75f, 0f, 0f, 0f,
                    0f, 0f, 0.78f, 0f, 0f,
                    0f, 0f, 0f, 0.94f, 0f
            }));
            d = d.mutate();
            d.setColorFilter(new android.graphics.ColorMatrixColorFilter(cm));
            iv.setImageDrawable(d);
        }
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(36)));
        cell.addView(iv);
        TextView tv = new TextView(this);
        tv.setText(Packages.labelOf(this, pkg));
        tv.setTextColor(cn.deepseek.rumian.ui.ThemeTokens.dark().sub);
        tv.setTextSize(10.5f);
        tv.setGravity(Gravity.CENTER);
        tv.setMaxLines(1);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tv.setPadding(0, dp(6), 0, 0);
        cell.addView(tv);

        TextView qBadge = new TextView(this);
        qBadge.setTextSize(9.5f);
        qBadge.setGravity(Gravity.CENTER);
        qBadge.setMaxLines(1);
        qBadge.setVisibility(View.GONE);
        cell.addView(qBadge);
        whiteQuotaViews.put(pkg, qBadge);

        cell.setOnClickListener(v -> {
            long limMs = Prefs.whiteLimitMin(this) * 60_000L;
            if (formalLockNow && limMs > 0 && whitelistQuota.isExpired(pkg, limMs)) {
                Toast.makeText(this, "该应用本次锁期限时已用完", Toast.LENGTH_SHORT).show();
                return;
            }
            if (!A11yService.isConnected() && !ForegroundApp.hasUsagePermission(this)
                    && !RootShell.available()) {
                Toast.makeText(this,
                        "请先开启「无障碍服务」或「使用情况访问」，否则白名单应用 8 秒后会退回锁屏",
                        Toast.LENGTH_LONG).show();
            }
            suppressUntil = System.currentTimeMillis() + WHITELIST_LAUNCH_GRACE_MS;
            // A+：从透明锚点任务启动，back 才会回到锚点而不是 Launcher。
            cn.deepseek.rumian.LockBaseActivity.launchWhitelist(this, pkg);
        });
        GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
        glp.width = 0;
        glp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
        grid.addView(cell, glp);
    }

    private void updateWhitelistQuotaViews() {
        long limMs = Prefs.whiteLimitMin(this) * 60_000L;
        for (java.util.Map.Entry<String, TextView> e : whiteQuotaViews.entrySet()) {
            TextView tv = e.getValue();
            if (tv == null) continue;
            if (limMs <= 0 || !formalLockNow) {
                tv.setVisibility(View.GONE);
                continue;
            }
            long rem = whitelistQuota.remainingMs(e.getKey(), limMs);
            tv.setVisibility(View.VISIBLE);
            if (rem <= 0) {
                tv.setText("已用完");
                tv.setTextColor(UiKit.WARN);
            } else {
                long m = (rem + 59_999L) / 60_000L;
                tv.setText("剩 " + m + " 分");
                tv.setTextColor(UiKit.C1);
            }
        }
    }

    private void askCode(LinearLayout root) {
        if (codeBox != null && codeBox.getParent() != null) return;
        codeBox = new LinearLayout(this);
        codeBox.setOrientation(LinearLayout.HORIZONTAL);
        codeBox.setPadding(0, dp(8), 0, 0);
        EditText et = new EditText(this);
        et.setHint("解锁码");
        et.setTextColor(Color.WHITE);
        et.setHintTextColor(0xFF6B7885);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        Button ok = UiKit.primary(this, "确认", cn.deepseek.rumian.ui.ThemeTokens.dark(), v -> {
            if (et.getText().toString().equals(Prefs.code(this))) {
                Prefs.setManualUntil(this, 0L);
                if (Prefs.inWindowNow(this)) {
                    long end = Prefs.nextOccurrence(Prefs.endMin(this));
                    Prefs.setBypassUntil(this, Math.max(end, System.currentTimeMillis() + 60_000L));
                } else {
                    Prefs.setBypassUntil(this, 0L);
                }
                hideOverlay();
                Toast.makeText(this, "已解除本时段锁定", Toast.LENGTH_LONG).show();
            } else {
                et.setText("");
                Toast.makeText(this, "解锁码不对", Toast.LENGTH_SHORT).show();
            }
        });
        codeBox.addView(et);
        codeBox.addView(ok);
        root.addView(codeBox);
    }

    private static String fmtDurStatic(long sec) {
        if (sec < 60) return sec + " 秒";
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        if (h > 0) return h + " 小时 " + m + " 分钟";
        return m + " 分钟";
    }

    private static String computeRemainTextStatic(Context c, long now) {
        if (Prefs.manualActive(c)) {
            long remMs = Math.max(0L, Prefs.manualUntil(c) - now);
            return "还剩 " + fmtDurStatic(remMs / 1000L);
        }
        cn.deepseek.rumian.logic.SleepWindow activeW =
                cn.deepseek.rumian.logic.SleepSchedulePolicy.currentWindow(
                        Prefs.startMin(c), Prefs.endMin(c), Prefs.daysMask(c),
                        Prefs.weekendEnabled(c), Prefs.weekendStartMin(c), Prefs.weekendEndMin(c),
                        Prefs.skipDate(c), Prefs.delayDate(c), Prefs.delayMin(c),
                        now, java.time.ZoneId.systemDefault());
        if (activeW != null) {
            java.util.Calendar endCal = java.util.Calendar.getInstance();
            endCal.setTimeInMillis(activeW.endTs);
            int endMinResolved = endCal.get(java.util.Calendar.HOUR_OF_DAY) * 60
                    + endCal.get(java.util.Calendar.MINUTE);
            long leftMin = Math.max(0L, (activeW.endTs - now + 59_999L) / 60_000L);
            long hLeft = leftMin / 60;
            long mLeft = leftMin % 60;
            return Prefs.fmt(endMinResolved) + " 解锁 · 剩 "
                    + (hLeft > 0 ? (hLeft + " 小时 " + mLeft + " 分") : (mLeft + " 分钟"));
        }
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE);
        int end = Prefs.endMin(c);
        int left = end - nowMin;
        if (left < 0) left += 1440;
        long hLeft = left / 60;
        long mLeft = left % 60;
        return Prefs.fmt(end) + " 解锁 · 剩 "
                + (hLeft > 0 ? (hLeft + " 小时 " + mLeft + " 分") : (mLeft + " 分钟"));
    }

    private static float computeProgressRatioStatic(Context c, long now, long sessionStartTs) {
        if (Prefs.manualActive(c)) {
            long remMs = Math.max(0L, Prefs.manualUntil(c) - now);
            long spanMs = Math.max(60_000L, Prefs.manualUntil(c) - (sessionStartTs > 0L ? sessionStartTs : now));
            return 1f - Math.min(1f, remMs / (float) spanMs);
        }
        cn.deepseek.rumian.logic.SleepWindow activeW =
                cn.deepseek.rumian.logic.SleepSchedulePolicy.currentWindow(
                        Prefs.startMin(c), Prefs.endMin(c), Prefs.daysMask(c),
                        Prefs.weekendEnabled(c), Prefs.weekendStartMin(c), Prefs.weekendEndMin(c),
                        Prefs.skipDate(c), Prefs.delayDate(c), Prefs.delayMin(c),
                        now, java.time.ZoneId.systemDefault());
        if (activeW != null) {
            long total = Math.max(1L, activeW.endTs - activeW.startTs);
            return Math.max(0.03f, Math.min(1f, (now - activeW.startTs) / (float) total));
        }
        return 0.15f;
    }

    private void updateOverlayText() {
        if (moonDialView == null || remainView == null) return;
        long now = System.currentTimeMillis();
        remainView.setText(computeRemainTextStatic(this, now));
        moonDialView.setProgress(computeProgressRatioStatic(this, now, manualSessionStartTs));
        refreshNextSystemAlarm();
        updateNoiseViews();
        updateWhitelistQuotaViews();
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        if (shouldAutoRespawn()) {
            android.util.Log.w("NightOrder", "EVENT=LOCK_TASK_REMOVED_RESPAWN");
            Schedule.scheduleFastRespawn(this, 1000L);
            Schedule.scheduleKeepAlive(this);
        }
    }

    @Override public void onDestroy() {
        boolean respawn = shouldAutoRespawn();
        stopBreathingGuide();
        cn.deepseek.rumian.KeyguardLockActivity.finishCurrent();
        NOISE_OBSERVERS.clear();
        if (sleepNoise != null) {
            try { sleepNoise.release(); } catch (Throwable ignored) {}
            sleepNoise = null;
        }
        if (screenReceiver != null) {
            try { unregisterReceiver(screenReceiver); } catch (Throwable ignored) {}
            screenReceiver = null;
        }
        try { cn.deepseek.rumian.core.ManualLock.persistNow(this); } catch (Throwable ignored) {}
        if (INSTANCE == this) INSTANCE = null;
        try { hideOverlay(); } catch (Exception ignored) {}
        try { applyDnd(false); } catch (Exception ignored) {}
        fgCallback = null;
        ticking = false;
        handler.removeCallbacksAndMessages(null);
        exec.shutdownNow();
        if (respawn) {
            android.util.Log.w("NightOrder", "EVENT=LOCK_UNEXPECTED_DESTROY_RESPAWN");
            Schedule.scheduleFastRespawn(getApplicationContext(), 1500L);
        }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    public static void start(Context c) {
        Intent i = new Intent(c, LockService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
            android.util.Log.i("rumian", "LockService.start ok");
        } catch (Throwable t) {
            android.util.Log.e("rumian", "LockService.start failed", t);
        }
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, LockService.class));
    }
}
