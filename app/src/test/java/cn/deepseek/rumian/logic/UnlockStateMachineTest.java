package cn.deepseek.rumian.logic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class UnlockStateMachineTest {

    @Test public void transitions() {
        assertTrue(UnlockStateMachine.canTransition(UnlockStateMachine.State.PENDING,
                UnlockStateMachine.State.RESERVED));
        assertTrue(UnlockStateMachine.canTransition(UnlockStateMachine.State.PENDING,
                UnlockStateMachine.State.FAILED));
        assertTrue(UnlockStateMachine.canTransition(UnlockStateMachine.State.RESERVED,
                UnlockStateMachine.State.SUCCEEDED));
        assertTrue(UnlockStateMachine.canTransition(UnlockStateMachine.State.RESERVED,
                UnlockStateMachine.State.FAILED));
        assertFalse(UnlockStateMachine.canTransition(UnlockStateMachine.State.SUCCEEDED,
                UnlockStateMachine.State.RESERVED));
        assertFalse(UnlockStateMachine.canTransition(UnlockStateMachine.State.FAILED,
                UnlockStateMachine.State.SUCCEEDED));
    }

    @Test public void terminalKeeps() {
        assertEquals(UnlockStateMachine.Outcome.KEEP, UnlockStateMachine.reconcile(
                UnlockStateMachine.State.SUCCEEDED, UnlockStateMachine.Phase.T44,
                true, true, true, false, 0));
        assertEquals(UnlockStateMachine.Outcome.KEEP, UnlockStateMachine.reconcile(
                UnlockStateMachine.State.FAILED, UnlockStateMachine.Phase.T41,
                false, true, true, false, 0));
    }

    @Test public void failedRestoreNeverSucceeds() {
        assertEquals(UnlockStateMachine.Outcome.FAIL_REFUND, UnlockStateMachine.reconcile(
                UnlockStateMachine.State.RESERVED, UnlockStateMachine.Phase.T44,
                true, true, true, true, 0));
    }

    @Test public void afterT41UnlockedAndOverlayGoneSucceeds() {
        assertEquals(UnlockStateMachine.Outcome.SUCCEED, UnlockStateMachine.reconcile(
                UnlockStateMachine.State.RESERVED, UnlockStateMachine.Phase.T41,
                true, true, true, false, 0));
    }

    @Test public void afterT41OverlayAttachedRetries() {
        assertEquals(UnlockStateMachine.Outcome.RETRY_T4, UnlockStateMachine.reconcile(
                UnlockStateMachine.State.RESERVED, UnlockStateMachine.Phase.T41,
                true, true, false, false, 0));
        assertEquals(UnlockStateMachine.Outcome.RETRY_T4, UnlockStateMachine.reconcile(
                UnlockStateMachine.State.RESERVED, UnlockStateMachine.Phase.T41,
                true, true, false, false, 2));
        assertEquals(UnlockStateMachine.Outcome.FAIL_REFUND, UnlockStateMachine.reconcile(
                UnlockStateMachine.State.RESERVED, UnlockStateMachine.Phase.T41,
                true, true, false, false, 3));
    }

    @Test public void beforeT41LockedRetriesThenFails() {
        assertEquals(UnlockStateMachine.Outcome.RETRY_T4, UnlockStateMachine.reconcile(
                UnlockStateMachine.State.RESERVED, UnlockStateMachine.Phase.NONE,
                true, false, true, false, 0));
        assertEquals(UnlockStateMachine.Outcome.FAIL_REFUND, UnlockStateMachine.reconcile(
                UnlockStateMachine.State.RESERVED, UnlockStateMachine.Phase.NONE,
                true, false, true, false, 3));
    }

    @Test public void sideEffectBeforeReserveMustRelock() {
        assertEquals(UnlockStateMachine.Outcome.RELOCK_AND_FAIL, UnlockStateMachine.reconcile(
                UnlockStateMachine.State.RESERVED, UnlockStateMachine.Phase.T41,
                false, true, true, false, 0));
    }

    @Test public void beforeT41ExternallyUnlockedRefunds() {
        assertEquals(UnlockStateMachine.Outcome.FAIL_REFUND, UnlockStateMachine.reconcile(
                UnlockStateMachine.State.RESERVED, UnlockStateMachine.Phase.T40,
                true, true, true, false, 0));
    }

    @Test public void canRunOrder() {
        assertTrue(UnlockStateMachine.canRun(UnlockStateMachine.Phase.T40,
                UnlockStateMachine.Phase.T41));
        assertTrue(UnlockStateMachine.canRun(UnlockStateMachine.Phase.T42,
                UnlockStateMachine.Phase.T43));
        assertFalse(UnlockStateMachine.canRun(UnlockStateMachine.Phase.T43,
                UnlockStateMachine.Phase.T42));
    }
}
