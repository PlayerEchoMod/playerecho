package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Goal;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Status;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearchTest.Grid;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** R1126 L2（docs/waves/R1126.md）：H10 失败记忆、H6 撤退落水代价、H9 水柱半中间的岸、H11 潜下去从旁边出水 */
class R1126L2Test {
    static final long A = Moves.pack(0, 0, 0), B = Moves.pack(1, 0, 0), C = Moves.pack(0, 0, 1), T = Moves.pack(1, 0, 1);

    // ---------------- H10 ----------------

    @Test
    void failureIntoTheSameCellFromAnotherSideCountsAsTheSameFailure() {
        FailMemory m = new FailMemory();
        m.failEdge(A, T, Moves.Kind.SWIM, 100);
        assertTrue(m.failed(B, T, Moves.Kind.SWIM, 50), "another neighbour stepping into the same cell");
        assertTrue(m.failed(C, T, Moves.Kind.SWIM, 50));
        assertFalse(m.failed(A, T, Moves.Kind.WALK, 50), "another kind of step is still allowed");
        assertEquals(Moves.FAILED, m.penalty(B, T, Moves.Kind.SWIM, 50, Moves.FAILED), 1e-9);
    }

    @Test
    void repeatedFailureOutlastsTheCycleAndEndsInfeasible() {
        FailMemory m = new FailMemory();
        // 录像 13:40 份 JustPeachOcean：同一处每约 180 tick 失败一次，失败期 100 tick
        m.failEdge(A, T, Moves.Kind.SWIM, 100);
        assertFalse(m.any(100), "first failure: plain expiry");
        assertEquals(0, m.penalty(A, T, Moves.Kind.SWIM, 150, Moves.FAILED), 1e-9);
        m.failEdge(B, T, Moves.Kind.SWIM, 280);
        assertEquals(2 * Moves.FAILED, m.penalty(A, T, Moves.Kind.SWIM, 200, Moves.FAILED), 1e-9);
        assertTrue(m.failed(A, T, Moves.Kind.SWIM, 400), "second failure lasts until + the gap since the first (280 + 180)");
        m.failEdge(C, T, Moves.Kind.SWIM, 460);
        assertEquals(Double.POSITIVE_INFINITY, m.penalty(A, T, Moves.Kind.SWIM, 500, Moves.FAILED), "third failure: judged undoable while it lasts");
        assertTrue(m.any(600));
        m.any(460 + 180 + FailMemory.REMEMBER);
        m.failEdge(A, T, Moves.Kind.SWIM, 2000);
        assertEquals(Moves.FAILED, m.penalty(A, T, Moves.Kind.SWIM, 1950, Moves.FAILED), 1e-9, "forgotten after REMEMBER: counting starts over");
    }

    /** 同 McBlockGrid 的失败记忆接法：failPenalty = FailMemory.penalty */
    static final class StrikeGrid implements BlockGrid {
        final Grid base;
        final FailMemory fails = new FailMemory();
        int now;

        StrikeGrid(Grid base) {
            this.base = base;
        }

        @Override public int cell(int x, int y, int z) { return base.cell(x, y, z); }
        @Override public int breakTicks(int x, int y, int z) { return base.breakTicks(x, y, z); }
        @Override public boolean hasBlocks() { return base.hasBlocks(); }
        @Override public int blocks() { return base.blocks(); }
        @Override public boolean anyFailedEdge() { return fails.any(now); }

        @Override
        public double failPenalty(int x, int y, int z, int nx, int ny, int nz, Moves.Kind kind) {
            return fails.penalty(Moves.pack(x, y, z), Moves.pack(nx, ny, nz), kind, now, Moves.FAILED);
        }
    }

    @Test
    void searchDropsAStepAfterStrikesButKeepsTheOnlyRouteBefore() {
        // 1 格宽走廊：唯一的路。失败一次只加代价，照样走；连败 STRIKES 次这一步删掉，搜索穷尽
        Grid g = new Grid().box(-1, 0, -2, 6, 1, -2, Cell.SOLID).box(-1, 0, 0, 6, 1, 0, Cell.SOLID).box(-1, 0, -1, -1, 1, -1, Cell.SOLID);
        StrikeGrid fg = new StrikeGrid(g);
        long to = Moves.pack(3, 0, -1);
        fg.fails.failEdge(Moves.pack(2, 0, -1), to, Moves.Kind.WALK, 100);
        PathSearch s = PathSearchTest.run(fg, 0, 0, -1, new Goal(5, 0, -1, 0), false);
        assertEquals(Status.FOUND, s.status(), "one failure: still the only way");
        fg.fails.failEdge(Moves.pack(2, 0, -1), to, Moves.Kind.WALK, 110);
        fg.fails.failEdge(Moves.pack(2, 0, -1), to, Moves.Kind.WALK, 120);
        s = PathSearchTest.run(fg, 0, 0, -1, new Goal(5, 0, -1, 0), false);
        assertEquals(Status.EXHAUSTED, s.status(), "three failures into (3, 0, -1): undoable, the fallback chain takes over");
    }

    // ---------------- H6 ----------------

    @Test
    void retreatAvoidsADeepWaterHoleWhenTheSideIsOpen() {
        // 正后方（+x）1.5 格外起是 20 格深的井，井底是水；侧面平地
        Grid g = new Grid().box(2, -21, -2, 4, -1, 2, Cell.OPEN).box(2, -24, -2, 4, -21, 2, Cell.WATER);
        var d = RetreatDir.pick(g, 0.5, 0, 0.5, 1, 0, 3, 64);
        assertNotNull(d);
        assertTrue(Math.abs(d.z()) > 0.5, "the climb back out of the well costs more than going sideways: " + d);
        double back = RetreatDir.climbBack(g, 0.5, 0, 0.5, 1, 0, 8, 3, 64);
        assertTrue(back > 20 * Math.max(0, io.github.noncontextual.playerecho.brain.control.route.Primitives.JUMP_UP - io.github.noncontextual.playerecho.brain.control.route.Primitives.SPRINT),
                "climb back = Primitives.walkRest from the water up 20: " + back);
        assertEquals(0, RetreatDir.climbBack(new Grid(), 0.5, 0, 0.5, 1, 0, 8, 3, 64), 1e-9, "flat ground: nothing to climb");
    }

    @Test
    void retreatStillTakesTheWaterHoleWhenItIsTheOnlyWay() {
        Grid g = new Grid().box(2, -21, -2, 4, -1, 2, Cell.OPEN).box(2, -24, -2, 4, -21, 2, Cell.WATER)
                .box(-3, 0, -1, 1, 1, -1, Cell.SOLID).box(-3, 0, 1, 1, 1, 1, Cell.SOLID).box(-1, 0, 0, -1, 1, 0, Cell.SOLID);
        var d = RetreatDir.pick(g, 0.5, 0, 0.5, 1, 0, 3, 64);
        assertNotNull(d, "a cost, not a ban");
        assertTrue(d.x() > 0.9, d.toString());
    }

    @Test
    void floatingInAOneDeepPondTheBankOneUpIsADirectionForClimbers() {
        // 1 格深的水 x −1..1、z −1..1（y 0，脚下 y −1 实心），四周岸顶 y 0 实心（脚高 1）：脚这一层 2 格内四面都碰岸
        Grid g = new Grid().box(-6, 0, -6, 6, 0, 6, Cell.SOLID).box(-1, 0, -1, 1, 0, 1, Cell.WATER);
        assertNull(RetreatDir.pick(g, 0.5, 0, 0.5, 1, 0, 3, 64), "foot level: every way is a 1-block bank");
        var d = RetreatDir.pickClimb(g, 0.5, 0, 0.5, 1, 0, 3, 64);
        assertNotNull(d);
        assertEquals(1, d.up());
        assertTrue(d.x() > 0.5, d.toString());
        var open = RetreatDir.pickClimb(new Grid(), 0.5, 0, 0.5, 1, 0, 3, 64);
        assertEquals(0, open.up(), "flat ground needs no climb");
    }

    // ---------------- H9 ----------------

    /** 一列 1 × 1 的水柱 x 0、z 0、y 0..20（四周实心）；x −1 那边 y 4 是一格岸（脚下实心、头上空），顶上 y 21 起是空气、x 1 那边 y 21 是岸 */
    static Grid column() {
        return new Grid().box(-3, -1, -3, 3, 20, 3, Cell.SOLID).box(0, 0, 0, 0, 20, 0, Cell.WATER)
                .box(-2, 4, 0, -1, 5, 0, Cell.OPEN).box(-3, 21, -3, 3, 26, 3, Cell.OPEN);
    }

    @Test
    void deepInAColumnTheStartIsTheSoldiersCellAndTheSideBankIsSeen() {
        Grid g = column();
        long s = WaterExit.start(g, false, 0, 3.2, 0);
        assertEquals(Moves.pack(0, 3, 0), s, "the soldier's own cell, not the top of the column");
        WaterExit.Exit e = WaterExit.plan(g, 0, 3, 0, -6, 4, 0, WaterExitTest.FLOATER);
        assertNotNull(e);
        assertEquals(WaterExit.Kind.BANK, e.kind(), e.toString());
        assertEquals(-1, e.x());
        assertEquals(4, e.y(), "the bank one up on the side, not the top 17 up");
        assertEquals(Moves.SWIM, e.swim(), 1e-9, "eta counts the one cell up");
        assertTrue(WaterExit.valid(g, e, WaterExitTest.FLOATER), "a same-height bank under water is valid");
    }

    @Test
    void reflexEscapeInAColumnPrefersTheSideWalkOutOverTheTop() {
        // SwimControl.escapeRoute 的调法：目标 = 自己、气 0（只要 AIR）
        WaterExit.Exit e = WaterExit.plan(column(), 0, 3, 0, 0, 3, 0, new WaterExit.Caps(false, Moves.SWIM, 0, 0, 0, false), 16, 256);
        assertNotNull(e);
        assertEquals(WaterExit.Kind.AIR, e.kind(), e.toString());
        assertEquals(4, e.y(), "one up and out, not 17 up to the top");
        assertEquals(Moves.SWIM, e.score(), 1e-9);
        assertTrue(WaterExit.valid(column(), e, WaterExitTest.FLOATER));
    }

    @Test
    void topOfAColumnCountsTheClimb() {
        Grid g = column().box(-2, 4, 0, -1, 5, 0, Cell.SOLID);
        WaterExit.Exit e = WaterExit.plan(g, 0, 3, 0, 6, 21, 0, WaterExitTest.FLOATER);
        assertNotNull(e);
        assertEquals(21, e.y(), e.toString());
        assertEquals(17 * Moves.SWIM, e.swim(), 1e-9, "17 cells up from y 3 to the top node y 20");
    }

    @Test
    void aQueueOnTheSideBankSendsTheNextSoldierToTheTop() {
        Grid g = column();
        WaterExit.Contest busy = new WaterExit.Contest() {
            @Override
            public double bank(long stand, long approach, double arrive) {
                return stand == Moves.pack(-1, 4, 0) ? 10_000 : 0;
            }

            @Override
            public boolean work(long work, long stand, long approach) {
                return true;
            }
        };
        WaterExit.Caps c = new WaterExit.Caps(false, Moves.SWIM, 300, 140, 160, false, 0, busy);
        WaterExit.Exit e = WaterExit.plan(g, 0, 3, 0, -6, 4, 0, c);
        assertNotNull(e);
        assertEquals(21, e.y(), "queued side bank loses to the top: " + e);
    }

    // ---------------- H11 ----------------

    static final Swim.Caps DIVER = SwimTest.DIVER;

    /** 3 × 3 的深池 x −1..1、z −1..1、y −20..−1（水面 y −1，四周实心）；池壁 x 2..4、z 0、y −12..−11 挖出一个洞（脚下实心） */
    static Grid well() {
        return new Grid().box(-5, -30, -5, 5, -1, 5, Cell.SOLID).box(-1, -20, -1, 1, -1, 1, Cell.WATER).box(2, -12, 0, 4, -11, 0, Cell.OPEN);
    }

    @Test
    void diverDivesDownTheWellAndStepsOutIntoTheSideCave() {
        Grid g = well().swim(DIVER);
        List<double[]> out = new ArrayList<>();
        SwimMoves.expand(g, PathSearchTest.P, 1, -1, 0, (x, y, z, c, k, e) -> out.add(new double[]{x, y, z, c}));
        assertTrue(out.stream().anyMatch(e -> e[0] == 2 && e[1] == -12 && e[2] == 0), "dive 11 down, step out east");
        double[] o = out.stream().filter(e -> e[0] == 2 && e[1] == -12).findFirst().orElseThrow();
        assertEquals(12 * Swim.SPRINT_SWIM, o[3], 1e-9, "(k + 1) cells");
        PathSearch s = PathSearchTest.run(g, 0, 0, -3, new Goal(4, -12, 0, 0), false);
        assertEquals(Status.FOUND, s.status(), "surface → dive → cave");
    }

    @Test
    void plannedDiveStaysOnPathUntilTheSideExit() {
        Grid g = well().swim(DIVER);
        for (Moves.Kind entry : List.of(Moves.Kind.DESCEND, Moves.Kind.START, Moves.Kind.SWIM)) {
            Path path = new Path(List.of(new Path.Step(1, -1, 0, entry, null),
                    new Path.Step(2, -12, 0, Moves.Kind.SWIM, null)), true);
            for (int y = -2; y >= -12; y--)
                assertFalse(PathFollow.offPath(g, path, 0, 1.5, 1.5, y + 0.8, 0.5, false), entry + " at " + y);
            assertTrue(PathFollow.offPath(g, path, 0, 2, -2.5, -6, 0.5, false), "outside the column");
            assertTrue(PathFollow.offPath(well(), path, 0, 2, 1.5, -6, 0.5, false), "cannot dive");
            Grid blocked = well().swim(DIVER).box(1, -6, 0, 1, -6, 0, Cell.SOLID);
            assertTrue(PathFollow.offPath(blocked, path, 0, 1.5, 1.5, -9.2, 0.5, false), "shaft interrupted");
        }
    }

    @Test
    void noDiveOutBeyondOneBreathOrForAFloater() {
        Grid shallowAir = well().swim(new Swim.Caps(true, (int) (5 * Swim.SPRINT_SWIM), 0, Swim.SPRINT_SWIM));
        List<int[]> out = new ArrayList<>();
        SwimMoves.expand(shallowAir, PathSearchTest.P, 1, -1, 0, (x, y, z, c, k, e) -> out.add(new int[]{x, y, z}));
        assertTrue(out.stream().noneMatch(e -> e[1] < -1), "11 down does not fit in a 5-cell breath");
        PathSearch s = PathSearchTest.run(well(), 0, 0, -3, new Goal(4, -12, 0, 0), false);
        assertNotEquals(Status.FOUND, s.status(), "floaters stay on the surface (W1)");
    }
}
