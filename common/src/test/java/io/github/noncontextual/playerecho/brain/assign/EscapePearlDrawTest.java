package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/** AC-PE-1：escapePearl.use 在 GaitDraw 那条流的最后抽（0.7.8 追加），已有习惯逐项不变 */
class EscapePearlDrawTest {
    @Test
    void appendedLastLeavesEarlierDrawsUnchanged() {
        var legacy = ContentRegistry.get().unit("null", null);
        JsonObject without = legacy.habitTree().deepCopy();
        without.remove("escapePearl");
        int zero = 0, n = 2000;
        for (int seed = 0; seed < n; seed++) {
            var with = GaitDraw.draw(new HabitDraw.Result(legacy.withHabits(legacy.habitTree()), Map.of(), Map.of()), Rng.seeded(seed));
            var base = GaitDraw.draw(new HabitDraw.Result(legacy.withHabits(without), Map.of(), Map.of()), Rng.seeded(seed));
            Map<String, Double> rest = new TreeMap<>(with.drawn());
            double use = rest.remove("escapePearl.use");
            // 0.7.9 起后面还追加了 escape.pearlDist（AC-PE-5），它在流里的位置随 escapePearl 去留而变，不比较
            Map<String, Double> baseRest = new TreeMap<>(base.drawn());
            rest.keySet().removeIf(k -> k.startsWith("escape.") || k.startsWith("windLunge.") || k.startsWith("edgeSneak.") || k.startsWith("bridgeRun.") || k.startsWith("spearFall.") || k.startsWith("retreatHp.") || k.equals("keepRange.flipMid") || k.startsWith("airEat.") || k.startsWith("chainDive.") || k.startsWith("maceDef.") || k.startsWith("drift.") || k.startsWith("bridgeLadder.") || k.startsWith("compose.") || k.startsWith("shield.rhythm.") || k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
            baseRest.keySet().removeIf(k -> k.startsWith("escape.") || k.startsWith("windLunge.") || k.startsWith("edgeSneak.") || k.startsWith("bridgeRun.") || k.startsWith("spearFall.") || k.startsWith("retreatHp.") || k.equals("keepRange.flipMid") || k.startsWith("airEat.") || k.startsWith("chainDive.") || k.startsWith("maceDef.") || k.startsWith("drift.") || k.startsWith("bridgeLadder.") || k.startsWith("compose.") || k.startsWith("shield.rhythm.") || k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
            assertEquals(baseRest, rest, "seed " + seed);
            assertEquals(laterOnly(base.labels()), laterOnly(with.labels()));
            assertTrue(use >= 0 && use <= 1);
            if (use == 0) zero++;
        }
        assertEquals(0.3, zero / (double) n, 0.025, "p0 of escapePearl.use");
    }

    /** 末尾追加的节点（edgeSneak、bridgeRun，0.7.9）在去掉前面节点时抽签会挪位，比较时只看它们之前的类别习惯 */
    private static Map<String, String> laterOnly(Map<String, String> l) {
        Map<String, String> m = new java.util.TreeMap<>(l);
        m.keySet().removeIf(k -> k.startsWith("edgeSneak.") || k.startsWith("bridgeRun.") || k.startsWith("spearFall.") || k.startsWith("retreatHp.") || k.equals("keepRange.flipMid") || k.startsWith("airEat.") || k.startsWith("chainDive.") || k.startsWith("maceDef.") || k.startsWith("drift.") || k.startsWith("bridgeLadder.") || k.startsWith("compose.") || k.startsWith("shield.rhythm.") || k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
        return m;
    }
}
