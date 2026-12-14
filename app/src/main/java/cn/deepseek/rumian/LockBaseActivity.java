package cn.deepseek.rumian;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;

/**
 * 锁机任务的“任务栈锚点”Activity。
 *
 * 它不是锁面：透明、无 UI、不处理解锁。作用只有一个：
 * 白名单应用从本 Activity 启动，back 退出后系统回到本 Activity，
 * 而不是回到 Launcher；onResume 立即通知 LockService 恢复 Overlay。
 *
 * 这样 Overlay 仍是唯一可见锁面，同时消除“back 后桌面裸奔”。
 */
public class LockBaseActivity extends Activity {

    private static final String EXTRA_LAUNCH_PKG = "launch_pkg";
    private static final long FALLBACK_DELAY_MS = 800L;
    private static volatile java.lang.ref.WeakReference<LockBaseActivity> CURRENT =
            new java.lang.ref.WeakReference<>(null);

    private volatile boolean resumed = false;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String pendingPkg;
    private boolean fallbackStarted = false;

    public static boolean isVisible() {
        LockBaseActivity a = CURRENT.get();
        return a != null && !a.isFinishing();
    }

    /** 是否位于“锚点可见”状态：用于 LockService 强制恢复 Overlay。 */
    public static boolean isResumed() {
        LockBaseActivity a = CURRENT.get();
        return a != null && a.resumed && !a.isFinishing();
    }

    /** 若锚点正处于前台可交互状态，借由该前台 Activity 直接拉起目标页，规避部分系统后台弹出拦截。 */
    public static boolean launchIntentIfResumed(Intent intent) {
        LockBaseActivity a = CURRENT.get();
        if (a == null || !a.resumed || a.isFinishing() || intent == null) return false;
        try {
            a.startActivity(intent);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 启动/复用锚点；不会显示任何 UI。 */
    public static void start(Context c) {
        try {
            Intent i = new Intent(c, LockBaseActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            c.startActivity(i);
        } catch (Throwable ignored) {}
    }

    /** 无切换动画拉起/拉回锁屏锚点，配合退回未授权应用时避免桌面或播放器闪现。 */
    public static void startNoAnim(Context c) {
        if (c == null) return;
        try {
            Intent i = new Intent(c, LockBaseActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            cn.deepseek.rumian.core.LockSurface.startActivityFromOverlay(c, i, 904);
        } catch (Throwable ignored) {}
    }

    @SuppressWarnings("deprecation")
    private void disableTransitionAnim() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0);
            } else {
                overridePendingTransition(0, 0);
            }
        } catch (Throwable ignored) {}
    }

    /**
     * 从锁面白名单入口启动目标应用。
     * 如果锚点已存在，直接在锚点内 startActivity；否则带 pending 参数启动锚点，
     * 由 onResume 再启动目标，保证目标一定在锚点任务之上。
     */
    public static void launchWhitelist(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        LockBaseActivity a = CURRENT.get();
        if (a != null && !a.isFinishing() && a.resumed) {
            a.ui.post(() -> a.launchInternal(pkg));
            return;
        }
        try {
            Intent i = new Intent(c, LockBaseActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            i.putExtra(EXTRA_LAUNCH_PKG, pkg);
            c.startActivity(i);
        } catch (Throwable ignored) {}
    }

    public static void finishCurrent() {
        LockBaseActivity a = CURRENT.get();
        if (a == null) return;
        a.runOnUiThread(() -> {
            if (!a.isFinishing()) a.finish();
        });
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        disableTransitionAnim();
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        // 无 UI，仅保留透明窗口作为任务栈根。
        setContentView(new View(this));
        CURRENT = new java.lang.ref.WeakReference<>(this);
        if (getIntent() != null) {
            pendingPkg = getIntent().getStringExtra(EXTRA_LAUNCH_PKG);
        }
        ui.postDelayed(this::fallbackIfNoSurface, FALLBACK_DELAY_MS);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        disableTransitionAnim();
        setIntent(intent);
        if (intent != null) {
            String p = intent.getStringExtra(EXTRA_LAUNCH_PKG);
            if (p != null && !p.isEmpty()) pendingPkg = p;
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        CURRENT = new java.lang.ref.WeakReference<>(this);
        if (!isLockActive()) {
            finish();
            return;
        }
        // 锚点回到前台（例如白名单应用 back）：立即让 Overlay 接管。
        // 不做 bringToFront，避免再次产生 onPause/onResume 抖动。
        LockService.noteAnchorResumed();
        if (pendingPkg != null && !pendingPkg.isEmpty()) {
            String p = pendingPkg;
            pendingPkg = null;
            ui.post(() -> launchInternal(p));
        }
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override public void onBackPressed() {
        // 锚点本身不允许退出锁机任务；back 只用于从白名单应用回到锚点。
        if (!isLockActive()) {
            super.onBackPressed();
        }
    }

    @Override protected void onDestroy() {
        if (CURRENT.get() == this) CURRENT = new java.lang.ref.WeakReference<>(null);
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void launchInternal(String pkg) {
        if (pkg == null || pkg.isEmpty() || isFinishing()) return;
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) return;
            // 不额外加 NEW_TASK：从锚点直接启动，back 才能回到锚点任务。
            i.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(i);
        } catch (Throwable ignored) {}
    }

    private boolean isLockActive() {
        try {
            if (cn.deepseek.rumian.core.ManualLock.isActive(this)) return true;
            if (cn.deepseek.rumian.core.PlanLockCoordinator.isPlanActive(this)) return true;
            if (Prefs.sandboxUntil(this) > System.currentTimeMillis()) return true;
            return !cn.deepseek.rumian.core.PlanEngine.isEnabled(this)
                    && Prefs.inWindowNow(this);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Service 起不来/没有悬浮窗权限时，退回完整锁屏 Activity，避免透明锚点留空。 */
    private void fallbackIfNoSurface() {
        if (isFinishing() || fallbackStarted || !isLockActive()) return;
        boolean overlayPermission = android.provider.Settings.canDrawOverlays(this);
        if (LockService.isServiceAlive() && overlayPermission) return;
        fallbackStarted = true;
        try {
            Intent i = new Intent(this, ManualLockActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable ignored) {}
        finish();
    }
}
