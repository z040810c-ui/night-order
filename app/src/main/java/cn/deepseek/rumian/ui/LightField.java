package cn.deepseek.rumian.ui;

import android.animation.ValueAnimator;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.view.animation.DecelerateInterpolator;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 窗口级统一光场总线：记录触摸光源坐标、消散强度与全局凝光流位移，
 * 让背景流光与卡片光感描边在交互时同步呼应，静止时零重绘零耗电。
 */
public final class LightField {

    public interface Listener {
        void onLightChanged(LightField field);
    }

    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private float x = -1000f;
    private float y = -1000f;
    private float intensity = 0f;
    private float shift = 0f;

    private ValueAnimator fadeAnim;
    private ValueAnimator shiftAnim;

    public float getX() { return x; }
    public float getY() { return y; }
    public float getIntensity() { return intensity; }
    public float getShift() { return shift; }

    public void addListener(Listener l) {
        if (l != null && !listeners.contains(l)) listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    public void onTouch(MotionEvent ev) {
        if (ev == null) return;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                if (fadeAnim != null) fadeAnim.cancel();
                x = ev.getX();
                y = ev.getY();
                intensity = 1f;
                notifyListeners();
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (intensity <= 0.01f) break;
                if (fadeAnim != null) fadeAnim.cancel();
                final float start = intensity;
                fadeAnim = ValueAnimator.ofFloat(start, 0f);
                fadeAnim.setDuration(480);
                fadeAnim.setInterpolator(new DecelerateInterpolator(1.6f));
                fadeAnim.addUpdateListener(a -> {
                    intensity = (float) a.getAnimatedValue();
                    notifyListeners();
                });
                fadeAnim.start();
                break;
        }
    }

    public void animateShift(float targetShift) {
        float clamped = Math.max(0f, Math.min(1f, targetShift));
        if (Math.abs(clamped - shift) < 0.002f) return;
        if (shiftAnim != null) shiftAnim.cancel();
        final float from = shift;
        shiftAnim = ValueAnimator.ofFloat(from, clamped);
        shiftAnim.setDuration(460);
        shiftAnim.setInterpolator(new DecelerateInterpolator(1.5f));
        shiftAnim.addUpdateListener(a -> {
            shift = (float) a.getAnimatedValue();
            notifyListeners();
        });
        shiftAnim.start();
    }

    public void stop() {
        if (fadeAnim != null) fadeAnim.cancel();
        if (shiftAnim != null) shiftAnim.cancel();
        intensity = 0f;
        listeners.clear();
    }

    private void notifyListeners() {
        for (Listener l : listeners) {
            l.onLightChanged(this);
        }
    }

    /** 沿视图树向上寻找最近的 LightRoot 并返回其光场控制器。 */
    public static LightField find(View v) {
        if (v == null) return null;
        if (v instanceof LightRoot) return ((LightRoot) v).getLightField();
        ViewParent p = v.getParent();
        while (p != null) {
            if (p instanceof LightRoot) return ((LightRoot) p).getLightField();
            p = p.getParent();
        }
        return null;
    }

    /** 寻找所属 LightRoot（用于坐标转换）。 */
    public static LightRoot findRoot(View v) {
        if (v == null) return null;
        if (v instanceof LightRoot) return (LightRoot) v;
        ViewParent p = v.getParent();
        while (p != null) {
            if (p instanceof LightRoot) return (LightRoot) p;
            p = p.getParent();
        }
        return null;
    }
}
