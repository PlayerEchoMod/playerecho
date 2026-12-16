package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VolleyRiskTest {
    static final Vec3 EYE = new Vec3(0, 1.6, 0), TARGET = new Vec3(16, 1, 0);

    @Test
    void allyOnTheLineOrNextToTargetCounts() {
        assertTrue(VolleyRisk.riskWeight(EYE, TARGET, List.of(new Vec3(8, 1, 0.5)), 1.5) > 0);
        assertTrue(VolleyRisk.riskWeight(EYE, TARGET, List.of(new Vec3(17, 1, 3)), 1.5) > 0);
        // 侧翼那支 +10° 弹道：16 格外偏 2.8 格
        assertTrue(VolleyRisk.riskWeight(EYE, TARGET, List.of(new Vec3(16, 1, 2.8)), 1.5) > 0);
    }

    @Test
    void multishotSideArrowsAreFollowedPastTheTarget() {
        // +10° 那支碰不到目标、继续飞：18 格处偏 3.1 格的自己人在险；只射一支时没有侧箭
        List<Vec3> behind = List.of(new Vec3(17.7, 1.2, 3.1));
        assertEquals(1, VolleyRisk.riskWeight(EYE, TARGET, behind, 1.0, 3, false));
        assertEquals(0, VolleyRisk.riskWeight(EYE, TARGET, behind, 1.0, 1, false));
    }

    @Test
    void allyBehindShooterOrFarSideDoesNotCount() {
        assertEquals(0, VolleyRisk.riskWeight(EYE, TARGET, List.of(new Vec3(-3, 1, 0), new Vec3(8, 1, 6), new Vec3(30, 1, 0)), 1.5));
    }

    @Test
    void fireChanceFallsWithAlliesAtRisk() {
        assertEquals(1, VolleyRisk.fireChance(0.3, 0));
        assertEquals(0.3, VolleyRisk.fireChance(0.3, 1), 1e-9);
        assertEquals(0.09, VolleyRisk.fireChance(0.3, 2), 1e-9);
        assertEquals(0, VolleyRisk.fireChance(0, 1));
        assertEquals(1, VolleyRisk.fireChance(1, 3));
    }

    /** 10-27 作者「误伤正常但调低一点」：目标旁的自己人按 2 份算、容忍度上限 0.25，一名在目标旁时照射概率 ≤ 0.0625，仍不为 0 */
    @Test
    void allyNextToTargetLowersFireChanceMoreThanOnTheLine() {
        int blast = VolleyRisk.riskWeight(EYE, TARGET, List.of(new Vec3(17, 1, 3)), 2.0);
        int line = VolleyRisk.riskWeight(EYE, TARGET, List.of(new Vec3(8, 1, 1.8)), 2.0);
        assertEquals(2, blast);
        assertEquals(1, line);
        var t = new io.github.noncontextual.playerecho.brain.data.NullTuning(io.github.noncontextual.playerecho.brain.data.ContentRegistry.get());
        var rng = io.github.noncontextual.playerecho.brain.core.Rng.seeded(3);
        double hi = 0, lo = 1;
        for (int i = 0; i < 2000; i++) {
            double r = t.volleyAllyRisk.sample(rng);
            hi = Math.max(hi, r);
            lo = Math.min(lo, r);
        }
        assertTrue(hi <= 0.25 + 1e-9, "per-general tolerance upper bound " + hi);
        assertTrue(lo > 0, "still nonzero: generals stay atmosphere");
        assertTrue(VolleyRisk.fireChance(hi, blast) <= 0.0625 + 1e-9);
        assertTrue(VolleyRisk.fireChance(lo, line) > 0);
    }

    // ---------------- R1126 H3 / H4：按支算爆点 ----------------

    static final Vec3 START = new Vec3(0, 1.45, 0), EAST = new Vec3(1, 0, 0), UP = new Vec3(0, 1, 0);
    static final VolleyRisk.Box FOE = VolleyRisk.Box.around(new Vec3(16, 0.9, 0), 0.3, 0.9);

    static List<VolleyRisk.Burst> shot(VolleyRisk.Box target, double centreBlock) {
        return VolleyRisk.bursts(START, EAST, UP, target, 3, 1, new double[]{centreBlock, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY});
    }

    static VolleyRisk.Mover still(double x, double z) {
        return new VolleyRisk.Mover(new Vec3(x, 0, z), Vec3.ZERO);
    }

    @Test
    void lifetimeAndReachFollowVanilla() {
        // flight 1（NULL 套装烟花）：lifetime 20–31，life > lifetime 的那一 tick 炸 → 21–32 tick，1.6 格 / tick
        assertEquals(21, VolleyRisk.lifeMin(1));
        assertEquals(32, VolleyRisk.lifeMax(1));
        assertEquals(51.2, VolleyRisk.reach(1), 1e-9);
    }

    @Test
    void burstStopsAtTargetBlockOrLifetime() {
        VolleyRisk.Burst hit = VolleyRisk.burstPoint(START, EAST, FOE, 1, Double.POSITIVE_INFINITY);
        assertTrue(hit.hit());
        assertEquals(15.7, hit.at(hit.t0()).x(), 1e-6);
        assertEquals(hit.t0(), hit.t1(), 1e-9);
        VolleyRisk.Burst wall = VolleyRisk.burstPoint(START, EAST, FOE, 1, 1.2);
        assertFalse(wall.hit());
        assertEquals(1.2, wall.at(wall.t0()).x(), 1e-6);
        VolleyRisk.Burst miss = VolleyRisk.burstPoint(START, EAST, VolleyRisk.Box.around(new Vec3(16, 0.9, 3), 0.3, 0.9), 1, Double.POSITIVE_INFINITY);
        assertEquals(21 * 1.6, miss.at(miss.t0()).x(), 1e-6);
        assertEquals(32 * 1.6, miss.at(miss.t1()).x(), 1e-6);
        VolleyRisk.Burst late = VolleyRisk.burstPoint(START, EAST, null, 1, 40);
        assertEquals(40, late.at(late.t1()).x(), 1e-6, "a block inside the lifetime window ends it there");
    }

    /** H3 场景一（13:25 份 01:36）：没中目标，多飞到目标后 8 格的墙上炸，墙边的自己人在爆炸圈里；旧算法只看目标后 5 格 */
    @Test
    void missFliesOnAndBlastsAlliesBehindTheTarget() {
        VolleyRisk.Box moved = VolleyRisk.Box.around(new Vec3(16, 0.9, 1.5), 0.3, 0.9);
        List<VolleyRisk.Burst> b = shot(moved, 24);
        List<VolleyRisk.Mover> allies = List.of(still(23, 3), still(22, -2.6));
        assertEquals(2 * VolleyRisk.BLAST_WEIGHT, VolleyRisk.riskWeight(b, null, allies, 1.5));
    }

    /** H3 场景二（13:40 份 01:01）：中间一支命中，开火时离目标 7 格的自己人冲向目标，爆炸那一 tick 已进 5 格 */
    @Test
    void allyRunningIntoTheBlastCounts() {
        List<VolleyRisk.Burst> b = shot(FOE, Double.POSITIVE_INFINITY);
        VolleyRisk.Mover runner = new VolleyRisk.Mover(new Vec3(16, 0, 7), new Vec3(0, 0, -0.28));
        VolleyRisk.Mover standing = still(16, 7);
        assertEquals(VolleyRisk.BLAST_WEIGHT, VolleyRisk.riskWeight(b, null, List.of(runner), 1.5));
        assertEquals(0, VolleyRisk.riskWeight(b, null, List.of(standing), 1.5));
        VolleyRisk.Mover away = new VolleyRisk.Mover(new Vec3(16, 0, 4.8), new Vec3(0, 0, 0.28));
        assertEquals(0, VolleyRisk.riskWeight(b, null, List.of(away), 1.5), "already leaving: out of the circle when it goes off");
    }

    /** H4（13:25 份 01:07 / 01:28 / 01:31）：射手前 1–2 格有方块，出膛就炸，射手本人进风险 */
    @Test
    void blockInFrontOfTheShooterIsSelfRisk() {
        VolleyRisk.Mover self = still(0, 0);
        assertEquals(VolleyRisk.BLAST_WEIGHT, VolleyRisk.riskWeight(shot(FOE, 1.5), self, List.of(), 1.5));
        assertEquals(0, VolleyRisk.riskWeight(shot(FOE, Double.POSITIVE_INFINITY), self, List.of(), 1.5));
    }

    /** 不中也没墙：寿命到的那一段（33.6–51.2 格）里的人算，更远的不算 */
    @Test
    void lifetimeSegmentOnly() {
        VolleyRisk.Box gone = VolleyRisk.Box.around(new Vec3(16, 0.9, 6), 0.3, 0.9);
        List<VolleyRisk.Burst> b = shot(gone, Double.POSITIVE_INFINITY);
        assertEquals(VolleyRisk.BLAST_WEIGHT, VolleyRisk.riskWeight(b, null, List.of(still(40, 3)), 1.5));
        assertEquals(0, VolleyRisk.riskWeight(b, null, List.of(still(62, 3)), 1.5));
    }

    @Test
    void sideRocketsTurnAboutTheShootersUp() {
        List<Vec3> d = VolleyRisk.spread(EAST, UP, 3);
        assertEquals(3, d.size());
        assertEquals(Math.cos(Math.toRadians(10)), d.get(1).x(), 1e-9);
        assertEquals(Math.sin(Math.toRadians(10)), Math.abs(d.get(1).z()), 1e-9);
        assertEquals(-d.get(1).z(), d.get(2).z(), 1e-9);
        assertEquals(1, VolleyRisk.spread(EAST, UP, 1).size());
    }
}
