package io.github.noncontextual.playerecho.brain.mt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 每兵一份的带键结果缓冲区（perf_mt.md §3.2）。fork 时 {@link #put}：键 + 结果 + 代号（tick）；消费点 {@link #take}：代号相同、键逐项相同才给结果，
 * 否则返回 null，调用方照今天的代码现算——结果只取决于键是否相同，与谁算、在哪个线程算无关。一个内核可以有多个条目（at = 第几次调用 / 哪个目标）。
 * MT-0 只预测：结果写 {@link #PREDICTED}，消费点只计命中率、不采用。
 * <p>
 * {@link #record} 记下本 tick 消费点的实际参数（下一 tick fork 时按它们预计：调了哪几次、射了哪些目标、上一 tick 的 d…），{@link #begin} 在本兵本 tick 决策前清掉。
 */
public final class MtBuffer {
    /** MT-0 的占位结果：只有键，没有内核输出 */
    public static final Object PREDICTED = new Object() {
        @Override
        public String toString() {
            return "predicted";
        }
    };
    /** take 的未命中原因：没有本代的条目 */
    public static final String NONE = "none";

    private static final class Entry {
        final MtKey key = new MtKey();
        Object result;
        long gen = Long.MIN_VALUE;
    }

    public static final class Rec {
        public final Object at;
        public final double[] args;

        Rec(Object at, double[] args) {
            this.at = at;
            this.args = args;
        }
    }

    private static final MtKernel[] KERNELS = MtKernel.values();
    @SuppressWarnings("unchecked")
    private final Map<Object, Entry>[] entries = new Map[KERNELS.length];
    @SuppressWarnings("unchecked")
    private final List<Rec>[] recs = new List[KERNELS.length];
    private final int[] calls = new int[KERNELS.length];
    /** 上一次 take 的原因（null = 命中） */
    public String lastMiss;
    /** 最近一次决策完的 tick（下一 tick 只给上一 tick 决策过的兵预取） */
    public long lastDecided = Long.MIN_VALUE;
    /** 本 tick 这名兵在不在测量样本里（fork 与消费同一判据） */
    public boolean sampled;
    /** 抽样错峰用的每兵常数（BrainSystem.add 按 UUID 定，可复现） */
    public int salt;
    /** 宿主侧的预计输入（MtSense 用） */
    public Object memo;
    private long begun = Long.MIN_VALUE;

    public MtBuffer(int salt) {
        this.salt = salt;
        for (int i = 0; i < KERNELS.length; i++) {
            entries[i] = new HashMap<>(4);
            recs[i] = new ArrayList<>(4);
        }
    }

    /** fork：写一个条目，返回它的键（已清空，调用方填） */
    public MtKey put(MtKernel k, Object at, Object result, long gen) {
        Entry e = entries[k.ordinal()].computeIfAbsent(at, x -> new Entry());
        e.result = result;
        e.gen = gen;
        return e.key.clear();
    }

    /** 消费：代号与键都对得上给结果（并作废这个条目，同一结果只用一次），否则 null；原因写进 {@link #lastMiss} */
    public Object take(MtKernel k, Object at, MtKey now, long gen) {
        Entry e = entries[k.ordinal()].get(at);
        if (e == null || e.gen != gen) {
            lastMiss = NONE;
            return null;
        }
        e.gen = Long.MIN_VALUE;
        lastMiss = e.key.diff(now);
        return lastMiss == null ? e.result : null;
    }

    public void record(MtKernel k, Object at, double... args) {
        recs[k.ordinal()].add(new Rec(at, args));
    }

    /** 最近一次决策里这个内核的消费点参数（fork 读） */
    public List<Rec> recorded(MtKernel k) {
        return recs[k.ordinal()];
    }

    /** 本 tick 第几次调用（从 0 起） */
    public int nextCall(MtKernel k) {
        return calls[k.ordinal()]++;
    }

    /** 本兵本 tick 决策前：清掉上一 tick 的消费参数与调用序号；隔一阵清掉早已作废的条目（按目标对齐的会越攒越多） */
    public void begin(long tick) {
        if (begun == tick) return;
        begun = tick;
        for (int i = 0; i < KERNELS.length; i++) {
            recs[i].clear();
            calls[i] = 0;
        }
        if (tick % 200 == 0) for (Map<Object, Entry> m : entries) m.values().removeIf(e -> e.gen < tick - 1);
    }
}
