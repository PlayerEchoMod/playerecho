package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.function.DoubleFunction;

import static org.junit.jupiter.api.Assertions.*;

/** 0.8.6 弓（design/pvp_skills_0806.md §5 验收）：满弓箭弹道求解，10 / 20 / 30 格平地与高差 ±5 格，误差 &lt; 0.5 格；移动目标的提前量 */
class BallisticsArrowTest {
    /**
     * 独立实现的 3D 箭递推（原版顺序：按速度走一步 → × 0.99 → 竖直 − 0.05），从出手点 (0, 0, 0) 以 (yaw, pitch) 满弓射出；
     * 返回飞行中箭与 target(τ)（τ = 射出后的 tick，带小数）的最近距离，每 tick 20 等分采样
     */
    static double miss(double yaw, double pitch, DoubleFunction<Vec3> target) {
        double p = Math.toRadians(pitch), g = Math.toRadians(-yaw);
        double vx = Math.sin(g) * Math.cos(p) * 3, vy = -Math.sin(p) * 3, vz = Math.cos(g) * Math.cos(p) * 3;
        double x = 0, y = 0, z = 0, best = Double.POSITIVE_INFINITY;
        for (int t = 0; t < 200; t++) {
            for (int k = 0; k < 20; k++) {
                double f = k / 20.0;
                Vec3 at = target.apply(t + f);
                best = Math.min(best, Math.sqrt(sq(x + vx * f - at.x()) + sq(y + vy * f - at.y()) + sq(z + vz * f - at.z())));
            }
            x += vx;
            y += vy;
            z += vz;
            vx *= 0.99;
            vy = vy * 0.99 - 0.05;
            vz *= 0.99;
        }
        return best;
    }

    private static double sq(double v) {
        return v * v;
    }

    @Test
    void staticTargetsAtTenTwentyThirtyFlatAndPlusMinusFive() {
        for (double d : new double[]{10, 20, 30}) {
            for (double dy : new double[]{-5, 0, 5}) {
                for (double yaw : new double[]{0, 37, 135, -100}) {
                    double r = Math.toRadians(yaw);
                    Vec3 at = new Vec3(-Math.sin(r) * d, dy, Math.cos(r) * d);
                    double[] sol = Ballistics.arrowAim(at.x(), at.y(), at.z(), 0, 0, 0, 0);
                    assertNotNull(sol, "d=" + d + " dy=" + dy);
                    assertEquals(0.0, wrap(sol[0] - yaw), 1e-6, "yaw d=" + d + " dy=" + dy);
                    double m = miss(sol[0], sol[1], t -> at);
                    assertTrue(m < 0.5, "d=" + d + " dy=" + dy + " yaw=" + yaw + " miss " + m);
                    // 有重力：总比直线瞄得高
                    assertTrue(sol[1] < Ballistics.pitchTo(at.x(), at.y(), at.z()), "aims above the line at d=" + d + " dy=" + dy);
                }
            }
        }
    }

    @Test
    void dragAndGravityGrowWithDistance() {
        // 平射 30 格比 10 格多抬的角度：有下坠才会抬，越远抬得越多
        double p10 = Ballistics.arrowPitch(10, 0), p30 = Ballistics.arrowPitch(30, 0);
        assertTrue(p10 < 0 && p30 < p10, p10 + " " + p30);
        // 飞行时间比无阻力的 d / 3 长（阻力让箭变慢）
        assertTrue(Ballistics.arrowAt(p30, 30)[1] > 10.0);
    }

    @Test
    void movingTargetLeadHitsWithinHalfBlock() {
        // 目标横向 0.2 格 / tick（≈ 走路），观测在射出前 age tick；位置 = 观测位置 + 速度 × (age + τ)
        double age = 4;
        for (double d : new double[]{10, 20, 30}) {
            for (double dy : new double[]{-5, 0, 5}) {
                Vec3 obs = new Vec3(0, dy, d), vel = new Vec3(0.2, 0, 0);
                DoubleFunction<Vec3> target = t -> obs.add(vel.scale(age + t));
                double[] sol = Ballistics.arrowAim(obs.x(), obs.y(), obs.z(), vel.x(), vel.y(), vel.z(), age);
                assertNotNull(sol);
                double m = miss(sol[0], sol[1], target);
                assertTrue(m < 0.5, "lead d=" + d + " dy=" + dy + " miss " + m);
                // 不带提前量照观测位置射：偏出去一格以上（提前量是必须的）
                double[] still = Ballistics.arrowAim(obs.x(), obs.y(), obs.z(), 0, 0, 0, 0);
                assertTrue(miss(still[0], still[1], target) > 1.0, "no-lead d=" + d);
            }
        }
    }

    @Test
    void outOfReachIsNaN() {
        assertTrue(Double.isNaN(Ballistics.arrowPitch(400, 0)));
        assertNull(Ballistics.arrowAim(0, 0, 400, 0, 0, 0, 0));
    }

    private static double wrap(double deg) {
        double d = deg % 360;
        if (d >= 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }

    /** AIM1226：弩射横着疾跑的目标，烟花直线提前量和箭的提前量都落在他身上 */
    @Test
    void crossbowLeadsARunner() {
        for (double dist : new double[]{8, 15, 24}) for (double side : new double[]{-.281, .281}) {
            double[] rocket = Ballistics.straightAim(0, -.57, dist, side, 0, 1, 1.6);
            Vec3 at = Ballistics.direction(rocket[0], rocket[1]).scale(1.6 * rocket[2]);
            assertEquals(side * (1 + rocket[2]), at.x(), 1e-6);
            assertEquals(-.57, at.y(), 1e-6);
            assertEquals(dist, at.z(), 1e-6);
            double[] bolt = Ballistics.arrowAim(0, -.62, dist, side, 0, 0, 1, Ballistics.CROSSBOW_ARROW_SPEED);
            double ground = Math.hypot(dist, side * (1 + bolt[2]));
            assertEquals(-.62, Ballistics.arrowAt(bolt[1], ground, Ballistics.CROSSBOW_ARROW_SPEED)[0], .05);
            assertEquals(Ballistics.yawTo(side * (1 + bolt[2]), dist), bolt[0], .05);
        }
    }
}
