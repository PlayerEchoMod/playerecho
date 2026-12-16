package io.github.noncontextual.playerecho.brain.mt;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.core.Dbg;
import org.slf4j.Logger;
import io.github.noncontextual.playerecho.brain.core.Prof;

/**
 * 并行阶段开关（docs/design/perf_parallel_decide.md §6）与旧诊断（perf_mt.md §6）。
 */
public final class Mt {
    private static final Logger LOG = io.github.noncontextual.playerecho.brain.core.ModLog.LOG;
    /** 工作池线程数，0 = 原路径。 */
    public static int threads;
    public static final boolean frame = true;
    /** 旧 MT-0 诊断路径。 */
    public static boolean on;
    public static boolean verify;

    static {
        configure(SwitchRegistry.property("playerecho.brainThreads"), SwitchRegistry.property("playerecho.mtVerify"));
    }

    private Mt() {}

    /** perf_parallel_decide §6 */
    public static int requested(String property) {
        if (property == null) return Math.min(8, Math.max(0, Runtime.getRuntime().availableProcessors() - 1));
        try {
            return Math.max(0, Integer.parseInt(property.trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static int effective(int requested) {
        return Math.clamp(requested, 0, Runtime.getRuntime().availableProcessors());
    }

    public static void configure(String threadsProperty, String verifyProperty) {
        int req = requested(threadsProperty);
        threads = effective(req);
        verify = threads > 0 && "true".equalsIgnoreCase(verifyProperty);
        on = verify;
        if (req > threads) LOG.info("[mt] brainThreads={} requested; available processors={}", req, threads);
        if (threads > 0) LOG.info("[mt] brainThreads={} verify={}", threads, verify);
    }

    /** 方块版本号：活区块真的改了方块就 +1（WorldChunkBlockChangeMixin，只在服务端线程） */
    public static long blocks;

    public static void clearRuntime() {
        cur = null;
        curTick = blocks = 0;
        verifyRays = verifyMismatch = verifyAbort = chunkStale = 0;
    }

    public static void blockChanged() {
        blocks++;
    }

    /** 这一 tick 要不要做预测（fork 前问一次） */
    public static boolean predicting() {
        return on && (Prof.profile || verify);
    }

    /** 抽样：剖析测量时每兵每 4 tick 测一次（按每兵常数错峰），verify 时全测 */
    public static boolean sampled(long tick, int salt) {
        return verify || ((tick + salt) & 3) == 0;
    }

    private static MtBuffer cur;
    private static long curTick;

    /**
     * BrainSystem：这名兵开始决策。预测时消费点每 tick 都记下实际参数（下一 tick 的 fork 按它们预计），在样本里的 tick 才算键、计命中；
     * 不预测时 cur = null，消费点一次比较就返回
     */
    public static void enter(MtBuffer b, long tick) {
        b.begin(tick);
        boolean predict = predicting();
        b.sampled = predict && sampled(tick, b.salt);
        cur = predict ? b : null;
        curTick = tick;
    }

    public static void exit() {
        cur = null;
    }

    /** 正在决策的那名兵的缓冲区（只记参数还是也比键看 {@link MtBuffer#sampled}）；不预测时为 null */
    public static MtBuffer consumer() {
        return cur;
    }

    /** 消费点：拿实际输入的键去比 fork 时的条目，记一次结果；返回 take 的结果（MT-0 恒不采用） */
    public static Object consume(MtBuffer b, MtKernel k, Object at, MtKey now) {
        Object r = b.take(k, at, now, curTick);
        outcome(k, b.lastMiss);
        return r;
    }

    public static void outcome(MtKernel k, String miss) {
        if (Prof.profile) Prof.count(k.key(miss), 1);
    }

    // ---- verify ----
    public static long verifyRays, verifyMismatch, verifyAbort, chunkStale;
    private static final Dbg.Gate.First DETAIL_LOGS = new Dbg.Gate.First(20);

    public static void verified(String what, boolean same, Object live, Object table) {
        verifyRays++;
        if (Prof.profile) Prof.count(same ? "mt:verify:" + what + ":same" : "mt:verify:" + what + ":mismatch", 1);
        if (same) return;
        verifyMismatch++;
        if (DETAIL_LOGS.pass()) LOG.warn("[mt] verifyMismatch {} live={} table={}", what, live, table);
    }

    public static void aborted(String what, MtAbort a) {
        verifyAbort++;
        if (Prof.profile) Prof.count("mt:verify:" + what + ":abort:" + a.getMessage(), 1);
    }

    public static void stale(String what) {
        chunkStale++;
        if (Prof.profile) Prof.count("mt:verify:chunkStale", 1);
        if (DETAIL_LOGS.pass()) LOG.warn("[mt] chunk table entry is not the loaded chunk any more: {}", what);
    }
}
