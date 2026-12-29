package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** UTIL1211 第 3 步：打 / 回血 / 避险 / 补给按期望血量差排；命令不和打比，只让位给保命 */
class NeedRankTest {
    private static double[] arr(double fight, double heal, double avoid, double supply) {
        double[] a = new double[Need.values().length];
        java.util.Arrays.fill(a, Double.NEGATIVE_INFINITY);
        a[Need.FIGHT.ordinal()] = fight;
        a[Need.HEAL.ordinal()] = heal;
        a[Need.AVOID.ordinal()] = avoid;
        a[Need.SUPPLY.ordinal()] = supply;
        return a;
    }

    @Test
    void tagScoreLessTheValueDeficit() {
        double[] u = arr(0.7, 0.9, 0.4, 0.75);
        double[] v = new double[Need.values().length];
        java.util.Arrays.fill(v, Double.NaN);
        v[Need.FIGHT.ordinal()] = 6;
        v[Need.HEAL.ordinal()] = -4;
        v[Need.AVOID.ordinal()] = -2;
        v[Need.SUPPLY.ordinal()] = -14;
        NeedLayer.rank(v, 0, u);
        assertEquals(0.7, u[Need.FIGHT.ordinal()], 1e-9);
        assertEquals(0.9 - 10 / NeedLayer.VALUE_SCALE, u[Need.HEAL.ordinal()], 1e-9);
        assertEquals(0.4 - 8 / NeedLayer.VALUE_SCALE, u[Need.AVOID.ordinal()], 1e-9);
        assertEquals(0.75 - 20 / NeedLayer.VALUE_SCALE, u[Need.SUPPLY.ordinal()], 1e-9);
    }

    @Test
    void unvaluedOrIneligibleNeedsKeepTheirTagScore() {
        double[] u = arr(0.7, 0.9, Double.NEGATIVE_INFINITY, 0.1);
        double[] v = new double[Need.values().length];
        java.util.Arrays.fill(v, Double.NaN);
        v[Need.FIGHT.ordinal()] = 6;
        v[Need.AVOID.ordinal()] = 1;
        NeedLayer.rank(v, 0, u);
        assertEquals(0.7, u[Need.FIGHT.ordinal()], 1e-9);
        assertEquals(0.9, u[Need.HEAL.ordinal()], 1e-9);
    }

    @Test
    void aCommandGivesUpTheFightButNotTheLife() {
        double[] v = new double[Need.values().length];
        java.util.Arrays.fill(v, Double.NaN);
        v[Need.FIGHT.ordinal()] = -30;
        v[Need.SUPPLY.ordinal()] = -40;
        double[] fighting = arr(0.55, Double.NEGATIVE_INFINITY, 0.55, Double.NEGATIVE_INFINITY);
        fighting[Need.COMMAND.ordinal()] = 1;
        double[] dying = fighting.clone();
        v[Need.AVOID.ordinal()] = -35;
        NeedLayer.rank(v, 0, fighting);
        assertEquals(1, fighting[Need.COMMAND.ordinal()], 1e-9);
        v[Need.AVOID.ordinal()] = -10;
        NeedLayer.rank(v, 0, dying);
        assertEquals(1 - 20 / NeedLayer.VALUE_SCALE, dying[Need.COMMAND.ordinal()], 1e-9);
    }
}
