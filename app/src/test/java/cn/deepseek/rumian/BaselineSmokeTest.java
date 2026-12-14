package cn.deepseek.rumian;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 0.1 步工具链冒烟测试：确认 JUnit 4 能在本工程运行。 */
public class BaselineSmokeTest {

    @Test public void junitToolchainWorks() {
        assertEquals(4, 2 + 2);
        assertTrue("junit is available", true);
    }
}
