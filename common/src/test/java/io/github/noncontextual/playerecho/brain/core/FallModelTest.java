package io.github.noncontextual.playerecho.brain.core;

import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 跳下规则（docs/NAVIGATION.md §3.4）：伤害公式、10% 线、紧急例外、落水、不致死 */
class FallModelTest {
    static final FallModel.JumpRule RULE = new FallModel.JumpRule(0.10, 6, 2);
    /** NULL kit：全身下界合金保护 IV（4 × 4 = 16 点）+ 靴子摔落保护 IV（12 点）= 28 点，封顶 20 */
    static final FallModel KIT = new FallModel(3, 1, 28, 0);

    private static boolean ok(FallModel m, double k, double hp, boolean emergency, boolean totem) {
        return RULE.allowed(m.damage(k), hp, emergency, totem);
    }

    @Test
    void fourBlocksAtFullHealthAllowed() {
        assertEquals(1, FallModel.BARE.damage(4), 1e-12);
        assertTrue(ok(FallModel.BARE, 4, 20, false, false), "伤害 1 = 5%");
    }

    @Test
    void sixBlocksDeniedNormallyAllowedInEmergency() {
        assertEquals(3, FallModel.BARE.damage(6), 1e-12);
        assertFalse(ok(FallModel.BARE, 6, 20, false, false), "伤害 3 = 15%");
        assertTrue(ok(FallModel.BARE, 6, 20, true, false), "紧急：落地后 17 ≥ 6");
        // 5 格 = 2 点 = 10%，不是 < 10%
        assertFalse(ok(FallModel.BARE, 5, 20, false, false));
    }

    @Test
    void lethalNeverTaken() {
        assertEquals(22, FallModel.BARE.damage(25), 1e-12);
        assertFalse(ok(FallModel.BARE, 25, 20, true, true));
        assertFalse(ok(FallModel.BARE, 25, 20, true, false));
        // 紧急：落地后要留 6（图腾 2）
        assertTrue(ok(FallModel.BARE, 17, 20, true, false));
        assertFalse(ok(FallModel.BARE, 18, 20, true, false));
        assertTrue(ok(FallModel.BARE, 21, 20, true, true));
        assertFalse(ok(FallModel.BARE, 22, 20, true, true));
    }

    @Test
    void waterAndSoftLandings() {
        assertEquals(0, FallModel.BARE.damage(60, FallModel.Landing.NONE));
        assertTrue(RULE.allowed(FallModel.BARE.damage(60, FallModel.Landing.NONE), 20, false, false));
        // 干草 × 0.2：floor((20 − 3) × 0.2) = 3
        assertEquals(3, FallModel.BARE.damage(20, new FallModel.Landing(1, 0.2)), 1e-12);
        // 床：下落距离减半，10 格按 5 格算
        assertEquals(2, FallModel.BARE.damage(10, new FallModel.Landing(0.5, 1)), 1e-12);
    }

    @Test
    void armorEnchantmentsAndResistance() {
        // 摔落不吃护甲值，只吃保护类附魔：6 格 3 点，kit 下 × 0.2 = 0.6；没穿甲 3
        assertEquals(0.6, KIT.damage(6), 1e-6);
        assertEquals(3, FallModel.BARE.damage(6), 1e-12);
        // 只穿摔落保护 IV 靴子：12 点 → × 0.52
        assertEquals(3 * 0.52, new FallModel(3, 1, 12, 0).damage(6), 1e-6);
        // 抗性提升 I：× 0.8，再乘附魔
        assertEquals(3 * 0.8, new FallModel(3, 1, 0, 1).damage(6), 1e-6);
        // 跳下上限（20 血）：没穿甲 4 格（5 格 2 点不是 < 2）；kit 13 格：13 格 10 × (1 − 0.8f) 按原版 float 算是 1.9999999 < 2，14 格 2.2
        assertEquals(4, FallModel.BARE.maxDistance(RULE.budget(20, false, false), 64));
        assertEquals(13, KIT.maxDistance(RULE.budget(20, false, false), 64));
        // 属性：safe_fall_distance 4、fall_damage_multiplier 0.5
        assertEquals(1, new FallModel(4, 0.5, 0, 0).damage(7), 1e-12);
    }

    /** 落点是水：任何高度都走（maxFallWater 内） */
    @Test
    void searchTakesDropIntoWater() {
        NavParams p = new NavParams(2000, 200, 4000, 16, 32, 1.5, 3, 64, 64, 60, 100, 60, 6, 32, 4, 10, 2.0, 2.0, 20, 2.0, 40, 20);
        BlockGrid g = new BlockGrid() {
            @Override
            public int cell(int x, int y, int z) {
                if (x <= 0) return y < 20 ? Cell.SOLID : Cell.OPEN;
                if (y == -1 && x == 1) return Cell.WATER;
                return y < -1 ? Cell.SOLID : Cell.OPEN;
            }

            @Override
            public int breakTicks(int x, int y, int z) {
                return NO_BREAK;
            }

            @Override
            public boolean hasBlocks() {
                return false;
            }
        };
        PathSearch s = new PathSearch(g, p, 0, 20, 0, new PathSearch.Goal(1, -1, 0, 0), false);
        while (s.status() == PathSearch.Status.RUNNING) s.step(1000);
        assertEquals(PathSearch.Status.FOUND, s.status(), "21 格高落水");
        assertTrue(s.path().steps().stream().anyMatch(st -> st.kind() == Moves.Kind.DESCEND));
    }
}
