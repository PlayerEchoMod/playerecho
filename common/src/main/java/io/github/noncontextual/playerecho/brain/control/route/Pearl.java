package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 站地扔珍珠到机会表的落点（沟的对岸、直线上离目标最近的可站列）。T = 瞄准 + 珍珠飞行（Primitives.pearlFlight：Ballistics 同一解）+ 落点走到目标；
 * R = 落地伤害（确定，血越少越贵，landingHurt）+ P(失手 | 档) × 损失；keep = 留作脱身。check（W3-5）= 执行层落点上的实际弹道（Primitives.pearlFlight，I5）重算 T。
 * 「扔了会不会死」是硬可行性，只在 RouteParams.pearlSurvives 一处判（作者 11-20）；别处不另设赶路珍珠的血量门槛。
 */
public final class Pearl implements Means {
    public MeansKind kind() { return MeansKind.PEARL; }

    public boolean available(RouteContext c) {
        // 原版珍珠空中照扔，疾跑跳追击中不再被 onGround 挡掉（仅风弹跳需要落地）
        return c.stock.n(Stock.Item.PEARL) > 0 && c.pearlAllowed() && RouteParams.pearlSurvives(c.hp, damage(c));
    }

    /** 这名兵的落地伤害（宿主按护甲算好填进 RouteContext.pearlDamage；没填按原版 5 HP） */
    static double damage(RouteContext c) {
        return Double.isNaN(c.pearlDamage) ? Tuning.get().m("pearlHp") : c.pearlDamage;
    }

    public List<Candidate> propose(Affordances a, RouteContext c) {
        return available(c) ? landings(MeansKind.PEARL, a, c, 0) : List.of();
    }

    /** 机会表落点里够得着、可站没有网的（剩余代价 Primitives.rest 最小的 3 个）；rise = 出手时脚离起点的高度。近的不另设门（W3-5），走路更快由 T 比出来 */
    static List<Candidate> landings(MeansKind kind, Affordances a, RouteContext c, double rise) {
        List<Candidate> out = new ArrayList<>();
        for (Affordances.Landing l : a.landings) {
            double d = l.at().sub(c.from).horizontalLength();
            if (safeLanding(a, l.at()) && Double.isFinite(Primitives.pearlFlight(c.from, rise, l.at(), false))) out.add(Candidate.of(kind, l.at(), "land", d));
        }
        out.sort((x, y) -> Double.compare(Primitives.rest(x.via(), c.goal, c), Primitives.rest(y.via(), c.goal, c))); // W5R-S2
        return out.size() > 3 ? List.copyOf(out.subList(0, 3)) : out;
    }

    public Features estimate(Candidate cand, RouteContext c) {
        if (!available(c)) return Features.NONE;
        double fly = Primitives.pearlFlight(c.from, 0, cand.via(), false);
        if (!Double.isFinite(fly)) return Features.NONE;
        Tuning t = Tuning.get();
        double time = Primitives.time(Prim.AIM, 1, c) + fly + Primitives.rest(cand.via(), c.goal, c); // replay_fix_1121 A2；W5R-S2
        return new Features(time, landingHurt(c) + t.risk(MeansKind.PEARL, c.tiers.pearl(), 1), t.keep(c, 1), 1);
    }

    @Override
    public Features check(Candidate cand, Vec3 landing, RouteContext c, Affordances a) {
        return revise(cand, landing, c, 0);
    }

    /**
     * W3-5：解析估计里的「查表弹道到候选落点 + 落点走到目标」换成「站在起点、离脚 rise 高处出手到 landing 的实际弹道（最平一条）+ landing 走到目标」，
     * 其余项（瞄准 / 风弹跳、等待）不动；解不出为 NONE
     */
    static Features revise(Candidate cand, Vec3 landing, RouteContext c, double rise) {
        Features f = cand.features();
        if (f == null || !f.feasible()) return Features.NONE;
        Primitives.PearlArc arc = Primitives.pearlFlight(Primitives.Release.standing(c.from, rise), landing, 0);
        if (arc == null) return Features.NONE;
        double was = Primitives.pearlFlight(c.from, rise, cand.via(), false) + Primitives.rest(cand.via(), c.goal, c);
        return new Features(f.T() - was + arc.ticks() + Primitives.rest(landing, c.goal, c), f.R(), f.keep(), f.items());
    }

    /**
     * 珍珠落地的确定伤害折 tick：伤害 × hpTicks × (maxHp − 伤害) / (hp − 伤害)。满血时 = 伤害 × hpTicks（routeScore 初值 50 tick 不变），
     * 血越少越贵、扔完剩血趋近 0 时趋于 ∞（取代旧的「扔完剩 ≥ 2 HP」门槛，作者 11-20）；扔了会死的已由 RouteParams.pearlSurvives 剪掉
     */
    static double landingHurt(RouteContext c) {
        double dmg = damage(c), left = c.hp - dmg;
        if (left <= 0) return Double.POSITIVE_INFINITY;
        return dmg * Tuning.get().m("hpTicks") * Math.max(left, c.maxHp - dmg) / left;
    }

    static boolean safeLanding(Affordances a, Vec3 at) {
        if (a.empty()) return true;
        int i = (int) Math.round(at.sub(a.from).horizontalLength());
        if (i < 0 || i >= a.profile.size()) return true;
        Affordances.Column col = a.profile.get(i);
        return col.standable() && !col.web();
    }
}
