package cn.deepseek.rumian;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** AUD-09：开机决策路径（阶段一/计划锁/恢复收敛）纯逻辑单测。 */
public class BootDecisionTest {

    @Test public void recoveryWins() {
        assertEquals(0, BootReceiver.decideBootPath(true, true, true, true, true));
    }

    @Test public void planTakesPriorityOverStage1() {
        assertEquals(1, BootReceiver.decideBootPath(false, true, true, true, true));
    }

    @Test public void stage1OverlayWhenPlanDisabled() {
        assertEquals(2, BootReceiver.decideBootPath(false, false, true, false, false));
    }

    @Test public void stage1StrictWhenPlanDisabled() {
        assertEquals(2, BootReceiver.decideBootPath(false, false, false, true, false));
    }

    @Test public void stage1ManualWhenPlanDisabled() {
        assertEquals(2, BootReceiver.decideBootPath(false, false, false, false, true));
    }

    @Test public void noAction() {
        assertEquals(3, BootReceiver.decideBootPath(false, false, false, false, false));
    }
}
