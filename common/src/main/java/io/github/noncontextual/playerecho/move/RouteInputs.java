package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.route.MeansFamily;
import io.github.noncontextual.playerecho.brain.control.route.RouteContext;
import io.github.noncontextual.playerecho.brain.control.route.Situation;
import io.github.noncontextual.playerecho.brain.control.route.Stock;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;

import java.util.EnumMap;
import java.util.Map;

/**
 * 宿主算给选路（M0 / M3）的输入值：路的组成（EditPlan）、每兵族偏移、跟随选路的 RouteContext（R1126 A5）
 */
public final class RouteInputs {
    private RouteInputs() {}

    /** 路径的组成：横搭 / 阶梯块数、垫高块数、挖的格数（悬空块数现行 Path 不带，记 0） */
    public static RouteContext.EditPlan editPlan(Path path, double walkTicks) {
        return editPlan(path, 0, walkTicks);
    }

    /** 同上，只数第 from 步起剩下的部分（正在跟的路） */
    public static RouteContext.EditPlan editPlan(Path path, int from, double walkTicks) {
        int bridged = 0, pillared = 0, mined = 0;
        for (int i = Math.max(0, from); i < path.size(); i++) {
            Path.Step st = path.get(i);
            int placed = Moves.placed(st.kind(), st.edits());
            if (st.kind() == Moves.Kind.PILLAR) pillared += placed;
            else bridged += placed;
            if (st.kind() == Moves.Kind.BREAK && st.edits() != null) mined += st.edits().length;
        }
        return new RouteContext.EditPlan(walkTicks, bridged, pillared, mined, 0);
    }

    /** 每兵出生时抽定的族偏移（route.&lt;族&gt;，RouteDraw） */
    public static Map<MeansFamily, Double> soldierOffsets(ResolvedProfile habits) {
        EnumMap<MeansFamily, Double> m = new EnumMap<>(MeansFamily.class);
        for (MeansFamily f : MeansFamily.values()) m.put(f, habits.num("route." + f.name(), 0));
        return m;
    }

    /** 跟随首领的一次选路输入（M0 第 2a 段的行为决策）：道具 n 按 Stock、血量含吸收、档按 tier.* */
    public static RouteContext followContext(Snapshot s, ResolvedProfile habits, Vec3 leader, int blocks, boolean wings, boolean gliding, double walkTicks, boolean noRoad) {
        RouteContext c = new RouteContext();
        c.from = s.self.pos;
        c.goal = leader;
        c.stock = Stock.of(s, blocks, wings);
        c.situation = Situation.FOLLOW;
        c.hp = s.self.hp + s.self.absorption;
        c.maxHp = s.self.maxHp;
        // 选的是路线：疾跑跳腾空的那几 tick 也按在地上评（执行时等落地）；滑翔中不算
        c.onGround = !gliding;
        c.walkTicks = walkTicks;
        c.noRoad = noRoad;
        c.tiers = new RouteContext.Tiers(habits.required("tier.place"), habits.num("tier.base", 0), habits.required("tier.pearlThrow"),
                habits.num("tier.glide", 0), habits.required("tier.firework"), windThrowTier(habits));
        c.digVsDetour = habits.required("build.digVsDetour");
        c.keepFollow = habits.num("route.keepFollow", Double.NaN);
        c.keepChase = habits.num("route.keepChase", Double.NaN);
        c.bodies = bodies(s);
        return c;
    }

    /** BILI1207 B2-a：快照里对手与自己人的脚位置（自己人只有眼睛位置，减站立眼高） */
    static java.util.List<Vec3> bodies(Snapshot s) {
        java.util.List<Vec3> out = new java.util.ArrayList<>(s.targets.size() + s.idle.mates.size());
        for (Snapshot.EnemyView e : s.targets) out.add(e.pos);
        for (Snapshot.IdleView.Mate m : s.idle.mates) out.add(m.eye.sub(new Vec3(0, io.github.noncontextual.playerecho.brain.core.Ballistics.EYE, 0)));
        return out;
    }

    public static double windThrowTier(HabitView habits) {
        return habits.required("tier.windThrow");
    }
}
