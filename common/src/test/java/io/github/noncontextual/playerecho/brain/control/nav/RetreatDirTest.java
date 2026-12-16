package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** first_principles_1104 D1 / S2-1：公用"往哪退"（RetreatDir）。地面顶面 y = 0（PathSearchTest.Grid：y &lt; 0 实心），脚在 y = 0 */
class RetreatDirTest {
    static final int FALL = 3, FALL_WATER = 16;

    static RetreatDir.Dir pick(PathSearchTest.Grid g, double x, double z, double ax, double az) {
        return RetreatDir.pick(g, x, 0, z, ax, az, FALL, FALL_WATER);
    }

    /** 两格高的墙 */
    static PathSearchTest.Grid wall(PathSearchTest.Grid g, int x0, int z0, int x1, int z1) {
        return g.box(x0, 0, z0, x1, 1, z1, Cell.SOLID);
    }

    @Test
    void openGroundBacksStraightAway() {
        var d = pick(new PathSearchTest.Grid(), 0.5, 0.5, 3, 0);
        assertNotNull(d);
        assertEquals(1, d.x(), 1e-9);
        assertEquals(0, d.z(), 1e-9);
    }

    /** 背靠一面墙（x = 1 整列）、对手在 −x：直退和斜退都会撞墙，取贴墙横移（与远离夹角 90°） */
    @Test
    void wallBehindSlidesAlongIt() {
        var g = wall(new PathSearchTest.Grid(), 1, -8, 1, 8);
        var d = pick(g, 0.5, 0.5, 1, 0);
        assertNotNull(d);
        assertEquals(0, d.x(), 1e-9, "no component into the wall");
        assertEquals(1, Math.abs(d.z()), 1e-9);
        // 贴着墙站（碰撞箱正好碰到墙面）也照样能横移
        var touching = pick(g, 0.7, 0.5, 1, 0);
        assertNotNull(touching);
        assertEquals(0, touching.x(), 1e-9);
    }

    /** 墙角：身后（+x）和一侧（+z）都是墙、对手在 −x：只剩 −z 那一侧 */
    @Test
    void cornerTakesTheOpenSide() {
        var g = wall(wall(new PathSearchTest.Grid(), 1, -8, 1, 8), -8, 1, 1, 1);
        var d = pick(g, 0.5, 0.5, 1, 0);
        assertNotNull(d);
        assertEquals(0, d.x(), 1e-9);
        assertEquals(-1, d.z(), 1e-9);
        // 对手正对墙角（远离向量指向角里）：±90° 内每个方向都有朝墙的分量 → 全堵
        assertNull(pick(g, 0.5, 0.5, 1, 1));
    }

    /** 一格宽的走廊（z = ±1 是墙）：远离向量斜 16.7° 也取沿走廊的方向，偏得出走廊的方向不取 */
    @Test
    void corridorFollowsItsAxis() {
        var g = wall(wall(new PathSearchTest.Grid(), -10, 1, 10, 1), -10, -1, 10, -1);
        var d = pick(g, 0.5, 0.5, 1, 0.3);
        assertNotNull(d);
        assertTrue(d.x() > 0.99, "along the corridor, got " + d);
        // 碰撞箱在 2 格内横向偏出 0.2 就擦墙
        assertTrue(Math.abs(d.z()) * RetreatDir.AHEAD <= 0.2 + 1e-9, "stays inside the corridor, got " + d);
    }

    /** 四面墙围死（1 × 1 坑）：全堵返回 null，调用方改横移 */
    @Test
    void fullyBlockedReturnsNull() {
        var g = wall(wall(wall(wall(new PathSearchTest.Grid(), 1, -1, 1, 1), -1, -1, -1, 1), -1, 1, 1, 1), -1, -1, 1, -1);
        assertNull(pick(g, 0.5, 0.5, 1, 0));
        assertNull(pick(g, 0.5, 0.5, 0, 0), "zero away vector");
    }

    /** 身后是悬崖（x ≥ 1 整列往下 40 格是空的）：不往下退，沿崖边斜退 / 横移 */
    @Test
    void cliffBehindIsNotTaken() {
        var g = new PathSearchTest.Grid().box(1, -40, -8, 12, -1, 8, Cell.OPEN);
        var d = pick(g, 0.5, 0.5, 1, 0);
        assertNotNull(d);
        // 原版碰撞箱还有一角压在台子上就不掉：最陡只取到 75°（2 格后中心 x = 1.02，碰撞箱 0.72–1.32 仍压着 x = 0 那一列）
        assertTrue(d.x() < 0.3, "never steps over the edge, got " + d);
        assertTrue(EdgeSupport.supportedAt(g, 0.5 + RetreatDir.AHEAD * d.x(), 0, 0.5 + RetreatDir.AHEAD * d.z(), FALL, FALL_WATER));
        // 往下 2 格（≤ maxFall）的坎照常退
        var step = new PathSearchTest.Grid().box(1, -2, -8, 12, -1, 8, Cell.OPEN);
        var s = pick(step, 0.5, 0.5, 1, 0);
        assertNotNull(s);
        assertEquals(1, s.x(), 1e-9);
    }

    /** 身后 1 格起是岩浆地面：危险格不进 */
    @Test
    void hazardBehindIsAvoided() {
        var g = new PathSearchTest.Grid().box(1, -1, -8, 6, -1, 8, Cell.SOLID | Cell.AVOID);
        var d = pick(g, 0.5, 0.5, 1, 0);
        assertNotNull(d);
        assertTrue(d.x() <= 1e-9, "never walks onto the hazard, got " + d);
    }

    /** AC-RETREAT-OPEN-1：空旷平地（墙在 RUN 外）各个远离方向都取正背离，同改前（分数打平取采样顺序在前的） */
    @Test
    void openGroundUnchangedByFreeRunScore() {
        var g = wall(new PathSearchTest.Grid(), 11, -20, 11, 20);
        for (int k = 0; k < 24; k++) {
            double a = Math.toRadians(k * 15), ax = Math.cos(a), az = Math.sin(a);
            var d = pick(new PathSearchTest.Grid(), 0.5, 0.5, ax, az);
            assertEquals(ax, d.x(), 1e-9);
            assertEquals(az, d.z(), 1e-9);
        }
        var d = pick(g, 0.5, 0.5, 1, 0);
        assertEquals(1, d.x(), 1e-9, "wall 10 blocks behind is past RUN");
    }

    /** AC-RETREAT-OPEN-1：正后方 2.5 格处一面 3 格宽的墙（死胡同，前方 2 格还过得去，改前直退）：取绕开墙的 45°，畅通 RUN */
    @Test
    void deadEndAheadTakesTheOpenSide() {
        var g = wall(new PathSearchTest.Grid(), 3, -1, 3, 1);
        assertTrue(RetreatDir.clear(g, 0.5, 0, 0.5, 1, 0, FALL, FALL_WATER), "straight back passes today's 2-block check");
        assertTrue(RetreatDir.run(g, 0.5, 0, 0.5, 1, 0, FALL, FALL_WATER) < RetreatDir.POCKET);
        var d = pick(g, 0.5, 0.5, 1, 0);
        assertEquals(Math.sqrt(0.5), d.x(), 1e-9);
        assertEquals(Math.sqrt(0.5), Math.abs(d.z()), 1e-9);
        assertEquals(RetreatDir.RUN, RetreatDir.run(g, 0.5, 0, 0.5, d.x(), d.z(), FALL, FALL_WATER), 1e-9);
    }

    /** AC-RETREAT-OPEN-1：L 形墙角（x = 3 从 z = −1 往 +z、z = 3 往 −x），对手在 −x −z：斜着退进角里只有 3 格，取顺着 x 墙出口的 −90° */
    @Test
    void lShapedCornerLeavesAlongTheWall() {
        var g = wall(wall(new PathSearchTest.Grid(), 3, -1, 3, 8), -8, 3, 3, 3);
        assertTrue(RetreatDir.clear(g, 0.5, 0, 0.5, Math.sqrt(0.5), Math.sqrt(0.5), FALL, FALL_WATER), "into the corner passes today's check");
        var d = pick(g, 0.5, 0.5, 1, 1);
        assertEquals(Math.sqrt(0.5), d.x(), 1e-9);
        assertEquals(-Math.sqrt(0.5), d.z(), 1e-9);
        assertTrue(RetreatDir.run(g, 0.5, 0, 0.5, d.x(), d.z(), FALL, FALL_WATER) >= RetreatDir.ESCAPE);
    }

    /** 起跳落点：前方 1 格是深坑（> maxFall）或危险格不安全，平地 / 原地安全 */
    @Test
    void landingRejectsLedgeAndHazard() {
        var flat = new PathSearchTest.Grid();
        assertTrue(RetreatDir.landing(flat, 0.5, 0, 0.5, 1, 0, 1, FALL, FALL_WATER));
        assertTrue(RetreatDir.landing(flat, 0.5, 0, 0.5, 0, 0, 1, FALL, FALL_WATER), "no heading");
        var ledge = new PathSearchTest.Grid().box(1, -40, -8, 12, -1, 8, Cell.OPEN);
        assertFalse(RetreatDir.landing(ledge, 0.5, 0, 0.5, 1, 0, 1, FALL, FALL_WATER));
        var lava = new PathSearchTest.Grid().box(1, -1, -8, 6, -1, 8, Cell.SOLID | Cell.AVOID);
        assertFalse(RetreatDir.landing(lava, 0.5, 0, 0.5, 1, 0, 1, FALL, FALL_WATER));
    }
}
