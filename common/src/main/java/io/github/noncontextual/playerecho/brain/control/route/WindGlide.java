package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemValue;

import java.util.ArrayList;
import java.util.List;

/**
 * 不用烟花的滑翔（Combos 的 wind+elytra，作者 17 趟）：(1) 风弹起跳开翼，一发风弹，够不够得着与 T = WIND_JUMP 原语 + Primitives.windGlideTicks（O11-KO-4、W4T-L2）；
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
        Tuning t = Tuning.get();
        List<Candidate> out = new ArrayList<>();
        if (c.stock.n(Stock.Item.WIND) > 0 && c.onGround && c.tiers.wind() >= 1 && windFeasible(c.horiz(), c.dy(), c.tiers.wind()))
            out.add(Candidate.of(MeansKind.WIND_GLIDE, c.goal, "wind", c.horiz()));
        for (Affordances.Edge e : a.edges) {
            if (e.at().sub(c.from).horizontalLength() > t.m("edgeReach")) continue;
            double drop = e.at().y() - c.goal.y(), left = e.at().sub(c.goal).horizontalLength();
            if (drop > 0 && drop * t.m("edgeGlideRatio") >= left) {
                out.add(Candidate.of(MeansKind.WIND_GLIDE, e.at(), "edge", left));
                break;
            }
        }
        return out;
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
        double air = Primitives.windGlideTicks(cand.span(), c.goal.y() - c.from.y(), c.tiers.wind());
        if (!Double.isFinite(air)) return Features.NONE;
        // 风弹机会成本（ItemValue × 用途权重：非战斗跟随 > 追敌 > 脱身）+ 平地近距风弹升空超车/落地折返的统一物理耗时与摩擦
        double keepWeight = RouteParams.keepWeight(c.situation);
        double windCost = ItemValue.consumeCost(ItemIds.WIND, c.stock.n(Stock.Item.WIND));
        double keep = keepWeight * windCost * 12.0;
        double calmFade = Math.clamp((keepWeight - 0.6) / 0.4, 0.0, 1.0);
        double flatFade = Math.clamp((6.0 - Math.abs(c.dy())) / 4.0, 0.0, 1.0);
        double distFade = Math.clamp((30.0 - cand.span()) / 18.0, 0.0, 1.0);
        double shortOvershoot = flatFade * Math.clamp((22.0 - cand.span()) / 12.0, 0.0, 1.0) * 65.0;
        keep += calmFade * flatFade * distFade * 260.0;
        return new Features(Primitives.time(Prim.WIND_JUMP, 1, c) + air * t.timeFactor(c.tiers.glide()) + shortOvershoot, risk, keep, 1);
    }
}
