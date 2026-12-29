package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.move.RouteInputs;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** W3 R3 L1 第 2 项：每兵 build.digVsDetour 经 M0 真实决策的输入（RouteInputs.followContext，TravelIntent.decide 调它）进挖口代价，两名兵在同一张挖 / 绕板上选得不同 */
class DigVsDetourTest {
    static final Vec3 FROM = new Vec3(61.5, 15, 40.5), GOAL = new Vec3(3.5, 15, 40.5);

    static ResolvedProfile soldier(ResolvedProfile base, double digVsDetour) {
        ResolvedProfile p = base.withHabits(base.habitTree());
        p.set("build.digVsDetour", digVsDetour);
        return p;
    }

    static RouteContext context(ResolvedProfile habits, double walkTicks) {
        Snapshot s = new Snapshot();
        s.self.pos = FROM;
        s.self.hp = 20;
        s.self.onGround = true;
        s.mace.wearingElytra = s.mace.elytraUsable = true;
        s.mace.firework = 0;
        s.inv.counts.put("minecraft:firework_rocket", 16);
        RouteContext c = RouteInputs.followContext(s, habits, GOAL, 0, true, false, walkTicks, false);
        c.mouths = List.of(new RouteContext.Mouth(new Vec3(65.5, 15, 40.5), new Vec3(66.5, 15, 40.5), List.of("stone", "stone", "stone", "stone"), 14));
        c.breakTicks = b -> 2;
        return c;
    }

    static List<Candidate> plate(RouteContext c) {
        return RouteScorer.candidates(Affordances.EMPTY, c).stream().filter(x -> x.family() == MeansFamily.WALK || x.family() == MeansFamily.DIG).toList();
    }

    static Candidate mouth(List<Candidate> cs) {
        return cs.stream().filter(x -> Dig.MOUTH.equals(x.detail())).findFirst().orElseThrow();
    }

    @Test
    void twoSoldiersWithDifferentDigVsDetourChooseDifferently() throws Exception {
        ResolvedProfile base = ContentRegistry.load(ContentRegistry.classpath()).unit("null", null);
        ResolvedProfile digger = soldier(base, 0.3), careful = soldier(base, 3.0);
        RouteScorer.Offsets od = RouteScorer.Offsets.of(Tuning.get(), RouteInputs.soldierOffsets(digger)),
                oc = RouteScorer.Offsets.of(Tuning.get(), RouteInputs.soldierOffsets(careful));
        assertEquals(od.get(MeansFamily.WALK), oc.get(MeansFamily.WALK));
        assertEquals(od.get(MeansFamily.DIG), oc.get(MeansFamily.DIG));
        assertEquals(0.3, context(digger, Double.NaN).digVsDetour, 1e-12, "the habit reaches the decision context");
        assertEquals(3.0, context(careful, Double.NaN).digVsDetour, 1e-12);
        double ud = RouteScorer.utility(mouth(plate(context(digger, Double.NaN))), od), uc = RouteScorer.utility(mouth(plate(context(careful, Double.NaN))), oc);
        assertTrue(Double.isFinite(ud) && Double.isFinite(uc), "both soldiers can take off after digging");
        assertEquals(4 * RouteParams.get().breakPenalty() * 2.7, ud - uc, 1e-6, "4 blocks × breakPenalty × Δ digVsDetour");
        // 绕路的用时取在两名兵的挖口 U 中间
        double walk = od.get(MeansFamily.WALK) - (ud + uc) / 2;
        Candidate a = new MoveIntent("digger").decide(GOAL, plate(context(digger, walk)), od, 3, null, 0).plan().chosen();
        Candidate b = new MoveIntent("careful").decide(GOAL, plate(context(careful, walk)), oc, 3, null, 0).plan().chosen();
        assertEquals(MeansKind.DIG, a.kind());
        assertEquals(MeansKind.WALK, b.kind());
    }
}
