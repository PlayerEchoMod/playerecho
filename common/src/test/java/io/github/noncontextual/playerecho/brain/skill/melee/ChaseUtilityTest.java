package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.skill.melee.ChaseUtility.Option;
import io.github.noncontextual.playerecho.brain.skill.melee.ChaseUtility.Params;
import io.github.noncontextual.playerecho.brain.skill.melee.ChaseUtility.Situation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** design/chase_utility.md §3、§7 U */
class ChaseUtilityTest {
    static final double INF = Double.POSITIVE_INFINITY;
    static final Params P = new Params(1, 40, 3);

    static Situation flee(double v, int due, double edge, double drop) {
        return new Situation(2.5, v, v, due, 12, true, 0, edge, drop);
    }

    @Test
    void knockGapGrowsWithStrengthAndSprintAddsMost() {
        double plain = ChaseUtility.knockGap(0.216, true, 0, 0.4), sprint = ChaseUtility.knockGap(0.216, true, 0, 0.4, 0.5);
        assertTrue(plain > 1.5 && plain < 3.5, "plain " + plain);
        assertTrue(sprint > plain + 1, "sprint " + sprint + " plain " + plain);
        assertEquals(0, ChaseUtility.knockGap(0.216, true, 0), 1e-9);
    }

    @Test
    void fleeingOnFlatGroundPrefersCrit() {
        Situation s = flee(0.216, 8, INF, INF);
        assertTrue(ChaseUtility.utility(Option.CRIT, s, P) > ChaseUtility.utility(Option.SPRINT, s, P));
        assertTrue(ChaseUtility.utility(Option.GROUND, s, P) > ChaseUtility.utility(Option.SPRINT, s, P), "least knockback toward the flee direction wins at equal damage");
        assertTrue(ChaseUtility.best(s, P, true, true, true) == Option.CRIT);
    }

    @Test
    void edgeBehindTurnsKnockbackIntoBonus() {
        Situation s = flee(0.216, 8, 3.0, INF);
        assertTrue(ChaseUtility.utility(Option.SPRINT, s, P) > ChaseUtility.utility(Option.CRIT, s, P));
        assertFalse(ChaseUtility.best(s, P, true, true, true) == Option.CRIT);
        // 落差小（摔伤 1）：推下去不值几下，跳劈的 1.5 倍又占上风
        assertTrue(ChaseUtility.best(flee(0.216, 8, 3.0, 4), P, true, true, true) == Option.CRIT);
        // 不能疾跑时没有疾跑一击可比
        assertTrue(ChaseUtility.best(s, P, false, true, true) == Option.CRIT);
    }

    @Test
    void approachingTargetCostsLessThanFleeing() {
        Situation away = flee(0.216, 8, INF, INF), toward = new Situation(2.5, -0.216, 0, 8, 12, true, 0, INF, INF);
        assertTrue(ChaseUtility.utility(Option.SPRINT, toward, P) > ChaseUtility.utility(Option.SPRINT, away, P));
        assertEquals(1 - 8 / 12.0, ChaseUtility.utility(Option.SPRINT, toward, P), 1e-9, "closing fast: knockback gap recovered within the cooldown");
    }

    @Test
    void outOfReachAtStrikeIsInfeasible() {
        // 冷却已好、对手比兵快 0.2：跳劈要等暴击窗口，出手时已出触及
        Situation s = new Situation(2.9, 0.28, 0.08, 0, 12, true, 0, INF, INF);
        int tau = ChaseUtility.CRIT_FROM;
        assertEquals(-(40 - 12) / 12.0 - tau / 12.0, ChaseUtility.utility(Option.CRIT, s, P), 1e-9, "no hit, the gap still has to be chased");
        assertFalse(ChaseUtility.best(s, P, true, true, true) == Option.CRIT);
    }

    @Test
    void chaseWeightScalesTheCost() {
        Situation s = flee(0.216, 8, INF, INF);
        double light = ChaseUtility.utility(Option.SPRINT, s, new Params(0.1, 40, 3)), heavy = ChaseUtility.utility(Option.SPRINT, s, new Params(2, 40, 3));
        assertTrue(light > heavy);
    }
}
