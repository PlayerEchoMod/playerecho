package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Goal;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Status;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** docs/design/nav_batch3.md §2 W1 waterSurface：一列水只有水面那格是节点（默认开） */
class SwimSurfaceTest {
    /** 运河：x 2..7（6 宽）、水 y −3..−1（3 深），两岸是 y &lt; 0 的实地（脚高 0 = 水面格 + 1） */
    private static PathSearchTest.Grid canal() {
        return new PathSearchTest.Grid().box(2, -3, -30, 7, -1, 30, Cell.WATER);
    }

    @Test void onlyTheSurfaceCellOfAWaterColumnIsANode() {
        assertTrue(SwimSurface.ON, "default on");
        var g = canal();
        assertTrue(Moves.standable(g, 4, -1, 0), "surface cell, air above");
        assertFalse(Moves.standable(g, 4, -2, 0), "submerged");
        assertFalse(Moves.standable(g, 4, -3, 0), "the canal bottom (floor below) is submerged too");
        assertTrue(SwimSurface.submerged(g, 4, -3, 0));
        assertFalse(SwimSurface.submerged(g, 4, -1, 0));
        assertTrue(SwimSurface.waterBody(g, 4, -3, 0), "still a cell a body fits in (PathFollow.valid)");
    }

    @Test void oneDeepWaterIsUnchanged() {
        var g = new PathSearchTest.Grid().box(2, -1, -30, 4, -1, 30, Cell.WATER);
        assertTrue(Moves.standable(g, 3, -1, 0), "1-deep stream: the bed is the surface");
        PathSearch s = PathSearchTest.run(g, 0, 0, 0, new Goal(6, 0, 0, 0), false);
        assertEquals(Status.FOUND, s.status());
        for (Path.Step st : s.path().steps()) if (st.kind() == Moves.Kind.SWIM) assertEquals(-1, st.y(), "swim steps on the stream bed: " + st);
    }

    @Test void underACeilingTheHighestCellABodyFitsInIsTheNode() {
        // 水 y 0..1、天花板 y 2：y 1 头顶挡着（本来就不可站），y 0 是最高的能容身水格
        var g = new PathSearchTest.Grid().box(0, 0, 0, 0, 1, 0, Cell.WATER).set(0, 2, 0, Cell.SOLID);
        assertFalse(Moves.standable(g, 0, 1, 0));
        assertTrue(Moves.standable(g, 0, 0, 0));
    }

    @Test void crossingACanalSwimsAtTheSurfaceAndClimbsOut() {
        var g = canal();
        PathSearch s = PathSearchTest.run(g, 0, 0, 0, new Goal(10, 0, 0, 0), false);
        assertEquals(Status.FOUND, s.status());
        assertTrue(PathSearchTest.has(s.path(), Moves.Kind.SWIM));
        for (Path.Step st : s.path().steps()) {
            if (st.x() >= 2 && st.x() <= 7) assertEquals(-1, st.y(), "every step over the canal is at the surface: " + st);
        }
    }

    @Test void aBankTwoAboveTheSurfaceHasNoExitEdge() {
        // 对岸高出水面 2 格（脚高 1，水面格 −1）：原版从水里爬不上去，水面节点也没有上那边的边；对岸只高 1 格时有
        var g = canal().box(8, 0, -30, 12, 0, 30, Cell.SOLID);
        java.util.List<int[]> out = new java.util.ArrayList<>();
        Moves.expand(g, PathSearchTest.P, 7, -1, 0, false, false, (x, y, z, c, k, e) -> out.add(new int[]{x, y, z}));
        assertTrue(out.stream().noneMatch(e -> e[0] == 8), "no edge onto the high bank");
        var low = canal();
        out.clear();
        Moves.expand(low, PathSearchTest.P, 7, -1, 0, false, false, (x, y, z, c, k, e) -> out.add(new int[]{x, y, z}));
        assertTrue(out.stream().anyMatch(e -> e[0] == 8 && e[1] == 0), "a bank one above the surface is climbable");
        assertTrue(out.stream().noneMatch(e -> e[1] < -1), "no edge down into the water body");
    }

    @Test void pondWithAnIsland() {
        // 池子 x −6..6、z −6..6，水 y −3..−1；中间 3 × 3 小岛顶面 y −1（脚高 0）
        var g = new PathSearchTest.Grid().box(-6, -3, -6, 6, -1, 6, Cell.WATER).box(-1, -3, -1, 1, -1, 1, Cell.SOLID);
        PathSearch s = PathSearchTest.run(g, -8, 0, 0, new Goal(0, 0, 0, 0), false);
        assertEquals(Status.FOUND, s.status());
        for (Path.Step st : s.path().steps()) if (st.kind() == Moves.Kind.SWIM) assertEquals(-1, st.y(), "surface: " + st);
        assertEquals(0, s.path().last().y());
    }

    @Test void startLiftsToTheSurfaceOfTheColumn() {
        var g = canal();
        assertEquals(-1, SwimSurface.surfaceAbove(g, 4, -3, 0), "from the bottom to the surface");
        assertEquals(-1, SwimSurface.surfaceAbove(g, 4, -1, 0), "already the surface");
        assertEquals(SwimSurface.NONE, SwimSurface.surfaceAbove(g, 0, 0, 0), "dry");
        var deep = new PathSearchTest.Grid().box(0, -12, 0, 0, -1, 0, Cell.WATER);
        assertEquals(SwimSurface.NONE, SwimSurface.surfaceAbove(deep, 0, -12, 0), "more than SWIM_COLUMN_MAX below the surface");
    }

    /** 按水底规划的旧路（改前的搜索、单测手造的）：下一步还是能容身的水就不判「下一步不成立」 */
    @Test void aSubmergedSwimStepInAnAdoptedPathStaysValid() {
        var g = canal();
        Path path = new Path(List.of(new Path.Step(3, -3, 0, Moves.Kind.START, null), new Path.Step(4, -3, 0, Moves.Kind.SWIM, null),
                new Path.Step(5, -3, 0, Moves.Kind.SWIM, null)), true);
        PathFollow f = new PathFollow();
        f.set(path);
        PathFollow.Drive d = f.tick(g, PathSearchTest.P, 3.5, -2.6, 0.5, false, true, false);
        assertFalse(d.replan && d.why == 2, "why " + d.why);
        g.set(4, -3, 0, Cell.SOLID);
        f.set(path);
        d = f.tick(g, PathSearchTest.P, 3.5, -2.6, 0.5, false, true, false);
        assertTrue(d.replan && d.why == 2, "a block placed in the step is still invalid");
    }
}
