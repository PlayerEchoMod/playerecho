package io.github.noncontextual.playerecho.brain.core;

import java.util.List;

/** COMPOSE1227 */
public final class ActionGraph<A> {
    public record Edge<A>(A action, long requires, long provides, int ticks) {
        public Edge {
            if (provides == 0 || ticks <= 0 || action == null) throw new IllegalArgumentException();
        }
    }

    private final long goal, mask;
    private final Object[] first;
    private final int[] time;

    public ActionGraph(long goal, List<Edge<A>> edges) {
        this.goal = goal;
        long useful = goal, previous;
        do {
            previous = useful;
            for (var edge : edges) if ((edge.provides & useful) != 0) useful |= edge.requires;
        } while (previous != useful);
        mask = useful;
        int bits = Long.bitCount(mask);
        if (bits > 12) throw new IllegalArgumentException("split independent action goals");
        first = new Object[1 << bits];
        time = new int[first.length];
        // Each step must add a missing fact. Supersets have already been evaluated.
        for (int i = first.length - 1; i >= 0; i--) {
            long now = Long.expand(i, mask);
            if (met(now)) continue;
            int best = Integer.MAX_VALUE;
            for (var edge : edges) {
                if ((now & edge.requires) != edge.requires || (edge.provides & mask & ~now) == 0) continue;
                int tail = ticks(now | edge.provides);
                if (tail < best - edge.ticks) {
                    best = tail + edge.ticks;
                    first[i] = edge.action;
                }
            }
            time[i] = best;
        }
    }

    public boolean met(long now) { return (now & goal) == goal; }
    public int ticks(long now) { return time[(int) Long.compress(now, mask)]; }
    @SuppressWarnings("unchecked")
    public A next(long now) { return (A) first[(int) Long.compress(now, mask)]; }
}
