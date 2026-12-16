package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.BrainSystem;

import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.core.Prof;

/**
 * P4-0b 寻路计数（perf_p4.md §6「P4-0b 计数」）：主搜索为什么起、为什么在跑完前被丢、排队拿 0 节点连了几 tick、发额度的先后稳不稳。
 * 只在剖析开着（{@link Prof#profile}）时记；每个入口先判 profile，关着时不读不写任何状态。只读搜索的已有值，不改搜索与规划。
 * 账只记剖析开着时起的搜索（登记表 LIVE）：起 = 结束 + 丢弃 + 仍在跑，关着时起的搜索结束 / 被丢都不记。只在服务端主线程用
 */
public final class NavProf {
    /** 登记后这么多 tick 没被它的兵碰过（没再调 moveTo：换了技能 / 被 HOLD / 死了 / 移出），记一次 nav:drop:abandoned 并注销 */
    public static final int ABANDON_TICKS = 100;
    private static final int ORDER_N = 10;

    private static final class Rec {
        int start, touched, zeroRun, zeroMax, zeroTicks;
        /** navfix：Retarget 留下过它（KEEP） */
        boolean kept;
    }

    private static final Map<PathSearch, Rec> LIVE = new IdentityHashMap<>();
    private static int now;
    private static final UUID[] order = new UUID[ORDER_N], lastOrder = new UUID[ORDER_N];
    private static int orderN, lastOrderN;

    private NavProf() {}

    /** 一次新的 A* 搜索开始（why = 起的原因，键 nav:start:&lt;why&gt;） */
    public static void start(PathSearch s, String why, int tick) {
        if (!Prof.profile || s == null) return;
        now = tick;
        Prof.count("nav:start:" + why, 1);
        Rec r = new Rec();
        r.start = r.touched = tick;
        LIVE.put(s, r);
    }

    /** 没起搜索的计数点（如共享路借到了、起搜索的条件成立但没起）：只记一次键 */
    public static void note(String key) {
        if (Prof.profile) Prof.count(key, 1);
    }

    /** 主搜索本 tick 步进一次，grant = 拿到的节点额度 */
    public static void step(PathSearch s, int grant, int tick) {
        if (!Prof.profile) return;
        now = tick;
        Rec r = LIVE.get(s);
        if (r == null) return;
        r.touched = tick;
        if (grant > 0) r.zeroRun = 0;
        else {
            r.zeroTicks++;
            r.zeroMax = Math.max(r.zeroMax, ++r.zeroRun);
        }
    }

    /** 兵这一 tick 调了寻路、搜索还挂在它身上（不论有没有步进） */
    public static void touch(PathSearch s, int tick) {
        if (!Prof.profile) return;
        now = tick;
        Rec r = LIVE.get(s);
        if (r != null) r.touched = tick;
    }

    /** 搜索跑完（FOUND / PARTIAL / EXHAUSTED，resolve 接手） */
    public static void end(PathSearch s) {
        if (!Prof.profile || s == null) return;
        Rec r = LIVE.remove(s);
        if (r == null) return;
        Prof.count("nav:life:ended", now - r.start);
        if (r.kept) Prof.count("nav:keep:ended", 1);
        streak(r);
    }

    /** 在跑的搜索（RUNNING）跑完前被丢掉 / 换掉：键 nav:drop:&lt;reason&gt;，另记它已展开的节点数 */
    public static void drop(PathSearch s, String reason) {
        if (!Prof.profile || s == null || s.status() != PathSearch.Status.RUNNING) return;
        Rec r = LIVE.remove(s);
        if (r == null) return;
        dropped(s, r, reason);
    }

    private static void dropped(PathSearch s, Rec r, String reason) {
        Prof.count("nav:drop:" + reason, 1);
        Prof.count("nav:drop:grantedNodesBeforeDrop", s.expanded());
        Prof.count("nav:life:dropped", now - r.start);
        if (s.expanded() == 0) Prof.count("nav:drop:zeroNodes", 1);
        if (r.kept) Prof.count("nav:keep:dropped", 1);
        streak(r);
    }

    /**
     * navfix RETARGET：还没展开过节点的搜索按新目标重起（Navigator 起搜索那一处）。记 nav:retarget:unstarted，账从旧对象转到新对象
     * （同一次逻辑搜索：起点 tick、0 节点连段接着算，不记丢弃、不记新起）
     */
    public static void retarget(PathSearch old, PathSearch fresh) {
        if (!Prof.profile || fresh == null) return;
        Prof.count("nav:retarget:unstarted", 1);
        Rec r = old == null ? null : LIVE.remove(old);
        if (r != null) LIVE.put(fresh, r);
    }

    /** navfix KEEP：旧规则会换、新规则留下了这次搜索；每次搜索只记一次 nav:keep:near（结局记在 nav:keep:ended / nav:keep:dropped） */
    public static void kept(PathSearch s) {
        if (!Prof.profile || s == null) return;
        Rec r = LIVE.get(s);
        if (r == null || r.kept) return;
        r.kept = true;
        Prof.count("nav:keep:near", 1);
    }

    /**
     * navfix：追敌时 resolve 采用一条路（开关开 / 关都记，供 A/B）：nav:adopt:chase 次数；stale = 兵已不在路头（照原样采用下一 tick 判偏离），
     * joined = 从兵脚下那一格接上了（只对 Retarget 改过生命周期的搜索做）
     */
    public static void adopt(boolean stale, boolean joined) {
        if (!Prof.profile) return;
        Prof.count("nav:adopt:chase", 1);
        if (stale) Prof.count("nav:adopt:staleHead", 1);
        if (joined) Prof.count("nav:adopt:joinHead", 1);
    }

    /** 搜索结束（任何方式）时：最长连续拿 0 节点的 tick 数分桶，另记总共拿 0 的 tick 数 */
    private static void streak(Rec r) {
        int z = r.zeroMax;
        Prof.count(z == 0 ? "nav:grant0streak:0" : z <= 2 ? "nav:grant0streak:1-2" : z <= 5 ? "nav:grant0streak:3-5"
                : z <= 10 ? "nav:grant0streak:6-10" : z <= 20 ? "nav:grant0streak:11-20" : "nav:grant0streak:>20", 1);
        Prof.count("nav:grant0ticks/search", r.zeroTicks);
    }

    /** NavBudget 每发一次额度调一次：记本 tick 前 ORDER_N 个拿到 &gt; 0 节点的 owner（去重，按先后） */
    public static void granted(UUID owner, int g) {
        if (!Prof.profile || g <= 0 || orderN >= ORDER_N) return;
        for (int i = 0; i < orderN; i++) if (order[i].equals(owner)) return;
        order[orderN++] = owner;
    }

    /** DirectStuck 触发（直线走不动）：有没有战斗目标，有目标时目标已知位置在不在水平 3 格内 */
    public static void contactBlocked(boolean target, boolean within3) {
        if (!Prof.profile) return;
        Prof.count(target ? "nav:contactBlocked:target" : "nav:contactBlocked:noTarget", 1);
        if (target && within3) Prof.count("nav:contactBlocked:targetWithin3", 1);
    }

    /** 每服务端 tick 末调一次：前 10 个拿到额度的 owner 跟上一 tick 比；登记表里久没被碰的搜索记 abandoned */
    public static void endTick(long tick) {
        if (!Prof.profile) return;
        now = (int) tick;
        if (orderN > 0 && lastOrderN > 0) {
            int overlap = 0;
            boolean same = orderN == lastOrderN;
            for (int i = 0; i < orderN; i++) {
                if (same && !order[i].equals(lastOrder[i])) same = false;
                for (int j = 0; j < lastOrderN; j++) if (order[i].equals(lastOrder[j])) { overlap++; break; }
            }
            Prof.count("nav:grantOrder:same10/tick", same ? 1 : 0);
            Prof.count("nav:grantOrder:sameSet10/tick", overlap == orderN && orderN == lastOrderN ? 1 : 0);
            Prof.count("nav:grantOrder:overlap10/tick", overlap);
        }
        System.arraycopy(order, 0, lastOrder, 0, orderN);
        lastOrderN = orderN;
        orderN = 0;
        for (Iterator<Map.Entry<PathSearch, Rec>> it = LIVE.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<PathSearch, Rec> e = it.next();
            PathSearch s = e.getKey();
            Rec r = e.getValue();
            if (now - r.touched < ABANDON_TICKS) continue;
            it.remove();
            dropped(s, r, "abandoned");
        }
    }

    /** 剖析开 / 服务器停：清登记表与额度顺序（与 COUNTS 同清） */
    /** P4-0 本 tick 的寻路计数：主搜索步进次数、额度为 0 的步进、步进后仍在跑（排队到下一 tick）的搜索、NavBudget 发额度次数 */
    private static long navSteps, navGrant0, navQueued, navGrants;
    private static final Map<Object, String> NAV_RESULT_KEYS = new java.util.HashMap<>();

    /** P4-0：NavBudget 每发一次额度（含 0）调一次（剖析开着才调） */
    public static void navGrant() {
        navGrants++;
    }

    /** P4-0：Navigator 主搜索每步进一次调一次（剖析开着才调）；status = 步进后的状态 */
    public static void navStep(int grant, Enum<?> status, boolean running) {
        navSteps++;
        if (grant == 0) navGrant0++;
        if (running) navQueued++;
        else Prof.count(NAV_RESULT_KEYS.computeIfAbsent(status, k -> "nav:result:" + k), 1);
    }

    /** BrainSystem 每 tick 末：record 时把本 tick 的四个寻路计数记成每 tick 的量（nav:*&#47;tick），然后清零 */
    public static void flushTickCounts(boolean record) {
        if (record) {
            Prof.count("nav:grants/tick", navGrants);
            Prof.count("nav:searchSteps/tick", navSteps);
            Prof.count("nav:searchGrant0/tick", navGrant0);
            Prof.count("nav:searchQueued/tick", navQueued);
        }
        navSteps = navGrant0 = navQueued = navGrants = 0;
    }

    public static void clear() {
        LIVE.clear();
        orderN = lastOrderN = 0;
        now = 0;
    }

    /** 单测：登记表里还在跑的搜索数 */
    static int live() {
        return LIVE.size();
    }
}
