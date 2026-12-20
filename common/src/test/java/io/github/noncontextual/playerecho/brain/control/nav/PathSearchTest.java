package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Goal;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Status;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PathSearchTest {
    @Test
    void preparedExpansionPreservesTheFrontierAndHonorsTheActualGrant() {
        Grid grid = new Grid().box(3, 0, -2, 3, 1, 2, Cell.SOLID);
        Goal goal = new Goal(12, 0, 0, 0);
        var serial = new PathSearch(grid, P, 0, 0, 0, goal, false);
        var staged = new PathSearch(grid, P, 0, 0, 0, goal, false);
        assertEquals(serial.step(2), staged.step(2));
        var work = PathSearch.draftExpansion(staged, grid, P, 0, 0, 0, goal, Moves.Style.NONE, 4);
        assertEquals(2, staged.expanded());
        assertEquals(-1, staged.commitExpansion(work, 3));
        assertEquals(serial.step(4), staged.commitExpansion(work, 4));
        assertEquals(serial.step(200), staged.step(200));
        assertEquals(Status.FOUND, staged.status());
        assertEquals(serial.path(), staged.path());
    }

    @Test
    void aTerminalDraftNeedsOneMoreGrantThanItsExpansionCount() {
        Grid grid = new Grid();
        Goal goal = new Goal(0, 0, 0, 0);
        var live = new PathSearch(grid, P, 0, 0, 0, goal, false);
        var work = PathSearch.draftExpansion(null, grid, P, 0, 0, 0, goal, Moves.Style.NONE, 10);
        assertEquals(-1, live.commitExpansion(work, 0));
        assertEquals(0, live.commitExpansion(work, 1));
        assertEquals(Status.FOUND, live.status());
        var other = new PathSearch(grid, P, 0, 0, 0, goal, false);
        assertEquals(-1, other.commitExpansion(work, 1));
    }

    /** 单测夹具，不是生产档：breakPenalty 6 是 11-08 的旧值（生产 skills/pursue.json 现为 20，见 P20），marginXZ / maxFallWater / riskFall 也比生产小 */
    static final NavParams P = new NavParams(2000, 200, 4000, 16, 8, 1.5, 3, 16, 6, 60, 6, 60, 6, 32, 4,
            10, 2.0, 2.0, 20, 2.0, 40, 20);

    /** y < 0 是实心地面，其余是空气；set 覆盖单格 */
    static final class Grid implements BlockGrid {
        final Map<Long, Integer> cells = new HashMap<>();
        final Map<Long, Integer> breaks = new HashMap<>();
        boolean blocks = true;
        boolean sprint = true;
        /** 游泳能力（docs/design/swimming.md §B）；null = 不设（同开关关） */
        Swim.Caps swim;

        Grid swim(Swim.Caps c) {
            swim = c;
            return this;
        }

        @Override
        public Swim.Caps swim() {
            return swim;
        }

        Grid set(int x, int y, int z, int cell) {
            cells.put(Moves.pack(x, y, z), cell);
            return this;
        }

        Grid box(int x0, int y0, int z0, int x1, int y1, int z1, int cell) {
            for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) set(x, y, z, cell);
            return this;
        }

        Grid breakable(int x0, int y0, int z0, int x1, int y1, int z1, int ticks) {
            for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) {
                set(x, y, z, Cell.SOLID);
                breaks.put(Moves.pack(x, y, z), ticks);
            }
            return this;
        }

        /**
         * 身体扫掠按两列的脚、头格判（同 McBlockGrid 的碰撞扫掠：从一格走到下一格时两格的墙都会挡），afterBreaking 的格按空（同 McBlockGrid.plannedAir）。
         * 只在这一个开关开着时生效，别的用例的网格行为不变
         */
        boolean bodySweep;
        long[] planned;

        @Override
        public <T> T afterBreaking(long[] removed, java.util.function.Supplier<T> action) {
            if (!bodySweep) return action.get();
            long[] was = planned;
            planned = removed;
            try {
                return action.get();
            } finally {
                planned = was;
            }
        }

        @Override
        public int cell(int x, int y, int z) {
            if (planned != null) for (long e : planned) if (e == Moves.pack(x, y, z)) return Cell.OPEN;
            Integer c = cells.get(Moves.pack(x, y, z));
            return c != null ? c : y < 0 ? Cell.SOLID : Cell.OPEN;
        }

        @Override
        public int breakTicks(int x, int y, int z) {
            return breaks.getOrDefault(Moves.pack(x, y, z), NO_BREAK);
        }

        /** 平走时挡身体扫掠的薄墙（"x,y,z>nx,nz" 两个方向都登记）→ 要挖的格 */
        final Map<String, long[]> sweeps = new HashMap<>();

        Grid sweep(int x, int y, int z, int nx, int nz, long... cells) {
            sweeps.put(x + "," + y + "," + z + ">" + nx + "," + nz, cells);
            sweeps.put(nx + "," + y + "," + nz + ">" + x + "," + z, cells);
            return this;
        }

        @Override
        public boolean walkClear(int x, int y, int z, int nx, int nz) {
            if (bodySweep && !(Cell.feet(cell(x, y, z)) && Cell.head(cell(x, y + 1, z)) && Cell.feet(cell(nx, y, nz)) && Cell.head(cell(nx, y + 1, nz)))) return false;
            return !sweeps.containsKey(x + "," + y + "," + z + ">" + nx + "," + nz);
        }

        @Override
        public long[] sweepBlockers(int x, int y, int z, int nx, int nz) {
            return sweeps.get(x + "," + y + "," + z + ">" + nx + "," + nz);
        }

        /** 最近挖失败过的格（E3） */
        final java.util.Set<Long> failed = new java.util.HashSet<>();

        @Override
        public boolean digFailed(long cell) {
            return failed.contains(cell);
        }

        @Override
        public boolean hasBlocks() {
            return blocks && count > 0;
        }

        @Override
        public boolean canSprint() {
            return sprint;
        }

        int count = Integer.MAX_VALUE;

        @Override
        public int blocks() {
            return hasBlocks() ? count : 0;
        }
    }

    static int placedBlocks(Path p) {
        int n = 0;
        for (Path.Step s : p.steps()) n += Moves.placed(s.kind(), s.edits());
        return n;
    }

    /** 虚空峡谷：x ≤ 0 是起点台子（顶面 y = −1），x 1..gap 整列空（往下看不到底），x > gap 是高 up 格的对岸台子 */
    static Grid voidGap(int gap, int up) {
        Grid g = new Grid().box(1, -40, -30, gap, 20, 30, Cell.OPEN).box(gap + 1, -40, -30, gap + 6, up - 1, 30, Cell.SOLID);
        return g;
    }

    static PathSearch run(BlockGrid g, int sx, int sy, int sz, Goal goal, boolean edits) {
        PathSearch s = new PathSearch(g, P, sx, sy, sz, goal, edits);
        while (s.status() == Status.RUNNING) s.step(1000);
        return s;
    }

    static boolean has(Path p, Moves.Kind k) {
        return p.steps().stream().anyMatch(s -> s.kind() == k);
    }

    @Test
    void vanillaTimes() {
        assertEquals(9, Moves.JUMP_UP);
        assertEquals(5, Moves.fallTicks(1));
        assertEquals(7, Moves.fallTicks(2));
        assertEquals(9, Moves.fallTicks(3));
        long k = Moves.pack(-123, -60, 4567);
        assertEquals(-123, Moves.unpackX(k));
        assertEquals(-60, Moves.unpackY(k));
        assertEquals(4567, Moves.unpackZ(k));
    }

    @Test
    void flatGround() {
        PathSearch s = run(new Grid(), 0, 0, 0, new Goal(6, 0, 0, 0), false);
        assertEquals(Status.FOUND, s.status());
        assertEquals(7, s.path().size());
    }

    @Test
    void portalGoalCanFinishAtTheFirstAllowedCell() {
        BlockGrid corridor = new BlockGrid() {
            @Override public int cell(int x, int y, int z) {
                return z == 0 && x >= 0 && x <= 6 && y >= 0 && y <= 1 ? Cell.OPEN : Cell.SOLID;
            }
            @Override public boolean terminal(int x, int y, int z) {
                return z == 0 && y == 0 && x >= 2 && x <= 4;
            }
            @Override public int breakTicks(int x, int y, int z) { return NO_BREAK; }
            @Override public boolean hasBlocks() { return false; }
        };
        PathSearch portal = run(corridor, 0, 0, 0, new Goal(4, 0, 0, 0), false);
        assertEquals(Status.FOUND, portal.status(), "entering this permitted portal completes the trip before the assigned cell");
        assertTrue(portal.path().complete());
        assertEquals(2, portal.path().last().x(), "the path must end at the first portal cell");

        PathSearch ordinary = run(corridor, 0, 0, 0, new Goal(6, 0, 0, 0), false);
        assertNotEquals(Status.FOUND, ordinary.status(), "a portal must still block an ordinary route beyond it");
        assertFalse(ordinary.path().complete());
        assertTrue(ordinary.path().last().x() < 2);
    }

    @Test
    void wallWithGapIsWalkedAround() {
        // 2 格高的墙，z = 6 处留缺口
        Grid g = new Grid().box(3, 0, -20, 3, 1, 5, Cell.SOLID).box(3, 0, 7, 3, 1, 20, Cell.SOLID);
        g.breakable(3, 0, -1, 3, 1, 1, 20);
        PathSearch s = run(g, 0, 0, 0, new Goal(6, 0, 0, 0), false);
        assertEquals(Status.FOUND, s.status());
        Path p = s.path();
        assertFalse(has(p, Moves.Kind.BREAK));
        assertTrue(p.steps().stream().anyMatch(st -> st.x() == 3 && st.z() == 6));
    }

    @Test
    void stepUpNeedsHeadroom() {
        Grid g = new Grid().box(3, 0, -20, 3, 0, 20, Cell.SOLID);
        PathSearch s = run(g, 0, 0, 0, new Goal(3, 1, 0, 0), false);
        assertEquals(Status.FOUND, s.status());
        assertEquals(Moves.Kind.ASCEND, s.path().last().kind());
        // 天花板压在 y = 2：起跳空间不够
        g.box(-20, 2, -20, 20, 2, 20, Cell.SOLID);
        assertNotEquals(Status.FOUND, run(g, 0, 0, 0, new Goal(3, 1, 0, 0), false).status());
    }

    @Test
    void twoHighWallCannotBeJumped() {
        Grid g = new Grid().box(3, 0, -30, 3, 1, 30, Cell.SOLID);
        PathSearch s = run(g, 0, 0, 0, new Goal(6, 0, 0, 0), false);
        assertNotEquals(Status.FOUND, s.status());
    }

    @Test
    void fenceIsNotSteppedOn() {
        Grid g = new Grid().box(3, 0, -30, 3, 0, 30, Cell.TALL);
        assertNotEquals(Status.FOUND, run(g, 0, 0, 0, new Goal(6, 0, 0, 0), false).status());
    }

    @Test
    void dropAtMostThreeUnlessWater() {
        // 1×1 高柱，站在顶上
        Grid g = new Grid().box(0, 0, 0, 0, 2, 0, Cell.SOLID);
        PathSearch s = run(g, 0, 3, 0, new Goal(3, 0, 0, 0), false);
        assertEquals(Status.FOUND, s.status());
        assertTrue(has(s.path(), Moves.Kind.DESCEND));
        Grid high = new Grid().box(0, 0, 0, 0, 3, 0, Cell.SOLID);
        assertNotEquals(Status.FOUND, run(high, 0, 4, 0, new Goal(3, 0, 0, 0), false).status());
        high.set(1, 0, 0, Cell.WATER);
        assertEquals(Status.FOUND, run(high, 0, 4, 0, new Goal(3, 0, 0, 0), false).status());
    }

    @Test
    void lowCeilingBlocks() {
        // 1 格高的通道走不过去
        Grid g = new Grid().box(2, 1, -30, 4, 1, 30, Cell.SOLID);
        assertNotEquals(Status.FOUND, run(g, 0, 0, 0, new Goal(6, 0, 0, 0), false).status());
    }

    @Test
    void noCornerCutting() {
        Grid g = new Grid().set(1, 0, 0, Cell.SOLID).set(0, 0, 1, Cell.SOLID);
        PathSearch s = run(g, 0, 0, 0, new Goal(1, 0, 1, 0), false);
        assertEquals(Status.FOUND, s.status());
        assertTrue(s.path().size() > 2, "should go around the corner, not through it");
    }

    @Test
    void portalIsImpassableButStartInsideIsFine() {
        Grid g = new Grid().box(3, 0, -30, 3, 1, 30, Cell.PORTAL);
        assertNotEquals(Status.FOUND, run(g, 0, 0, 0, new Goal(6, 0, 0, 0), false).status());
        Grid gate = new Grid().box(0, 0, -1, 0, 2, 1, Cell.PORTAL);
        PathSearch out = run(gate, 0, 0, 0, new Goal(4, 0, 0, 0), false);
        assertEquals(Status.FOUND, out.status());
        assertTrue(out.path().steps().stream().skip(1).noneMatch(st -> st.x() == 0));
    }

    @Test
    void doorIsOpenedNotMined() {
        Grid g = new Grid().box(3, 0, -30, 3, 1, 30, Cell.SOLID).set(3, 0, 0, Cell.DOOR).set(3, 1, 0, Cell.DOOR);
        PathSearch s = run(g, 0, 0, 0, new Goal(6, 0, 0, 0), true);
        assertEquals(Status.FOUND, s.status());
        assertFalse(has(s.path(), Moves.Kind.BREAK));
    }

    @Test
    void swimsAcrossWater() {
        Grid g = new Grid().box(2, -3, -30, 4, -1, 30, Cell.WATER);
        PathSearch s = run(g, 0, 0, 0, new Goal(6, 0, 0, 0), false);
        assertEquals(Status.FOUND, s.status());
        assertTrue(has(s.path(), Moves.Kind.SWIM));
    }

    @Test
    void hazardIsAvoided() {
        Grid g = new Grid().box(3, -1, -30, 3, -1, 30, Cell.AVOID);
        // 岩浆沟 1 格宽，只能从 z = 0 的桥过
        g.set(3, -1, 0, Cell.SOLID);
        PathSearch s = run(g, 0, 0, 0, new Goal(6, 0, 0, 0), false);
        assertEquals(Status.FOUND, s.status());
        assertTrue(s.path().steps().stream().filter(st -> st.x() == 3).allMatch(st -> st.z() == 0));
    }

    @Test
    void enclosedTargetNeedsSecondPhaseAndCheapBlocks() {
        Grid g = new Grid();
        g.breakable(5, 0, -2, 9, 2, 2, 20);
        g.box(6, 0, -1, 8, 1, 1, Cell.OPEN);
        PathSearch walk = run(g, 0, 0, 0, new Goal(7, 0, 0, 0), false);
        assertEquals(Status.EXHAUSTED, walk.status());
        PathSearch dig = run(g, 0, 0, 0, new Goal(7, 0, 0, 0), true);
        assertEquals(Status.FOUND, dig.status());
        assertTrue(has(dig.path(), Moves.Kind.BREAK));

        Grid bars = new Grid();
        bars.breakable(5, 0, -2, 9, 2, 2, 500);
        bars.box(6, 0, -1, 8, 1, 1, Cell.OPEN);
        bars.blocks = false;
        assertEquals(Status.EXHAUSTED, run(bars, 0, 0, 0, new Goal(7, 0, 0, 0), true).status());
    }

    @Test
    void walkingPreferredOverDiggingWhenDetourIsShort() {
        // A（11-08）：挖块代价 = 实际破坏 tick + 6。木镐挖石头 ≈ 23 tick 一块，墙只有 3 格宽：绕 1–2 格（≈ 7 tick）比挖 2 块（2 × 29）便宜
        // 第二阶段的启发 × 9 很贪心，单跑会直接挖；挖 / 绕按两条路的代价比（Navigator 先走路、再比价）：走路的那条更便宜
        Grid g = new Grid().breakable(3, 0, -1, 3, 1, 1, 23);
        PathSearch walk = run(g, 0, 0, 0, new Goal(6, 0, 0, 0), false);
        assertEquals(Status.FOUND, walk.status());
        assertFalse(has(walk.path(), Moves.Kind.BREAK));
        PathSearch dig = run(g, 0, 0, 0, new Goal(6, 0, 0, 0), true);
        assertEquals(Status.FOUND, dig.status());
        assertTrue(walk.cost() < dig.cost(), "walk " + walk.cost() + " vs dig " + dig.cost());
    }

    @Test
    void diggingPreferredWhenTheDetourIsLong() {
        // 好镐挖石头 2 tick 一块：2 格高的墙两端各要绕 16 格，挖 2 块（2 × (2 + 6) = 16 tick ≈ 4.5 格疾跑）胜出
        Grid g = new Grid().breakable(3, 0, -15, 3, 1, 15, 2);
        PathSearch s = run(g, 0, 0, 0, new Goal(6, 0, 0, 0), true);
        assertEquals(Status.FOUND, s.status());
        assertTrue(has(s.path(), Moves.Kind.BREAK));
        assertTrue(s.cost() < 7 * Moves.SPRINT + 2 * (2 + 6) + 1, "cost " + s.cost());
    }

    /** 一条 BREAK 边的代价 = 平走 + Σ(破坏 tick + breakPenalty × digVsDetour)：工具决定价钱，不再是固定 100 的罚分 */
    @Test
    void digCostIsTheRealBreakTimePlusASmallOverhead() {
        double[] cheap = breakEdge(new Grid().breakable(1, 0, 0, 1, 1, 0, 2), Moves.Style.NONE);
        assertEquals(Moves.SPRINT + 2 * (2 + 6), cheap[0], 1e-9, "pickaxe through stone ≈ a couple of steps");
        assertTrue(cheap[0] - Moves.SPRINT < 5 * Moves.SPRINT, "two pickaxe digs cost under five sprinted blocks");
        // 每兵 digVsDetour 只乘固定开销
        assertEquals(Moves.SPRINT + 2 * (2 + 6 * 3), breakEdge(new Grid().breakable(1, 0, 0, 1, 1, 0, 2), new Moves.Style(1, 1, 3))[0], 1e-9);
        // 木板徒手 60 tick（刚好在上限）：每块 66，仍然贵
        assertEquals(Moves.SPRINT + 2 * 66, breakEdge(new Grid().breakable(1, 0, 0, 1, 1, 0, 60), Moves.Style.NONE)[0], 1e-9);
        // 徒手挖黑曜石 5000 tick（BreakSpeedTest）、徒手挖石头 150 tick：超过 maxBreakTicks，没有这条边
        assertTrue(Double.isNaN(breakEdge(new Grid().breakable(1, 0, 0, 1, 1, 0, 5000), Moves.Style.NONE)[0]));
        assertTrue(Double.isNaN(breakEdge(new Grid().breakable(1, 0, 0, 1, 1, 0, 150), Moves.Style.NONE)[0]));
    }

    /** 游在水里挖（脚不着地、眼睛在水里）按原版 ÷ 5 × 0.2：同一块 2 tick 的石头要 50 tick */
    @Test
    void digCostFollowsThePoseOnALadder() {
        // 挂在梯子上脚不着地 ÷ 5（原版 isOnGround）；漂在水里不再出挖块边（water_exit.md：出水是子目标，不往岸里挖），见 WaterExitTest
        int ladder = Cell.OPEN | Cell.FIXED | Cell.CLIMB;
        Grid g = new Grid().set(0, 0, 0, ladder).set(0, -1, 0, ladder).set(0, 1, 0, ladder).breakable(1, 0, 0, 1, 1, 0, 2);
        double[] e = breakEdge(g, Moves.Style.NONE);
        assertEquals(Moves.SPRINT + 2 * (10 + 6), e[0], 1e-9);
        Grid water = new Grid().box(-3, -1, -3, 0, 3, 3, Cell.WATER).breakable(1, 0, 0, 1, 1, 0, 2);
        assertTrue(Double.isNaN(breakEdge(water, Moves.Style.NONE)[0]), "afloat in water: no BREAK edge");
    }

    /**
     * 挖 / 绕比价门（A，Navigator.digCompare）：走路的完整路比挖直线的估价贵才起第二阶段比价，比价按两条路的代价取便宜的。
     * 长墙（两端各绕 16 格）+ 好镐：估价 = 6 格疾跑 + 2 × (2 + 6)，比绕路便宜，第二阶段的挖路也比绕路便宜 → 挖；
     * 3 格宽、木镐（23 tick）的墙：估价比绕路贵，不起比价
     */
    @Test
    void digLineGatesTheDigCompare() {
        Grid wall = new Grid().breakable(3, 0, -15, 3, 1, 15, 2);
        Goal goal = new Goal(6, 0, 0, 0);
        double est = PathSearch.digLine(wall, P, Moves.Style.NONE, 0, 0, 0, goal);
        assertEquals(6 * Moves.SPRINT + 2 * (2 + 6), est, 1e-9);
        PathSearch walk = run(wall, 0, 0, 0, goal, false);
        assertEquals(Status.FOUND, walk.status());
        assertTrue(walk.cost() > est, "walk " + walk.cost() + " vs line " + est);
        PathSearch dig = run(wall, 0, 0, 0, goal, true);
        assertTrue(dig.path().complete() && dig.cost() < walk.cost(), "dig " + dig.cost() + " vs walk " + walk.cost());

        Grid shortWall = new Grid().breakable(3, 0, -1, 3, 1, 1, 23);
        double est2 = PathSearch.digLine(shortWall, P, Moves.Style.NONE, 0, 0, 0, goal);
        assertTrue(run(shortWall, 0, 0, 0, goal, false).cost() < est2, "short detour never starts a compare");
    }

    /**
     * 11-08 GameTest 红（ac_dig_long_detour_wall / ac_dig_cobblestone_wall_line）：真网格的身体扫掠在挖开那一格之后的下一步还碰到没挖的墙，
     * 估价成了 +∞、比价从不起。挖开的格要在下一步按空算（同搜索里 BREAK 节点的 afterBreaking）；1 格厚、2 格厚的墙都一样
     */
    @Test
    void digLineTreatsTheCellsItJustDugAsAirForTheNextStep() {
        Goal goal = new Goal(6, 0, 0, 0);
        Grid one = new Grid().breakable(3, 0, -15, 3, 1, 15, 2);
        one.bodySweep = true;
        assertEquals(6 * Moves.SPRINT + 2 * (2 + 6), PathSearch.digLine(one, P, Moves.Style.NONE, 0, 0, 0, goal), 1e-9);
        Grid two = new Grid().breakable(3, 0, -15, 4, 1, 15, 2);
        two.bodySweep = true;
        assertEquals(6 * Moves.SPRINT + 4 * (2 + 6), PathSearch.digLine(two, P, Moves.Style.NONE, 0, 0, 0, goal), 1e-9);
    }

    @Test
    void digLineIsInfiniteWithoutAWallOrWithAnUnbreakableOne() {
        Goal goal = new Goal(6, 0, 0, 0);
        assertEquals(Double.POSITIVE_INFINITY, PathSearch.digLine(new Grid(), P, Moves.Style.NONE, 0, 0, 0, goal));
        Grid obsidian = new Grid().box(3, 0, -15, 3, 1, 15, Cell.SOLID);
        assertEquals(Double.POSITIVE_INFINITY, PathSearch.digLine(obsidian, P, Moves.Style.NONE, 0, 0, 0, goal));
        // 超出一段（SEGMENT）不估
        assertEquals(Double.POSITIVE_INFINITY, PathSearch.digLine(new Grid().breakable(3, 0, -5, 3, 1, 5, 2), P, Moves.Style.NONE, 0, 0, 0, new Goal(60, 0, 0, 0)));
    }

    /** 斜着的直线按八方向距离计水平耗时；往高处的墙按上 1 格的挖法估 */
    @Test
    void digLineDiagonalAndStepUp() {
        Grid g = new Grid().breakable(-10, 0, 3, 10, 1, 3, 2);
        double est = PathSearch.digLine(g, P, Moves.Style.NONE, 0, 0, 0, new Goal(4, 0, 6, 0));
        assertEquals(2 * Moves.SPRINT + 4 * Moves.DIAGONAL + 2 * (2 + 6), est, 1e-9);
        // 1 格台阶上面压着 1 格墙（台阶 y 0 实心，y 1 可挖）：上 1 格挖 1 块
        Grid step = new Grid().box(3, 0, -15, 6, 0, 15, Cell.SOLID).breakable(3, 1, -15, 3, 1, 15, 2);
        double up = PathSearch.digLine(step, P, Moves.Style.NONE, 0, 0, 0, new Goal(6, 1, 0, 0));
        assertEquals(6 * Moves.SPRINT + (Moves.JUMP_UP - Moves.SPRINT) + (2 + 6), up, 1e-9);
    }

    /** 生产档（skills/pursue.json L）：breakPenalty 20 */
    static final NavParams P20 = new NavParams(2000, 200, 4000, 16, 8, 1.5, 3, 16, 6, 60, 20, 60, 6, 32, 4,
            10, 2.0, 2.0, 20, 2.0, 40, 20);

    /**
     * F2（replay_city_hill_1120 §2.2，作者 11-20「把两格 / 三格高差搭到一个高差更合理」）：贴着 2 / 3 格高的山体（后面还是实心，挖泥 15 tick），
     * 带改地形的搜索（启发 × 13.5）垫块上去，不往山体里凿台阶
     */
    @Test
    void twoAndThreeHighRisesArePlacedNotDugIntoTheHill() {
        for (int h = 2; h <= 3; h++) {
            Grid g = new Grid().breakable(3, 0, -20, 24, h - 1, 20, 15);
            PathSearch s = new PathSearch(g, P20, 0, 0, 0, new Goal(12, h, 0, 0), true);
            while (s.status() == Status.RUNNING) s.step(1000);
            assertTrue(s.path().complete(), h + "-high: " + s.status());
            assertFalse(has(s.path(), Moves.Kind.BREAK), h + "-high rise dug into the hill: " + s.path().steps());
            assertTrue(has(s.path(), Moves.Kind.PILLAR) || has(s.path(), Moves.Kind.STAIR), h + "-high: " + s.path().steps());
        }
    }

    /** 削台沿不算埋着挖：1 格厚、2 格高的墙后面是空的（不是山体），往上挖的那一步不加价，好镐（2 tick）照样挖得比垫便宜 */
    @Test
    void shavingAThinLedgeIsNotEmbeddedDigging() {
        Grid g = new Grid().breakable(3, 0, -20, 3, 1, 20, 2).box(4, -1, -20, 24, -1, 20, Cell.SOLID).box(4, 0, -20, 24, 1, 20, Cell.OPEN);
        double[] up = new double[]{Double.NaN};
        Moves.expand(g, P20, 2, 0, 0, true, false, Moves.Style.NONE, (nx, ny, nz, cost, kind, e) -> {
            if (kind == Moves.Kind.BREAK && nx == 3 && ny == 1 && nz == 0) up[0] = cost;
        });
        assertEquals(Math.max(Moves.SPRINT, Moves.JUMP_UP) + (2 + 20), up[0], 1e-9, "one block, no embedded surcharge");
    }

    /** E3：刚挖失败过的格冷却期内规划不再挖它——换一列挖（不再每 tick 选回同一条边、马上 failedRecently） */
    @Test
    void failedDigCellsAreNotPickedAgainDuringTheCooldown() {
        Grid g = new Grid().breakable(3, 0, -15, 3, 1, 15, 2);
        PathSearch first = run(g, 0, 0, 0, new Goal(6, 0, 0, 0), true);
        var steps = first.path().steps();
        int i = 1;
        while (steps.get(i).kind() != Moves.Kind.BREAK) i++;
        Path.Step from = steps.get(i - 1), dig = steps.get(i);
        assertFalse(Double.isNaN(breakEdgeAt(g, from, dig)));
        for (long e : dig.edits()) g.failed.add(e);
        assertTrue(Double.isNaN(breakEdgeAt(g, from, dig)), "the failed edge is not generated");
        PathSearch again = run(g, 0, 0, 0, new Goal(6, 0, 0, 0), true);
        assertEquals(Status.FOUND, again.status());
        for (Path.Step st : again.path().steps())
            if (st.edits() != null) for (long e : st.edits()) assertFalse(g.failed.contains(e), "re-planned through a failed cell");
    }

    private static double breakEdgeAt(Grid g, Path.Step from, Path.Step target) {
        double[] out = {Double.NaN};
        Moves.expand(g, P, from.x(), from.y(), from.z(), true, false, Moves.Style.NONE, (x, y, z, cost, kind, e) -> {
            if (kind == Moves.Kind.BREAK && x == target.x() && y == target.y() && z == target.z()) out[0] = cost;
        });
        return out[0];
    }

    /** E4：第二阶段只展开起点时的诊断列出起点、搜索盒与各方向的格子分类 / 挖掘 tick */
    @Test
    void explainStartListsWhyNoEdgeLeavesTheStart() {
        Grid g = new Grid().box(-1, 0, -1, 1, 2, 1, Cell.SOLID);
        g.set(0, 0, 0, Cell.OPEN).set(0, 1, 0, Cell.OPEN);
        g.blocks = false;
        PathSearch s = run(g, 0, 0, 0, new Goal(6, 0, 0, 0), true);
        assertEquals(Status.EXHAUSTED, s.status());
        assertEquals(1, s.expanded());
        String why = s.explainStart();
        assertTrue(why.contains("no edges"), why);
        assertTrue(why.contains("(1,0)[b=") && why.contains(" f=4/X"), why);
        // 有边时列出每条边与 relax 的结果
        String open = run(new Grid(), 0, 0, 0, new Goal(6, 0, 0, 0), true).explainStart();
        assertTrue(open.contains("WALK@1,0,0:ok"), open);
    }

    /**
     * 「门还有石栅栏」（作者 11-08）：1 格宽走廊里一块竖着的活板门（中心柱判成 OPEN | FIXED，只有身体扫掠过不去）：第一阶段过不去，
     * 第二阶段挖开它（edits = 那一格，代价 = 平走 + 破坏 tick + 6）；挖不动（NO_BREAK，如开着的木门板）就没有这条边
     */
    @Test
    void thinBlockersInTheSweepAreDugInPhaseTwo() {
        Grid g = new Grid().box(-5, 0, -1, 10, 1, -1, Cell.SOLID).box(-5, 0, 1, 10, 1, 1, Cell.SOLID).box(-5, 0, 0, -5, 1, 0, Cell.SOLID);
        g.set(1, 0, 0, Cell.OPEN | Cell.FIXED);
        long trap = Moves.pack(1, 0, 0);
        g.breaks.put(trap, 10);
        g.sweep(0, 0, 0, 1, 0, trap);
        g.blocks = false;
        Goal goal = new Goal(6, 0, 0, 0);
        assertNotEquals(Status.FOUND, run(g, 0, 0, 0, goal, false).status());
        PathSearch dig = run(g, 0, 0, 0, goal, true);
        assertEquals(Status.FOUND, dig.status());
        Path.Step b = dig.path().steps().stream().filter(st -> st.kind() == Moves.Kind.BREAK).findFirst().orElseThrow();
        assertArrayEquals(new long[]{trap}, b.edits());
        assertEquals(1, b.x());
        g.breaks.remove(trap);
        assertNotEquals(Status.FOUND, run(g, 0, 0, 0, goal, true).status());
    }

    /** 从 (0, 0, 0) 往 +x 的 BREAK 边代价，没有为 NaN */
    private static double[] breakEdge(Grid g, Moves.Style st) {
        double[] out = {Double.NaN};
        Moves.expand(g, P, 0, 0, 0, true, false, st, (x, y, z, cost, kind, e) -> {
            if (kind == Moves.Kind.BREAK && x == 1 && y == 0 && z == 0) out[0] = cost;
        });
        return out;
    }

    @Test
    void pillarsUpWhenTargetIsOnTopOfATower() {
        Grid g = new Grid().box(3, 0, 0, 3, 3, 0, Cell.SOLID);
        assertNotEquals(Status.FOUND, run(g, 0, 0, 0, new Goal(3, 4, 0, 0), false).status());
        PathSearch s = run(g, 0, 0, 0, new Goal(3, 4, 0, 0), true);
        assertEquals(Status.FOUND, s.status());
        assertTrue(has(s.path(), Moves.Kind.PILLAR));
    }

    @Test
    void budgetGivesPartialPathWithProgress() {
        NavParams small = new NavParams(2000, 200, 30, 16, 8, 1.5, 3, 16, 6, 60, 100, 60, 6, 32, 4,
                10, 2.0, 2.0, 20, 2.0, 40, 20);
        Grid g = new Grid().box(10, 0, -3, 10, 1, 3, Cell.SOLID);
        PathSearch s = new PathSearch(g, small, 0, 0, 0, new Goal(20, 0, 0, 0), false);
        assertEquals(10, s.step(10));
        assertEquals(Status.RUNNING, s.status());
        while (s.status() == Status.RUNNING) s.step(10);
        assertEquals(Status.PARTIAL, s.status());
        assertFalse(s.path().complete());
        assertTrue(s.progressed());
    }

    @Test
    void looseGoal() {
        PathSearch s = run(new Grid(), 0, 0, 0, new Goal(10, 0, 0, 2), false);
        assertEquals(Status.FOUND, s.status());
        assertEquals(8, s.path().last().x());
    }

    @Test
    void directLine() {
        Grid g = new Grid();
        assertTrue(PathSearch.directLine(g, P, 0.5, 0, 0.5, 10.3, 0, 4.2));
        g.set(3, 0, 0, Cell.SOLID);
        assertTrue(PathSearch.directLine(g, P, 0.5, 0, 0.5, 6.5, 1, 0.5), "1-block step is direct");
        g.set(3, 1, 0, Cell.SOLID);
        assertFalse(PathSearch.directLine(g, P, 0.5, 0, 0.5, 6.5, 0, 0.5));
        Grid portal = new Grid().set(2, 0, 0, Cell.PORTAL);
        assertFalse(PathSearch.directLine(portal, P, 0.5, 0, 0.5, 6.5, 0, 0.5));
    }

    /** terrain_sweep_1120 密林：中心线从树干斜角旁边过去（不进树干那一格），0.6 宽的身体会擦上；贴墙平行走、悬在崖边外的边线照旧算通 */
    @Test
    void directLineCountsBodyWidth() {
        Grid trunk = new Grid().box(1, 0, 1, 1, 4, 1, Cell.SOLID);
        assertTrue(PathSearch.directLine(trunk, P, 0.7, 0, 0.8, 6.5, 0, 1.5), "centre line misses the trunk cell");
        assertFalse(PathSearch.directBody(trunk, P, 0.7, 0, 0.8, 6.5, 0, 1.5), "body clips the trunk corner");
        assertTrue(PathSearch.directBody(trunk, P, 0.5, 0, 0.3, 6.5, 0, 0.3), "0.3 from the trunk face, walking parallel");
        Grid wall = new Grid().box(0, 0, 1, 8, 1, 1, Cell.SOLID);
        assertTrue(PathSearch.directBody(wall, P, 0.5, 0, 0.7, 7.5, 0, 0.7), "pressed against a wall, walking along it");
        Grid ledge = new Grid().box(0, -4, -1, 8, -1, -1, Cell.OPEN);
        assertTrue(PathSearch.directBody(ledge, P, 0.5, 0, 0.2, 7.5, 0, 0.2), "edge hangs over a drop, centre on the floor");
    }

    /**
     * 08_11 (−88, 71, −2376) 的地形（存档逐列读出，局部坐标 x + 100、y − 70、z + 2376）：整块与下半砖交替的台阶，每级 0.5 格；
     * x = 12 一列在 z = −1..1 有个坑（坑底顶面 0），西边 x = 11 是 y = 1 的下半砖（顶面 1.5）。从坑底上去要 1.5 格，跳不上
     */
    static Grid slabStairs() {
        Grid g = new Grid().box(0, -3, -6, 24, 4, 6, Cell.OPEN);
        for (int x = 0; x <= 24; x++) {
            // 顶面（半格）：x ≥ 16 → −1.0，15 → −0.5，14 → 0，13 → 0.5，12 → 1.0（坑 0），11 → 1.5，10 → 2.0，9 → 2.5，≤ 8 → 3.0
            double top = x >= 16 ? -1.0 : x <= 8 ? 3.0 : -1.0 + (16 - x) * 0.5;
            for (int z = -6; z <= 6; z++) {
                double t = x == 12 && z >= -1 && z <= 1 ? 0.0 : top;
                int full = (int) Math.floor(t);
                g.box(x, -3, z, x, full - 1, z, Cell.SOLID);
                if (t > full) g.set(x, full, z, Cell.LOW | Cell.HIGH_LOW);
            }
        }
        return g;
    }

    @Test
    void ascendIntoSlabNeedsSlabUnderfoot() {
        Grid g = slabStairs();
        // 坑底 (12, 0, 0) → 西边下半砖 (11, 1, 0)：起 1.5 格，不是合法的上 1 格
        PathSearch s = run(g, 12, 0, 0, new Goal(4, 3, 0, 0), false);
        assertEquals(Status.FOUND, s.status());
        java.util.List<Path.Step> st = s.path().steps();
        for (int i = 1; i < st.size(); i++) {
            Path.Step a = st.get(i - 1), b = st.get(i);
            if (b.kind() == Moves.Kind.ASCEND && Cell.has(g.cell(b.x(), b.y(), b.z()), Cell.LOW)) {
                assertTrue(Cell.has(g.cell(a.x(), a.y(), a.z()), Cell.LOW), "1.5-block ascent " + a + " -> " + b);
            }
        }
        assertNotEquals(11, st.get(1).x(), "first step must leave the pit sideways or east, not straight up the 1.5 step");
        // 直线检查同一条规则：坑底往西不是直线可走
        assertFalse(PathSearch.directLine(g, P, 12.5, 0, 0.5, 4.5, 3, 0.5));
        // 半砖 → 上一级半砖（各 0.5 + 1）仍是合法的上 1 格
        Grid stairs = new Grid().set(1, 0, 0, Cell.LOW | Cell.HIGH_LOW).box(2, 0, 0, 2, 0, 0, Cell.SOLID).set(2, 1, 0, Cell.LOW | Cell.HIGH_LOW);
        PathSearch up = run(stairs, 1, 0, 0, new Goal(2, 1, 0, 0), false);
        assertEquals(Status.FOUND, up.status());
        // 三层雪（顶高 0.25）在上一级：从整块地面起 1.25 格，跳得上
        Grid snow = new Grid().box(2, 0, 0, 2, 0, 0, Cell.SOLID).set(2, 1, 0, Cell.LOW);
        assertEquals(Status.FOUND, run(snow, 1, 0, 0, new Goal(2, 1, 0, 0), false).status());
    }

    @Test void partialSupportUsesActualJumpHeightAndSweptClearance() {
        Grid coarse = new Grid().set(0, 0, 0, Cell.LOW).set(1, 0, 0, Cell.SOLID).set(1, 1, 0, Cell.LOW | Cell.HIGH_LOW);
        double[] support = {0.125};
        boolean[] clear = {true};
        BlockGrid exact = new BlockGrid() {
            public int cell(int x, int y, int z) { return coarse.cell(x, y, z); }
            public int breakTicks(int x, int y, int z) { return NO_BREAK; }
            public boolean hasBlocks() { return false; }
            public double standY(int x, int y, int z) { return x == 0 && y == 0 ? support[0] : BlockGrid.super.standY(x, y, z); }
            public boolean walkClear(int x, int y, int z, int nx, int nz) { return clear[0]; }
        };
        assertFalse(Moves.stepUp(exact, 0, 0, 0, 1, 0), "thin snow to raised slab needs 1.375, above jump apex");
        support[0] = 0.5;
        assertTrue(Moves.stepUp(exact, 0, 0, 0, 1, 0), "slab to raised slab is one block");
        coarse.set(1, 0, 0, Cell.OPEN).set(1, 1, 0, Cell.OPEN);
        assertTrue(PathSearch.directLine(exact, P, 0.5, 0, 0.5, 1.5, 0, 0.5));
        clear[0] = false;
        assertFalse(PathSearch.directLine(exact, P, 0.5, 0, 0.5, 1.5, 0, 0.5), "thin edge panel must block direct walk");
        var edges = new java.util.ArrayList<String>();
        Moves.expand(exact, P, 0, 0, 0, false, false, (x,y,z,c,k,e) -> {if(x==1 && y==0 && z==0) edges.add(k.name());});
        assertTrue(edges.isEmpty(), "A* must use the same swept clearance");
    }

    @Test
    void followerJumpsAtStepAndAsksToMine() {
        Grid g = new Grid().box(2, 0, -20, 2, 0, 20, Cell.SOLID);
        PathSearch s = run(g, 0, 0, 0, new Goal(2, 1, 0, 0), false);
        PathFollow f = new PathFollow();
        f.set(s.path());
        PathFollow.Drive d = f.tick(g, P, 1.5, 0, 0.5, true, false, false);
        assertTrue(d.forward);
        assertTrue(d.jump);

        Grid wall = new Grid();
        wall.breakable(5, 0, -2, 9, 2, 2, 20);
        wall.box(6, 0, -1, 8, 1, 1, Cell.OPEN);
        PathSearch dig = run(wall, 3, 0, 0, new Goal(7, 0, 0, 0), true);
        f.set(dig.path());
        d = f.tick(wall, P, 4.5, 0, 0.5, true, false, false);
        assertEquals(PathFollow.Action.MINE, d.action);
        assertFalse(d.forward);
        assertEquals(5, d.ax);
    }

    // ---------------- 0.7.2 搭路（docs/research/baritone_notes.md） ----------------

    @Test
    void stairBridgeAcrossVoidUsesFewerBlocksThanHeightPlusDistance() {
        // 对岸在 12 格外（x = 12 起）、高 6 格：脚站在 (12, 6, 0)
        Grid g = voidGap(11, 6);
        PathSearch s = run(g, 0, 0, 0, new Goal(13, 6, 0, 0), true);
        assertEquals(Status.FOUND, s.status());
        int n = placedBlocks(s.path());
        assertTrue(n < 12 + 6, "placed " + n + " blocks");
        assertTrue(has(s.path(), Moves.Kind.STAIR), "climbs by stair-bridging");
        assertEquals(n, s.used());
    }

    @Test
    void blockBudgetRejectsPlansThatNeedMoreBlocks() {
        Grid g = voidGap(11, 0);
        g.count = 8;
        PathSearch s = run(g, 0, 0, 0, new Goal(13, 0, 0, 0), true);
        assertNotEquals(Status.FOUND, s.status());
        assertTrue(placedBlocks(s.path()) <= 8);
        g.count = 64;
        assertEquals(Status.FOUND, run(g, 0, 0, 0, new Goal(13, 0, 0, 0), true).status());
    }

    @Test
    void outOfBlocksTakesTheWalkingDetour() {
        // 峡谷在 z = 10 处有一座天然桥：块不够就绕过去
        Grid g = voidGap(11, 0).box(1, -1, 10, 11, -1, 10, Cell.SOLID);
        g.count = 4;
        PathSearch s = run(g, 0, 0, 0, new Goal(13, 0, 0, 0), true);
        assertEquals(Status.FOUND, s.status());
        assertEquals(0, placedBlocks(s.path()));
    }

    @Test
    void scarceBlocksCostMore() {
        Grid g = voidGap(5, 0);
        g.count = 1000;
        PathSearch rich = run(g, 0, 0, 0, new Goal(7, 0, 0, 0), true);
        g.count = 6;
        PathSearch poor = run(g, 0, 0, 0, new Goal(7, 0, 0, 0), true);
        assertEquals(Status.FOUND, poor.status());
        assertTrue(poor.cost() > rich.cost() + 1, "rich " + rich.cost() + " poor " + poor.cost());
    }

    @Test
    void diagonalBridgeOnlyWithAFaceToPlaceAgainst() {
        java.util.List<Moves.Kind> kinds = new java.util.ArrayList<>();
        java.util.List<int[]> to = new java.util.ArrayList<>();
        Moves.Sink sink = (x, y, z, c, k, e) -> { kinds.add(k); to.add(new int[]{x, y, z}); };
        // 起点 (0,0,0) 站在实地上，四周虚空：斜方向不能搭
        Grid g = new Grid().box(-3, -40, -3, 3, 5, 3, Cell.OPEN).set(0, -1, 0, Cell.SOLID);
        Moves.expand(g, P, 0, 0, 0, true, false, sink);
        for (int i = 0; i < kinds.size(); i++) {
            int[] t = to.get(i);
            assertFalse(kinds.get(i) == Moves.Kind.BRIDGE && t[0] != 0 && t[2] != 0, "diagonal bridge over pure void");
        }
        // (1,-1,0) 是实地：斜到 (1,0,1) 可以贴它的侧面放
        g.set(1, -1, 0, Cell.SOLID);
        kinds.clear();
        to.clear();
        Moves.expand(g, P, 0, 0, 0, true, false, sink);
        boolean diag = false;
        for (int i = 0; i < kinds.size(); i++) diag |= kinds.get(i) == Moves.Kind.BRIDGE && to.get(i)[0] == 1 && to.get(i)[2] == 1;
        assertTrue(diag);
    }

    @Test
    void farGoalIsPlannedInSegments() {
        PathSearch s = run(new Grid(), 0, 0, 0, new Goal(120, 0, 0, 0), false);
        assertFalse(s.path().complete());
        assertTrue(s.progressed());
        assertTrue(s.path().last().x() <= PathSearch.SEGMENT + P.marginXZ(), "last " + s.path().last().x());
        assertTrue(s.path().last().x() >= PathSearch.SEGMENT - 2);
    }

    @Test
    void styleScalesOnlyPenalties() {
        Grid g = voidGap(3, 0);
        PathSearch thrifty = new PathSearch(g, P, 0, 0, 0, new Goal(5, 0, 0, 0), true, new Moves.Style(2, 1, 1));
        PathSearch loose = new PathSearch(g, P, 0, 0, 0, new Goal(5, 0, 0, 0), true, new Moves.Style(0.5, 1, 1));
        while (thrifty.status() == Status.RUNNING) thrifty.step(1000);
        while (loose.status() == Status.RUNNING) loose.step(1000);
        assertEquals(3, placedBlocks(thrifty.path()));
        assertEquals(3, placedBlocks(loose.path()));
        // 罚分 60 × 3 块 × (2 − 0.5)
        assertEquals(60 * 3 * 1.5, thrifty.cost() - loose.cost(), 1e-6);
    }

    static PathSearch runStyled(Grid g, Goal goal, boolean edits, Moves.Style st) {
        PathSearch s = new PathSearch(g, P, 0, 0, 0, goal, edits, st);
        while (s.status() == Status.RUNNING) s.step(1000);
        return s;
    }

    /** 4x：疾跑跳过 3 格宽的虚空坑是走路类移动（第一阶段），按每兵意愿：0 不跳；0.3 没别的路时也跳深坑（11-20 去掉意愿 ≥ 0.5 的深坑门槛，只在代价上罚），0.8 跳 */
    @Test
    void parkourAcrossGapsByWillingness() {
        Grid deep = voidGap(3, 0);
        Goal goal = new Goal(6, 0, 0, 0);
        assertNotEquals(Status.FOUND, runStyled(deep, goal, false, new Moves.Style(1, 1, 1, 0)).status());
        PathSearch low = runStyled(deep, goal, false, new Moves.Style(1, 1, 1, 0.3));
        assertEquals(Status.FOUND, low.status());
        assertTrue(has(low.path(), Moves.Kind.PARKOUR));
        PathSearch s = runStyled(deep, goal, false, new Moves.Style(1, 1, 1, 0.8));
        assertEquals(Status.FOUND, s.status());
        assertTrue(has(s.path(), Moves.Kind.PARKOUR));
        // 4 格宽（O11 D1，作者 11-20 录像 #5 空手跳过）：身后有 SprintJump.RUN_UP4 格同高助跑就规划跳坑；助跑只有 2 格（x = −3 那一列是坑）跳不过去
        PathSearch four = runStyled(voidGap(4, 0), new Goal(7, 0, 0, 0), false, new Moves.Style(1, 1, 1, 1));
        assertEquals(Status.FOUND, four.status());
        assertTrue(has(four.path(), Moves.Kind.PARKOUR));
        assertNotEquals(Status.FOUND, runStyled(voidGap(4, 0).box(-3, -40, -30, -3, 20, 30, Cell.OPEN), new Goal(7, 0, 0, 0), false, new Moves.Style(1, 1, 1, 1)).status());
        // 2 格宽、2 格深的浅沟：意愿低的也跳（掉下去不受伤）
        Grid shallow = new Grid().box(1, -2, -30, 2, -1, 30, Cell.OPEN);
        PathSearch sh = runStyled(shallow, new Goal(4, 0, 0, 0), false, new Moves.Style(1, 1, 1, 0.3));
        assertEquals(Status.FOUND, sh.status());
        assertTrue(has(sh.path(), Moves.Kind.PARKOUR));
    }

    /** TODO 4zbh G3：不能疾跑的兵不规划要疾跑的 3 格坑，11-13 起也不规划 2 格坑（走路满速才够，执行层保证不了）；1 格深坑照样规划（运动学见 Moves.parkour） */
    @Test
    void noSprintPlansOnlyGapsWalkableJumpsClear() {
        Moves.Style keen = new Moves.Style(1, 1, 1, 0.9);
        for (int gap = 1; gap <= 3; gap++) {
            Grid g = voidGap(gap, 0);
            Goal goal = new Goal(gap + 3, 0, 0, 0);
            assertTrue(has(runStyled(g, goal, false, keen).path(), Moves.Kind.PARKOUR), "sprinting control, gap " + gap);
            g.sprint = false;
            PathSearch s = runStyled(g, goal, false, keen);
            if (gap <= 1) {
                assertEquals(Status.FOUND, s.status(), "no sprint, gap " + gap);
                assertTrue(has(s.path(), Moves.Kind.PARKOUR), "no sprint, gap " + gap);
            } else assertTrue(s.status() != Status.FOUND && (s.path() == null || !has(s.path(), Moves.Kind.PARKOUR)), "no sprint, gap " + gap);
        }
    }

    @Test
    void routePreferenceIsStablePerUnitAndChoosesDifferentSafeDetours() {
        Grid g = new Grid().box(3, 0, -1, 5, 3, 1, Cell.SOLID);
        java.util.Set<String> routes = new java.util.HashSet<>();
        for (long seed = 0; seed < 20; seed++) {
            Moves.Style style = new Moves.Style(1, 1, 1, 0, 0.6, seed);
            assertTrue(style.noise(4, 6) >= 0 && style.noise(4, 6) <= 0.6 * Moves.SPRINT);
            String previous = null;
            for (int repeat = 0; repeat < 2; repeat++) {
                PathSearch s = new PathSearch(g, P, 0, 0, 0, new Goal(8, 0, 0, 0), false, style);
                while (s.status() == Status.RUNNING) s.step(200);
                assertEquals(Status.FOUND, s.status());
                String route = s.path().steps().toString();
                if (previous != null) assertEquals(previous, route);
                previous = route;
                routes.add(route);
                for (Path.Step st : s.path().steps()) assertTrue(Moves.standable(g, st.x(), st.y(), st.z()));
            }
        }
        assertTrue(routes.size() > 1, "individual preference should break symmetric route ties");
    }

    @Test
    void wideSearchFindsExitBehindStartBeyondDefaultMargin() {
        Grid g = new Grid().box(-40, 0, -2, 2, 3, -2, Cell.SOLID)
                .box(-40, 0, 2, 2, 3, 2, Cell.SOLID).box(2, 0, -2, 2, 3, 2, Cell.SOLID);
        NavParams normal = margin(24);
        Goal goal = new Goal(8, 0, 0, 0);
        PathSearch s = new PathSearch(g, normal, 0, 0, 0, goal, false);
        while (s.status() == Status.RUNNING) s.step(200);
        assertNotEquals(Status.FOUND, s.status());
        assertTrue(s.needsDetour());
        PathSearch wide = new PathSearch(g, normal.detour(), 0, 0, 0, goal, false);
        while (wide.status() == Status.RUNNING) wide.step(200);
        assertEquals(Status.FOUND, wide.status());
        assertTrue(wide.path().steps().stream().anyMatch(st -> st.x() < -40));
        assertEquals(normal.nodesPerTick(), normal.detour().nodesPerTick());
    }

    /** replay_fix_1121 A1：翻过比起点和目标都高出 12 格的山脊才走得到：默认 ±8 高度盒找不到，放宽搜索要找到 */
    @Test
    void wideSearchClimbsRidgeAboveDefaultHeightMargin() {
        Grid g = new Grid();
        for (int x = 10; x <= 33; x++) {
            int h = x <= 21 ? x - 9 : 12 - (x - 21);
            if (h > 0) g.box(x, 0, -100, x, h - 1, 100, Cell.SOLID);
        }
        NavParams normal = margin(24);
        Goal goal = new Goal(38, 0, 0, 0);
        PathSearch s = new PathSearch(g, normal, 0, 0, 0, goal, false);
        while (s.status() == Status.RUNNING) s.step(200);
        assertNotEquals(Status.FOUND, s.status());
        PathSearch wide = new PathSearch(g, normal.detour(), 0, 0, 0, goal, false);
        while (wide.status() == Status.RUNNING) wide.step(200);
        assertEquals(Status.FOUND, wide.status());
        assertTrue(wide.path().steps().stream().anyMatch(st -> st.y() >= 12));
    }

    @Test
    void exhaustedNodeBudgetAlsoRequestsDetour() {
        Grid g = new Grid().box(3, 0, -12, 3, 4, 12, Cell.SOLID);
        NavParams tiny = new NavParams(200, 20, 10, 24, 8, 1.5, 3, 16, 6, 60, 100, 60, 6, 32, 4, 10, 2, 2, 20, 2, 40, 20);
        PathSearch s = new PathSearch(g, tiny, 0, 0, 0, new Goal(8, 0, 0, 0), false);
        while (s.status() == Status.RUNNING) s.step(20);
        assertEquals(Status.PARTIAL, s.status());
        assertTrue(s.needsDetour());
    }

    @Test
    void ladderIsBidirectionalAndNeedsContinuousRungs() {
        Grid g = new Grid().box(1, 0, 0, 1, 7, 0, Cell.SOLID).box(0, 0, 0, 0, 7, 0, Cell.OPEN | Cell.CLIMB);
        PathSearch up = run(g, -1, 0, 0, new Goal(1, 8, 0, 0), false);
        assertEquals(Status.FOUND, up.status());
        assertTrue(has(up.path(), Moves.Kind.CLIMB));
        PathSearch down = run(g, 1, 8, 0, new Goal(-1, 0, 0, 0), false);
        assertEquals(Status.FOUND, down.status());
        assertTrue(has(down.path(), Moves.Kind.CLIMB));
        g.set(0, 3, 0, Cell.OPEN).set(0, 4, 0, Cell.OPEN);
        assertNotEquals(Status.FOUND, run(g, -1, 0, 0, new Goal(1, 8, 0, 0), false).status());
    }

    /** 挖只挖挡身体的格：脚下（支撑自己的那块）和目标脚下从不挖，哪怕它们也挖得动、下面是虚空 */
    @Test
    void digNeverRemovesTheSupportBlock() {
        // 一条悬空的 1 格宽石桥（下面虚空），中间一段 2 格厚的墙；桥面本身也"挖得动"
        Grid g = new Grid().box(-3, -40, -30, 12, 6, 30, Cell.OPEN);
        g.breakable(0, -1, 0, 10, -1, 0, 5);
        g.breakable(4, 0, 0, 5, 1, 0, 5);
        PathSearch s = run(g, 0, 0, 0, new Goal(9, 0, 0, 0), true);
        assertEquals(Status.FOUND, s.status());
        assertTrue(has(s.path(), Moves.Kind.BREAK));
        for (int i = 1; i < s.path().size(); i++) {
            Path.Step from = s.path().get(i - 1), st = s.path().get(i);
            if (st.kind() != Moves.Kind.BREAK) continue;
            for (long e : st.edits()) assertTrue(Moves.unpackY(e) >= Math.max(st.y(), from.y()), "dug below the feet at " + st);
        }
    }

    /**
     * B14 盖了顶的坑（NAVIGATION §8.2「挖开平走 + 下落」）：x = 3 一列 y −1、−2 是空的坑（坑底地面 y −3），坑口 (3, 0, 0) 一块 2 tick 的石头，
     * 与兵脚同层。目标在坑底：第二阶段 FOUND，最后一步是 BREAK、只挖坑盖、终点在坑底，代价 = 3 格平走 + (2 + 6) + 下落 2 格；第一阶段没有路
     */
    static Grid coveredPit(int depth) {
        Grid g = new Grid().box(3, -depth, 0, 3, -1, 0, Cell.OPEN).breakable(3, 0, 0, 3, 0, 0, 2);
        g.bodySweep = true;
        g.blocks = false;
        return g;
    }

    @Test
    void coveredPitIsReachedByDiggingTheCoverAndDropping() {
        Grid g = coveredPit(2);
        Goal goal = new Goal(3, -2, 0, 0);
        assertNotEquals(Status.FOUND, run(g, 0, 0, 0, goal, false).status(), "phase one has no way in");
        PathSearch s = run(g, 0, 0, 0, goal, true);
        assertEquals(Status.FOUND, s.status());
        Path.Step last = s.path().get(s.path().size() - 1), before = s.path().get(s.path().size() - 2);
        assertEquals(Moves.Kind.BREAK, last.kind());
        assertEquals(-2, last.y());
        assertEquals(0, before.y());
        assertArrayEquals(new long[]{Moves.pack(3, 0, 0)}, last.edits());
        assertEquals(3 * Moves.SPRINT + (2 + 6) + Moves.fallTicks(2), s.cost(), 1e-9);
    }

    /** 录像里另一种站法：兵在坑旁上层的侧口 (2, −1, 0) 里，坑盖在兵头那层：挖头那层一块，落 1 格 */
    @Test
    void coveredPitFromTheSideOpeningDigsTheHeadCell() {
        Grid g = coveredPit(2).set(2, -1, 0, Cell.OPEN);
        PathSearch s = run(g, 2, -1, 0, new Goal(3, -2, 0, 0), true);
        assertEquals(Status.FOUND, s.status());
        assertEquals(2, s.path().size(), "one step: dig the cover above the pit column and drop");
        Path.Step last = s.path().get(1);
        assertEquals(Moves.Kind.BREAK, last.kind());
        assertArrayEquals(new long[]{Moves.pack(3, 0, 0)}, last.edits());
        assertEquals(Moves.SPRINT + (2 + 6) + Moves.fallTicks(1), s.cost(), 1e-9);
    }

    /** 挖开以后落差 &gt; 3（maxFall）、落点是岩浆、坑盖挖不动、只在第一阶段：都没有挖开下落的边 */
    @Test
    void coveredPitWithoutASafeLandingHasNoEdge() {
        assertFalse(digDropEdge(coveredPit(5), true), "a 5-block drop after digging is not a move");
        assertTrue(digDropEdge(coveredPit(3), true), "3 blocks is within maxFall");
        assertFalse(digDropEdge(coveredPit(2).set(3, -2, 0, Cell.AVOID), true), "lava at the landing");
        Grid hard = coveredPit(2);
        hard.breaks.put(Moves.pack(3, 0, 0), BlockGrid.NO_BREAK);
        assertFalse(digDropEdge(hard, true), "an unbreakable cover");
        assertFalse(digDropEdge(coveredPit(2), false), "phase one never digs");
        Grid water = coveredPit(6).set(3, -6, 0, Cell.WATER);
        assertTrue(digDropEdge(water, true), "water at the landing: any height (same as the plain drop)");
    }

    /** (2, 0, 0) 往 +x 有没有终点低于脚、挖坑盖的 BREAK 边 */
    private static boolean digDropEdge(Grid g, boolean edits) {
        boolean[] got = {false};
        Moves.expand(g, P, 2, 0, 0, edits, false, (x, y, z, cost, kind, e) -> {
            if (x == 3 && z == 0 && y < 0 && kind == Moves.Kind.BREAK) got[0] = true;
        });
        return got[0];
    }

    /** end_campaign §2.1b：天花板（起跳格往上第 3 格）挖不动时不在它下面垫，去头顶空的列垫 */
    @Test
    void noPillarUnderUnbreakableCeiling() {
        Grid g = new Grid().box(4, 0, -1, 4, 3, 1, Cell.SOLID).box(-3, 3, -3, 2, 3, 3, Cell.SOLID);
        PathSearch s = run(g, 0, 0, 0, new Goal(4, 4, 0, 0), true);
        assertEquals(Status.FOUND, s.status());
        assertTrue(has(s.path(), Moves.Kind.PILLAR));
        for (int i = 1; i < s.path().size(); i++) {
            Path.Step a = s.path().get(i - 1), b = s.path().get(i);
            if (b.kind() != Moves.Kind.PILLAR) continue;
            assertTrue(Cell.head(g.cell(a.x(), a.y() + 3, a.z())), "pillar under a ceiling at " + a);
            assertEquals(1, b.edits().length);
        }
    }

    /** end_campaign §2.1b ①：四面被围、头顶第 3 格挖得动：先挖开再垫，从洞里上到棚顶 */
    @Test
    void digsCeilingThenPillars() {
        Grid g = new Grid().breakable(-3, 3, -3, 3, 3, 3, 5);
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) if (Math.abs(x) == 2 || Math.abs(z) == 2) g.box(x, 0, z, x, 2, z, Cell.SOLID);
        PathSearch s = run(g, 0, 0, 0, new Goal(1, 4, 0, 0), true);
        assertEquals(Status.FOUND, s.status());
        assertTrue(s.path().steps().stream().anyMatch(st -> st.kind() == Moves.Kind.PILLAR && st.edits().length == 2), "no dig-then-pillar step");
        assertEquals(s.used(), s.path().steps().stream().mapToInt(st -> Moves.placed(st.kind(), st.edits())).sum());
    }

    /**
     * R1 材料（first_principles_1104「R1 规格」4）：5 格宽虚空沟渠（z −8..8），两侧可绕（绕路约 83 tick，搭桥光动作就 134 tick，≤ 3 倍）。
     * 64 块搭桥；20 块时每块 M = 60 × 64 / 20 = 192，改走绕路（旧的固定 60 只靠 SCARCITY 时 20 块还会搭）；4 块不够搭也绕
     */
    @Test
    void fewBlocksTurnBridgeIntoDetour() {
        Grid g = new Grid().box(1, -40, -8, 5, 20, 8, Cell.OPEN);
        Goal goal = new Goal(7, 0, 0, 0);
        g.count = 64;
        PathSearch rich = run(g, 0, 0, 0, goal, true);
        assertEquals(Status.FOUND, rich.status());
        assertTrue(has(rich.path(), Moves.Kind.BRIDGE), "64 blocks should bridge");
        for (int n : new int[]{20, 4}) {
            g.count = n;
            PathSearch poor = run(g, 0, 0, 0, goal, true);
            assertEquals(Status.FOUND, poor.status());
            assertEquals(0, placedBlocks(poor.path()), n + " blocks should walk around");
            assertTrue(poor.path().steps().stream().anyMatch(st -> Math.abs(st.z()) > 8), "detour around the ditch end");
        }
    }

    /** 从 (0,0,0) 往 +x 搭一块的那条 BRIDGE 边的代价 */
    static double bridgeCost(Grid g, Moves.Style st) {
        double[] c = {Double.NaN};
        Moves.expand(g, P, 0, 0, 0, true, false, st, (x, y, z, cost, k, e) -> {
            if (k == Moves.Kind.BRIDGE && x == 1 && y == 0 && z == 0) c[0] = cost;
        });
        assertFalse(Double.isNaN(c[0]), "no bridge edge");
        return c[0];
    }

    /** R1 风险：20 格高悬空处搭一块，档 1（slip 0.03）比档 3（0）贵 slip × 伤害 / 血量 × W */
    @Test
    void lowTierPaysRiskBridgingHighUp() {
        Grid g = new Grid().box(1, -20, -3, 1, 5, 3, Cell.OPEN);
        Moves.Style t1 = new Moves.Style(1, 1, 1, 0, 0, 0, Moves.slipForTier(1)), t3 = new Moves.Style(1, 1, 1, 0, 0, 0, Moves.slipForTier(3));
        double hp = g.health(), dmg = g.fallModel().damage(20);
        assertTrue(dmg > 0);
        assertEquals(0.03 * dmg / hp * Moves.RISK_TICKS, bridgeCost(g, t1) - bridgeCost(g, t3), 1e-9);
        assertTrue(bridgeCost(g, t1) > bridgeCost(g, t3));
    }

    /** R1 风险：下面是水（20 格深也一样）的搭路没有风险项 */
    @Test
    void bridgeOverWaterHasNoRisk() {
        Grid g = new Grid().box(1, -19, -3, 1, 5, 3, Cell.OPEN).box(1, -20, -3, 1, -20, 3, Cell.WATER);
        Moves.Style t1 = new Moves.Style(1, 1, 1, 0, 0, 0, Moves.slipForTier(1)), t3 = new Moves.Style(1, 1, 1, 0, 0, 0, Moves.slipForTier(3));
        assertEquals(0, g.fallLoss(1, 0, 0, P.maxFall()));
        assertEquals(bridgeCost(g, t3), bridgeCost(g, t1), 0);
    }

    /**
     * W1（作者 11-20「水上搭桥」）：直线下面是水的格能游过去，不算悬空；水面贴着脚下、比脚低几格都一样。
     * 下面是虚空、比下落上限还深才有水、或先碰到地面再往下才有水，照旧算悬空
     */
    @Test
    void waterUnderTheLineIsNotVoid() {
        Goal far = new Goal(30, 0, 0, 0);
        assertTrue(PathSearch.voidAhead(voidGap(40, 0), 0, 0, 0, far, 64), "void");
        Grid surface = new Grid().box(1, -3, -30, 40, -1, 30, Cell.WATER);
        assertFalse(PathSearch.voidAhead(surface, 0, 0, 0, far, 64), "water right under the feet");
        Grid low = new Grid().box(1, -6, -30, 40, -1, 30, Cell.OPEN).box(1, -8, -30, 40, -4, 30, Cell.WATER);
        assertFalse(PathSearch.voidAhead(low, 0, 0, 0, far, 64), "water 4 below the feet (a bridge would stand over it)");
        assertTrue(PathSearch.voidAhead(low, 0, 0, 0, far, 2), "water deeper than the fall limit");
        Grid shelf = new Grid().box(1, -6, -30, 40, -1, 30, Cell.OPEN).box(1, -3, -30, 40, -3, 30, Cell.SOLID).box(1, -6, -30, 40, -4, 30, Cell.WATER);
        assertTrue(PathSearch.voidAhead(shelf, 0, 0, 0, far, 64), "a floor 2 below comes before the water: void, as before");
    }

    /** BF1127 G2：比对岸低 1 格的 1 格宽桥头、两侧是空的：上 1 格不算走、不算与对岸站格相连；桥头 3 格宽时照旧相连 */
    @Test
    void bridgeTipBelowTheFarTopIsNotJoined() {
        Grid g = new Grid();
        g.box(2, -20, -5, 3, -1, 5, Cell.OPEN);
        g.box(4, 0, -5, 8, 0, 5, Cell.SOLID);
        g.set(3, -1, 0, Cell.SOLID);
        assertEquals(Integer.MIN_VALUE, PathSearch.groundStep(g, P, 3, 0, 0, 4, 0));
        assertFalse(PathSearch.joined(g, P, 3, 0, 0, 5, 1, 0, 2, 1));
        assertTrue(new Goal(5, 1, 0, 2).reached(3, 0, 0), "the old rule called it arrived");
        g.box(3, -1, -1, 3, -1, 1, Cell.SOLID);
        g.box(2, -1, -1, 2, -1, 1, Cell.SOLID);
        assertTrue(PathSearch.joined(g, P, 3, 0, 0, 5, 1, 0, 2, 1));
    }

    /** BF1127 G2：同层隔 1 格坑、水平 2 格内：不相连 */
    @Test
    void sameLevelAcrossAGapIsNotJoined() {
        Grid g = new Grid();
        g.box(2, -20, -5, 2, -1, 5, Cell.OPEN);
        assertFalse(PathSearch.joined(g, P, 1, 0, 0, 3, 0, 0, 2, 1));
        assertTrue(PathSearch.joined(g, P, 4, 0, 0, 3, 0, 0, 2, 1));
    }

    /** BF1127 G4（bYiTae5Ty3kk）：身体中心越过台边（x 7.04）、支撑在 x 6 那格，前面 1 格坑：不能直走 */
    @Test
    void directLineStartsFromTheSupportCell() {
        Grid g = new Grid();
        g.box(7, -20, -3, 7, -1, 3, Cell.OPEN);
        assertFalse(PathSearch.directLine(g, P, 7.04, 0, 0.5, 9.5, 0, 0.5));
        assertFalse(PathSearch.directBody(g, P, 7.04, 0, 0.5, 9.5, 0, 0.5));
        assertTrue(PathSearch.directLine(g, P, 8.2, 0, 0.5, 9.5, 0, 0.5), "on the far side the line is still direct");
    }

    private static NavParams margin(int margin) {
        return new NavParams(P.nodesPerTick(), P.minGrant(), P.searchNodes(), margin, P.marginY(), P.heuristicWeight(), P.maxFall(), P.maxFallWater(), P.riskFall(),
                P.maxBreakTicks(), P.breakPenalty(), P.placePenalty(), P.doorTicks(), P.directMax(), P.directEvery(), P.repathEvery(), P.goalMoved(), P.deviation(), P.stuckTicks(),
                P.progressMin(), P.giveUpTicks(), P.reservedWait(), P.tickNanos());
    }
}
