package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemValue;

import java.util.List;

/** SPAR15 */
public final class Elytra implements Means {
    public MeansKind kind() { return MeansKind.ELYTRA; }

    public boolean available(RouteContext c) {
        return c.stock.wings && c.stock.n(Stock.Item.ROCKET) > 0 && c.tiers.firework() >= 1;
    }

    public List<Candidate> propose(Affordances a, RouteContext c) {
        if (!available(c)) return List.of();
        java.util.ArrayList<Candidate> out = new java.util.ArrayList<>();
        // DIRECTROUTE1228
        double span = c.horiz();
        if (Primitives.directLeg(span, c.dy()) != null) out.add(Candidate.of(MeansKind.ELYTRA, c.goal, "direct", span));
        else if (c.dy() >= CLIMB_DY) out.add(Candidate.of(MeansKind.ELYTRA, c.goal, "climb", span));
        // 短程跳（作者 11-17「很近的距离滑过来」，FlightRoutes.hop）：近处有起飞沿（坑沿 / 栏杆后，机会表 edges）、不到常规航线的分界，走到沿上起跳开翼、低弧线过去，烟花按需
        if (span >= RouteParams.GAP_MIN && span < RouteParams.LONG_FLIGHT)
            for (Affordances.Edge e : a.edges) {
                double left = e.flightSpan(c);
                if (left >= RouteParams.GAP_MIN) out.add(Candidate.of(MeansKind.ELYTRA, e.at(), "hop", left));
            }
        return out;
    }

    /** 近处台面竖直爬升的高差门 = CommandLayer.VERTICAL（命令层判「首领在够不着的高处」同一个数） */
    static final double CLIMB_DY = io.github.noncontextual.playerecho.brain.core.CommandLayer.VERTICAL;

    public Features estimate(Candidate cand, RouteContext c) {
        if (!available(c)) return Features.NONE;
        Tuning t = Tuning.get();
        int rockets = (int) Math.max(1, Math.ceil(cand.span() / t.m("rocketRange")));
        if (rockets > c.stock.n(Stock.Item.ROCKET)) return Features.NONE;
        if ("hop".equals(cand.detail()))
            return new Features(Primitives.walk(c.from, cand.via(), c) + Primitives.time(Prim.EDGE_GLIDE, cand.span(), c),
                    t.risk(MeansKind.ELYTRA, Math.min(c.tiers.glide(), c.tiers.firework()), 1), 0, 1);
        boolean direct = "direct".equals(cand.detail());
        double time = direct ? Primitives.directTicks(cand.span(), c.dy(), c) : Primitives.elytra(cand.span(), c.dy(), c);
        double exchange = direct && c.situation == Situation.CHASE ? Math.min(time, c.chaseBalance * t.m("hpTicks")) : 0;
        double keep = direct ? rocketCost(c, rockets) : 0;
        return new Features(time, t.risk(MeansKind.ELYTRA, Math.min(c.tiers.glide(), c.tiers.firework()), 1), keep, rockets, exchange);
    }

    static double rocketCost(RouteContext c, int rockets) {
        return RouteParams.keepWeight(c.situation) * RouteParams.WASTED_ROCKET_TICKS * rockets
                * ItemValue.consumeCost(ItemIds.ROCKET, c.stock.n(Stock.Item.ROCKET) - rockets + 1);
    }

    @Override
    public boolean verify(Candidate cand, RouteContext c, Affordances a) {
        return c.flightRoute == null || c.flightRoute;
    }
}
