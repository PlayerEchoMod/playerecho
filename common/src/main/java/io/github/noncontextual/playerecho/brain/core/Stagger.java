package io.github.noncontextual.playerecho.brain.core;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 按兵错相的相位（first_principles_1104 P1）：登记时按轮转计数分配，不靠 UUID 散列碰运气。
 * 每名首领一个计数，首领第一次登记时从全服已分配数接着排（先后出的两队首尾相接，全服合起来也匀）；起点是 reset 后第一次登记的 tick。
 * 第 k 个位置在 (tick + phase) ≡ 起点 − k (mod SPAN) 时轮到，与各兵自己哪一 tick 上线无关，逐 tick 上线的兵也散得开；
 * GameTest 在 reset 里清零，同一测试按同样的登记顺序拿到同样的相位。
 */
public final class Stagger {
    /** 各周期（2 / 3 / 4 / 5 / 10 / 20）的最小公倍数：顺序分配的任意前缀在这些周期的各余类上人数差 ≤ 1 */
    public static final int SPAN = 60;
    private static final UUID NO_OWNER = new UUID(0, 0);
    /** 首领 → {起始位置, 已分配数}；只在服务端线程读写 */
    private static final Map<UUID, long[]> GROUPS = new HashMap<>();
    private static long epoch, allocated;

    private Stagger() {}

    /** 下一名兵的相位，取值 0..SPAN−1；用法 (tick + phase) % period == 0，period 整除 SPAN */
    public static int next(UUID owner, long tick) {
        if (allocated == 0) epoch = tick;
        long[] g = GROUPS.computeIfAbsent(owner == null ? NO_OWNER : owner, k -> new long[]{allocated, 0});
        allocated++;
        return (int) Math.floorMod(g[0] + g[1]++ - epoch, (long) SPAN);
    }

    /**
     * 按相位每 period tick 一次的采样（诊断日志用）：(tick + phase) ≡ 0 (mod period)。period 是 4 的倍数时采到的 tick 都是这名兵的 LOD 决策 tick
     * （Brain.skip：(tick + phase mod 4) & 3 == 0），降频的兵也照样有行（research/idle_ring_1107 §4-1：按 UUID 散列采样的兵约 3/4 在降频期间一行都没有）
     */
    public static boolean sampled(long tick, int phase, int period) {
        return Math.floorMod(tick + phase, (long) period) == 0;
    }

    public static void reset() {
        GROUPS.clear();
        allocated = 0;
    }
}
