package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 收翅直落（作者 11-14 录像）：判「现在换」的那一刻，按原版下落推演确实落在落点上；高度上限按血量；往上飞时不换 */
class DiveCutTest {
    private static final DiveCut.Support FLOOR = new DiveCut.Support("test", java.util.List.of(new DiveCut.Top(-100, 100, -100, 100, 64)));
    /** 无碰撞、无输入的原版下落参照：先按本 tick 速度移动，再更新下一 tick 的速度；不调用 DiveCut 的预测 helper。 */
    private static double[] land(Vec3 pos, Vec3 vel, Vec3 goal) {
        double x = pos.x() + vel.x() * DiveCut.DIVE_LEAD, y = pos.y() + vel.y() * DiveCut.DIVE_LEAD, z = pos.z() + vel.z() * DiveCut.DIVE_LEAD;
        double vx = vel.x(), vy = vel.y(), vz = vel.z();
        for (int t = 0; t < 80 && y > goal.y(); t++) {
            x += vx; y += vy; z += vz;
            vx *= 0.91; vz *= 0.91; vy = (vy - 0.08) * 0.98;
        }
        return new double[]{x, z};
    }

    /** 从静止下落，首 tick 只前进 1 格、没有竖直位移；第 2 tick 才降 0.0784 格。 */
    @Test
    void dropFromZeroVerticalSpeedCannotLandBeforeItsSecondMove() {
        assertEquals(1.91, DiveCut.dropDrift(1, 0, 0.01), 1e-12);
    }

    /** 手算：首 tick 降 0.2；第 2 tick 再降 0.2744；第 3 tick 再降 0.347312。 */
    @Test
    void dropDriftCountsHorizontalMotionUntilTheActualLandingTick() {
        assertEquals(1, DiveCut.dropDrift(1, -0.2, 0.2), 1e-12);
        assertEquals(1.91, DiveCut.dropDrift(1, -0.2, 0.24), 1e-12);
        assertEquals(2.7381, DiveCut.dropDrift(1, -0.2, 0.5), 1e-12);
        assertEquals(0, DiveCut.dropDrift(1, -0.2, 0), 1e-12);
    }

    /** fallTo 的逐 tick 与落脚区同一推演（11-17 GameTest 对账：掉落救援 33/33 次落点误差 0.00 格） */
    @Test
    void fallToMatchesZoneLanding() {
        Vec3 pos = new Vec3(0, 65.2, 0), vel = new Vec3(0.5, -0.2, 0), goal = new Vec3(0, 64, 0);
        double[] f = DiveCut.fallTo(pos, vel, goal.y(), 0);
        Vec3 z = DiveCut.zoneDrop(pos, vel, goal, 20, 3, false).land();
        assertEquals(z.x(), f[0], 1e-9);
        assertEquals(4, (int) f[2]);
    }

    @Test
    void whenItCutsTheDropLandsOnTheSite() {
        Vec3 goal = new Vec3(0, 64, 0);
        int cuts = 0;
        for (double above = 1; above <= 9; above += 0.5)
            for (double back = 0; back <= 12; back += 0.25)
                for (double hv : new double[]{0.3, 0.6, 0.9}) {
                    Vec3 pos = new Vec3(-back, 64 + above, 0), vel = new Vec3(hv, -0.6, 0);
                    if (!DiveCut.cut(pos, vel, goal, 20, 3, FLOOR)) continue;
                    cuts++;
                    double[] l = land(pos, vel, goal);
                    assertTrue(Math.hypot(l[0] - goal.x(), l[1] - goal.z()) <= DiveCut.DIVE_XZ + 1e-9, "cut at above " + above + " back " + back + " hv " + hv + " lands at " + l[0]);
                }
        assertTrue(cuts > 0, "some approach states must cut");
    }

    /** 落脚区的落点不加 DIVE_LEAD（假人换甲当 tick 就不滑翔）：高 1.2、速度 (0.5, −0.2) 先移动再衰减，第 4 tick 落地，水平 0.5 + 0.455 + 0.414 + 0.377 */
    @Test
    void zoneLandingIsAPlainFreeFall() {
        Vec3 l = DiveCut.zoneDrop(new Vec3(0, 65.2, 0), new Vec3(0.5, -0.2, 0), new Vec3(0, 64, 0), 20, 3, false).land();
        assertNotNull(l);
        assertEquals(1.746, l.x(), 0.002);
        assertEquals(64, l.y(), 1e-9);
        assertNull(DiveCut.zoneDrop(new Vec3(0, 65.2, 0), new Vec3(1.4, 0.3, 0), new Vec3(0, 64, 0), 20, 3, false), "rising: no landing");
    }

    @Test
    void heightLimitFollowsHealthAndRisingNeverCuts() {
        Vec3 goal = new Vec3(0, 64, 0);
        // 正上方 7 格、几乎不动：血满换，血少（只许 3 格）不换
        Vec3 pos = new Vec3(0, 71, 0), vel = new Vec3(0.01, -0.5, 0);
        assertTrue(DiveCut.cut(pos, vel, goal, 20, 3, FLOOR));
        assertFalse(DiveCut.cut(pos, vel, goal, 10, 3, FLOOR));
        assertFalse(DiveCut.cut(pos, new Vec3(0.01, 0.3, 0), goal, 20, 3, FLOOR), "rising: keep gliding");
        assertFalse(DiveCut.cut(new Vec3(0, 75, 0), vel, goal, 20, 3, FLOOR), "above DIVE_MAX");
    }
}
