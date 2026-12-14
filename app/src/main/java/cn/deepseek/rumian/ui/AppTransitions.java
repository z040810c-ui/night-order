package cn.deepseek.rumian.ui;

import android.app.Activity;
import android.os.Build;

import cn.deepseek.rumian.R;

/** 全应用统一丝滑页面/模态转场封装（兼容 API 26–35）。 */
public final class AppTransitions {

    private AppTransitions() {}

    public static void applyPageEnter(Activity act) {
        if (act == null) return;
        applyOpen(act, R.anim.page_enter, R.anim.page_exit);
    }

    public static void applyPageExit(Activity act) {
        if (act == null) return;
        applyClose(act, R.anim.page_pop_enter, R.anim.page_pop_exit);
    }

    public static void applyModalEnter(Activity act) {
        if (act == null) return;
        applyOpen(act, R.anim.modal_fade_in, android.R.anim.fade_out);
    }

    public static void applyModalExit(Activity act) {
        if (act == null) return;
        applyClose(act, android.R.anim.fade_in, R.anim.modal_fade_out);
    }

    public static void applyNoAnim(Activity act) {
        if (act == null) return;
        applyOpen(act, 0, 0);
        applyClose(act, 0, 0);
    }

    @SuppressWarnings("deprecation")
    private static void applyOpen(Activity act, int enterRes, int exitRes) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                act.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, enterRes, exitRes);
            } else {
                act.overridePendingTransition(enterRes, exitRes);
            }
        } catch (Throwable ignored) {}
    }

    @SuppressWarnings("deprecation")
    private static void applyClose(Activity act, int enterRes, int exitRes) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                act.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, enterRes, exitRes);
            } else {
                act.overridePendingTransition(enterRes, exitRes);
            }
        } catch (Throwable ignored) {}
    }
}
