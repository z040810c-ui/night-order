package cn.deepseek.rumian;

import android.content.Context;
import android.provider.Settings;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** P0 回归：Launcher 不能再被 alwaysAllowed 放行；IME 识别/回看窗口。 */
@RunWith(AndroidJUnit4.class)
public class P0ForegroundRegressionTest {

    @Test public void launcherIsNotAlwaysAllowed() {
        Context ctx = ApplicationProvider.getApplicationContext();
        assertFalse(Packages.alwaysAllowed("com.android.launcher3"));
        assertFalse(Packages.alwaysAllowed("com.oppo.launcher"));
        assertFalse(Packages.isAlwaysAllowed(ctx, "com.android.launcher3"));
    }

    @Test public void defaultImeDetectedAndAllowed() {
        Context ctx = ApplicationProvider.getApplicationContext();
        String cur = Settings.Secure.getString(ctx.getContentResolver(),
                Settings.Secure.DEFAULT_INPUT_METHOD);
        Assume.assumeTrue(cur != null && cur.contains("/"));
        String pkg = cur.split("/")[0];
        assertTrue(Packages.isIme(ctx, pkg));
        assertTrue(Packages.isAlwaysAllowed(ctx, pkg));
    }

    @Test public void usageLookbackLongEnoughForIdleApp() {
        assertTrue(ForegroundApp.USAGE_LOOKBACK_MS >= 5 * 60_000L);
    }
}
