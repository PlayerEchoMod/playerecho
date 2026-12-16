package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 难度预设（design/ux_package_design.md §1，AC-UX-1.1 / 1.4 / 1.5） */
class DifficultyTest {
    @AfterEach
    void reset() {
        Difficulty.set(Difficulty.DEFAULT);
    }

    private static HabitDraw.Result draw(long seed) {
        ContentRegistry reg = ContentRegistry.get();
        return HabitDraw.draw(reg.unit("null", null), Rng.seeded(seed), TierDistribution.skillSpec(reg), seed);
    }

    /** AC-UX-1.1：老兵恒等（同一对象）；200 个种子的 tier.* 与显式设老兵前后逐项相同；档 3 比例 0.10 ± 0.05 */
    @Test
    void ac_ux_1_1_veteranIdentity() {
        JsonObject pyr = new JsonObject();
        pyr.addProperty("1", 0.55);
        pyr.addProperty("2", 0.35);
        pyr.addProperty("3", 0.10);
        assertSame(pyr, Difficulty.apply(pyr, Difficulty.Preset.VETERAN));
        int t3 = 0, n = 200;
        for (long seed = 0; seed < n; seed++) {
            Map<String, Double> before = draw(seed).drawn();
            Difficulty.set(Difficulty.Preset.VETERAN);
            Map<String, Double> after = draw(seed).drawn();
            assertEquals(before, after, "seed " + seed);
            if (after.get("tier.base") >= 3) t3++;
        }
        System.out.printf("AC-UX-1.1 veteran tier-3 share %d/%d%n", t3, n);
        assertEquals(0.10, t3 / (double) n, 0.05);
    }

    /** AC-UX-1.4：recruit 底子档 3 = 0；ace 底子档 1 = 0；任何预设底子档 0 = 0（n = 2,000 / 预设） */
    @Test
    void ac_ux_1_4_presetBounds() {
        for (Difficulty.Preset p : Difficulty.Preset.values()) {
            Difficulty.set(p);
            int[] c = new int[4];
            for (long seed = 0; seed < 2000; seed++) c[(int) (double) draw(seed).drawn().get("tier.base")]++;
            System.out.printf("AC-UX-1.4 %s base tiers 0/1/2/3 = %d/%d/%d/%d%n", p.id, c[0], c[1], c[2], c[3]);
            assertEquals(0, c[0], p.id + " tier 0");
            if (p == Difficulty.Preset.RECRUIT) assertEquals(0, c[3]);
            if (p == Difficulty.Preset.ACE) assertEquals(0, c[1]);
        }
    }

    /** G7（作者 11-04）：完全体底子全档 3；每个 tier.* 原子 ≥ 2 且不被抖动往下拉（同种子下 ≥ 王牌预设的同键档位）；其他预设的抽签不受影响（王牌前后逐项相同） */
    @Test
    void perfectPresetAllTopTierNoDownJitter() {
        for (long seed = 0; seed < 200; seed++) {
            Difficulty.set(Difficulty.Preset.ACE);
            Map<String, Double> ace = draw(seed).drawn();
            Difficulty.set(Difficulty.Preset.PERFECT);
            Map<String, Double> perfect = draw(seed).drawn();
            Difficulty.set(Difficulty.Preset.ACE);
            assertEquals(ace, draw(seed).drawn(), "ace unchanged after perfect, seed " + seed);
            assertEquals(3.0, perfect.get("tier.base"), "perfect base, seed " + seed);
            for (var e : perfect.entrySet()) {
                if (!e.getKey().startsWith("tier.") || e.getKey().equals("tier.base")) continue;
                assertTrue(e.getValue() >= 2, e.getKey() + " = " + e.getValue() + " seed " + seed);
                assertTrue(e.getValue() >= ace.getOrDefault(e.getKey(), 0.0), e.getKey() + " below ace, seed " + seed);
            }
        }
        Difficulty.set(Difficulty.DEFAULT);
    }

    /** AC-UX-1.5：mace 原型 {.35, .45, .20} 在 elite 下 = {.122, .494, .384} */
    @Test
    void ac_ux_1_5_archetypeShift() {
        double[] r = Difficulty.effective(new double[]{0.35, 0.45, 0.20}, Difficulty.Preset.ELITE);
        assertEquals(0.122, r[0], 0.001);
        assertEquals(0.494, r[1], 0.001);
        assertEquals(0.384, r[2], 0.001);
    }

    /** 单档金字塔（锤兵 {3: 1}）在新兵下全 0 时保留原表 */
    @Test
    void singleTierPyramidKept() {
        JsonObject pyr = new JsonObject();
        pyr.addProperty("3", 1.0);
        assertSame(pyr, Difficulty.apply(pyr, Difficulty.Preset.RECRUIT));
    }
}
