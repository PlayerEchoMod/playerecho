package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.skill.melee.ChaseUtility.Option;
import io.github.noncontextual.playerecho.brain.skill.melee.ChaseUtility.Params;
import io.github.noncontextual.playerecho.brain.skill.melee.ChaseUtility.Situation;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** design/chase_utility.md §3、§7 U */
class ChaseUtilityTest {
    static final double INF = Double.POSITIVE_INFINITY;
    static final Params P = new Params(1, 40);

    private static Option best(Situation s, Params p, boolean sprint, boolean ground, boolean crit) {
        Option pick = null;
        for (Option o : new Option[]{Option.CRIT, Option.GROUND, Option.SPRINT}) {
            if (!(o == Option.SPRINT ? sprint : o == Option.GROUND ? ground : crit)) continue;
            if (pick == null || ChaseUtility.utility(o, s, p) > ChaseUtility.utility(pick, s, p)) pick = o;
        }
        return pick;
    }

    static Situation flee(double v, int due, double edge, double drop) {
        return new Situation(2.5, v, v, due, ChaseUtility.CRIT_FROM, 12, true, 0, edge, drop, 0, INF, 0, 0, 0, 1, Footwork.CRIT_MULT, 0, 10,
                drop == INF ? 10 : Math.max(0, drop - 3) / 7);
    }

    // MELEEBID1228
    @Test
    void aShieldCannotRefundTheChaseAfterAMiss() {
        var s = new Situation(2.99, .216, 0, 12, 0, 12, true, 0, INF, INF, 0, INF, 0, 0, 0, 1, Footwork.CRIT_MULT, 0, 10, 10);
        var miss = ChaseUtility.terms(Option.GROUND, s, P);
        assertEquals(0, miss.m());
        assertTrue(miss.l() > 0);
        var blocked = new ChaseUtility.Prepared(s, P, 1, 0, 0, 0, .5, 0, null);
        assertEquals(miss.u(), blocked.strike(Option.GROUND, s.due(), null, 0));
    }

    @Test
    void nextReplyIncludesTheFirstWholeTickAndTheFarEdgeOfTheBody() {
        var t = new Fix().target();
        t.swingInterval = 12.5f;
        t.swingAgo = 2;
        t.viewDelay = 0;
        assertEquals(11, Exchange.answer(t, 11));
        assertEquals(23, Exchange.answer(t, 12));
        assertEquals(23, Exchange.answer(t, 23));
        assertEquals(36, Exchange.answer(t, 24));
        t.mainHandClass = "spear";
        assertFalse(Exchange.reaches(t, 1));
        assertTrue(Exchange.reaches(t, 1.5));
        assertFalse(Exchange.reaches(t, 5));
    }

    @Test
    void knockGapGrowsWithStrengthAndSprintAddsMost() {
        var scene = flee(0.216, 0, INF, INF);
        var ground = ChaseUtility.project(scene, Option.GROUND, 0, 2.5);
        var run = ChaseUtility.project(scene, Option.SPRINT, 0, 2.5);
        double plain = ground.extra(), sprint = run.extra();
        assertTrue(plain > 1.5 && plain < 3.5, "plain " + plain);
        assertTrue(sprint > plain + 1, "sprint " + sprint + " plain " + plain);
        assertTrue(ground.landTick() > 0 && ground.landTick() == run.landTick());
        assertTrue(run.landX() > ground.landX());
        assertEquals(0, run.landY());
        var cliff = ChaseUtility.project(flee(0.216, 0, 3, 6), Option.SPRINT, 0, 2.5);
        assertEquals(-6, cliff.landY());
        assertTrue(cliff.landTick() > run.landTick());
        var wall = new Situation(2.5, 0, 0, 0, 0, 12, true, 0, INF, INF, 0, 0.2, 0, 1, 0, 1, Footwork.CRIT_MULT, 0, 10, 10);
        assertEquals(0.2, ChaseUtility.project(wall, Option.SPRINT, 0, 2.5).landX());
        assertTrue(ChaseUtility.utility(Option.CRIT, wall, P) > ChaseUtility.utility(Option.SPRINT, wall, P));
    }

    @Test
    void fleeingOnFlatGroundPrefersCrit() {
        Situation s = flee(0.216, 8, INF, INF);
        assertTrue(ChaseUtility.utility(Option.CRIT, s, P) > ChaseUtility.utility(Option.SPRINT, s, P));
        assertTrue(ChaseUtility.utility(Option.GROUND, s, P) > ChaseUtility.utility(Option.SPRINT, s, P), "least knockback toward the flee direction wins at equal damage");
        assertTrue(best(s, P, true, true, true) == Option.CRIT);
    }

    @Test
    void edgeBehindTurnsKnockbackIntoBonus() {
        Situation s = flee(0.216, 8, 3.0, INF);
        assertEquals(0, ChaseUtility.terms(Option.SPRINT,
                new Situation(2.5, 0, 0, 7, 0, 12, true, 0, 3, INF, 8, INF, 0, 0, 0, 1, Footwork.CRIT_MULT, 0, 10, 10), P).b());
        assertTrue(ChaseUtility.terms(Option.SPRINT,
                new Situation(2.5, 0, 0, 8, 0, 12, true, 0, 3, INF, 8, INF, 0, 0, 0, 1, Footwork.CRIT_MULT, 0, 10, 10), P).b() > 0);
        assertTrue(ChaseUtility.utility(Option.SPRINT, s, P) > ChaseUtility.utility(Option.CRIT, s, P));
        assertFalse(best(s, P, true, true, true) == Option.CRIT);
        // 落差小（摔伤 1）：推下去不值几下，跳劈的 1.5 倍又占上风
        assertTrue(best(flee(0.216, 8, 3.0, 4), P, true, true, true) == Option.CRIT);
        // 不能疾跑时没有疾跑一击可比
        assertTrue(best(s, P, false, true, true) == Option.CRIT);
    }

    @Test
    void approachingTargetCostsLessThanFleeing() {
        var incoming = new Situation(2.5, -0.216, 0.216, 0, 0, 12, true, 0, INF, INF, 0, INF, 0, 1, 0, 1, Footwork.CRIT_MULT, 0, 10, 10);
        assertTrue(ChaseUtility.utility(Option.SPRINT, incoming, P) > ChaseUtility.utility(Option.CRIT, incoming, P));
        var recovering = new Situation(2.5, -0.216, 0.216, 0, 0, 12, true, 0, INF, INF, 0, INF, 14, 1, 0, 1, Footwork.CRIT_MULT, 0, 10, 10);
        assertTrue(ChaseUtility.utility(Option.SPRINT, recovering, P) < ChaseUtility.utility(Option.CRIT, recovering, P));
        Situation away = flee(0.216, 8, INF, INF), toward = new Situation(2.5, -0.216, 0, 8, ChaseUtility.CRIT_FROM, 12, true, 0, INF, INF, 0, INF, 0, 0, 0, 1, Footwork.CRIT_MULT, 0, 10, 10);
        assertTrue(ChaseUtility.utility(Option.SPRINT, toward, P) > ChaseUtility.utility(Option.SPRINT, away, P));
        assertEquals(1 - 8 / 12.0, ChaseUtility.utility(Option.SPRINT, toward, P), 1e-9, "closing fast: knockback gap recovered within the cooldown");
    }

    /** 挨一刀抵我打中几下：势均力敌时就是伤害之比，谁快死了谁那一刀更贵 */
    @Test
    void aBlowCostsMoreToWhoeverIsCloserToDying() {
        var f = new Fix();
        var s = f.snap;
        var t = f.target();
        t.mainHandClass = "sword";
        s.inv.bestMeleeDmg = 8;
        s.blowWorth = NeedValue::beaten;
        s.self.hp = 20;
        double hit = Exchange.hit(s, t, 1), even = t.blowAgainst(s.self) / hit;
        assertEquals(even, Exchange.danger(s, t, hit), .05);
        s.self.hp = 6;
        assertTrue(Exchange.danger(s, t, hit) > 2 * even);
        s.foeEhp = 6;
        assertEquals(even, Exchange.danger(s, t, hit), .2);
        s.self.hp = 20;
        assertTrue(Exchange.danger(s, t, hit) < even / 2);
        t.mainHandClass = "bow";
        assertEquals(0, Exchange.danger(s, t, hit));
    }

    /** 残血时宁可少打一点也不多挨：同一个局面，满血去暴击，快死了改把他打远 */
    @Test
    void nearDeathTheKnockbackIsWorthMoreThanTheCrit() {
        for (double counter : new double[]{.3, 3}) {
            var s = new Situation(2.5, -0.216, 0.216, 0, 0, 12, true, 0, INF, INF, 0, INF, 0, counter, 3, 1, Footwork.CRIT_MULT, 0, 10, 10);
            assertEquals(counter > 1, ChaseUtility.utility(Option.SPRINT, s, P) > ChaseUtility.utility(Option.CRIT, s, P), "counter " + counter);
        }
    }

    @Test
    void outOfReachAtStrikeIsInfeasible() {
        // 冷却已好、对手比兵快 0.2：跳劈要等暴击窗口，出手时已出触及
        Situation s = new Situation(2.9, 0.28, 0.08, 0, ChaseUtility.CRIT_FROM, 12, true, 0, INF, INF, 0, INF, 0, 0, 0, 1, Footwork.CRIT_MULT, 0, 10, 10);
        int tau = ChaseUtility.CRIT_FROM;
        assertEquals(-(40 - 12) / 12.0 - tau / 12.0, ChaseUtility.utility(Option.CRIT, s, P), 1e-9, "no hit, the gap still has to be chased");
        assertFalse(best(s, P, true, true, true) == Option.CRIT);
    }

    @Test
    void chaseWeightScalesTheCost() {
        Situation s = flee(0.216, 8, INF, INF);
        double light = ChaseUtility.utility(Option.SPRINT, s, new Params(0.1, 40)), heavy = ChaseUtility.utility(Option.SPRINT, s, new Params(2, 40));
        assertTrue(light > heavy);
    }

    @Test
    void aBodyAlreadyFallingDoesNotPayForAnotherJump() {
        var s = new io.github.noncontextual.playerecho.brain.core.Snapshot().self;
        s.onGround = false;
        s.vel = new io.github.noncontextual.playerecho.brain.core.Vec3(0, -0.2, 0);
        s.fallDistance = 0.3;
        assertEquals(0, ChaseUtility.fallIn(s, 0));
        assertEquals(ChaseUtility.CRIT_FROM, ChaseUtility.fallIn(s, 12), "这次下落等不到冷却好，要重新起跳");
        s.onGround = true;
        s.fallDistance = 0;
        assertEquals(ChaseUtility.CRIT_FROM, ChaseUtility.fallIn(s, 0));
    }
}
