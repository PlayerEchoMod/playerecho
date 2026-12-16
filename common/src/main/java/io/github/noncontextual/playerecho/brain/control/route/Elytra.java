package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim;

import java.util.List;

/**
 * 鞘翅 + 烟花直飞目标。T = Primitives.elytra（水平距离 + 高差）；烟花数 = ceil(水平 / rocketRange)，不够不可行。
 * 变体按航线形状分（不是「多远必飞」，§9-4：是否飞由效用定、距离经 T 进来）：水平 ≥ HOP_MAX（40，FlightRoutes.MIN_LEG）出常规航线「direct」；更近的常规航线要先爬到巡航高度，
 * 弧线高、实测用时远超 T（11-21 ac_flight_bridge_1 18 格飞了 98 tick、顶点高出起飞面 13.9 格），只出「hop」（近处有起飞沿：走到沿上低弧线过去，作者 11-17）
 * 与「climb」（目标高出 CommandLayer.VERTICAL 3.5 以上：竖直爬升到台面落点，FollowLift 的 CLIMB 段，落点由宿主 LiftProbe 挑）。
 * verify = 航线排得出（RouteContext.flightRoute：调用方从 FlightRoutes 现成的结果给；null = 没算，按可行，选中后排不出由执行层报失败）。
 */
public final class Elytra implements Means {
    public MeansKind kind() { return MeansKind.ELYTRA; }

    public boolean available(RouteContext c) {
        return c.stock.wings && c.stock.n(Stock.Item.ROCKET) > 0 && c.tiers.firework() >= 1;
    }

    public List<Candidate> propose(Affordances a, RouteContext c) {
        if (!available(c)) return List.of();
        java.util.ArrayList<Candidate> out = new java.util.ArrayList<>();
        if (c.horiz() >= HOP_MAX) out.add(Candidate.of(MeansKind.ELYTRA, c.goal, "direct", c.horiz()));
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
        return new Features(Primitives.elytra(cand.span(), c.goal.y() - c.from.y(), c), t.risk(MeansKind.ELYTRA, Math.min(c.tiers.glide(), c.tiers.firework()), 1), 0, rockets);
    }

    @Override
    public boolean verify(Candidate cand, RouteContext c, Affordances a) {
        return c.flightRoute == null || c.flightRoute;
    }
}
