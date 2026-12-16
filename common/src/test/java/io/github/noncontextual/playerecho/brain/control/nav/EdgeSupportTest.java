package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** AC-EDGE-1 单元：走位按键的悬崖判定按碰撞箱判支撑（EdgeSupport） */
class EdgeSupportTest {
    /** 只有 (0, 0) 这一列有地面（顶面 y = 0，下面到底），其余是 40 格深的虚空：1 × 1 柱顶 */
    private static PathSearchTest.Grid pillar() {
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        g.box(-6, -40, -6, 6, -1, 6, Cell.OPEN);
        g.box(0, -40, 0, 0, -1, 0, Cell.SOLID);
        return g;
    }

    /** 身体中心已越过格边（x = 1.05，所在列 1 是空的），碰撞箱靠 0.25 挂在 (0, 0) 上：朝外（+x）按键要拦。0.7.8 的"前方 0.6 格仍是本格就放行"在这里放行 */
    @Test
    void cornerGapCannotHideBetweenFixedSamples() {
        var g = new PathSearchTest.Grid().box(22, 20, 36, 30, 20, 44, Cell.SOLID)
                .box(31, 20, 40, 44, 20, 40, Cell.SOLID);
        double x = 31.1826638811, z = 39.5599986799, dx = 32.5 - x, dz = 40.5 - z, len = Math.hypot(dx, dz);
        assertTrue(EdgeSupport.cliffAhead(g, x, 21, z, dx / len, dz / len, 0.35, 3, 16));
        assertTrue(EdgeSupport.cliffAhead(g, x, 21, z, dx / len, dz / len, 0.9, 3, 16));
        assertFalse(EdgeSupport.cliffAhead(g, x, 21, z, -1, 0, 0.9, 3, 16), "retreat onto platform remains safe");
        assertFalse(EdgeSupport.cliffAhead(g, 30.5, 21, 39.5, Math.sqrt(0.5), Math.sqrt(0.5), 1.5, 3, 16), "centered diagonal entry remains safe");
    }
    /** AC-MAGMA-1（N26）：脚下是岩浆块（SOLID | AVOID）不是悬崖：站在上面不强制潜行、往旁边的石头走不拦；没有碰撞的危险格（岩浆液体）照旧算悬崖 */
    @Test
    void aMagmaFloorIsNotACliff() {
        int magma = Cell.SOLID | Cell.AVOID;
        PathSearchTest.Grid g = new PathSearchTest.Grid().set(0, -1, 0, magma);
        assertFalse(EdgeSupport.dropColumn(g, 0, 0, 0, 3, 16), "standing on magma");
        assertTrue(EdgeSupport.supportedAt(g, 0.5, 0, 0.5, 3, 16));
        for (double[] d : new double[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
            assertFalse(EdgeSupport.cliffAhead(g, 0.5, 0, 0.5, d[0], d[1], EdgeSupport.AHEAD, 3, 16), "step off onto stone " + d[0] + "," + d[1]);
        PathSearchTest.Grid lava = new PathSearchTest.Grid().set(0, -1, 0, Cell.AVOID);
        assertTrue(EdgeSupport.dropColumn(lava, 0, 0, 0, 3, 16), "a hazard without collision is still a drop");
    }

    /** AC-SPLASH-EDGE-1（N35）：往脚下扔的瓶子要中心列与漂移后的落点列脚下都有地面；越出格边时给出碰撞箱压着的那一列 */
    @Test
    void splashStepNeedsTheFloorUnderTheCentreAndTheDrift() {
        PathSearchTest.Grid g = pillar();
        assertNull(EdgeSupport.splashStep(g, 0.5, 0, 0.5, 0, 0), "centred on the pillar, straight down");
        assertNull(EdgeSupport.splashStep(g, 0.5, 0, 0.5, 0.25, 0), "drifts 0.25 but stays on the pillar");
        assertEquals(new io.github.noncontextual.playerecho.brain.core.Vec3(0.5, 0, 0.5), EdgeSupport.splashStep(g, 0.85, 0, 0.5, 0.26, 0), "drifts off the edge");
        assertEquals(new io.github.noncontextual.playerecho.brain.core.Vec3(0.5, 0, 0.5), EdgeSupport.splashStep(g, 1.1, 0, 0.5, 0, 0), "centre past the edge, hanging by the box");
        assertNull(EdgeSupport.splashStep(g, 2.5, 0, 2.5, 0, 0), "nothing under the box at all: no step to give");
    }

    @Test
    void centerPastEdgeOverVoidIsBlocked() {
        PathSearchTest.Grid g = pillar();
        assertTrue(EdgeSupport.supportedAt(g, 1.05, 0, 0.5, 3, 16), "box still on the pillar now");
        assertTrue(EdgeSupport.cliffAhead(g, 1.05, 0, 0.5, 1, 0, EdgeSupport.AHEAD, 3, 16), "walking further out falls");
        assertEquals((int) Math.floor(1.05 + 0.6), (int) Math.floor(1.05), "the 0.7.8 rule saw its own column ahead and let it pass");
        assertFalse(EdgeSupport.cliffAhead(g, 1.05, 0, 0.5, -1, 0, EdgeSupport.AHEAD, 3, 16), "walking back onto the pillar is fine");
    }

    /** 垫高跳在空中（最高点脚高 1.2，floor = 1），按朝外的键：四邻列往下 maxFall + 1 格都没有地面，要拦 */
    @Test
    void pillarJumpInAirOutwardIsBlocked() {
        PathSearchTest.Grid g = pillar();
        g.set(0, 0, 0, Cell.SOLID);   // 刚垫好的一块，顶面 y = 1
        for (double[] d : new double[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            assertTrue(EdgeSupport.cliffAhead(g, 0.5, 1, 0.5, d[0], d[1], EdgeSupport.AHEAD, 4, 16), "dir " + d[0] + "," + d[1]);
        }
    }

    /** 平地上走不拦；潜行搭路到边（前推 0.35）碰撞箱还压在本列上，不拦 */
    @Test
    void flatGroundAndSneakingToTheEdgePass() {
        PathSearchTest.Grid flat = new PathSearchTest.Grid();
        assertFalse(EdgeSupport.cliffAhead(flat, 0.5, 0, 0.5, 1, 0, EdgeSupport.AHEAD, 3, 16));
        PathSearchTest.Grid g = pillar();
        assertFalse(EdgeSupport.cliffAhead(g, 0.5, 0, 0.5, 1, 0, EdgeSupport.AHEAD_SNEAK, 3, 16), "sneaking to the edge keeps the box on the block");
        assertTrue(EdgeSupport.cliffAhead(g, 0.5, 0, 0.5, 1, 0, EdgeSupport.AHEAD, 3, 16), "not sneaking: the box would hang past the edge");
    }

    /** 往下 2 格有地面（≤ maxFall 3）照旧放行；墙不算悬崖 */
    @Test
    void shortDropAndWallsAreNotCliffs() {
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        g.box(1, -2, -3, 4, -1, 3, Cell.OPEN);
        assertFalse(EdgeSupport.cliffAhead(g, 0.5, 0, 0.5, 1, 0, EdgeSupport.AHEAD, 3, 16), "2-block drop is a legal descend");
        assertTrue(EdgeSupport.cliffAhead(g, 0.5, 0, 0.5, 1, 0, EdgeSupport.AHEAD, 1, 16), "with maxFall 1 it is a cliff");
        PathSearchTest.Grid w = pillar();
        w.box(1, 0, -1, 1, 1, 1, Cell.SOLID);
        assertFalse(EdgeSupport.cliffAhead(w, 0.5, 0, 0.5, 1, 0, EdgeSupport.AHEAD, 3, 16), "a wall ahead blocks the body, not a cliff");
    }

    /** AC-STUCK-4：落点格四邻（正交、斜角）任意有柱子，偏移后的瞄准点离每一根柱子所在列 ≥ 0.35 格；挡着的那面 ≥ 0.65 格（对面空时） */
    @Test
    void ac_stuck_4_pearl_landing_keepsClearOfColumns() {
        int[][] nb = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        for (int mask = 0; mask < 256; mask++) {
            PathSearchTest.Grid g = new PathSearchTest.Grid();
            for (int i = 0; i < 8; i++) if ((mask >> i & 1) != 0) g.box(nb[i][0], 0, nb[i][1], nb[i][0], 2, nb[i][1], Cell.SOLID);
            double[] off = EdgeSupport.landingOffset(g, 0, 0, 0);
            double px = 0.5 + off[0], pz = 0.5 + off[1];
            for (int i = 0; i < 8; i++) {
                if ((mask >> i & 1) == 0) continue;
                double dx = Math.max(Math.max(nb[i][0] - px, px - (nb[i][0] + 1)), 0), dz = Math.max(Math.max(nb[i][1] - pz, pz - (nb[i][1] + 1)), 0);
                assertTrue(Math.hypot(dx, dz) >= 0.35 - 1e-9, "mask " + mask + " column " + i + " at " + Math.hypot(dx, dz));
            }
            if ((mask & 3) == 2) assertEquals(0.65, px, 1e-9, "west pillar only: aim 0.65 from it");
        }
    }

    /** melee_edge_1207 §2.4：dropColumn 改成 dropDepth 的包装后逐分支等价（对照改前的实现，随机列 × maxFall 0..maxFallWater + 2） */
    @Test
    void dropDepthMatchesTheLegacyDropColumn() {
        int[] kinds = {Cell.OPEN, Cell.SOLID, Cell.WATER, Cell.OPEN | Cell.WATER, Cell.AVOID, Cell.SOLID | Cell.AVOID, Cell.SOLID | Cell.TALL, Cell.TALL,
                Cell.LOW, Cell.LOW | Cell.SOLID, Cell.PORTAL, Cell.DOOR, Cell.SLOW, Cell.CLIMB, Cell.WEB};
        java.util.Random r = new java.util.Random(1207);
        int branches = 0;
        java.util.Set<Integer> depths = new java.util.HashSet<>();
        for (int i = 0; i < 20000; i++) {
            int[] col = new int[24];
            for (int j = 0; j < col.length; j++) col[j] = r.nextInt(3) == 0 ? kinds[r.nextInt(kinds.length)] : Cell.OPEN;
            int term = r.nextInt(8) == 0 ? r.nextInt(col.length) : -1;
            BlockGrid g = new BlockGrid() {
                @Override public int cell(int x, int y, int z) {
                    if (x != 0 || z != 0) return Cell.OPEN;
                    int j = 3 - y;
                    return j < 0 ? Cell.OPEN : j >= col.length ? Cell.SOLID : col[j];
                }
                @Override public int breakTicks(int x, int y, int z) { return NO_BREAK; }
                @Override public boolean hasBlocks() { return false; }
                @Override public boolean terminal(int x, int y, int z) { return x == 0 && z == 0 && 3 - y == term; }
            };
            for (int mfw : new int[]{1, 3, 16}) {
                int d = EdgeSupport.dropDepth(g, 0, 0, 0, mfw);
                depths.add(Math.min(d, 99));
                for (int mf = 0; mf <= mfw + 2; mf++) {
                    assertEquals(legacyDropColumn(g, 0, 0, 0, mf, mfw), EdgeSupport.dropColumn(g, 0, 0, 0, mf, mfw), "case " + i + " maxFall " + mf + " water " + mfw);
                    branches++;
                }
            }
        }
        assertTrue(depths.contains(0) && depths.contains(2) && depths.contains(99), "depth spread " + depths);
        assertTrue(branches > 100000);
    }

    /** 改前的 dropColumn（a908fe126），只作对照 */
    private static boolean legacyDropColumn(BlockGrid g, int bx, int y, int bz, int maxFall, int maxFallWater) {
        if (!Cell.feet(g.cell(bx, y, bz))) return false;
        for (int k = 0; k <= maxFallWater; k++) {
            if (g.terminal(bx, y - k, bz)) return false;
            if (Moves.standable(g, bx, y - k, bz)) return k > maxFall && !Cell.has(g.cell(bx, y - k, bz), Cell.WATER);
            int below = g.cell(bx, y - k - 1, bz);
            if (Cell.has(below, Cell.WATER)) return false;
            if (Cell.has(below, Cell.SOLID) && Cell.hazard(below)) return k > maxFall;
            if (!Cell.feet(below)) return k >= maxFall || Cell.hazard(below) || !Cell.floor(below) && !Cell.has(below, Cell.TALL);
        }
        return true;
    }

    /** 两格台阶：落差 2；墙 0；水 0；没有碰撞的危险格摔不到底 */
    @Test
    void dropDepthCountsBlocks() {
        PathSearchTest.Grid g = new PathSearchTest.Grid().box(1, -2, 0, 1, -1, 0, Cell.OPEN);
        assertEquals(0, EdgeSupport.dropDepth(g, 0, 0, 0, 16), "flat");
        assertEquals(2, EdgeSupport.dropDepth(g, 1, 0, 0, 16), "two-block step");
        assertEquals(0, EdgeSupport.dropDepth(new PathSearchTest.Grid().set(0, 0, 0, Cell.SOLID), 0, 0, 0, 16), "wall");
        assertEquals(EdgeSupport.BOTTOMLESS, EdgeSupport.dropDepth(new PathSearchTest.Grid().set(0, -1, 0, Cell.AVOID), 0, 0, 0, 16), "lava");
        assertEquals(EdgeSupport.BOTTOMLESS, EdgeSupport.dropDepth(pillar(), 1, 0, 0, 16), "void beside the pillar");
    }
}
