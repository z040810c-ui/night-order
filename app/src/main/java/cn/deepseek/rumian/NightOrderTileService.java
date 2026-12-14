package cn.deepseek.rumian;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import cn.deepseek.rumian.core.LockManager;

/** 下拉控制中心快捷磁贴：未锁时一键开启 30 分钟立即锁机；锁定时点击进入解锁流程。 */
public class NightOrderTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        syncTile();
    }

    @Override
    public void onClick() {
        super.onClick();
        boolean locked = Prefs.lockedNow(this);
        if (!locked) {
            if (!Settings.canDrawOverlays(this)) {
                launchActivity(new Intent(this, MainActivity.class));
                return;
            }
            long sid = LockManager.startManualLock(this, 30 * 60_000L, LockManager.Source.LOCK_PAGE);
            if (sid >= 0) {
                syncTile();
                NightOrderWidgetProvider.requestUpdate(this);
                return;
            }
            launchActivity(new Intent(this, MainActivity.class));
        } else {
            Intent unlock = new Intent(this, EmergencyUnlockActivity.class);
            launchActivity(unlock);
        }
    }

    private void syncTile() {
        Tile t = getQsTile();
        if (t == null) return;
        boolean locked = Prefs.lockedNow(this);
        t.setState(locked ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel(locked ? "夜序 · 锁机中" : "夜序 · 锁 30 分");
        if (Build.VERSION.SDK_INT >= 29) {
            t.setSubtitle(locked ? "点击解除" : Prefs.fmt(Prefs.startMin(this)) + "–" + Prefs.fmt(Prefs.endMin(this)));
        }
        try { t.updateTile(); } catch (Throwable ignored) {}
    }

    private void launchActivity(Intent intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                PendingIntent pi = PendingIntent.getActivity(this, 730, intent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                startActivityAndCollapse(pi);
            } else {
                startActivityAndCollapse(intent);
            }
        } catch (Throwable t) {
            try { startActivity(intent); } catch (Throwable ignored) {}
        }
    }
}
