package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 落点推演（design/fall_rescue.md §1）：一直推到落地 / 世界底部，落地 tick 与原版逐 tick 下落一致，着地高度二分到 0.01 格内 */
class VoidPredictFallTest {
    /** 身体碰撞箱（半宽 0.3、高 1.8）沿位移扫过的体积 */
    private static double[] box(Vec3 from, Vec3 step) {
        return new double[]{Math.min(from.x(), from.x() + step.x()) - 0.3, Math.max(from.x(), from.x() + step.x()) + 0.3,
                Math.min(from.y(), from.y() + step.y()), Math.max(from.y(), from.y() + step.y()) + 1.8,
                Math.min(from.z(), from.z() + step.z()) - 0.3, Math.max(from.z(), from.z() + step.z()) + 0.3};
    }

    /** y &lt; 0 整片是地面 */
    private static boolean floor(Vec3 from, Vec3 step) {
        return box(from, step)[2] < 0;
    }

    /** 地面 y &lt; 0 只在 x &lt; 0 那一半；x ∈ [1, 2) 有一堵从 −200 到 200 的墙 */
    private static boolean wall(Vec3 from, Vec3 step) {
        double[] b = box(from, step);
        return b[0] < 0 && b[2] < 0 || b[1] > 1 && b[0] < 2;
    }

    @Test
    void landsAfterTheVanillaTickCountForEveryHeight() {
        for (double h : new double[]{1.25, 10, 64, 127, 200}) {
            VoidPredict.Fall f = VoidPredict.fall(new Vec3(0.5, h, 0.5), Vec3.ZERO, -64, VoidPredictFallTest::floor);
            assertNotNull(f, "h " + h);
            assertFalse(f.isVoid(), "h " + h);
            assertEquals(Ballistics.ticksToLand(h, 0), f.ticks(), "h " + h);
            assertEquals(0, f.at().y(), 0.02, "landing height for h " + h);
        }
    }

    @Test
    void beyondSixtyFourBlocksIsStillALanding() {
        // 原探针往下 64 格的射线：130 格的落差是 NaN（录像 15_22_21 前 45 tick 什么都不做）
        VoidPredict.Fall f = VoidPredict.fall(new Vec3(0.5, 130, 0.5), new Vec3(0.45, 0.1, 0), -64, VoidPredictFallTest::floor);
        assertNotNull(f);
        assertFalse(f.isVoid());
        assertEquals(Ballistics.ticksToLand(130, 0.1), f.ticks());
        assertEquals(0, f.at().y(), 0.02);
    }

    @Test
    void brushingAWallKeepsFalling() {
        // 贴着墙往墙里漂：原版把撞墙的水平分量清零、照样往下掉；原推演在这里当成落地（−1），贴着平台侧面掉进虚空的判不出
        VoidPredict.Fall f = VoidPredict.fall(new Vec3(0.65, 20, 0.5), new Vec3(0.3, 0, 0), -10, VoidPredictFallTest::wall);
        assertNotNull(f);
        assertTrue(f.isVoid(), "fell along the wall into the void: " + f);
        assertEquals(f.ticks(), VoidPredict.ticks(new Vec3(0.65, 20, 0.5), new Vec3(0.3, 0, 0), -10, VoidPredictFallTest::wall));
    }

    @Test
    void voidWhenNothingBelow() {
        VoidPredict.Fall f = VoidPredict.fall(new Vec3(0.5, 10, 0.5), Vec3.ZERO, -20, (a, b) -> false);
        assertNotNull(f);
        assertTrue(f.isVoid());
        assertEquals(Ballistics.ticksToLand(30, 0), f.ticks());
    }
}
