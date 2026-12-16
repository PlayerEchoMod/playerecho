package io.github.noncontextual.playerecho.brain.core;

/** 有效距离区间（格） */
public record Range(double lo, double hi) {
    public static final double MELEE_REACH = 3.0;

    public boolean contains(double d) {
        return d >= lo && d <= hi;
    }
}
