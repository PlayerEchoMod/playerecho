package io.github.noncontextual.playerecho.weapons;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

/** 凋灵炮纯计算（design/wither_cannon.md §2–§6，AC-CANNON-1 / 2 / 5 / 6） */
class WitherCannonPatternTest {
    private static final double H = WitherCannon.DROP_HEIGHT;

    @Test void defaultsComeFromOtherModsCounts() {
        assertEquals(1400, WitherCannonPattern.Pattern.DISC.defaultCount);
        assertEquals(1296, WitherCannonPattern.Pattern.HEMISPHERE.defaultCount);
        assertEquals(6250, WitherCannonPattern.Pattern.MULTIROUND.defaultCount);
        for (WitherCannonPattern.Pattern p : WitherCannonPattern.Pattern.values())
            assertEquals(p.defaultCount, WitherCannonPattern.shots(p, p.defaultCount).size(), p + " default count");
        assertEquals(32, WitherCannon.DROP_HEIGHT, "drop height is the orbital constant");
    }

    @Test void anyCountIsExact() {
        for (WitherCannonPattern.Pattern p : WitherCannonPattern.Pattern.values())
            for (int n : new int[]{1, 7, 99, 1001, 5000, WitherCannonPattern.MAX_COUNT})
                assertEquals(n, WitherCannonPattern.shots(p, n).size(), p + " x" + n);
    }

    @Test void multiroundIsFiveLayersOfTenRings() {
        List<WitherCannonPattern.Shot> shots = WitherCannonPattern.shots(WitherCannonPattern.Pattern.MULTIROUND, 6250);
        for (int layer : WitherCannonPattern.MULTI_LAYERS)
            assertEquals(1250, shots.stream().filter(s -> s.y() == layer).count(), "layer +" + layer);
        int[] weights = new int[10];
        for (int k = 0; k < 10; k++) weights[k] = WitherCannonPattern.ringWeight(k);
        assertEquals(62, weights[0]);
        assertEquals(188, weights[9]);
        int sum = 0;
        for (int w : weights) sum += w;
        assertEquals(1250, sum);
        assertArrayEquals(weights, WitherCannonPattern.apportion(1250, weights), "default count = one ring weight each");
        for (int k = 0; k < 10; k++) {
            double r = WitherCannonPattern.MULTI_RING_GAP * (k + 1);
            long inRing = shots.stream().filter(s -> s.y() == 0 && Math.abs(Math.hypot(s.x(), s.z()) - r) < 1e-6).count();
            assertEquals(weights[k], inRing, "ring " + k);
        }
        assertTrue(shots.stream().allMatch(s -> s.dy() == -1 && Math.hypot(s.x(), s.z()) <= WitherCannonPattern.landingRadius(WitherCannonPattern.Pattern.MULTIROUND, H) + 1e-9));
    }

    @Test void apportionSumsExactly() {
        int[] w = {62, 76, 90, 104, 118, 132, 146, 160, 174, 188};
        for (int total : new int[]{0, 1, 9, 10, 11, 1249, 1250, 1251, 4000}) {
            int s = 0;
            for (int v : WitherCannonPattern.apportion(total, w)) s += v;
            assertEquals(total, s, "total " + total);
        }
    }

    @Test void discIsEvenSunflowerWithinRadius() {
        List<WitherCannonPattern.Shot> shots = WitherCannonPattern.shots(WitherCannonPattern.Pattern.DISC, 1400);
        double r = WitherCannonPattern.DISC_RADIUS;
        assertTrue(shots.stream().allMatch(s -> Math.hypot(s.x(), s.z()) <= r + 1e-9 && s.dy() == -1 && s.dx() == 0 && s.dz() == 0));
        // 等面积：半径 r/√2 内恰好一半，r/2 内四分之一
        long half = shots.stream().filter(s -> Math.hypot(s.x(), s.z()) <= r / Math.sqrt(2)).count();
        long quarter = shots.stream().filter(s -> Math.hypot(s.x(), s.z()) <= r / 2).count();
        assertEquals(700, half, 2);
        assertEquals(350, quarter, 2);
        // 四个象限各约四分之一
        long q1 = shots.stream().filter(s -> s.x() > 0 && s.z() > 0).count();
        assertEquals(350, q1, 15);
    }

    @Test void hemisphereFliesOutwardDownWithinItsRadius() {
        List<WitherCannonPattern.Shot> shots = WitherCannonPattern.shots(WitherCannonPattern.Pattern.HEMISPHERE, 1296);
        double max = WitherCannonPattern.landingRadius(WitherCannonPattern.Pattern.HEMISPHERE, H);
        assertEquals(42.6, max, 0.1);
        double minCos = Math.cos(WitherCannonPattern.HEMI_MAX_POLAR) - 1e-9;
        for (var s : shots) {
            assertEquals(1, Math.sqrt(s.dx() * s.dx() + s.dy() * s.dy() + s.dz() * s.dz()), 1e-9, "unit direction");
            assertTrue(-s.dy() >= minCos, "polar angle ≤ 45°");
            // 出发点在方向的水平延长线上（向外飞，不向回交叉）
            assertTrue(s.x() * s.dx() + s.z() * s.dz() >= 0);
            double t = H / -s.dy();
            assertTrue(Math.hypot(s.x() + s.dx() * t, s.z() + s.dz() * t) <= max + 1e-9, "landing inside the pattern radius");
        }
        // 散射：外圈也有、中心更密
        assertTrue(shots.stream().anyMatch(s -> Math.hypot(s.x() + s.dx() * H / -s.dy(), s.z() + s.dz() * H / -s.dy()) > 35));
        assertTrue(shots.stream().filter(s -> Math.hypot(s.x(), s.z()) < 5).count() > 50);
    }

    @Test void sameDropHeightAndNoStacking() {
        for (WitherCannonPattern.Pattern p : WitherCannonPattern.Pattern.values()) {
            List<WitherCannonPattern.Shot> shots = WitherCannonPattern.shots(p, p.defaultCount);
            if (p != WitherCannonPattern.Pattern.MULTIROUND) assertTrue(shots.stream().allMatch(s -> s.y() == 0), p + ": every warhead starts at the drop height");
            Set<String> points = new HashSet<>();
            for (var s : shots) assertTrue(points.add(Math.round(s.x() * 1000) + "," + Math.round(s.y() * 1000) + "," + Math.round(s.z() * 1000)), p + " stacked at " + s);
            // 同一高度上的相邻弹头至少隔开一个头颅宽（0.3125）
            double min = Double.MAX_VALUE;
            for (int i = 0; i < shots.size(); i++)
                for (int j = i + 1; j < shots.size(); j++) {
                    var a = shots.get(i);
                    var b = shots.get(j);
                    if (a.y() != b.y()) continue;
                    min = Math.min(min, Math.hypot(a.x() - b.x(), a.z() - b.z()));
                }
            assertTrue(min >= 0.3125, p + " closest pair " + min);
        }
    }

    @Test void accelerationKeepsSpeedConstantUnderVanillaDrag() {
        double v = WitherCannonPattern.SPEED, d = (float) 0.73, a = WitherCannonPattern.accelerationFor(v, d);
        double speed = v;
        for (int t = 0; t < 200; t++) speed = (speed + a) * d;
        assertEquals(v, speed, 1e-9);
        assertEquals(10, Math.round(16 / v), "1.6 blocks/tick: 16 blocks = 0.5 s");
    }

    @Test void scatterKeepsCountAndLandingAreaAndDiffersEachVolley() {
        for (WitherCannonPattern.Pattern p : WitherCannonPattern.Pattern.values()) {
            var wave = WitherCannonPattern.Wave.of(p, 1000);
            var shots = WitherCannonPattern.scattered(wave, new java.util.Random(1));
            assertEquals(1000, shots.size());
            double limit = WitherCannonPattern.landingRadius(p, 32) + 1e-6;
            for (var s : shots) {
                assertEquals(1, Math.sqrt(s.dx() * s.dx() + s.dy() * s.dy() + s.dz() * s.dz()), 1e-9);
                double t = (32 + s.y()) / -s.dy();
                assertTrue(s.y() >= 0 && Math.hypot(s.x() + s.dx() * t, s.z() + s.dz() * t) <= limit, p + " lands inside the pattern");
            }
            assertNotEquals(shots, WitherCannonPattern.scattered(wave, new java.util.Random(2)));
        }
    }

}
