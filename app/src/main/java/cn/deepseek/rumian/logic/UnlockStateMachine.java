package cn.deepseek.rumian.logic;

/**
 * 解锁请求状态机与崩溃对账判定（v4 §2、§4，纯 Java 可单测）。
 *
 * 状态：PENDING → RESERVED → SUCCEEDED / FAILED
 * 阶段：NONE/T40（preimage 前）/T41（运行时已清）/T42（会话已结束）/T43（遮罩已撤）/T44（Activity 已收）
 */
public final class UnlockStateMachine {

    public enum State { PENDING, RESERVED, SUCCEEDED, FAILED }

    public enum Phase { NONE, T40, T41, T42, T43, T44 }

    public enum Outcome { SUCCEED, RETRY_T4, RELOCK_AND_FAIL, FAIL_REFUND, KEEP }

    public static final int MAX_RETRY = 3;

    private UnlockStateMachine() {}

    public static boolean isTerminal(State s) {
        return s == State.SUCCEEDED || s == State.FAILED;
    }

    public static boolean canTransition(State from, State to) {
        switch (from) {
            case PENDING: return to == State.RESERVED || to == State.FAILED;
            case RESERVED: return to == State.SUCCEEDED || to == State.FAILED;
            default: return false;
        }
    }

    public static boolean phaseAtLeast(Phase p, Phase target) {
        return p != null && p.ordinal() >= target.ordinal();
    }

    /**
     * 崩溃/异常后的对账判定。
     *
     * @param quotaReserved 额度是否已预留
     * @param runtimeUnlocked 运行时锁是否已解除（E1）
     * @param overlayGone 遮罩是否确认消失（E3）
     * @param failedRestore 是否曾发生 preimage 恢复失败（该请求永久不得改判成功）
     * @param retryAttempts 已重试次数
     */
    public static Outcome reconcile(State state, Phase phase, boolean quotaReserved,
                                    boolean runtimeUnlocked, boolean overlayGone,
                                    boolean failedRestore, int retryAttempts) {
        if (state == null) return Outcome.KEEP;
        if (isTerminal(state)) return Outcome.KEEP;

        if (failedRestore) {
            // v4 §4.3：恢复失败过的请求不得改判 SUCCEEDED；保持/转 FAILED 由调用方退款
            return Outcome.FAIL_REFUND;
        }

        boolean unlocked = runtimeUnlocked && overlayGone;

        if (phaseAtLeast(phase, Phase.T41)) {
            if (!quotaReserved) {
                // 违反不变量 I1（副作用先于预留）：必须重新锁定并失败，不能白解锁
                return runtimeUnlocked ? Outcome.RELOCK_AND_FAIL : Outcome.FAIL_REFUND;
            }
            if (unlocked) return Outcome.SUCCEED;
            if (runtimeUnlocked && !overlayGone) {
                return retryAttempts < MAX_RETRY ? Outcome.RETRY_T4 : Outcome.FAIL_REFUND;
            }
            // 阶段 >= T41 但运行时仍锁定（可能异常较早发生）：幂等重试 T4
            return retryAttempts < MAX_RETRY ? Outcome.RETRY_T4 : Outcome.FAIL_REFUND;
        }

        // phase < T41：副作用尚未开始时崩溃（或根本未执行）
        if (runtimeUnlocked) {
            // 不变量 I1：副作用只会在 T41 之后发生。此时运行时已解锁，说明是外部原因
            // （自动解锁/恢复/其他路径），本请求不应记成功；已预留则退款。
            return Outcome.FAIL_REFUND;
        }
        return retryAttempts < MAX_RETRY ? Outcome.RETRY_T4 : Outcome.FAIL_REFUND;
    }

    /** T4 步骤是否允许在指定阶段执行（保证顺序与幂等）。 */
    public static boolean canRun(Phase phase, Phase step) {
        return phase != null && phase.ordinal() < step.ordinal();
    }
}
