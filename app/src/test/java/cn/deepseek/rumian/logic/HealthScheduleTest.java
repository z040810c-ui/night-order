package cn.deepseek.rumian.logic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HealthScheduleTest {

    @Test public void scheduleMatchesV4() {
        int[] d = HealthSchedule.delays();
        assertEquals(5, d.length);
        assertEquals(20, d[0]);
        assertEquals(80, d[1]);
        assertEquals(170, d[2]);
        assertEquals(260, d[3]);
        assertEquals(320, d[4]);
        assertEquals(4, HealthSchedule.FINAL_INDEX);
    }

    @Test public void gapsAtLeastSixtySeconds() {
        int[] d = HealthSchedule.delays();
        for (int i = 1; i < d.length; i++) {
            assertTrue("gap " + i + " = " + (d[i] - d[i - 1]),
                    d[i] - d[i - 1] >= HealthSchedule.MIN_GAP_SECONDS);
        }
    }

    @Test public void limits() {
        assertEquals(4, HealthSchedule.MAX_RESTARTS);
        assertEquals(5, HealthSchedule.RETRY_DELAY_SECONDS);
        assertTrue(HealthSchedule.isValid());
    }
}
