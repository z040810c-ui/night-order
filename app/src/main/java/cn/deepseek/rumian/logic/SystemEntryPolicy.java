package cn.deepseek.rumian.logic;

/**
 * 系统入口受控放行状态机（设置/电话）。
 *
 * IDLE → LAUNCHING → ACTIVE → RETURNING → IDLE
 * - LAUNCHING 超时 → IDLE
 * - ACTIVE 只在目标包处于前台时保持；后台上下文（未知前台）不能永久放行：由 MAX_RELEASE 收敛
 * - RETURNING 超时 → IDLE
 * - 任何状态超过 MAX_RELEASE 强制 IDLE
 */
public final class SystemEntryPolicy {

    public enum State { IDLE, LAUNCHING, ACTIVE, RETURNING }

    public static final long LAUNCH_TIMEOUT_MS = 8000L;
    public static final long RETURN_TIMEOUT_MS = 5000L;
    public static final long MAX_RELEASE_MS = 10L * 60_000L;

    public static final class Input {
        public State state = State.IDLE;
        public long entryStartMs;
        public long updatedMs;
        public long nowMs;
        public String targetPkg;
        public String fgPkg;          // null/empty 表示未知前台
    }

    public static final class Output {
        public State state = State.IDLE;
        public String event;          // 状态迁移事件，用于日志
        public String reason;

        public boolean allows(String pkg) {
            boolean on = state == State.LAUNCHING || state == State.ACTIVE;
            return on && pkg != null && targetPkgHolder != null && pkg.equals(targetPkgHolder);
        }

        // allows() 需要 targetPkg，这里通过包内字段传递，避免调用方重复传参
        String targetPkgHolder;
    }

    private SystemEntryPolicy() {}

    public static Output next(Input in) {
        Output out = new Output();
        out.targetPkgHolder = in.targetPkg;
        if (in.state == null) in.state = State.IDLE;
        if (in.nowMs <= 0) in.nowMs = System.currentTimeMillis();
        long total = in.entryStartMs > 0 ? in.nowMs - in.entryStartMs : 0;
        if (in.entryStartMs > 0 && total > MAX_RELEASE_MS) {
            out.state = State.IDLE;
            out.event = "ENTRY_FORCE_IDLE_MAX_RELEASE";
            out.reason = "totalMs=" + total;
            return out;
        }
        String fg = (in.fgPkg == null || in.fgPkg.isEmpty()) ? null : in.fgPkg;
        switch (in.state) {
            case IDLE:
                out.state = State.IDLE;
                return out;
            case LAUNCHING:
                if (in.entryStartMs > 0 && in.nowMs - in.entryStartMs > LAUNCH_TIMEOUT_MS) {
                    out.state = State.IDLE;
                    out.event = "ENTRY_LAUNCH_TIMEOUT";
                    out.reason = "launch timeout";
                } else if (fg != null && fg.equals(in.targetPkg)) {
                    out.state = State.ACTIVE;
                    out.event = "ENTRY_ACTIVE";
                    out.reason = "target foreground";
                } else {
                    out.state = State.LAUNCHING;
                }
                return out;
            case ACTIVE:
                if (fg != null && !fg.equals(in.targetPkg)) {
                    out.state = State.RETURNING;
                    out.event = "ENTRY_RETURNING";
                    out.reason = "left target: " + fg;
                } else {
                    out.state = State.ACTIVE;
                }
                return out;
            case RETURNING:
                if (fg != null && fg.equals(in.targetPkg)) {
                    out.state = State.ACTIVE;
                    out.event = "ENTRY_BACK_ACTIVE";
                } else if (in.updatedMs > 0 && in.nowMs - in.updatedMs > RETURN_TIMEOUT_MS) {
                    out.state = State.IDLE;
                    out.event = "ENTRY_RETURN_TIMEOUT";
                } else {
                    out.state = State.RETURNING;
                }
                return out;
            default:
                out.state = State.IDLE;
                return out;
        }
    }
}
