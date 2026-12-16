package io.github.noncontextual.playerecho.brain.core;

/**
 * 守卫（perf_mt.md §3.5，MT-0 起常开）：只许主线程做的调用在 BrainWorker 上直接抛带栈的异常——原版取区块在工作线程上会死锁或悄悄返回 null，
 * 抽数 / 剖析键 / 录像带登记 / 视线预算 / 队伍记忆 / 认领表写入在工作线程上会改共享状态或依赖调用顺序。
 */
public final class MtGuard {
    private MtGuard() {}

    /** 大脑工作线程（mt.BrainWorker 是唯一实现）：守卫按它判；剖析 / 计数在它上面写本线程的表（{@link Prof}） */
    public interface Worker {
        void prof(String key, long ns);

        void count(String key, long n);
    }

    /** 当前线程是大脑工作线程 */
    public static boolean onWorker() {
        return Thread.currentThread() instanceof Worker;
    }

    public static void check(String what) {
        if (onWorker()) throw new Violation(what);
    }

    /** 同 check，带区块坐标；消息只在抛的时候拼（取区块是热路径） */
    public static void check(String what, int x, int z) {
        if (onWorker()) throw new Violation(what + "(" + x + "," + z + ")");
    }

    public static final class Violation extends IllegalStateException {
        private Violation(String what) {
            super("[mt] " + what + " called on brain worker " + Thread.currentThread().getName());
        }
    }
}
