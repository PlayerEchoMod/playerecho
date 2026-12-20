package io.github.noncontextual.playerecho.brain.core;

import java.util.HashMap;
import java.util.Map;

/** 一招在这一仗里实际成了几次、没成几次：先验算它全成，越用越接近真实比例；旧的慢慢忘掉 */
public final class Tally {
    /** 先验相当于成过几次；隔多少 tick 忘掉一半 */
    private static final double PRIOR = 2, HALF_LIFE = 400;

    private static final class Row {
        double hit, miss;
        long at;
    }

    private final Map<String, Row> rows = new HashMap<>();

    public void add(String key, boolean hit, long now) {
        Row r = rows.computeIfAbsent(key, k -> new Row());
        double keep = keep(r, now);
        r.hit = r.hit * keep + (hit ? 1 : 0);
        r.miss = r.miss * keep + (hit ? 0 : 1);
        r.at = now;
    }

    public double rate(String key, long now) {
        Row r = rows.get(key);
        if (r == null) return 1;
        double keep = keep(r, now);
        return (PRIOR + r.hit * keep) / (PRIOR + (r.hit + r.miss) * keep);
    }

    private static double keep(Row r, long now) {
        return Math.pow(0.5, Math.max(0, now - r.at) / HALF_LIFE);
    }
}
