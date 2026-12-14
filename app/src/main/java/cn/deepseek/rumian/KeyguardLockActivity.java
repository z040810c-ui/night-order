package cn.deepseek.rumian;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.transition.TransitionManager;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.Map;

import cn.deepseek.rumian.audio.SleepNoiseDsp;
import cn.deepseek.rumian.ui.AppTransitions;
import cn.deepseek.rumian.ui.AuroraView;
import cn.deepseek.rumian.ui.LightRoot;
import cn.deepseek.rumian.ui.LockMoonDialView;
import cn.deepseek.rumian.ui.MiniWaveView;
import cn.deepseek.rumian.ui.NavIcons;
import cn.deepseek.rumian.ui.ThemeTokens;
import cn.deepseek.rumian.ui.UiKit;

/**
 * 系统锁屏伴侣页：锁机期间熄屏再亮屏时，在系统 Keyguard 之上展示月环星轨指针表盘与白噪音控制。
 * 不请求 turnScreenOn，绝不主动点亮屏幕；系统一经指纹/密码解锁即自动退出交回 LockService 悬浮窗。
 */
public class KeyguardLockActivity extends Activity implements LockService.NoiseObserver {

    private static volatile WeakReference<KeyguardLockActivity> CURRENT = new WeakReference<>(null);
    private static volatile long lastLaunchAtEl = 0L;

    public static boolean isVisible() {
        KeyguardLockActivity a = CURRENT.get();
        return a != null && !a.isFinishing() && !a.isDestroyed();
    }

    public static void launchSilent(Context c) {
        if (c == null) return;
        long nowEl = SystemClock.elapsedRealtime();
        if (nowEl - lastLaunchAtEl < 800L && isVisible()) return;
        lastLaunchAtEl = nowEl;
        try {
            Intent i = new Intent(c, KeyguardLockActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            c.startActivity(i);
        } catch (Throwable ignored) {}
    }

    public static void finishCurrent() {
        KeyguardLockActivity a = CURRENT.get();
        if (a == null) return;
        a.runOnUiThread(() -> {
            if (!a.isFinishing() && !a.isDestroyed()) {
                a.finishNoAnim();
            }
        });
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private View scrimView;
    private int currentScrimColor = 0x2203050A;
    private android.animation.ValueAnimator scrimAnim;
    private LinearLayout topMetaRow, ritualsCard, noisePickerRow, noiseSubRow, hintWrap;
    private TextView topMetaView, remainView, minimalHintView;
    private LockMoonDialView moonDialView;
    private MiniWaveView noiseWaveView;
    private View noiseChevronView;
    private TextView noisePresetView, noiseToggleBtn, noiseSubLabelView, noiseTimerBtn;
    private final Map<SleepNoiseDsp.Preset, TextView> noisePresetChips = new LinkedHashMap<>();

    private boolean minimalClockMode = false;
    private boolean noisePickerExpanded = false;
    private Boolean lastNoisePlaying = null;
    private long noiseFeedbackUntilEl = 0L;
    private String noiseFeedbackText = null;
    private BroadcastReceiver userPresentReceiver;

    private final Runnable refreshTick = new Runnable() {
        @Override public void run() {
            if (isFinishing() || isDestroyed()) return;
            if (!shouldStayVisible()) {
                finishNoAnim();
                return;
            }
            if (topMetaView != null) {
                topMetaView.setText(LockService.companionTopMetaText());
            }
            if (remainView != null) {
                remainView.setText(LockService.companionRemainText(KeyguardLockActivity.this));
            }
            if (moonDialView != null) {
                moonDialView.setProgress(LockService.companionProgressRatio(KeyguardLockActivity.this));
            }
            ui.postDelayed(this, 1000L);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CURRENT = new WeakReference<>(this);

        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
        } else {
            @SuppressWarnings("deprecation")
            int flag = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED;
            getWindow().addFlags(flag);
        }
        UiKit.enableEdgeToEdge(this);
        AppTransitions.applyNoAnim(this);

        buildUi();
        registerUserPresentReceiver();
    }

    @Override protected void onStart() {
        super.onStart();
        LockService.registerNoiseObserver(this);
    }

    @Override protected void onResume() {
        super.onResume();
        if (!shouldStayVisible()) {
            finishNoAnim();
            return;
        }
        applyNoiseState(LockService.getNoiseUiState());
        ui.removeCallbacks(refreshTick);
        ui.post(refreshTick);
    }

    @Override protected void onPause() {
        ui.removeCallbacks(refreshTick);
        super.onPause();
    }

    @Override protected void onStop() {
        LockService.unregisterNoiseObserver(this);
        super.onStop();
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (scrimAnim != null) {
            scrimAnim.cancel();
            scrimAnim = null;
        }
        if (userPresentReceiver != null) {
            try { unregisterReceiver(userPresentReceiver); } catch (Throwable ignored) {}
            userPresentReceiver = null;
        }
        if (CURRENT.get() == this) CURRENT = new WeakReference<>(null);
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (minimalClockMode) {
            setMinimalClockMode(false);
        } else {
            requestUnlockKeyguard();
        }
    }

    @Override public void onNoiseChanged(LockService.NoiseUiState s) {
        ui.post(() -> applyNoiseState(s));
    }

    private void finishNoAnim() {
        finish();
        AppTransitions.applyNoAnim(this);
    }

    private boolean isKeyguardLocked() {
        try {
            KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            return km != null && km.isKeyguardLocked();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean shouldStayVisible() {
        if (!Prefs.coverKeyguard(this)) return false;
        if (!isKeyguardLocked()) return false;
        if (cn.deepseek.rumian.core.RecoveryManager.isRecoveryInProgress(this)) return false;
        long now = System.currentTimeMillis();
        if (Prefs.isTempPassActive(this) || now < Prefs.bypassUntil(this)) return false;
        return LockService.isFormalLockedNow()
                || cn.deepseek.rumian.core.ManualLock.isActive(this)
                || Prefs.sandboxUntil(this) > now;
    }

    private void registerUserPresentReceiver() {
        userPresentReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (intent != null && Intent.ACTION_USER_PRESENT.equals(intent.getAction())) {
                    finishNoAnim();
                }
            }
        };
        IntentFilter f = new IntentFilter(Intent.ACTION_USER_PRESENT);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(userPresentReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(userPresentReceiver, f);
            }
        } catch (Throwable ignored) {}
    }

    private void buildUi() {
        final ThemeTokens dt = ThemeTokens.dark();
        LightRoot root = new LightRoot(this);
        root.addView(new AuroraView(this, AuroraView.STYLE_LOCK), new FrameLayout.LayoutParams(-1, -1));

        scrimView = new View(this);
        currentScrimColor = 0x2203050A;
        scrimView.setBackgroundColor(currentScrimColor);
        root.addView(scrimView, new FrameLayout.LayoutParams(-1, -1));

        root.setOnClickListener(v -> {
            if (minimalClockMode) setMinimalClockMode(false);
        });

        final LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(24), dp(36), dp(24), dp(26));

        // 1. 顶部居中状态栏
        topMetaRow = new LinearLayout(this);
        topMetaRow.setOrientation(LinearLayout.HORIZONTAL);
        topMetaRow.setGravity(Gravity.CENTER);
        topMetaRow.addView(NavIcons.view(this, NavIcons.MOON, 13, dt.accent));
        topMetaView = UiKit.text(this, LockService.companionTopMetaText(), 12f, dt.sub);
        topMetaView.setLetterSpacing(0.04f);
        topMetaView.setGravity(Gravity.CENTER_VERTICAL);
        topMetaView.setMaxLines(1);
        topMetaView.setEllipsize(TextUtils.TruncateAt.END);
        topMetaView.setPadding(dp(6), 0, 0, 0);
        topMetaRow.addView(topMetaView);
        col.addView(topMetaRow, new LinearLayout.LayoutParams(-1, -2));

        col.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 0.45f));

        // 2. 中央精密月环指针表盘
        moonDialView = new LockMoonDialView(this);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(284), dp(284));
        dlp.gravity = Gravity.CENTER_HORIZONTAL;
        moonDialView.setOnClickListener(v -> {
            pulseTap(moonDialView);
            setMinimalClockMode(!minimalClockMode);
        });
        col.addView(moonDialView, dlp);

        remainView = new TextView(this);
        remainView.setTextColor(dt.sub);
        remainView.setTextSize(12.5f);
        remainView.setGravity(Gravity.CENTER);
        remainView.setPadding(0, dp(12), 0, 0);
        remainView.setText(LockService.companionRemainText(this));
        col.addView(remainView, new LinearLayout.LayoutParams(-1, -2));

        minimalHintView = UiKit.text(this, "轻触屏幕恢复", 11.5f, dt.muted);
        minimalHintView.setAlpha(0.65f);
        minimalHintView.setGravity(Gravity.CENTER);
        minimalHintView.setPadding(0, dp(10), 0, 0);
        minimalHintView.setVisibility(View.GONE);
        col.addView(minimalHintView);

        col.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1f));

        // 3. 白噪音控制灵动胶囊（与 LockService 同源控制）
        ritualsCard = new LinearLayout(this);
        ritualsCard.setOrientation(LinearLayout.VERTICAL);
        updateRitualCardSurface(false);
        ritualsCard.setPadding(dp(16), dp(12), dp(16), dp(12));

        LinearLayout noiseMainRow = new LinearLayout(this);
        noiseMainRow.setOrientation(LinearLayout.HORIZONTAL);
        noiseMainRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout noiseTrigger = new LinearLayout(this);
        noiseTrigger.setOrientation(LinearLayout.HORIZONTAL);
        noiseTrigger.setGravity(Gravity.CENTER_VERTICAL);
        noiseTrigger.setPadding(dp(4), dp(6), dp(8), dp(6));
        noiseTrigger.setMinimumHeight(dp(38));
        GradientDrawable trigMask = new GradientDrawable();
        trigMask.setColor(0xFFFFFFFF);
        trigMask.setCornerRadius(dp(16));
        noiseTrigger.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x22FFFFFF), null, trigMask));

        noiseWaveView = new MiniWaveView(this);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-2, -2);
        wlp.rightMargin = dp(10);
        noiseTrigger.addView(noiseWaveView, wlp);

        noisePresetView = UiKit.text(this, "细雨轻落", 14f, dt.text);
        noisePresetView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        noiseTrigger.addView(noisePresetView);

        noiseChevronView = createChevronView(dt.muted);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(dp(14), dp(14));
        chLp.leftMargin = dp(7);
        noiseTrigger.addView(noiseChevronView, chLp);

        noiseTrigger.setOnClickListener(v -> {
            pulseTap(noiseTrigger);
            toggleNoisePicker();
        });
        noiseMainRow.addView(noiseTrigger, new LinearLayout.LayoutParams(0, -2, 1f));

        noiseToggleBtn = UiKit.text(this, "播放", 12.5f, dt.text);
        noiseToggleBtn.setGravity(Gravity.CENTER);
        noiseToggleBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        noiseToggleBtn.setPadding(dp(14), dp(6), dp(14), dp(6));
        noiseToggleBtn.setOnClickListener(v -> {
            pulseTap(noiseToggleBtn);
            LockService.companionToggleNoise(this);
        });
        noiseMainRow.addView(noiseToggleBtn);
        ritualsCard.addView(noiseMainRow);

        noisePickerRow = new LinearLayout(this);
        noisePickerRow.setOrientation(LinearLayout.HORIZONTAL);
        noisePickerRow.setGravity(Gravity.CENTER_VERTICAL);
        noisePickerRow.setPadding(0, dp(10), 0, dp(2));
        noisePickerRow.setVisibility(View.GONE);
        SleepNoiseDsp.Preset[] all = SleepNoiseDsp.Preset.values();
        for (int i = 0; i < all.length; i++) {
            final SleepNoiseDsp.Preset preset = all[i];
            TextView chip = UiKit.text(this, shortLabel(preset), 12f, dt.sub);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(4), dp(8), dp(4), dp(8));
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            chip.setOnClickListener(v -> {
                pulseTap(chip);
                showFeedback("正在播放 · " + preset.subtitle);
                LockService.companionSelectPreset(this, preset);
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) clp.leftMargin = dp(6);
            noisePickerRow.addView(chip, clp);
            noisePresetChips.put(preset, chip);
        }
        ritualsCard.addView(noisePickerRow);

        noiseSubRow = new LinearLayout(this);
        noiseSubRow.setOrientation(LinearLayout.HORIZONTAL);
        noiseSubRow.setGravity(Gravity.CENTER_VERTICAL);
        noiseSubRow.setPadding(0, dp(9), 0, 0);
        noiseSubRow.setVisibility(View.GONE);
        noiseSubLabelView = UiKit.text(this, "系统媒体已同步 · 睡着自动停播", 11f, dt.muted);
        noiseSubRow.addView(noiseSubLabelView, new LinearLayout.LayoutParams(0, -2, 1f));

        noiseTimerBtn = UiKit.text(this, "手表托管 ›", 11.5f, dt.accent);
        noiseTimerBtn.setPadding(dp(8), dp(4), dp(4), dp(4));
        GradientDrawable tMask = new GradientDrawable();
        tMask.setColor(0xFFFFFFFF);
        tMask.setCornerRadius(dp(12));
        noiseTimerBtn.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x24E4C590), null, tMask));
        noiseTimerBtn.setOnClickListener(v -> {
            pulseTap(noiseTimerBtn);
            LockService.companionCycleTimer(this);
            ui.postDelayed(() -> {
                LockService.NoiseUiState st = LockService.getNoiseUiState();
                showFeedback("已切为：" + st.timerLabel);
            }, 80L);
        });
        noiseSubRow.addView(noiseTimerBtn);
        ritualsCard.addView(noiseSubRow);

        col.addView(ritualsCard, new LinearLayout.LayoutParams(-1, -2));

        // 4. 底部轻提示胶囊：点按唤起系统解锁以使用白名单或设置
        hintWrap = new LinearLayout(this);
        hintWrap.setOrientation(LinearLayout.VERTICAL);
        hintWrap.setGravity(Gravity.CENTER_HORIZONTAL);
        hintWrap.setPadding(0, dp(16), 0, 0);

        TextView unlockHint = UiKit.text(this, "解锁屏幕后可使用白名单与设置", 12f, dt.muted);
        unlockHint.setGravity(Gravity.CENTER);
        unlockHint.setPadding(dp(18), dp(10), dp(18), dp(10));
        GradientDrawable hMask = new GradientDrawable();
        hMask.setColor(0xFFFFFFFF);
        hMask.setCornerRadius(dp(18));
        unlockHint.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x18FFFFFF), null, hMask));
        unlockHint.setOnClickListener(v -> {
            pulseTap(unlockHint);
            requestUnlockKeyguard();
        });
        hintWrap.addView(unlockHint, new LinearLayout.LayoutParams(-2, -2));
        col.addView(hintWrap, new LinearLayout.LayoutParams(-1, -2));

        root.addView(col, new FrameLayout.LayoutParams(-1, -1));
        root.bringLightToFront();
        setContentView(root);
        UiKit.applySystemBarAppearance(this);

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int topIn, botIn;
            if (Build.VERSION.SDK_INT >= 30) {
                topIn = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout()).top;
                botIn = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.navigationBars()).bottom;
            } else {
                topIn = insets.getSystemWindowInsetTop();
                botIn = insets.getSystemWindowInsetBottom();
            }
            col.setPadding(dp(24), topIn + dp(18), dp(24), botIn + dp(16));
            return insets;
        });
    }

    private void requestUnlockKeyguard() {
        try {
            KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            if (km != null && Build.VERSION.SDK_INT >= 26) {
                km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
                    @Override public void onDismissSucceeded() {
                        finishNoAnim();
                    }
                });
            }
        } catch (Throwable ignored) {}
    }

    private void applyNoiseState(LockService.NoiseUiState s) {
        if (s == null || noisePresetView == null) return;
        ThemeTokens dt = ThemeTokens.dark();
        SleepNoiseDsp.Preset p = s.preset != null ? s.preset : SleepNoiseDsp.Preset.RAIN;
        boolean playing = s.playing;

        noisePresetView.setText(p.title);
        if (noiseWaveView != null) noiseWaveView.setPlaying(playing);
        if (moonDialView != null) moonDialView.setPlaying(playing);

        if (lastNoisePlaying == null || lastNoisePlaying != playing) {
            lastNoisePlaying = playing;
            updateRitualCardSurface(playing);
            if (ritualsCard != null && ritualsCard.isLaidOut()) {
                TransitionManager.beginDelayedTransition(ritualsCard);
            }
            if (noiseToggleBtn != null) {
                noiseToggleBtn.setText(playing ? "暂停" : "播放");
                noiseToggleBtn.setTextColor(playing ? dt.accent : dt.text);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(playing ? dt.accentSoft : 0x1CFFFFFF);
                bg.setCornerRadius(dp(16));
                if (playing) bg.setStroke(Math.max(1, dp(0.9f)), dt.accentBorder);
                GradientDrawable mask = new GradientDrawable();
                mask.setColor(0xFFFFFFFF);
                mask.setCornerRadius(dp(16));
                noiseToggleBtn.setBackground(new RippleDrawable(
                        ColorStateList.valueOf(playing ? 0x33E4C590 : 0x26FFFFFF),
                        bg, mask));
            }
        }

        if (noiseSubRow != null) {
            noiseSubRow.setVisibility(playing ? View.VISIBLE : View.GONE);
        }
        if (noiseSubLabelView != null) {
            if (noiseFeedbackText != null && SystemClock.elapsedRealtime() < noiseFeedbackUntilEl) {
                noiseSubLabelView.setText(noiseFeedbackText);
            } else {
                noiseSubLabelView.setText(p.subtitle + " · 系统媒体已同步");
            }
        }
        if (noiseTimerBtn != null) {
            noiseTimerBtn.setText((s.timerLabel != null ? s.timerLabel : "手表托管") + " ›");
        }
        for (Map.Entry<SleepNoiseDsp.Preset, TextView> e : noisePresetChips.entrySet()) {
            TextView chip = e.getValue();
            if (chip == null) continue;
            boolean selected = (e.getKey() == p);
            chip.setTextColor(selected ? dt.accent : dt.sub);
            GradientDrawable cbg = new GradientDrawable();
            cbg.setColor(selected ? dt.accentSoft : 0x12FFFFFF);
            cbg.setCornerRadius(dp(14));
            if (selected) cbg.setStroke(Math.max(1, dp(0.8f)), dt.accentBorder);
            GradientDrawable cmask = new GradientDrawable();
            cmask.setColor(0xFFFFFFFF);
            cmask.setCornerRadius(dp(14));
            chip.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(selected ? 0x2EE4C590 : 0x20FFFFFF),
                    cbg, cmask));
        }
    }

    private void setMinimalClockMode(boolean minimal) {
        minimalClockMode = minimal;
        int vis = minimal ? View.GONE : View.VISIBLE;
        if (topMetaRow != null) topMetaRow.setVisibility(vis);
        if (ritualsCard != null) ritualsCard.setVisibility(vis);
        if (hintWrap != null) hintWrap.setVisibility(vis);
        if (minimalHintView != null) minimalHintView.setVisibility(minimal ? View.VISIBLE : View.GONE);
        if (moonDialView != null) moonDialView.setMinimalMode(minimal);

        int targetScrim = minimal ? 0xE4020306 : 0x2203050A;
        if (scrimView != null && currentScrimColor != targetScrim) {
            if (scrimAnim != null) scrimAnim.cancel();
            final int startColor = currentScrimColor;
            scrimAnim = android.animation.ValueAnimator.ofObject(
                    new android.animation.ArgbEvaluator(), startColor, targetScrim);
            scrimAnim.setDuration(260L);
            scrimAnim.addUpdateListener(a -> {
                currentScrimColor = (Integer) a.getAnimatedValue();
                if (scrimView != null) scrimView.setBackgroundColor(currentScrimColor);
            });
            scrimAnim.start();
        }
        if (remainView != null) {
            remainView.animate().alpha(minimal ? 0.45f : 1.0f).setDuration(260L).start();
        }
    }

    private void toggleNoisePicker() {
        noisePickerExpanded = !noisePickerExpanded;
        if (ritualsCard != null) {
            TransitionManager.beginDelayedTransition(ritualsCard);
        }
        if (noisePickerRow != null) {
            noisePickerRow.setVisibility(noisePickerExpanded ? View.VISIBLE : View.GONE);
        }
        if (noiseChevronView != null) {
            noiseChevronView.animate()
                    .rotation(noisePickerExpanded ? 180f : 0f)
                    .setDuration(220L)
                    .setInterpolator(new DecelerateInterpolator(1.8f))
                    .start();
        }
    }

    private void showFeedback(String msg) {
        noiseFeedbackText = msg;
        noiseFeedbackUntilEl = SystemClock.elapsedRealtime() + 2000L;
        if (noiseSubLabelView != null && msg != null) {
            noiseSubLabelView.setText(msg);
        }
        ui.postDelayed(() -> {
            if (SystemClock.elapsedRealtime() >= noiseFeedbackUntilEl) {
                noiseFeedbackText = null;
                applyNoiseState(LockService.getNoiseUiState());
            }
        }, 2050L);
    }

    private void updateRitualCardSurface(boolean playing) {
        if (ritualsCard == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xD411141D);
        bg.setCornerRadius(dp(24));
        bg.setStroke(Math.max(1, dp(0.8f)), playing ? 0x46E4C590 : 0x20FFFFFF);
        ritualsCard.setBackground(bg);
    }

    private View createChevronView(final int color) {
        return new View(this) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path path = new Path();
            {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1.5f));
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setColor(color);
            }
            @Override protected void onDraw(Canvas c) {
                float w = getWidth(), h = getHeight();
                if (w <= 0 || h <= 0) return;
                path.reset();
                path.moveTo(w * 0.24f, h * 0.36f);
                path.lineTo(w * 0.50f, h * 0.64f);
                path.lineTo(w * 0.76f, h * 0.36f);
                c.drawPath(path, paint);
            }
        };
    }

    private void pulseTap(View v) {
        if (v == null) return;
        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        v.animate().cancel();
        v.animate()
                .scaleX(0.93f)
                .scaleY(0.93f)
                .setDuration(85L)
                .withEndAction(() -> v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(190L)
                        .setInterpolator(new OvershootInterpolator(1.6f))
                        .start())
                .start();
    }

    private static String shortLabel(SleepNoiseDsp.Preset p) {
        if (p == null) return "";
        switch (p) {
            case RAIN: return "细雨";
            case OCEAN: return "海浪";
            case PINK: return "暖噪";
            case BREEZE: return "微风";
            default: return p.title;
        }
    }

    private int dp(float v) {
        return UiKit.dpi(this, v);
    }
}
