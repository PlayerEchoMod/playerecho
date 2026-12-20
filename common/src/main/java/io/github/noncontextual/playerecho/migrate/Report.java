package io.github.noncontextual.playerecho.migrate;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 一次迁移的日志（ontology §7）：按类写迁移条数，查不到对应项的逐条写出 */
public final class Report {
    private final String record;
    private final Map<String, Integer> counts = new TreeMap<>();
    private final List<String> unresolved = new ArrayList<>();

    public Report(String record) {
        this.record = record;
    }

    void count(String kind) {
        counts.merge(kind, 1, Integer::sum);
    }

    void unresolved(String where, String what) {
        unresolved.add(where + "：" + what);
    }

    public Map<String, Integer> counts() {
        return Map.copyOf(counts);
    }

    public List<String> unresolved() {
        return List.copyOf(unresolved);
    }

    void log(int from, int to) {
        ModLog.LOG.info("[migrate] {} v{} -> v{}：{}", record, from, to, counts.isEmpty() ? "无改动" : counts);
        for (String line : unresolved) ModLog.LOG.warn("[migrate] {} 查不到对应项，原样留下：{}", record, line);
    }
}
