package cn.deepseek.rumian.logic;

/** 实时证据快照（内存结构，≤256B，不落盘；判定只读实时证据）。 */
public final class EvidenceSnapshot {

    public boolean runtimeUnlocked;      // E1
    public boolean serviceAlive;         // E2
    public long heartbeatAgeMs;          // E2
    public OverlayEvidence overlay;      // E3
    public boolean lockActivityVisible;  // E4
    public boolean ackFromService;       // E5（仅辅助）

    public boolean overlayGone() { return overlay != null && overlay.isGone(); }

    /** 紧凑字符串（≤256B），用于审计 detail / 日志。 */
    public String compact() {
        return "E1=" + (runtimeUnlocked ? "unlocked" : "locked")
                + ";E2=" + (serviceAlive ? "alive" : "dead")
                + ";HB=" + (heartbeatAgeMs == Long.MAX_VALUE ? "-1" : heartbeatAgeMs)
                + ";E3=" + (overlay == null ? "null" : overlay.name())
                + ";E4=" + (lockActivityVisible ? "visible" : "none")
                + ";E5=" + (ackFromService ? "ack" : "no-ack");
    }
}
