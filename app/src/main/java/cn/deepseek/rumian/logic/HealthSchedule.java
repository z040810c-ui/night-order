package cn.deepseek.rumian.logic;

/**
 * D5 健康检查节奏（v4 §8 / §10.3，纯 Java 可单测）。
 * 检查点：+20s / +80s / +170s / +260s，最终 +320s。
 * 相邻检查点最小间隔 60s；每个检查点内最多 1 次服务重启 + 5s 后重探；整轮重启上限 4 次。
 */
public final class HealthSchedule {

    public static final int[] DELAYS_SECONDS = {20, 80, 170, 260, 320};
    public static final int FINAL_INDEX = DELAYS_SECONDS.length - 1;
    public static final int MIN_GAP_SECONDS = 60;
    public static final int RETRY_DELAY_SECONDS = 5;
    public static final int MAX_RESTARTS = 4;

    private HealthSchedule() {}

    public static int[] delays() {
        return DELAYS_SECONDS.clone();
    }

    public static boolean isValid() {
        for (int i = 1; i < DELAYS_SECONDS.length; i++) {
            if (DELAYS_SECONDS[i] - DELAYS_SECONDS[i - 1] < MIN_GAP_SECONDS) return false;
        }
        return DELAYS_SECONDS[0] >= 0;
    }
}
