package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** AC-IDLE-11：按键前的身体扫掠检查 */
class BodySweepTest {
    static final int CACTUS = Cell.SOLID | Cell.AVOID;

    @Test
    void noHazardNearbyKeepsKeys() {
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        g.set(20, 0, 20, CACTUS);
        Random r = new Random(1);
        for (int i = 0; i < 2000; i++) {
            double x = r.nextDouble() * 8, z = r.nextDouble() * 8;
            int f = r.nextInt(3) - 1, s = r.nextInt(3) - 1;
            int k = BodySweep.filter(g, x, 0, z, (r.nextDouble() - 0.5) * 0.5, (r.nextDouble() - 0.5) * 0.5, r.nextFloat() * 360 - 180,
                    r.nextBoolean(), 1, f, s);
            assertEquals(BodySweep.pack(f, s), k);
        }
    }

    /** AC-MAGMA-1（N26）：站在岩浆块上按 W 往旁边的石头走：脚下已压着的那块不算擦进危险格，键照按（改前每组键都碰到它，选了不按，兵蹲着不走） */
    @Test
    void walkingOffTheMagmaUnderfootKeepsTheKeys() {
        int magma = Cell.SOLID | Cell.AVOID;
        PathSearchTest.Grid g = new PathSearchTest.Grid().set(0, -1, 0, magma);
        assertEquals(BodySweep.pack(1, 0), BodySweep.filter(g, 0.5, 0, 0.5, 0, 0, 0, false, 1, 1, 0), "W toward +z stone");
        assertEquals(BodySweep.pack(1, 0), BodySweep.filter(g, 0.5, 0, 0.5, 0, 0, 90, true, 1, 1, 0), "sprint toward -x stone");
        PathSearchTest.Grid two = new PathSearchTest.Grid().set(0, -1, 0, magma).set(0, -1, 2, magma);
        assertEquals(0, BodySweep.overlaps(two, 0.5, 0, 0.5, 0, 0, 0, 1, false, 1, 0, 0), "standing still on it");
        assertNotEquals(BodySweep.pack(1, 0), BodySweep.filter(two, 0.5, 0, 1.6, 0, 0.2, 0, true, 1, 1, 0),
                "another magma block ahead (not the one underfoot at the start) still counts");
    }

    @Test
    void sprintCuttingPastACactusIsReplaced() {
        // 仙人掌在 (1, 0, 1)；兵在 (0.5, 0, 0.35)，疾跑速度沿 +z 偏 +x 30°（朝 yaw = −30° 按 W）：停止轨迹会擦进仙人掌那一格
        PathSearchTest.Grid g = new PathSearchTest.Grid().set(1, 0, 1, CACTUS);
        float yaw = -30;
        double rad = Math.toRadians(yaw), vx = -Math.sin(rad) * 0.15, vz = Math.cos(rad) * 0.15;
        assertTrue(BodySweep.overlaps(g, 0.5, 0, 0.35, vx, vz, -Math.sin(rad), Math.cos(rad), true, 1, 1, 0) > 0);
        int k = BodySweep.filter(g, 0.5, 0, 0.35, vx, vz, yaw, true, 1, 1, 0);
        assertNotEquals(BodySweep.pack(1, 0), k);
        assertEquals(0, BodySweep.overlaps(g, 0.5, 0, 0.35, vx, vz, -Math.sin(rad), Math.cos(rad), true, 1, BodySweep.forward(k), BodySweep.strafe(k)));
    }

    @Test
    void picksASafeComboWheneverOneExists() {
        Random r = new Random(7);
        int safeExists = 0;
        for (int i = 0; i < 10000; i++) {
            PathSearchTest.Grid g = new PathSearchTest.Grid();
            for (int n = 0; n < 4; n++) g.set(r.nextInt(5) - 2, r.nextInt(3) - 1, r.nextInt(5) - 2, CACTUS);
            double x = r.nextDouble(), z = r.nextDouble(), vx = (r.nextDouble() - 0.5) * 0.4, vz = (r.nextDouble() - 0.5) * 0.4;
            float yaw = r.nextFloat() * 360 - 180;
            boolean sprint = r.nextBoolean();
            int f = r.nextInt(3) - 1, s = r.nextInt(3) - 1;
            double rad = Math.toRadians(yaw), fx = -Math.sin(rad), fz = Math.cos(rad);
            boolean any = false;
            for (int a = -1; a <= 1 && !any; a++) for (int b = -1; b <= 1 && !any; b++) any = BodySweep.overlaps(g, x, 0, z, vx, vz, fx, fz, sprint, 1, a, b) == 0;
            if (!any) continue;
            safeExists++;
            int k = BodySweep.filter(g, x, 0, z, vx, vz, yaw, sprint, 1, f, s);
            assertEquals(0, BodySweep.overlaps(g, x, 0, z, vx, vz, fx, fz, sprint, 1, BodySweep.forward(k), BodySweep.strafe(k)),
                    "scenario " + i);
        }
        assertTrue(safeExists > 1000, "too few scenarios with a safe combo: " + safeExists);
    }

    @Test
    void walkingDownTheMiddleOfACactusCorridorIsUntouched() {
        // 1 格宽走廊（x = 0 那一列），两侧 x = −1 / 1 整排仙人掌；沿中线 +z 走路（yaw 0）
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        for (int z = -3; z <= 12; z++) g.set(-1, 0, z, CACTUS).set(1, 0, z, CACTUS);
        double z = 0, vz = 0;
        for (int t = 0; t < 40; t++) {
            int k = BodySweep.filter(g, 0.5, 0, z, 0, vz, 0, false, 1, 1, 0);
            assertEquals(BodySweep.pack(1, 0), k, "tick " + t);
            vz += BodySweep.INPUT * BodySweep.WALK;
            z += vz;
            vz *= BodySweep.FRICTION;
        }
        assertTrue(z > 8, "walked " + z);
    }

    /** 3 × 3 台（台面脚高 0，四周地面脚高 −2）；兵在 +x 台边疾跑朝 +x（yaw −90） */
    private static PathSearchTest.Grid platform() {
        return new PathSearchTest.Grid().box(-6, -2, -6, 6, -1, 6, Cell.OPEN).box(-1, -2, -1, 1, -1, 1, Cell.SOLID);
    }

    /** melee_edge_1207 §2.2：守台面高度（敌人在台中心）时不选走下 2 格的键；不守 / 敌人在台下照走 */
    @Test
    void edgeOfA3x3PlatformCostsTheClimbBack() {
        PathSearchTest.Grid g = platform();
        double x = 1.8, z = 0.5, vx = 0.2;
        float yaw = -90;
        double rad = Math.toRadians(yaw), fx = -Math.sin(rad), fz = Math.cos(rad);
        int[] drop = new int[1];
        BodySweep.overlaps(g, x, 0, z, vx, 0, fx, fz, true, 1, 1, 0, 16, drop);
        assertEquals(2, drop[0], "W walks off the 2-block step");
        assertEquals(io.github.noncontextual.playerecho.brain.control.route.Primitives.pillarStep(0), BodySweep.climb(2, 0, 0), 1e-9, "one pillarStep back up");
        int k = BodySweep.filter(g, x, 0, z, vx, 0, yaw, true, 1, 1, 0, 0, 16);
        assertNotEquals(BodySweep.pack(1, 0), k, "enemy on the platform: do not step down");
        drop[0] = 0;
        BodySweep.overlaps(g, x, 0, z, vx, 0, fx, fz, true, 1, BodySweep.forward(k), BodySweep.strafe(k), 16, drop);
        assertEquals(0, drop[0], "the chosen keys stay on the platform: " + k);
        assertEquals(BodySweep.pack(1, 0), BodySweep.filter(g, x, 0, z, vx, 0, yaw, true, 1, 1, 0, -2, 16), "enemy below: follow it down");
        assertEquals(BodySweep.pack(1, 0), BodySweep.filter(g, x, 0, z, vx, 0, yaw, true, 1, 1, 0), "no hold height: unchanged");
        assertEquals(BodySweep.pack(1, 0), BodySweep.filter(g, 0.5, 0, 0.5, 0, 0, yaw, false, 1, 1, 0, 0, 16), "centre of the platform, walking: stays on");
    }

    /** 守高度但附近没有落差（平地）：和不守一样，原键照按 */
    @Test
    void holdHeightOnFlatGroundKeepsKeys() {
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        Random r = new Random(3);
        for (int i = 0; i < 500; i++) {
            int f = r.nextInt(3) - 1, s = r.nextInt(3) - 1;
            assertEquals(BodySweep.pack(f, s), BodySweep.filter(g, r.nextDouble() * 8, 0, r.nextDouble() * 8, (r.nextDouble() - 0.5) * 0.5,
                    (r.nextDouble() - 0.5) * 0.5, r.nextFloat() * 360 - 180, r.nextBoolean(), 1, f, s, 0, 16));
        }
    }
}
