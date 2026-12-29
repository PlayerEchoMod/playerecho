package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 赶路下高处的做法进选路效用（o11_decision_registry #44）。取代 DescendTest.descendOrderWithinTopTier（AC-DESC-2「先比整数档、同档按习惯顺序」）：
 * 作者 11-20 movement_fit_o11 §9-5「档并入代价（档高 → 用时短、失手风险低），不再先比档」
 */
class DescentsTest {
    static RouteContext ctx(double place, double wind) {
        RouteContext c = new RouteContext();
        c.from = new Vec3(0, 20, 0);
        c.goal = new Vec3(6, 10, 0);
        c.tiers = new RouteContext.Tiers(place, 3, 3, 3, 3, wind);
        // pearl_cost_1210：keep 按身上珍珠数算稀缺，给 Wraith 主包的 16 颗
        c.stock = Stock.of(java.util.Map.of(Stock.Item.PEARL, 16), false);
        return c;
    }

    static final Descents.Geometry G = new Descents.Geometry(new Vec3(0, 20, 0), new Vec3(1, 20, 0), 10, new Vec3(6, 10, 0), null, Double.NaN);

    static Descents.Way pick(RouteContext c, EnumSet<Descents.Way> usable) {
        RouteScorer.Choice ch = RouteScorer.choose(Descents.candidates(c, G, usable), RouteScorer.Offsets.population(Tuning.get()), Tuning.get().kPerFamily(), null);
        return ch.chosen() == null ? null : Descents.way(ch.chosen());
    }

    @Test void tierEntersThroughTheCostNotAsAFirstFilter() {
        EnumSet<Descents.Way> both = EnumSet.of(Descents.Way.WATER, Descents.Way.WIND);
        assertEquals(Descents.Way.WIND, pick(ctx(1, 3), both), "the low-tier bucket risks the fall more than a top-tier wind landing");
        assertEquals(Descents.Way.WATER, pick(ctx(3, 0), both), "and the other way round");
    }

    @Test void aVerifiedWaterExitCostsTheSameAsTheCorrespondingEdge() {
        RouteContext c = ctx(3, 3);
        c.from = G.from();
        c.goal = G.to();
        c.stock = Stock.of(java.util.Map.of(Stock.Item.BUCKET, 1), false);
        Candidate edge = Candidate.of(MeansKind.WATER_BUCKET, G.exit(), "descend", G.drop());
        var choice = Descents.candidates(c, G, EnumSet.of(Descents.Way.WATER)).getFirst();
        assertEquals(new WaterBucket().estimate(edge, c), choice.features());
    }

    @Test void onlyUsableMethodsAreCandidates() {
        assertEquals(Descents.Way.WATER, pick(ctx(0, 3), EnumSet.of(Descents.Way.WATER)));
        assertNull(pick(ctx(3, 3), EnumSet.noneOf(Descents.Way.class)));
        assertEquals(1, Descents.candidates(ctx(3, 3), G, EnumSet.of(Descents.Way.WALK)).size(), "no ground path known: staying is still a candidate, priced by the line estimate (replay_fix_1121 A2)");
    }

    @Test void aThrowThatWouldKillIsInfinitelyCostly() {
        RouteContext c = ctx(3, 3);
        c.hp = 4;
        c.pearlDamage = 5;
        assertEquals(Descents.Way.WATER, pick(c, EnumSet.of(Descents.Way.PEARL, Descents.Way.WATER)));
    }

    // replay_fix_1121 A2
    static Descents.Way pick(RouteContext c, Descents.Geometry g, EnumSet<Descents.Way> usable) {
        RouteScorer.Choice ch = RouteScorer.choose(Descents.candidates(c, g, usable), RouteScorer.Offsets.population(Tuning.get()), Tuning.get().kPerFamily(), null);
        return ch.chosen() == null ? null : Descents.way(ch.chosen());
    }

    // replay_fix_1121 A2
    @Test void aPearlThatLandsNoCloserLosesToStaying() {
        RouteContext c = ctx(3, 3);
        c.hp = c.maxHp = 20;
        Vec3 from = new Vec3(0, 41, 0), goal = new Vec3(-108, 1, -40);
        Descents.Geometry back = new Descents.Geometry(from, null, 0, goal, new Vec3(4.5, 37, 0.5), Double.NaN);
        assertEquals(Descents.Way.WALK, pick(c, back, EnumSet.of(Descents.Way.PEARL, Descents.Way.WALK)), "a lower spot on the far side of the pit scores below staying");
        Descents.Geometry cliff = new Descents.Geometry(new Vec3(40, 101, 24), null, 0, new Vec3(40.5, 1, 20.5), new Vec3(42.5, 1, 24.5), Double.NaN);
        assertEquals(Descents.Way.PEARL, pick(c, cliff, EnumSet.of(Descents.Way.PEARL, Descents.Way.WALK)), "a pearl down a cliff still wins");
    }
}
