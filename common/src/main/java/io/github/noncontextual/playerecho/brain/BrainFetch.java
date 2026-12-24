package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

/** 提前把要用的物品换到快捷栏 */
public final class BrainFetch {
    private final Brain brain;
    final java.util.BitSet blocked = new java.util.BitSet();
    final java.util.BitSet issued = new java.util.BitSet();
    private boolean issuedPrefetch;

    void beginFrame() {
        blocked.clear();
        issued.clear();
        issuedPrefetch = false;
    }

    // skill_handoff_1223
    void settle() {
        if (issued.isEmpty() && !issuedPrefetch) return;
        Object granted = brain.arbiter.get(io.github.noncontextual.playerecho.brain.core.Channel.HOTBAR);
        for (int i = issued.nextSetBit(0); i >= 0; i = issued.nextSetBit(i + 1)) {
            var txn = fetches.get(i).txn();
            if (txn != granted) txn.finish(io.github.noncontextual.playerecho.brain.core.AtomResult.failed("denied"));
        }
        if (issuedPrefetch && prefetch.txn() != granted) prefetch = null;
    }

    BrainFetch(Brain brain) {
        this.brain = brain;
    }

    /** 统一前奏（hotbar_v2 §1 §2）：各挂载在做的取物（下标同 runs）；失败后这一 tick 之前不再取（同一挂载） */
    final java.util.Map<Integer, io.github.noncontextual.playerecho.brain.control.Fetch> fetches = new java.util.HashMap<>();
    final java.util.Map<Integer, Long> fetchRetryAt = new java.util.HashMap<>();
    /** 同一挂载上一笔没做成的取物换到的快捷栏格：重试时先避开它（换一格放），还是只有它能放才再用它 */
    final java.util.Map<Integer, Integer> fetchAvoid = new java.util.HashMap<>();
    /** 调试：各挂载在做的取物上一次打出的仲裁状态（只在状态变了时再打 [fetch]） */
    final java.util.Map<Integer, String> fetchSeen = new java.util.HashMap<>();
    /** 调试（-Dplayerecho.debug）：统一前奏取物没做成时交出 (宿主, 「技能 选择器 来源->目标 结果」)，由宿主打 [fetch]；null = 关 */
    public static volatile java.util.function.BiConsumer<BrainHost, String> fetchLog;
    /** 同一挂载连续没做成 FETCH_FAILS 次后多久再试（tick；期间照常跑技能，技能按快捷栏没有处理）；不到这个次数下一 tick 就换格重试（hotbar_lru_1207 §2 #3） */
    static final int FETCH_RETRY = io.github.noncontextual.playerecho.brain.control.Fetch.RETRY_TICKS, FETCH_FAILS = io.github.noncontextual.playerecho.brain.control.Fetch.RETRY_FAILS;
    /** 同一挂载连续没做成的取物笔数 */
    final java.util.Map<Integer, Integer> fetchFails = new java.util.HashMap<>();
    /** 快捷栏各格最近一次使用（hotbar_lru_1207 §3 a，取物换下哪格按它排） */
    final io.github.noncontextual.playerecho.brain.control.HotbarRecency recency = new io.github.noncontextual.playerecho.brain.control.HotbarRecency();
    /** 预取（hotbar_lru_1207 §3 c）：在做的那一笔（没有为 null） */
    io.github.noncontextual.playerecho.brain.control.Fetch prefetch;
    /**
     * 调试（[fetch]）：统一前奏的取物这一 tick 仲裁有没有拿到快捷栏通道（拿不到 = 事务没交给输入层，执行器里看不到它）；没拿到时记下拿走快捷栏的那一捆。
     * 只在状态变了时打
     */
    void fetchGrants(java.util.function.BiConsumer<BrainHost, String> log) {
        for (var e : fetches.entrySet()) {
            var f = e.getValue();
            if (f.finished()) continue;
            boolean mine = false;
            String by = "none";
            for (Intent it : brain.arbiter.granted()) {
                if (!it.has(io.github.noncontextual.playerecho.brain.core.Channel.HOTBAR)) continue;
                Object v = it.get(io.github.noncontextual.playerecho.brain.core.Channel.HOTBAR);
                if (v == f.txn()) {
                    mine = true;
                    break;
                }
                by = (it.owner() instanceof SkillRun o ? o.skill.id() : String.valueOf(it.owner())) + "=" + v;
            }
            String state = mine ? "granted" : "notGranted hotbar=" + by;
            if (!state.equals(fetchSeen.put(e.getKey(), state)))
                log.accept(brain.host, brain.runs.get(e.getKey()).skill.id() + " " + f.why() + " " + f.from() + "->" + f.to() + " " + state);
        }
        fetchSeen.keySet().retainAll(fetches.keySet());
    }

    /**
     * 预取（hotbar_lru_1207 §3 c）：快捷栏有空格、手空着、本 tick 没有别的背包事务时，从已挂载技能报的招式物品（Skill.moveItem，只在背包主区的，值 = 权重）
     * 与排法计划要填空格的那一格（Skill.prefetchSlot，值 = Fetch.PLAN_FILL）里取值最大的一件进空格，
     * 只填空格、不换下任何东西，每 tick 至多一笔。值 = 技能权重（偏好 × 档，同 CandidateSets），代价 = 站住 1 tick × 威胁（Fetch.standCost）；值 &gt; 代价才取。
     * 申请方是最低 band 的 prefetchOwner：同一 tick 有别的捆要快捷栏或按键就整捆被拒
     */
    void prefetch(HabitView h) {
        if (prefetch != null) {
            if (!prefetch.finished()) {
                brain.submit(prefetch.intent(brain.prefetchOwner));
                return;
            }
            prefetch = null;
        }
        for (var f : fetches.values()) if (!f.finished()) return;
        if (brain.snap.mace.inventoryBusy || !brain.snap.inv.cursorEmpty || brain.snap.descend.screenOpen || brain.snap.self.usingItem) return;
        int empty = -1, held = brain.snap.heldSlot();
        for (int k = 0; k < 9 && empty < 0; k++) if (k != held && brain.snap.inv.mainKinds[k] == null && k != brain.snap.inv.returnTo && k != brain.snap.mace.backpackFlex) empty = k;
        if (empty < 0) return;
        double cost = io.github.noncontextual.playerecho.brain.control.Fetch.standCost(brain.snap), best = cost;
        String sel = null;
        HabitView habit = null;
        int planFrom = -1, planTo = -1;
        for (int i = 0; i < brain.runs.size(); i++) {
            if (blocked.get(i) || brain.snap.tick < fetchRetryAt.getOrDefault(i, Long.MIN_VALUE)) continue;
            SkillContext c = brain.contexts.get(i);
            int[] fill = brain.runs.get(i).skill.underlying().prefetchSlot(c);
            if (fill != null && io.github.noncontextual.playerecho.brain.control.Fetch.PLAN_FILL > best) {
                best = io.github.noncontextual.playerecho.brain.control.Fetch.PLAN_FILL;
                sel = null;
                planFrom = fill[0];
                planTo = fill[1];
                habit = c.habit;
            }
            String want = brain.runs.get(i).skill.underlying().moveItem(c);
            if (want == null || !brain.snap.inv.where(want).pack()) continue;
            double w = Skill.weight(brain.runs.get(i).skill, c.habit, brain.snap.needTags);
            if (w > best) {
                best = w;
                sel = want;
                planFrom = -1;
                habit = c.habit;
            }
        }
        if (sel == null && planFrom < 0) return;
        // SUITE1207 回归修复 L1
        int from = sel != null ? brain.snap.inv.where(sel).slot() : planFrom, to = sel != null ? empty : planTo;
        if (from < 9 || from > 35 || to < 0 || to >= 9 || brain.snap.inv.mainKinds[to] != null || to == brain.snap.mace.backpackFlex) return;
        var f = io.github.noncontextual.playerecho.brain.control.Fetch.of(from, to, io.github.noncontextual.playerecho.brain.control.Fetch.ticks(habit), sel != null ? sel : "plan", null);
        if (sel != null) f.txn().work(io.github.noncontextual.playerecho.brain.core.InvTxn.Work.PREFETCH);
        f.txn().expect(from, brain.snap.inv.mainKinds[from]);
        prefetch = f;
        issuedPrefetch = true;
        var log = fetchLog;
        if (io.github.noncontextual.playerecho.brain.core.DebugCat.HOTBAR.on) io.github.noncontextual.playerecho.brain.core.HotbarCensus.prefetched(brain.host.name());
        if (log != null) log.accept(brain.host, "prefetch " + (sel != null ? sel : "plan:" + brain.snap.inv.mainKinds[planFrom]) + " " + f.from() + "->" + f.to() + " w=" + best);
        brain.submit(f.intent(brain.prefetchOwner));
    }
}
