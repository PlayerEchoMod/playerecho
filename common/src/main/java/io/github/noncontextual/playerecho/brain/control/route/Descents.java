package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 赶路下高处的手段（o11_decision_registry #44；movement_fit_o11 §2.6 / §3）：寻路器找不到安全的下去的路、或目标远在脚下时，
 * 珍珠 / 落地风弹 / 落地水桶 / 从沿口滑翔 / 照走下坡这几种做法出候选、按原语估特征（M2）；与赶路同一个效用、同一份权重（routeScore.json）比、取 U 最大的是宿主
 * （DescendChoice 调 RouteScorer.choose，M3），Descend 只执行选中的做法。
 * 取代 Descend「按每兵习惯 descend.order 取第一个可用的、同档里按顺序」（档并入代价，§9-5）。失足 / 虚空自救不经这里（那是保命技能，有自己的规则）。
 * 只用 Primitives 拼用时、Tuning 的档表算风险；不读世界（几何由调用方从探针结果给）。
 */
public final class Descents {
    /** 下高处的做法（与 Descend.Method 的可执行项一一对应；WALK = 不起下高处、交还地面寻路） */
    public enum Way { PEARL, WIND, WATER, ELYTRA, WALK }

    private Descents() {}

    /**
     * 几何：from = 脚，exit = 走出去的沿口（没有为 null），drop = 沿口到落地面的高度，to = 下面的目标，pearlAt = 珍珠落点（没有为 null）；
     * walkTicks = 地面现有的路还要多久（没有为 NaN）。usable = 执行层此刻做得了的做法（道具、出口、冷却由 Descend.usable 判）
     */
    public record Geometry(Vec3 from, Vec3 exit, double drop, Vec3 to, Vec3 pearlAt, double walkTicks) {}

    public static MeansKind kind(Way w) {
        return switch (w) {
            case PEARL -> MeansKind.PEARL;
            case WIND -> MeansKind.WIND_JUMP;
            case WATER -> MeansKind.WATER_BUCKET;
            case ELYTRA -> MeansKind.WIND_GLIDE;
            case WALK -> MeansKind.WALK;
        };
    }

    public static Way way(Candidate c) {
        return Way.valueOf(c.detail().substring("descend:".length()));
    }

    /** 每种做得了的做法一条候选（detail = descend:&lt;做法&gt;），特征按原语与档表估 */
    public static List<Candidate> candidates(RouteContext c, Geometry g, Set<Way> usable) {
        Tuning t = Tuning.get();
        List<Candidate> out = new ArrayList<>();
        Vec3 edge = g.exit() == null ? g.from() : g.exit();
        double drop = Math.max(0, g.drop());
        double hurt = Math.max(0, drop - t.m("fallSafe")) * t.m("hpTicks");
        Vec3 bottom = edge.add(new Vec3(0, -drop, 0));
        double walkOut = Primitives.walk(g.from(), edge, c), below = Primitives.rest(bottom, g.to(), c); // replay_fix_1121 A2
        for (Way w : usable) {
            MeansKind k = kind(w);
            Features f = switch (w) {
                case PEARL -> {
                    Vec3 at = g.pearlAt() != null ? g.pearlAt() : g.exit() != null ? bottom : g.to(); // replay_fix_1121 A2
                    double fly = Primitives.pearlFlight(g.from(), 0, at, false);
                    if (!Double.isFinite(fly)) fly = Primitives.fall(Math.max(0, g.from().y() - at.y()));
                    double dmg = Double.isNaN(c.pearlDamage) ? t.m("pearlHp") : c.pearlDamage, left = c.hp - dmg;
                    double landing = left <= 0 ? Double.POSITIVE_INFINITY : dmg * t.m("hpTicks") * Math.max(left, c.maxHp - dmg) / left;
                    yield new Features(Primitives.time(Primitives.Prim.AIM, 1, c) + fly + Primitives.rest(at, g.to(), c),
                            landing + t.risk(k, c.tiers.pearl(), 1), t.keep(c, 1), 1);
                }
                case WIND -> new Features(walkOut + Primitives.time(Primitives.Prim.FALL, drop, c) + below, t.pFail(k, c.tiers.wind()) * hurt, 0, 1);
                case WATER -> new Features(walkOut + Primitives.time(Primitives.Prim.FALL, drop, c) + Primitives.time(Primitives.Prim.BUCKET, 1, c) + below,
                        t.pFail(k, c.tiers.place()) * hurt, 0, 0);
                case ELYTRA -> new Features(walkOut + Primitives.time(Primitives.Prim.EDGE_GLIDE, edge.sub(g.to()).horizontalLength() + drop, c),
                        t.risk(k, c.tiers.glide(), 1), 0, 0);
                case WALK -> new Features(Double.isFinite(g.walkTicks()) ? g.walkTicks() : Primitives.rest(g.from(), g.to(), c), 0, 0, 0); // replay_fix_1121 A2
            };
            if (f.feasible()) out.add(new Candidate(k, w == Way.PEARL && g.pearlAt() != null ? g.pearlAt() : edge, "descend:" + w, drop, f, Candidate.Status.NOT_EVALUATED));
        }
        return out;
    }

}
