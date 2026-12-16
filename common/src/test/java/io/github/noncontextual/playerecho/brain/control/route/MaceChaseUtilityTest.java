package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** W5-MACE-1（data/20261123_w5_play2/SPIN_REPORT.md：锤兵坑底 dy≈+36，背 99 块、烟花 0、风弹起不来） */
class MaceChaseUtilityTest {
    static final Vec3 PIT = new Vec3(0.5, 29, 0.5), TARGET = new Vec3(2.5, 65, 0.5);

    static RouteContext chase(Map<Stock.Item, Integer> n, Boolean route) {
        RouteContext c = MeansTest.ctx(PIT, TARGET, n, true);
        c.situation = Situation.CHASE;
        c.noRoad = true;
        c.flightRoute = route;
        c.edit = new RouteContext.EditPlan(20, 0, 36, 0, 36);
        return c;
    }

    static MeansKind choose(RouteContext c) {
        Tuning t = Tuning.get();
        var cs = RouteScorer.candidates(Affordances.EMPTY, c);
        var ch = RouteScorer.choose(cs, RouteScorer.Offsets.population(t), t.kPerFamily(), RouteScorer.verifier(c, Affordances.EMPTY));
        return ch.chosen() == null ? null : ch.chosen().kind();
    }

    static Map<Stock.Item, Integer> stock(int rockets, int wind) {
        Map<Stock.Item, Integer> m = MeansTest.full();
        m.put(Stock.Item.ROCKET, rockets);
        m.put(Stock.Item.WIND, wind);
        m.put(Stock.Item.PEARL, 0);
        m.put(Stock.Item.BLOCKS, 99);
        return m;
    }

    @Test
    void rocketsAndARouteMakeFlightBeatThePillar() {
        assertEquals(MeansFamily.ELYTRA, choose(chase(stock(16, 16), true)).family);
    }

    @Test
    void noRocketsNoWindLeavesThePillar() {
        assertEquals(MeansKind.EDIT_PATH, choose(chase(stock(0, 0), true)));
    }

    @Test
    void blockedFlightRouteLeavesThePillar() {
        assertEquals(MeansKind.EDIT_PATH, choose(chase(stock(16, 0), false)));
    }
}
