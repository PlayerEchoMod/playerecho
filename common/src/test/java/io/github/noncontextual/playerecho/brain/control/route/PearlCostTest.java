package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** design/pearl_cost_1210.md：珍珠「留作脱身」随存量递增、跟首领系数调高后的平地临界距离 */
class PearlCostTest {
    static final Vec3 FROM = new Vec3(0.5, 64, 0.5);

    static RouteContext ctx(Situation purpose, int pearls, double weight, double tier) {
        Map<Stock.Item, Integer> n = MeansTest.full();
        n.put(Stock.Item.PEARL, pearls);
        RouteContext c = MeansTest.ctx(FROM, FROM, n, false);
        c.situation = purpose;
        c.keepFollow = c.keepChase = weight;
        c.tiers = new RouteContext.Tiers(3, 3, tier, 3, 3, 3);
        return c;
    }

    /** 平地上珍珠直接扔到 d 格外的目标（落点 = 目标）比疾跑过去 U 更高的最小 d；100 格内都不赢为 +∞ */
    static double breakEven(Situation purpose, int pearls, double weight, double tier) {
        for (int d = 4; d <= 100; d++) {
            RouteContext c = ctx(purpose, pearls, weight, tier);
            c.goal = FROM.add(new Vec3(d, 0, 0));
            Features f = new Pearl().estimate(Candidate.of(MeansKind.PEARL, c.goal, "land", d), c);
            if (!f.feasible()) continue;
            double walk = Primitives.time(Primitives.Prim.SPRINT, d, c);
            if (f.T() + f.R() + f.keep() < walk) return d;
        }
        return Double.POSITIVE_INFINITY;
    }

    @Test
    void keepIsTheMarginalValueOfThePearlTimesThePurposeWeight() {
        Tuning t = Tuning.get();
        for (Situation s : new Situation[] {Situation.CHASE, Situation.FOLLOW}) {
            double last = 0;
            for (int n = 64; n >= 1; n--) {
                RouteContext c = ctx(s, n, Double.NaN, 3);
                double k = t.keep(c, 1);
                assertEquals(t.keepPearl() * t.weight(c) * io.github.noncontextual.playerecho.brain.core.ItemValue.marginal(
                        io.github.noncontextual.playerecho.brain.core.ItemIds.PEARL, n - 1), k, 1e-9, s + " at " + n + ": the shared marginal value, nothing else");
                assertTrue(k >= last, s + " keep at " + n + " pearls " + k + " < " + last);
                last = k;
            }
            assertTrue(t.keep(ctx(s, 7, Double.NaN, 3), 1) > 1.5 * t.keep(ctx(s, 16, Double.NaN, 3), 1), s + ": 7 left is dearer than 16 left");
        }
        assertEquals(0, t.keep(ctx(Situation.DISENGAGE, 1, Double.NaN, 3), 1), 1e-12, "disengage keeps nothing back, whatever the stock");
        assertTrue(t.keep(ctx(Situation.FOLLOW, 16, 3.5, 3), 1) > t.keep(ctx(Situation.FOLLOW, 16, 1.8, 3), 1), "the drawn follow weight scales the cost");
        assertEquals(RouteParams.keepWeight(Situation.CHASE), RouteParams.keepWeight(Situation.FOLLOW) / 2, 1e-12, "wind charges keep their own 0.5 / 1 table");
        assertTrue(t.weight(ctx(Situation.FOLLOW, 16, Double.NaN, 3)) > t.weight(ctx(Situation.CHASE, 16, Double.NaN, 3)));
    }

    /** 每兵抽的系数区间不交叠：任何一名兵都是 跟首领 > 追敌 > 脱身 */
    @Test
    void drawnWeightsKeepFollowAboveChase() {
        var h = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().skill("routeScore").json.getAsJsonObject("habits");
        double followLo = h.getAsJsonObject("keepFollow").get("lo").getAsDouble(), chaseHi = h.getAsJsonObject("keepChase").get("hi").getAsDouble();
        assertTrue(followLo > chaseHi, "follow lo " + followLo + " > chase hi " + chaseHi);
        assertTrue(h.getAsJsonObject("keepChase").get("lo").getAsDouble() > 0);
    }

    @Test
    void twoPearlsCostTheirOwnScarcity() {
        Tuning t = Tuning.get();
        RouteContext c = ctx(Situation.FOLLOW, 5, Double.NaN, 3);
        RouteContext after = ctx(Situation.FOLLOW, 4, Double.NaN, 3);
        assertEquals(t.keep(c, 1) + t.keep(after, 1), t.keep(c, 2), 1e-9);
    }

    /** 珍珠扔到 d 格外的平地落点（落点 = 目标）的 T + R + keep：走路用时（含绕路）超过它珍珠才赢 */
    static double pearlCost(Situation purpose, int pearls, double d) {
        RouteContext c = ctx(purpose, pearls, Double.NaN, 3);
        c.goal = FROM.add(new Vec3(d, 0, 0));
        Features f = new Pearl().estimate(Candidate.of(MeansKind.PEARL, c.goal, "land", d), c);
        assertTrue(f.feasible(), "a pearl reaches " + d);
        return f.T() + f.R() + f.keep();
    }

    @Test
    void followThrowsOnlyFarOrRoundaboutAndChaseStillThrows() {
        StringBuilder table = new StringBuilder("purpose  pearls  flat break-even (blocks)  walk/straight needed at 48 blocks\n");
        double straight48 = Primitives.time(Primitives.Prim.SPRINT, 48, ctx(Situation.FOLLOW, 16, Double.NaN, 3));
        for (Situation s : new Situation[] {Situation.FOLLOW, Situation.CHASE})
            for (int n : new int[] {48, 16, 7, 3})
                table.append(String.format("%-8s %6d  %6s  %.2f%n", s, n, breakEven(s, n, Double.NaN, 3), pearlCost(s, n, 48) / straight48));
        System.out.print(table);
        // 跟首领：Wraith 主包 16 颗时平地 45 格内不扔（12-10 录像出手中位 27 格）；剩得越少要绕得越多才扔
        assertTrue(breakEven(Situation.FOLLOW, 16, Double.NaN, 3) >= 45, table.toString());
        assertTrue(pearlCost(Situation.FOLLOW, 7, 48) > pearlCost(Situation.FOLLOW, 16, 48), table.toString());
        assertTrue(pearlCost(Situation.FOLLOW, 16, 48) < 1.5 * straight48, "a 1.5x roundabout still earns a follow pearl: " + table);
        // 追敌：16 颗时临界距离与改前同量级（改前 keep 15 / 颗，29 格），剩 7 颗仍在 40 格内会扔
        assertTrue(breakEven(Situation.CHASE, 16, Double.NaN, 3) <= 32, table.toString());
        assertTrue(breakEven(Situation.CHASE, 7, Double.NaN, 3) <= 40, table.toString());
    }
}
