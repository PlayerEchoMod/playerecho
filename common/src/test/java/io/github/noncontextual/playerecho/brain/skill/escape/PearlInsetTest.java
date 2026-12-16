package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** AC-END-16 单元：士兵虚空珍珠的瞄点按落点误差往落脚区域内侧挪（design/end_campaign.md §2.6） */
class PearlInsetTest {
    /** 落脚区域的重心：格 (x0, z0) 周围半径 2（圆）内、ok 为真的格中心平均（同 DescendProbe.centroid） */
    private static Vec3 centroid(int x0, int z0, java.util.function.BiPredicate<Integer, Integer> ok) {
        double sx = 0, sz = 0;
        int n = 0;
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
            if (dx * dx + dz * dz > 4 || !ok.test(x0 + dx, z0 + dz)) continue;
            sx += x0 + dx + 0.5;
            sz += z0 + dz + 0.5;
            n++;
        }
        return new Vec3(sx / n, 4, sz / n);
    }

    @Test
    void errorGrowsWithDistanceWithinBounds() {
        assertEquals(PearlPlan.INSET_MIN, PearlPlan.landingError(1), 1e-9);
        assertEquals(0.5, PearlPlan.landingError(10), 1e-9);
        assertEquals(PearlPlan.INSET_MAX, PearlPlan.landingError(80), 1e-9);
    }

    @Test
    void edgeCellOfAWideStripMovesInwardByTheError() {
        // 环一样宽 4 格的条带 z 0..3，落点选在外沿 z = 3 那一格：重心在内侧（−z），按误差挪，不超过到重心的距离
        Vec3 at = new Vec3(10.5, 4, 3.5);
        Vec3 c = centroid(10, 3, (x, z) -> z >= 0 && z <= 3);
        assertTrue(c.z() < at.z());
        Vec3 small = PearlPlan.inset(at, c, PearlPlan.landingError(10));
        assertEquals(10.5, small.x(), 1e-9, "strip along x: no sideways shift");
        assertEquals(3.0, small.z(), 1e-9);
        assertEquals(4, small.y(), 1e-9);
        Vec3 big = PearlPlan.inset(at, c, 5);
        assertEquals(c.z(), big.z(), 1e-9, "never past the centroid");
    }

    @Test
    void cornerMovesDiagonallyAndOpenGroundStaysPut() {
        // 平台 0..4 的角格 (4, 4)：往平台中心方向（−x、−z）挪
        Vec3 at = new Vec3(4.5, 4, 4.5);
        Vec3 c = centroid(4, 4, (x, z) -> x >= 0 && x <= 4 && z >= 0 && z <= 4);
        Vec3 p = PearlPlan.inset(at, c, 0.5);
        assertTrue(p.x() < at.x() && p.z() < at.z());
        assertEquals(0.5, Math.hypot(p.x() - at.x(), p.z() - at.z()), 1e-9);
        assertEquals(p.x() - at.x(), p.z() - at.z(), 1e-9, "diagonal");
        // 四周都能站：重心就是格中心，不挪
        Vec3 open = new Vec3(20.5, 4, 20.5);
        Vec3 same = PearlPlan.inset(open, centroid(20, 20, (x, z) -> true), 1.5);
        assertEquals(open.x(), same.x(), 1e-9);
        assertEquals(open.z(), same.z(), 1e-9);
    }

    @Test
    void oneWideBridgeHasNothingToMoveInto() {
        // 1 宽的桥沿 x：重心在格中心的横向上为 0，沿桥方向对称，不挪
        Vec3 at = new Vec3(5.5, 4, 0.5);
        Vec3 p = PearlPlan.inset(at, centroid(5, 0, (x, z) -> z == 0), 1.5);
        assertEquals(at.x(), p.x(), 1e-9);
        assertEquals(at.z(), p.z(), 1e-9);
    }
}
