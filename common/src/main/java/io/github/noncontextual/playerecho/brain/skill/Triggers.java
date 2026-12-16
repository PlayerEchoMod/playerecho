package io.github.noncontextual.playerecho.brain.skill;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 每兵一份的技能触发记录（docs/ENGINEERING.md §6 1b：触发数按技能自己的记录计）：计数、样本、标志。
 * 技能和 MainSlot 写，拟人统计（HumanStats）读；只在服务端线程用。
 */
public final class Triggers {
    private final Map<String, Integer> counts = new TreeMap<>();
    private final Map<String, List<Double>> samples = new TreeMap<>();
    private final Map<String, Boolean> flags = new TreeMap<>();
    /** 出手捆交出时记下的标签：MainSlot 确认执行后才计数（被拒 / 丢弃不算） */
    private String pending;

    public void count(String key) {
        counts.merge(key, 1, Integer::sum);
    }

    /** 本次出手的标签，等 MainSlot 确认 EXECUTED 时计数 */
    public void pending(String key) {
        pending = key;
    }

    /** 出手确认执行：计入待定标签 */
    public void commit() {
        if (pending != null) count(pending);
        pending = null;
    }

    /** 出手作废：丢掉待定标签 */
    public void discard() {
        pending = null;
    }

    public void sample(String key, double v) {
        samples.computeIfAbsent(key, k -> new ArrayList<>()).add(v);
    }

    public void flag(String key, boolean on) {
        flags.put(key, on);
    }

    public boolean flag(String key) {
        return flags.getOrDefault(key, false);
    }

    public int get(String key) {
        return counts.getOrDefault(key, 0);
    }

    public Map<String, Integer> counts() {
        return counts;
    }

    public Map<String, List<Double>> samples() {
        return samples;
    }

    public void clear() {
        counts.clear();
        samples.clear();
    }
}
