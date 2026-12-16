package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Goal;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Status;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearchTest.Grid;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static io.github.noncontextual.playerecho.brain.control.nav.PathSearchTest.P;
import static org.junit.jupiter.api.Assertions.*;

/** first_principles_1104 S3-1：不可替换格不当放块格（B1）、蛛网 BREAK 边（D2）、规划禁用失败边（B0） */
class MovesFailTest {
    /** 带失败边表、砍网开关的测试网格 */
    static final class FailGrid implements BlockGrid {
        final Grid base;
        final FailMemory fails = new FailMemory();
        int now;
        boolean webs;

        FailGrid(Grid base) {
            this.base = base;
        }

        @Override public int cell(int x, int y, int z) { return base.cell(x, y, z); }
        @Override public int breakTicks(int x, int y, int z) { return base.breakTicks(x, y, z); }
        @Override public boolean hasBlocks() { return base.hasBlocks(); }
        @Override public int blocks() { return base.blocks(); }
        @Override public boolean anyFailedEdge() { return fails.any(now); }
        @Override public boolean cutWebs() { return webs; }

        @Override
        public boolean failedEdge(int x, int y, int z, int nx, int ny, int nz, Moves.Kind kind) {
            return fails.failed(Moves.pack(x, y, z), Moves.pack(nx, ny, nz), kind, now);
        }
    }

    record Edge(int x, int y, int z, double cost, Moves.Kind kind, long[] edits) {}

    static List<Edge> edges(BlockGrid g, int x, int y, int z, boolean edits) {
        List<Edge> out = new ArrayList<>();
        Moves.expand(g, P, x, y, z, edits, false, (nx, ny, nz, c, k, e) -> out.add(new Edge(nx, ny, nz, c, k, e)));
        return out;
    }

    static final int WEB = Cell.OPEN | Cell.SLOW | Cell.WEB | Cell.FIXED;

    @Test
    void fixedCellIsNotPlaceable() {
        assertTrue(Moves.placeable(Cell.OPEN));
        assertFalse(Moves.placeable(Cell.OPEN | Cell.FIXED), "torch / flower / button / rail");
        assertFalse(Moves.placeable(WEB), "cobweb");
    }

    @Test
    void bridgeIsNotPlannedIntoATorchCell() {
        // 起点站在 (0,-1,0) 上，前方 (1,-1,0) 本该搭路，那一格有火把（不可替换）
        Grid g = new Grid().box(1, -40, -3, 3, 5, 3, Cell.OPEN).set(1, -1, 0, Cell.OPEN | Cell.FIXED);
        assertTrue(edges(g, 0, 0, 0, true).stream().noneMatch(e -> e.kind == Moves.Kind.BRIDGE && e.x == 1 && e.z == 0),
                "no bridge into the torch cell");
        g.set(1, -1, 0, Cell.OPEN);
        assertTrue(edges(g, 0, 0, 0, true).stream().anyMatch(e -> e.kind == Moves.Kind.BRIDGE && e.x == 1 && e.z == 0),
                "control: plain air is bridged");
    }

    @Test
    void bridgeAcrossGapRoutesAroundAWebInTheLine() {
        // 5 格虚空沟，桥线 z = 0 正中 (3,-1,0) 是蛛网：完整路径不往网里放块
        Grid g = PathSearchTest.voidGap(5, 0).set(3, -1, 0, WEB);
        PathSearch s = PathSearchTest.run(g, 0, 0, 0, new Goal(7, 0, 0, 0), true);
        assertEquals(Status.FOUND, s.status());
        for (Path.Step st : s.path().steps()) {
            if (st.edits() == null) continue;
            for (long e : st.edits()) assertNotEquals(Moves.pack(3, -1, 0), e, "placed into the cobweb at " + st);
        }
    }

    @Test
    void webBreakEdgeOnlyWithToolAndPermission() {
        Grid g = new Grid().set(1, 0, 0, WEB);
        FailGrid fg = new FailGrid(g);
        assertTrue(edges(fg, 0, 0, 0, false).stream().noneMatch(e -> e.kind == Moves.Kind.BREAK), "cutWebs off");
        fg.webs = true;
        assertTrue(edges(fg, 0, 0, 0, false).stream().noneMatch(e -> e.kind == Moves.Kind.BREAK), "no sword: web is NO_BREAK / too slow");
        g.breaks.put(Moves.pack(1, 0, 0), 8);
        List<Edge> es = edges(fg, 0, 0, 0, false);
        Edge cut = es.stream().filter(e -> e.kind == Moves.Kind.BREAK).findFirst().orElseThrow();
        Edge through = es.stream().filter(e -> e.kind == Moves.Kind.WALK && e.x == 1 && e.z == 0).findFirst().orElseThrow();
        assertArrayEquals(new long[]{Moves.pack(1, 0, 0)}, cut.edits);
        assertEquals(Moves.SPRINT + 8, cut.cost, 1e-9, "cost = walk + breakTicks, no dig penalty");
        assertEquals(Moves.SPRINT * Moves.COBWEB, through.cost, 1e-9, "walking through the web competes at x4");
        assertTrue(cut.cost < through.cost);
        g.breaks.put(Moves.pack(1, 0, 0), P.maxBreakTicks() + 1);
        assertTrue(edges(fg, 0, 0, 0, false).stream().noneMatch(e -> e.kind == Moves.Kind.BREAK), "over maxBreakTicks");
    }

    @Test
    void webAtHeadAndFeetIsCutHeadFirst() {
        Grid g = new Grid().set(1, 0, 0, WEB).set(1, 1, 0, WEB);
        g.breaks.put(Moves.pack(1, 0, 0), 8);
        g.breaks.put(Moves.pack(1, 1, 0), 8);
        FailGrid fg = new FailGrid(g);
        fg.webs = true;
        Edge cut = edges(fg, 0, 0, 0, false).stream().filter(e -> e.kind == Moves.Kind.BREAK && e.x == 1 && e.z == 0).findFirst().orElseThrow();
        assertArrayEquals(new long[]{Moves.pack(1, 1, 0), Moves.pack(1, 0, 0)}, cut.edits);
        assertEquals(Moves.SPRINT + 16, cut.cost, 1e-9);
    }

    @Test
    void searchCutsAWebStripWithASwordAndFollowerMinesIt() {
        // 3 格宽走廊被 3 格长的蛛网带截断：有剑时规划砍网，跟随时下一步给 MINE 对准网格
        Grid g = new Grid().box(-2, 0, -2, 12, 2, -2, Cell.SOLID).box(-2, 0, 2, 12, 2, 2, Cell.SOLID);
        for (int x = 4; x <= 6; x++) for (int z = -1; z <= 1; z++) {
            g.set(x, 0, z, WEB);
            g.breaks.put(Moves.pack(x, 0, z), 8);
        }
        FailGrid fg = new FailGrid(g);
        fg.webs = true;
        PathSearch s = new PathSearch(fg, P, 0, 0, 0, new Goal(10, 0, 0, 0), false);
        while (s.status() == Status.RUNNING) s.step(1000);
        assertEquals(Status.FOUND, s.status());
        assertTrue(s.path().steps().stream().anyMatch(st -> st.kind() == Moves.Kind.BREAK), "plans to cut");
        PathFollow f = new PathFollow();
        f.set(s.path());
        int k = 0;
        while (s.path().get(k + 1).kind() != Moves.Kind.BREAK) k++;
        Path.Step here = s.path().get(k);
        PathFollow.Drive d = f.tick(fg, P, here.x() + 0.5, here.y(), here.z() + 0.5, true, false, false);
        // 跟随从起点开始推进：走到 here 时下一步是砍网
        for (int i = 0; i < 4 && d.action != PathFollow.Action.MINE; i++) d = f.tick(fg, P, here.x() + 0.5, here.y(), here.z() + 0.5, true, false, false);
        assertEquals(PathFollow.Action.MINE, d.action, "web counts as blocking for the BREAK step");
    }

    @Test
    void failedEdgeIsNotPlannedAgain() {
        Grid g = new Grid();
        FailGrid fg = new FailGrid(g);
        fg.now = 10;
        assertTrue(edges(fg, 0, 0, 0, false).stream().anyMatch(e -> e.x == 1 && e.z == 0));
        fg.fails.failEdge(Moves.pack(0, 0, 0), Moves.pack(1, 0, 0), Moves.Kind.WALK, 110);
        List<Edge> es = edges(fg, 0, 0, 0, false);
        double plain = es.stream().filter(e -> e.x == -1 && e.z == 0 && e.kind == Moves.Kind.WALK).findFirst().orElseThrow().cost;
        // 失败边加 FAILED 代价而不删（唯一的路仍可再试，ac_nav_ladder）
        assertTrue(es.stream().anyMatch(e -> e.x == 1 && e.z == 0 && e.kind == Moves.Kind.WALK && e.cost >= plain + Moves.FAILED - 1e-9), "failed edge penalised");
        assertTrue(es.stream().anyMatch(e -> e.x == -1 && e.z == 0), "other edges untouched");
        fg.now = 110;
        assertTrue(edges(fg, 0, 0, 0, false).stream().anyMatch(e -> e.x == 1 && e.z == 0), "expired edge is usable again");
    }

    @Test
    void secondPlanDiffersAfterABridgeStepFails() {
        // 桥头第一块失败（有人站着 / 盔甲架）：记失败边后第二次计划不再走同一步
        Grid g = PathSearchTest.voidGap(5, 0);
        FailGrid fg = new FailGrid(g);
        PathSearch first = new PathSearch(fg, P, 0, 0, 0, new Goal(7, 0, 0, 0), true);
        while (first.status() == Status.RUNNING) first.step(1000);
        assertEquals(Status.FOUND, first.status());
        int k = 0;
        while (first.path().get(k + 1).kind() != Moves.Kind.BRIDGE) k++;
        Path.Step a = first.path().get(k), b = first.path().get(k + 1);
        fg.fails.failEdge(Moves.pack(a.x(), a.y(), a.z()), Moves.pack(b.x(), b.y(), b.z()), b.kind(), 100);
        PathSearch second = new PathSearch(fg, P, 0, 0, 0, new Goal(7, 0, 0, 0), true);
        while (second.status() == Status.RUNNING) second.step(1000);
        assertEquals(Status.FOUND, second.status());
        for (int i = 0; i + 1 < second.path().size(); i++) {
            Path.Step x = second.path().get(i), y = second.path().get(i + 1);
            assertFalse(x.x() == a.x() && x.y() == a.y() && x.z() == a.z() && y.x() == b.x() && y.y() == b.y() && y.z() == b.z() && y.kind() == b.kind(),
                    "second plan reuses the failed step " + a + " -> " + b);
        }
    }
}
