package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.server.level.ServerPlayer;

/**
 * 快捷栏频闪审计（design/hotbar_flicker.md §3.1，AC-HOTBAR-1）：每兵一份，输入层每 tick 报一次主手物品在选格 / F 前后的变化。
 * 主手 A → B → A 且两次变化相隔 ≤ WINDOW tick 记一次频闪，按（物品对，两次的申请方）分别计数。
 */
public final class HotbarAudit {
    public static final int WINDOW = 4;
    /** 每次频闪写一行日志（GameTest / 审计跑用；debug 类别 input） */
    public static boolean log = io.github.noncontextual.playerecho.brain.core.DebugCat.INPUT.on;

    /** fights = 两次申请方不同的频闪（两个技能互抢）；其余是同一技能自己的时间线（如鞘翅两段式 烟花 → 胸甲） */
    public int changes, flickers, fights;
    private long first = -1, last, lastFlicker = -1;
    private long at = Long.MIN_VALUE / 2;
    private String from, to, by;
    public final Map<String, Integer> pairs = new TreeMap<>();

    void observe(long tick, String a, String b, String who, ServerPlayer p) {
        if (first < 0) first = tick;
        last = tick;
        if (a.equals(b)) return;
        changes++;
        if (tick - at <= WINDOW && a.equals(to) && b.equals(from)) {
            flickers++;
            if (!who.equals(by)) fights++;
            String key = (a.compareTo(b) < 0 ? a + "<->" + b : b + "<->" + a) + " " + by + " -> " + who;
            lastFlicker = tick;
            pairs.merge(key, 1, Integer::sum);
            if (log) ModLog.LOG.info("[hotbar] flicker {} t={} {}", p.getName().getString(), tick, key);
        }
        at = tick;
        from = a;
        to = b;
        by = who;
    }

    /** 最近一次主手变化的申请方 */
    public String lastBy() {
        return by;
    }

    public long ticks() {
        return first < 0 ? 0 : last - first + 1;
    }

    /** 每 1,000 tick 的频闪次数 */
    public double per1k() {
        long t = ticks();
        return t == 0 ? 0 : flickers * 1000.0 / t;
    }

    public String summary() {
        List<Map.Entry<String, Integer>> top = new ArrayList<>(pairs.entrySet());
        top.sort((x, y) -> y.getValue() - x.getValue());
        StringBuilder b = new StringBuilder(String.format(Locale.ROOT, "changes=%d flickers=%d (two skills %d) per1k=%.2f ticks=%d", changes, flickers, fights, per1k(), ticks()));
        if (lastFlicker >= 0) b.append(" last flicker t=").append(lastFlicker);
        for (int i = 0; i < Math.min(4, top.size()); i++) b.append(i == 0 ? " | " : "; ").append(top.get(i).getKey()).append(" x").append(top.get(i).getValue());
        return b.toString();
    }

    static String item(String id) {
        return id == null ? "air" : id.startsWith("minecraft:") ? id.substring(10) : id;
    }
}
