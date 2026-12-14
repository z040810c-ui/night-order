package cn.deepseek.rumian.audio;

import org.junit.Test;

import static org.junit.Assert.*;

public class SleepNoiseDspTest {

    @Test public void allPresetsGenerateBoundedAudibleSignal() {
        short[] buf = new short[4096];
        for (SleepNoiseDsp.Preset p : SleepNoiseDsp.Preset.values()) {
            SleepNoiseDsp dsp = new SleepNoiseDsp();
            dsp.setPreset(p);
            dsp.fillBuffer(buf, buf.length, 1.0f);
            long absSum = 0L;
            int peak = 0;
            for (short s : buf) {
                int a = Math.abs((int) s);
                absSum += a;
                if (a > peak) peak = a;
            }
            assertTrue("Preset " + p + " should produce non-silent energy", absSum > 50_000L);
            assertTrue("Preset " + p + " should stay softly bounded without harsh clipping",
                    peak <= 26000);
        }
    }

    @Test public void zeroTargetGainOnFreshInstanceProducesSilence() {
        SleepNoiseDsp dsp = new SleepNoiseDsp();
        short[] buf = new short[1024];
        dsp.fillBuffer(buf, buf.length, 0f);
        for (short s : buf) {
            assertEquals(0, s);
        }
    }

    @Test public void presetCycleWrapsCleanlyInBothDirections() {
        SleepNoiseDsp.Preset p = SleepNoiseDsp.Preset.RAIN;
        assertEquals(SleepNoiseDsp.Preset.OCEAN, p.next());
        assertEquals(SleepNoiseDsp.Preset.BREEZE, p.prev());
        assertEquals(p, p.next().next().next().next());
        assertEquals(p, p.prev().prev().prev().prev());
    }
}
