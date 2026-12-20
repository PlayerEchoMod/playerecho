package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.WaterExit;
import io.github.noncontextual.playerecho.brain.control.route.Affordances;
import io.github.noncontextual.playerecho.brain.control.route.Candidate;
import io.github.noncontextual.playerecho.brain.control.route.RouteContext;
import io.github.noncontextual.playerecho.brain.control.route.RouteParams;
import io.github.noncontextual.playerecho.brain.control.route.Stock;
import io.github.noncontextual.playerecho.brain.control.route.WindGlide;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** w5r/l2：三项 L2 真回归的单元测试 */
class NavL2FixTest {
    private static Path.Step step(int x, int y, int z, Moves.Kind k) {
        return new Path.Step(x, y, z, k, null);
    }

    private static BlockGrid grid(int waterFromX, int waterToX) {
        return new BlockGrid() {
            public int cell(int x, int y, int z) {
                return x >= waterFromX && x <= waterToX ? Cell.WATER : Cell.OPEN;
            }
            public boolean loaded(int x, int z) { return true; }
            public int breakTicks(int x, int y, int z) { return NO_BREAK; }
            public boolean hasBlocks() { return false; }
        };
    }

    @Test
    void plannedCrossingAcceptsDryProgressPartialPath() {
        BlockGrid river = grid(2, 6);
        Path partialAcross = new Path(List.of(
                step(0, 64, 0, Moves.Kind.START),
                step(3, 64, 0, Moves.Kind.SWIM),
                step(8, 64, 0, Moves.Kind.WALK)), false);
        assertTrue(WaterExit.plannedCrossing(partialAcross, false, river, 10.5, 64, 4.5), "dry partial path closer to goal is a planned crossing");
        assertFalse(WaterExit.plannedCrossing(partialAcross, false, river, -5.5, 64, 0.5), "partial path moving away from goal is not");
        assertFalse(WaterExit.plannedCrossing(partialAcross, true, river, 10.5, 64, 4.5), "direct path is not");

        Path partialInWater = new Path(List.of(
                step(0, 64, 0, Moves.Kind.START),
                step(4, 64, 0, Moves.Kind.SWIM)), false);
        assertFalse(WaterExit.plannedCrossing(partialInWater, false, river, 10.5, 64, 0.5), "partial path ending in water yields to waterExit");

        Path completeAcross = new Path(partialAcross.steps(), true);
        assertTrue(WaterExit.plannedCrossing(completeAcross, false, river, -5.5, 64, 0.5), "complete dry path stays a planned crossing");
        assertFalse(WaterExit.plannedCrossing(null, false, river, 10.5, 64, 0.5));
        assertFalse(WaterExit.plannedCrossing(new Path(List.of(step(0, 64, 0, Moves.Kind.START)), true), false, river, 10.5, 64, 0.5));
    }

    @Test
    void reuseAndSharedBorrowPrecedesCoarseTrunk() throws Exception {
        String nav = Files.readString(java.nio.file.Path.of("common/src/main/java/io/github/noncontextual/playerecho/move/Navigator.java"));
        int reuseAt = nav.indexOf("rejoin.edit(g, p, sx, sy, sz, want, ");
        int rejoinAt = nav.indexOf("rejoin.walk(g, p, sx, sy, sz, want, asked, style, now)");
        int borrowAt = nav.indexOf("shared.borrow(g, p, sx, sy, sz, asked, target, exactNow, now)");
        int trunkAt = nav.indexOf("coarseTrunk(g, p, sx, sy, sz, want, asked, now)");
        assertTrue(reuseAt > 0 && rejoinAt > 0 && borrowAt > 0 && trunkAt > 0);
        assertTrue(reuseAt < trunkAt, "N3 reuse must run before coarseTrunk");
        assertTrue(rejoinAt < trunkAt, "R1 walkRejoin must run before coarseTrunk");
        assertTrue(borrowAt < trunkAt, "shared.borrow must run before coarseTrunk");
    }

    @Test
    void windGlideFeasibilityIsSingleSourceAcrossScoringAndRouting() throws Exception {
        // g_move1 K2: short flat follow (4.3 blocks) must not propose WIND_GLIDE, because landing ring (<=5) pulls leg < GAP_MIN
        assertFalse(WindGlide.windFeasible(4.3, 0, 3));
        assertFalse(WindGlide.windFeasible(8.9, 0, 3));
        assertTrue(WindGlide.windFeasible(9.0, 0, 3));
        // Any ring landing within radius <= 5 from a feasible flat target leaves leg >= GAP_MIN
        assertNotNull(WindGlide.windLine(9.0 - 5.0, 0, 3));
        assertNull(WindGlide.windLine(RouteParams.GAP_MIN - 0.1, 0, 3));
        // W4T-L2: elevated platform (5 blocks horiz, +10 dy) stays feasible
        assertTrue(WindGlide.windFeasible(5.0, 10.0, 3));

        Map<Stock.Item, Integer> items = new EnumMap<>(Stock.Item.class);
        for (Stock.Item i : Stock.Item.values()) items.put(i, 16);
        RouteContext shortFlat = new RouteContext();
        shortFlat.from = new Vec3(0.5, 64, 0.5);
        shortFlat.goal = new Vec3(4.8, 64, 0.5);
        shortFlat.stock = Stock.of(items, true);
        List<Candidate> cs = new WindGlide().propose(Affordances.EMPTY, shortFlat);
        assertTrue(cs.stream().noneMatch(c -> "wind".equals(c.detail())), "short flat follow must not propose wind glide");

        String routes = Files.readString(java.nio.file.Path.of("common/src/main/java/io/github/noncontextual/playerecho/move/FlightRoutes.java"));
        assertTrue(routes.contains("WindGlide.windFeasible("), "FlightRoutes.windGlide must share WindGlide.windFeasible");
        assertTrue(routes.contains("WindGlide.windLine("), "FlightRoutes.windGlide must share WindGlide.windLine");
        assertFalse(routes.contains("windGlide short "), "FlightRoutes must not duplicate MIN_LEG_GAP check separately");
    }

    @Test
    void legacyShadowRebuildClearsCoarseState() throws Exception {
        String shadow = Files.readString(java.nio.file.Path.of("common/src/main/java/io/github/noncontextual/playerecho/unit/Soldier.java"));
        int rebuilt = shadow.indexOf("private Soldier rebuilt()");
        int nextEnd = shadow.indexOf("return u.shadow = next;", rebuilt);
        assertTrue(rebuilt > 0 && nextEnd > rebuilt, "rebuilt() method found");
        assertTrue(shadow.substring(rebuilt, nextEnd).contains("clearCoarse()"), "rebuilt() must clear Navigator coarse pending state");

        String nav = Files.readString(java.nio.file.Path.of("common/src/main/java/io/github/noncontextual/playerecho/move/CoarseTrunk.java"));
        assertTrue(nav.contains("void clearCoarse()"), "CoarseTrunk must expose clearCoarse()");
        assertTrue(nav.contains("coarse.clear();"), "CoarseTrunk.clearCoarse() must call coarse.clear()");
    }

    @Test
    void shortFlatWindGlideCarriesOvershootTimeEvenInCombat() {
        Map<Stock.Item, Integer> items = new EnumMap<>(Stock.Item.class);
        for (Stock.Item i : Stock.Item.values()) items.put(i, 16);
        RouteContext near = new RouteContext();
        near.from = new Vec3(0, 64, 0);
        near.goal = new Vec3(10, 64, 0);
        near.stock = Stock.of(items, true);
        near.situation = io.github.noncontextual.playerecho.brain.control.route.Situation.CHASE;
        RouteContext far = new RouteContext();
        far.from = new Vec3(0, 64, 0);
        far.goal = new Vec3(26, 64, 0);
        far.stock = Stock.of(items, true);
        far.situation = io.github.noncontextual.playerecho.brain.control.route.Situation.CHASE;
        var wg = new WindGlide();
        var nearCand = Candidate.of(io.github.noncontextual.playerecho.brain.control.route.MeansKind.WIND_GLIDE, near.goal, "wind", 10);
        var farCand = Candidate.of(io.github.noncontextual.playerecho.brain.control.route.MeansKind.WIND_GLIDE, far.goal, "wind", 26);
        double nearT = wg.estimate(nearCand, near).T();
        double farT = wg.estimate(farCand, far).T();
        assertTrue(nearT > farT, "平地 10 格战斗追击风弹滑翔应计入超车折返耗时 (nearT=" + nearT + ", farT=" + farT + ")");
    }
}
