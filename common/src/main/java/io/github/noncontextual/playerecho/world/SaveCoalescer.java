package io.github.noncontextual.playerecho.world;

import java.util.function.BooleanSupplier;

/**
 * 高频存盘合并（design/scale_700.md §3，TODO 4zah）：阵亡 / 遣散 / 首次记站位 / 珍珠落地 / 闲散补缺这类每名兵一次的事件只标脏，
 * 服务器 tick 末尾按 FLUSH_EVERY tick 至多整份写一次；服务器停止前补写。写盘前置语义（GenerationCommit、隐身 / 珍珠阶段等）不走这里，仍同步 save()。
 * 同步 save() 成功即写下全部内容，顺带清脏。不碰 Minecraft 类型（单测用）。
 */
final class SaveCoalescer {
    static final int FLUSH_EVERY = 100;
    private final BooleanSupplier writer;
    private boolean dirty;
    private int last = Integer.MIN_VALUE / 2;
    /** 合并写的次数（测试读） */
    int writes;

    SaveCoalescer(BooleanSupplier writer) {
        this.writer = writer;
    }

    void mark() {
        dirty = true;
    }

    boolean dirty() {
        return dirty;
    }

    /** 同步整份写成功：已经包含了标脏的内容 */
    void saved() {
        dirty = false;
    }

    /** 每 tick 末尾调；距上次合并写满 FLUSH_EVERY tick 且有脏数据才写。返回这次写没写 */
    boolean tick(int now) {
        if (!dirty || now - last < FLUSH_EVERY) return false;
        flush(now);
        return true;
    }

    /** 立即补写（服务器停止）；写失败保留脏标记，下次再试 */
    void flush(int now) {
        if (!dirty) return;
        dirty = false;
        last = now;
        writes++;
        if (!writer.getAsBoolean()) dirty = true;
    }
}
