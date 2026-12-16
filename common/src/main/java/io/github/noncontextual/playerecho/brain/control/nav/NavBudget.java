package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.core.MtGuard;
import io.github.noncontextual.playerecho.brain.core.Prof;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * 全服共享的寻路预算与计时（docs/NAVIGATION.md §7）：每 tick 最多展开 nodesPerTick 个节点。
 * F1：另记本 tick 寻路墙钟（每次 grant 到 spend 之间），超过 NavParams.tickNanos 后 PathSearch 在节点之间让出、本 tick 余下 grant 为 0；
 * tickNanos = 0 关闭。只在服务端主线程用。
 */
public final class NavBudget {
    /** 对照（A/B）：-Dplayerecho.perfSearchCapMs=N 把上限换成 N 毫秒（上限开着时才生效） */
    private static final int CAP_MS = Integer.getInteger("playerecho.perfSearchCapMs", 0);
    /** 运行时开关（/playerecho dev navcap on|off、-Dplayerecho.navCap=true）：关着时本 tick 不设上限。启动参数关掉的（perfSearchCap=false）开了也没有上限可用 */
    /**
     * **默认关**（作者 11-13「前 10 秒几乎全在地狱门上一动不动，一分钟后还有很多不动」）：上限把几十个兵的第一次搜索排成了队。
     * 73 兵从悬空平台往中间搭（GameTest，冷 JVM）：上限 2 ms（按作者的游戏比专用服务端慢折算）第 200 tick 还有 66–71 名没动；
     * 不设上限 0 名没动、第 400 tick 到了 49 名，而开头 100 tick 超 50 ms 的 tick 数两边差不多（51 对 55）——开头那一段的开销大头不在搜索。
     * 搜索变便宜之后（11-13 的三处提速 + 悬空直线搭过去）上限换不来多少流畅，却让兵站着不动
     */
    public static boolean capOn = "true".equalsIgnoreCase(SwitchRegistry.property("playerecho.navCap"));
    private static LongSupplier clock = System::nanoTime;
    private static long tick = Long.MIN_VALUE;
    private static int left, searchers, lastSearchers;
    private static long draftTick = Long.MIN_VALUE;
    private static int draftLeft;
    private static long nanos, expanded;
    /** F1：本 tick 墙钟上限（0 = 关）、已记账的寻路墙钟、当前未记账额度的起点；open = 有额度发出还没 spend；本 tick 是否已超限 */
    private static long capNanos, usedNanos, openSince;
    private static boolean open, overTime;
    /**
     * N1（SUITE1207 回归修复；backoff_audit_1207 §6.3 风险）：旧分配按调用先后给额度，本 tick 的 left 被排在前面的兵用光，后面的兵拿 0。
     * 失败记忆让到不了的兵签名一变就重搜之后，排在后面的兵（jamato 坑里的将军）第二阶段搜索 ~440 tick 才拿够 4000 个节点。
     * 现在拿 0 的兵记下开始等的 tick；下一 tick 开头按等待时长（最久的先）给它们各预留一份，别人只能用预留之外的部分。
     * 重搜照样排队，只是不插到等得更久的兵前面；总节点数不变。
     */
    /** owner → {开始等的 tick, 最近一次要额度的 tick, 拿 0 的次数} */
    private static final java.util.Map<UUID, long[]> waiting = new java.util.HashMap<>();
    private static final java.util.Map<UUID, Integer> held = new java.util.HashMap<>();
    private static int heldTotal, asks, zeros, spentTick;
    private static final boolean DIAG = io.github.noncontextual.playerecho.brain.core.DebugCat.ROUTE.on;

    private NavBudget() {}

    /** 单测注入假时钟；null 恢复 System.nanoTime */
    static void clock(LongSupplier c) {
        clock = c == null ? System::nanoTime : c;
    }

    /** 清空跨 tick 的状态（上一 tick 的搜索数）：GameTest 每个测试开头调，免得上一个测试最后一 tick 的搜索数分走下一个测试第一 tick 的预算 */
    public static void reset() {
        MtGuard.check("NavBudget.reset");
        tick = draftTick = Long.MIN_VALUE;
        left = searchers = lastSearchers = 0;
        capNanos = usedNanos = openSince = 0;
        open = overTime = false;
        waiting.clear();
        held.clear();
        heldTotal = asks = zeros = spentTick = 0;
    }

    /** 每个兵寻路前调用；换 tick 时重置预算 */
    public static void begin(long now, NavParams p) {
        MtGuard.check("NavBudget.begin");
        if (now == tick) return;
        long prev = tick;
        if (DIAG && zeros > 0 && now % 20 == 0) diag(now);
        tick = now;
        lastSearchers = searchers;
        searchers = 0;
        left = p.nodesPerTick();
        capNanos = !capOn ? 0 : CAP_MS > 0 && p.tickNanos() > 0 ? CAP_MS * 1_000_000L : Math.max(0, p.tickNanos());
        usedNanos = openSince = 0;
        open = overTime = false;
        asks = zeros = spentTick = 0;
        reserve(prev, p);
    }

    /** N1：上一 tick 还在要、在等的兵按开始等的先后各留一份（与旧分配同一份额），留满本 tick 的节点数为止 */
    private static void reserve(long prev, NavParams p) {
        held.clear();
        heldTotal = 0;
        waiting.values().removeIf(w -> tick - w[1] > 20);
        if (waiting.isEmpty()) return;
        int slice = slice(p);
        var queue = new java.util.ArrayList<>(waiting.entrySet());
        queue.sort(java.util.Comparator.<java.util.Map.Entry<UUID, long[]>>comparingLong(e -> e.getValue()[0]).thenComparing(java.util.Map.Entry::getKey));
        for (var e : queue) {
            if (e.getValue()[1] != prev) continue;
            int r = Math.min(slice, left - heldTotal);
            if (r <= 0) break;
            held.put(e.getKey(), r);
            heldTotal += r;
        }
    }

    private static int slice(NavParams p) {
        return Math.max(p.minGrant(), p.nodesPerTick() / Math.max(1, lastSearchers));
    }

    private static void diag(long now) {
        long[] longest = null;
        UUID who = null;
        for (var e : waiting.entrySet()) if (longest == null || e.getValue()[0] < longest[0]) { longest = e.getValue(); who = e.getKey(); }
        io.github.noncontextual.playerecho.brain.core.ModLog.LOG.info("[nav-budget] t{} asks={} zero={} spent={} waiting={} held={} longest={}:{}t/{}z",
                tick, asks, zeros, spentTick, waiting.size(), heldTotal, who, longest == null ? 0 : tick - longest[0], longest == null ? 0 : longest[2]);
    }

    public static int prepareExpansion(long now, NavParams p) {
        MtGuard.check("NavBudget.prepareExpansion");
        if (capOn) return 0;
        if (draftTick != now) {
            draftTick = now;
            draftLeft = p.nodesPerTick() * 2;
        }
        int recent = tick == now ? lastSearchers : searchers;
        int slice = Math.max(p.minGrant(), p.nodesPerTick() / Math.max(1, recent));
        int budget = Math.min(draftLeft, slice);
        draftLeft -= budget;
        return budget;
    }

    /** 这次搜索本 tick 能展开几个节点 */
    public static int grant(UUID owner, NavParams p) {
        return grant(owner, p, false);
    }

    /**
     * 借共享路 / 共享走廊的校验额度（SharedRouting.route / inFlight）：不受 F1 墙钟上限，只按节点预算给，与上限关着时同一算法。
     * 校验比私有 A* 便宜得多；上限把它拒掉时兵会改起私有搜索、从此不再借（P3a 回归：SharedRoad partial / corridor 两项）。
     * 耗时照样记账；没用完的额度经 resume 交给私有搜索时仍受上限
     */
    public static int grantShared(UUID owner, NavParams p) {
        return grant(owner, p, true);
    }

    private static int grant(UUID owner, NavParams p, boolean uncapped) {
        MtGuard.check("NavBudget.grant");
        long time = Prof.t0();
        try {
            return allocate(owner, p, uncapped);
        } finally {
            Prof.lap("nav:budgetGrant", time);
        }
    }

    private static int allocate(UUID owner, NavParams p, boolean uncapped) {
        int g;
        searchers++;
        if (!uncapped && timeSpent()) g = 0;
        else {
            Integer mine = held.remove(owner);
            if (mine != null) heldTotal -= mine;
            int free = left - heldTotal;
            g = Math.max(0, Math.min(free, slice(p)));
            waited(owner, g, free);
        }
        if (g > 0) openClock();
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) {
            NavProf.navGrant();
            NavProf.granted(owner, g);
        }
        return g;
    }

    /** N1 记账：额度用光拿 0 的开始 / 接着等；拿到了就出队 */
    private static void waited(UUID owner, int g, int free) {
        asks++;
        long[] w = waiting.get(owner);
        if (g > 0) {
            if (w == null) return;
            waiting.remove(owner);
            if (DIAG && tick - w[0] >= 20) io.github.noncontextual.playerecho.brain.core.ModLog.LOG.info("[nav-wait] {} waited {}t ({} zero grants) t{}", owner, tick - w[0], w[2], tick);
            return;
        }
        if (free > 0) return;
        zeros++;
        if (w == null) waiting.put(owner, new long[] {tick, tick, 1});
        else if (w[1] != tick) {
            w[1] = tick;
            w[2]++;
        }
    }

    /**
     * 同一兵同一 tick 里接着用前一处（共享路 / 走廊）没花完的额度。沿用 carried，不再算一个搜索者。
     */
    public static int resume(UUID owner, NavParams p, int carried) {
        if (carried < 0) return grant(owner, p);
        MtGuard.check("NavBudget.resume");
        long time = Prof.t0();
        try {
            if (timeSpent()) return 0;
            if (carried > 0) openClock();
            return carried;
        } finally {
            Prof.lap("nav:budgetResume", time);
        }
    }

    /**
     * 本 tick 的节点预算还剩多少。不经 grant 的一次性小搜索（攀爬名额的只走路试探）
     * 开始前看它：剩的不够整次就这一 tick 不试，否则一 tick 的展开数会超出 nodesPerTick（NavigationLoad 的每 tick 上限守卫）
     */
    public static int remaining() {
        return left - heldTotal;
    }

    public static void spend(UUID owner, int n) {
        MtGuard.check("NavBudget.spend");
        long time = Prof.t0();
        try {
            left -= n;
            spentTick += n;
            expanded += n;
            if (open) {
                usedNanos += clock.getAsLong() - openSince;
                open = false;
                if (capNanos > 0 && usedNanos >= capNanos) overTime = true;
            }
        } finally {
            Prof.lap("nav:budgetSpend", time);
        }
    }

    /**
     * F1：PathSearch 每展开 16 个节点问一次。有未记账的额度、上限开着、本 tick 已记账 + 这段已用 ≥ 上限时返回 true，
     * 调用方在节点之间停下；本 tick 余下 grant 返回 0。没有在额度里（单测、手动 step）时恒为 false。
     */
    public static boolean yieldNow() {
        if (capNanos <= 0 || !open) return false;
        if (overTime || usedNanos + (clock.getAsLong() - openSince) >= capNanos) overTime = true;
        return overTime;
    }

    private static void openClock() {
        if (capNanos <= 0) return;
        openSince = clock.getAsLong();
        open = true;
    }

    private static boolean timeSpent() {
        if (capNanos > 0 && usedNanos >= capNanos) overTime = true;
        return overTime;
    }

    // Navigator and SharedRouting still call these hooks. The per-tick budget owns no long-lived requests.
    public static void finish(UUID owner) {}
    public static void cancel(UUID owner) {}
    public static boolean fairEnabled() { return false; }

    /** F1 观测：本 tick 是否已触墙钟上限 */
    public static boolean overTime() { return overTime; }

    public static void time(long ns) {
        nanos += ns;
    }

    /** 本 tick 到此刻累计的寻路耗时（ns），只读不清零（状态画像按兵前后相减） */
    public static long nanos() {
        return nanos;
    }

    /** 取走并清零本 tick 累计的寻路耗时（ns） */
    public static long takeNanos() {
        long n = nanos;
        nanos = 0;
        return n;
    }

    /** 取走并清零本 tick 累计展开的节点数 */
    public static long takeExpanded() {
        long n = expanded;
        expanded = 0;
        return n;
    }
}
