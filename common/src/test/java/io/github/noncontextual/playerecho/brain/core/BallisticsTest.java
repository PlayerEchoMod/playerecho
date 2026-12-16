package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** AC-DESC-1：下高处用到的原版公式（docs/DESCEND.md §2） */
class BallisticsTest {
    @Test
    void teleportYawKeepsTheOriginalRangeAndFloatRounding() {
        double[] deltas = {-5, -0.25, -0.0, 0.0, 0.25, 7};
        for (double dx : deltas) {
            for (double dz : deltas) {
                float expected = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90;
                assertEquals(expected, (float) Ballistics.yawTo(dx, dz, Ballistics.YawFormat.TELEPORT));
            }
        }
    }

    @Test
    void fallDamageAndProtection() {
        assertEquals(0, Ballistics.fallDamage(3));
        assertEquals(0, Ballistics.fallDamage(3.5));
        assertEquals(1, Ballistics.fallDamage(4));
        assertEquals(20, Ballistics.fallDamage(23));
        assertEquals(0, Ballistics.fallDamage(0));
        // NULL kit：保护 IV × 4 + 摔落保护 IV = 28 点，封顶 20 → × 0.2；只有摔落保护 IV = 12 → × 0.52
        assertEquals(1.0, Ballistics.protect(Ballistics.PEARL_DAMAGE, 28), 1e-6);
        assertEquals(2.6, Ballistics.protect(Ballistics.PEARL_DAMAGE, 12), 1e-6);
        assertEquals(5.0, Ballistics.protect(Ballistics.PEARL_DAMAGE, 0), 1e-6);
    }

    @Test
    void freeFallMatchesRecurrence() {
        // 站着时速度已带一次重力 (0 − 0.08) × 0.98：1 格 5 tick、2 格 7、3 格 9（NAVIGATION.md §4.2 同一递推）
        double v0 = (0 - 0.08) * 0.98;
        assertEquals(5, Ballistics.ticksToLand(1, v0));
        assertEquals(7, Ballistics.ticksToLand(2, v0));
        assertEquals(9, Ballistics.ticksToLand(3, v0));
        assertEquals(6, Ballistics.ticksToLand(1, 0));
        assertEquals(0, Ballistics.ticksToLand(0, -1));
        assertEquals(0.0, Ballistics.heightAfter(1, 0, 100), 0);
    }

    /** 独立实现的 3D 珍珠递推（照字节码：−0.03 → × 0.99 → 位移），找下穿 target.y 时的位置 */
    private static double[] simulate(double sx, double sy, double sz, double yaw, double pitch, double vAlongX, double vAlongZ, double vy, double ty) {
        double p = Math.toRadians(pitch), g = Math.toRadians(-yaw);
        double vx = Math.sin(g) * Math.cos(p) * 1.5 + vAlongX, vz = Math.cos(g) * Math.cos(p) * 1.5 + vAlongZ, vvy = -Math.sin(p) * 1.5 + vy;
        double x = sx, y = sy, z = sz;
        for (int t = 0; t < 400; t++) {
            vvy -= 0.03;
            vx *= 0.99;
            vvy *= 0.99;
            vz *= 0.99;
            double ny = y + vvy;
            if (vvy < 0 && ny <= ty && y > ty) {
                double f = (y - ty) / (y - ny);
                return new double[]{x + f * vx, ty, z + f * vz};
            }
            x += vx;
            y = ny;
            z += vz;
        }
        return null;
    }

    @Test
    void pearlPitchHitsTarget() {
        Random r = new Random(3);
        int solved = 0;
        for (int i = 0; i < 200; i++) {
            double dist = 2 + r.nextDouble() * 30, dy = -(8 + r.nextDouble() * 40);
            boolean air = r.nextBoolean();
            double vy = air ? -1.5 * r.nextDouble() : 0;
            double yaw = r.nextDouble() * 360 - 180;
            double pitch = Ballistics.pearlPitch(dist, dy, 0, vy);
            if (Double.isNaN(pitch)) continue;
            solved++;
            double tx = -Math.sin(Math.toRadians(yaw)) * dist, tz = Math.cos(Math.toRadians(yaw)) * dist;
            double[] hit = simulate(0, 0, 0, yaw, pitch, 0, 0, vy, dy);
            assertNotNull(hit);
            assertTrue(Math.hypot(hit[0] - tx, hit[2] - tz) <= 0.5, "落点误差 " + Math.hypot(hit[0] - tx, hit[2] - tz) + " at dist " + dist + " dy " + dy);
        }
        assertTrue(solved >= 190, "这一范围内基本都够得着：" + solved);
        // 够不着：低 1 格、远 200 格
        assertTrue(Double.isNaN(Ballistics.pearlPitch(200, -1, 0, 0)));
    }

    /** 逐 tick 暴力：某一 tick 扔风弹，风弹爆炸那一 tick 人还没落地且离爆点 ≤ 2.4 */
    @Test
    void windWindowMatchesBruteForce() {
        for (double h0 : new double[]{10, 20, 30, 48}) {
            double vy0 = -0.1;
            int[] w = Ballistics.windWindow(h0, vy0);
            assertNotNull(w, "h " + h0);
            double h = h0, vy = vy0;
            for (int k = 0; k <= w[1] + 3; k++) {
                // 第 k tick 开头扔：风弹从眼睛出发；扔出那一 tick 只有人动，之后人先动、风弹后动
                double c = h + 1.62, vc = -1.5 + Math.min(0, vy), ph = h + vy, pv = (vy - 0.08) * 0.98;
                boolean ok = false;
                for (int m = 0; m < 80 && ph > 0; m++) {
                    ph += pv;
                    pv = (pv - 0.08) * 0.98;
                    c += vc;
                    if (ph <= 0) break;
                    if (c <= 0) {
                        ok = ph - 0.25 <= 2.4;
                        break;
                    }
                }
                assertEquals(k >= w[0] && k <= w[1], ok, "h0 " + h0 + " k " + k);
                h += vy;
                vy = (vy - 0.08) * 0.98;
                if (h <= 0) break;
            }
            assertTrue(w[1] - w[0] >= 1, "窗至少 2 tick：" + w[0] + ".." + w[1]);
        }
    }

    @Test
    void waterWindowIsReachBeforeLanding() {
        int[] w = Ballistics.waterWindow(20, -0.1);
        assertNotNull(w);
        for (int k = w[0]; k <= w[1]; k++) {
            double hk = Ballistics.heightAfter(20, -0.1, k);
            assertTrue(hk > 0 && hk + 1.62 <= 4.5, "k " + k + " h " + hk);
        }
        assertTrue(Ballistics.heightAfter(20, -0.1, w[0] - 1) + 1.62 > 4.5, "窗前够不着");
        assertTrue(Ballistics.heightAfter(20, -0.1, w[1] + 1) <= 0, "窗后已落地");
    }

    /** 参考值由独立的 Python 实现按 calcGlidingVelocity 字节码手抄算出（scratchpad desc/glide.py），5 tick，yaw 20 */
    @Test
    void glideStepMatchesReference() {
        double[][] ref = {
                {0, -0.013916696017839241, -0.22982635557229825, 0.30483045694159083},
                {30, -0.009331866682444193, -0.31525578485440825, 0.2922337418705398},
                {-35, 0.003729665092880706, -0.2733653572721825, 0.2563474782543457}};
        for (double[] r : ref) {
            double[] v = {0.1, -0.3, 0.2};
            for (int i = 0; i < 5; i++) Ballistics.glideStep(v, 20, r[0]);
            assertEquals(r[1], v[0], 1e-12);
            assertEquals(r[2], v[1], 1e-12);
            assertEquals(r[3], v[2], 1e-12);
        }
    }

    @Test
    void glidePlanLandsSafely() {
        // 20 格高、刚展开：浅角滑翔落地不摔；直接 60° 俯冲不拉起会摔；规划出的方案落地伤害 0
        Ballistics.Landing shallow = Ballistics.glide(20, 0.2, -0.3, 1, 0, 30, 0, Ballistics.FLARE_PITCH, Ballistics.SETTLE_PITCH);
        assertEquals(0, shallow.damage());
        Ballistics.Landing dive = Ballistics.glide(20, 0.2, -0.3, 1, 0, 60, 0, Ballistics.FLARE_PITCH, Ballistics.SETTLE_PITCH);
        assertTrue(dive.damage() > 0);
        Ballistics.GlidePlan plan = Ballistics.planGlide(20, 0.2, -0.3, 1, 0, 15, 0.5);
        assertNotNull(plan);
        Ballistics.Landing l = Ballistics.glide(20, 0.2, -0.3, 1, 0, plan.dive(), plan.flareAt(), Ballistics.FLARE_PITCH, Ballistics.SETTLE_PITCH);
        assertEquals(0, l.damage());
        assertTrue(Math.abs(l.dist() - 15) < 10, "落点 " + l.dist());
    }

    /** W4-E：竖直爬升遇顶的结果（录像 r1 4:05 棚下 11.5 格起飞，一级烟花竖直推力 ≈ 47 格） */
    @Test
    void climbUnderACeilingCostsTimeNotFeasibility() {
        var open = Ballistics.climb(3, MoveGuard.JUMP, 1, Double.POSITIVE_INFINITY, 20);
        assertTrue(open.reaches() && !open.bonked() && open.rockets() == 1, "open sky: one rocket");
        assertTrue(open.apex() > 40 && open.apex() < 55, "flight 1 apex " + open.apex());
        var roof = Ballistics.climb(3, MoveGuard.JUMP, 1, 11.5 - 0.6, 20);
        assertTrue(roof.reaches() && roof.bonked() && roof.apex() <= 10.9 + 1e-9, "roof above the target: bonks, still reaches");
        var low = Ballistics.climb(8, MoveGuard.JUMP, 1, 5, 20);
        assertFalse(low.reaches(), "roof below the target: pinned, gives up after the stall window");
        assertTrue(low.bonked() && low.ticks() > 20);
        assertTrue(Ballistics.climb(0, MoveGuard.JUMP, 1, Double.POSITIVE_INFINITY, 20).rockets() == 0, "nothing to climb: no rocket");
        var far = Ballistics.climb(100, MoveGuard.JUMP, 1, Double.POSITIVE_INFINITY, 20);
        assertTrue(far.reaches() && far.apex() >= 100 && far.apex() < 100 + open.apex(), "climb to 100 overshoots by less than one rocket: " + far.apex());
    }

    @Test
    void climbFiresOnlyWhenCoastingFallsShort() {
        assertTrue(Ballistics.climbFires(2, 0.1));
        assertFalse(Ballistics.climbFires(2, 1.0), "coasting from 1.0 b/t still rises ~5 blocks");
        assertTrue(Ballistics.climbFires(12, 1.5));
        assertFalse(Ballistics.climbFires(0, 0));
    }
}
