package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 原版挖掘速度（A，11-08）：数值同 docs/research/dig_1108.md §1.3 的表（1.21.11 PlayerEntity.getBlockBreakingSpeed + calcBlockBreakingDelta） */
class BreakSpeedTest {
    private static int ticks(double tool, int eff, double hardness, boolean harvest) {
        return BreakSpeed.ticks(BreakSpeed.delta(tool, eff, -1, -1, 1, false, 0.2, true, hardness, harvest));
    }

    @Test
    void webHoldCountsStartOnceAndPreservesUnbreakable() {
        assertEquals(1, BreakSpeed.holdTicks(1));
        assertEquals(9, BreakSpeed.holdTicks(1.0 / 8));
        assertEquals(41, BreakSpeed.holdTicks(1.0 / 40));
        assertEquals(BlockGrid.NO_BREAK, BreakSpeed.holdTicks(0));
    }

    @Test
    void pickaxesThroughStone() {
        assertEquals(2, ticks(9, 5, 1.5, true), "netherite efficiency V / stone");
        assertEquals(3, ticks(9, 5, 3, true), "netherite efficiency V / end stone");
        assertEquals(8, ticks(6, 0, 1.5, true), "iron pickaxe / stone");
        assertEquals(23, ticks(2, 0, 1.5, true), "wooden pickaxe / stone");
    }

    @Test
    void bareHandsStayExpensive() {
        assertEquals(150, ticks(1, 0, 1.5, false), "fist / stone (needs a pickaxe: ÷ 100)");
        assertEquals(5000, ticks(1, 0, 50, false), "fist / obsidian");
        assertEquals(60, ticks(1, 0, 2, true), "fist / planks (no tool required)");
        assertEquals(15, ticks(1, 0, 0.5, true), "fist / dirt");
        // 效率只在工具倍率 > 1 时加（徒手带效率书没用）
        assertEquals(150, ticks(1, 5, 1.5, false));
    }

    @Test
    void effectsAndPose() {
        // 急迫 II（amplifier 1）× 1.4；挖掘疲劳 I × 0.3
        assertEquals(BreakSpeed.ticks(1.4 * 6 / 1.5 / 30), BreakSpeed.ticks(BreakSpeed.delta(6, 0, 1, -1, 1, false, 0.2, true, 1.5, true)));
        assertEquals(25, BreakSpeed.ticks(BreakSpeed.delta(6, 0, -1, 0, 1, false, 0.2, true, 1.5, true)));
        // 脚不着地 ÷ 5、眼睛在水里 × 0.2：好镐挖石头 2 → 33 tick（35 × 0.04 / 1.5 / 30）；只是腾空 7 tick
        assertEquals(33, BreakSpeed.ticks(BreakSpeed.delta(9, 5, -1, -1, 1, true, 0.2, false, 1.5, true)));
        assertEquals(7, BreakSpeed.ticks(BreakSpeed.delta(9, 5, -1, -1, 1, false, 0.2, false, 1.5, true)));
    }

    @Test
    void instantAndUnbreakable() {
        assertEquals(1, BreakSpeed.ticks(BreakSpeed.delta(1, 0, -1, -1, 1, false, 0.2, true, 0, false)));
        assertEquals(BlockGrid.NO_BREAK, BreakSpeed.ticks(BreakSpeed.delta(9, 5, -1, -1, 1, false, 0.2, true, -1, true)));
    }

    /** 所有挖方块的路共用的"先把对的工具拿到手"（MiningChoice.waitForTool）：背包里有更快的才等，等满 3 × 取物 + 20 tick 不再等 */
    @Test
    void waitForTheFasterToolOnlyUpToTheLimit() {
        assertEquals(26, MiningChoice.waitLimit(2));
        assertTrue(MiningChoice.waitForTool(true, 0, 2));
        assertTrue(MiningChoice.waitForTool(true, 26, 2));
        assertFalse(MiningChoice.waitForTool(true, 27, 2));
        assertFalse(MiningChoice.waitForTool(false, 0, 2));
    }
}
