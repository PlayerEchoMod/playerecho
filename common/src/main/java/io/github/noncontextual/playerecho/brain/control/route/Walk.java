package io.github.noncontextual.playerecho.brain.control.route;


import java.util.List;

/** 只走路（现行 A* 走路搜索的结果）。T = 已有路线的纯 tick（调用方按 Navigator.remainingWalk 口径给）；没有路线时直线 × walkDetour */
public final class Walk implements Means {
    public MeansKind kind() { return MeansKind.WALK; }

    public boolean available(RouteContext c) {
        return !c.noRoad;
    }

    public List<Candidate> propose(Affordances a, RouteContext c) {
        return available(c) ? List.of(Candidate.of(MeansKind.WALK, c.goal, Double.isNaN(c.walkTicks) ? "line" : "path", 0)) : List.of();
    }

    public Features estimate(Candidate cand, RouteContext c) {
        if (!available(c)) return Features.NONE;
        return new Features(ticks(c), 0, 0, 0);
    }

    static double ticks(RouteContext c) {
        if (c.noRoad) return Double.POSITIVE_INFINITY;
        return Double.isNaN(c.walkTicks) ? Primitives.walkRest(c.from, c.goal, c) : c.walkTicks;
    }
}
