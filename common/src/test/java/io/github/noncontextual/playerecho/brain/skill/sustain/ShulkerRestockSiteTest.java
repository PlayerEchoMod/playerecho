package io.github.noncontextual.playerecho.brain.skill.sustain;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** AC-FIX-C6a：放盒格避开别的玩家捡得到掉落的范围（11-06 ac_flight_supply_mixed 形状 B） */
class ShulkerRestockSiteTest {
    /** 夹具实况：首领站 (10.5, 1, 40.5)，兵脚下格 (10, 1, 41)，原来挑中的是对角格 (11, 1, 41) */
    @Test void leaderAtTheFeetOfTheDiagonalCellCanPick() {
        assertTrue(ShulkerRestock.otherCanPick(11,1,41,10.5,1,40.5));
        for (int i = 0; i < 8; i++) {
            int[] d = ShulkerRestock.SITE_OFFSETS[i];
            assertTrue(ShulkerRestock.otherCanPick(10+d[0],1,41+d[1],10.5,1,40.5), "adjacent ring offset "+i);
        }
    }
    @Test void twoCellsPastTheLeaderIsOutOfReach() {
        // (10, 43) 格心 (10.5, 43.5)，离首领 z 3 格
        assertFalse(ShulkerRestock.otherCanPick(10,1,43,10.5,1,40.5));
        // 按轴量：x 差 2.3 正好够不着、2.2 够得着
        assertFalse(ShulkerRestock.otherCanPick(0,0,0,2.8,0,.5));
        assertTrue(ShulkerRestock.otherCanPick(0,0,0,2.7,0,.5));
    }
    @Test void heightOutsideTheBandIsOutOfReach() {
        assertTrue(ShulkerRestock.otherCanPick(0,10,0,.5,8,.5));
        assertFalse(ShulkerRestock.otherCanPick(0,10,0,.5,7.5,.5));
        assertTrue(ShulkerRestock.otherCanPick(0,10,0,.5,11.4,.5));
        assertFalse(ShulkerRestock.otherCanPick(0,10,0,.5,11.5,.5));
    }
    @Test void firstPlaceableCellOutOfEveryonesReachWins() {
        int feetX = 10, feetZ = 41;
        int pick = ShulkerRestock.pickSite(i -> true, i -> {
            int[] d = ShulkerRestock.SITE_OFFSETS[i];
            return ShulkerRestock.otherCanPick(feetX+d[0],1,feetZ+d[1],10.5,1,40.5);
        });
        assertTrue(pick >= 8, "every adjacent cell is in the leader's reach");
        int[] d = ShulkerRestock.SITE_OFFSETS[pick];
        assertFalse(ShulkerRestock.otherCanPick(feetX+d[0],1,feetZ+d[1],10.5,1,40.5));
        assertArrayEquals(new int[]{0,2}, d);
        // 没有别人时照旧是脚边第一格
        assertEquals(0, ShulkerRestock.pickSite(i -> true, i -> false));
        // 第一格放不下就第二格
        assertEquals(1, ShulkerRestock.pickSite(i -> i != 0, i -> false));
    }
    @Test void whenEveryCellIsCoveredFallsBackToTheFirstAdjacentOne() {
        assertEquals(0, ShulkerRestock.pickSite(i -> true, i -> true));
        assertEquals(3, ShulkerRestock.pickSite(i -> i >= 3, i -> true));
        // 只有隔一格的一圈放得下、又都被罩着：不退到外圈
        assertEquals(-1, ShulkerRestock.pickSite(i -> i >= 8, i -> true));
    }
    @Test void nothingPlaceableIsMinusOne() {
        assertEquals(-1, ShulkerRestock.pickSite(i -> false, i -> false));
    }
    @Test void everyCandidateStaysWithinTwoCells() {
        assertEquals(24, ShulkerRestock.SITE_OFFSETS.length);
        for (int[] d : ShulkerRestock.SITE_OFFSETS) assertTrue(Math.max(Math.abs(d[0]), Math.abs(d[1])) <= 2 && (d[0] != 0 || d[1] != 0));
        for (int i = 0; i < 8; i++) assertEquals(1, Math.max(Math.abs(ShulkerRestock.SITE_OFFSETS[i][0]), Math.abs(ShulkerRestock.SITE_OFFSETS[i][1])));
    }
}
