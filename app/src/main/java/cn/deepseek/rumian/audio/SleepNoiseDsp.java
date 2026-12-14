package cn.deepseek.rumian.audio;

/**
 * 纯算法离线助眠白噪音合成引擎（零音频文件依赖，低 CPU 占用）。
 * 支持 4 种自然舒缓声景，带柔和防爆音限幅与无咔哒声平滑音量包络。
 */
public final class SleepNoiseDsp {

    public static final int SAMPLE_RATE = 22050;

    public enum Preset {
        RAIN("细雨轻落", "沙沙雨声遮蔽环境杂音"),
        OCEAN("夜间海浪", "约 9 秒节律起伏的海潮"),
        PINK("粉红暖噪", "低频柔润，均匀稳定底噪"),
        BREEZE("林间微风", "轻缓呼吸感的暖色风声");

        public final String title;
        public final String subtitle;

        Preset(String title, String subtitle) {
            this.title = title;
            this.subtitle = subtitle;
        }

        public Preset next() {
            Preset[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }

        public Preset prev() {
            Preset[] vals = values();
            return vals[(ordinal() + vals.length - 1) % vals.length];
        }
    }

    private Preset preset = Preset.RAIN;
    private long rngState = 0x9E3779B97F4A7C15L;
    private long sampleIndex = 0L;

    // Paul Kellet 粉红噪音滤波器状态
    private double b0, b1, b2, b3, b4, b5, b6;
    // 暖色低通状态
    private double lp1, lp2;
    // 雨滴瞬态能量包络
    private double dropEnv;
    // 平滑音量追踪（避免启停咔哒声）
    private float smoothedGain = 0f;

    public synchronized Preset getPreset() {
        return preset;
    }

    public synchronized void setPreset(Preset next) {
        if (next != null) {
            this.preset = next;
        }
    }

    /** 每次生成单声道 16-bit PCM 样本；targetGain 范围 [0f, 1f]。 */
    public synchronized void fillBuffer(short[] out, int count, float targetGain) {
        if (out == null || count <= 0) return;
        int len = Math.min(out.length, count);
        float goal = Math.max(0f, Math.min(1f, targetGain));
        double twoPiOverSr = (2.0 * Math.PI) / SAMPLE_RATE;

        for (int i = 0; i < len; i++) {
            float diff = goal - smoothedGain;
            if (Math.abs(diff) < 0.0005f) {
                smoothedGain = goal;
            } else {
                smoothedGain += diff > 0f ? 0.0006f : -0.0006f;
            }

            double white = nextWhite();
            // 经典 Paul Kellet 粉红噪音均衡
            b0 = 0.99886 * b0 + white * 0.0555179;
            b1 = 0.99332 * b1 + white * 0.0750759;
            b2 = 0.96900 * b2 + white * 0.1538520;
            b3 = 0.86650 * b3 + white * 0.3104856;
            b4 = 0.55000 * b4 + white * 0.5329522;
            b5 = -0.7616 * b5 - white * 0.0168980;
            double pink = (b0 + b1 + b2 + b3 + b4 + b5 + b6 + white * 0.5362) * 0.065;
            b6 = white * 0.115926;

            lp1 = lp1 * 0.92 + pink * 0.08;
            lp2 = lp2 * 0.982 + pink * 0.018;

            double sig;
            switch (preset) {
                case RAIN:
                    // 以柔润中高频细雨为主 + 极轻偶发近景水滴脉冲
                    if (nextUnit() < 0.00065) {
                        dropEnv = Math.min(0.45, dropEnv + 0.18 + nextUnit() * 0.14);
                    }
                    dropEnv *= 0.994;
                    double fineRain = pink * 0.52 + lp1 * 0.68;
                    sig = fineRain + white * dropEnv * 0.12;
                    break;
                case OCEAN:
                    // ~9 秒缓慢周期性潮汐起伏
                    double wavePhase = Math.sin(sampleIndex * twoPiOverSr * 0.11);
                    double wave = Math.pow(0.5 * (wavePhase + 1.0), 1.45);
                    double tide = 0.24 + 0.76 * wave;
                    sig = (lp1 * 0.72 + lp2 * 0.55 + pink * 0.22 * wave) * tide;
                    break;
                case BREEZE:
                    // ~14 秒微风缓坡调制，低通暖风感
                    double breezePhase = Math.sin(sampleIndex * twoPiOverSr * 0.07);
                    double gust = 0.32 + 0.68 * (0.5 * (breezePhase + 1.0));
                    sig = (lp1 * 0.62 + lp2 * 0.85) * gust;
                    break;
                case PINK:
                default:
                    sig = pink * 0.58 + lp1 * 0.52;
                    break;
            }

            sampleIndex++;
            // 软削波与暖色保护，限制在温和助眠响度
            double scaled = Math.tanh(sig * 1.4) * smoothedGain * 0.52;
            int pcm = (int) Math.round(scaled * 32767.0);
            if (pcm > 32767) pcm = 32767;
            else if (pcm < -32767) pcm = -32767;
            out[i] = (short) pcm;
        }
    }

    private double nextWhite() {
        // 两次 [0,1) 相加减 1 得三角分布白噪，毛刺更少更柔和
        return nextUnit() + nextUnit() - 1.0;
    }

    private double nextUnit() {
        long x = rngState;
        x ^= (x << 13);
        x ^= (x >>> 7);
        x ^= (x << 17);
        rngState = x;
        return ((x >>> 11) & 0x1FFFFFFFFFFFFFL) * (1.0 / 9007199254740992.0);
    }
}
