package cn.deepseek.rumian;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import cn.deepseek.rumian.ui.AuroraView;
import cn.deepseek.rumian.ui.LightRoot;
import cn.deepseek.rumian.ui.ShimmerText;
import cn.deepseek.rumian.ui.UiKit;

/** 品牌启动页：凝光入眠光腔 + Orbit N + 夜序星光字标。 */
public class SplashActivity extends Activity {

    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean launched = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        UiKit.enableEdgeToEdge(this);

        LightRoot root = new LightRoot(this);
        root.addView(new AuroraView(this, AuroraView.STYLE_LOCK), new FrameLayout.LayoutParams(-1, -1));

        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);

        FrameLayout logoHalo = new FrameLayout(this);
        logoHalo.setBackground(UiKit.glassLayerPill(this, 0x261B2742, 0x160C1324, 0x5CE2ECFF, 32));
        ImageView symbol = new ImageView(this);
        symbol.setImageResource(R.drawable.ic_launcher_foreground);
        symbol.setScaleType(ImageView.ScaleType.FIT_CENTER);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(dp(84), dp(84));
        slp.gravity = Gravity.CENTER;
        logoHalo.addView(symbol, slp);
        center.addView(logoHalo, new LinearLayout.LayoutParams(dp(116), dp(116)));

        ShimmerText title = new ShimmerText(this);
        title.setText("夜序");
        title.setTextSize(32);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setGravity(Gravity.CENTER);
        title.setLetterSpacing(0.14f);
        title.setPadding(0, dp(26), 0, 0);
        center.addView(title);

        TextView en = UiKit.text(this, "NIGHT ORDER", 10.5f, UiKit.C1);
        en.setGravity(Gravity.CENTER);
        en.setLetterSpacing(0.24f);
        en.setPadding(0, dp(6), 0, 0);
        center.addView(en);

        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-2, -2);
        clp.gravity = Gravity.CENTER;
        root.addView(center, clp);

        center.setAlpha(0f);
        center.setScaleX(0.92f);
        center.setScaleY(0.92f);
        setContentView(root);
        center.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(460)
                .setInterpolator(new DecelerateInterpolator(1.6f))
                .start();
        ui.postDelayed(this::goMain, 850);
    }

    private void goMain() {
        if (launched || isFinishing()) return;
        launched = true;
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(i);
        finish();
        cn.deepseek.rumian.ui.AppTransitions.applyModalEnter(this);
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
