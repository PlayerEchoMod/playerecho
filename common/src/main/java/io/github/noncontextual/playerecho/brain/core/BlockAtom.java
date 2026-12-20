package io.github.noncontextual.playerecho.brain.core;

import java.util.function.IntConsumer;

/** 挖一格、放一格共用的：哪一格、耐心、失败记忆、结果只回一次 */
abstract class BlockAtom {
    final long cell;
    final int patience, failTicks;
    final AtomFailMemory mem;
    private final IntConsumer navFail;
    private final AtomResult.Listener listener;
    AtomResult result;

    BlockAtom(long cell, int patience, AtomFailMemory mem, int failTicks, IntConsumer navFail, AtomResult.Listener listener) {
        this.cell = cell;
        this.patience = patience;
        this.mem = mem;
        this.failTicks = failTicks;
        this.navFail = navFail;
        this.listener = listener == null ? AtomResult.Listener.NONE : listener;
    }

    public long cell() {
        return cell;
    }

    /** null = 还没结束 */
    public AtomResult result() {
        return result;
    }

    public boolean finished() {
        return result != null;
    }

    /** 判定失败（耐心到了，或调用方的看门狗）：两边失败记忆都写；已结束则不重复写 */
    public AtomResult fail(String reason, int now) {
        if (result != null) return result;
        remember(now);
        if (navFail != null) navFail.accept(now);
        end(AtomResult.failed(reason));
        return result;
    }

    abstract void remember(int now);

    void end(AtomResult r) {
        if (result != null) return;
        result = r;
        listener.finished(r);
    }
}
