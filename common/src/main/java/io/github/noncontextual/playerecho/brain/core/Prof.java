package io.github.noncontextual.playerecho.brain.core;

import java.util.Map;

/**
 * 性能剖析口（叶子，零依赖；AG1128 R3 L-T3 从 BrainSystem 搬来）：计时（t0 / lap / lap2 / prof）、计数（count / read）、剖析键（key）。
 * 剖析关着时零开销是合同：t0() 返回 0 且不读时钟，lap 什么都不做，计数点由调用方先判 {@link #profile}。
 * MT（perf_mt.md §2.2）：工作线程（{@link MtGuard.Worker}）上写本线程的表，join 后由 BrainSystem.drain 加回。
 */
public final class Prof {
    private Prof() {}

    /** 性能剖析（0.8.1，GameTest ac_perf_1 用）：开着时 Brain 按"快照：宿主类 / 技能：id"累计纳秒与次数，不改行为 */
    public static volatile boolean profile;
    public static final Map<String, long[]> PROF = new java.util.concurrent.ConcurrentHashMap<>();
    /** F0 剖析计时起点：剖析关着时返回 0 且不读时钟 */
    public static long t0() {
        return profile ? System.nanoTime() : 0;
    }

    /** 按诊断类别单独采样，没开这类日志就不读时钟。 */
    public static long t0(DebugCat category) {
        return category.on ? System.nanoTime() : 0;
    }

    /** F0：把 t0() 起到现在的耗时记到 key；剖析关着时什么都不做 */
    public static void lap(String key, long t0) {
        if (profile && t0 != 0) prof(byNeed(key), System.nanoTime() - t0);
    }

    /** 同 lap，并返回下一段的起点（剖析关着时返回 0 且不读时钟，与 t0() 一致） */
    public static long lap2(String key, long t0) {
        if (!profile || t0 == 0) return t0();
        long now = System.nanoTime();
        prof(byNeed(key), now - t0);
        return now;
    }

    /**
     * 按需要分开记的快照分段（docs/design/snapshot_on_demand.md §1，只作测量）：debug 类别 prof 时宿主建快照期间设 lapTag
     * （上一次决策的需要），各分段键后缀 @需要；关着时 lapTag 恒为 null
     */
    public static final boolean PROF_BY_NEED = DebugCat.PROF.on;
    public static Object lapTag;

    private static String byNeed(String key) {
        if (MtGuard.onWorker()) return key;
        Object t = lapTag;
        return t == null ? key : key(key, t);
    }
    /** 测量用的旁路（G2 ScanProbe，debug 类别 prof）：每笔剖析也交给它；null = 没有 */
    public static java.util.function.ObjLongConsumer<String> profTap;

    public static void prof(String key, long ns) {
        // MT（perf_mt.md §2.2）：工作线程上写本线程的表，join 后 drain 加回；long[] 的 += 不是原子操作
        if (Thread.currentThread() instanceof MtGuard.Worker w) {
            w.prof(key, ns);
            return;
        }
        if (profTap != null) profTap.accept(key, ns);
        long[] a = PROF.computeIfAbsent(key, k -> new long[2]);
        a[0] += ns;
        a[1]++;
    }

    /**
     * 剖析键（perf P3a #8）：按各段对象逐级查表，同一组段第一次才拼字符串；剖析开着时每 tick 上万次 prof，不能每次现拼。
     * 段 = 常量字符串、枚举、技能 id 之类不变的对象；只在服务端线程调
     */
    public static String key(Object a, Object b) {
        MtGuard.check("Prof.key");
        return name(step(step(KEYS, a), b), 2, a, b, null, null, null, null);
    }

    public static String key(Object a, Object b, Object c, Object d) {
        MtGuard.check("Prof.key");
        return name(step(step(step(step(KEYS, a), b), c), d), 4, a, b, c, d, null, null);
    }

    public static String key(Object a, Object b, Object c, Object d, Object e, Object f) {
        MtGuard.check("Prof.key");
        return name(step(step(step(step(step(step(KEYS, a), b), c), d), e), f), 6, a, b, c, d, e, f);
    }

    private static final class KeyNode {
        final java.util.HashMap<Object, KeyNode> next = new java.util.HashMap<>(4);
        String name;
    }

    private static final KeyNode KEYS = new KeyNode();

    private static KeyNode step(KeyNode n, Object part) {
        KeyNode c = n.next.get(part);
        if (c == null) n.next.put(part, c = new KeyNode());
        return c;
    }

    private static String name(KeyNode n, int parts, Object a, Object b, Object c, Object d, Object e, Object f) {
        if (n.name == null) {
            StringBuilder s = new StringBuilder().append(a).append(b);
            if (parts >= 4) s.append(c).append(d);
            if (parts >= 6) s.append(e).append(f);
            n.name = s.toString();
        }
        return n.name;
    }

    /**
     * P4-0 计数器（perf_p4.md §4）：键 → {累计值, 记录次数}，与 PROF 同开同清（profile on 清零），dump 时另列一段、另写 perf_counters_&lt;label&gt;.csv。
     * 调用方先判 {@link #profile}：剖析关着时一次比较都不多做。每 tick 的量（nav:*&#47;tick）在 endTick 记一次，均值 = 累计 / 次数
     */
    public static final Map<String, long[]> COUNTS = new java.util.concurrent.ConcurrentHashMap<>();

    public static void count(String key, long n) {
        if (Thread.currentThread() instanceof MtGuard.Worker w) {
            w.count(key, n);
            return;
        }
        long[] a = COUNTS.computeIfAbsent(key, k -> new long[2]);
        a[0] += n;
        a[1]++;
    }

    /** P4-0：读一个布尔时顺手计一次（剖析开着才计），返回原值；用在「这一项被求值了几次」的计数点 */
    public static boolean read(String key, boolean v) {
        if (profile) count(key, 1);
        return v;
    }
}
