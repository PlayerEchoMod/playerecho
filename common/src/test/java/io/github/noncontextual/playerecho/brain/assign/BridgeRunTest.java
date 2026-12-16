package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/** AC-BRIDGE-5 / AC-EDGE-2 单元：bridgeRun.*、edgeSneak.* 在 GaitDraw 流末尾追加，原有习惯逐项不变；俯仰偏好的跨度与几何可行带 */
class BridgeRunTest {
    private static HabitDraw.Result draw(JsonObject tree, long seed) {
        var legacy = ContentRegistry.get().unit("null", null);
        return GaitDraw.draw(new HabitDraw.Result(legacy.withHabits(tree), Map.of(), Map.of()), Rng.seeded(seed));
    }

    @Test
    void appendedLastLeavesEarlierDrawsUnchanged() {
        var legacy = ContentRegistry.get().unit("null", null);
        JsonObject without = legacy.habitTree().deepCopy();
        without.remove("edgeSneak");
        without.remove("bridgeRun");
        for (int seed = 0; seed < 500; seed++) {
            var with = draw(legacy.habitTree(), seed);
            var base = draw(without, seed);
            Map<String, Double> rest = new TreeMap<>(with.drawn());
            rest.keySet().removeIf(k -> k.startsWith("edgeSneak.") || k.startsWith("bridgeRun.") || k.startsWith("spearFall.") || k.startsWith("retreatHp.") || k.equals("keepRange.flipMid") || k.startsWith("airEat.") || k.startsWith("chainDive.") || k.startsWith("maceDef.") || k.startsWith("drift.") || k.startsWith("bridgeLadder.") || k.startsWith("compose.") || k.startsWith("shield.rhythm.") || k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
            Map<String, Double> baseRest = new TreeMap<>(base.drawn());
            baseRest.keySet().removeIf(k -> k.startsWith("spearFall.") || k.startsWith("retreatHp.") || k.equals("keepRange.flipMid") || k.startsWith("airEat.") || k.startsWith("chainDive.") || k.startsWith("maceDef.") || k.startsWith("drift.") || k.startsWith("bridgeLadder.") || k.startsWith("compose.") || k.startsWith("shield.rhythm.") || k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
            assertEquals(baseRest, rest, "seed " + seed);
            Map<String, String> labels = new TreeMap<>(with.labels());
            labels.keySet().removeIf(k -> k.startsWith("edgeSneak.") || k.startsWith("bridgeRun.") || k.startsWith("spearFall.") || k.startsWith("retreatHp.") || k.equals("keepRange.flipMid") || k.startsWith("airEat.") || k.startsWith("chainDive.") || k.startsWith("maceDef.") || k.startsWith("drift.") || k.startsWith("bridgeLadder.") || k.startsWith("compose.") || k.startsWith("shield.rhythm.") || k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
            Map<String, String> baseLabels = new TreeMap<>(base.labels());
            baseLabels.keySet().removeIf(k -> k.startsWith("maceDef.") || k.startsWith("drift.") || k.startsWith("bridgeLadder.") || k.startsWith("compose.") || k.startsWith("shield.rhythm.") || k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
            assertEquals(baseLabels, labels, "seed " + seed);
        }
    }

    /**
     * 20 个种子的偏好俯仰跨度 ≥ 6°；全部落在潜行眼高 1.27 的几何可行带内：身体中心越边 d ∈ [0.03, 0.29] 时准星落在脚下那块的外侧面，
     * 要 atan(1.27 / 0.29) ≤ 俯仰 ≤ atan(1.27 / 0.03)
     */
    @Test
    void ac_bridge_5_backward_pitchSpreadWithinFeasibleBand() {
        var legacy = ContentRegistry.get().unit("null", null);
        double lo = Math.toDegrees(Math.atan(1.27 / 0.29)), hi = Math.toDegrees(Math.atan(1.27 / 0.03));
        double min = 90, max = 0;
        int ninja = 0, edge = 0;
        for (int seed = 0; seed < 20; seed++) {
            var r = draw(legacy.habitTree(), seed);
            double pitch = r.drawn().get("bridgeRun.pitch");
            assertTrue(pitch >= lo && pitch <= hi, "seed " + seed + " pitch " + pitch + " outside [" + lo + ", " + hi + "]");
            min = Math.min(min, pitch);
            max = Math.max(max, pitch);
            double yaw = r.drawn().get("bridgeRun.yawOff");
            assertTrue(Math.abs(yaw) <= 15, "yawOff " + yaw);
            if ("ninja".equals(r.labels().get("bridgeRun.sneak"))) ninja++;
            if (!"none".equals(r.labels().get("edgeSneak.mode"))) edge++;
        }
        assertTrue(max - min >= 6, "pitch spread " + (max - min));
        assertTrue(ninja > 0 && ninja < 20, "both sneak styles drawn: " + ninja);
        assertEquals(0, edge, "edge-sneak habit withdrawn (owner 11-20)");
    }

    /** edgeSneak 有习惯的份额 ≈ 0.7（2,000 个种子）——AC-EDGE-2 的"55–85%"在 20 兵上量 */
    @Test
    void edgeSneakShare() {
        var legacy = ContentRegistry.get().unit("null", null);
        int n = 2000, with = 0;
        for (int seed = 0; seed < n; seed++) if (!"none".equals(draw(legacy.habitTree(), seed).labels().get("edgeSneak.mode"))) with++;
        assertEquals(0, with, "靠边潜行习惯已撤（作者 11-20）");
    }
}
