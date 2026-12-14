package cn.deepseek.rumian;

import android.app.Activity;
import android.app.admin.DeviceAdminReceiver;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

/**
 * 可选防卸载保护（DeviceAdminReceiver）：开启后系统会灰掉「卸载」按钮。
 * 紧急恢复通道（RecoveryManager）可在不依赖任何服务的情况下主动解除激活。
 */
public class NightOrderDeviceAdmin extends DeviceAdminReceiver {

    public static ComponentName component(Context c) {
        return new ComponentName(c.getApplicationContext(), NightOrderDeviceAdmin.class);
    }

    public static boolean isActive(Context c) {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
            return dpm != null && dpm.isAdminActive(component(c));
        } catch (Throwable t) {
            return false;
        }
    }

    public static void requestEnable(Activity act) {
        if (act == null || act.isFinishing()) return;
        try {
            Intent i = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
            i.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component(act));
            i.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "开启后可防止锁机期间误卸载「夜序」；紧急恢复通道可随时自动解除。");
            act.startActivity(i);
        } catch (Throwable ignored) {}
    }

    public static boolean disable(Context c) {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
            ComponentName cn = component(c);
            if (dpm != null && dpm.isAdminActive(cn)) {
                dpm.removeActiveAdmin(cn);
                android.util.Log.i("NightOrder", "EVENT=DEVICE_ADMIN_REMOVED");
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }
}
