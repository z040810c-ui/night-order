package cn.deepseek.rumian.core;

import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import cn.deepseek.rumian.LockService;

/**
 * D5 健康探测（v4 §10）。
 *
 * H-a 服务/心跳、H-b 悬浮窗权限、H-c 真实 addView 探针（800ms 内 attach + token 回读 + remove 验证）、H-d 状态回读。
 * 探针只证明 Overlay 窗口能力，不证明全屏覆盖与触摸拦截（后者由 C 组设备测试判定）。
 */
public final class HealthProbe {

    public static final long PROBE_TIMEOUT_MS = 800L;

    public static final class Result {
        public boolean ha;
        public boolean hb;
        public boolean hc;
        public boolean hd;
        public String detail = "";
        public long costMs;

        public boolean healthy() { return ha && hb && hc && hd; }

        @Override public String toString() {
            return "ha=" + ha + " hb=" + hb + " hc=" + hc + " hd=" + hd
                    + " cost=" + costMs + "ms detail=" + detail;
        }
    }

    private HealthProbe() {}

    public static Result check(Context c) {
        long t0 = System.currentTimeMillis();
        Result r = new Result();
        // H-a
        r.ha = LockService.isServiceAlive() && LockService.heartbeatAgeMs() < 5000;
        // H-b
        r.hb = Settings.canDrawOverlays(c);
        String detail = "hb=" + r.hb;
        if (r.hb) {
            ProbeOutcome po = probe(c);
            r.hc = po.attached;
            detail += " probe=" + po.detail;
            // H-d：探针必须成功移除且无残留错误
            r.hd = r.hc && po.removed && LockService.overlayError() == null;
        } else {
            detail += " probe=skipped(no permission)";
        }
        r.detail = detail;
        r.costMs = System.currentTimeMillis() - t0;
        return r;
    }

    private static final class ProbeOutcome {
        boolean attached;
        boolean removed;
        String detail;
    }

    /** 在主线程添加 1×1 探针窗口；成功条件：addView 无异常 + onAttachedToWindow + token 非空。 */
    private static ProbeOutcome probe(final Context c) {
        final ProbeOutcome out = new ProbeOutcome();
        final Handler main = new Handler(Looper.getMainLooper());
        final CountDownLatch addLatch = new CountDownLatch(1);
        final AtomicBoolean attached = new AtomicBoolean(false);
        final AtomicReference<String> error = new AtomicReference<>(null);
        final View[] viewRef = new View[1];
        final WindowManager[] wmRef = new WindowManager[1];

        main.post(() -> {
            try {
                WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
                wmRef[0] = wm;
                final View probe = new View(c) {
                    @Override protected void onAttachedToWindow() {
                        super.onAttachedToWindow();
                        attached.set(true);
                        addLatch.countDown();
                    }
                };
                viewRef[0] = probe;
                int type = Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE;
                int size = Math.max(1, Math.round(c.getResources().getDisplayMetrics().density));
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        size, size, type,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP | Gravity.START;
                lp.x = 0;
                lp.y = 0;
                lp.alpha = 0.01f;
                wm.addView(probe, lp);
                // 兜底：若 onAttached 没触发，800ms 内 token 回读
                probe.postDelayed(() -> {
                    if (probe.isAttachedToWindow() && probe.getWindowToken() != null) {
                        attached.set(true);
                    }
                    addLatch.countDown();
                }, PROBE_TIMEOUT_MS - 100);
            } catch (Throwable t) {
                error.set(String.valueOf(t));
                addLatch.countDown();
            }
        });

        try { addLatch.await(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS); }
        catch (InterruptedException ignored) {}

        final boolean addOk = attached.get();
        out.attached = addOk;
        out.detail = addOk ? "attached" : ("add failed: " + (error.get() == null ? "timeout" : error.get()));

        // remove 验证（失败则再尝试一次 removeView）
        out.removed = false;
        if (viewRef[0] != null && wmRef[0] != null) {
            final CountDownLatch rm = new CountDownLatch(1);
            final AtomicBoolean removed = new AtomicBoolean(false);
            final AtomicReference<String> rmErr = new AtomicReference<>(null);
            main.post(() -> {
                try {
                    wmRef[0].removeViewImmediate(viewRef[0]);
                    removed.set(!viewRef[0].isAttachedToWindow());
                } catch (Throwable t) {
                    try {
                        wmRef[0].removeView(viewRef[0]);
                        removed.set(!viewRef[0].isAttachedToWindow());
                    } catch (Throwable t2) {
                        rmErr.set(String.valueOf(t) + "/" + t2);
                    }
                } finally {
                    rm.countDown();
                }
            });
            try { rm.await(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
            out.removed = removed.get();
            if (!out.removed) {
                out.detail += "; remove failed " + (rmErr.get() == null ? "(still attached)" : rmErr.get());
            }
        }
        Log.i("rumian", "HealthProbe " + out.detail);
        return out;
    }
}
