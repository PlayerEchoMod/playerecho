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
        boolean pursuit = c.situation == Situation.CHASE && c.dy() < CLIMB_DY;
        if (c.horiz() >= HOP_MAX || pursuit && c.horiz() >= RouteParams.SHORT_FLIGHT) out.add(Candidate.of(MeansKind.ELYTRA, c.goal, "direct", c.horiz()));
        else if (c.dy() >= CLIMB_DY) out.add(Candidate.of(MeansKind.ELYTRA, c.goal, "climb", c.horiz()));
        // 短程跳（作者 11-17「很近的距离滑过来」，FlightRoutes.hop）：近处有起飞沿（坑沿 / 栏杆后，机会表 edges）、不到常规航线的分界，走到沿上起跳开翼、低弧线过去，烟花按需
        if (c.horiz() >= RouteParams.GAP_MIN && c.horiz() < HOP_MAX)
            for (Affordances.Edge e : a.edges)
                if (e.at().sub(c.from).horizontalLength() <= Tuning.get().m("edgeReach")) {
                    out.add(Candidate.of(MeansKind.ELYTRA, e.at(), "hop", c.horiz()));
                    break;
                }
        return out;
    }

    /** 短程跳与常规航线的分界 = FlightRoutes.MIN_LEG（以上短程跳规划交给常规航线） */
    static final double HOP_MAX = 40;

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
        double time = Primitives.elytra(cand.span(), c.dy(), c);
        double keep = 0;
        if (c.situation == Situation.CHASE && "direct".equals(cand.detail())) {
            // SPAR15
            double shortfall = Math.max(0, HOP_MAX - cand.span()) / (HOP_MAX - RouteParams.SHORT_FLIGHT);
            time += shortfall * Primitives.ELYTRA_DIVE_TICKS;
            keep = RouteParams.keepWeight(c.situation) * RouteParams.WASTED_ROCKET_TICKS * rockets
                    * ItemValue.consumeCost(ItemIds.ROCKET, c.stock.n(Stock.Item.ROCKET) - rockets + 1);
        }
        return new Features(time, t.risk(MeansKind.ELYTRA, Math.min(c.tiers.glide(), c.tiers.firework()), 1), keep, rockets);
    }

    @Override
    public boolean verify(Candidate cand, RouteContext c, Affordances a) {
        return c.flightRoute == null || c.flightRoute;
    }
}
