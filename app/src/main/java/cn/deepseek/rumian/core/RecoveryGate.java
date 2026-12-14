package cn.deepseek.rumian.core;

/** 恢复与 manual 锁创建共享的串行门，M0 最小实现。 */
public final class RecoveryGate {
    public static final Object LOCK = new Object();
    private RecoveryGate() {}
}
