package cn.deepseek.rumian.logic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SystemEntryPolicyTest {

    private static final long NOW = 1_800_000_000_000L;

    private SystemEntryPolicy.Input base(SystemEntryPolicy.State st) {
        SystemEntryPolicy.Input in = new SystemEntryPolicy.Input();
        in.state = st;
        in.entryStartMs = NOW - 1000;
        in.updatedMs = NOW - 1000;
        in.nowMs = NOW;
        in.targetPkg = "com.android.settings";
        in.fgPkg = "com.android.settings";
        return in;
    }

    @Test public void idleStaysIdle() {
        SystemEntryPolicy.Output o = SystemEntryPolicy.next(base(SystemEntryPolicy.State.IDLE));
        assertEquals(SystemEntryPolicy.State.IDLE, o.state);
        assertFalse(o.allows("com.android.settings"));
    }

    @Test public void launchingBecomesActiveWhenTargetForeground() {
        SystemEntryPolicy.Output o = SystemEntryPolicy.next(base(SystemEntryPolicy.State.LAUNCHING));
        assertEquals(SystemEntryPolicy.State.ACTIVE, o.state);
        assertEquals("ENTRY_ACTIVE", o.event);
        assertTrue(o.allows("com.android.settings"));
        assertFalse(o.allows("com.example.other"));
        assertFalse(o.allows(null));
    }

    @Test public void launchingTimesOut() {
        SystemEntryPolicy.Input in = base(SystemEntryPolicy.State.LAUNCHING);
        in.entryStartMs = NOW - SystemEntryPolicy.LAUNCH_TIMEOUT_MS - 1;
        SystemEntryPolicy.Output o = SystemEntryPolicy.next(in);
        assertEquals(SystemEntryPolicy.State.IDLE, o.state);
        assertEquals("ENTRY_LAUNCH_TIMEOUT", o.event);
        assertFalse(o.allows("com.android.settings"));
    }

    @Test public void activeGoesReturningWhenUserLeaves() {
        SystemEntryPolicy.Input in = base(SystemEntryPolicy.State.ACTIVE);
        in.fgPkg = "com.android.launcher";
        SystemEntryPolicy.Output o = SystemEntryPolicy.next(in);
        assertEquals(SystemEntryPolicy.State.RETURNING, o.state);
        assertEquals("ENTRY_RETURNING", o.event);
        assertFalse(o.allows("com.android.settings"));
        assertFalse(o.allows("com.android.launcher"));
    }

    @Test public void activeKeepsWhenUnknownForegroundButBounded() {
        SystemEntryPolicy.Input in = base(SystemEntryPolicy.State.ACTIVE);
        in.fgPkg = null;
        SystemEntryPolicy.Output o = SystemEntryPolicy.next(in);
        assertEquals(SystemEntryPolicy.State.ACTIVE, o.state);
        assertTrue(o.allows("com.android.settings"));
    }

    @Test public void returningTimeoutToIdle() {
        SystemEntryPolicy.Input in = base(SystemEntryPolicy.State.RETURNING);
        in.updatedMs = NOW - SystemEntryPolicy.RETURN_TIMEOUT_MS - 1;
        in.fgPkg = "com.android.launcher";
        SystemEntryPolicy.Output o = SystemEntryPolicy.next(in);
        assertEquals(SystemEntryPolicy.State.IDLE, o.state);
        assertEquals("ENTRY_RETURN_TIMEOUT", o.event);
    }

    @Test public void returningBackToTargetBecomesActive() {
        SystemEntryPolicy.Input in = base(SystemEntryPolicy.State.RETURNING);
        SystemEntryPolicy.Output o = SystemEntryPolicy.next(in);
        assertEquals(SystemEntryPolicy.State.ACTIVE, o.state);
        assertEquals("ENTRY_BACK_ACTIVE", o.event);
    }

    @Test public void maxReleaseForcesIdle() {
        SystemEntryPolicy.Input in = base(SystemEntryPolicy.State.ACTIVE);
        in.entryStartMs = NOW - SystemEntryPolicy.MAX_RELEASE_MS - 1;
        SystemEntryPolicy.Output o = SystemEntryPolicy.next(in);
        assertEquals(SystemEntryPolicy.State.IDLE, o.state);
        assertEquals("ENTRY_FORCE_IDLE_MAX_RELEASE", o.event);
        assertFalse(o.allows("com.android.settings"));
    }

    @Test public void targetNullAllowsNothing() {
        SystemEntryPolicy.Input in = base(SystemEntryPolicy.State.LAUNCHING);
        in.targetPkg = null;
        SystemEntryPolicy.Output o = SystemEntryPolicy.next(in);
        assertEquals(SystemEntryPolicy.State.LAUNCHING, o.state);
        assertFalse(o.allows("com.android.settings"));
        assertNull(o.event);
    }

    @Test public void launchingWithOtherForegroundStaysLaunching() {
        SystemEntryPolicy.Input in = base(SystemEntryPolicy.State.LAUNCHING);
        in.fgPkg = "com.android.launcher";
        SystemEntryPolicy.Output o = SystemEntryPolicy.next(in);
        assertEquals(SystemEntryPolicy.State.LAUNCHING, o.state);
        assertNull(o.event);
    }
}
