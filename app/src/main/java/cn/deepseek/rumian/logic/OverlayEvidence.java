package cn.deepseek.rumian.logic;

/** Overlay 实态（E3）判定结果（v4 §5.2）。 */
public enum OverlayEvidence {
    ATTACHED_SHOWN,
    ATTACHED_HIDDEN,
    NOT_ATTACHED,
    SERVICE_STOPPED_NOT_CLEANED,
    PROCESS_DEAD_CONFIRMED,
    UNKNOWN;

    public boolean isGone() {
        return this == NOT_ATTACHED || this == PROCESS_DEAD_CONFIRMED;
    }
}
