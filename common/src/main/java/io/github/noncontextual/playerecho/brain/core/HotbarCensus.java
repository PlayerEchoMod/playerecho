package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 快捷栏普查（hotbar_lru_1207 §5，DebugCat.HOTBAR，只读）：每名兵第一次进 FIGHT 那一 tick 打一行 [hotbar]，之后每 {@link #EVERY} tick 一行：
 * 快捷栏空格数、9 格种类、背包有而快捷栏没有的种类、累计取物（定长事务 = Fetch：授予 / 做成 / 没做成）、累计「因不在快捷栏没开」的 tick 数（按原因）、累计预取笔数。
 * 只在服务端线程用；类别关时调用方不进来。
 */
public final class HotbarCensus {
    public static final int EVERY = 100;
    private static final Map<String, Bot> BOTS = new HashMap<>();
    /** 正在跑技能的那名兵（Brain 在跑技能前设）：技能里的 {@link #block} 记到它名下 */
    private static String current;

    private HotbarCensus() {}

    private static final class Bot {
        long next = Long.MIN_VALUE;
        int issued, done, failed, prefetched;
        final Map<String, Integer> blocked = new TreeMap<>();
        final Set<InvTxn> open = Collections.newSetFromMap(new IdentityHashMap<>());
    }

    private static Bot bot(String name) {
        return BOTS.computeIfAbsent(name, k -> new Bot());
    }

    public static void current(String bot) {
        current = bot;
    }

    /** 这一 tick 某个技能因为东西不在快捷栏（或取物被挡）没开 / 没取 */
    public static void block(String why) {
        String b = current;
        if (b != null) bot(b).blocked.merge(why, 1, Integer::sum);
    }

    /** 预取交了一笔（Brain.prefetch；授予与否另由 {@link #granted} 计） */
    public static void prefetched(String name) {
        bot(name).prefetched++;
    }

    /** 每个决策 tick 仲裁之后：授予的快捷栏通道里新出现的定长事务记一次取物，已结束的记做成 / 没做成 */
    public static void granted(String name, List<Intent> granted) {
        Bot b = null;
        for (Intent it : granted) {
            if (!it.has(Channel.HOTBAR) || !(it.get(Channel.HOTBAR) instanceof InvTxn t) || t.ticks() <= 0) continue;
            if (b == null) b = bot(name);
            if (b.open.add(t)) b.issued++;
        }
        if (b == null) b = BOTS.get(name);
        if (b == null || b.open.isEmpty()) return;
        for (var i = b.open.iterator(); i.hasNext(); ) {
            InvTxn t = i.next();
            if (!t.finished()) continue;
            if (t.result().done()) b.done++;
            else b.failed++;
            i.remove();
        }
    }

    /** 每个决策 tick：fight = 本 tick 需要是 FIGHT；kinds = 快照 mainKinds（0–8 快捷栏，9–35 背包主区，空 = null） */
    public static void sample(String name, long tick, boolean fight, String need, String[] kinds) {
        Bot b = BOTS.get(name);
        if (b == null || b.next == Long.MIN_VALUE) {
            if (!fight) return;
            b = bot(name);
        } else if (tick < b.next) return;
        b.next = tick + EVERY;
        int empty = 0;
        List<String> bar = new ArrayList<>(9);
        Set<String> on = new TreeSet<>(), pack = new TreeSet<>();
        for (int h = 0; h < 9; h++) {
            if (kinds[h] == null) empty++;
            else on.add(kinds[h]);
            bar.add(kinds[h] == null ? "-" : kinds[h]);
        }
        for (int i = 9; i < kinds.length; i++) if (kinds[i] != null && !on.contains(kinds[i])) pack.add(kinds[i]);
        ModLog.LOG.info("[hotbar] {} t={} need={} empty={} bar={} packOnly={} fetch={}/{}/{} blocked={} pre={}", name, tick, need, empty, bar, pack,
                b.issued, b.done, b.failed, b.blocked, b.prefetched);
    }
}
