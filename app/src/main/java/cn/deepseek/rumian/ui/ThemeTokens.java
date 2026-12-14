package cn.deepseek.rumian.ui;

import android.content.Context;
import android.content.res.Configuration;

import cn.deepseek.rumian.Prefs;

/**
 * 双主题语义色彩令牌：
 * - 暗夜月影（Dark）：深邃黑曜石基底 + 鎏金香槟主强调，沉静克制；
 * - 晨雾凝光（Light）：温润瓷白纸感基底 + 黑曜石主按钮 + 古铜金点缀，清爽高级。
 */
public final class ThemeTokens {

    public final boolean light;
    public final int bg;
    public final int surface;
    public final int surfaceElevated;
    public final int surfaceSubtle;
    public final int border;
    public final int borderStrong;
    public final int divider;
    public final int text;
    public final int sub;
    public final int muted;
    public final int accent;
    public final int onAccent;
    public final int accentTint;
    public final int accentSoft;
    public final int accentBorder;
    public final int ok;
    public final int okSoft;
    public final int warn;
    public final int warnSoft;
    public final int amber;
    public final int amberSoft;
    public final int tabBarBg;
    public final int tabPillBg;
    public final int tabPillBorder;
    public final int scrimEnd;
    public final int ripple;
    public final int arcTrack;

    private ThemeTokens(boolean light) {
        this.light = light;
        if (light) {
            bg = 0xFFF5F3EE;
            surface = 0xFFFFFFFF;
            surfaceElevated = 0xFFFAF8F4;
            surfaceSubtle = 0xFFEDEAE2;
            border = 0x161A1815;
            borderStrong = 0x2A1A1815;
            divider = 0x121A1815;
            text = 0xFF161513;
            sub = 0xFF635E56;
            muted = 0xFF8E887E;
            accent = 0xFF191816;
            onAccent = 0xFFFAF8F4;
            accentTint = 0xFF8C6239;
            accentSoft = 0x168C6239;
            accentBorder = 0x428C6239;
            ok = 0xFF157F5E;
            okSoft = 0x16157F5E;
            warn = 0xFFC23B3B;
            warnSoft = 0x16C23B3B;
            amber = 0xFFA65E18;
            amberSoft = 0x18A65E18;
            tabBarBg = 0xF5FFFFFF;
            tabPillBg = 0xFF191816;
            tabPillBorder = 0x00000000;
            scrimEnd = 0xFFF5F3EE;
            ripple = 0x121A1815;
            arcTrack = 0xFFE8E4DC;
        } else {
            bg = 0xFF07080B;
            surface = 0xFF111318;
            surfaceElevated = 0xFF181B22;
            surfaceSubtle = 0xFF1D2029;
            border = 0x1AFFFFFF;
            borderStrong = 0x2EFFFFFF;
            divider = 0x14FFFFFF;
            text = 0xFFF4F1EA;
            sub = 0xFF9C978E;
            muted = 0xFF6B6760;
            accent = 0xFFE4C590;
            onAccent = 0xFF14110B;
            accentTint = 0xFFE4C590;
            accentSoft = 0x1FE4C590;
            accentBorder = 0x48E4C590;
            ok = 0xFF47CFA0;
            okSoft = 0x1F47CFA0;
            warn = 0xFFE86B6B;
            warnSoft = 0x20E86B6B;
            amber = 0xFFE8A456;
            amberSoft = 0x20E8A456;
            tabBarBg = 0xF012141A;
            tabPillBg = 0xFF232630;
            tabPillBorder = 0x3CE4C590;
            scrimEnd = 0xFF07080B;
            ripple = 0x18FFFFFF;
            arcTrack = 0xFF1D2028;
        }
    }

    private static final ThemeTokens DARK_INSTANCE = new ThemeTokens(false);
    private static final ThemeTokens LIGHT_INSTANCE = new ThemeTokens(true);

    public static ThemeTokens dark() {
        return DARK_INSTANCE;
    }

    public static ThemeTokens light() {
        return LIGHT_INSTANCE;
    }

    public static boolean isLight(Context c) {
        if (c == null) return false;
        int mode = Prefs.themeMode(c);
        if (mode == Prefs.THEME_LIGHT) return true;
        if (mode == Prefs.THEME_DARK) return false;
        int nightMask = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return nightMask != Configuration.UI_MODE_NIGHT_YES;
    }

    public static ThemeTokens of(Context c) {
        return isLight(c) ? LIGHT_INSTANCE : DARK_INSTANCE;
    }
}
