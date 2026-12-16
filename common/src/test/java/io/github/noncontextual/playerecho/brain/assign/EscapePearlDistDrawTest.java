package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/** AC-PE-5①：escape.pearlDist 在 GaitDraw 那条流的最后抽（0.7.9 追加），已有习惯逐项不变，抽值 U[24, 34]（作者录像） */
class EscapePearlDistDrawTest {
    @Test
    void appendedLastLeavesEarlierDrawsUnchanged() {
        var legacy = ContentRegistry.get().unit("null", null);
        JsonObject without = legacy.habitTree().deepCopy();
        without.remove("escape");
        int n = 2000;
        double sum = 0;
        for (int seed = 0; seed < n; seed++) {
            var with = GaitDraw.draw(new HabitDraw.Result(legacy.withHabits(legacy.habitTree()), Map.of(), Map.of()), Rng.seeded(seed));
            var base = GaitDraw.draw(new HabitDraw.Result(legacy.withHabits(without), Map.of(), Map.of()), Rng.seeded(seed));
            Map<String, Double> rest = new TreeMap<>(with.drawn());
            double d = rest.remove("escape.pearlDist");
            // 0.7.9 同批在它后面又追加了 escape.windLunge、windLunge.*（AC-WL-2），位置随 escape 节点去留而变，不比较
            Map<String, Double> baseRest = new TreeMap<>(base.drawn());
            rest.keySet().removeIf(k -> k.startsWith("escape.") || k.startsWith("windLunge.") || k.startsWith("edgeSneak.") || k.startsWith("bridgeRun.") || k.startsWith("spearFall.") || k.startsWith("retreatHp.") || k.equals("keepRange.flipMid") || k.startsWith("airEat.") || k.startsWith("chainDive.") || k.startsWith("maceDef.") || k.startsWith("drift.") || k.startsWith("bridgeLadder.") || k.startsWith("compose.") || k.startsWith("shield.rhythm.") || k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
            baseRest.keySet().removeIf(k -> k.startsWith("escape.") || k.startsWith("windLunge.") || k.startsWith("edgeSneak.") || k.startsWith("bridgeRun.") || k.startsWith("spearFall.") || k.startsWith("retreatHp.") || k.equals("keepRange.flipMid") || k.startsWith("airEat.") || k.startsWith("chainDive.") || k.startsWith("maceDef.") || k.startsWith("drift.") || k.startsWith("bridgeLadder.") || k.startsWith("compose.") || k.startsWith("shield.rhythm.") || k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
            assertEquals(baseRest, rest, "seed " + seed);
            assertEquals(laterOnly(base.labels()), laterOnly(with.labels()));
            assertTrue(d >= 24 && d <= 34, "pearlDist " + d);
            assertEquals(d, with.profile().num("escape.pearlDist", -1), 1e-12);
            sum += d;
        }
        assertEquals(29, sum / n, 0.25, "mean of escape.pearlDist");
    }

    /** AC-WL-2：escape.windLunge 与 windLunge.* 排在 escape.pearlDist 之后，此前的习惯（含 pearlDist）逐项不变 */
    @Test
    void windLungeHabitsAppendedLast() {
        var legacy = ContentRegistry.get().unit("null", null);
        JsonObject without = legacy.habitTree().deepCopy();
        without.remove("windLunge");
        without.getAsJsonObject("escape").getAsJsonObject("draw").remove("windLunge");
        for (int seed = 0; seed < 2000; seed++) {
            var with = GaitDraw.draw(new HabitDraw.Result(legacy.withHabits(legacy.habitTree()), Map.of(), Map.of()), Rng.seeded(seed));
            var base = GaitDraw.draw(new HabitDraw.Result(legacy.withHabits(without), Map.of(), Map.of()), Rng.seeded(seed));
            Map<String, Double> rest = new TreeMap<>(with.drawn());
            rest.keySet().removeIf(k -> (k.startsWith("escape.") && !k.equals("escape.pearlDist")) || k.startsWith("windLunge.") || k.startsWith("edgeSneak.") || k.startsWith("bridgeRun.") || k.startsWith("spearFall.") || k.startsWith("retreatHp.") || k.equals("keepRange.flipMid") || k.startsWith("airEat.") || k.startsWith("chainDive.") || k.startsWith("maceDef.") || k.startsWith("drift.") || k.startsWith("bridgeLadder.") || k.startsWith("compose.") || k.startsWith("shield.rhythm.") || k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
            Map<String, Double> baseRest = new TreeMap<>(base.drawn());
            baseRest.keySet().removeIf(k -> (k.startsWith("escape.") && !k.equals("escape.pearlDist")) || k.startsWith("windLunge.") || k.startsWith("edgeSneak.") || k.startsWith("bridgeRun.") || k.startsWith("spearFall.") || k.startsWith("retreatHp.") || k.equals("keepRange.flipMid") || k.startsWith("airEat.") || k.startsWith("chainDive.") || k.startsWith("maceDef.") || k.startsWith("drift.") || k.startsWith("bridgeLadder.") || k.startsWith("compose.") || k.startsWith("shield.rhythm.") || k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
            assertEquals(baseRest, rest, "seed " + seed);
            double e = with.drawn().get("windLunge.entry"), sa = with.drawn().get("windLunge.spearAt");
            assertTrue(e >= 0 && e <= 1 && sa >= 5 && sa <= 13);
        }
    }

    /** AC-SF-5⑥：spearFall.mainU / loyalty / heightHabit 排在 GaitDraw 最后（bridgeRun 之后），此前的习惯逐项不变 */
    @Test
    void spearFallHabitsAppendedLast() {
        var legacy = ContentRegistry.get().unit("null", null);
        JsonObject without = legacy.habitTree().deepCopy();
        without.getAsJsonObject("spearFall").remove("draw");
        for (int seed = 0; seed < 2000; seed++) {
            var with = GaitDraw.draw(new HabitDraw.Result(legacy.withHabits(legacy.habitTree()), Map.of(), Map.of()), Rng.seeded(seed));
            var base = GaitDraw.draw(new HabitDraw.Result(legacy.withHabits(without), Map.of(), Map.of()), Rng.seeded(seed));
            Map<String, Double> rest = new TreeMap<>(with.drawn());
            double u = rest.remove("spearFall.mainU"), l = rest.remove("spearFall.loyalty"), hh = rest.remove("spearFall.heightHabit");
            // 0.7.9 part 4 同批在它后面又追加了 retreatHp、keepRange.flipMid（B3），位置随 spearFall 节点去留而变，不比较
            Map<String, Double> baseRest = new TreeMap<>(base.drawn());
            for (Map<String, Double> m : List.of(rest, baseRest)) m.keySet().removeIf(k -> k.startsWith("retreatHp.") || k.equals("keepRange.flipMid") || k.startsWith("airEat.") || k.startsWith("chainDive.") || k.startsWith("maceDef.") || k.startsWith("drift.") || k.startsWith("bridgeLadder.") || k.startsWith("compose.") || k.startsWith("shield.rhythm.") || k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
            assertEquals(baseRest, rest, "seed " + seed);
            assertEquals(laterOnly(base.labels()), laterOnly(with.labels()));
            assertTrue(u >= 0 && u < 1 && l > 0 && l < 1 && hh > 0);
        }
    }

    /** AC-PA-1：retreatHp、keepRange.flipMid 排在 GaitDraw 最后（spearFall 之后），此前的习惯逐项不变；中位 = 原来的 8 / 14 / 14 */
    @Test
    void paramAudit1029GaitHabitsAppendedLast() {
        var legacy = ContentRegistry.get().unit("null", null);
        JsonObject without = legacy.habitTree().deepCopy();
        without.getAsJsonObject("retreatHp").remove("draw");
        without.getAsJsonObject("keepRange").remove("draw");
        double[][] v = new double[3][2000];
        for (int seed = 0; seed < 2000; seed++) {
            var with = GaitDraw.draw(new HabitDraw.Result(legacy.withHabits(legacy.habitTree()), Map.of(), Map.of()), Rng.seeded(seed));
            var base = GaitDraw.draw(new HabitDraw.Result(legacy.withHabits(without), Map.of(), Map.of()), Rng.seeded(seed));
            Map<String, Double> rest = new TreeMap<>(with.drawn());
            v[0][seed] = rest.remove("retreatHp.enter");
            v[1][seed] = rest.remove("retreatHp.exit");
            v[2][seed] = rest.remove("keepRange.flipMid");
            // airEat（0.8.0 part 5）排在它们后面，去掉前面的抽签时会挪位，不比较
            Map<String, Double> baseRest = new TreeMap<>(base.drawn());
            rest.remove("airEat.glide");
            baseRest.remove("airEat.glide");
            rest.remove("chainDive.directH");
            baseRest.remove("chainDive.directH");
            for (Map<String, Double> m : List.of(rest, baseRest)) m.keySet().removeIf(k -> k.startsWith("maceDef.") || k.startsWith("drift.") || k.startsWith("bridgeLadder.") || k.startsWith("compose.") || k.startsWith("shield.rhythm.") || k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
            assertEquals(baseRest, rest, "seed " + seed);
            assertTrue(v[1][seed] > v[0][seed]);
            assertEquals(v[0][seed], with.profile().num("retreatHp.enter", -1), 1e-12);
        }
        double[] med = {8, 14, 14}, sd = {1, 1, 2};
        for (int i = 0; i < 3; i++) {
            double[] a = v[i].clone();
            java.util.Arrays.sort(a);
            assertEquals(med[i], a[1000], 0.1 * sd[i], "median " + i);
        }
    }

    /** 末尾追加的节点（edgeSneak、bridgeRun，0.7.9）在去掉前面节点时抽签会挪位，比较时只看它们之前的类别习惯 */
    private static Map<String, String> laterOnly(Map<String, String> l) {
        Map<String, String> m = new java.util.TreeMap<>(l);
        m.keySet().removeIf(k -> k.startsWith("edgeSneak.") || k.startsWith("bridgeRun.") || k.startsWith("spearFall.") || k.startsWith("retreatHp.") || k.equals("keepRange.flipMid") || k.startsWith("airEat.") || k.startsWith("chainDive.") || k.startsWith("maceDef.") || k.startsWith("drift.") || k.startsWith("bridgeLadder.") || k.startsWith("compose.") || k.startsWith("shield.rhythm.") || k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
        return m;
    }
}
