package cn.deepseek.rumian.ui;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import com.oplus.animation.OplusViewSeamless;

/**
 * ColorOS 16.1+ View 无缝过渡动画（一镜到底）安全封装。
 * 对 {@link OplusViewSeamless} 的直接引用完全隔离在内部类 OplusBridge 中，
 * 在非 ColorOS 或低版本机型上不会触发 VerifyError / NoClassDefFoundError，自动平滑回退系统默认转场。
 */
public final class SeamlessTransition {

    /** 对应 OplusViewSeamless.OS_16_0_BASE = 37000，避免直接加载厂商类做版本阈值判断。 */
    public static final int OS_16_0_BASE = 37000;

    private static volatile Boolean sdkClassPresent;
    private static volatile int detectedVersion = -1;

    private SeamlessTransition() {}

    /** 纯 JVM 可测的版本门槛判定：ColorOS 16.0 基线以上（> 37000）才启用。 */
    public static boolean isVersionEligible(int version) {
        return version > OS_16_0_BASE;
    }

    /** 检测当前运行时 ROM 是否提供 OplusViewSeamless 系统接口。 */
    public static boolean isSdkClassPresent() {
        Boolean cached = sdkClassPresent;
        if (cached != null) return cached;
        boolean ok;
        try {
            Class.forName("com.oplus.animation.OplusViewSeamless", false,
                    SeamlessTransition.class.getClassLoader());
            ok = true;
        } catch (Throwable ignored) {
            ok = false;
        }
        sdkClassPresent = ok;
        return ok;
    }

    /**
     * 使用 View 无缝动画启动目标 Activity；若当前设备不支持或准备失败，自动降级为标准 startActivity。
     */
    public static void startActivity(Activity act, View sourceView, Intent intent,
                                     float cornerRadiusPx, int fillColor, boolean viewWithAlpha) {
        if (act == null || intent == null) return;
        if (sourceView != null && isSdkClassPresent()) {
            try {
                Bundle bundle = OplusBridge.prepareOpenBundle(
                        act, sourceView, cornerRadiusPx, fillColor, viewWithAlpha);
                if (bundle != null) {
                    act.startActivity(intent, bundle);
                    return;
                }
            } catch (Throwable ignored) {
                // 非兼容 ROM / 方法签名差异统一回退标准跳转
            }
        }
        act.startActivity(intent);
        AppTransitions.applyPageEnter(act);
    }

    /** 列表/页面滚动时主动结束当前无缝返回动画，防止回弹冲突。 */
    public static boolean finishCurrentAnimation() {
        if (!isSdkClassPresent()) return false;
        try {
            return OplusBridge.finishCurrentAnimation();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 当返回时原卡片位置/内容结构发生变化时，指定退场采用平滑 alpha 淡出。 */
    public static void setForceLeashAlphaOut(Activity act, boolean force) {
        if (act == null || !isSdkClassPresent()) return;
        try {
            OplusBridge.setForceLeashAlphaOut(act, force);
        } catch (Throwable ignored) {
        }
    }

    /** 运行诊断信息文本，显示当前设备是否启用 ColorOS View 无缝动画及版本号。 */
    public static String statusLabel() {
        if (isSdkClassPresent()) {
            try {
                int ver = OplusBridge.getVersion();
                detectedVersion = ver;
                if (isVersionEligible(ver)) {
                    return "ColorOS View 无缝动画 (v" + ver + ")";
                }
            } catch (Throwable ignored) {
            }
        }
        return "系统默认转场（当前系统不支持或非 ColorOS 16.1+）";
    }

    public static int getLastDetectedVersion() {
        return detectedVersion;
    }

    /** 严格隔离厂商 compileOnly 类引用，确保外层类在任何 Android 机型安全加载。 */
    private static final class OplusBridge {
        private static Bundle prepareOpenBundle(Activity act, View view, float cornerRadiusPx,
                                                int fillColor, boolean viewWithAlpha) {
            int version = OplusViewSeamless.getVersion();
            detectedVersion = version;
            if (!isVersionEligible(version)) return null;

            Bundle bundle = new Bundle();
            bundle.putBoolean(OplusViewSeamless.VIEW_SEAMLESS_OPEN, true);
            bundle.putFloat(OplusViewSeamless.BUNDLE_RADIUS, Math.max(0f, cornerRadiusPx));
            bundle.putBoolean(OplusViewSeamless.BUNDLE_ALPHA_OUT_ON_POSITION_CHANGE, true);
            if (fillColor != 0) {
                bundle.putInt(OplusViewSeamless.BUNDLE_COLOR, fillColor);
            }
            if (viewWithAlpha) {
                bundle.putBoolean(OplusViewSeamless.BUNDLE_VIEW_WITH_ALPHA, true);
            }
            boolean supported = OplusViewSeamless.setSeamlessView(view, act, bundle, null);
            return supported ? bundle : null;
        }

        private static boolean finishCurrentAnimation() {
            return OplusViewSeamless.finishCurrentAnimation();
        }

        private static void setForceLeashAlphaOut(Activity act, boolean force) {
            OplusViewSeamless.setForceLeashAlphaOut(act, force);
        }

        private static int getVersion() {
            return OplusViewSeamless.getVersion();
        }
    }
}
