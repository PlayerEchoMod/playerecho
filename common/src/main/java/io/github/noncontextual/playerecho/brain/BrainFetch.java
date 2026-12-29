package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.control.LoadoutPlan;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.ItemCategories;
import io.github.noncontextual.playerecho.brain.core.ItemDemand;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

/** 提前把要用的物品换到快捷栏 */
public final class BrainFetch {
    private final Brain brain;
    final java.util.BitSet blocked = new java.util.BitSet();
    final java.util.BitSet issued = new java.util.BitSet();
    private boolean issuedPrefetch;

    void collect() {
        if (fetches.isEmpty()) return;
        var iterator = fetches.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var f = entry.getValue();
            if (!f.finished()) continue;
            int i = entry.getKey();
            if (f.done()) {
                fetchAvoid.remove(i);
                fetchFails.remove(i);
            } else {
                if (fetchFails.merge(i, 1, Integer::sum) >= FETCH_FAILS) {
                    fetchRetryAt.put(i, retryAt = brain.snap.tick + FETCH_RETRY);
                    fetchFails.remove(i);
                }
                fetchAvoid.put(i, f.to());
            }
            var log = fetchLog;
            if (log != null) log.accept(brain.host, brain.runs.get(i).skill.id() + " " + f.why()
                    + " " + f.from() + "->" + f.to() + " " + (f.done() ? "DONE" : f.result()));
            iterator.remove();
        }
    }

    void beginFrame() {
        blocked.clear();
        issued.clear();
        issuedPrefetch = false;
        bag = null;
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
    final java.util.Map<Integer, Fetch> fetches = new java.util.HashMap<>();
    final java.util.Map<Integer, Long> fetchRetryAt = new java.util.HashMap<>();
    /** 同一挂载上一笔没做成的取物换到的快捷栏格：重试时先避开它（换一格放），还是只有它能放才再用它 */
    final java.util.Map<Integer, Integer> fetchAvoid = new java.util.HashMap<>();
    /** 调试：各挂载在做的取物上一次打出的仲裁状态（只在状态变了时再打 [fetch]） */
    final java.util.Map<Integer, String> fetchSeen = new java.util.HashMap<>();
    /** 调试（-Dplayerecho.debug）：统一前奏取物没做成时交出 (宿主, 「技能 选择器 来源->目标 结果」)，由宿主打 [fetch]；null = 关 */
    public static volatile java.util.function.BiConsumer<BrainHost, String> fetchLog;
    /** 同一挂载连续没做成 FETCH_FAILS 次后多久再试（tick；期间照常跑技能，技能按快捷栏没有处理）；不到这个次数下一 tick 就换格重试（hotbar_lru_1207 §2 #3） */
    static final int FETCH_RETRY = Fetch.RETRY_TICKS, FETCH_FAILS = Fetch.RETRY_FAILS;
    /** 同一挂载连续没做成的取物笔数 */
    final java.util.Map<Integer, Integer> fetchFails = new java.util.HashMap<>();
    /** 每样东西最近值多少血，快捷栏按它排 */
    final ItemDemand demand = new ItemDemand();
    /** 没东西好换时隔多久再看一次 */
    private static final int TIDY = 10;
    /** 限时机会可以提前整理，失败退避不能提前结束。 */
    private long tidyAt = Long.MIN_VALUE, retryAt = Long.MIN_VALUE;
    /** 本 tick 的背包，用到才建 */
    private LoadoutPlan.Inv bag;
    /** 整理快捷栏在做的那一笔（没有为 null） */
    Fetch prefetch;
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

    /** 第 i 个挂载要用、正在用第 slot 格那件：记下这一招值多少血 */
    void note(int i, int slot) {
        if (slot < 0 || slot > 35) return;
        if (bag == null) bag = LoadoutPlan.Inv.of(brain.snap);
        String id = bag.id(slot);
        if (id == null || demand.fresh(id, brain.snap.tick)) return;
        demand.want(id, brain.runs.get(i).skill.underlying().itemWorth(brain.contexts.get(i), brain.allowed(i) ? NeedValue.dealt(brain.snap) : 0), brain.snap.tick);
    }

    /** 背包里分高的换下快捷栏里分低的，空格是 0 分；早拿到手省的血要比现在站住亏的多（design/item_categories.md §10） */
    void prefetch(HabitView h) {
        Snapshot s = brain.snap;
        if (prefetch != null) {
            if (!prefetch.finished()) {
                brain.submit(prefetch.intent(brain.prefetchOwner));
                return;
            }
            if (prefetch.done()) tidyAt = s.tick;
            else retryAt = s.tick + FETCH_RETRY;
            prefetch = null;
        }
        for (var f : fetches.values()) if (!f.finished()) return;
        boolean ahead = s.tick < tidyAt;
        double early = ahead ? demand.early(s.tick) : 0;
        if (s.tick < retryAt || ahead && early <= 0) return;
        long due = s.compose.plannedAttack - s.tick;
        if (due >= 0 && due <= 2 || s.mace.inventoryBusy || !s.inv.cursorEmpty || s.inv.slotLock != 0 || s.descend.screenOpen
                || s.self.usingItem || s.compose.escape || s.handsSettling() || s.restock.working || s.host.opening) return;
        demand.checked(s.tick);
        int ticks = Fetch.ticks(h);
        double price = ahead ? NeedValue.price(s, ticks) : 0;
        if (ahead && early * ticks / NeedValue.H <= price) return;
        tidyAt = s.tick + TIDY;
        var inv = LoadoutPlan.Inv.of(s).hold(s.inv.mainKinds[s.inv.selected] == null ? s.heldSlot() : s.inv.selected);
        for (int i = 0; i < brain.runs.size(); i++) {
            if (blocked.get(i)) continue;
            String want = brain.runs.get(i).skill.underlying().moveItem(brain.contexts.get(i));
            if (want == null) continue;
            int slot = s.inv.where(want).slot();
            note(i, slot);
            inv.hold(slot);
        }
        var move = LoadoutPlan.next(inv, ItemCategories.Ctx.of(s, h, inv.kinds));
        if (move == null || move.gain() * ticks / NeedValue.H <= (ahead ? price : NeedValue.price(s, ticks))) return;
        prefetch = Fetch.of(move.from(), move.to(), ticks, "tidy", null);
        prefetch.txn().expect(move.from(), s.inv.mainKinds[move.from()]);
        issuedPrefetch = true;
        var log = fetchLog;
        if (io.github.noncontextual.playerecho.brain.core.DebugCat.HOTBAR.on) io.github.noncontextual.playerecho.brain.core.HotbarCensus.prefetched(brain.host.name());
        if (log != null) log.accept(brain.host, String.format(java.util.Locale.ROOT, "tidy %s %d->%d over %s gain=%.1f", s.inv.mainKinds[move.from()], move.from(), move.to(), s.inv.mainKinds[move.to()], move.gain()));
        brain.submit(prefetch.intent(brain.prefetchOwner));
    }
}
