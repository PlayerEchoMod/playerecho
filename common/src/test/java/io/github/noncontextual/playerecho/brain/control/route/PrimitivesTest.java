package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.SprintJump;
import io.github.noncontextual.playerecho.brain.control.nav.Swim;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** O11 M6：原语用时表是唯一来源（Moves / Swim 是别名），值按原版公式独立复算 */
class PrimitivesTest {
    /** 独立复算：原版竖直运动 vy₀ = 0.42、每 tick 先移再 (v − 0.08) × 0.98；落在高 h 的面上（下落中 y ≤ h） */
    private static int land(double h) {
        double y = 0, v = 0.42;
        for (int t = 1; t < 100; t++) {
            y += v;
            v = (v - 0.08) * 0.98;
            if (v < 0 && y <= h) return t;
        }
        return -1;
    }

    /** 独立复算：静止起自由落体到落下 k 格（v 先更新再移，同 Moves.fallTicks 原表） */
    private static int freeFall(int k) {
        double y = 0, v = 0;
        for (int t = 1; t < 500; t++) {
            v = (v - 0.08) * 0.98;
            y += v;
            if (y <= -k) return t;
        }
        return -1;
    }

    @Test
    void physicalConstantsMatchVanilla() {
        assertEquals(20 / 5.612, Primitives.SPRINT, 1e-3, "sprint 5.612 m/s");
        assertEquals(20 / 4.317, Primitives.WALK, 1e-9);
        assertEquals(20 / 1.3, Primitives.SNEAK, 1e-9);
        assertEquals(land(1.0), Primitives.JUMP_UP);
        assertEquals(9, Primitives.JUMP_UP);
        assertEquals(land(0), Primitives.JUMP);
        for (int k = 1; k < 40; k++) assertEquals(freeFall(k), Primitives.fallTicks(k), "fall " + k);
        assertEquals(9, Primitives.fallTicks(3));
    }

    @Test
    void movesAndSwimAreAliases() {
        assertEquals(Primitives.SPRINT, Moves.SPRINT);
        assertEquals(Primitives.DIAGONAL, Moves.DIAGONAL);
        assertEquals(Primitives.JUMP_UP, Moves.JUMP_UP);
        assertEquals(Primitives.SWIM, Moves.SWIM);
        assertEquals(Primitives.SNEAK, Moves.SNEAK);
        assertEquals(Primitives.PLACE, Moves.PLACE);
        assertEquals(Primitives.SPRINT_SWIM, Swim.SPRINT_SWIM);
        for (int k = 0; k < 64; k++) assertEquals(Primitives.fallTicks(k), Moves.fallTicks(k));
    }

    /** 11-20 前 FALL 原语调的是 airTicksToLand(落差)（起跳落到高处的公式）：落 3 格算成 6 tick、落 20 格也是 6 tick */
    @Test
    void fallPrimitiveIsFreeFall() {
        assertEquals(freeFall(3), Primitives.time(Primitives.Prim.FALL, 3, null), 1e-9);
        assertEquals(freeFall(20), Primitives.time(Primitives.Prim.FALL, 20, null), 1e-9);
        assertEquals(freeFall(3), Primitives.time(Primitives.Prim.FALL, 2.5, null), 1e-9, "partial block rounds up");
        assertEquals(0, Primitives.time(Primitives.Prim.FALL, 0, null), 1e-9);
    }

    @Test
    void sprintJumpReadsTheChainStateFromSprintJump() {
        assertEquals(4 * Primitives.SPRINT_JUMP, Primitives.time(Primitives.Prim.SPRINT_JUMP, 4, null), 1e-9);
        assertTrue(Primitives.SPRINT_JUMP < Primitives.SPRINT, "chained sprint jumps beat flat sprint");
    }

    /** 11-20 连跳运动学从 nav/SprintJump 移到这里：搬前（48fc9e65）各值逐位相同 */
    @Test
    void sprintJumpValuesBitIdenticalAfterTheMove() {
        assertEquals(4598726761702284786L, Double.doubleToLongBits(SprintJump.RUN));
        assertEquals(4594688235119077146L, Double.doubleToLongBits(SprintJump.RUN_V));
        assertEquals(4615354581949134692L, Double.doubleToLongBits(SprintJump.STEADY));
        assertEquals(4616500432999886124L, Double.doubleToLongBits(SprintJump.CHAIN));
        assertEquals(4617196332142337298L, Double.doubleToLongBits(SprintJump.CHAIN_DOWN1));
        assertEquals(12, SprintJump.CHAIN_TICKS);
        assertEquals(4613501694788269197L, Double.doubleToLongBits(Primitives.SPRINT_JUMP));
        assertEquals(4603825216283950442L, Double.doubleToLongBits(SprintJump.SLIDE));
        assertEquals(4618216237887075123L, Double.doubleToLongBits(SprintJump.startFrom(6)));
        assertEquals(4616413256457231596L, Double.doubleToLongBits(SprintJump.leap(SprintJump.RUN_V, 1)[1]));
    }

    /** pathTime 经 Primitives.Steps 读路：放 / 垫 / 挖 / 水路各计一次，与改前按 Path.Step 读的式子相同 */
    @Test
    void pathTimeReadsStepsLikeBefore() {
        Path p = new Path(List.of(
                new Path.Step(0, 0, 0, Moves.Kind.START, null),
                new Path.Step(1, 0, 0, Moves.Kind.BRIDGE, new long[]{1, 2}),
                new Path.Step(1, 1, 0, Moves.Kind.PILLAR, new long[]{3}),
                new Path.Step(2, 1, 1, Moves.Kind.SWIM, null),
                new Path.Step(3, 1, 1, Moves.Kind.BREAK, new long[]{4, 5, 6}),
                new Path.Step(4, 1, 1, Moves.Kind.PARKOUR, null)), true);
        double walk = 1 / 0.2806 + Math.max(1 / 0.2806, 9) + 1 / 0.2806 + 1 / 0.2806;
        double want = walk + Math.sqrt(2) * Primitives.SWIM + Primitives.time(Primitives.Prim.PLACE_BRIDGE, 2, null)
                + Primitives.time(Primitives.Prim.PLACE_PILLAR, 1, null) + Primitives.time(Primitives.Prim.BREAK, 3, null);
        assertEquals(want, Primitives.pathTime(p, 0, Primitives.SWIM, null), 1e-9);
        assertEquals(Primitives.StepKind.PARKOUR, p.stepKind(5));
        assertEquals(3, p.mined(4));
        assertEquals(2, p.placed(1));

        // GROUNDROUTE1228
        var times = new Primitives.PathTimes();
        assertEquals(want, times.measure(p, Primitives.SWIM, null), 1e-9);
        var c = new RouteContext();
        c.speed = 2;
        var left = times.remaining(2, 0, Swim.SPRINT_SWIM, 7, c);
        assertEquals(0, left.bridged() + left.pillared());
        assertEquals(3, left.mined());
        assertEquals(7 + Math.sqrt(2) * Swim.SPRINT_SWIM + Primitives.SPRINT, left.walkTicks(), 1e-9);
        assertEquals(7 + Primitives.pathTime(p, 2, Swim.SPRINT_SWIM, c),
                left.walkTicks() + Primitives.edits(left.bridged(), left.pillared(), left.mined(), c), 1e-9);
        assertEquals(0, times.remaining(4, 0, Swim.SPRINT_SWIM, 0, c).mined());
        Path water = new Path(List.of(p.get(0), new Path.Step(1, 2, 0, Moves.Kind.SWIM, null),
                new Path.Step(1, 3, 0, Moves.Kind.SWIM, null)), true);
        assertEquals(4 * Swim.SPRINT_SWIM, times.measure(water, Swim.SPRINT_SWIM, null), 1e-9);
        assertEquals(Primitives.SWIM, times.remaining(1, 0, Primitives.SWIM, 0, c).walkTicks(), 1e-9);
    }

    /** walkTicks = Navigator.remainingWalk 改前的式子（平走疾跑、斜走 √2、上 1 格按起跳） */
    @Test
    void walkTicksKeepsTheOldFormula() {
        Path p = new Path(List.of(
                new Path.Step(0, 0, 0, Moves.Kind.START, null),
                new Path.Step(1, 0, 0, Moves.Kind.WALK, null),
                new Path.Step(2, 0, 1, Moves.Kind.WALK, null),
                new Path.Step(2, 1, 2, Moves.Kind.ASCEND, null),
                new Path.Step(2, 0, 3, Moves.Kind.DESCEND, null)), true);
        double old = 1 / 0.2806 + 1 / 0.2806 * Math.sqrt(2) + Math.max(1 / 0.2806, 9) + 1 / 0.2806;
        assertEquals(old, Primitives.walkTicks(p, 0), 1e-9);
        assertEquals(1 / 0.2806, Primitives.walkTicks(p, 3), 1e-9);
        assertEquals(Primitives.walkTicks(p, 0), Primitives.pathTime(p, 0, Primitives.SWIM, null), 1e-9, "no edits, no water: same as walking");
    }

    /** O11-KO-4：风弹起跳纯滑翔（windThrow 档 < 3 的实测开翼状态）同层只够几格、往下 10 格够 60 格；34 格同层（#6 起点）与 41 格（#11）够不着；越近越快 */
    @Test
    void windGlideFromRestIsShort() {
        assertTrue(Double.isFinite(Primitives.windGlideTicks(5, 0, 2)));
        assertTrue(Double.isInfinite(Primitives.windGlideTicks(20, 0, 2)), "#6 20 blocks at the same level fell short 11-21");
        assertTrue(Double.isInfinite(Primitives.windGlideTicks(34, 0, 2)));
        assertTrue(Double.isInfinite(Primitives.windGlideTicks(41, 0, 2)));
        assertTrue(Double.isFinite(Primitives.windGlideTicks(60, -10, 2)));
        assertTrue(Primitives.windGlideTicks(30, -10, 2) < Primitives.windGlideTicks(60, -10, 2));
        assertTrue(Double.isInfinite(Primitives.windGlideTicks(3, 6, 2)), "above the apex");
        assertTrue(Double.isFinite(Primitives.windGlideTicks(56, 0, 3)), "windThrow 3 launch (FlightTravelGameTests wind launch, 56.6 blocks flat)");
    }

    /** W4T-L2：选路的够不够得着与航线的滑翔线是同一张表（FlightRoutes.windGlide 只再查世界） */
    @Test
    void windGlideLineAgreesWithTicks() {
        for (double tier : new double[]{2, 3})
            for (int span = 4; span <= 120; span += 3)
                for (int dy = -20; dy <= 8; dy += 4) {
                    double[] line = Primitives.windGlideLine(span, dy, tier);
                    assertEquals(Double.isFinite(Primitives.windGlideTicks(span, dy, tier)), line != null, span + "/" + dy + "/" + tier);
                    if (line != null) {
                        assertEquals(span + 1, line.length);
                        assertTrue(line[span] >= dy + Primitives.WIND_REACH_MARGIN);
                    }
                }
        assertNotNull(Primitives.windGlideLine(64.8, 0, 3), "ac_travel_wind: 64.8 blocks flat, windThrow 3");
    }

    /** W3 I5 前 TravelPearl.aims 的原样（对照用）：落点沿射线多瞄半步，眼高减 0.1 */
    private static List<double[]> oldTravelAims(io.github.noncontextual.playerecho.brain.core.Vec3 eye, io.github.noncontextual.playerecho.brain.core.Vec3 v, boolean grounded,
                                                io.github.noncontextual.playerecho.brain.core.Vec3 feet) {
        var delta = feet.sub(eye);
        double horizontal = delta.horizontalLength();
        var forward = horizontal > .01 ? new io.github.noncontextual.playerecho.brain.core.Vec3(delta.x() / horizontal, 0, delta.z() / horizontal) : io.github.noncontextual.playerecho.brain.core.Vec3.ZERO;
        var target = delta.add(forward.scale(io.github.noncontextual.playerecho.brain.core.Ballistics.PEARL_SPEED * .5));
        return io.github.noncontextual.playerecho.brain.core.Ballistics.pearlAims(target.x(), target.y() + io.github.noncontextual.playerecho.brain.core.Ballistics.PEARL_EYE_DROP, target.z(),
                v.x(), grounded ? 0 : v.y(), v.z(), 2);
    }

    /** W3 I5：pearlFlight / pearlArcs 与旧的执行解逐条相同（站地、空中带速度、高低落点） */
    @Test
    void pearlFlightIsTheOldExecutionSolve() {
        var V = (java.util.function.Function<double[], io.github.noncontextual.playerecho.brain.core.Vec3>) a -> new io.github.noncontextual.playerecho.brain.core.Vec3(a[0], a[1], a[2]);
        double[][][] throwsTable = {
                {{0.5, 65.62, 0.5}, {0, 0, 0}, {0.5, 64, 16.5}},
                {{0, 65.62, 0}, {0.1, 0, -0.05}, {12, 60, 7}},
                {{3, 70.1, -2}, {0.2, -0.3, 0.1}, {-14, 64, 20}},
                {{0, 65.62, 0}, {0, 0, 0}, {4, 67, 3}},
                {{0, 65.62, 0}, {0, 0, 0}, {28, 62, 0}},
                {{0, 65.62, 0}, {0, 0, 0}, {0.2, 50, 0.1}},
        };
        int n = 0;
        for (double[][] t : throwsTable)
            for (boolean grounded : new boolean[]{true, false}) {
                var eye = V.apply(t[0]);
                var v = V.apply(t[1]);
                var feet = V.apply(t[2]);
                List<double[]> old = oldTravelAims(eye, v, grounded, feet);
                var from = new Primitives.Release(eye, grounded ? new io.github.noncontextual.playerecho.brain.core.Vec3(v.x(), 0, v.z()) : v);
                List<Primitives.PearlArc> now = Primitives.pearlArcs(from, feet, 2);
                assertEquals(old.size(), now.size());
                for (int i = 0; i < old.size(); i++) {
                    assertEquals(old.get(i)[0], now.get(i).yaw(), 1e-12);
                    assertEquals(old.get(i)[1], now.get(i).pitch(), 1e-12);
                    assertEquals(old.get(i)[2], now.get(i).ticks(), 1e-12);
                    assertEquals(now.get(i), Primitives.pearlFlight(from, feet, i));
                    n++;
                }
            }
        assertTrue(n >= 10, "sample arcs " + n);
        assertNull(Primitives.pearlFlight(Primitives.Release.standing(new io.github.noncontextual.playerecho.brain.core.Vec3(0, 64, 0), 0), new io.github.noncontextual.playerecho.brain.core.Vec3(200, 64, 0), 0));
    }

    /** W3 I5：打分用的 pearlFlight(from, rise, to, exact) 是同一个解的最平一条（站地不动） */
    @Test
    void scoringPearlTicksAreTheFlattestExecutionArc() {
        var o = new io.github.noncontextual.playerecho.brain.core.Vec3(0, 64, 0);
        for (double rise : new double[]{0, 2.5})
            for (int d = 3; d <= 30; d += 3)
                for (int dy = -6; dy <= 2; dy += 2) {
                    var to = new io.github.noncontextual.playerecho.brain.core.Vec3(d, 64 + dy, 0);
                    var arc = Primitives.pearlFlight(Primitives.Release.standing(o, rise), to, 0);
                    double exact = Primitives.pearlFlight(o, rise, to, true);
                    if (arc == null) assertTrue(Double.isInfinite(exact));
                    else assertEquals(arc.ticks(), exact, 1e-12, "d=" + d + " dy=" + dy + " rise=" + rise);
                    assertEquals(exact, Primitives.pearlFlight(o, rise, to, false), 1e-12, "integer cells hit the table exactly");
                }
    }

    /** 独立复算顶头跳：先移（向上碰顶截断、竖直速度归 0），再 (v − 0.08) × 0.98 */
    @Test
    void jumpUnderCeiling() {
        var open = Primitives.jump(Double.POSITIVE_INFINITY);
        assertEquals(Primitives.JUMP, open.airTicks());
        assertFalse(open.bonked());
        assertEquals(1.2522, open.peak(), 1e-4);
        assertEquals(7, open.critFrom());
        assertEquals(5, open.critTicks());
        // 两格高的通道：顶离脚 2.0，头顶余 0.2
        var two = Primitives.jump(2.0);
        assertTrue(two.bonked());
        assertEquals(0.2, two.peak(), 1e-12);
        assertEquals(3, two.airTicks());
        assertEquals(2, two.critFrom());
        assertEquals(1, two.critTicks());
        // 头顶 2.5（半砖顶）：第 2 tick 碰顶
        var slab = Primitives.jump(2.5);
        assertEquals(6, slab.airTicks());
        assertEquals(3, slab.critFrom());
        assertEquals(3, slab.critTicks());
        assertEquals(0, Primitives.jump(1.7).airTicks(), "no room to stand");
        int prev = 0;
        for (double c = 1.85; c <= 3.4; c += 0.05) {
            var j = Primitives.jump(c);
            assertTrue(j.airTicks() >= prev, "airtime grows with headroom at " + c);
            assertTrue(j.critFrom() <= open.critFrom());
            prev = j.airTicks();
        }
        assertEquals(open, Primitives.jump(Primitives.HEIGHT + 1.3));
    }
}
