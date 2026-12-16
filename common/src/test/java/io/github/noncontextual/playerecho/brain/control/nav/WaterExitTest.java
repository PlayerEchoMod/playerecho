package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.control.route.ExitClaimTable;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearchTest.Grid;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 出水（docs/design/water_exit.md）：出口的种类、路、气、放块出口、目的地投到干地 */
class WaterExitTest {
    static final WaterExit.Caps DIVER = new WaterExit.Caps(true, Swim.SPRINT_SWIM, 300, 260, 40, false);
    static final WaterExit.Caps FLOATER = new WaterExit.Caps(false, Moves.SWIM, 300, 140, 160, false);

    /** 运河：水 x 0..5、z −30..30、y 0..5（水面那格 y 5），两岸实心 y 0..9（脚高 10，水面以上 4 格墙）；stairs ≥ 0 时 x 0..1、z stairs..stairs+4 是台阶（脚高 6..10） */
    static Grid canal(int stairs) {
        Grid g = new Grid().box(-6, 0, -31, 11, 9, 31, Cell.SOLID).box(0, 0, -30, 5, 5, 30, Cell.WATER).box(0, 6, -30, 5, 12, 30, Cell.OPEN);
        if (stairs >= 0) for (int k = 0; k <= 4; k++) g.box(0, 0, stairs + k, 1, 5 + k, stairs + k, Cell.SOLID);
        return g;
    }

    @Test
    void canalExitIsTheFirstStairStepAlongTheCanal() {
        Grid g = canal(20);
        long s = WaterExit.start(g, true, 3, 5.4, 0);
        assertEquals(Moves.pack(3, 5, 0), s);
        WaterExit.Exit e = WaterExit.plan(g, 3, 5, 0, -20, 10, 0, DIVER);
        assertNotNull(e);
        assertEquals(WaterExit.Kind.BANK, e.kind());
        assertEquals(20, e.z(), "the first step of the stairs: " + e);
        assertEquals(6, e.y());
        long last = e.route()[e.route().length - 1];
        assertEquals(1, Math.abs(Moves.unpackX(last) - e.x()) + Math.abs(Moves.unpackZ(last) - e.z()), "the last water node is next to the step");
        // 路上每一格都是水面节点（不往运河底下走）
        for (long r : e.route()) assertEquals(5, Moves.unpackY(r));
    }

    @Test
    void walledCanalWithoutBlocksHasNoExitAndWithBlocksPlacesAStepAgainstTheWall() {
        Grid g = canal(-1);
        assertNull(WaterExit.plan(g, 3, 5, 0, -20, 10, 0, DIVER), "no bank, no blocks, no digging allowed: no exit");
        WaterExit.Caps place = new WaterExit.Caps(true, Swim.SPRINT_SWIM, 300, 260, 40, true);
        WaterExit.Exit e = WaterExit.plan(g, 3, 5, 0, -20, 10, 0, place);
        assertNotNull(e);
        assertEquals(WaterExit.Kind.PLACE, e.kind());
        int px = Moves.unpackX(e.place()), pz = Moves.unpackZ(e.place());
        assertEquals(5, Moves.unpackY(e.place()));
        assertTrue(px == 0 || px == 5, "against a wall: " + e);
        assertEquals(px, e.x());
        assertEquals(6, e.y());
        assertEquals(pz, e.z());
        long last = e.route()[e.route().length - 1];
        assertEquals(1, Math.abs(Moves.unpackX(last) - px) + Math.abs(Moves.unpackZ(last) - pz), "stands next to the cell it places into");
    }

    /** 没有方块、墙挖得动：对着墙挖一个两格高的缺口（水面上一格、两格），站进去就出水 */
    @Test
    void walledCanalWithoutBlocksDigsANotchIntoTheWall() {
        Grid g = canal(-1);
        g.breakable(-6, 0, -31, -1, 9, 31, 5).breakable(6, 0, -31, 11, 9, 31, 5);
        WaterExit.Caps dig = new WaterExit.Caps(true, Swim.SPRINT_SWIM, 300, 260, 40, false, 300, null);
        WaterExit.Exit e = WaterExit.plan(g, 3, 5, 0, -20, 10, 0, dig);
        assertNotNull(e);
        assertEquals(WaterExit.Kind.DIG, e.kind(), e.toString());
        assertTrue(e.x() == -1 || e.x() == 6, "into a wall: " + e);
        assertEquals(6, e.y(), "the notch floor is the wall block at the water surface");
        assertEquals(2, e.dig().length);
        assertEquals(Moves.pack(e.x(), 6, e.z()), e.dig()[0], "lower cell first");
        assertEquals(Moves.pack(e.x(), 7, e.z()), e.dig()[1]);
        long last = e.approach();
        assertEquals(1, Math.abs(Moves.unpackX(last) - e.x()) + Math.abs(Moves.unpackZ(last) - e.z()), "digs from the water cell next to the notch");
        // 西墙离目标近（目标 x −20）：挖西墙
        assertEquals(-1, e.x(), e.toString());
        // 漂着挖不动（每格 5 × 5 = 25 tick，上限 20）：没有出口
        assertNull(WaterExit.plan(g, 3, 5, 0, -20, 10, 0, new WaterExit.Caps(true, Swim.SPRINT_SWIM, 300, 260, 40, false, 20, null)));
    }

    @Test
    void aBankOrAPlaceStepAlwaysBeatsDigging() {
        Grid g = canal(26);
        g.breakable(-6, 0, -31, -1, 9, 31, 1).breakable(6, 0, -31, 11, 9, 31, 1);
        WaterExit.Caps dig = new WaterExit.Caps(true, Swim.SPRINT_SWIM, 300, 260, 40, false, 300, null);
        assertEquals(WaterExit.Kind.BANK, WaterExit.plan(g, 3, 5, 0, -20, 10, 0, dig).kind(), "the stairs 26 away, not a notch next to the soldier");
        WaterExit.Caps both = new WaterExit.Caps(true, Swim.SPRINT_SWIM, 300, 260, 40, true, 300, null);
        assertNotEquals(WaterExit.Kind.DIG, WaterExit.plan(canal(-1).breakable(-6, 0, -31, -1, 9, 31, 1), 3, 5, 0, -20, 10, 0, both).kind());
    }

    /** 认领：别人已经要上这一级台阶（早到）就排队；排得太久去另一格；别人要在某格水里放块，别的出口不从那格上去也不在那里放 */
    @Test
    void claimedExitsQueueAndExclusiveCellsAreSkipped() {
        Grid g = canal(20);
        ExitClaimTable t = new ExitClaimTable();
        java.util.UUID me = new java.util.UUID(0, 1), a = new java.util.UUID(0, 2), b = new java.util.UUID(0, 3);
        WaterExit.Exit free = WaterExit.plan(g, 3, 5, 0, -20, 10, 0, DIVER);
        int now = 1000;
        // a、b 都比我早到一点、要上同一格台阶：一个接一个各占 SERVICE，我要等到第二个让开
        double arrive = now + free.swim();
        t.claim("w", a, free.stand(), free.approach(), WaterExit.NO, false, arrive - 5, now);
        t.claim("w", b, free.stand(), free.approach(), WaterExit.NO, false, arrive - 2, now);
        assertEquals(2 * ExitClaimTable.SERVICE - 5, t.bankWait("w", me, free.stand(), free.approach(), arrive, now), 1e-6, "two ahead, one after the other");
        // 早到很多的人在我到之前就上去了：不用等
        assertEquals(0, t.bankWait("w", me, free.stand(), free.approach(), arrive + 2 * ExitClaimTable.SERVICE, now), 1e-6);
        WaterExit.Exit queued = WaterExit.plan(g, 3, 5, 0, -20, 10, 0, caps(t, me, now));
        assertNotNull(queued);
        assertNotEquals(free.stand(), queued.stand(), "the other cell of the 2-wide step: " + queued);
        // 后到的人不影响先到的
        assertEquals(0, t.bankWait("w", a, free.stand(), free.approach(), arrive - 5, now), 1e-6);
        // 有人要在这一格水里放块：从这一格上岸的出口不能用；放块的那一格只许一个人
        ExitClaimTable u = new ExitClaimTable();
        u.claim("w", a, Moves.pack(0, 6, 5), Moves.pack(1, 5, 5), Moves.pack(0, 5, 5), true, now + 5, now);
        assertFalse(u.workFree("w", me, Moves.pack(0, 5, 5), Moves.pack(0, 6, 5), Moves.pack(0, 5, 4), now));
        assertEquals(Double.POSITIVE_INFINITY, u.bankWait("w", me, Moves.pack(0, 6, 4), Moves.pack(0, 5, 5), now, now));
        // 墙边隔一格的另一个放块出口、贴着同一格水动手：不许（两人挤在一格水里，身子互相挡着对方要放的格）；贴着别的水格可以
        assertFalse(u.workFree("w", me, Moves.pack(2, 5, 5), Moves.pack(2, 6, 5), Moves.pack(1, 5, 5), now));
        assertTrue(u.workFree("w", me, Moves.pack(2, 5, 5), Moves.pack(2, 6, 5), Moves.pack(2, 5, 4), now));
        assertTrue(u.workFree("w", a, Moves.pack(0, 5, 5), Moves.pack(0, 6, 5), Moves.pack(1, 5, 5), now), "the claimant itself");
        // TTL：不续就失效
        assertTrue(u.workFree("w", me, Moves.pack(0, 5, 5), Moves.pack(0, 6, 5), Moves.pack(0, 5, 4), now + ExitClaimTable.TTL + 1));
        u.claim("w", a, Moves.pack(0, 6, 5), Moves.pack(1, 5, 5), Moves.pack(0, 5, 5), true, now + 5, now);
        u.release(a);
        assertTrue(u.workFree("w", me, Moves.pack(0, 5, 5), Moves.pack(0, 6, 5), Moves.pack(1, 5, 5), now));
        assertEquals(0, u.size());
    }

    private static WaterExit.Caps caps(ExitClaimTable t, java.util.UUID me, int now) {
        return new WaterExit.Caps(true, Swim.SPRINT_SWIM, 300, 260, 40, false, 0, new WaterExit.Contest() {
            @Override
            public double bank(long stand, long approach, double arrive) {
                return t.bankWait("w", me, stand, approach, now + arrive, now);
            }

            @Override
            public boolean work(long work, long stand, long approach) {
                return t.workFree("w", me, work, stand, approach, now);
            }
        });
    }

    @Test
    void aBankWithinReachBeatsPlacingAStepAndPillaringUpTheWall() {
        WaterExit.Caps place = new WaterExit.Caps(true, Swim.SPRINT_SWIM, 300, 260, 40, true);
        assertEquals(WaterExit.Kind.BANK, WaterExit.plan(canal(6), 3, 5, 0, 3, 10, 0, place).kind());
        // 4 格高的墙 ≈ 4 × 79 tick 的垫高：比游 26 格还贵，26 格外的台阶照样去
        assertEquals(WaterExit.Kind.BANK, WaterExit.plan(canal(26), 3, 5, 0, 3, 10, 0, place).kind());
    }

    /** 淹到顶的天花板：水 y 0..3，y 4 实心，只在 x 8..9、z 0 有洞（洞里 y 4 是水、上面空气），洞东边 x ≥ 10 是岸（脚高 5） */
    static Grid ceiling() {
        return new Grid().box(-10, 0, -10, 20, 4, 10, Cell.SOLID).box(-8, 0, -8, 9, 3, 8, Cell.WATER).box(8, 4, 0, 9, 4, 0, Cell.WATER);
    }

    @Test
    void underAFloodedCeilingWithEnoughAirGoStraightToTheBankThroughTheHole() {
        Grid g = ceiling();
        long s = WaterExit.start(g, true, 0, 2.3, 0);
        assertEquals(Moves.pack(0, 2, 0), s, "R1126 H9: the start is the diver's own cell; plan climbs to the cell under the ceiling");
        WaterExit.Exit e = WaterExit.plan(g, 0, 3, 0, 14, 5, 0, DIVER);
        assertNotNull(e);
        assertEquals(WaterExit.Kind.BANK, e.kind(), e.toString());
        // 洞东边的岸或天花板顶上（天花板顶也是干地）
        assertTrue(e.x() >= 8, e.toString());
        assertEquals(5, e.y());
        assertEquals(8, e.firstCovered());
    }

    @Test
    void underAFloodedCeilingWithLittleAirTheExitIsTheNearestAirEvenWithAirZero() {
        Grid g = ceiling();
        WaterExit.Caps low = new WaterExit.Caps(true, Swim.SPRINT_SWIM, 0, 260, 40, false);
        WaterExit.Exit e = WaterExit.plan(g, 0, 3, 0, 14, 5, 0, low);
        assertNotNull(e);
        assertEquals(WaterExit.Kind.AIR, e.kind());
        assertEquals(8, e.x());
        assertEquals(4, e.y());
        assertEquals(0, e.z());
    }

    @Test
    void floatersUnderTheCeilingUseTwoHighCellsAndStillFindTheHole() {
        Grid g = ceiling();
        long s = WaterExit.start(g, false, 0, 2.2, 0);
        assertEquals(Moves.pack(0, 2, 0), s, "standing pose needs the head cell: the top body cell is one under the ceiling");
        WaterExit.Exit e = WaterExit.plan(g, 0, 2, 0, 14, 5, 0, FLOATER);
        assertNotNull(e);
        assertEquals(WaterExit.Kind.BANK, e.kind(), e.toString());
        long last = e.route()[e.route().length - 1];
        assertEquals(4, Moves.unpackY(last), "rises into the hole column");
    }

    /** 睡莲：水 y 0..4（水面那格 y 4），(x + z) % 3 ≠ 0 的格 y 5 是睡莲（LOW） */
    static Grid lily() {
        Grid g = new Grid().box(-12, 0, -12, 12, 4, 12, Cell.SOLID).box(-10, 0, -10, 10, 4, 10, Cell.WATER);
        for (int x = -10; x <= 10; x++) for (int z = -10; z <= 10; z++) if (Math.floorMod(x + z, 3) != 0) g.set(x, 5, z, Cell.LOW);
        return g;
    }

    @Test
    void underLilyPadsTheCellIsNotBreathableAndTheRouteGoesToTheBank() {
        Grid g = lily();
        assertFalse(WaterExit.breathable(g, 1, 4, 0));
        assertTrue(WaterExit.breathable(g, 0, 4, 0));
        long s = WaterExit.start(g, false, 1, 3.2, 0);
        assertEquals(Moves.pack(1, 3, 0), s, "standing pose under a pad: top body cell is under the surface cell");
        WaterExit.Exit e = WaterExit.plan(g, 1, 3, 0, 16, 5, 0, FLOATER);
        assertNotNull(e);
        assertEquals(WaterExit.Kind.BANK, e.kind());
        assertEquals(11, e.x());
    }

    @Test
    void upToAirLooksAtEveryColumnUnderTheHitbox() {
        Grid g = lily();
        assertEquals(2, WaterExit.upToAir(g, 0, 0, 3, 0, 0), "open column: the eye cell and one more are water");
        assertEquals(-1, WaterExit.upToAir(g, 0, 1, 3, 0, 0), "the hitbox reaches under a pad in x = 1");
        assertEquals(-1, WaterExit.upToAir(ceiling(), 0, 0, 2, 0, 0));
    }

    @Test
    void aGoalOnTheWaterProjectsToTheNearestDryCell() {
        Grid g = new Grid().box(-10, 0, -10, 10, 4, 10, Cell.SOLID).box(-5, 0, -5, 5, 4, 5, Cell.WATER);
        long d = WaterExit.dryNear(g, 0, 5, 0, 8);
        assertNotEquals(WaterExit.NO, d);
        assertEquals(6, Math.max(Math.abs(Moves.unpackX(d)), Math.abs(Moves.unpackZ(d))));
        assertEquals(5, Moves.unpackY(d));
        assertEquals(WaterExit.NO, WaterExit.dryNear(g, -8, 5, 0, 8), "dry goal stays");
        Grid lake = new Grid().box(-30, 0, -30, 30, 5, 30, Cell.WATER);
        assertEquals(WaterExit.NO, WaterExit.dryNear(lake, 0, 6, 0, 8), "a leader in the middle of a lake: no dry cell near, keep the water goal");
        // 一格深的浅水（踩着底、头在外面）不是深水：照原样站，不投（复核 11-15：小溪、沼泽里的阵位不往岸上挤）
        Grid stream = new Grid().box(-10, 0, -10, 10, 4, 10, Cell.SOLID).box(-2, 4, -10, 2, 4, 10, Cell.WATER);
        assertEquals(WaterExit.NO, WaterExit.dryNear(stream, 0, 5, 0, 8));
        assertEquals(Integer.MIN_VALUE, WaterExit.deepAt(stream, 0, 5, 0));
        assertFalse(WaterExit.headUnder(stream, 0, 4, 0));
        assertEquals(4, WaterExit.deepAt(g, 0, 5, 0));
        assertTrue(WaterExit.headUnder(g, 0, 3, 0));
    }

    /**
     * AC-SWIM-5 的形状：西池 x 0..4、东池 x 66..70（水 y 0..2，岸 y 0..2 实心、脚高 3），之间一条 60 格长、一格见方、整段盖着的水下通道（x 5..65、y 1）。
     * 目标在东岸：直线穿过岩石，回西岸的估计要按 BLOCKED 算，气够（水下呼吸）就走通道去东岸；气不够只能回西岸
     */
    @Test
    void aLongCoveredTunnelWinsOverTheNearBankWhenTheLineRunsThroughRock() {
        Grid g = new Grid().box(-4, 0, -6, 76, 12, 6, Cell.SOLID).box(0, 0, -2, 4, 2, 2, Cell.WATER).box(0, 3, -2, 4, 12, 2, Cell.OPEN)
                .box(66, 0, -2, 70, 2, 2, Cell.WATER).box(66, 3, -2, 70, 12, 2, Cell.OPEN).box(5, 1, 0, 65, 1, 0, Cell.WATER)
                .box(-4, 3, -6, -1, 12, 6, Cell.OPEN).box(71, 3, -6, 76, 12, 6, Cell.OPEN);
        WaterExit.Caps resp = new WaterExit.Caps(true, Swim.SPRINT_SWIM, 1020, 980, 40, false);
        WaterExit.Exit e = WaterExit.plan(g, 2, 2, 0, 73, 3, 0, resp);
        assertNotNull(e);
        assertEquals(WaterExit.Kind.BANK, e.kind());
        assertTrue(e.x() > 65, "east bank through the tunnel: " + e);
        WaterExit.Exit w = WaterExit.plan(g, 2, 2, 0, 73, 3, 0, DIVER);
        assertNotNull(w);
        assertTrue(w.x() < 5, "one breath is not enough for 60 covered cells: back to the west bank: " + w);
    }

    @Test
    void theNodeCapBoundsTheSearch() {
        Grid lake = new Grid().box(-80, 0, -80, 80, 5, 80, Cell.WATER);
        assertNull(WaterExit.plan(lake, 0, 5, 0, 60, 6, 0, DIVER, 48, 500));
        assertTrue(WaterExit.lastNodes <= 500, "nodes " + WaterExit.lastNodes);
    }

    /** Moves（漂在水里不挖）：运河水面节点、目标在 10 格高的岸上、墙能挖：第二阶段不出 BREAK；站在浅水底上照旧能挖 */
    @Test
    void noBreakEdgesFromANodeAfloatInWater() {
        Grid g = canal(-1);
        g.breakable(-6, 0, -31, -1, 9, 31, 5);
        boolean[] dig = {false};
        Moves.expand(g, PathSearchTest.P, 0, 5, 0, true, false, Moves.Style.NONE, (x, y, z, cost, kind, e) -> dig[0] |= kind == Moves.Kind.BREAK);
        assertFalse(dig[0], "afloat at the canal surface");
        Grid shallow = new Grid().box(0, 0, 0, 0, 0, 0, Cell.WATER).breakable(1, 0, 0, 1, 1, 0, 5);
        boolean[] dig2 = {false};
        Moves.expand(shallow, PathSearchTest.P, 0, 0, 0, true, false, Moves.Style.NONE, (x, y, z, cost, kind, e) -> dig2[0] |= kind == Moves.Kind.BREAK);
        assertTrue(dig2[0], "standing on the floor in one-deep water digs as on land");
    }
}
