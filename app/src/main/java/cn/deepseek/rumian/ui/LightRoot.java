package cn.deepseek.rumian.ui;

import android.content.Context;
import android.view.MotionEvent;
import android.widget.FrameLayout;

/**
 * 凝光根容器：负责无侵入地采集全局触摸光源坐标，通过 LightField
 * 驱动背景光场与玻璃卡片的光感描边，不拦截任何子控件事件。
 */
public class LightRoot extends FrameLayout {

    private final LightField lightField = new LightField();

    public LightRoot(Context c) {
        super(c);
    }

    public LightField getLightField() {
        return lightField;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        lightField.onTouch(ev);
        return super.dispatchTouchEvent(ev);
    }

    @Override
    protected void onDetachedFromWindow() {
        lightField.stop();
        super.onDetachedFromWindow();
    }

    /** 兼容旧调用：光场通过各玻璃层自身绘制实现，保留空实现避免冗余重绘。 */
    public void bringLightToFront() { }
}
