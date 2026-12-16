package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PathFollowTest {
    @Test
    void draftCommitsTheSerialCursorAndRejectsAReplacementOrChangedBody() {
        var grid = new PathSearchTest.Grid();
        var path = new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null),
                new Path.Step(1, 0, 0, Moves.Kind.WALK, null),
                new Path.Step(2, 0, 0, Moves.Kind.WALK, null)), true);
        var live = new PathFollow();
        var serial = new PathFollow();
        live.set(path);
        serial.set(path);
        var body = new PathFollow.Body(1.5, 0, 0.5, true, false, false, 0, 0, false, false);
        var draft = live.draft(grid, PathSearchTest.P, body);
        assertEquals(0, live.index());
        var changed = new PathFollow.Body(0.5, 0, 0.5, true, false, false, 0, 0, false, false);
        assertNull(draft.commit(changed));
        assertEquals(0, live.index());
        var expected = serial.tick(grid, PathSearchTest.P, body);
        var actual = draft.commit(body);
        assertNotNull(actual);
        assertEquals(1, live.index());
        assertEquals(serial.index(), live.index());
        assertEquals(expected.aimX, actual.aimX);
        assertEquals(expected.forward, actual.forward);
        assertEquals(expected.sprint, actual.sprint);
        assertNull(draft.commit(body));
        var replaced = live.draft(grid, PathSearchTest.P, body);
        live.set(path);
        assertNull(replaced.commit(body));
        assertEquals(0, live.index());
    }

    @Test
    void partialSurfacesAllowDiagonalsWithoutClippingRaisedCorners() {
        var g = new PathSearchTest.Grid().box(0, 0, 0, 1, 0, 1, Cell.LOW | Cell.HIGH_LOW);
        var edges = new java.util.ArrayList<Moves.Kind>();
        Moves.expand(g, PathSearchTest.P, 0, 0, 0, false, false,
                (x,y,z,c,k,e) -> { if (x == 1 && y == 0 && z == 1) edges.add(k); });
        assertEquals(List.of(Moves.Kind.WALK), edges);
        g.set(1, 0, 0, Cell.SOLID);
        edges.clear();
        Moves.expand(g, PathSearchTest.P, 0, 0, 0, false, false,
                (x,y,z,c,k,e) -> { if (x == 1 && y == 0 && z == 1) edges.add(k); });
        assertTrue(edges.isEmpty());
    }
    @Test
    void jumpWithinSameIntegerCellUsesActualSurfaceHeight() {
        var base = new PathSearchTest.Grid().set(1, 0, 0, Cell.LOW | Cell.HIGH_LOW);
        BlockGrid g = new BlockGrid() {
            @Override public int cell(int x, int y, int z) { return base.cell(x, y, z); }
            @Override public int breakTicks(int x, int y, int z) { return NO_BREAK; }
            @Override public boolean hasBlocks() { return false; }
            @Override public double standY(int x, int y, int z) { return y + (x == 1 ? 0.875 : 0); }
            @Override public boolean walkClear(int x, int y, int z, int nx, int nz) { return false; }
        };
        var edges = new java.util.ArrayList<Moves.Kind>();
        Moves.expand(g, PathSearchTest.P, 0, 0, 0, false, false,
                (x,y,z,c,k,e) -> { if (x == 1 && y == 0 && z == 0) edges.add(k); });
        assertEquals(List.of(Moves.Kind.ASCEND), edges);
        PathFollow f = new PathFollow();
        f.set(new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, 0, 0, Moves.Kind.ASCEND, null)), true));
        var d = f.tick(g, PathSearchTest.P, 0.5, 0, 0.5, true, false, false);
        assertTrue(d.jump);
        assertEquals(0.875, d.aimY);
    }
    /**
     * fix/d1-exec（ac_d1_stair3）：上一级之后路要拐（这里先西后南：横走一格接上一级）时朝这一级走不疾跑——疾跑跳落点在下一格外 1 格左右，拐向边列时落到台阶外沿。
     * 路直着往上照疾跑。横向速度小于 JumpSim.LOOSE_SIDE 时跳照旧给出；横向速度大时先刹住（TR1208 F4b，见 zigzagStepBrakesAndTurnsBeforeJumping）
     */
    @Test
    void upStepBeforeATurnIsWalkedNotSprinted() {
        PathSearchTest.Grid g = new PathSearchTest.Grid().set(0, 0, 1, Cell.SOLID).set(0, 1, 2, Cell.SOLID);
        Path turn = new Path(List.of(new Path.Step(1, 0, 0, Moves.Kind.START, null), new Path.Step(0, 0, 0, Moves.Kind.WALK, null),
                new Path.Step(0, 1, 1, Moves.Kind.ASCEND, null), new Path.Step(-1, 1, 1, Moves.Kind.WALK, null)), true);
        PathFollow f = new PathFollow();
        f.set(turn);
        f.motion(-0.05, 0, true);
        PathFollow.Drive d = f.tick(g, PathSearchTest.P, 1.05, 0, 0.5, true, false, false);
        assertEquals(Moves.Kind.ASCEND, turn.get(f.index() + 1).kind());
        assertTrue(d.jump, "the jump is still asked for; alignment is the input arbiter's");
        assertFalse(d.sprint, "an up-step followed by a turn is not sprinted");
        Path straight = new Path(List.of(new Path.Step(0, 0, -1, Moves.Kind.START, null), new Path.Step(0, 0, 0, Moves.Kind.WALK, null),
                new Path.Step(0, 1, 1, Moves.Kind.ASCEND, null), new Path.Step(0, 2, 2, Moves.Kind.ASCEND, null)), true);
        f.set(straight);
        d = f.tick(g, PathSearchTest.P, 0.5, 0, 0.5, true, false, false);
        assertEquals(Moves.Kind.ASCEND, straight.get(f.index() + 1).kind());
        assertTrue(d.sprint, "straight up the stair keeps sprinting");
    }

    /** TR1208 F4b：之字台阶。沿 +x 跑上一级，下一级在 +z：带着 +x 的速度先刹住、朝下一格转头，不跳；速度落下来或顺着 +z 时照常跳上去 */
    @Test
    void zigzagStepBrakesAndTurnsBeforeJumping() {
        PathSearchTest.Grid g = new PathSearchTest.Grid().set(1, 0, 0, Cell.SOLID).set(1, 0, 1, Cell.SOLID).set(1, 1, 1, Cell.SOLID);
        Path zig = new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, 1, 0, Moves.Kind.ASCEND, null),
                new Path.Step(1, 2, 1, Moves.Kind.ASCEND, null), new Path.Step(1, 2, 2, Moves.Kind.WALK, null)), true);
        PathFollow f = new PathFollow();
        f.set(zig);
        f.motion(0.2, 0, false);
        PathFollow.Drive d = f.tick(g, PathSearchTest.P, 1.5, 1, 0.5, true, false, false);
        assertEquals(1, f.index());
        assertTrue(d.brake, "carrying +x speed toward a +z up-step: brake first");
        assertFalse(d.forward || d.jump || d.sprint);
        assertEquals(1.5, d.aimX);
        assertEquals(1.5, d.aimZ, "still aims at the next step so the head turns to it");
        f.motion(0.03, 0, false);
        d = f.tick(g, PathSearchTest.P, 1.5, 1, 0.5, true, false, false);
        assertFalse(d.brake);
        assertTrue(d.forward && d.jump, "slowed down: walk and jump up");
        f.motion(0, 0.2, false);
        d = f.tick(g, PathSearchTest.P, 1.5, 1, 0.5, true, false, false);
        assertFalse(d.brake, "already moving toward the step");
        assertTrue(d.jump);
        f.motion(0.2, 0, false);
        d = f.tick(g, PathSearchTest.P, 1.5, 1.4, 0.5, false, false, false);
        assertFalse(d.brake, "in the air there is no ground friction to brake with");
    }

    @Test
    void slabJumpUsesSupportHeightRatherThanIntegerNodeY() {
        PathSearchTest.Grid g = new PathSearchTest.Grid().set(0, 0, 0, Cell.LOW | Cell.HIGH_LOW)
                .set(1, 0, 0, Cell.SOLID).set(1, 1, 0, Cell.LOW | Cell.HIGH_LOW);
        PathFollow f = new PathFollow();
        f.set(new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, 1, 0, Moves.Kind.ASCEND, null)), true));
        PathFollow.Drive d = f.tick(g, PathSearchTest.P, 0.5, 0.5, 0.5, true, false, false);
        assertTrue(d.jump, "one block between slab tops needs a jump even though integer node Y is only 0.5 above the feet");
        assertEquals(1.5, d.aimY);
    }
    @Test
    void walkIntoVerticalLadderBrakesBeforeTheFirstRung() {
        var g = new PathSearchTest.Grid().box(1, 0, 0, 1, 2, 0, Cell.OPEN | Cell.CLIMB);
        var f = new PathFollow();
        var start = new Path.Step(0, 0, 1, Moves.Kind.START, null);
        var entry = new Path.Step(1, 0, 0, Moves.Kind.WALK, null);
        f.set(new Path(List.of(start, entry, new Path.Step(1, 1, 0, Moves.Kind.CLIMB, null)), true));
        var d = f.tick(g, PathSearchTest.P, .744, 0, .804, true, false, false);
        assertTrue(d.forward && !d.sprint && !d.jump && !d.replan);
        d = f.tick(g, PathSearchTest.P, 1.5, 0, .5, true, false, false);
        assertTrue(d.climb && d.jump && !d.sprint);
        // 直走接斜走，梯脚在斜走的终点。
        f.set(new Path(List.of(new Path.Step(0, 0, 2, Moves.Kind.START, null),
                new Path.Step(0, 0, 1, Moves.Kind.WALK, null), entry,
                new Path.Step(1, 1, 0, Moves.Kind.CLIMB, null)), true));
        d = f.tick(g, PathSearchTest.P, .59, 0, 2.19, true, false, false);
        assertTrue(d.forward && !d.sprint && !d.jump && !d.replan);
        f.set(new Path(List.of(start, entry, new Path.Step(2, 0, -1, Moves.Kind.WALK, null)), true));
        assertTrue(f.tick(g, PathSearchTest.P, .744, 0, .804, true, false, false).sprint);
    }

    @Test
    void ladderDriveDoesNotSkipRungsAndReplansAfterRemoval() {
        PathSearchTest.Grid g = new PathSearchTest.Grid().box(0, 0, 0, 0, 5, 0, Cell.OPEN | Cell.CLIMB);
        Path path = new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null),
                new Path.Step(0, 1, 0, Moves.Kind.CLIMB, null), new Path.Step(0, 2, 0, Moves.Kind.CLIMB, null)), true);
        PathFollow f = new PathFollow();
        f.set(path);
        PathFollow.Drive d = f.tick(g, PathSearchTest.P, 0.5, 0.5, 0.5, false, false, false);
        assertEquals(0, f.index());
        assertTrue(d.climb && d.jump && !d.sprint && !d.sneak);
        assertFalse(d.forward);
        f.tick(g, PathSearchTest.P, 0.5, 1, 0.5, false, false, false);
        assertEquals(1, f.index());
        g.set(0, 1, 0, Cell.OPEN).set(0, 2, 0, Cell.OPEN);
        assertTrue(f.tick(g, PathSearchTest.P, 0.5, 1, 0.5, false, false, false).replan);
        f.set(new Path(List.of(new Path.Step(0, 2, 0, Moves.Kind.START, null), new Path.Step(0, 1, 0, Moves.Kind.CLIMB, null)), true));
        g.set(0, 1, 0, Cell.OPEN | Cell.CLIMB);
        d = f.tick(g, PathSearchTest.P, 0.5, 2, 0.5, false, false, false);
        assertTrue(d.climb && d.down && !d.jump && !d.sneak && !d.sprint);
    }
    /** 4o①：垫高跳到顶点（离下一格节点 < 0.6）而方块还没放出来，不能把下一格当成到了、去够更高那块 */
    @Test
    void pillarPeakDoesNotSkipUnplacedBlock() {
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        Path path = new Path(List.of(
                new Path.Step(0, 0, 0, Moves.Kind.START, null),
                new Path.Step(0, 1, 0, Moves.Kind.PILLAR, new long[]{Moves.pack(0, 0, 0)}),
                new Path.Step(0, 2, 0, Moves.Kind.PILLAR, new long[]{Moves.pack(0, 1, 0)}),
                new Path.Step(1, 3, 0, Moves.Kind.ASCEND, null)), true);
        PathFollow f = new PathFollow();
        f.set(path);
        PathFollow.Drive d = f.tick(g, PathSearchTest.P, 0.5, 0.95, 0.5, false, false, false);
        assertEquals(0, f.index());
        assertEquals(PathFollow.Action.PILLAR, d.action);
        assertEquals(0, d.ay, "must still pillar the first block (y=0)");

        // 放出来以后照常推进到下一格
        g.set(0, 0, 0, Cell.SOLID);
        d = f.tick(g, PathSearchTest.P, 0.5, 1.0, 0.5, true, false, false);
        assertEquals(1, f.index());
        assertEquals(1, d.ay);
    }

    /** AC-STUCK-3：垫高 40 tick 脚高没增加（头顶被挡、放不下）就要求重找；0.7.8 把"正在做动作"一直当作有进展 */
    @Test
    void ac_stuck_3_pillar_head_watchdogReplansAfterFortyTicks() {
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        Path path = new Path(List.of(
                new Path.Step(0, 0, 0, Moves.Kind.START, null),
                new Path.Step(0, 1, 0, Moves.Kind.PILLAR, new long[]{Moves.pack(0, 0, 0)})), true);
        PathFollow f = new PathFollow();
        f.set(path);
        int replanAt = -1;
        for (int t = 0; t < 100 && replanAt < 0; t++) {
            // 原地小跳：脚高在 0–0.2 之间
            PathFollow.Drive d = f.tick(g, PathSearchTest.P, 0.5, t % 6 == 3 ? 0.2 : 0.0, 0.5, t % 6 != 3, false, false);
            assertEquals(PathFollow.Action.PILLAR, d.action);
            if (d.replan) replanAt = t;
        }
        assertTrue(replanAt >= PathFollow.PILLAR_WATCH - 1 && replanAt <= PathFollow.PILLAR_WATCH + 1, "replan at " + replanAt);
    }

    /** 正常垫高（每 10 tick 升 1 格）不触发看门狗 */
    @Test
    void ac_stuck_3_pillar_head_progressingPillarIsNotReplanned() {
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        java.util.List<Path.Step> steps = new java.util.ArrayList<>();
        steps.add(new Path.Step(0, 0, 0, Moves.Kind.START, null));
        for (int y = 1; y <= 12; y++) steps.add(new Path.Step(0, y, 0, Moves.Kind.PILLAR, new long[]{Moves.pack(0, y - 1, 0)}));
        PathFollow f = new PathFollow();
        f.set(new Path(steps, true));
        for (int t = 0; t < 110; t++) {
            int placed = t / 10;
            for (int y = 0; y < placed; y++) g.set(0, y, 0, Cell.SOLID);
            PathFollow.Drive d = f.tick(g, PathSearchTest.P, 0.5, placed, 0.5, true, false, false);
            assertFalse(d.replan, "replanned at t=" + t);
        }
    }

    /** end_campaign §2.1b ①：带挖开头顶格的垫高先挖（MINE 那一格），挖开了才垫 */
    @Test
    void pillarDigsHeadCellFirst() {
        PathSearchTest.Grid g = new PathSearchTest.Grid().breakable(0, 3, 0, 0, 3, 0, 5);
        Path path = new Path(List.of(
                new Path.Step(0, 0, 0, Moves.Kind.START, null),
                new Path.Step(0, 1, 0, Moves.Kind.PILLAR, new long[]{Moves.pack(0, 0, 0), Moves.pack(0, 3, 0)})), true);
        PathFollow f = new PathFollow();
        f.set(path);
        PathFollow.Drive d = f.tick(g, PathSearchTest.P, 0.5, 0.0, 0.5, true, false, false);
        assertEquals(PathFollow.Action.MINE, d.action);
        assertEquals(3, d.ay);
        g.set(0, 3, 0, Cell.OPEN);
        d = f.tick(g, PathSearchTest.P, 0.5, 0.0, 0.5, true, false, false);
        assertEquals(PathFollow.Action.PILLAR, d.action);
        assertEquals(0, d.ay);
    }

    /**
     * AC-FIX-R5-9（v3_fixes_1105 R5-9 C）：预下落段（下一步平走、再下一步走下去、离下一步水平 &lt; 0.8）置 down，计划落点取再下一步的 DESCEND 格，
     * 不是同高的下一步；下一步就是 DESCEND 时落点 = 下一步
     */
    @Test
    void ac_fix_r5_9_preDropPlansDescendCell() {
        PathSearchTest.Grid g = new PathSearchTest.Grid().set(0, 5, 0, Cell.SOLID).set(1, 5, 0, Cell.SOLID);
        PathFollow f = new PathFollow();
        f.set(new Path(List.of(new Path.Step(0, 6, 0, Moves.Kind.START, null), new Path.Step(1, 6, 0, Moves.Kind.WALK, null),
                new Path.Step(2, 0, 0, Moves.Kind.DESCEND, null)), true));
        PathFollow.Drive d = f.tick(g, PathSearchTest.P, 0.8, 6, 0.5, true, false, false);
        assertEquals(0, f.index());
        assertTrue(d.down);
        assertEquals(6, d.aimY);
        assertEquals(2.5, d.landX);
        assertEquals(0, d.landY);
        assertEquals(0.5, d.landZ);
        d = f.tick(g, PathSearchTest.P, 1.5, 6, 0.5, true, false, false);
        assertEquals(1, f.index());
        assertTrue(d.down);
        assertEquals(2.5, d.landX);
        assertEquals(0, d.landY);
        assertEquals(0.5, d.landZ);
    }

    /**
     * AC-FIX-R5-9 修订：走下去这一段每 tick 都带计划（dropPlan），不随 down 的水平 &lt; 0.8 门进出——兵被拦在离下一步 0.8 附近时，
     * 出门那几 tick 原来没有 path.down 计划（ac_jump_hit t2314–t2318）
     */
    @Test
    void ac_fix_r5_9_dropPlanEveryTickOfTheDropStep() {
        PathSearchTest.Grid g = new PathSearchTest.Grid().set(0, 5, 0, Cell.SOLID).set(1, 5, 0, Cell.SOLID);
        PathFollow f = new PathFollow();
        f.set(new Path(List.of(new Path.Step(0, 6, 0, Moves.Kind.START, null), new Path.Step(1, 6, 0, Moves.Kind.WALK, null),
                new Path.Step(2, 0, 0, Moves.Kind.DESCEND, null)), true));
        PathFollow.Drive d = f.tick(g, PathSearchTest.P, 0.5, 6, 0.5, true, false, false);
        assertFalse(d.down, "离下一步 1.0 格：down 的门没开");
        for (int i = 0; i <= 14; i++) {
            double px = 0.5 + i * 0.1;
            d = f.tick(g, PathSearchTest.P, px, 6, 0.5, true, false, false);
            assertFalse(d.replan, "px " + px);
            assertTrue(d.dropPlan, "px " + px);
            assertEquals(2.5, d.landX, 1e-9, "px " + px);
            assertEquals(0, d.landY, 1e-9, "px " + px);
            assertEquals(0.5, d.landZ, 1e-9, "px " + px);
        }
    }

    /**
     * R1126 H8（录像 13:25 份 04:16–04:25）：站在缺口沿上、身体中心悬在低一格的缺口上，起点吸附到缺口底（Navigator.start）；
     * 下一步按路点是平走，对身体是走下去一格：带 path.down 计划（落点 = 下一步），不按自由走动交给后果检查零容差地拦。脚就在起点高度时照旧平走
     */
    @Test
    void r1126_h8_bodyAboveSnappedStartPlansTheDrop() {
        PathSearchTest.Grid g = new PathSearchTest.Grid().set(0, -1, 0, Cell.SOLID).set(1, -1, 0, Cell.SOLID).set(2, -1, 0, Cell.SOLID).set(0, 0, -1, Cell.SOLID);
        PathFollow f = new PathFollow();
        f.set(new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, 0, 0, Moves.Kind.WALK, null),
                new Path.Step(2, 0, 0, Moves.Kind.WALK, null)), true));
        PathFollow.Drive d = f.tick(g, PathSearchTest.P, 0.5, 1, 0.2, true, false, false);
        assertFalse(d.replan);
        assertTrue(d.dropPlan, "body 1 above the snapped start: this step leaves support");
        assertTrue(d.down);
        assertEquals(d.aimX, d.landX, 1e-9);
        assertEquals(0, d.landY, 1e-9);
        f.set(new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, 0, 0, Moves.Kind.WALK, null),
                new Path.Step(2, 0, 0, Moves.Kind.WALK, null)), true));
        d = f.tick(g, PathSearchTest.P, 0.5, 0, 0.5, true, false, false);
        assertFalse(d.dropPlan, "feet at the start height: a flat walk");
        d = f.tick(g, PathSearchTest.P, 0.5, 1, 0.2, false, false, false);
        assertFalse(d.dropPlan, "airborne above the start (mid-jump) is not a drop");
    }

    /** BREAK 的格挖开没有：不可替换的薄墙（FIXED，竖着的活板门这类）、蛛网、LOW 的脚格都还算挡着；空气算挖开（作者 11-08「门还有石栅栏」） */
    @Test
    void breakCellsStayPendingWhileAThinBlockerIsThere() {
        assertTrue(PathFollow.cleared(Cell.OPEN, true));
        assertTrue(PathFollow.cleared(Cell.OPEN, false));
        assertFalse(PathFollow.cleared(Cell.OPEN | Cell.FIXED, true));
        assertFalse(PathFollow.cleared(Cell.OPEN | Cell.SLOW | Cell.WEB | Cell.FIXED, false));
        assertFalse(PathFollow.cleared(Cell.LOW, true));
        assertFalse(PathFollow.cleared(Cell.TALL, true));
        assertFalse(PathFollow.cleared(Cell.SOLID, false));
    }
    /** 「转弯超过 45°」才掉疾跑：直走接斜走正好 45°（√2 × cos45° 浮点上是 1.0000000000000002），不算转弯 */
    @Test
    void exactly45DegreeBendKeepsSprint() {
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        PathFollow f = new PathFollow();
        f.set(new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, 0, 0, Moves.Kind.WALK, null),
                new Path.Step(2, 0, 1, Moves.Kind.WALK, null), new Path.Step(3, 0, 2, Moves.Kind.WALK, null)), true));
        assertTrue(f.tick(g, PathSearchTest.P, 0.5, 0, 0.5, true, false, false).sprint);
        f.set(new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, 0, 0, Moves.Kind.WALK, null),
                new Path.Step(1, 0, 1, Moves.Kind.WALK, null), new Path.Step(1, 0, 2, Moves.Kind.WALK, null)), true));
        assertFalse(f.tick(g, PathSearchTest.P, 0.5, 0, 0.5, true, false, false).sprint, "a 90° bend still drops sprint");
    }

    private static Path startLine() {
        return new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, 0, 0, Moves.Kind.WALK, null),
                new Path.Step(2, 0, 0, Moves.Kind.WALK, null), new Path.Step(3, 0, 0, Moves.Kind.WALK, null)), true);
    }

    private static PathFollow.Drive firstTick(BlockGrid g, Path path, double px, double py, double pz, boolean onGround, boolean inWater) {
        PathFollow f = new PathFollow();
        f.set(path);
        return f.tick(g, PathSearchTest.P, px, py, pz, onGround, inWater, false);
    }

    /**
     * W5 P0-1（data/20261123_w5_play2：index 0 重找 3391 次，其中 580 次兵在 START 正上方 3–4.5 格）：Navigator.start 把起点吸附到脚下 START_DROP 格以内，
     * 偏离判据按同一契约认 START；在 START 上方的半空里（落向它）也不算偏离。偏到别处照旧判偏离
     */
    @Test
    void p0_1_startSnappedBelowTheBodyIsNotADeviation() {
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        PathFollow.Drive d = firstTick(g, startLine(), 0.5, 3.5, 0.5, true, false);
        assertFalse(d.replan && d.why == 1, "standing START_DROP above the snapped START is on the path");
        d = firstTick(g, startLine(), 0.5, 6.0, 0.5, false, false);
        assertFalse(d.replan && d.why == 1, "airborne above START: falling onto it");
        d = firstTick(g, startLine(), 0.5, 4.5, 0.5, true, false);
        assertTrue(d.replan && d.why == 1, "on ground more than START_DROP above START");
        d = firstTick(g, startLine(), 0.5, -3.5, 0.5, false, false);
        assertTrue(d.replan && d.why == 1, "below START by more than deviation + 1");
        assertTrue(PathFollow.offPath(g, startLine(), 0, PathSearchTest.P.deviation(), -3.5, 0, 0.5, true), "horizontally off the head");
        // TR1208 F4：偏离了但同层直走接得上前面的路点，跟路时接上、不重找
        d = firstTick(g, startLine(), -3.5, 0, 0.5, true, false);
        assertFalse(d.replan);
        Path walkHead = new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.WALK, null), new Path.Step(1, 0, 0, Moves.Kind.WALK, null)), true);
        d = firstTick(g, walkHead, 0.5, 3.5, 0.5, true, false);
        assertTrue(d.replan && d.why == 1, "the START allowance does not widen ordinary steps");
    }

    /** W5 P0-1（ytsd_9gzs_ 水面 161.5s）：水里的 START 格与 SWIM 步骤一样按「浮在这一列上」认 */
    @Test
    void p0_1_waterStartCountsAsTheSwimColumn() {
        PathSearchTest.Grid g = new PathSearchTest.Grid().box(0, 0, 0, 0, 3, 0, Cell.WATER);
        Path path = new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(0, 0, 1, Moves.Kind.SWIM, null),
                new Path.Step(0, 0, 2, Moves.Kind.SWIM, null)), true);
        PathFollow.Drive d = firstTick(g, path, 0.5, 4.2, 0.5, true, true);
        assertFalse(d.replan && d.why == 1, "floating on the START water column");
        PathSearchTest.Grid dry = new PathSearchTest.Grid();
        d = firstTick(dry, path, 0.5, 4.2, 0.5, true, false);
        assertTrue(d.replan && d.why == 1, "a dry START is not a swim column");
    }
}
