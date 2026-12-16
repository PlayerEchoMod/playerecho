package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 走进自家门、从去向那边的门出来（gate_network_1210 §3）：T = 跑到入口 + 原版等待与出口排队 + 出口走到目标；R、keep 为 0（不耗道具）。
 * 和走路、珍珠、鞘翅在同一个 RouteScorer 里比，远的目标门才赢；入口的分散靠 Reservations 的等待项（TravelIntent.resourceOf）
 */
public final class GateRide implements Means {
    public MeansKind kind() { return MeansKind.GATE; }

    public boolean available(RouteContext c) {
        return c.onGround && c.gates != null && !c.gates.isEmpty();
    }

    public List<Candidate> propose(Affordances a, RouteContext c) {
        if (!available(c)) return List.of();
        List<Candidate> out = new ArrayList<>(c.gates.size());
        for (GateOffer g : c.gates) out.add(Candidate.of(MeansKind.GATE, g.entry(), "gate#" + g.id(), g.entry().sub(c.from).horizontalLength()));
        return out;
    }

    public Features estimate(Candidate cand, RouteContext c) {
        GateOffer g = offer(cand, c);
        if (g == null) return Features.NONE;
        double run = Primitives.time(Primitives.Prim.SPRINT, g.entry().sub(c.from).horizontalLength(), c);
        return new Features(run + g.delay() + Primitives.rest(g.exit(), c.goal, c), 0, 0, 0);
    }

    public static GateOffer offer(Candidate cand, RouteContext c) {
        if (cand.detail() == null || c.gates == null) return null;
        for (GateOffer g : c.gates) if (cand.detail().equals("gate#" + g.id())) return g;
        return null;
    }
}
