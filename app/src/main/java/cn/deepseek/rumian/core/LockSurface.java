package cn.deepseek.rumian.core;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;

/**
 * 锁屏覆盖层统一几何（v4 §5 / 步骤 4）。
 *
 * 职责：
 * 1) 生成全屏 Overlay 窗口参数（覆盖状态栏/导航栏/刘海）；
 * 2) 生成/读取覆盖度量，供设备截图边缘像素判定与日志；
 * 3) 把锁屏 Activity 设为 edge-to-edge 全屏。
 *
 * 注意：这里只负责"盖满屏幕"的几何与窗口属性；"是否能拦截所有系统手势/最近任务"
 * 不由本类保证，需真机截图 + 输入测试判定。
 */
public final class LockSurface {

    public static final class Metrics {
        public int screenW;
        public int screenH;
        public int statusBar;
        public int navBar;
        public int overlayY;
        public int overlayH;
        public boolean coversStatusBar;
        public boolean coversNavBar;
        public boolean coversAll;
        public String desc;

        @Override public String toString() {
            return desc;
        }
    }

    private LockSurface() {}

    public static int statusBarHeight(Context c) {
        try {
            int id = c.getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (id > 0) return c.getResources().getDimensionPixelSize(id);
        } catch (Throwable ignored) {}
        return Math.round(24 * c.getResources().getDisplayMetrics().density);
    }

    private static int navBarHeight(Context c) {
        try {
            WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null && Build.VERSION.SDK_INT >= 30) {
                WindowMetrics wmtr = wm.getCurrentWindowMetrics();
                WindowInsets ins = wmtr.getWindowInsets();
                return ins.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom;
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    public static int[] screenSize(Context c) {
        try {
            WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null && Build.VERSION.SDK_INT >= 30) {
                android.graphics.Rect b = wm.getCurrentWindowMetrics().getBounds();
                return new int[]{b.width(), b.height()};
            }
            Display d = wm == null ? null : wm.getDefaultDisplay();
            if (d != null) {
                DisplayMetrics dm = new DisplayMetrics();
                d.getRealMetrics(dm);
                return new int[]{dm.widthPixels, dm.heightPixels};
            }
        } catch (Throwable ignored) {}
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    /** 全屏 Overlay 窗口参数：向上多铺一条状态栏高度，向下也多铺一条，保证状态栏被盖住。 */
    public static WindowManager.LayoutParams overlayParams(Context c) {
        int[] size = screenSize(c);
        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                type,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        p.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        if (Build.VERSION.SDK_INT >= 30) {
            p.setFitInsetsTypes(0);
            p.setFitInsetsIgnoringVisibility(true);
        }
        int sb = statusBarHeight(c);
        p.y = -sb;
        // 顶部向上多铺一条状态栏；底部必须止于屏幕底边，不能再多铺一条，
        // 否则内容整体下移、底部提示被裁到屏幕外。
        p.height = size[1] + sb;
        return p;
    }

    public static Metrics measure(Context c) {
        Metrics m = new Metrics();
        int[] size = screenSize(c);
        m.screenW = size[0];
        m.screenH = size[1];
        m.statusBar = statusBarHeight(c);
        m.navBar = navBarHeight(c);
        m.overlayY = -m.statusBar;
        m.overlayH = m.screenH + m.statusBar;
        // 覆盖判定：窗口从 -statusBar 开始，到 screenH + statusBar 结束
        m.coversStatusBar = m.overlayY <= 0;
        m.coversNavBar = (m.overlayY + m.overlayH) >= m.screenH;
        m.coversAll = m.coversStatusBar && m.coversNavBar;
        m.desc = "screen=" + m.screenW + "x" + m.screenH
                + " sb=" + m.statusBar + " nav=" + m.navBar
                + " overlay(y=" + m.overlayY + ",h=" + m.overlayH + ")"
                + " coversStatus=" + m.coversStatusBar
                + " coversNav=" + m.coversNavBar
                + " coversAll=" + m.coversAll;
        return m;
    }

    /**
     * 从锁屏悬浮窗安全启动 Activity（电话 / 设置 / 解除锁定页）：
     * 1) 若锚点 LockBaseActivity 在前台，优先借其启动以绕过 OEM 后台弹出限制；
     * 2) 否则常规 NEW_TASK 启动；在 Android 14+ 后台 BAL 受限或抛出异常时改用 PendingIntent 允许态拉起。
     */
    public static boolean startActivityFromOverlay(Context c, Intent intent, int reqCode) {
        if (c == null || intent == null) return false;
        if (cn.deepseek.rumian.LockBaseActivity.launchIntentIfResumed(intent)) {
            return true;
        }
        Intent copy = new Intent(intent);
        copy.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                PendingIntent pi = PendingIntent.getActivity(c, reqCode, copy,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                ActivityOptions opts = ActivityOptions.makeBasic();
                opts.setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                pi.send(c, 0, null, null, null, null, opts.toBundle());
                return true;
            } catch (Throwable ignored) {}
        }
        try {
            c.startActivity(copy);
            return true;
        } catch (Throwable t) {
            try {
                PendingIntent pi = PendingIntent.getActivity(c, reqCode, copy,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                pi.send();
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    /** 锁屏 Activity：edge-to-edge 全屏（状态栏/导航栏透明，内容铺到屏幕边缘）。 */
    public static void applyToActivity(Activity a) {
        try {
            Window w = a.getWindow();
            w.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false);
            } else {
                View decor = w.getDecorView();
                decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            }
            w.setStatusBarColor(0x00000000);
            w.setNavigationBarColor(0x00000000);
        } catch (Throwable ignored) {}
    }
}
