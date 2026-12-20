package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim;

import java.util.List;

/**
 * 风弹跳 → 空中扔珍珠到目的地（作者 11-20「我做的是先风弹再丢珍珠到目的地」；Combos 的 pearl+wind）。
 * 不是锤兵的珍珠风弹竖直拉升（MaceAir.Lift.PEARL* / WindPearlEscape，不碰）。
 * 出手高度 = Primitives.windPeak(windPearlDelta)（Ballistics.windJumpPeak）；珍珠弹道 = Primitives.pearlFlight（同一个 Ballistics 解，出手点抬到峰）。
 * T = 风弹跳到出手（WIND_JUMP 原语，作者实测 13 tick）+ 珍珠飞行 + 落点走到目标；R = 落地 5 HP + P(失手) × 损失；keep = 1 颗珍珠。
 */
public final class WindPearl implements Means {
    public MeansKind kind() { return MeansKind.WIND_PEARL; }

    public boolean available(RouteContext c) {
        return c.stock.n(Stock.Item.PEARL) > 0 && c.stock.n(Stock.Item.WIND) > 0 && c.onGround && c.pearlAllowed()
                && RouteParams.pearlSurvives(c.hp, Pearl.damage(c));
    }

    static double rise() {
        return Primitives.windPeak((int) Tuning.get().m("windPearlDelta"));
    }

    public List<Candidate> propose(Affordances a, RouteContext c) {
        return available(c) ? Pearl.landings(MeansKind.WIND_PEARL, a, c, rise()) : List.of();
    }

    public Features estimate(Candidate cand, RouteContext c) {
        if (!available(c)) return Features.NONE;
        double fly = Primitives.pearlFlight(c.from, rise(), cand.via(), false);
        if (!Double.isFinite(fly)) return Features.NONE;
        Tuning t = Tuning.get();
        double time = Primitives.time(Prim.WIND_JUMP, 1, c) + fly + Primitives.rest(cand.via(), c.goal, c); // replay_fix_1121 A2；W5R-S2
        return new Features(time, Pearl.landingHurt(c) + t.risk(MeansKind.WIND_PEARL, Math.min(c.tiers.pearl(), c.tiers.wind()), 1), t.keep(c, 1), 2);
    }

    @Override
    public Features check(Candidate cand, io.github.noncontextual.playerecho.brain.core.Vec3 landing, RouteContext c, Affordances a) {
        return Pearl.revise(cand, landing, c, rise());
    }
}
