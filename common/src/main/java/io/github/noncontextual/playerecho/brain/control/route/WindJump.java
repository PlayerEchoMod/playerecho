package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemValue;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 风弹跳上台阶（RouteParams.WIND_DY / WIND_XZ，锤兵 FollowLift 同一门：落点高 ≤ 7、水平 ≤ 4）：机会表里高差 2–7 的台阶，或目标本身就在门内。
 * T = 走到台阶下 + WIND_JUMP 原语 + 台上走到目标；R = P(失手) × 损失。
 * 落点 = 那一层可站、没被实体占的格（BILI1207 B2-a，Affordances.freeLanding）；没有就不出这条候选（落不上去 = 做不到）。
 */
public final class WindJump implements Means {
    public MeansKind kind() { return MeansKind.WIND_JUMP; }

    public boolean available(RouteContext c) {
        return c.stock.n(Stock.Item.WIND) > 0 && c.onGround;
    }

    public List<Candidate> propose(Affordances a, RouteContext c) {
        if (!available(c)) return List.of();
        List<Candidate> out = new ArrayList<>();
        if (c.dy() >= 2 && c.dy() <= RouteParams.WIND_DY && c.horiz() <= RouteParams.WIND_XZ) {
            Vec3 at = a.freeLanding(c.goal, c);
            if (at != null && at.sub(c.from).horizontalLength() <= RouteParams.WIND_XZ) out.add(Candidate.of(MeansKind.WIND_JUMP, at, "goal", at.y() - c.from.y()));
        }
        for (Affordances.Ledge l : a.ledges)
            if (l.rise() <= RouteParams.WIND_DY) {
                Vec3 at = a.freeLanding(l.top(), c);
                if (at != null && at.y() - c.from.y() >= 2) out.add(Candidate.of(MeansKind.WIND_JUMP, at, "ledge", l.rise()));
                break;
            }
        return out;
    }

    public Features estimate(Candidate cand, RouteContext c) {
        if (!available(c)) return Features.NONE;
        Vec3 base = "goal".equals(cand.detail()) ? c.from : new Vec3(cand.via().x(), c.from.y(), cand.via().z());
        double time = Primitives.walk(c.from, base, c) + Primitives.time(Prim.WIND_JUMP, 1, c)
                + Primitives.time(Prim.SPRINT, cand.via().sub(c.goal).horizontalLength(), c);
        double keepWeight = RouteParams.keepWeight(c.situation);
        double windCost = ItemValue.consumeCost(ItemIds.WIND, c.stock.n(Stock.Item.WIND));
        // 对小台阶（2–5 格）平滑过渡风弹留存价，优先走路上坡且避免阈值处跳变
        double smallStep = Math.clamp((5.0 - cand.span()) / 3.0, 0.0, 1.0);
        double keep = keepWeight * windCost * (8.0 + 12.0 * smallStep);
        return new Features(time, Tuning.get().risk(MeansKind.WIND_JUMP, c.tiers.wind(), 1), keep, 1);
    }
}
