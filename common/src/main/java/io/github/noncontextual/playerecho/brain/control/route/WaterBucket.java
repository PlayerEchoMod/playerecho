package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 水桶：(1) 从机会表里的沿口（落差 &gt; fallSafe、有底）跳下、落地前倒水；T = 走到沿 + FALL + BUCKET + 沿下走到目标；
 * R = P(失手 | 放置档) × 摔伤（超出 fallSafe 的格 × hpTicks）。(2) 冲网：直线上的网格倒水冲掉，T = 走 + 每格 BUCKET。水桶不消耗。
 */
public final class WaterBucket implements Means {
    public MeansKind kind() { return MeansKind.WATER_BUCKET; }

    public boolean available(RouteContext c) {
        return c.stock.n(Stock.Item.BUCKET) > 0;
    }

    public List<Candidate> propose(Affordances a, RouteContext c) {
        if (!available(c)) return List.of();
        List<Candidate> out = new ArrayList<>();
        if (c.dy() < -Tuning.get().m("fallSafe"))
            for (Affordances.Edge e : a.edges)
                if (Double.isFinite(e.drop())) {
                    out.add(Candidate.of(MeansKind.WATER_BUCKET, e.at(), "descend", e.drop()));
                    break;
                }
        if (!a.webs.isEmpty()) out.add(Candidate.of(MeansKind.WATER_BUCKET, a.webs.getFirst().at(), "web", a.webs.size()));
        return out;
    }

    public Features estimate(Candidate cand, RouteContext c) {
        if (!available(c)) return Features.NONE;
        if ("web".equals(cand.detail())) return new Features(Primitives.walk(c.from, c.goal, c) + Primitives.time(Prim.BUCKET, cand.span(), c), 0, 0, 0);
        double drop = cand.span();
        Vec3 below = cand.via().add(new Vec3(0, -drop, 0));
        return descent(c, drop, Primitives.walk(c.from, cand.via(), c), Primitives.rest(below, c.goal, c));
    }

    // BUCKET1228
    static Features descent(RouteContext c, double drop, double walkOut, double below) {
        Tuning t = Tuning.get();
        double time = walkOut + Primitives.time(Prim.FALL, drop, c) + Primitives.time(Prim.BUCKET, 1, c) + below;
        double hurt = Math.max(0, drop - t.m("fallSafe")) * t.m("hpTicks");
        return new Features(time, t.pFail(MeansKind.WATER_BUCKET, c.tiers.place()) * hurt, 0, 0);
    }
}
