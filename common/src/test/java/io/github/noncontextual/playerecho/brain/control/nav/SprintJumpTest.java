package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.core.MoveGuard;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SprintJumpTest {
    /** 平地（y &lt; 0 全是方块），沿 +z 跳 */
    private static final MoveGuard.World FLAT = new MoveGuard.World() {
        @Override
        public void boxes(double x0, double y0, double z0, double x1, double y1, double z1, List<double[]> out) {
            for (int x = (int) Math.floor(x0); x <= (int) Math.floor(x1); x++)
                for (int z = (int) Math.floor(z0); z <= (int) Math.floor(z1); z++)
                    if (y0 <= 0 && y1 >= -1) out.add(new double[]{x, -1, z, x + 1, 0, z + 1});
        }

        @Override
        public double bottom() {
            return -64;
        }
    };

    /** 和输入层的后果检查同一套原版运动学（MoveGuard.simulate）对一遍：同一速度起跳，落地 tick 末的水平距离一致 */
    @Test
    void leapMatchesMoveGuard() {
        for (double v : new double[]{0, 0.1, SprintJump.RUN_V, 0.2848}) {
            MoveGuard.Body b = new MoveGuard.Body(0.5, 0, 0.5, 0, 0, v, true, 0, 0f, true);
            MoveGuard.Outcome o = MoveGuard.simulate(FLAT, b, new MoveGuard.Keys(1, 0, true, true, false), true, 3);
            assertEquals(SprintJump.leap(v, 0)[1], o.end().z() - 0.5, 1e-6, "v=" + v);
        }
    }

    /** 四处原来的手写数：平地疾跑跳约 3.6、连跳一跳约 4.3（12 tick）、落低 1 格约 4.9 */
    @Test
    void distances() {
        assertEquals(3.63, SprintJump.STEADY, 0.01);
        assertEquals(4.27, SprintJump.CHAIN, 0.01);
        assertEquals(12, SprintJump.CHAIN_TICKS);
        assertEquals(4.9, SprintJump.CHAIN_DOWN1, 0.05);
        assertEquals(0.2806, SprintJump.RUN, 1e-3);
    }

    /** 平地疾跑起跳（不垫跳）过不了 4 格：碰撞箱前沿最远到起跳边外 0.15 + 3.34 + 0.3 */
    @Test
    void steadyTakeoffCannotClearFour() {
        assertTrue(SprintJump.plan(-SprintJump.OVER, SprintJump.RUN_V, 4) < 0 || SprintJump.leap(SprintJump.RUN_V, 0)[0] + 0.3 + SprintJump.OVER < 4);
        assertTrue(SprintJump.leap(SprintJump.RUN_V, 0)[0] + MoveGuard.HALF + SprintJump.OVER < 4);
    }

    /**
     * 闭环（照 SprintJump.leap 的运动学当世界）：从离起跳边 d0 格处起步（静止或疾跑稳态），每个着地 tick 按 gap4 决定；
     * 跳了就看落地碰撞时碰撞箱前沿过没过对岸边。不许掉进坑；8 格以上的助跑全部要过，4–8 格允许作废（相位不对时停在坑边）
     */
    @Test
    void closedLoopFourGap() {
        int aborts = 0, n = 0;
        for (double v0 : new double[]{0, 0.1, SprintJump.RUN_V}) {
            for (int k = 0; k <= 800; k++) {
                double d0 = 4 + k * 0.01;
                String r = episode(d0, v0);
                n++;
                assertNotEquals("fell", r, "d0=" + d0 + " v0=" + v0);
                if (d0 >= 8) assertEquals("ok", r, "d0=" + d0 + " v0=" + v0);
                if (r.equals("abort")) aborts++;
            }
        }
        assertTrue(aborts < n * 0.1, "aborts " + aborts + " / " + n);
    }

    /** 退回去重新起步的点：不超过可用助跑、站着起步前后 0.1 格内都能过；4 格助跑（离边最远 4.6）也有这样的点 */
    @Test
    void startFromIsSafe() {
        for (double maxD = 4.6; maxD <= 9.6; maxD += 0.5) {
            double r = SprintJump.startFrom(maxD);
            assertFalse(Double.isNaN(r), "maxD=" + maxD);
            assertTrue(r <= maxD + 1e-9, "r=" + r + " maxD=" + maxD);
            for (int k = -10; k <= 10; k++) assertTrue(SprintJump.crosses(r + k * 0.01, 0), "start " + (r + k * 0.01));
        }
    }

    private static String episode(double d, double v) {
        double ground = MoveGuard.SPRINT_MUL * 0.1 * 0.98, friction = MoveGuard.SLIP * MoveGuard.DRAG_XZ;
        for (int i = 0; i < 300; i++) {
            SprintJump.Act a = SprintJump.gap4(d, v, true);
            if (a == SprintJump.Act.ABORT) return "abort";
            if (a == SprintJump.Act.JUMP) {
                double[] j = SprintJump.leap(v, 0);
                if (j[0] + MoveGuard.HALF - d >= 4) return "ok";
                d -= j[1];
                v = j[2];
                if (d < -MoveGuard.HALF) return "fell";
                continue;
            }
            double u = v + ground;
            d -= u;
            v = u * friction;
            if (d < -MoveGuard.HALF) return "fell";
        }
        return "stuck";
    }

    /** BF1127 G2：原有能跳的格（同高 / 低 1 格、助跑 ≥ 坑宽 − 1）物理上仍过得去；高 1 格 1 格坑原地就行；高 1 格 3 格坑要接近稳态助跑 */
    @Test
    void reachTable() {
        StringBuilder sb = new StringBuilder();
        for (int dy = 1; dy >= -1; dy--) for (int k = 1; k <= 3; k++) for (int r = 0; r <= 3; r++) {
            double m = SprintJump.reach(r, k, dy);
            sb.append(String.format(java.util.Locale.ROOT, "dy=%+d k=%d r=%d margin=%.2f%n", dy, k, r, m));
            if (dy <= 0 && r >= k - 1) assertTrue(m >= 0, "existing cell dy=" + dy + " k=" + k + " r=" + r + " margin " + m);
        }
        System.out.print(sb);
        assertTrue(SprintJump.reach(0, 1, 1) >= 0);
        assertTrue(SprintJump.reach(0, 3, 1) < 0);
    }

    /** BF1127 G2：落到高 1 格时只在下落段算落地（原来第 2 tick 就判落地） */
    @Test
    void leapUpLandsOnTheWayDown() {
        double[] up = SprintJump.leap(SprintJump.RUN_V, -1), flat = SprintJump.leap(SprintJump.RUN_V, 0);
        assertTrue(up[3] > 4 && up[3] < flat[3], "ticks up " + up[3] + " flat " + flat[3]);
    }
}
