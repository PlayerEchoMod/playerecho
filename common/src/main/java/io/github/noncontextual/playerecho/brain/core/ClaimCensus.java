package io.github.noncontextual.playerecho.brain.core;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 槽位争抢计数（BM1207 混战普查，DebugCat.CLAIM）：仲裁被拒的捆按「败方&gt;胜方」（胜方 = 授予里与它共用通道的第一捆，没有 = rule：举盾 / 快捷栏保持等规则挡的），
 * 打断表抢占按「被抢方&lt;抢占方:结局」，每名兵在内存里累计，约每 200 tick 打一行 [claim] 后清零。只在服务端线程用；类别关时调用方不进来。
 */
public final class ClaimCensus {
    public static final int EVERY = 200;
    private static final Map<String, Bot> BOTS = new HashMap<>();

    private ClaimCensus() {}

    private static final class Bot {
        final Map<String, Integer> deny = new TreeMap<>(), pre = new TreeMap<>();
        long since = Long.MIN_VALUE;
    }

    /** 每个决策 tick 仲裁之后 */
    public static void arb(String bot, long tick, List<Intent> intents, List<Intent> granted, java.util.function.Function<Intent, String> id) {
        Bot b = null;
        for (Intent it : intents) {
            if (it.synthetic || it.channels().isEmpty() || granted.contains(it)) continue;
            String win = "rule:" + it.denyReason;
            if ("busy".equals(it.denyReason)) for (Intent g : granted)
                if (!java.util.Collections.disjoint(g.channels(), it.channels())) {
                    win = id.apply(g);
                    break;
                }
            if (b == null) b = BOTS.computeIfAbsent(bot, k -> new Bot());
            b.deny.merge(id.apply(it) + ">" + win, 1, Integer::sum);
        }
        flush(bot, tick, b);
    }

    /** 打断表一行生效（SkillGates：被抢方正在跑、抢占方开始做） */
    public static void preempt(String bot, long tick, String holder, String preempting, String fate) {
        Bot b = BOTS.computeIfAbsent(bot, k -> new Bot());
        b.pre.merge(holder + "<" + preempting + ":" + fate, 1, Integer::sum);
    }

    private static void flush(String bot, long tick, Bot b) {
        if (b == null) b = BOTS.get(bot);
        if (b == null) return;
        if (b.since == Long.MIN_VALUE || tick < b.since) b.since = tick;
        if (tick - b.since < EVERY) return;
        if (!b.deny.isEmpty() || !b.pre.isEmpty())
            ModLog.LOG.info("[claim] {} t={} span={} deny {} | pre {}", bot, tick, tick - b.since, b.deny, b.pre);
        b.deny.clear();
        b.pre.clear();
        b.since = tick;
    }
}
