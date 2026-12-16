package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim;

import java.util.List;

/**
 * 垫高几块再开翼滑过去（Combos 的 blocks+elytra，作者 5 趟）：要垫的高度 h = ceil(水平 / edgeGlideRatio − (起点高 − 目标高))，1 ≤ h ≤ pillarGlideMax；
 * T = 垫 h 块 + 从柱顶开翼滑翔（GLIDE 原语，含开翼的固定开销；作者这一组 105–136 tick，n = 4）。
 */
public final class BuildGlide implements Means {
    public MeansKind kind() { return MeansKind.BUILD_GLIDE; }

    public boolean available(RouteContext c) {
        return c.stock.wings && c.stock.n(Stock.Item.BLOCKS) > 0 && c.onGround;
    }

    static int height(RouteContext c) {
        return (int) Math.ceil(c.horiz() / Tuning.get().m("edgeGlideRatio") - (c.from.y() - c.goal.y()));
    }

    public List<Candidate> propose(Affordances a, RouteContext c) {
        if (!available(c)) return List.of();
        int h = height(c);
        if (h < 1 || h > Tuning.get().m("pillarGlideMax") || h > c.stock.n(Stock.Item.BLOCKS)) return List.of();
        return List.of(Candidate.of(MeansKind.BUILD_GLIDE, c.goal, "pillar" + h, h));
    }

    public Features estimate(Candidate cand, RouteContext c) {
        if (!available(c)) return Features.NONE;
        int h = (int) cand.span();
        double time = Primitives.time(Prim.PLACE_PILLAR, h, c) + Primitives.time(Prim.GLIDE, c.horiz(), c);
        return new Features(time, Tuning.get().risk(MeansKind.BUILD_GLIDE, c.tiers.glide(), 1), 0, h);
    }
}
