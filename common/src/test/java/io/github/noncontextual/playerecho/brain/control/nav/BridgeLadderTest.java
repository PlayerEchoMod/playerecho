package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.assign.ChoiceDraw;
import io.github.noncontextual.playerecho.brain.assign.CrowdDraw;
import io.github.noncontextual.playerecho.brain.assign.DefenceDraw;
import io.github.noncontextual.playerecho.brain.assign.DescendDraw;
import io.github.noncontextual.playerecho.brain.assign.GaitDraw;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 搭路档位阶梯（design/bridge_ladder_design.md §3–§4，0.8.0 part 9）：AC-BRIDGE-7 / 9 / 10 的单元部分与技巧按档归一 */
class BridgeLadderTest {
    static ResolvedProfile soldier(long seed) {
        ContentRegistry reg = ContentRegistry.get();
        var spec = TierDistribution.skillSpec(reg);
        return ChoiceDraw.draw(CrowdDraw.draw(DefenceDraw.apply(GaitDraw.draw(DescendDraw.draw(HabitDraw.draw(reg.unit("null", null), Rng.seeded(seed), spec, seed),
                Rng.seeded(seed ^ DescendDraw.SEED)), Rng.seeded(seed ^ GaitDraw.SEED))), Rng.seeded(seed ^ CrowdDraw.SEED)), seed).profile();
    }

    /**
     * AC-BRIDGE-7 几何：从眼睛 (ex, ey, ez) 沿 (dx, dy, dz) 的射线先打中单位方块 [0,1]³ 的哪个面（0 = −x, 1 = +x, 2 = −y, 3 = +y, 4 = −z, 5 = +z），
     * 打不中为 −1（slab 法）
     */
    private static int hitFace(double ex, double ey, double ez, double dx, double dy, double dz) {
        double tmin = Double.NEGATIVE_INFINITY, tmax = Double.POSITIVE_INFINITY;
        int face = -1;
        double[] o = {ex, ey, ez}, d = {dx, dy, dz};
        for (int a = 0; a < 3; a++) {
            if (Math.abs(d[a]) < 1e-12) {
                if (o[a] < 0 || o[a] > 1) return -1;
                continue;
            }
            double t1 = (0 - o[a]) / d[a], t2 = (1 - o[a]) / d[a];
            int f1 = 2 * a, f2 = 2 * a + 1;
            if (t1 > t2) {
                double tt = t1;
                t1 = t2;
                t2 = tt;
                int ff = f1;
                f1 = f2;
                f2 = ff;
            }
            if (t1 > tmin) {
                tmin = t1;
                face = f1;
            }
            tmax = Math.min(tmax, t2);
        }
        return tmin <= tmax && tmin > 0 ? face : -1;
    }

    /**
     * AC-BRIDGE-7：射线打不中下一格——偏航在前进方向（+x）±90° 内、俯仰 −90–90°（步长 0.5°）、身体中心越边 −0.3–0.3、站 / 蹲眼高、离地 0 / 0.6 / 1.25 格，
     * 射线先打中脚下那块（单位方块 [0,1]³，前进方向 +x）的 +x 面的次数 = 0；对照：背朝前进方向时能打中（几何非空）
     */
    @Test
    void ac_bridge_7_forwardNeverHits() {
        long combos = 0, hits = 0, backHits = 0;
        double[] eyes = {1.62, 1.27};
        double[] lifts = {0, 0.6, 1.25};
        for (double eye : eyes)
            for (double lift : lifts)
                for (double past = -0.3; past <= 0.3001; past += 0.05)
                    for (double yaw = -90; yaw <= 90; yaw += 2)
                        for (double pitch = -90; pitch <= 90; pitch += 0.5) {
                            double ex = 1 + past, ey = 1 + lift + eye, ez = 0.5;
                            double cp = Math.cos(Math.toRadians(pitch));
                            double dx = Math.cos(Math.toRadians(yaw)) * cp, dz = Math.sin(Math.toRadians(yaw)) * cp, dy = -Math.sin(Math.toRadians(pitch));
                            combos++;
                            if (hitFace(ex, ey, ez, dx, dy, dz) == 1) hits++;
                            if (hitFace(ex, ey, ez, -dx, dy, dz) == 1) backHits++;
                        }
        System.out.printf("AC-BRIDGE-7 forward combos=%d hits=%d (backward control hits=%d)%n", combos, hits, backHits);
        assertEquals(0, hits);
        assertTrue(backHits > 0);
    }

    /** AC-BRIDGE-9 单元：档 → 点击节奏（档 1 按住、档 2 每 2 tick、档 3 每 tick）、抖动、潜行时机；按档允许的技巧 */
    @Test
    void ac_bridge_9_cadence() {
        assertEquals(0, BridgeLadder.params(BridgeLadder.Tech.HOLD, 1, 81, 0).clickEvery());
        assertEquals(2, BridgeLadder.params(BridgeLadder.Tech.NINJA, 2, 80, 0).clickEvery());
        assertEquals(1, BridgeLadder.params(BridgeLadder.Tech.DIAG_NINJA, 3, 76, 45).clickEvery());
        // 节拍：档 2 在两拍之间到达也要等下一拍——一段 20 tick 里按下的 tick 两两相隔 2
        var p2 = BridgeLadder.params(BridgeLadder.Tech.NINJA, 2, 80, 0);
        int last = -100, minGap = 100, beats = 0;
        for (int t = 0; t < 20; t++)
            if (BridgeLadder.beat(p2, t, 1)) {
                beats++;
                minGap = Math.min(minGap, t - last);
                last = t;
            }
        assertEquals(10, beats);
        assertEquals(2, minGap);
        for (int tier = 1; tier <= 3; tier++) {
            assertEquals(tier == 3, !BridgeLadder.allowed(BridgeLadder.Tech.HOLD, tier));
            assertEquals(tier >= 2, BridgeLadder.allowed(BridgeLadder.Tech.NINJA, tier));
            assertEquals(tier == 3, BridgeLadder.allowed(BridgeLadder.Tech.DIAG_NINJA, tier));
        }
        // 归一：档 1 只在 hold / diagHold 里抽，比例 = 基础权重之比（倍数 1）
        Map<BridgeLadder.Tech, Integer> n = new EnumMap<>(BridgeLadder.Tech.class);
        double[] ones = {1, 1, 1, 1};
        for (int i = 0; i < 10000; i++) n.merge(BridgeLadder.pick(1, BridgeLadder.BASE, ones, (i + 0.5) / 10000), 1, Integer::sum);
        assertEquals(0.85, n.getOrDefault(BridgeLadder.Tech.HOLD, 0) / 10000.0, 0.001);
        assertNull(n.get(BridgeLadder.Tech.NINJA));
        // 档 3 只出 ninja / 斜向 ninja
        for (int i = 0; i < 100; i++) assertTrue(BridgeLadder.pick(3, BridgeLadder.BASE, ones, i / 100.0).ninja);
    }

    /**
     * AC-BRIDGE-10 单元：20 个种子的斜向偏航 ∈ [38, 52]、俯仰 ∈ 偏 45° 时的仿真窗口 72.5–82.5；tier.bridge ∈ [1, 3]（NULL 无档 0）；
     * 解析出的技巧都在本档允许的集合里
     */
    @Test
    void ac_bridge_10_diagWindow() {
        int diag = 0;
        for (long seed = 0; seed < 20; seed++) {
            ResolvedProfile p = soldier(seed);
            double yaw = p.num("bridgeLadder.diagYaw", -1), pitch = p.num("bridgeLadder.diagPitch", -1);
            assertTrue(yaw >= 38 && yaw <= 52, "seed " + seed + " diagYaw " + yaw);
            assertTrue(pitch >= 72.5 && pitch <= 82.5, "seed " + seed + " diagPitch " + pitch);
            int tier = (int) p.num("tier.bridge", -1);
            assertTrue(tier >= 1 && tier <= 3, "seed " + seed + " tier.bridge " + tier);
            BridgeLadder.Params r = BridgeLadder.resolve(p);
            assertTrue(BridgeLadder.allowed(r.tech(), tier), "seed " + seed + " " + r.tech() + " at tier " + tier);
            if (r.tech().diag) {
                diag++;
                assertTrue(Math.abs(Math.abs(r.yawOff()) - yaw) < 1e-9);
            }
        }
        System.out.printf("AC-BRIDGE-10 diag techniques drawn in 20 seeds: %d%n", diag);
    }

    /** 俯仰窗口：正后退越边 0.29、蹲下眼高 1.27 → 下沿 ≈ 77.1°；偏 45° 时视线到面的水平距离变长、窗口下移 */
    @Test
    void windowGeometry() {
        double[] w = BridgeLadder.window(0.29, 1.27, 0);
        assertEquals(Math.toDegrees(Math.atan(1.27 / 0.29)), w[0], 1e-9);
        double[] d = BridgeLadder.window(0.29, 1.27, 45);
        assertTrue(d[0] < w[0] && d[1] < w[1]);
        assertNull(BridgeLadder.window(0, 1.27, 0));
    }
}
