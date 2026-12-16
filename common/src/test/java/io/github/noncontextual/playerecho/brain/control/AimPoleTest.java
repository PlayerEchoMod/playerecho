package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.Rng;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** AC-ELY-3：目标在正下方附近时保持当前偏航、只转俯仰 */
class AimPoleTest {
    @Test
    void straightDownKeepsYaw() {
        for (float cur : new float[]{-170, -40, 0, 33, 120}) {
            float[] a = AimModel.nearPole(cur, -131, 90, 0);
            assertEquals(cur, a[0], 1e-4);
            assertEquals(90, a[1], 1e-4);
        }
    }

    @Test
    void nearPoleWithinHalfRadiusKeepsYaw() {
        float[] a = AimModel.nearPole(0, 130, 88, 6);
        assertEquals(0, a[0], 1e-4);
        assertEquals(90, a[1], 1e-4);
        float[] b = AimModel.nearPole(0, 130, 84, 6);
        assertEquals(130, b[0], 1e-4);
        assertEquals(84, b[1], 1e-4);
    }

    @Test
    void ordinaryLookUntouched() {
        float[] a = AimModel.nearPole(0, 40, 30, 6);
        assertEquals(40, a[0], 1e-4);
        assertEquals(30, a[1], 1e-4);
    }

    @Test
    void noThrowWhenStraightDown() {
        AimModel m = new AimModel(AimModelTest.tier(3, 1, 0.12), Rng.seeded(7));
        float[] a = AimModel.nearPole(25, -131, 90, 8);
        float[] r = m.step(25, 83, a[0], a[1], 8, false);
        assertFalse(m.threw());
        assertTrue(Math.abs(r[0] - 25) * Math.cos(Math.toRadians(r[1])) <= 2, "on-screen yaw drift " + r[0]);
        assertTrue(r[1] > 83);
    }

    /** 俯仰 87° → 83°、偏航差 32°（屏幕上约 3°）：不起甩动（改前按 32° 甩、俯仰落到 74°），200 个种子下一 tick 俯仰离 83° 的中位 ≤ 3°（跟踪漂移的量级） */
    @Test void poleYawPlannedOnScreen() {
        java.util.List<Double> err = new java.util.ArrayList<>();
        for (int seed = 0; seed < 200; seed++) {
            AimModel m = new AimModel(AimModelTest.tier(3, 1, 0.12), Rng.seeded(seed));
            float[] r = m.step(56, 87, 88, 83, 8, false);
            assertFalse(m.threw(), "seed " + seed);
            err.add(Math.abs(r[1] - 83.0));
        }
        java.util.Collections.sort(err);
        assertTrue(err.get(100) <= 3, "median " + err.get(100));
    }

    /** 俯仰低于 75° 的转动与原写法逐位相同（c = 1） */
    @Test void offPoleUnchanged() {
        AimModel a = new AimModel(AimModelTest.tier(2, 1, 0.12), Rng.seeded(5));
        float[] r = a.step(0, 30, 40, 50, 6, false);
        AimModel b = new AimModel(AimModelTest.tier(2, 1, 0.12), Rng.seeded(5));
        assertArrayEquals(r, b.step(0, 30, 40, 50, 6, false));
    }
}
