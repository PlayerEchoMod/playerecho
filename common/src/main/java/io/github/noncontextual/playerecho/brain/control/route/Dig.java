package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim;

import java.util.ArrayList;
import java.util.List;

/**
 * 挖穿（PathSearch.digLine 的估价，调用方给；含 breakPenalty，盘点 §3.4 的口径差）、砍网（机会表的网格 × WEB_CUT 原语）、
 * 挖到洞口再飞 / 滑（W3-4：洞口按格共享，Affordances.mouths；挖不动 / 液体才不可行，档只进风险）。
 */
public final class Dig implements Means {
    public MeansKind kind() { return MeansKind.DIG; }

    public boolean available(RouteContext c) {
        return c.onGround;
    }

    public List<Candidate> propose(Affordances a, RouteContext c) {
        List<Candidate> out = new ArrayList<>();
        if (!available(c)) return out;
        if (Double.isFinite(c.digTicks)) out.add(Candidate.of(MeansKind.DIG, c.goal, "line", 0));
        if (!a.webs.isEmpty()) out.add(Candidate.of(MeansKind.DIG, a.webs.getFirst().at(), "web", a.webs.size()));
        // replay_fix_1121 A4、W3-4
        if (c.stock.wings) for (RouteContext.Mouth m : c.mouths) out.add(Candidate.of(MeansKind.DIG, m.lip(), MOUTH, m.dig().size()));
        return out;
    }

    // replay_fix_1121 A4
    public static final String MOUTH = "mouth";

    // replay_fix_1121 A4、W3-4
    static Features mouth(Candidate cand, RouteContext c) {
        RouteContext.Mouth m = c.mouths.stream().filter(x -> x.lip().equals(cand.via())).findFirst().orElse(null);
        if (m == null || !c.stock.wings) return Features.NONE;
        double dig = digTicks(m, c);
        if (!Double.isFinite(dig)) return Features.NONE;
        Tuning t = Tuning.get();
        double left = m.lip().sub(c.goal).horizontalLength(), drop = m.lip().y() - c.goal.y();
        double out = dig + Primitives.walk(c.from, m.lip(), c);
        // W3 R3 L2
        boolean toward = Affordances.firstColumn(m.lip(), c.goal, m.exit());
        double direct = Primitives.directTicks(left, -drop, c);
        int rockets = (int) Math.max(1, Math.ceil(left / t.m("rocketRange")));
        Features powered = Features.NONE;
        if (c.stock.n(Stock.Item.ROCKET) >= rockets && (Double.isFinite(direct) || toward))
            powered = new Features(out + (Double.isFinite(direct) ? direct : Primitives.elytra(left, -drop, c)),
                    t.risk(MeansKind.ELYTRA, Math.min(c.tiers.glide(), c.tiers.firework()), 1), Double.isFinite(direct) ? Elytra.rocketCost(c, rockets) : 0, rockets);
        if (toward && WindGlide.edgeReaches(drop, left)) {
            Features glide = new Features(out + Primitives.time(Prim.EDGE_GLIDE, left, c), t.risk(MeansKind.WIND_GLIDE, c.tiers.glide(), 1), 0, 0);
            if (glide.net() > powered.net()) return glide;
        }
        return powered;
    }

    /** W3-4：Σ 每块挖掘用时 + 块数 × breakPenalty × digVsDetour；有一块挖不动为 ∞ */
    static double digTicks(RouteContext.Mouth m, RouteContext c) {
        double sum = 0;
        for (Object b : m.dig()) {
            int bt = c.breakTicks == null ? -1 : c.breakTicks.applyAsInt(b);
            if (bt == Integer.MAX_VALUE) return Double.POSITIVE_INFINITY;
            sum += bt < 0 ? Primitives.time(Prim.BREAK, 1, c) : Primitives.dig(bt);
        }
        return sum + m.dig().size() * RouteParams.get().breakPenalty() * c.digVsDetour;
    }

    public Features estimate(Candidate cand, RouteContext c) {
        if (MOUTH.equals(cand.detail())) return mouth(cand, c);
        if ("line".equals(cand.detail())) return Double.isFinite(c.digTicks) ? new Features(c.digTicks, 0, 0, 0) : Features.NONE;
        return new Features(Primitives.walk(c.from, c.goal, c) + Primitives.time(Prim.WEB_CUT, cand.span(), c), 0, 0, 0);
    }
}
