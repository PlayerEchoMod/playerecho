package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P4c #1：Hypot.gt 与 `Math.hypot(dx, dz) > r` 逐次相同（含阈值相对 1e-9 带内、NaN / ±∞ / 下溢 / 阈值 ≤ 0），开关开 / 关各比一遍；
 * FollowCombatScope.outside 的改前式子原样在这里。另两个调用点：perception/HypotThreatKindTest、HypotSpreadTest。
 * 不是缓存，没有原地会变的输入（L-099 不适用）
 */
public class HypotTest {
    /** 随机的差：一半落在半径 r 的圆上再挪几个 ulp（专打带内），其余随机 / 特殊值 */
    public static double[] sample(Random rnd, double r) {
        int kind = rnd.nextInt(10);
        if (kind < 5) {
            double a = rnd.nextDouble() * 2 * Math.PI, dx = r * Math.cos(a), dz = r * Math.sin(a);
            for (int k = rnd.nextInt(4); k > 0; k--) dx = rnd.nextBoolean() ? Math.nextUp(dx) : Math.nextDown(dx);
            for (int k = rnd.nextInt(4); k > 0; k--) dz = rnd.nextBoolean() ? Math.nextUp(dz) : Math.nextDown(dz);
            if (rnd.nextInt(8) == 0) dz = 0;
            return new double[]{dx, dz};
        }
        if (kind < 8) return new double[]{(rnd.nextDouble() * 2 - 1) * r * 3, (rnd.nextDouble() * 2 - 1) * r * 3};
        double[] odd = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0.0, -0.0, Double.MIN_VALUE, 1e-200, 1e160, -1e300, Double.MAX_VALUE, 6, -6};
        return new double[]{rnd.nextBoolean() ? odd[rnd.nextInt(odd.length)] : rnd.nextGaussian() * r,
                rnd.nextBoolean() ? odd[rnd.nextInt(odd.length)] : rnd.nextGaussian() * r};
    }

    @Test
    void gtMatchesHypotIncludingTheBoundaryBand() {
        boolean was = Hypot.on;
        Random rnd = new Random(0x4c1L);
        double[] radii = {6, 4, 2.5, 1, 0.3, 32, 100, 1e-90, 1e90, 0, -1, Double.NaN, Double.POSITIVE_INFINITY, 1e-120, 1e120};
        int n = 0, band = 0, fast = 0;
        try {
            for (int i = 0; i < 400_000; i++) {
                double r = i % 3 == 0 ? radii[rnd.nextInt(radii.length)] : Math.abs(rnd.nextGaussian()) * 20;
                double[] d = sample(rnd, Double.isFinite(r) && r > 0 ? r : 6);
                boolean want = Math.hypot(d[0], d[1]) > r;
                Hypot.on = true;
                assertEquals(want, Hypot.gt(d[0], d[1], r), d[0] + " " + d[1] + " " + r);
                Hypot.on = false;
                assertEquals(want, Hypot.gt(d[0], d[1], r), "off");
                double s = d[0] * d[0] + d[1] * d[1], rr = r * r;
                if (r > 1e-100 && r < 1e100) {
                    if (s > rr * (1 + 1e-9) || s < rr * (1 - 1e-9)) fast++;
                    else band++;
                }
                n++;
            }
        } finally {
            Hypot.on = was;
        }
        assertTrue(n >= 10_000 && band > 10_000 && fast > 100_000, "band " + band + " fast " + fast);
    }

    @Test
    void followScopeOutsideMatchesTheOldFormula() {
        boolean was = Hypot.on;
        Random rnd = new Random(0x4c4L);
        try {
            for (int i = 0; i < 100_000; i++) {
                double radius = rnd.nextInt(6) == 0 ? rnd.nextInt(3) * 8 : Math.abs(rnd.nextGaussian()) * 30;
                Vec3 centre = new Vec3(rnd.nextGaussian() * 1e4, 64, rnd.nextGaussian() * 1e4);
                double[] d = sample(rnd, radius > 0 ? radius : 6);
                Vec3 at = new Vec3(centre.x() + d[0], 70, centre.z() + d[1]);
                boolean want = Math.hypot(at.x() - centre.x(), at.z() - centre.z()) > radius;
                Hypot.on = true;
                assertEquals(want, Hypot.gt(at.x() - centre.x(), at.z() - centre.z(), radius));
                Hypot.on = false;
                assertEquals(want, Hypot.gt(at.x() - centre.x(), at.z() - centre.z(), radius));
            }
        } finally {
            Hypot.on = was;
        }
    }
}
