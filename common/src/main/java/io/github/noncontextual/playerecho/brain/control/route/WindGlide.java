package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemValue;

import java.util.ArrayList;
import java.util.List;

/**
 * 不用烟花的滑翔（Combos 的 wind+elytra，作者 17 趟）：(1) 风弹起跳开翼，一发风弹，估至落地和余路走完（WINDGLIDE1228）；
 * (2) 近处（edgeReach 内）有落差的起飞沿：走过去从沿口滑下，不花风弹，航程 = 落差 × edgeGlideRatio，够不到目标不出。
 */
public final class WindGlide implements Means {
    /** w5r/l2（C4、g_move1 K2）：Goals.ringLanding 环最大半径与高差容忍 */
    static final double LANDING_RING = 5, LEVEL_DY = 1.1;

    public MeansKind kind() { return MeansKind.WIND_GLIDE; }

    public boolean available(RouteContext c) {
        return c.stock.wings;
    }

    public List<Candidate> propose(Affordances a, RouteContext c) {
        if (!available(c)) return List.of();
        List<Candidate> out = new ArrayList<>();
        if (c.stock.n(Stock.Item.WIND) > 0 && c.onGround && c.tiers.wind() >= 1 && windFeasible(c.horiz(), c.dy(), c.tiers.wind()))
            out.add(Candidate.of(MeansKind.WIND_GLIDE, c.goal, "wind", c.horiz()));
        for (Affordances.Edge e : a.edges) {
            double left = e.flightSpan(c);
            if (edgeReaches(e.at().y() - c.goal.y(), left))
                out.add(Candidate.of(MeansKind.WIND_GLIDE, e.at(), "edge", left));
        }
        return out;
    }

    static boolean edgeReaches(double drop, double left) {
        return left >= RouteParams.GAP_MIN && drop * Tuning.get().m("edgeGlideRatio") >= left;
    }

    /** w5r/l2（C4、g_move1 K2） */
    public static double minSpan(double dy) {
        return dy > LEVEL_DY ? RouteParams.GAP_MIN : RouteParams.GAP_MIN + LANDING_RING;
    }

    /** w5r/l2（C4、g_move1 K2） */
    public static boolean windFeasible(double horiz, double dy, double windTier) {
        return horiz >= minSpan(dy) && Double.isFinite(Primitives.windGlideTicks(horiz, dy, windTier));
    }

    /** w5r/l2（C4、g_move1 K2） */
    public static double[] windLine(double legHoriz, double dy, double windTier) {
        return legHoriz < RouteParams.GAP_MIN ? null : Primitives.windGlideLine(legHoriz, dy, windTier);
    }

    public Features estimate(Candidate cand, RouteContext c) {
        if (!available(c)) return Features.NONE;
        Tuning t = Tuning.get();
        double risk = t.risk(MeansKind.WIND_GLIDE, c.tiers.glide(), 1);
        if ("edge".equals(cand.detail()))
            return new Features(Primitives.walk(c.from, cand.via(), c) + Primitives.time(Prim.EDGE_GLIDE, cand.span(), c), risk, 0, 0);
        if (c.stock.n(Stock.Item.WIND) < 1) return Features.NONE;
        double travel = Primitives.windGlideTravel(cand.span(), c);
        if (!Double.isFinite(travel)) return Features.NONE;
        double keep = RouteParams.keepWeight(c.situation) * ItemValue.consumeCost(ItemIds.WIND, c.stock.n(Stock.Item.WIND)) * t.m("hpTicks");
        return new Features(travel, risk, keep, 1);
    }
}
