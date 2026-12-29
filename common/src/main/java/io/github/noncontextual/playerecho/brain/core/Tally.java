package io.github.noncontextual.playerecho.brain.core;

import java.util.HashMap;
import java.util.Map;

/** 一招在这一仗里实际成了几次，比推演说的多还是少：先验信推演，越用越接近真实；旧的慢慢忘掉 */
public final class Tally {
    /** 先验相当于成过几次；隔多少 tick 忘掉一半 */
    private static final double PRIOR = 2, HALF_LIFE = 400;

    private static final class Row {
        double hit, expected;
        long at;
    }

    private final Map<String, Row> rows = new HashMap<>();

    /** 推演没给概率的事：当它说一定成 */
    public void add(String key, boolean hit, long now) {
        add(key, hit, 1, now);
    }

    /** expected = 出手前推演说有多大概率成 */
    public void add(String key, boolean hit, double expected, long now) {
        Row r = rows.computeIfAbsent(key, k -> new Row());
        double keep = keep(r, now);
        r.hit = r.hit * keep + (hit ? 1 : 0);
        r.expected = r.expected * keep + expected;
        r.at = now;
    }

    /** 推演的概率要乘的倍数：1 = 说得准，小于 1 = 说高了 */
    public double rate(String key, long now) {
        Row r = rows.get(key);
        if (r == null) return 1;
        double keep = keep(r, now);
        return (PRIOR + r.hit * keep) / (PRIOR + r.expected * keep);
    }

    private static double keep(Row r, long now) {
        return Math.pow(0.5, Math.max(0, now - r.at) / HALF_LIFE);
    }
}
