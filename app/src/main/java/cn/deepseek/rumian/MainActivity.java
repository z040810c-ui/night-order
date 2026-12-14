package cn.deepseek.rumian;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.time.DayOfWeek;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import cn.deepseek.rumian.core.BedtimeUsageAnalyzer;
import cn.deepseek.rumian.core.LockManager;
import cn.deepseek.rumian.core.PlanSuppressionStore;
import cn.deepseek.rumian.core.QuotaManager;
import cn.deepseek.rumian.core.RecoveryManager;
import cn.deepseek.rumian.logic.SleepRecordExplainer;
import cn.deepseek.rumian.logic.SleepSchedulePolicy;
import cn.deepseek.rumian.logic.SleepStats;
import cn.deepseek.rumian.logic.SleepWindow;
import cn.deepseek.rumian.ui.AuroraView;
import cn.deepseek.rumian.ui.GlowCard;
import cn.deepseek.rumian.ui.LightRoot;
import cn.deepseek.rumian.ui.NavIcons;
import cn.deepseek.rumian.ui.NightSwitch;
import cn.deepseek.rumian.ui.SleepArcHeroView;
import cn.deepseek.rumian.ui.SleepCalendarView;
import cn.deepseek.rumian.ui.SlideTabBar;
import cn.deepseek.rumian.ui.ThemeTokens;
import cn.deepseek.rumian.ui.TimeWheelSheet;
import cn.deepseek.rumian.ui.UiKit;

/**
 * 夜序主界面：
 * - 双主题（暗夜月影 / 晨雾凝光 / 跟随系统）一键切换；
 * - 首页 24 小时睡眠圆环表盘 + 统一单套作息与总开关，彻底去除文字冗余与卡片套娃；
 * - 英文状态枚全局汉化，底部悬浮导航加安全留白与渐隐遮罩防穿帮。
 */
public class MainActivity extends Activity {

    private static final String EXTRA_TAB = "extra_tab";
    private static final String[] TAB_NAMES = {"今夜", "白名单", "规律", "记录"};
    private static final int[] TAB_ICONS = {
            NavIcons.MOON, NavIcons.SHIELD, NavIcons.SLIDERS, NavIcons.CALENDAR
    };
    private static final String[] DAY_CHARS = {"一", "二", "三", "四", "五", "六", "日"};

    private final Handler ui = new Handler(Looper.getMainLooper());
    private LightRoot lightRoot;
    private AuroraView aurora;
    private ThemeTokens theme;

    private FrameLayout host;
    private View topScrim;
    private final ScrollView[] scrolls = new ScrollView[TAB_NAMES.length];
    private final LinearLayout[] pages = new LinearLayout[TAB_NAMES.length];
    private SlideTabBar tabBar;
    private int page = 0;
    private int topInsetPx = 0;
    private int lastNavInsetPx = 0;

    // 首页动态引用
    private SleepArcHeroView heroDial;
    private LinearLayout tempPassBanner;
    private TextView tempPassText;
    private TextView statusLine, lockRemain, whiteCount;
    private View statusDot;
    private TextView overviewWhiteVal, overviewQuotaVal, overviewStreakVal;
    private TextView rootState, overlayState, a11yState, keepAliveState, keyguardPermState, usageState, dndState, batteryState, alarmState;
    private TextView deviceAdminState;
    private NightSwitch swAutoHome, swDnd, swCoverKeyguard, swWeekend, swRemind, swTamper;
    private final List<TextView> chips = new ArrayList<>();
    private final int[] chipMinutes = {15, 30, 60, -1};
    private final String[] chipTexts = {"15 分钟", "30 分钟", "1 小时", "到起床"};
    private int chipSel = 1;

    private boolean updating = false;
    private Boolean rootOk = null;
    private int lastWidgetPushSec = -1;
    private boolean guidedSetupActive = false;
    private int guidedLastStep = -1;
    private boolean pendingKeyguardPermReturn = false;
    private AlertDialog guidedDialog = null;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refreshStatus();
            ui.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        theme = ThemeTokens.of(this);
        UiKit.enableEdgeToEdge(this);

        int initTab = b != null ? b.getInt(EXTRA_TAB, 0) : getIntent().getIntExtra(EXTRA_TAB, 0);
        if (initTab < 0 || initTab >= TAB_NAMES.length) initTab = 0;
        page = initTab;

        buildUi();
        askNotification();
        new Thread(() -> {
            boolean ok = false;
            try {
                ok = RootShell.available();
                if (ok) {
                    RootShell.run("pm grant " + getPackageName()
                            + " android.permission.WRITE_SECURE_SETTINGS", 5000);
                    cn.deepseek.rumian.core.A11yKeeper.healNowSync(this, "MAIN_BOOT");
                }
            } catch (Throwable ignored) {}
            rootOk = ok;
            runOnUiThread(this::refreshStatus);
        }, "rumian-a11y-boot").start();
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        outState.putInt(EXTRA_TAB, page);
        super.onSaveInstanceState(outState);
    }

    @Override protected void onResume() {
        super.onResume();
        if (host != null) {
            host.animate().cancel();
            host.setScaleX(1f);
            host.setScaleY(1f);
            host.setAlpha(1f);
        }
        ThemeTokens latest = ThemeTokens.of(this);
        if (latest.light != theme.light) {
            getIntent().putExtra(EXTRA_TAB, page);
            recreate();
            return;
        }
        if (Prefs.manualActive(this) || Prefs.overlay(this) || Prefs.strict(this)
                || Prefs.sandboxUntil(this) > System.currentTimeMillis()) {
            LockService.start(this);
        }
        if (!A11yService.isConnected()) {
            cn.deepseek.rumian.core.A11yKeeper.ensureAliveAsync(this, "MAIN_RESUME");
        }
        rebuildAllPages();
        NightOrderWidgetProvider.requestUpdate(this);
        ui.removeCallbacks(ticker);
        ui.post(ticker);
        continueGuidedSetupOnResume();
    }

    @Override protected void onPause() {
        ui.removeCallbacks(ticker);
        super.onPause();
    }

    @Override protected void onDestroy() {
        ui.removeCallbacks(ticker);
        if (aurora != null) aurora.stop();
        super.onDestroy();
    }

    private void askNotification() {
        if (Build.VERSION.SDK_INT >= 33) {
            try { requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 10); }
            catch (Exception ignored) {}
        }
    }

    private void switchTheme(int mode) {
        Prefs.setThemeMode(this, mode);
        getIntent().putExtra(EXTRA_TAB, page);
        recreate();
    }

    // ---------------- 整体骨架 ----------------

    private void buildUi() {
        lightRoot = new LightRoot(this);
        aurora = new AuroraView(this, AuroraView.STYLE_MAIN);
        lightRoot.addView(aurora, new FrameLayout.LayoutParams(-1, -1));

        host = new FrameLayout(this);
        lightRoot.addView(host, new FrameLayout.LayoutParams(-1, -1));

        topScrim = new View(this);
        int scrimTopSolid = (theme.scrimEnd & 0x00FFFFFF) | 0xF2000000;
        int scrimTopMid = (theme.scrimEnd & 0x00FFFFFF) | 0xA8000000;
        topScrim.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{scrimTopSolid, scrimTopMid, 0x00000000}));
        FrameLayout.LayoutParams tslp = new FrameLayout.LayoutParams(-1, UiKit.dpi(this, 44));
        tslp.gravity = Gravity.TOP;
        lightRoot.addView(topScrim, tslp);

        View barWrap = bottomBar();
        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(-1, -2);
        barLp.gravity = Gravity.BOTTOM;
        lightRoot.addView(barWrap, barLp);

        buildPages();
        setContentView(lightRoot);
        UiKit.applySystemBarAppearance(this);
        applyWindowInsets(lightRoot, barWrap);
        selectPage(page, false);
    }

    private void applyWindowInsets(View root, final View barWrap) {
        final int barExtraBot = UiKit.dpi(this, 10);
        final int contentExtraTop = UiKit.dpi(this, 10);
        final int contentExtraBot = UiKit.dpi(this, 114);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int topIn;
            int botIn;
            if (Build.VERSION.SDK_INT >= 30) {
                topIn = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout()).top;
                botIn = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.navigationBars()).bottom;
            } else {
                topIn = insets.getSystemWindowInsetTop();
                botIn = insets.getSystemWindowInsetBottom();
            }
            topInsetPx = topIn;
            lastNavInsetPx = botIn;
            if (topScrim != null) {
                topScrim.getLayoutParams().height = topIn + UiKit.dpi(this, 16);
                topScrim.requestLayout();
            }
            barWrap.setPadding(barWrap.getPaddingLeft(), barWrap.getPaddingTop(),
                    barWrap.getPaddingRight(), botIn + barExtraBot);
            for (LinearLayout p : pages) {
                if (p != null) {
                    p.setPadding(p.getPaddingLeft(), topIn + contentExtraTop,
                            p.getPaddingRight(), botIn + contentExtraBot);
                }
            }
            return insets;
        });
        root.requestApplyInsets();
    }

    private View bottomBar() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(UiKit.dpi(this, 16), UiKit.dpi(this, 26),
                UiKit.dpi(this, 16), UiKit.dpi(this, 26));
        int scrimMid = (theme.scrimEnd & 0x00FFFFFF) | 0xDE000000;
        int scrimBot = (theme.scrimEnd & 0x00FFFFFF) | 0xFB000000;
        wrap.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00000000, scrimMid, scrimBot}));

        tabBar = new SlideTabBar(this, TAB_NAMES, TAB_ICONS);
        tabBar.setListener(idx -> selectPage(idx, true));
        wrap.addView(tabBar, new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 62)));
        return wrap;
    }

    private void buildPages() {
        int extraTop = topInsetPx + UiKit.dpi(this, 10);
        int extraBot = lastNavInsetPx + UiKit.dpi(this, 114);
        for (int i = 0; i < TAB_NAMES.length; i++) {
            ScrollView sv = new ScrollView(this);
            sv.setFillViewport(true);
            sv.setVerticalScrollBarEnabled(false);
            sv.setClipToPadding(false);
            sv.setOnScrollChangeListener((v, sx, sy, osx, osy) ->
                    cn.deepseek.rumian.ui.SeamlessTransition.finishCurrentAnimation());
            LinearLayout content = new LinearLayout(this);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(UiKit.dpi(this, 18), extraTop, UiKit.dpi(this, 18), extraBot);
            sv.addView(content);
            host.addView(sv, new FrameLayout.LayoutParams(-1, -1));
            sv.setVisibility(i == page ? View.VISIBLE : View.GONE);
            scrolls[i] = sv;
            pages[i] = content;
        }
        fillTabPages();
        if (tabBar != null) tabBar.setSelected(page, false);
    }

    private void fillTabPages() {
        // Tab 0：今夜
        pages[0].addView(homeTopBar());
        View ob = onboardingCard();
        if (ob != null) pages[0].addView(ob);
        heroDial = new SleepArcHeroView(this);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
        hlp.topMargin = UiKit.dpi(this, 2);
        hlp.bottomMargin = UiKit.dpi(this, 10);
        pages[0].addView(heroDial, hlp);
        pages[0].addView(buildTempPassBanner());
        pages[0].addView(timeCard());
        pages[0].addView(heroCard());
        pages[0].addView(overviewCard());

        // Tab 1：白名单
        pages[1].addView(whitelistTopBar());
        pages[1].addView(whitelistCard());
        rebuildWhitelistPage();

        // Tab 2：规律
        pages[2].addView(simplePageTitle("规律与设置"));
        pages[2].addView(themeCard());
        pages[2].addView(planCard());
        pages[2].addView(modeCard());

        // Tab 3：记录
        pages[3].addView(simplePageTitle("早睡记录"));
        pages[3].addView(statsCard());
        pages[3].addView(usageCard());
        pages[3].addView(permissionCard());
    }

    private View simplePageTitle(String titleText) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(UiKit.dpi(this, 2), UiKit.dpi(this, 4),
                UiKit.dpi(this, 2), UiKit.dpi(this, 14));
        TextView title = UiKit.text(this, titleText, 24, theme.text);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        bar.addView(title);
        return bar;
    }

    private View homeTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(UiKit.dpi(this, 2), UiKit.dpi(this, 2),
                UiKit.dpi(this, 2), UiKit.dpi(this, 6));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        LinearLayout brandRow = new LinearLayout(this);
        brandRow.setOrientation(LinearLayout.HORIZONTAL);
        brandRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = UiKit.text(this, "夜序", 25, theme.text);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setLetterSpacing(-0.02f);
        brandRow.addView(title);

        TextView en = UiKit.text(this, "NIGHT ORDER", 9.5f, theme.muted);
        en.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        en.setLetterSpacing(0.22f);
        en.setPadding(UiKit.dpi(this, 10), UiKit.dpi(this, 4), 0, 0);
        brandRow.addView(en);
        left.addView(brandRow);

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusRow.setPadding(0, UiKit.dpi(this, 4), 0, 0);

        statusDot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(theme.muted);
        statusDot.setBackground(dotBg);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                UiKit.dpi(this, 6.5f), UiKit.dpi(this, 6.5f));
        dlp.rightMargin = UiKit.dpi(this, 7);
        statusRow.addView(statusDot, dlp);

        statusLine = UiKit.text(this, "", 12.5f, theme.sub);
        UiKit.tabular(statusLine);
        statusRow.addView(statusLine);
        left.addView(statusRow);

        bar.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));

        // 顶部右侧主题快速切换按钮（暗夜 <-> 晨雾）
        FrameLayout themeBtn = new FrameLayout(this);
        themeBtn.setContentDescription(theme.light ? "切换至暗夜月影" : "切换至晨雾凝光");
        themeBtn.setBackground(UiKit.glassPill(this, theme.surface, theme.border, 19));
        themeBtn.addView(
                NavIcons.view(this, theme.light ? NavIcons.MOON : NavIcons.SUN, 17,
                        theme.light ? theme.text : theme.accent),
                new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        themeBtn.setOnClickListener(v ->
                switchTheme(theme.light ? Prefs.THEME_DARK : Prefs.THEME_LIGHT));
        bar.addView(themeBtn, new LinearLayout.LayoutParams(
                UiKit.dpi(this, 38), UiKit.dpi(this, 38)));
        return bar;
    }

    private View whitelistTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(UiKit.dpi(this, 2), UiKit.dpi(this, 4),
                UiKit.dpi(this, 2), UiKit.dpi(this, 14));

        TextView title = UiKit.text(this, "白名单", 24, theme.text);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout addBtn = new LinearLayout(this);
        addBtn.setOrientation(LinearLayout.HORIZONTAL);
        addBtn.setGravity(Gravity.CENTER_VERTICAL);
        addBtn.setPadding(UiKit.dpi(this, 14), UiKit.dpi(this, 8),
                UiKit.dpi(this, 14), UiKit.dpi(this, 8));
        addBtn.setBackground(UiKit.glassPill(this, theme.accent, 0, 18));
        addBtn.addView(NavIcons.view(this, NavIcons.PLUS, 14, theme.onAccent));
        TextView addTxt = UiKit.text(this, "添加", 13.5f, theme.onAccent);
        addTxt.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        addTxt.setPadding(UiKit.dpi(this, 5), 0, 0, 0);
        addBtn.addView(addTxt);
        addBtn.setOnClickListener(v -> {
            if (blockedModify()) return;
            cn.deepseek.rumian.ui.SeamlessTransition.startActivity(
                    this, v, new Intent(this, AppPickerActivity.class),
                    UiKit.dp(this, 18), theme.bg, false);
        });
        bar.addView(addBtn);
        return bar;
    }

    private void selectPage(int idx, boolean animate) {
        if (lightRoot != null) {
            lightRoot.getLightField().animateShift(idx / 3f);
        }
        if (idx == page && scrolls[idx].getVisibility() == View.VISIBLE) {
            if (tabBar != null && tabBar.getSelected() != idx) tabBar.setSelected(idx, animate);
            return;
        }
        final int old = page;
        page = idx;
        final ScrollView o = scrolls[old];
        final ScrollView n = scrolls[idx];
        o.animate().cancel();
        n.animate().cancel();
        if (animate) {
            final float dir = idx > old ? 1f : -1f;
            final float shift = UiKit.dpi(this, 26);
            o.animate()
                    .alpha(0f)
                    .translationX(-dir * shift)
                    .setDuration(190L)
                    .setInterpolator(new android.view.animation.PathInterpolator(0.4f, 0f, 1f, 1f))
                    .withLayer()
                    .withEndAction(() -> {
                        if (page != old) {
                            o.setVisibility(View.GONE);
                        }
                        o.setAlpha(1f);
                        o.setTranslationX(0f);
                        o.setScaleX(1f);
                        o.setScaleY(1f);
                    })
                    .start();
            n.setVisibility(View.VISIBLE);
            n.setAlpha(0f);
            n.setTranslationX(dir * shift);
            n.setScaleX(0.985f);
            n.setScaleY(0.985f);
            n.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(320L)
                    .setInterpolator(new android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f))
                    .withLayer()
                    .start();
        } else {
            o.setVisibility(View.GONE);
            o.setAlpha(1f);
            o.setTranslationX(0f);
            o.setScaleX(1f);
            o.setScaleY(1f);
            n.setVisibility(View.VISIBLE);
            n.setAlpha(1f);
            n.setTranslationX(0f);
            n.setScaleX(1f);
            n.setScaleY(1f);
        }
        if (tabBar != null && tabBar.getSelected() != idx) {
            tabBar.setSelected(idx, animate);
        }
    }

    private GlowCard newCard() {
        GlowCard c = new GlowCard(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = UiKit.dpi(this, 14);
        c.setLayoutParams(lp);
        return c;
    }

    // ---------------- 第 1 页：今夜 ----------------

    private boolean isBatteryIgnored() {
        if (Build.VERSION.SDK_INT < 23) return true;
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private boolean isExactAlarmAllowed() {
        if (Build.VERSION.SDK_INT < 31) return true;
        AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
        return am != null && am.canScheduleExactAlarms();
    }

    private View onboardingCard() {
        boolean hasOv = Settings.canDrawOverlays(this);
        boolean hasA11y = A11yService.isConnected();
        boolean hasBat = isBatteryIgnored();
        boolean hasAlarm = isExactAlarmAllowed();
        boolean needKg = Prefs.coverKeyguard(this);
        boolean hasKg = !needKg || Prefs.keyguardPermConfirmed(this);
        int total = needKg ? 5 : 4;
        int done = (hasOv ? 1 : 0) + (hasA11y ? 1 : 0) + (hasBat ? 1 : 0) + (hasAlarm ? 1 : 0)
                + (needKg && hasKg ? 1 : 0);
        if (done == total) return null;

        GlowCard c = newCard();
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(UiKit.sectionTitle(this, "守护配置向导"),
                new LinearLayout.LayoutParams(0, -2, 1f));
        TextView badge = UiKit.text(this, "已就绪 " + done + " / " + total, 12, theme.accentTint);
        badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        badge.setPadding(UiKit.dpi(this, 10), UiKit.dpi(this, 4),
                UiKit.dpi(this, 10), UiKit.dpi(this, 4));
        badge.setBackground(UiKit.glassPill(this, theme.accentSoft, theme.accentBorder, 12));
        head.addView(badge);
        c.addView(head);

        TextView sub = UiKit.text(this, "补齐以下系统权限即可稳妥锁机，配齐后自动收起。", 12, theme.sub);
        sub.setPadding(0, UiKit.dpi(this, 4), 0, UiKit.dpi(this, 10));
        c.addView(sub);

        android.widget.Button guideBtn = UiKit.primary(this, "一键依次引导配置", theme,
                v -> startGuidedSetup());
        LinearLayout.LayoutParams gbp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 44));
        gbp.bottomMargin = UiKit.dpi(this, 6);
        c.addView(guideBtn, gbp);

        if (Boolean.TRUE.equals(rootOk)) {
            android.widget.Button rootBtn = UiKit.ghost(this, "Root 一键自动配齐权限", theme, v -> {
                v.setEnabled(false);
                toast("正在通过 Root 配置核心权限...");
                new Thread(() -> {
                    boolean ok = RootShell.grantCorePermissions(this);
                    runOnUiThread(() -> {
                        v.setEnabled(true);
                        toast(ok ? "核心权限已尝试通过 Root 配置完成" : "Root 配置未完全成功，请使用引导手动确认");
                        rebuildAllPages();
                    });
                }, "rumian-root-grant").start();
            });
            LinearLayout.LayoutParams rbp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 40));
            rbp.bottomMargin = UiKit.dpi(this, 6);
            c.addView(rootBtn, rbp);
        }

        boolean first = true;
        if (!hasOv) {
            first = false;
            c.addView(UiKit.rowItem(this, "1. 开启悬浮窗权限", "允许显示入眠锁屏层", v -> openOverlaySettings()));
        }
        if (!hasA11y) {
            if (!first) c.addView(UiKit.hairline(this));
            first = false;
            String tip = Build.VERSION.SDK_INT >= 33
                    ? "秒级识别前台；若置灰请在应用信息右上角允许受限设置"
                    : "秒级识别前台应用并防止绕过";
            c.addView(UiKit.rowItem(this, "2. 开启无障碍服务", tip, v -> openA11ySettings()));
        }
        if (!hasBat) {
            if (!first) c.addView(UiKit.hairline(this));
            first = false;
            c.addView(UiKit.rowItem(this, "3. 电池优化设为不受限制", "避免夜间后台被系统休眠清理", v -> openBatterySettings()));
        }
        if (!hasAlarm) {
            if (!first) c.addView(UiKit.hairline(this));
            first = false;
            c.addView(UiKit.rowItem(this, "4. 允许精确闹钟", "保证准点上锁与起床解锁", v -> openAlarmSettings()));
        }
        if (!hasKg) {
            if (!first) c.addView(UiKit.hairline(this));
            c.addView(UiKit.rowItem(this, "5. 开启锁屏显示与后台弹出",
                    "熄屏亮屏直接显示夜序指针表盘；ColorOS 需在权限管理中开启",
                    v -> showKeyguardPermGuideDialog(false)));
        }
        return c;
    }

    private int nextMissingPermissionStep() {
        if (!Settings.canDrawOverlays(this)) return 0;
        if (!A11yService.isConnected()) return 1;
        if (!isBatteryIgnored()) return 2;
        if (!isExactAlarmAllowed()) return 3;
        if (Prefs.coverKeyguard(this) && !Prefs.keyguardPermConfirmed(this)) return 4;
        return -1;
    }

    private void startGuidedSetup() {
        int next = nextMissingPermissionStep();
        if (next < 0) {
            guidedSetupActive = false;
            guidedLastStep = -1;
            toast("核心权限已全部就绪");
            return;
        }
        guidedSetupActive = true;
        guidedLastStep = next;
        if (next == 1 && Build.VERSION.SDK_INT >= 33) {
            showA11yGuideDialog();
        } else if (next == 4) {
            showKeyguardPermGuideDialog(false);
        } else {
            showGuidedNextDialog(next, false);
        }
    }

    private void continueGuidedSetupOnResume() {
        if (pendingKeyguardPermReturn) {
            pendingKeyguardPermReturn = false;
            showKeyguardPermConfirmDialog();
            return;
        }
        if (!guidedSetupActive) return;
        int next = nextMissingPermissionStep();
        if (next < 0) {
            guidedSetupActive = false;
            guidedLastStep = -1;
            if (guidedDialog != null && guidedDialog.isShowing()) {
                try { guidedDialog.dismiss(); } catch (Throwable ignored) {}
            }
            toast("核心权限已全部配齐，可以安心入眠了");
            return;
        }
        if (next == guidedLastStep) {
            return;
        }
        guidedLastStep = next;
        if (next == 1 && Build.VERSION.SDK_INT >= 33) {
            showA11yGuideDialog();
        } else if (next == 4) {
            showKeyguardPermGuideDialog(true);
        } else {
            showGuidedNextDialog(next, true);
        }
    }

    private void showGuidedNextDialog(int step, boolean completedPrev) {
        if (isFinishing() || isDestroyed()) return;
        if (guidedDialog != null && guidedDialog.isShowing()) {
            try { guidedDialog.dismiss(); } catch (Throwable ignored) {}
        }
        final String[] names = {"1. 悬浮窗权限", "2. 无障碍服务", "3. 电池优化白名单", "4. 精确闹钟权限"};
        final String[] descs = {
                "允许夜序在夜间显示锁屏守护界面。",
                "用于秒级识别前台应用并防止绕过或被语音助手关闭。",
                "将夜序设为不受限制，防止夜间后台被系统休眠清理。",
                "确保每晚定时入眠上锁与次日准点解锁不被系统延迟。"
        };
        LinearLayout box = UiKit.glassDialogBox(this);
        String prefix = completedPrev ? "上一项已生效 · 继续 " : "守护配置向导 · ";
        TextView title = UiKit.sectionTitle(this, prefix + names[step]);
        box.addView(title);
        TextView msg = UiKit.text(this, descs[step] + "\n\n开启后按返回键回到夜序，将自动衔接下一步。",
                13, theme.sub);
        msg.setLineSpacing(UiKit.dpi(this, 4), 1f);
        msg.setPadding(0, UiKit.dpi(this, 10), 0, UiKit.dpi(this, 18));
        box.addView(msg);

        final AlertDialog[] holder = new AlertDialog[1];
        android.widget.Button go = UiKit.primary(this, "去开启", theme, v -> {
            if (holder[0] != null) holder[0].dismiss();
            launchGuidedStep(step);
        });
        box.addView(go, new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 46)));

        android.widget.Button stop = UiKit.ghost(this, "稍后再配", theme, v -> {
            guidedSetupActive = false;
            guidedLastStep = -1;
            if (holder[0] != null) holder[0].dismiss();
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 42));
        slp.topMargin = UiKit.dpi(this, 8);
        box.addView(stop, slp);

        AlertDialog d = new AlertDialog.Builder(this).setView(box).create();
        d.setOnCancelListener(dlg -> {
            guidedSetupActive = false;
            guidedLastStep = -1;
        });
        holder[0] = d;
        guidedDialog = d;
        d.show();
        UiKit.makeGlassDialogWindow(d);
    }

    private void launchGuidedStep(int step) {
        switch (step) {
            case 0:
                openOverlaySettings();
                break;
            case 1:
                try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
                catch (Exception e) { toast("打不开无障碍设置"); }
                break;
            case 2:
                openBatterySettings();
                break;
            case 3:
                openAlarmSettings();
                break;
            case 4:
                openKeyguardPermSettings();
                break;
        }
    }

    private void openKeyguardPermSettings() {
        pendingKeyguardPermReturn = true;
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            pendingKeyguardPermReturn = false;
            toast("打不开应用权限管理页");
        }
    }

    private void showKeyguardPermGuideDialog(boolean completedPrev) {
        if (isFinishing() || isDestroyed()) return;
        if (guidedDialog != null && guidedDialog.isShowing()) {
            try { guidedDialog.dismiss(); } catch (Throwable ignored) {}
        }
        LinearLayout box = UiKit.glassDialogBox(this);
        String prefix = completedPrev ? "上一项已生效 · 继续 " : "守护配置向导 · ";
        box.addView(UiKit.sectionTitle(this, prefix + "5. 锁屏显示与后台弹出"));
        TextView msg = UiKit.text(this,
                "为了在锁机期间息屏亮屏时直接显示夜序指针表盘，请在系统「应用信息 → 权限管理」中打开：\n"
                        + "• 「锁屏显示」\n"
                        + "• 「后台弹出界面」\n\n"
                        + "（原生 Android 若无此开关，可直接点下方跳过确认）",
                13, theme.sub);
        msg.setLineSpacing(UiKit.dpi(this, 4), 1f);
        msg.setPadding(0, UiKit.dpi(this, 10), 0, UiKit.dpi(this, 18));
        box.addView(msg);

        final AlertDialog[] holder = new AlertDialog[1];
        android.widget.Button go = UiKit.primary(this, "去开启权限", theme, v -> {
            if (holder[0] != null) holder[0].dismiss();
            openKeyguardPermSettings();
        });
        box.addView(go, new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 46)));

        android.widget.Button doneBtn = UiKit.ghost(this, "我已开启 / 原生系统跳过", theme, v -> {
            Prefs.setKeyguardPermConfirmed(this, true);
            guidedSetupActive = false;
            guidedLastStep = -1;
            if (holder[0] != null) holder[0].dismiss();
            toast("全部核心权限已配齐");
            rebuildAllPages();
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 42));
        dlp.topMargin = UiKit.dpi(this, 8);
        box.addView(doneBtn, dlp);

        android.widget.Button offBtn = UiKit.ghost(this, "暂不使用锁屏覆盖", theme, v -> {
            Prefs.setCoverKeyguard(this, false);
            guidedSetupActive = false;
            guidedLastStep = -1;
            if (holder[0] != null) holder[0].dismiss();
            toast("已关闭系统锁屏覆盖");
            rebuildAllPages();
        });
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 42));
        olp.topMargin = UiKit.dpi(this, 6);
        box.addView(offBtn, olp);

        AlertDialog d = new AlertDialog.Builder(this).setView(box).create();
        d.setOnCancelListener(dlg -> {
            guidedSetupActive = false;
            guidedLastStep = -1;
        });
        holder[0] = d;
        guidedDialog = d;
        d.show();
        UiKit.makeGlassDialogWindow(d);
    }

    private void showKeyguardPermConfirmDialog() {
        if (isFinishing() || isDestroyed()) return;
        if (guidedDialog != null && guidedDialog.isShowing()) {
            try { guidedDialog.dismiss(); } catch (Throwable ignored) {}
        }
        LinearLayout box = UiKit.glassDialogBox(this);
        box.addView(UiKit.sectionTitle(this, "确认「锁屏显示与后台弹出」状态"));
        TextView msg = UiKit.text(this,
                "系统不开放读取此项厂商权限的状态，请确认是否已在「权限管理」中打开「锁屏显示」与「后台弹出界面」。",
                13, theme.sub);
        msg.setLineSpacing(UiKit.dpi(this, 4), 1f);
        msg.setPadding(0, UiKit.dpi(this, 10), 0, UiKit.dpi(this, 18));
        box.addView(msg);

        final AlertDialog[] holder = new AlertDialog[1];
        android.widget.Button okBtn = UiKit.primary(this, "已开启，完成配置", theme, v -> {
            Prefs.setKeyguardPermConfirmed(this, true);
            guidedSetupActive = false;
            guidedLastStep = -1;
            if (holder[0] != null) holder[0].dismiss();
            toast("核心权限已全部配齐，可以安心入眠了");
            rebuildAllPages();
        });
        box.addView(okBtn, new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 46)));

        android.widget.Button againBtn = UiKit.ghost(this, "再去权限页看看", theme, v -> {
            if (holder[0] != null) holder[0].dismiss();
            openKeyguardPermSettings();
        });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 42));
        alp.topMargin = UiKit.dpi(this, 8);
        box.addView(againBtn, alp);

        android.widget.Button skipBtn = UiKit.ghost(this, "暂不覆盖系统锁屏", theme, v -> {
            Prefs.setCoverKeyguard(this, false);
            guidedSetupActive = false;
            guidedLastStep = -1;
            if (holder[0] != null) holder[0].dismiss();
            toast("已关闭系统锁屏覆盖");
            rebuildAllPages();
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 42));
        slp.topMargin = UiKit.dpi(this, 6);
        box.addView(skipBtn, slp);

        AlertDialog d = new AlertDialog.Builder(this).setView(box).create();
        holder[0] = d;
        guidedDialog = d;
        d.show();
        UiKit.makeGlassDialogWindow(d);
    }

    private NightSwitch mkAutoOverlaySwitch() {
        NightSwitch sw = new NightSwitch(this, Prefs.overlay(this), (btn, checked) -> {
            if (updating) return;
            if (!checked) {
                updating = true;
                try {
                    btn.setCheckedSilent(true);
                } finally {
                    updating = false;
                }
                guardedDisable(() -> {
                    Prefs.setOverlay(this, false);
                    if (!Prefs.strict(this)) LockService.stop(this);
                    PlanScheduler.cancel(this);
                    NightOrderWidgetProvider.requestUpdate(this);
                    refreshStatus();
                });
                return;
            }
            Prefs.setOverlay(this, true);
            LockService.start(this);
            Schedule.schedule(this);
            cn.deepseek.rumian.core.PlanEngine.reconcile(this, "MODE_ON");
            NightOrderWidgetProvider.requestUpdate(this);
            refreshStatus();
        });
        return sw;
    }

    private View buildTempPassBanner() {
        tempPassBanner = new LinearLayout(this);
        tempPassBanner.setOrientation(LinearLayout.HORIZONTAL);
        tempPassBanner.setGravity(Gravity.CENTER_VERTICAL);
        tempPassBanner.setPadding(UiKit.dpi(this, 16), UiKit.dpi(this, 12),
                UiKit.dpi(this, 12), UiKit.dpi(this, 12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(theme.amberSoft);
        bg.setCornerRadius(UiKit.dp(this, 18));
        bg.setStroke(Math.max(1, UiKit.dpi(this, 0.9f)), (theme.amber & 0x00FFFFFF) | 0x55000000);
        tempPassBanner.setBackground(bg);

        tempPassBanner.addView(NavIcons.view(this, NavIcons.CLOCK, 18, theme.amber));
        tempPassText = UiKit.text(this, "临时放行中", 13, theme.text);
        tempPassText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tempPassText.setPadding(UiKit.dpi(this, 8), 0, UiKit.dpi(this, 8), 0);
        tempPassBanner.addView(tempPassText, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView relockBtn = UiKit.text(this, "提前结束 · 立即复锁", 12, theme.onAccent);
        relockBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        relockBtn.setPadding(UiKit.dpi(this, 12), UiKit.dpi(this, 7),
                UiKit.dpi(this, 12), UiKit.dpi(this, 7));
        GradientDrawable rbg = new GradientDrawable();
        rbg.setColor(theme.accent);
        rbg.setCornerRadius(UiKit.dp(this, 14));
        relockBtn.setBackground(rbg);
        relockBtn.setOnClickListener(v -> {
            LockService.endTempPassAndRelock(this);
            toast("已结束临时放行，恢复锁机守护");
            refreshStatus();
        });
        tempPassBanner.addView(relockBtn);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = UiKit.dpi(this, 14);
        tempPassBanner.setLayoutParams(lp);
        tempPassBanner.setVisibility(Prefs.isTempPassActive(this) ? View.VISIBLE : View.GONE);
        return tempPassBanner;
    }

    private View timeCard() {
        GlowCard c = newCard();
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(UiKit.sectionTitle(this, "自动入眠锁机"),
                new LinearLayout.LayoutParams(0, -2, 1f));
        swAutoHome = mkAutoOverlaySwitch();
        swAutoHome.setContentDescription("自动入眠锁机总开关");
        titleRow.addView(swAutoHome);
        c.addView(titleRow);

        // 对称双列极简时间区（去冗余嵌套灰盒，改以发丝竖线区隔）
        LinearLayout pairRow = new LinearLayout(this);
        pairRow.setOrientation(LinearLayout.HORIZONTAL);
        pairRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams prp = new LinearLayout.LayoutParams(-1, -2);
        prp.topMargin = UiKit.dpi(this, 10);
        pairRow.addView(timeTriggerBlock("入睡", Prefs.fmt(Prefs.startMin(this)), false, v -> pickTime(true)));

        View vDiv = new View(this);
        vDiv.setBackgroundColor(theme.divider);
        LinearLayout.LayoutParams vdp = new LinearLayout.LayoutParams(
                Math.max(1, UiKit.dpi(this, 0.75f)), UiKit.dpi(this, 36));
        vdp.leftMargin = UiKit.dpi(this, 6);
        vdp.rightMargin = UiKit.dpi(this, 6);
        pairRow.addView(vDiv, vdp);

        pairRow.addView(timeTriggerBlock("起床", Prefs.fmt(Prefs.endMin(this)), true, v -> pickTime(false)));
        c.addView(pairRow, prp);

        View hDiv = UiKit.hairline(this);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, Math.max(1, UiKit.dpi(this, 0.75f)));
        hlp.topMargin = UiKit.dpi(this, 6);
        hlp.bottomMargin = UiKit.dpi(this, 12);
        c.addView(hDiv, hlp);

        boolean skipped = Prefs.isTonightSkipped(this);
        int delayed = Prefs.tonightDelayMin(this);

        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        quickRow.addView(quickPillBtn(
                delayed > 0 ? "取消推迟 30 分" : "今晚推迟 30 分钟",
                delayed > 0, true, v -> toggleDelayTonight()));
        quickRow.addView(quickPillBtn(
                skipped ? "恢复今晚锁机" : "仅跳过今晚",
                skipped, false, v -> toggleSkipTonight()));
        c.addView(quickRow);
        return c;
    }

    private View timeTriggerBlock(String label, String value, boolean rightAlignPadding, View.OnClickListener l) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiKit.dpi(this, rightAlignPadding ? 10 : 4), UiKit.dpi(this, 8),
                UiKit.dpi(this, rightAlignPadding ? 4 : 10), UiKit.dpi(this, 8));
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(UiKit.dp(this, 14));
        box.setBackground(new RippleDrawable(ColorStateList.valueOf(theme.ripple), null, mask));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(UiKit.text(this, label, 12, theme.sub),
                new LinearLayout.LayoutParams(0, -2, 1f));
        top.addView(UiKit.text(this, "调整 ›", 11.5f, theme.muted));
        box.addView(top);

        TextView val = UiKit.text(this, value, 26, theme.text);
        val.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        val.setLetterSpacing(-0.02f);
        UiKit.tabular(val);
        val.setPadding(0, UiKit.dpi(this, 4), 0, 0);
        box.addView(val);

        box.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        box.setOnClickListener(l);
        return box;
    }

    private TextView quickPillBtn(String text, boolean active, boolean rightGap, View.OnClickListener l) {
        TextView tv = UiKit.text(this, text, 12.5f, active ? theme.accentTint : theme.sub);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setMinimumHeight(UiKit.dpi(this, 40));
        tv.setPadding(UiKit.dpi(this, 8), UiKit.dpi(this, 8),
                UiKit.dpi(this, 8), UiKit.dpi(this, 8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(active ? theme.accentSoft : theme.surfaceElevated);
        bg.setCornerRadius(UiKit.dp(this, 13));
        bg.setStroke(Math.max(1, UiKit.dpi(this, active ? 1f : 0.75f)),
                active ? theme.accentBorder : theme.border);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(UiKit.dp(this, 13));
        tv.setBackground(new RippleDrawable(ColorStateList.valueOf(theme.ripple), bg, mask));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        if (rightGap) lp.rightMargin = UiKit.dpi(this, 10);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(l);
        return tv;
    }

    private View heroCard() {
        GlowCard c = newCard();
        c.addView(UiKit.sectionTitle(this, "随时专注入眠"));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = UiKit.dpi(this, 12);
        chips.clear();
        for (int i = 0; i < chipTexts.length; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(chipTexts[i]);
            chip.setTextSize(12);
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            chip.setSingleLine(true);
            chip.setMaxLines(1);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(UiKit.dpi(this, 4), 0, UiKit.dpi(this, 4), 0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, UiKit.dpi(this, 40), 1f);
            lp.rightMargin = i < chipTexts.length - 1 ? UiKit.dpi(this, 8) : 0;
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> { chipSel = idx; paintChips(); });
            chips.add(chip);
            row.addView(chip);
        }
        c.addView(row, rlp);
        paintChips();

        android.widget.Button lock = UiKit.primary(this, "立即锁机", v -> lockNow());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 50));
        lp.topMargin = UiKit.dpi(this, 14);
        c.addView(lock, lp);

        lockRemain = UiKit.text(this, "", 12, theme.sub);
        lockRemain.setGravity(Gravity.CENTER);
        lockRemain.setPadding(0, UiKit.dpi(this, 10), 0, 0);
        c.addView(lockRemain);
        return c;
    }

    private void paintChips() {
        for (int i = 0; i < chips.size(); i++) {
            TextView chip = chips.get(i);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(UiKit.dp(this, 14));
            if (i == chipSel) {
                bg.setColor(theme.accentSoft);
                bg.setStroke(Math.max(1, UiKit.dpi(this, 1.1f)), theme.accentBorder);
                chip.setTextColor(theme.light ? theme.accentTint : theme.text);
            } else {
                bg.setColor(theme.surfaceSubtle);
                chip.setTextColor(theme.sub);
            }
            chip.setBackground(bg);
        }
    }

    private View overviewCard() {
        GlowCard c = newCard();
        c.setPadding(UiKit.dpi(this, 12), UiKit.dpi(this, 16),
                UiKit.dpi(this, 12), UiKit.dpi(this, 16));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        overviewWhiteVal = UiKit.text(this, "0 个", 18.5f, theme.text);
        overviewQuotaVal = UiKit.text(this, "3 / 3", 18.5f, theme.accentTint);
        overviewStreakVal = UiKit.text(this, "0 天", 18.5f, theme.ok);
        UiKit.tabular(overviewWhiteVal);
        UiKit.tabular(overviewQuotaVal);
        UiKit.tabular(overviewStreakVal);

        row.addView(overviewCol("白名单", overviewWhiteVal, v -> selectPage(1, true)));
        row.addView(verticalDivider());
        row.addView(overviewCol("月解锁额度", overviewQuotaVal, v -> selectPage(3, true)));
        row.addView(verticalDivider());
        row.addView(overviewCol("连续早睡", overviewStreakVal, v -> selectPage(3, true)));
        c.addView(row);
        return c;
    }

    private View verticalDivider() {
        View v = new View(this);
        v.setBackgroundColor(theme.divider);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                Math.max(1, UiKit.dpi(this, 0.75f)), UiKit.dpi(this, 28)));
        return v;
    }

    private View overviewCol(String label, TextView val, View.OnClickListener onClick) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(UiKit.dpi(this, 4), UiKit.dpi(this, 6),
                UiKit.dpi(this, 4), UiKit.dpi(this, 6));
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(UiKit.dp(this, 14));
        col.setBackground(new RippleDrawable(ColorStateList.valueOf(theme.ripple), null, mask));

        val.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        val.setGravity(Gravity.CENTER);
        col.addView(val);

        TextView lb = UiKit.text(this, label, 11.5f, theme.sub);
        lb.setGravity(Gravity.CENTER);
        lb.setPadding(0, UiKit.dpi(this, 3), 0, 0);
        col.addView(lb);

        col.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        col.setOnClickListener(onClick);
        return col;
    }

    private void pickTime(boolean start) {
        if (blockedModify()) return;
        int cur = start ? Prefs.startMin(this) : Prefs.endMin(this);
        TimeWheelSheet.show(this, start ? "开始时间" : "结束时间", cur / 60, cur % 60, (h, m) -> {
            int min = h * 60 + m;
            int bed = start ? min : Prefs.startMin(this);
            int wake = start ? Prefs.endMin(this) : min;
            if (bed == wake) {
                toast("入睡与起床时间不能相同");
                return;
            }
            Prefs.setWindow(this, bed, wake);
            try {
                cn.deepseek.rumian.data.SleepPlanDao planDao =
                        new cn.deepseek.rumian.data.SleepPlanDao(this);
                cn.deepseek.rumian.data.SleepPlanDao.Row plan = planDao.defaultPlan();
                if (plan != null) planDao.updateWindow(plan.id, bed, wake, System.currentTimeMillis());
            } catch (Throwable ignored) {}
            cn.deepseek.rumian.core.PlanEngine.reconcile(this, "WINDOW_EDIT");
            PlanScheduler.reschedule(this);
            Schedule.schedule(this);
            NightOrderWidgetProvider.requestUpdate(this);
            rebuildAllPages();
        });
    }

    private void toggleDelayTonight() {
        if (blockedModify()) return;
        String night = Prefs.targetNightDate(this);
        if (Prefs.tonightDelayMin(this) > 0) {
            Prefs.setDelay(this, "", 0);
            toast("已恢复今晚原定入眠时间");
        } else {
            Prefs.setSkipDate(this, "");
            Prefs.setDelay(this, night, 30);
            toast("已将今晚入眠时间推迟 30 分钟");
        }
        cn.deepseek.rumian.core.PlanEngine.reconcile(this, "DELAY_EDIT");
        PlanScheduler.reschedule(this);
        Schedule.schedule(this);
        NightOrderWidgetProvider.requestUpdate(this);
        rebuildAllPages();
    }

    private void toggleSkipTonight() {
        if (blockedModify()) return;
        String night = Prefs.targetNightDate(this);
        if (Prefs.isTonightSkipped(this)) {
            Prefs.setSkipDate(this, "");
            toast("已恢复今晚自动锁机");
        } else {
            Prefs.setDelay(this, "", 0);
            Prefs.setSkipDate(this, night);
            toast("已跳过今晚，明晚将自动恢复");
        }
        cn.deepseek.rumian.core.PlanEngine.reconcile(this, "SKIP_TONIGHT");
        PlanScheduler.reschedule(this);
        Schedule.schedule(this);
        NightOrderWidgetProvider.requestUpdate(this);
        rebuildAllPages();
    }

    private void lockNow() {
        if (RecoveryManager.isRecoveryInProgress(this)) {
            toast("恢复进行中，请稍后再试");
            return;
        }
        if (Prefs.manualUntil(this) > System.currentTimeMillis()) {
            toast("已在锁机中");
            refreshStatus();
            return;
        }
        long ms = chipMinutes[chipSel] < 0
                ? Prefs.nextOccurrence(Prefs.endMin(this)) - System.currentTimeMillis()
                : chipMinutes[chipSel] * 60_000L;
        if (ms <= 0) ms = 30 * 60_000L;
        if (ms > 12 * 3600_000L) ms = 12 * 3600_000L;
        long session = LockManager.startManualLock(this, ms, LockManager.Source.LOCK_PAGE);
        if (session < 0) {
            toast("锁定失败：恢复通道优先，请稍后再试");
            refreshStatus();
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            toast("还差悬浮窗权限，去「记录」页打开");
        } else if (host != null) {
            host.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
            host.animate()
                    .scaleX(0.96f)
                    .scaleY(0.96f)
                    .alpha(0.72f)
                    .setDuration(320L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(2f))
                    .start();
        }
        NightOrderWidgetProvider.requestUpdate(this);
        refreshStatus();
        ui.postDelayed(() -> {
            if (!serviceRunning()) {
                toast("悬浮窗服务没起来，已用锁屏页顶住；去「记录」页看电池优化");
            }
        }, 1200);
    }

    private boolean serviceRunning() {
        try {
            android.app.ActivityManager am =
                    (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am == null) return false;
            for (android.app.ActivityManager.RunningServiceInfo i : am.getRunningServices(60)) {
                if (i.service != null && getPackageName().equals(i.service.getPackageName())) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    // ---------------- 第 2 页：白名单 ----------------

    private View whitelistCard() {
        GlowCard c = newCard();
        int lim = Prefs.whiteLimitMin(this);
        c.addView(UiKit.rowItemValueWithIcon(this, NavIcons.CLOCK, "单次限时放行",
                lim <= 0 ? "不限时" : lim + " 分钟",
                v -> pickWhitelistLimit()));
        c.addView(UiKit.hairline(this));
        whiteCount = UiKit.text(this, "", 12, theme.sub);
        whiteCount.setPadding(UiKit.dpi(this, 4), UiKit.dpi(this, 10), UiKit.dpi(this, 4), 0);
        c.addView(whiteCount);
        return c;
    }

    private void pickWhitelistLimit() {
        if (blockedModify()) return;
        final String[] items = {"不限时", "单应用最多 5 分钟", "单应用最多 10 分钟",
                "单应用最多 15 分钟", "单应用最多 30 分钟"};
        final int[] vals = {0, 5, 10, 15, 30};
        new AlertDialog.Builder(this)
                .setTitle("锁期内白名单使用上限")
                .setItems(items, (d, which) -> {
                    Prefs.setWhiteLimitMin(this, vals[which]);
                    rebuildAllPages();
                })
                .show();
    }

    private void rebuildWhitelistPage() {
        LinearLayout p = pages[1];
        if (p == null) return;
        if (p.getChildCount() > 2) p.removeViews(2, p.getChildCount() - 2);

        Set<String> white = Prefs.whitelist(this);
        if (white.isEmpty()) {
            GlowCard emptyCard = newCard();
            emptyCard.setGravity(Gravity.CENTER_HORIZONTAL);
            emptyCard.setPadding(UiKit.dpi(this, 24), UiKit.dpi(this, 36),
                    UiKit.dpi(this, 24), UiKit.dpi(this, 30));

            FrameLayout badge = new FrameLayout(this);
            badge.setBackground(UiKit.glassPill(this, theme.accentSoft, theme.accentBorder, 32));
            badge.addView(NavIcons.view(this, NavIcons.SHIELD, 28, theme.accentTint),
                    new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            emptyCard.addView(badge, new LinearLayout.LayoutParams(
                    UiKit.dpi(this, 64), UiKit.dpi(this, 64)));

            TextView title = UiKit.text(this, "暂未添加白名单应用", 16, theme.text);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setPadding(0, UiKit.dpi(this, 16), 0, 0);
            emptyCard.addView(title);

            TextView sub = UiKit.text(this, "锁定期间仅允许已选应用运行。\n电话、系统设置与输入法始终默认放行。",
                    12.5f, theme.sub);
            sub.setGravity(Gravity.CENTER);
            sub.setPadding(0, UiKit.dpi(this, 6), 0, UiKit.dpi(this, 22));
            emptyCard.addView(sub);

            android.widget.Button btn = UiKit.primary(this, "选择白名单应用", v -> {
                if (blockedModify()) return;
                cn.deepseek.rumian.ui.SeamlessTransition.startActivity(
                        this, emptyCard, new Intent(this, AppPickerActivity.class),
                        UiKit.dp(this, 24), theme.bg, true);
            });
            emptyCard.addView(btn, new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 48)));
            p.addView(emptyCard);
            return;
        }

        GlowCard listCard = newCard();
        listCard.addView(UiKit.sectionTitle(this, "已放行应用 · " + white.size()));
        int lim = Prefs.whiteLimitMin(this);
        String tipTxt = lim > 0
                ? "单次锁期内每款最多可用 " + lim + " 分钟。"
                : "电话、系统设置与输入法始终可用，无需添加。";
        TextView note = UiKit.text(this, tipTxt, 12, theme.sub);
        note.setPadding(0, UiKit.dpi(this, 4), 0, UiKit.dpi(this, 8));
        listCard.addView(note);

        List<String> list = new ArrayList<>(white);
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) listCard.addView(UiKit.hairline(this));
            listCard.addView(appRow(list.get(i)));
        }
        p.addView(listCard);
    }

    private View appRow(String pkg) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(UiKit.dpi(this, 2), UiKit.dpi(this, 10),
                UiKit.dpi(this, 2), UiKit.dpi(this, 10));

        ImageView iv = new ImageView(this);
        Drawable d = Packages.iconOf(this, pkg);
        if (d != null) iv.setImageDrawable(d);
        iv.setLayoutParams(new LinearLayout.LayoutParams(UiKit.dpi(this, 36), UiKit.dpi(this, 36)));
        row.addView(iv);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(UiKit.dpi(this, 12), 0, UiKit.dpi(this, 8), 0);
        col.addView(UiKit.text(this, Packages.labelOf(this, pkg), 14.5f, theme.text));
        col.addView(UiKit.text(this, pkg, 11, theme.sub));
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView del = UiKit.text(this, "移除", 12, theme.warn);
        del.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        del.setPadding(UiKit.dpi(this, 12), UiKit.dpi(this, 6), UiKit.dpi(this, 12), UiKit.dpi(this, 6));
        del.setBackground(UiKit.glassPill(this, theme.warnSoft, 0, 14));
        del.setOnClickListener(v -> {
            if (blockedModify()) return;
            Set<String> w = Prefs.whitelist(this);
            w.remove(pkg);
            Prefs.setWhitelist(this, new HashSet<>(w));
            if (Prefs.strict(this)) new Thread(() -> Strict.disable(this)).start();
            rebuildAllPages();
        });
        row.addView(del);
        return row;
    }

    // ---------------- 第 3 页：规律与设置 ----------------

    private View themeCard() {
        GlowCard c = newCard();
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(NavIcons.view(this, NavIcons.THEME, 18, theme.accentTint));
        TextView title = UiKit.sectionTitle(this, "外观风格");
        title.setPadding(UiKit.dpi(this, 8), 0, 0, 0);
        head.addView(title);
        c.addView(head);

        LinearLayout segWrap = new LinearLayout(this);
        segWrap.setOrientation(LinearLayout.HORIZONTAL);
        segWrap.setPadding(UiKit.dpi(this, 4), UiKit.dpi(this, 4),
                UiKit.dpi(this, 4), UiKit.dpi(this, 4));
        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setColor(theme.surfaceSubtle);
        trackBg.setCornerRadius(UiKit.dp(this, 16));
        segWrap.setBackground(trackBg);

        int curMode = Prefs.themeMode(this);
        String[] labels = {"跟随系统", "暗夜月影", "晨雾凝光"};
        int[] modes = {Prefs.THEME_AUTO, Prefs.THEME_DARK, Prefs.THEME_LIGHT};
        for (int i = 0; i < labels.length; i++) {
            final int m = modes[i];
            boolean sel = (curMode == m);
            TextView tab = UiKit.text(this, labels[i], 13, sel ? theme.text : theme.sub);
            tab.setGravity(Gravity.CENTER);
            tab.setTypeface(Typeface.create(sel ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
            tab.setPadding(0, UiKit.dpi(this, 10), 0, UiKit.dpi(this, 10));
            if (sel) {
                GradientDrawable pill = new GradientDrawable();
                pill.setColor(theme.surface);
                pill.setCornerRadius(UiKit.dp(this, 12));
                pill.setStroke(Math.max(1, UiKit.dpi(this, 0.85f)), theme.border);
                tab.setBackground(pill);
            }
            tab.setOnClickListener(v -> {
                if (Prefs.themeMode(this) != m) switchTheme(m);
            });
            segWrap.addView(tab, new LinearLayout.LayoutParams(0, -2, 1f));
        }

        LinearLayout.LayoutParams swp = new LinearLayout.LayoutParams(-1, -2);
        swp.topMargin = UiKit.dpi(this, 12);
        c.addView(segWrap, swp);
        return c;
    }

    private View planCard() {
        GlowCard c = newCard();
        c.addView(UiKit.sectionTitle(this, "作息规律"));

        cn.deepseek.rumian.data.SleepPlanDao.Row plan =
                new cn.deepseek.rumian.data.SleepPlanDao(this).defaultPlan();
        int mask = plan == null ? Prefs.daysMask(this) : plan.daysMask;
        String status = plan == null ? "ACTIVE" : plan.status;

        TextView weekLabel = UiKit.text(this, "生效星期（入眠夜）", 13, theme.sub);
        weekLabel.setPadding(UiKit.dpi(this, 2), UiKit.dpi(this, 10), 0, UiKit.dpi(this, 8));
        c.addView(weekLabel);

        LinearLayout weekRow = new LinearLayout(this);
        weekRow.setOrientation(LinearLayout.HORIZONTAL);
        weekRow.setGravity(Gravity.CENTER);
        final int curMask = mask;
        final long planIdForWeek = plan == null ? -1 : plan.id;
        for (int i = 0; i < 7; i++) {
            final DayOfWeek dow = DayOfWeek.of(i + 1);
            boolean on = SleepSchedulePolicy.isDayEnabled(curMask, dow);
            TextView pill = UiKit.text(this, DAY_CHARS[i], 13,
                    on ? (theme.light ? theme.accentTint : theme.text) : theme.muted);
            pill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            pill.setGravity(Gravity.CENTER);
            GradientDrawable dbg = new GradientDrawable();
            dbg.setColor(on ? theme.accentSoft : theme.surfaceSubtle);
            dbg.setCornerRadius(UiKit.dp(this, 17));
            if (on) dbg.setStroke(Math.max(1, UiKit.dpi(this, 1f)), theme.accentBorder);
            pill.setBackground(dbg);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, UiKit.dpi(this, 34), 1f);
            if (i < 6) dlp.rightMargin = UiKit.dpi(this, 6);
            pill.setLayoutParams(dlp);
            pill.setOnClickListener(v -> {
                if (blockedModify()) return;
                int nextMask = SleepSchedulePolicy.toggleDay(curMask, dow);
                if (nextMask == curMask) {
                    toast("至少保留 1 天生效");
                    return;
                }
                Prefs.setDaysMask(this, nextMask);
                if (planIdForWeek > 0) {
                    new cn.deepseek.rumian.data.SleepPlanDao(this)
                            .updateDaysMask(planIdForWeek, nextMask, System.currentTimeMillis());
                }
                cn.deepseek.rumian.core.PlanEngine.reconcile(this, "DAYS_MASK_EDIT");
                PlanScheduler.reschedule(this);
                Schedule.schedule(this);
                rebuildAllPages();
            });
            weekRow.addView(pill);
        }
        LinearLayout.LayoutParams wrp = new LinearLayout.LayoutParams(-1, -2);
        wrp.bottomMargin = UiKit.dpi(this, 10);
        c.addView(weekRow, wrp);
        c.addView(UiKit.hairline(this));

        swWeekend = new NightSwitch(this, Prefs.weekendEnabled(this), (btn, checked) -> {
            if (updating) return;
            if (blockedModify()) {
                updating = true;
                swWeekend.setCheckedSilent(!checked);
                updating = false;
                return;
            }
            Prefs.setWeekendEnabled(this, checked);
            cn.deepseek.rumian.core.PlanEngine.reconcile(this, "WEEKEND_TOGGLE");
            PlanScheduler.reschedule(this);
            Schedule.schedule(this);
            rebuildAllPages();
        });
        c.addView(swRow(NavIcons.MOON, "周末独立作息（周五、六晚）",
                Prefs.weekendEnabled(this)
                        ? "休息日 " + Prefs.fmt(Prefs.weekendStartMin(this)) + " – " + Prefs.fmt(Prefs.weekendEndMin(this))
                        : "关闭时每天共用首页入眠与起床时间",
                swWeekend));
        if (Prefs.weekendEnabled(this)) {
            c.addView(UiKit.hairline(this));
            c.addView(UiKit.rowItemValue(this, "周末入睡", Prefs.fmt(Prefs.weekendStartMin(this)),
                    v -> pickWeekendTime(true)));
            c.addView(UiKit.hairline(this));
            c.addView(UiKit.rowItemValue(this, "周末起床", Prefs.fmt(Prefs.weekendEndMin(this)),
                    v -> pickWeekendTime(false)));
        }
        c.addView(UiKit.hairline(this));

        swRemind = new NightSwitch(this, Prefs.preRemind(this), (btn, checked) -> {
            if (updating) return;
            Prefs.setPreRemind(this, checked);
            PlanScheduler.reschedule(this);
        });
        c.addView(swRow(NavIcons.BELL, "睡前预告通知", "入眠前 15 分钟与 5 分钟发送提醒", swRemind));
        c.addView(UiKit.hairline(this));

        final long planId = plan == null ? -1 : plan.id;
        c.addView(UiKit.rowItemWithIcon(this, NavIcons.CLOCK, "暂停 / 恢复作息计划",
                "PAUSED".equals(status) ? "当前已暂停 · 点击恢复" : "当前已启用 · 点击暂停",
                v -> {
                    if (blockedModify()) return;
                    if (planId <= 0) return;
                    if ("PAUSED".equals(new cn.deepseek.rumian.data.SleepPlanDao(this)
                            .byId(planId).status)) {
                        cn.deepseek.rumian.core.PlanEngine.resume(this);
                    } else {
                        cn.deepseek.rumian.core.PlanEngine.pause(this);
                    }
                    rebuildAllPages();
                }));
        return c;
    }

    private void pickWeekendTime(boolean start) {
        if (blockedModify()) return;
        int cur = start ? Prefs.weekendStartMin(this) : Prefs.weekendEndMin(this);
        TimeWheelSheet.show(this, start ? "周末入睡时间" : "周末起床时间", cur / 60, cur % 60, (h, m) -> {
            int min = h * 60 + m;
            int bed = start ? min : Prefs.weekendStartMin(this);
            int wake = start ? Prefs.weekendEndMin(this) : min;
            if (bed == wake) {
                toast("周末入睡与起床时间不能相同");
                return;
            }
            Prefs.setWeekendWindow(this, bed, wake);
            cn.deepseek.rumian.core.PlanEngine.reconcile(this, "WEEKEND_EDIT");
            PlanScheduler.reschedule(this);
            Schedule.schedule(this);
            rebuildAllPages();
        });
    }

    private View modeCard() {
        GlowCard c = newCard();
        c.addView(UiKit.sectionTitle(this, "守护强度与安全"));

        swTamper = new NightSwitch(this, Prefs.antiTamper(this), (btn, checked) -> {
            if (updating) return;
            if (!checked && blockedModify()) {
                updating = true;
                swTamper.setCheckedSilent(true);
                updating = false;
                return;
            }
            Prefs.setAntiTamper(this, checked);
        });
        LinearLayout.LayoutParams srp = new LinearLayout.LayoutParams(-1, -2);
        srp.topMargin = UiKit.dpi(this, 6);
        View tamperRow = swRow(NavIcons.SHIELD, "防破功保护",
                "锁期内拦截强停本应用、关无障碍与改系统时间", swTamper);
        tamperRow.setLayoutParams(srp);
        c.addView(tamperRow);
        c.addView(UiKit.hairline(this));

        boolean adminOn = NightOrderDeviceAdmin.isActive(this);
        deviceAdminState = addStateRow(c, NavIcons.LOCK, "防卸载保护（设备管理器）",
                adminOn ? "已开启" : "未开启 ›", () -> {
                    if (NightOrderDeviceAdmin.isActive(this)) {
                        if (blockedModify()) return;
                        NightOrderDeviceAdmin.disable(this);
                        toast("已关闭防卸载保护");
                        rebuildAllPages();
                    } else {
                        NightOrderDeviceAdmin.requestEnable(this);
                    }
                });
        deviceAdminState.setTextColor(adminOn ? theme.ok : theme.accentTint);
        c.addView(UiKit.hairline(this));

        swDnd = new NightSwitch(this, Prefs.autoDnd(this), (btn, checked) -> {
            if (!updating) Prefs.setAutoDnd(this, checked);
        });
        c.addView(swRow(NavIcons.MOON, "锁定时自动勿扰", "只放行闹钟与重要联系人", swDnd));
        c.addView(UiKit.hairline(this));

        swCoverKeyguard = new NightSwitch(this, Prefs.coverKeyguard(this), (btn, checked) -> {
            if (updating) return;
            Prefs.setCoverKeyguard(this, checked);
            refreshStatus();
            if (checked && !Prefs.keyguardPermConfirmed(this)) {
                toast("已开启 · 如亮屏未显示请在应用权限中打开「锁屏显示」");
            }
        });
        c.addView(swRow(NavIcons.MOON, "覆盖系统锁屏（亮屏即显表盘）",
                "锁机期间熄屏再亮屏直接显示夜序指针表盘；ColorOS 需在应用权限开启「锁屏显示」", swCoverKeyguard));
        c.addView(UiKit.rowItemWithIcon(this, NavIcons.SHIELD, "去开启「锁屏显示」权限 ›",
                "打开系统应用权限管理，允许锁屏界面显示与后台弹出",
                v -> openKeyguardPermSettings()));
        c.addView(UiKit.hairline(this));

        c.addView(UiKit.rowItemWithIcon(this, NavIcons.GEAR, "锁定桌面（Home 返回拦截）",
                Prefs.lockHome(this) ? "已开启 · 回桌面自动重盖锁屏" : "已关闭 · 允许停留在桌面",
                v -> {
                    if (blockedModify()) return;
                    Prefs.setLockHome(this, !Prefs.lockHome(this));
                    toast(Prefs.lockHome(this) ? "已开启桌面拦截" : "已关闭桌面拦截");
                    rebuildAllPages();
                }));
        c.addView(UiKit.hairline(this));

        long bypass = Prefs.bypassUntil(this);
        boolean bypassActive = bypass > System.currentTimeMillis();
        String bypassLabel;
        if (bypassActive) {
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.setTimeInMillis(bypass);
            bypassLabel = String.format(Locale.US, "放行至 %02d:%02d（点击结束）",
                    cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE));
        } else {
            bypassLabel = "无临时放行 · 每日最多可关 " + Prefs.dailyLimit(this) + " 次";
        }
        int tpLimit = Prefs.tempPassLimit(this);
        int tpDur = Prefs.tempPassDurationMin(this);
        String tpSummary = tpLimit <= 0
                ? "已关闭 · 锁期内不可临时放行"
                : ("每晚最多 " + tpLimit + " 次 · 单次最长 " + tpDur + " 分钟");
        c.addView(UiKit.rowItemWithIcon(this, NavIcons.CLOCK, "夜间临时放行（中途有事）",
                tpSummary, v -> showTempPassConfigDialog()));
        c.addView(UiKit.hairline(this));

        c.addView(UiKit.rowItemWithIcon(this, NavIcons.CLOCK, "放行与关闭限制", bypassLabel, v -> showBypassAndLimitDialog()));
        c.addView(UiKit.hairline(this));

        c.addView(UiKit.rowItemWithIcon(this, NavIcons.APP, "恢复通道与高级选项（Root / 沙盒）",
                Prefs.strict(this) ? "严格模式已开启" : "紧急恢复 · 严格模式 · 测试沙盒",
                v -> showRecoveryAndAdvancedDialog()));
        return c;
    }

    private void showTempPassConfigDialog() {
        if (blockedModify()) return;

        final int[] limitOpts = {0, 1, 2, 3};
        final String[] limitLabels = {"关闭", "1 次", "2 次", "3 次"};
        final int[] durOpts = {3, 5, 10, 15, 20};
        final String[] durLabels = {"3 分", "5 分", "10 分", "15 分", "20 分"};

        final int[] selLimit = {Prefs.tempPassLimit(this)};
        final int[] selDur = {Prefs.tempPassDurationMin(this)};

        LinearLayout box = UiKit.glassDialogBox(this);
        TextView title = UiKit.text(this, "夜间临时放行设置", 17, theme.text);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        box.addView(title);

        TextView sub = UiKit.text(this,
                "适合上厕所、接急事等临时中断，不扣月度解锁额度。最多 3 次 / 单次最长 20 分钟。",
                12.5f, theme.sub);
        sub.setPadding(0, UiKit.dpi(this, 6), 0, UiKit.dpi(this, 16));
        box.addView(sub);

        TextView limitTitle = UiKit.text(this, "每晚可用次数", 12.5f, theme.sub);
        limitTitle.setPadding(0, 0, 0, UiKit.dpi(this, 8));
        box.addView(limitTitle);

        LinearLayout limitRow = new LinearLayout(this);
        limitRow.setOrientation(LinearLayout.HORIZONTAL);
        final List<TextView> limitPills = new ArrayList<>();
        for (int i = 0; i < limitOpts.length; i++) {
            TextView tv = UiKit.text(this, limitLabels[i], 13, theme.sub);
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tv.setGravity(Gravity.CENTER);
            tv.setSingleLine(true);
            UiKit.tabular(tv);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, UiKit.dpi(this, 40), 1f);
            if (i < limitOpts.length - 1) lp.rightMargin = UiKit.dpi(this, 8);
            tv.setLayoutParams(lp);
            limitPills.add(tv);
            limitRow.addView(tv);
        }
        box.addView(limitRow);

        TextView durTitle = UiKit.text(this, "单次最长时长", 12.5f, theme.sub);
        durTitle.setPadding(0, UiKit.dpi(this, 16), 0, UiKit.dpi(this, 8));
        box.addView(durTitle);

        final LinearLayout durRow = new LinearLayout(this);
        durRow.setOrientation(LinearLayout.HORIZONTAL);
        final List<TextView> durPills = new ArrayList<>();
        for (int i = 0; i < durOpts.length; i++) {
            TextView tv = UiKit.text(this, durLabels[i], 12.5f, theme.sub);
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tv.setGravity(Gravity.CENTER);
            tv.setSingleLine(true);
            UiKit.tabular(tv);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, UiKit.dpi(this, 40), 1f);
            if (i < durOpts.length - 1) lp.rightMargin = UiKit.dpi(this, 6);
            tv.setLayoutParams(lp);
            durPills.add(tv);
            durRow.addView(tv);
        }
        box.addView(durRow);

        Runnable paintPills = () -> {
            for (int i = 0; i < limitOpts.length; i++) {
                boolean sel = limitOpts[i] == selLimit[0];
                TextView tv = limitPills.get(i);
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(UiKit.dp(this, 12));
                if (sel) {
                    bg.setColor(theme.accentSoft);
                    bg.setStroke(Math.max(1, UiKit.dpi(this, 1f)), theme.accentBorder);
                    tv.setTextColor(theme.light ? theme.accentTint : theme.text);
                } else {
                    bg.setColor(theme.surfaceElevated);
                    bg.setStroke(Math.max(1, UiKit.dpi(this, 0.75f)), theme.border);
                    tv.setTextColor(theme.sub);
                }
                tv.setBackground(bg);
            }
            boolean enabledDur = selLimit[0] > 0;
            durRow.setAlpha(enabledDur ? 1f : 0.4f);
            for (int i = 0; i < durOpts.length; i++) {
                boolean sel = durOpts[i] == selDur[0];
                TextView tv = durPills.get(i);
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(UiKit.dp(this, 12));
                if (sel && enabledDur) {
                    bg.setColor(theme.accentSoft);
                    bg.setStroke(Math.max(1, UiKit.dpi(this, 1f)), theme.accentBorder);
                    tv.setTextColor(theme.light ? theme.accentTint : theme.text);
                } else {
                    bg.setColor(theme.surfaceElevated);
                    bg.setStroke(Math.max(1, UiKit.dpi(this, 0.75f)), theme.border);
                    tv.setTextColor(theme.sub);
                }
                tv.setBackground(bg);
            }
        };

        for (int i = 0; i < limitOpts.length; i++) {
            final int val = limitOpts[i];
            limitPills.get(i).setOnClickListener(v -> {
                selLimit[0] = val;
                paintPills.run();
            });
        }
        for (int i = 0; i < durOpts.length; i++) {
            final int val = durOpts[i];
            durPills.get(i).setOnClickListener(v -> {
                selDur[0] = val;
                paintPills.run();
            });
        }
        paintPills.run();

        android.widget.Button saveBtn = UiKit.primary(this, "保存设置", null);
        LinearLayout.LayoutParams sbp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 48));
        sbp.topMargin = UiKit.dpi(this, 20);
        box.addView(saveBtn, sbp);

        android.widget.Button cancelBtn = UiKit.ghost(this, "取消", null);
        LinearLayout.LayoutParams cbp = new LinearLayout.LayoutParams(-1, -2);
        cbp.topMargin = UiKit.dpi(this, 10);
        box.addView(cancelBtn, cbp);

        AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        saveBtn.setOnClickListener(v -> {
            Prefs.setTempPassLimit(this, selLimit[0]);
            Prefs.setTempPassDurationMin(this, selDur[0]);
            dialog.dismiss();
            if (selLimit[0] <= 0) {
                toast("已关闭夜间临时放行");
            } else {
                toast("已设每晚最多 " + selLimit[0] + " 次 · 单次最长 " + selDur[0] + " 分钟");
            }
            rebuildAllPages();
        });
        cancelBtn.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
        UiKit.makeGlassDialogWindow(dialog);
    }

    private void showBypassAndLimitDialog() {
        long until = Prefs.bypassUntil(this);
        if (until > System.currentTimeMillis()) {
            new AlertDialog.Builder(this)
                    .setTitle("结束临时放行？")
                    .setMessage("结束后会立即恢复锁机，不消耗普通解锁额度。")
                    .setPositiveButton("结束放行", (d, w) -> {
                        Prefs.setBypassUntil(this, 0L);
                        PlanSuppressionStore.clear(this);
                        cn.deepseek.rumian.core.PlanEngine.reconcile(this, "BYPASS_CLEARED");
                        LockService.start(this);
                        toast("已结束临时放行");
                        rebuildAllPages();
                    })
                    .setNegativeButton("取消", null)
                    .show();
        } else {
            pickDailyLimit();
        }
    }

    private void showRecoveryAndAdvancedDialog() {
        final String[] items = {
                "打开紧急恢复（独立通道 · 不扣次数）",
                Prefs.recoveryGraceEnabled(this) ? "紧急恢复后本时段不再锁：已开启" : "紧急恢复后本时段不再锁：已关闭",
                Prefs.strict(this) ? "严格模式（Root 挂起非白名单）：已开启" : "严格模式（Root 挂起非白名单）：已关闭",
                "3 分钟单应用拦截验证测试",
                "一键全部恢复（解除严格模式挂起）",
                "复制 ADB 应急解锁命令"
        };
        new AlertDialog.Builder(this)
                .setTitle("恢复与高级选项")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0:
                            startActivity(new Intent(this, RecoveryActivity.class));
                            break;
                        case 1:
                            if (blockedModify()) return;
                            boolean en = !Prefs.recoveryGraceEnabled(this);
                            Prefs.setRecoveryGraceEnabled(this, en);
                            if (!en) Prefs.setBypassUntil(this, 0L);
                            toast(en ? "已开启恢复后临时放行" : "已关闭，临时放行已结束");
                            rebuildAllPages();
                            break;
                        case 2:
                            if (Prefs.strict(this)) {
                                guardedDisable(() -> {
                                    Prefs.setStrict(this, false);
                                    new Thread(() -> Strict.disable(this)).start();
                                    refreshStatus();
                                });
                            } else {
                                confirmStrict();
                            }
                            break;
                        case 3:
                            showSandboxDialog();
                            break;
                        case 4:
                            if (Prefs.lockedNow(this) || cn.deepseek.rumian.core.LockStateStore.isRuntimeLocked(this)) {
                                startActivity(new Intent(this, RecoveryActivity.class));
                            } else {
                                new Thread(() -> {
                                    Strict.disable(this);
                                    Prefs.setStrict(this, false);
                                    runOnUiThread(() -> { toast("已解除严格模式挂起"); refreshStatus(); });
                                }).start();
                            }
                            break;
                        case 5:
                            String cmd = "adb shell pm unsuspend --user 0 <包名>";
                            android.content.ClipboardManager cm =
                                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                            if (cm != null) {
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("cmd", cmd));
                                toast("已复制 ADB 应急命令");
                            }
                            break;
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void showSandboxDialog() {
        List<Packages.App> apps = Packages.listWhitelistCandidates(this);
        if (apps.isEmpty()) {
            toast("暂无可选测试应用");
            return;
        }
        String[] labels = new String[apps.size()];
        for (int i = 0; i < apps.size(); i++) labels[i] = apps.get(i).label;
        new AlertDialog.Builder(this)
                .setTitle("选择 3 分钟拦截验证目标")
                .setItems(labels, (d, which) -> {
                    String pkg = apps.get(which).pkg;
                    Prefs.setSandbox(this, pkg, System.currentTimeMillis() + 3 * 60_000L);
                    LockService.start(this);
                    toast("已开始，3 分钟内打开「" + apps.get(which).label + "」会被挡");
                })
                .show();
    }

    private View swRow(int iconId, String title, String sub, NightSwitch sw) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(UiKit.dpi(this, 4), UiKit.dpi(this, 11),
                UiKit.dpi(this, 2), UiKit.dpi(this, 11));
        if (iconId > 0) {
            NavIcons.IconView iv = NavIcons.view(this, iconId, 19, theme.sub);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-2, -2);
            ilp.rightMargin = UiKit.dpi(this, 12);
            row.addView(iv, ilp);
        }
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, UiKit.dpi(this, 10), 0);
        col.addView(UiKit.text(this, title, 15, theme.text));
        if (sub != null) {
            TextView s = UiKit.text(this, sub, 12, theme.sub);
            s.setPadding(0, UiKit.dpi(this, 2), 0, 0);
            col.addView(s);
        }
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(sw);
        return row;
    }

    private void guardedDisable(Runnable onConfirm) {
        if (Prefs.lockedNow(this)) {
            toast("锁定时段内不能关闭；先解除锁定再改");
            return;
        }
        if (Prefs.inPreLockHour(this)) {
            toast("距离开始不到 1 小时，按规则不能修改");
            return;
        }
        int limit = Prefs.dailyLimit(this);
        if (Prefs.offCountToday(this) >= limit) {
            toast(limit == 0 ? "每天关闭次数设为 0，不允许关闭" : "今天关闭次数已用完（" + limit + " 次），明天再试");
            return;
        }
        showHoldDialog(onConfirm);
    }

    private void showHoldDialog(Runnable onConfirm) {
        LinearLayout box = UiKit.glassDialogBox(this);

        TextView title = UiKit.text(this, "确认关闭自动锁机？", 19, theme.text);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        box.addView(title);

        TextView tip = UiKit.text(this, "长按下方按钮 5 秒才会真正关闭（防手滑）", 13, theme.sub);
        tip.setPadding(0, UiKit.dpi(this, 6), 0, 0);
        box.addView(tip);

        android.widget.ProgressBar bar = new android.widget.ProgressBar(
                this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(50);
        bar.setProgress(0);
        GradientDrawable track = new GradientDrawable();
        track.setColor(theme.divider);
        track.setCornerRadius(UiKit.dp(this, 4));
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(theme.accent);
        fill.setCornerRadius(UiKit.dp(this, 4));
        ClipDrawable clip = new ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable ld = new LayerDrawable(new Drawable[]{track, clip});
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        bar.setProgressDrawable(ld);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 7));
        bp.topMargin = UiKit.dpi(this, 16);
        bp.bottomMargin = UiKit.dpi(this, 16);
        box.addView(bar, bp);

        android.widget.Button hold = UiKit.primary(this, "长按 5 秒关闭", null);
        box.addView(hold, new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 50)));

        android.widget.Button cancelBtn = UiKit.ghost(this, "取消", null);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.topMargin = UiKit.dpi(this, 10);
        box.addView(cancelBtn, cp);

        AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        cancelBtn.setOnClickListener(v -> dialog.dismiss());

        final Handler h = new Handler(Looper.getMainLooper());
        final int[] progress = {0};
        final boolean[] done = {false};
        Runnable tick = new Runnable() {
            @Override public void run() {
                progress[0]++;
                bar.setProgress(progress[0]);
                if (progress[0] >= 50) {
                    done[0] = true;
                    Prefs.incOffCount(MainActivity.this);
                    dialog.dismiss();
                    onConfirm.run();
                    toast("已关闭自动锁机（今天第 " + Prefs.offCountToday(MainActivity.this) + " 次）");
                    return;
                }
                h.postDelayed(this, 100);
            }
        };
        hold.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    progress[0] = 0;
                    bar.setProgress(0);
                    hold.animate().scaleX(0.96f).scaleY(0.96f).setDuration(80).start();
                    h.postDelayed(tick, 100);
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    h.removeCallbacks(tick);
                    hold.animate().scaleX(1f).scaleY(1f).setDuration(240).start();
                    if (!done[0]) { progress[0] = 0; bar.setProgress(0); }
                    break;
            }
            return true;
        });

        dialog.setOnDismissListener(d -> h.removeCallbacks(tick));
        dialog.show();
        UiKit.makeGlassDialogWindow(dialog);
    }

    private void pickDailyLimit() {
        if (blockedModify()) return;
        final String[] items = {"0 次（完全不许关）", "1 次", "2 次", "3 次", "5 次"};
        final int[] values = {0, 1, 2, 3, 5};
        new AlertDialog.Builder(this)
                .setTitle("每天最多关闭自动锁机次数")
                .setItems(items, (d, which) -> {
                    Prefs.setDailyLimit(this, values[which]);
                    rebuildAllPages();
                })
                .show();
    }

    private boolean blockedModify() {
        if (Prefs.lockedNow(this)) { toast("锁定时段内不能改配置；先解除锁定"); return true; }
        if (Prefs.inPreLockHour(this)) { toast("距离开始不到 1 小时，按规则不能改"); return true; }
        return false;
    }

    private void confirmStrict() {
        new AlertDialog.Builder(this)
                .setTitle("开启严格模式？")
                .setMessage("到点后白名单以外的第三方应用会被挂起（图标变灰、点不开、收不到通知）。\n\n"
                        + "恢复：重启手机 / 规律页「紧急恢复」 / 电脑 adb / 12 小时看门狗。\n"
                        + "电话、设置、桌面、输入法、KernelSU 永远不会被挂起。")
                .setPositiveButton("开启", (d, x) -> {
                    Prefs.setStrict(this, true);
                    Prefs.setOverlay(this, true);
                    LockService.start(this);
                    Schedule.schedule(this);
                    NightOrderWidgetProvider.requestUpdate(this);
                    rebuildAllPages();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------- 第 4 页：早睡记录 ----------------

    private static String formatStatusCn(String status) {
        if (status == null) return "暂无记录";
        switch (status) {
            case "COMPLETED": return "早睡达成";
            case "PENDING": return "待入眠";
            case "ACTIVE":
            case "LOCKING": return "守护中";
            case "CANCELLED": return "提前解锁";
            case "MISSED": return "未按时锁机";
            case "INTERRUPTED_RECOVERY": return "紧急恢复";
            case "ANOMALY": return "记录异常";
            case "PAUSED": return "已暂停";
            case "--":
            case "": return "暂无记录";
            default: return status;
        }
    }

    private int statusColor(String status) {
        if ("COMPLETED".equals(status)) return theme.ok;
        if ("CANCELLED".equals(status) || "INTERRUPTED_RECOVERY".equals(status)) return theme.warn;
        if ("MISSED".equals(status) || "ANOMALY".equals(status)) return theme.amber;
        if ("ACTIVE".equals(status) || "LOCKING".equals(status)) return theme.accentTint;
        return theme.sub;
    }

    private View statsCard() {
        GlowCard c = newCard();
        LinearLayout headRow = new LinearLayout(this);
        headRow.setOrientation(LinearLayout.HORIZONTAL);
        headRow.setGravity(Gravity.CENTER_VERTICAL);
        headRow.addView(UiKit.sectionTitle(this, "近 28 天早睡打卡"),
                new LinearLayout.LayoutParams(0, -2, 1f));
        TextView hint = UiKit.text(this, "点选日期看明细", 11.5f, theme.muted);
        headRow.addView(hint);
        c.addView(headRow);

        List<SleepStats.Record> rows = new ArrayList<>();
        final Map<String, cn.deepseek.rumian.data.SleepRecordDao.Row> rowByDate = new HashMap<>();
        Set<String> paused = new HashSet<>();
        String latestRecordedDate = null;
        try {
            cn.deepseek.rumian.data.SleepRecordDao rdao = new cn.deepseek.rumian.data.SleepRecordDao(this);
            for (cn.deepseek.rumian.data.SleepRecordDao.Row r : rdao.recent(60)) {
                rows.add(new SleepStats.Record(r.sleepDate, r.status));
                if (r.sleepDate != null && !rowByDate.containsKey(r.sleepDate)) {
                    rowByDate.put(r.sleepDate, r);
                    if (latestRecordedDate == null) latestRecordedDate = r.sleepDate;
                }
            }
            cn.deepseek.rumian.data.SleepPlanDao.Row plan =
                    new cn.deepseek.rumian.data.SleepPlanDao(this).defaultPlan();
            paused = cn.deepseek.rumian.core.PlanEngine.pausedDates(this, plan, 60);
        } catch (Throwable ignored) {}
        SleepStats.Summary s = SleepStats.summarize(rows, paused);

        SleepCalendarView cal = new SleepCalendarView(this);
        cal.setData(rows, paused);

        java.time.LocalDate today = java.time.LocalDate.now();
        java.time.LocalDate gridStart = today.with(DayOfWeek.MONDAY).minusWeeks(3);
        java.time.LocalDate gridEnd = gridStart.plusDays(27);
        String defaultSelected = today.toString();
        if (latestRecordedDate != null) {
            try {
                java.time.LocalDate ld = java.time.LocalDate.parse(latestRecordedDate);
                if (!ld.isBefore(gridStart) && !ld.isAfter(gridEnd)) {
                    defaultSelected = latestRecordedDate;
                }
            } catch (Throwable ignored) {}
        }
        cal.setSelectedDate(defaultSelected);

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.topMargin = UiKit.dpi(this, 10);
        c.addView(cal, clp);

        // 当日睡眠明细面板（跟随日历点击实时刷新）
        final LinearLayout detailBox = new LinearLayout(this);
        detailBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams dbp = new LinearLayout.LayoutParams(-1, -2);
        dbp.topMargin = UiKit.dpi(this, 8);
        c.addView(detailBox, dbp);
        renderDailyDetail(detailBox, defaultSelected, rowByDate.get(defaultSelected));
        cal.setOnDateSelectedListener(date -> renderDailyDetail(detailBox, date, rowByDate.get(date)));

        if (!s.hasData) {
            TextView empty = UiKit.text(this, "完成一晚计划锁定后，这里将累计连续早睡天数与完成率。", 12, theme.muted);
            empty.setPadding(0, UiKit.dpi(this, 10), 0, UiKit.dpi(this, 2));
            c.addView(empty);
        } else {
            java.time.LocalDate weekStart = today.with(DayOfWeek.MONDAY);
            java.time.LocalDate monthStart = today.withDayOfMonth(1);
            List<SleepStats.Record> weekRows = new ArrayList<>();
            List<SleepStats.Record> monthRows = new ArrayList<>();
            for (SleepStats.Record r : rows) {
                java.time.LocalDate d = java.time.LocalDate.parse(r.sleepDate);
                if (!d.isBefore(weekStart) && !d.isAfter(today)) weekRows.add(r);
                if (!d.isBefore(monthStart) && !d.isAfter(today)) monthRows.add(r);
            }
            SleepStats.Summary week = SleepStats.summarize(weekRows, paused);
            SleepStats.Summary month = SleepStats.summarize(monthRows, paused);

            View topDiv = UiKit.hairline(this);
            LinearLayout.LayoutParams tdp = new LinearLayout.LayoutParams(-1, Math.max(1, UiKit.dpi(this, 0.75f)));
            tdp.topMargin = UiKit.dpi(this, 14);
            tdp.bottomMargin = UiKit.dpi(this, 12);
            c.addView(topDiv, tdp);

            // 精炼 4 列统计栏（去嵌套灰盒，发丝分隔）
            LinearLayout strip = new LinearLayout(this);
            strip.setOrientation(LinearLayout.HORIZONTAL);
            strip.setGravity(Gravity.CENTER_VERTICAL);
            strip.addView(statStripCol("今日", formatStatusCn(s.todayStatus), statusColor(s.todayStatus), 13.5f));
            strip.addView(verticalDivider());
            strip.addView(statStripCol("连续早睡", s.streak + " 天", theme.text, 16f));
            strip.addView(verticalDivider());
            strip.addView(statStripCol("本周完成", String.format(Locale.US, "%.0f%%", week.completionRate * 100), theme.accentTint, 16f));
            strip.addView(verticalDivider());
            strip.addView(statStripCol("本月完成", String.format(Locale.US, "%.0f%%", month.completionRate * 100), theme.accentTint, 16f));
            c.addView(strip);

            View botDiv = UiKit.hairline(this);
            LinearLayout.LayoutParams bdp = new LinearLayout.LayoutParams(-1, Math.max(1, UiKit.dpi(this, 0.75f)));
            bdp.topMargin = UiKit.dpi(this, 12);
            bdp.bottomMargin = UiKit.dpi(this, 4);
            c.addView(botDiv, bdp);

            c.addView(staticMetricRow("达成 / 主动取消 / 恢复 / 漏锁",
                    s.completed + " / " + s.cancelled + " / " + s.interruptedRecovery + " / " + s.missed));
            if (s.anomaly > 0) {
                c.addView(UiKit.hairline(this));
                c.addView(staticMetricRow("记录异常（单列，不计入完成率）", String.valueOf(s.anomaly)));
            }
        }
        return c;
    }

    private LinearLayout statStripCol(String label, String value, int valueColor, float textSp) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(UiKit.dpi(this, 2), UiKit.dpi(this, 4), UiKit.dpi(this, 2), UiKit.dpi(this, 4));
        TextView val = UiKit.text(this, value, textSp, valueColor);
        val.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        val.setGravity(Gravity.CENTER);
        val.setSingleLine(true);
        UiKit.tabular(val);
        col.addView(val);
        TextView lb = UiKit.text(this, label, 11, theme.sub);
        lb.setGravity(Gravity.CENTER);
        lb.setPadding(0, UiKit.dpi(this, 3), 0, 0);
        col.addView(lb);
        col.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        return col;
    }

    private void renderDailyDetail(LinearLayout box, String dateStr, cn.deepseek.rumian.data.SleepRecordDao.Row row) {
        box.removeAllViews();
        box.addView(UiKit.hairline(this));

        SleepRecordExplainer.Explanation exp = row == null
                ? SleepRecordExplainer.explain(dateStr, null, 0L, 0L, 0L, 0L, 0L, 0, null, null)
                : SleepRecordExplainer.explain(row.sleepDate, row.status, row.plannedBedTs, row.plannedWakeTs,
                row.actualLockStartTs, row.actualLockEndTs, row.coverageMs, row.recoveryUsed,
                row.anomalyReason, row.note);

        int toneFg;
        int toneBg;
        switch (exp.tone) {
            case OK:
                toneFg = theme.ok;
                toneBg = theme.okSoft;
                break;
            case WARN:
                toneFg = theme.warn;
                toneBg = theme.warnSoft;
                break;
            case AMBER:
                toneFg = theme.amber;
                toneBg = theme.amberSoft;
                break;
            case ACCENT:
                toneFg = theme.accentTint;
                toneBg = theme.accentSoft;
                break;
            default:
                toneFg = theme.sub;
                toneBg = theme.surfaceSubtle;
                break;
        }

        // 日期 + 星期 + 状态胶囊
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        topRow.setPadding(UiKit.dpi(this, 2), UiKit.dpi(this, 12), UiKit.dpi(this, 2), UiKit.dpi(this, 10));

        String dateTitle = formatDateTitleCn(dateStr);
        TextView dateTv = UiKit.text(this, dateTitle, 14.5f, theme.text);
        dateTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        UiKit.tabular(dateTv);
        topRow.addView(dateTv, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView badge = UiKit.text(this, exp.statusLabel, 11.5f, toneFg);
        badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        badge.setPadding(UiKit.dpi(this, 10), UiKit.dpi(this, 3.5f),
                UiKit.dpi(this, 10), UiKit.dpi(this, 3.5f));
        badge.setBackground(UiKit.glassPill(this, toneBg, (toneFg & 0x00FFFFFF) | 0x3A000000, 10));
        topRow.addView(badge);
        box.addView(topRow);

        if (row != null) {
            LinearLayout kvRow = new LinearLayout(this);
            kvRow.setOrientation(LinearLayout.HORIZONTAL);
            kvRow.setGravity(Gravity.CENTER_VERTICAL);
            kvRow.setPadding(UiKit.dpi(this, 2), 0, UiKit.dpi(this, 2), UiKit.dpi(this, 10));
            kvRow.addView(detailKvCol("计划时段", exp.plannedRange));
            kvRow.addView(detailKvCol("实际锁期", exp.actualRange));
            kvRow.addView(detailKvCol("有效覆盖", exp.coverageText));
            box.addView(kvRow);
        }

        // 原因与结算说明条
        LinearLayout callout = new LinearLayout(this);
        callout.setOrientation(LinearLayout.HORIZONTAL);
        callout.setGravity(Gravity.CENTER_VERTICAL);
        callout.setPadding(UiKit.dpi(this, 12), UiKit.dpi(this, 10),
                UiKit.dpi(this, 12), UiKit.dpi(this, 10));
        GradientDrawable cbg = new GradientDrawable();
        cbg.setColor(toneBg);
        cbg.setCornerRadius(UiKit.dp(this, 12));
        callout.setBackground(cbg);

        View bar = new View(this);
        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(toneFg);
        barBg.setCornerRadius(UiKit.dp(this, 2));
        bar.setBackground(barBg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                UiKit.dpi(this, 3), UiKit.dpi(this, 18));
        blp.rightMargin = UiKit.dpi(this, 9);
        callout.addView(bar, blp);

        TextView reasonTv = UiKit.text(this, exp.reasonText, 12.5f, theme.text);
        reasonTv.setLineSpacing(UiKit.dpi(this, 3), 1f);
        UiKit.tabular(reasonTv);
        callout.addView(reasonTv, new LinearLayout.LayoutParams(0, -2, 1f));
        box.addView(callout);
    }

    private LinearLayout detailKvCol(String label, String value) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView lb = UiKit.text(this, label, 11, theme.muted);
        col.addView(lb);
        TextView val = UiKit.text(this, value, 12.5f, theme.text);
        val.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        val.setPadding(0, UiKit.dpi(this, 2), 0, 0);
        UiKit.tabular(val);
        col.addView(val);
        col.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        return col;
    }

    private static String formatDateTitleCn(String dateStr) {
        try {
            java.time.LocalDate d = java.time.LocalDate.parse(dateStr);
            String[] wds = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};
            String wd = wds[d.getDayOfWeek().getValue() - 1];
            String base = d.getMonthValue() + "月" + d.getDayOfMonth() + "日 · " + wd;
            if (d.equals(java.time.LocalDate.now())) return base + "（今日）";
            return base;
        } catch (Throwable ignored) {
            return dateStr;
        }
    }

    private View usageCard() {
        GlowCard c = newCard();
        c.addView(UiKit.sectionTitle(this, "睡前手机去哪了"));
        if (!ForegroundApp.hasUsagePermission(this)) {
            c.addView(UiKit.rowItemWithIcon(this, NavIcons.APP, "开启「使用情况访问」看睡前占用",
                    "仅本机离线统计，不联网",
                    v -> openUsageSettings()));
        } else {
            List<BedtimeUsageAnalyzer.AppUsage> top = BedtimeUsageAnalyzer.topBedtimeApps(this);
            if (top.isEmpty()) {
                TextView none = UiKit.text(this, "昨晚睡前时段暂无显著应用停留记录。", 12.5f, theme.sub);
                none.setPadding(0, UiKit.dpi(this, 8), 0, 0);
                c.addView(none);
            } else {
                for (BedtimeUsageAnalyzer.AppUsage u : top) {
                    c.addView(usageBarRow(u));
                }
            }
        }
        return c;
    }

    private View usageBarRow(BedtimeUsageAnalyzer.AppUsage u) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(UiKit.dpi(this, 2), UiKit.dpi(this, 8),
                UiKit.dpi(this, 2), UiKit.dpi(this, 6));

        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.addView(UiKit.text(this, u.label, 13.5f, theme.text),
                new LinearLayout.LayoutParams(0, -2, 1f));
        line.addView(UiKit.text(this, u.minutes + " 分钟 · " + u.sharePct + "%", 12, theme.accentTint));
        wrap.addView(line);

        android.widget.ProgressBar pb = new android.widget.ProgressBar(
                this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setProgress(u.sharePct);
        GradientDrawable track = new GradientDrawable();
        track.setColor(theme.surfaceSubtle);
        track.setCornerRadius(UiKit.dp(this, 3));
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(theme.accentTint);
        fill.setCornerRadius(UiKit.dp(this, 3));
        LayerDrawable ld = new LayerDrawable(new Drawable[]{
                track, new ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL)});
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        pb.setProgressDrawable(ld);
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 5));
        pblp.topMargin = UiKit.dpi(this, 6);
        wrap.addView(pb, pblp);
        return wrap;
    }

    private View staticMetricRow(String title, String val) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(UiKit.dpi(this, 2), UiKit.dpi(this, 10),
                UiKit.dpi(this, 2), UiKit.dpi(this, 4));
        row.addView(UiKit.text(this, title, 12.5f, theme.sub),
                new LinearLayout.LayoutParams(0, -2, 1f));
        TextView v = UiKit.text(this, val, 13, theme.text);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        UiKit.tabular(v);
        row.addView(v);
        return row;
    }

    private View permissionCard() {
        GlowCard c = newCard();
        c.addView(UiKit.sectionTitle(this, "系统权限体检"));

        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = UiKit.dpi(this, 8);
        c.addView(new View(this), sp);

        overlayState = addStateRow(c, NavIcons.SHIELD, "悬浮窗权限", "", this::openOverlaySettings);
        c.addView(UiKit.hairline(this));
        a11yState = addStateRow(c, NavIcons.SHIELD, "无障碍服务（秒级拦截）", "", this::openA11ySettings);
        c.addView(UiKit.hairline(this));
        keepAliveState = addStateRow(c, NavIcons.SHIELD, "后台自启动与无障碍防掉线", "", this::showKeepAliveGuideDialog);
        c.addView(UiKit.hairline(this));
        keyguardPermState = addStateRow(c, NavIcons.MOON, "锁屏显示与后台弹出", "",
                () -> showKeyguardPermGuideDialog(false));
        c.addView(UiKit.hairline(this));
        alarmState = addStateRow(c, NavIcons.BELL, "精确闹钟权限", "", this::openAlarmSettings);
        c.addView(UiKit.hairline(this));
        batteryState = addStateRow(c, NavIcons.CLOCK, "电池优化白名单", "", this::openBatterySettings);
        c.addView(UiKit.hairline(this));
        dndState = addStateRow(c, NavIcons.MOON, "勿扰访问权限", "", () -> {
            try { startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)); }
            catch (Exception e) { toast("打不开勿扰设置页"); }
        });
        c.addView(UiKit.hairline(this));
        usageState = addStateRow(c, NavIcons.APP, "使用情况访问（可选）", "", this::openUsageSettings);
        c.addView(UiKit.hairline(this));
        rootState = addStateRow(c, NavIcons.GEAR, "root 权限", "检测中…", () -> {
            new Thread(() -> {
                boolean ok = RootShell.recheck();
                rootOk = ok;
                final String err = RootShell.lastError();
                runOnUiThread(() -> {
                    toast(ok ? "root 可用" : "root 仍不可用：" + (err == null ? "" : err.split("\n")[0]));
                    refreshStatus();
                });
            }, "rumian-root").start();
        });
        c.addView(UiKit.hairline(this));
        TextView diag = addStateRow(c, NavIcons.SLIDERS, "运行诊断", "查看 ›", this::showDiagnostics);
        diag.setTextColor(theme.accentTint);
        return c;
    }

    private TextView addStateRow(GlowCard c, int iconId, String title, String initText, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(UiKit.dpi(this, 46));
        row.setPadding(UiKit.dpi(this, 4), UiKit.dpi(this, 10),
                UiKit.dpi(this, 4), UiKit.dpi(this, 10));
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(UiKit.dp(this, 12));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(theme.ripple), null, mask));

        if (iconId > 0) {
            NavIcons.IconView iv = NavIcons.view(this, iconId, 18, theme.sub);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-2, -2);
            ilp.rightMargin = UiKit.dpi(this, 12);
            row.addView(iv, ilp);
        }
        row.addView(UiKit.text(this, title, 14.5f, theme.text),
                new LinearLayout.LayoutParams(0, -2, 1f));
        TextView state = UiKit.text(this, initText, 12.5f, theme.sub);
        state.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        row.addView(state);
        row.setOnClickListener(v -> { if (action != null) action.run(); });
        c.addView(row);
        return state;
    }

    private void showDiagnostics() {
        StringBuilder sb = new StringBuilder();
        sb.append("外观主题：").append(theme.light ? "晨雾凝光" : "暗夜月影").append('\n');
        sb.append("悬浮窗权限：").append(Settings.canDrawOverlays(this) ? "已授权" : "未授权").append('\n');
        sb.append("无障碍服务：").append(A11yService.isConnected() ? "已开启" : "未开启").append('\n');
        sb.append("使用情况访问：").append(ForegroundApp.hasUsagePermission(this) ? "已授权" : "未授权").append('\n');
        sb.append("前台识别：").append(ForegroundApp.debug())
                .append(" ｜ 实时窗口：").append(String.valueOf(A11yService.queryTopAppPackage(this))).append('\n');
        sb.append("防破功保护：").append(Prefs.antiTamper(this) ? "开" : "关")
                .append(" ｜ 设备管理：").append(NightOrderDeviceAdmin.isActive(this) ? "开" : "关").append('\n');
        sb.append("root：").append(rootOk == null ? "检测中" : (rootOk ? "可用" : "未获取")).append('\n');
        sb.append("锁机服务：").append(serviceRunning() ? "运行中" : "未运行").append('\n');
        sb.append("自动锁机：").append(Prefs.overlay(this) ? "开" : "关")
                .append(" ｜ 严格模式：").append(Prefs.strict(this) ? "开" : "关").append('\n');
        sb.append("白名单：").append(Prefs.whitelist(this).size()).append(" 个")
                .append(Prefs.whiteLimitMin(this) > 0 ? "（限时 " + Prefs.whiteLimitMin(this) + " 分）" : "（不限时）")
                .append('\n');
        long mu = Prefs.manualUntil(this);
        sb.append("立即锁机：").append(mu > System.currentTimeMillis()
                ? "剩 " + Math.max(0, (mu - System.currentTimeMillis()) / 1000) + " 秒" : "无").append('\n');
        sb.append("时间窗：").append(Prefs.fmt(Prefs.startMin(this)))
                .append(" – ").append(Prefs.fmt(Prefs.endMin(this)))
                .append(Prefs.inWindowNow(this) ? "（当前在窗内）" : "（当前在窗外）").append('\n');
        sb.append("转场动效：").append(cn.deepseek.rumian.ui.SeamlessTransition.statusLabel()).append('\n');
        sb.append("无障碍自愈：")
                .append(cn.deepseek.rumian.core.A11yKeeper.selfHealCapabilityLabel(this))
                .append(" ｜ 状态：")
                .append(cn.deepseek.rumian.core.A11yKeeper.getState(this).name());

        new AlertDialog.Builder(this)
                .setTitle("运行诊断")
                .setMessage(sb.toString())
                .setPositiveButton("自动修复无障碍", (d, w) -> new Thread(() -> {
                    boolean ok = cn.deepseek.rumian.core.A11yKeeper.healNowSync(this, "DIAGNOSTICS");
                    runOnUiThread(() -> {
                        toast(ok ? "已触发无障碍自愈重连" : "未获得 Root 或 WRITE_SECURE_SETTINGS，请去系统设置开启");
                        refreshStatus();
                    });
                }).start())
                .setNegativeButton("关闭", null)
                .show();
    }

    private void openOverlaySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) { toast("打不开悬浮窗设置"); }
    }

    private void openA11ySettings() {
        cn.deepseek.rumian.core.A11yKeeper.State st =
                cn.deepseek.rumian.core.A11yKeeper.getState(this);
        if (st == cn.deepseek.rumian.core.A11yKeeper.State.CRASHED_OR_UNBOUND
                && (cn.deepseek.rumian.core.A11yKeeper.hasWriteSecureSettings(this)
                || Boolean.TRUE.equals(rootOk))) {
            toast("检测到无障碍异常掉线，正在自动重连…");
            cn.deepseek.rumian.core.A11yKeeper.ensureAliveAsync(this, "ROW_CLICK", true);
            ui.postDelayed(this::refreshStatus, 650);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && !A11yService.isConnected()) {
            showA11yGuideDialog();
            return;
        }
        try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
        catch (Exception e) { toast("打不开无障碍设置"); }
    }

    private void showKeepAliveGuideDialog() {
        if (isFinishing() || isDestroyed()) return;
        if (guidedDialog != null && guidedDialog.isShowing()) {
            try { guidedDialog.dismiss(); } catch (Throwable ignored) {}
        }
        boolean canSelfHeal = cn.deepseek.rumian.core.A11yKeeper.hasWriteSecureSettings(this)
                || Boolean.TRUE.equals(rootOk);
        cn.deepseek.rumian.core.A11yKeeper.State st = cn.deepseek.rumian.core.A11yKeeper.getState(this);

        LinearLayout box = UiKit.glassDialogBox(this);
        box.addView(UiKit.sectionTitle(this, "后台保活与无障碍防掉线"));

        TextView msg = UiKit.text(this,
                "系统清后台或夜间休眠会杀掉无障碍服务，导致次日无法自动重连。建议做以下 3 步：\n"
                        + "• 允许「系统自启动」与「耗电完全允许后台行为」\n"
                        + "• 多任务最近列表下滑锁定「夜序」卡片\n"
                        + "• 自愈能力：" + cn.deepseek.rumian.core.A11yKeeper.selfHealCapabilityLabel(this)
                        + "\n• 当前连接态：" + (st == cn.deepseek.rumian.core.A11yKeeper.State.CONNECTED
                        ? "已连接" : (st == cn.deepseek.rumian.core.A11yKeeper.State.CRASHED_OR_UNBOUND
                        ? "异常掉线（故障态）" : "未开启")),
                12.5f, theme.sub);
        msg.setLineSpacing(UiKit.dpi(this, 4), 1f);
        msg.setPadding(0, UiKit.dpi(this, 10), 0, UiKit.dpi(this, 16));
        box.addView(msg);

        final AlertDialog[] holder = new AlertDialog[1];
        android.widget.Button autoStartBtn = UiKit.primary(this, "打开系统自启动管理", theme, v -> openOemAutoStartSettings());
        box.addView(autoStartBtn, new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 44)));

        android.widget.Button powerBtn = UiKit.ghost(this, "打开耗电管理（允许完全后台）", theme, v -> openOemPowerControlSettings());
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 42));
        plp.topMargin = UiKit.dpi(this, 8);
        box.addView(powerBtn, plp);

        String mfg = (Build.MANUFACTURER + " " + Build.BRAND).toLowerCase(java.util.Locale.US);
        if (mfg.contains("xiaomi") || mfg.contains("redmi") || mfg.contains("poco")) {
            android.widget.Button miBtn = UiKit.ghost(this, "小米权限管理（开后台弹出界面）", theme,
                    v -> openXiaomiPermSettings());
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 42));
            mlp.topMargin = UiKit.dpi(this, 8);
            box.addView(miBtn, mlp);
        }

        android.widget.Button thirdBtn;
        if (canSelfHeal) {
            thirdBtn = UiKit.ghost(this, "立即自动修复无障碍", theme, v -> {
                toast("正在触发无障碍自愈…");
                cn.deepseek.rumian.core.A11yKeeper.ensureAliveAsync(this, "MANUAL_FIX", true);
                ui.postDelayed(() -> {
                    refreshStatus();
                    toast(A11yService.isConnected() ? "无障碍已恢复连接" : "已发送修复指令，请稍候查看");
                }, 700);
            });
        } else {
            thirdBtn = UiKit.ghost(this, "复制免 Root 防掉线 ADB 命令", theme, v -> {
                String cmd = "adb shell pm grant " + getPackageName()
                        + " android.permission.WRITE_SECURE_SETTINGS";
                android.content.ClipboardManager cm =
                        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("a11y_heal_cmd", cmd));
                }
                toast("已复制：在电脑执行一次即可永久免 Root 秒恢复无障碍");
            });
        }
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 42));
        tlp.topMargin = UiKit.dpi(this, 8);
        box.addView(thirdBtn, tlp);

        android.widget.Button closeBtn = UiKit.ghost(this, "关闭", theme, v -> {
            if (holder[0] != null) holder[0].dismiss();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 40));
        clp.topMargin = UiKit.dpi(this, 6);
        box.addView(closeBtn, clp);

        AlertDialog d = new AlertDialog.Builder(this).setView(box).create();
        holder[0] = d;
        guidedDialog = d;
        d.show();
        UiKit.makeGlassDialogWindow(d);
    }

    private void openOemAutoStartSettings() {
        Intent[] candidates = new Intent[]{
                new Intent("com.oplus.battery.permission.startup.StartupAppListActivity"),
                new Intent().setClassName("com.coloros.safecenter",
                        "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                new Intent().setClassName("com.miui.securitycenter",
                        "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                new Intent().setClassName("com.huawei.systemmanager",
                        "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                new Intent().setClassName("com.iqoo.secure",
                        "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()))
        };
        for (Intent it : candidates) {
            try {
                startActivity(it);
                return;
            } catch (Throwable ignored) {}
        }
        toast("请前往系统「手机管家 → 应用自启动」开启夜序");
    }

    private void openOemPowerControlSettings() {
        Intent[] candidates = new Intent[]{
                new Intent("oplus.intent.action.power_control"),
                new Intent().setClassName("com.oplus.battery",
                        "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"),
                new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName())),
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()))
        };
        for (Intent it : candidates) {
            try {
                startActivity(it);
                return;
            } catch (Throwable ignored) {}
        }
        openBatterySettings();
    }

    private void openXiaomiPermSettings() {
        Intent[] candidates = new Intent[]{
                new Intent("miui.intent.action.APP_PERM_EDITOR")
                        .setClassName("com.miui.securitycenter",
                                "com.miui.permcenter.permissions.PermissionsEditorActivity")
                        .putExtra("extra_pkgname", getPackageName()),
                new Intent("miui.intent.action.APP_PERM_EDITOR")
                        .putExtra("extra_pkgname", getPackageName()),
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()))
        };
        for (Intent it : candidates) {
            try {
                startActivity(it);
                return;
            } catch (Throwable ignored) {}
        }
        toast("请前往「设置 → 权限管理 → 后台弹出界面」允许夜序");
    }

    private void showA11yGuideDialog() {
        if (isFinishing() || isDestroyed()) return;
        if (guidedDialog != null && guidedDialog.isShowing()) {
            try { guidedDialog.dismiss(); } catch (Throwable ignored) {}
        }
        LinearLayout box = UiKit.glassDialogBox(this);
        box.addView(UiKit.sectionTitle(this, "开启无障碍服务"));

        TextView msg = UiKit.text(this,
                "Android 13+ 侧载安装的应用若在无障碍列表显示「受限设置 / 开关置灰」：\n"
                        + "1. 先点下方「先打开应用信息（解受限设置）」\n"
                        + "2. 点击右上角「⋮」菜单 → 允许受限设置\n"
                        + "3. 返回后点「直达无障碍开关」找到「夜序」开启",
                12.5f, theme.sub);
        msg.setLineSpacing(UiKit.dpi(this, 4), 1f);
        msg.setPadding(0, UiKit.dpi(this, 10), 0, UiKit.dpi(this, 18));
        box.addView(msg);

        final AlertDialog[] holder = new AlertDialog[1];
        android.widget.Button directBtn = UiKit.primary(this, "直达无障碍开关", theme, v -> {
            if (holder[0] != null) holder[0].dismiss();
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (Exception e) { toast("打不开无障碍设置"); }
        });
        box.addView(directBtn, new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 46)));

        android.widget.Button appInfoBtn = UiKit.ghost(this, "先打开应用信息（解受限设置）", theme, v -> {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                toast("打不开应用信息页");
            }
        });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 42));
        alp.topMargin = UiKit.dpi(this, 8);
        box.addView(appInfoBtn, alp);

        android.widget.Button cancelBtn = UiKit.ghost(this, "暂不设置", theme, v -> {
            guidedSetupActive = false;
            guidedLastStep = -1;
            if (holder[0] != null) holder[0].dismiss();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, UiKit.dpi(this, 40));
        clp.topMargin = UiKit.dpi(this, 6);
        box.addView(cancelBtn, clp);

        AlertDialog d = new AlertDialog.Builder(this).setView(box).create();
        holder[0] = d;
        guidedDialog = d;
        d.show();
        UiKit.makeGlassDialogWindow(d);
    }

    private void openUsageSettings() {
        try { startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); }
        catch (Exception e) { toast("打不开该设置页"); }
    }

    private void openBatterySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
            catch (Exception ignored) {}
        }
    }

    private void openAlarmSettings() {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) { toast("打不开精确闹钟设置"); }
        }
    }

    // ---------------- 状态刷新 ----------------

    private void rebuildAllPages() {
        if (pages[0] == null) return;
        for (LinearLayout p : pages) p.removeAllViews();
        fillTabPages();
        refreshStatus();
    }

    private void setDotColor(int color) {
        if (statusDot == null) return;
        Drawable bg = statusDot.getBackground();
        if (bg instanceof GradientDrawable) ((GradientDrawable) bg).setColor(color);
    }

    private void refreshStatus() {
        if (statusLine == null) return;
        updating = true;
        try {
            long now = System.currentTimeMillis();
            boolean manual = Prefs.manualActive(this);
            boolean planActive = cn.deepseek.rumian.core.PlanLockCoordinator.isPlanActive(this);
            boolean manualOnly = manual && !planActive;
            boolean inWindow = Prefs.inWindowNow(this);
            boolean autoEnabled = Prefs.overlay(this) || Prefs.strict(this);
            boolean tempPass = Prefs.isTempPassActive(this);
            boolean bypass = now < Prefs.bypassUntil(this);
            boolean skipped = Prefs.isTonightSkipped(this);
            String nightDate = Prefs.targetNightDate(this);
            boolean suppressed = PlanSuppressionStore.isSuppressed(this, nightDate);
            boolean autoActive = ((autoEnabled && inWindow) || planActive)
                    && !suppressed && !tempPass && !bypass;

            if (tempPassBanner != null) {
                if (tempPass) {
                    long remMs = cn.deepseek.rumian.logic.TempPassPolicy.remainingMs(
                            now, Prefs.tempPassUntil(this));
                    if (tempPassText != null) {
                        tempPassText.setText("临时放行中 · 剩 " + fmtDur(remMs) + " 自动复锁");
                    }
                    tempPassBanner.setVisibility(View.VISIBLE);
                } else {
                    tempPassBanner.setVisibility(View.GONE);
                }
            }

            SleepWindow curWin = SleepSchedulePolicy.currentWindow(
                    Prefs.startMin(this), Prefs.endMin(this), Prefs.daysMask(this),
                    Prefs.weekendEnabled(this), Prefs.weekendStartMin(this), Prefs.weekendEndMin(this),
                    Prefs.skipDate(this), Prefs.delayDate(this), Prefs.delayMin(this),
                    now, ZoneId.systemDefault());
            SleepWindow nextWin = SleepSchedulePolicy.nextWindow(
                    Prefs.startMin(this), Prefs.endMin(this), Prefs.daysMask(this),
                    Prefs.weekendEnabled(this), Prefs.weekendStartMin(this), Prefs.weekendEndMin(this),
                    Prefs.skipDate(this), Prefs.delayDate(this), Prefs.delayMin(this),
                    now, ZoneId.systemDefault());

            int dialBed = Prefs.startMin(this);
            int dialWake = Prefs.endMin(this);
            String dialSub;

            if (tempPass) {
                String rem = fmtDur(cn.deepseek.rumian.logic.TempPassPolicy.remainingMs(
                        now, Prefs.tempPassUntil(this)));
                statusLine.setText("临时放行中 · 剩 " + rem + " 自动复锁");
                statusLine.setTextColor(theme.amber);
                setDotColor(theme.amber);
                dialSub = "临时放行 · 剩 " + rem;
            } else if (bypass) {
                statusLine.setText("已临时放行 · 本时段不再锁");
                statusLine.setTextColor(theme.warn);
                setDotColor(theme.warn);
                dialSub = "本时段已临时放行";
            } else if (manualOnly) {
                String rem = fmtDur(Prefs.manualUntil(this) - now);
                statusLine.setText("立即锁机中 · 剩余 " + rem);
                statusLine.setTextColor(theme.accentTint);
                setDotColor(theme.accentTint);
                dialSub = "专注锁机中 · 剩余 " + rem;
            } else if (suppressed) {
                statusLine.setText("今晚已提前解锁 · 明晚自动恢复");
                statusLine.setTextColor(theme.warn);
                setDotColor(theme.warn);
                dialSub = "今晚已提前解锁";
            } else if (autoActive) {
                int wakeMin = dialWake;
                if (curWin != null) {
                    java.time.ZonedDateTime ez = java.time.Instant.ofEpochMilli(curWin.endTs)
                            .atZone(ZoneId.systemDefault());
                    wakeMin = ez.getHour() * 60 + ez.getMinute();
                }
                statusLine.setText("锁机生效中 · " + Prefs.fmt(wakeMin) + " 自动解除");
                statusLine.setTextColor(theme.ok);
                setDotColor(theme.ok);
                if (curWin != null) {
                    long leftMin = Math.max(0L, (curWin.endTs - now + 59_999L) / 60_000L);
                    dialSub = "正在守护中 · 距解锁 " + (leftMin / 60) + " 小时 " + (leftMin % 60) + " 分";
                } else {
                    dialSub = "正在守护中";
                }
            } else if (skipped) {
                statusLine.setText("已跳过今晚 · 明晚自动恢复");
                statusLine.setTextColor(theme.accentTint);
                setDotColor(theme.accentTint);
                dialSub = "已跳过今晚 · 明晚恢复";
            } else if (autoEnabled) {
                String dNote = Prefs.tonightDelayMin(this) > 0 ? "（已推迟 30 分）" : "";
                statusLine.setText("待机 · 今晚 " + Prefs.fmt(dialBed) + " 开始" + dNote);
                statusLine.setTextColor(theme.text);
                setDotColor(theme.ok);
                if (nextWin != null && nextWin.startTs > now) {
                    long waitMin = Math.max(1L, (nextWin.startTs - now + 59_999L) / 60_000L);
                    dialSub = "距入眠还有 " + (waitMin / 60) + " 小时 " + (waitMin % 60) + " 分";
                } else {
                    dialSub = "今晚 " + Prefs.fmt(dialBed) + " 自动锁定";
                }
            } else {
                statusLine.setText("未开启自动锁机");
                statusLine.setTextColor(theme.sub);
                setDotColor(theme.muted);
                dialSub = "自动锁机未开启";
            }

            if (heroDial != null) {
                heroDial.setState(dialBed, dialWake,
                        autoEnabled && !skipped && !bypass && !suppressed && !tempPass,
                        manualOnly || autoActive, dialSub);
            }

            if (lockRemain != null) {
                lockRemain.setText(manualOnly
                        ? "本次锁机剩余 " + fmtDur(Prefs.manualUntil(this) - now)
                        : "锁定期间仅白名单应用可用");
            }

            int whiteSize = Prefs.whitelist(this).size();
            if (whiteCount != null) {
                whiteCount.setText("已放行 " + whiteSize + " 款应用 · 电话、系统设置与输入法始终可用");
            }
            if (overviewWhiteVal != null) {
                overviewWhiteVal.setText(whiteSize + " 个");
            }
            if (overviewQuotaVal != null) {
                try {
                    QuotaManager.Quota q = QuotaManager.quota(this);
                    overviewQuotaVal.setText(q.remaining + " / " + q.limit);
                    overviewQuotaVal.setTextColor(q.remaining > 0 ? theme.accentTint : theme.warn);
                } catch (Throwable ignored) {}
            }
            if (overviewStreakVal != null) {
                int streak = 0;
                try {
                    List<SleepStats.Record> sRows = new ArrayList<>();
                    cn.deepseek.rumian.data.SleepRecordDao rdao =
                            new cn.deepseek.rumian.data.SleepRecordDao(this);
                    for (cn.deepseek.rumian.data.SleepRecordDao.Row r : rdao.recent(30)) {
                        sRows.add(new SleepStats.Record(r.sleepDate, r.status));
                    }
                    cn.deepseek.rumian.data.SleepPlanDao.Row p =
                            new cn.deepseek.rumian.data.SleepPlanDao(this).defaultPlan();
                    Set<String> paused = cn.deepseek.rumian.core.PlanEngine.pausedDates(this, p, 30);
                    streak = SleepStats.summarize(sRows, paused).streak;
                } catch (Throwable ignored) {}
                overviewStreakVal.setText(streak + " 天");
            }

            if (swAutoHome != null) swAutoHome.setCheckedSilent(Prefs.overlay(this));
            if (swDnd != null) swDnd.setCheckedSilent(Prefs.autoDnd(this));
            if (swWeekend != null) swWeekend.setCheckedSilent(Prefs.weekendEnabled(this));
            if (swRemind != null) swRemind.setCheckedSilent(Prefs.preRemind(this));
            if (swTamper != null) swTamper.setCheckedSilent(Prefs.antiTamper(this));

            if (deviceAdminState != null) {
                boolean adm = NightOrderDeviceAdmin.isActive(this);
                deviceAdminState.setText(adm ? "已开启" : "未开启 ›");
                deviceAdminState.setTextColor(adm ? theme.ok : theme.accentTint);
            }

            if (overlayState != null) {
                boolean o = Settings.canDrawOverlays(this);
                overlayState.setText(o ? "已就绪" : "去授权 ›");
                overlayState.setTextColor(o ? theme.ok : theme.warn);
            }
            if (a11yState != null) {
                cn.deepseek.rumian.core.A11yKeeper.State st =
                        cn.deepseek.rumian.core.A11yKeeper.getState(this);
                if (st == cn.deepseek.rumian.core.A11yKeeper.State.CONNECTED) {
                    a11yState.setText("已就绪");
                    a11yState.setTextColor(theme.ok);
                } else if (st == cn.deepseek.rumian.core.A11yKeeper.State.CRASHED_OR_UNBOUND) {
                    a11yState.setText("异常掉线 · 点此修复 ›");
                    a11yState.setTextColor(theme.warn);
                } else {
                    a11yState.setText("去开启 ›");
                    a11yState.setTextColor(theme.warn);
                }
            }
            if (keepAliveState != null) {
                boolean hasHeal = cn.deepseek.rumian.core.A11yKeeper.hasWriteSecureSettings(this)
                        || Boolean.TRUE.equals(rootOk);
                keepAliveState.setText(hasHeal ? "自愈已开启" : "建议配置 ›");
                keepAliveState.setTextColor(hasHeal ? theme.ok : theme.amber);
            }
            if (keyguardPermState != null) {
                boolean cover = Prefs.coverKeyguard(this);
                boolean conf = Prefs.keyguardPermConfirmed(this);
                if (!cover) {
                    keyguardPermState.setText("未启用");
                    keyguardPermState.setTextColor(theme.sub);
                } else if (conf) {
                    keyguardPermState.setText("已确认");
                    keyguardPermState.setTextColor(theme.ok);
                } else {
                    keyguardPermState.setText("待开启 ›");
                    keyguardPermState.setTextColor(theme.amber);
                }
            }
            if (usageState != null) {
                boolean u = ForegroundApp.hasUsagePermission(this);
                usageState.setText(u ? "已就绪" : "未授权 ›");
                usageState.setTextColor(u ? theme.ok : theme.sub);
            }
            if (dndState != null) {
                boolean d = false;
                try {
                    android.app.NotificationManager nm = getSystemService(android.app.NotificationManager.class);
                    d = nm != null && nm.isNotificationPolicyAccessGranted();
                } catch (Exception ignored) {}
                dndState.setText(d ? "已就绪" : "去授权 ›");
                dndState.setTextColor(d ? theme.ok : theme.warn);
            }
            if (batteryState != null) {
                boolean bat = isBatteryIgnored();
                batteryState.setText(bat ? "不受限制" : "去设置 ›");
                batteryState.setTextColor(bat ? theme.ok : theme.amber);
            }
            if (alarmState != null) {
                if (Build.VERSION.SDK_INT >= 31) {
                    boolean al = isExactAlarmAllowed();
                    alarmState.setText(al ? "已就绪" : "去设置 ›");
                    alarmState.setTextColor(al ? theme.ok : theme.amber);
                } else {
                    alarmState.setText("系统默认支持");
                    alarmState.setTextColor(theme.ok);
                }
            }
            if (rootState != null) {
                if (rootOk == null) { rootState.setText("检测中…"); rootState.setTextColor(theme.sub); }
                else {
                    rootState.setText(rootOk ? "可用" : "未获取");
                    rootState.setTextColor(rootOk ? theme.ok : theme.sub);
                }
            }

            int sec = (int) (now / 1000L);
            if (manual && sec != lastWidgetPushSec && sec % 30 == 0) {
                lastWidgetPushSec = sec;
                NightOrderWidgetProvider.requestUpdate(this);
            }
        } finally {
            updating = false;
        }
    }

    private String fmtDur(long ms) {
        long s = Math.max(0, ms / 1000);
        long h = s / 3600;
        long m = (s % 3600) / 60;
        long sec = s % 60;
        if (h > 0) return h + " 小时 " + m + " 分";
        if (m > 0) return m + " 分 " + sec + " 秒";
        return sec + " 秒";
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
