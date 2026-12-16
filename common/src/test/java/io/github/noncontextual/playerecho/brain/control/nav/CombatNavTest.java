package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** docs/design/combat_nav.md §2：C1 swimColumn、C2 airGoal、C3 airStart */
class CombatNavTest {
    /** 4 格深的水（y 0..3，y &lt; 0 实心），水面上方是空气 */
    private static PathSearchTest.Grid pool() {
        return new PathSearchTest.Grid().box(-2, 0, -2, 6, 3, 2, Cell.WATER);
    }

    @Test
    void airProjectionDistinguishesStandableIdleAndUnreachableGoals() {
        var flat = new PathSearchTest.Grid();
        assertEquals(CombatNav.AirProjection.NONE, CombatNav.projectAirGoal(flat, new PathSearch.Goal(8, 0, 0, 1), 0, 0, 0, 3));
        assertEquals(new PathSearch.Goal(8, 0, 0, 2), CombatNav.projectAirGoal(flat, new PathSearch.Goal(8, 12, 0, 1), 0, 0, 0, 3).goal());
        assertTrue(CombatNav.projectAirGoal(flat, new PathSearch.Goal(0, 12, 0, 1), 0, 0, 0, 3).idle());
        assertTrue(CombatNav.projectAirGoal(flat, new PathSearch.Goal(30, 12, 0, 1), 0, 10, 0, 3).unreachable());
    }

    @Test void floatingAboveADeepSwimStepIsOnItsColumn() {
        var g = pool();
        assertTrue(CombatNav.onSwimColumn(g, 1, 0, 0, 3.4), "feet in the top water cell, three water cells below");
        assertTrue(CombatNav.onSwimColumn(g, 1, 0, 0, 4.1), "feet just above the surface");
        assertTrue(CombatNav.onSwimColumn(g, 1, 3, 0, 3.4), "same cell");
        assertFalse(CombatNav.onSwimColumn(g, 1, 3, 0, 2.2), "below the step");
        g.set(1, 2, 0, Cell.SOLID);
        assertFalse(CombatNav.onSwimColumn(g, 1, 0, 0, 3.4), "a block between the step and the body: not the same column");
        var deep = new PathSearchTest.Grid().box(0, 0, 0, 0, 12, 0, Cell.WATER);
        assertFalse(CombatNav.onSwimColumn(deep, 0, 0, 0, 12.2), "more than SWIM_COLUMN_MAX above");
    }

    @Test void followerFloatingAboveADeepSwimPathNeitherDeviatesNorStalls() {
        var g = pool();
        Path path = new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, 0, 0, Moves.Kind.SWIM, null),
                new Path.Step(2, 0, 0, Moves.Kind.SWIM, null), new Path.Step(3, 0, 0, Moves.Kind.SWIM, null), new Path.Step(4, 0, 0, Moves.Kind.SWIM, null)), true);
        PathFollow f = new PathFollow();
        f.set(path);
        PathFollow.Drive d = f.tick(g, PathSearchTest.P, 0.5, 3.4, 0.5, false, true, false);
        assertFalse(d.replan, "3.4 above the swim steps but floating on their column (deviation alone would replan: 3.4 > 2 + 1)");
        f.tick(g, PathSearchTest.P, 2.5, 3.4, 0.5, false, true, false);
        assertEquals(2, f.index(), "the step under the body counts as reached");
        // 不在水里（同样的高差，下面是实心）照旧偏离
        var dry = new PathSearchTest.Grid().box(-2, 0, -2, 6, 2, 2, Cell.SOLID);
        PathFollow f2 = new PathFollow();
        f2.set(path);
        assertTrue(f2.tick(dry, PathSearchTest.P, 0.5, 3.4, 0.5, true, false, false).replan);
    }

    @Test void groundBelowAnAirborneTarget() {
        var g = new PathSearchTest.Grid();
        assertEquals(0, CombatNav.groundBelow(g, 0, 12, 0), "open air down to the floor at y 0");
        assertEquals(Integer.MIN_VALUE, CombatNav.groundBelow(g, 0, 3, 0), "within 4: the ordinary projection's job");
        g.set(0, 5, 0, Cell.SOLID);
        assertEquals(6, CombatNav.groundBelow(g, 0, 12, 0), "a roof under the target: its top");
        assertEquals(Integer.MIN_VALUE, CombatNav.groundBelow(g, 0, 100, 0), "deeper than AIR_DEPTH");
        g.set(3, 6, 0, Cell.UNLOADED);
        assertEquals(Integer.MIN_VALUE, CombatNav.groundBelow(g, 3, 12, 0), "unloaded column");
    }

    @Test void airHoldKeepsTheGoalWhileTheShadowMovesLittle() {
        assertTrue(CombatNav.airHold(0, 0, 5, 0, 20, 0), "5 <= 8");
        assertTrue(CombatNav.airHold(0, 0, 15, 0, 40, 0), "15 <= 0.5 x 40");
        assertFalse(CombatNav.airHold(0, 0, 12, 0, 10, 0), "12 > max(8, 5)");
    }

    @Test void airStartOnlyForAFreeFallingBodyOverAnUnstandableCell() {
        assertTrue(CombatNav.airStart(false, false, false, false, false), "falling / launched / gliding over an unstandable cell");
        assertFalse(CombatNav.airStart(true, false, false, false, false), "on ground");
        assertFalse(CombatNav.airStart(false, true, false, false, false), "in water");
        assertFalse(CombatNav.airStart(false, false, true, false, false), "riding");
        assertFalse(CombatNav.airStart(false, false, false, true, false), "on a ladder");
        assertFalse(CombatNav.airStart(false, false, false, false, true), "a jump over standable ground");
    }

    /** C1b：浮上水面的同时慢慢往前游，进展距离不计竖直，「走不近」看门狗不响 */
    @Test void risingWhileSwimmingForwardIsProgress() {
        var g = pool();
        Path path = new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, 0, 0, Moves.Kind.SWIM, null),
                new Path.Step(2, 0, 0, Moves.Kind.SWIM, null)), true);
        PathFollow f = new PathFollow();
        f.set(path);
        for (int t = 0; t < 30; t++) {
            double x = 0.5 + 0.015 * t, y = Math.min(3.4, 0.2 + 0.2 * t);
            PathFollow.Drive d = f.tick(g, PathSearchTest.P, x, y, 0.5, false, true, false);
            assertFalse(d.replan, "tick " + t + ": horizontal distance keeps shrinking (the vertical gap grows while surfacing)");
        }
    }

    /** C2b：兵那一层离目标 x / z 最近的可站格；正下方是深沟时沿直线朝兵找到沟沿；都没有为 NONE */
    @Test void levelCellNearTheTargetOrNone() {
        var flat = new PathSearchTest.Grid();
        assertEquals(Moves.pack(10, 0, 0), CombatNav.levelNear(flat, 10, 0, 0, 0, 0), "flat ground: right under the target");
        // 沟：x 4..12 的地面在 y −20（y −19..−1 是空的）
        var gully = new PathSearchTest.Grid().box(4, -20, -2, 12, -1, 2, Cell.OPEN);
        assertEquals(Moves.pack(3, 0, 0), CombatNav.levelNear(gully, 8, 0, 0, 0, 0), "target over the gully: the near rim (5 blocks, tolerance 8)");
        assertEquals(Moves.pack(3, 0, 0), CombatNav.levelNear(gully, 8, 0, -30, 0, 0), "far soldier: tolerance 0.5 x 38 = 19 still reaches the rim");
        var wide = new PathSearchTest.Grid().box(-40, -20, -2, 40, -1, 2, Cell.OPEN).box(-60, -20, -2, -41, -1, 2, Cell.SOLID);
        assertEquals(CombatNav.NONE, CombatNav.levelNear(wide, 0, 0, -50, 0, 0), "rim 41 blocks from the target, tolerance 25: none");
    }

    /** C4：从丢处往前离兵最近、能接的一格；改地形的步骤、高差大的步骤不接；太远为 −1 */
    @Test void nearestStepAheadToRejoin() {
        Path p = new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, 0, 0, Moves.Kind.WALK, null),
                new Path.Step(2, 0, 0, Moves.Kind.WALK, null), new Path.Step(3, 1, 0, Moves.Kind.ASCEND, null),
                new Path.Step(4, 1, 0, Moves.Kind.BRIDGE, new long[]{Moves.pack(4, 0, 0)}), new Path.Step(5, 4, 0, Moves.Kind.WALK, null)), true);
        assertEquals(2, PathReuse.nearestAhead(p, 0, 8, 2.5, 2.5, 0, 8), "shoved 2 blocks sideways next to step 2");
        assertEquals(3, PathReuse.nearestAhead(p, 0, 8, 3.6, 0.5, 0, 8), "step 3 is one up: still joinable");
        assertEquals(3, PathReuse.nearestAhead(p, 0, 8, 4.5, 0.5, 0, 8), "step 4 places a block: skipped; step 5 is 4 up: skipped");
        assertEquals(-1, PathReuse.nearestAhead(p, 0, 8, 30, 0.5, 0, 8), "nothing within 8");
        Path swim = new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, -3, 0, Moves.Kind.SWIM, null)), true);
        assertEquals(1, PathReuse.nearestAhead(swim, 0, 8, 1.5, 0.5, 0, 8), "a swim step under the floating body");
    }

    /** C5：追敌时带改地形的路也走完一半再换；跟首领足迹的不变 */
    @Test void lazyKeepCoversChaseEditPaths() {
        assertTrue(CombatNav.lazyKeep(true, false, false, 2, 10));
        assertTrue(CombatNav.lazyKeep(true, false, true, 2, 10), "chase, digging / bridging path");
        assertFalse(CombatNav.lazyKeep(false, true, true, 2, 10), "leader trail with edits: unchanged");
        assertFalse(CombatNav.lazyKeep(true, false, true, 5, 10), "past half");
        assertFalse(CombatNav.lazyKeep(false, false, false, 0, 10), "neither chase nor trail");
    }

    /**
     * W5 P0-2（qF8pIW9I2v5yn 在目标正上方 19 格冻 142s、NJpzlAxC7w 在正下方 7 格冻 107.5s）：投影点兵在起点就已经到了、目标却不在兵这一层 = 空投影
     * （steps=1、原地不动），作废；投影点在别处、或目标就在兵这一层，照用
     */
    @Test
    void p0_2_projectionOntoTheSoldiersOwnCellIsIdle() {
        assertTrue(CombatNav.idleProjection(5, 60, 5, 42, 5, 60, 6), "target 18 below, projection on the soldier's cell");
        assertTrue(CombatNav.idleProjection(5, 35, 5, 42, 5, 35, 6), "target 7 above, projection beside the soldier");
        assertFalse(CombatNav.idleProjection(5, 35, 5, 36, 5, 35, 6), "target in the soldier's layer: really there");
        assertFalse(CombatNav.idleProjection(12, 60, 5, 42, 5, 60, 5), "projection 7 away: the soldier has to walk there");
        assertFalse(CombatNav.idleProjection(5, 57, 5, 42, 5, 60, 5), "projection 3 below the soldier: not reached yet");
        PathSearchTest.Grid g = new PathSearchTest.Grid().set(5, 59, 5, Cell.SOLID).set(5, 59, 6, Cell.SOLID);
        long level = CombatNav.levelNear(g, 5, 5, 5, 60, 6);
        assertNotEquals(CombatNav.NONE, level);
        assertTrue(CombatNav.idleProjection(Moves.unpackX(level), Moves.unpackY(level), Moves.unpackZ(level), 42, 5, 60, 6),
                "levelNear over a target far below lands on the soldier's level next to it");
    }

    /** W5 P0-2：到达判定的竖直容差与 PathSearch.Goal.reached 同一处（Goal.level） */
    @Test
    void p0_2_goalLevelIsTheReachedVerticalTolerance() {
        PathSearch.Goal goal = new PathSearch.Goal(0, 42, 0, 2);
        assertTrue(goal.level(41) && goal.level(42) && goal.level(43));
        assertFalse(goal.level(60) || goal.level(35));
        assertFalse(goal.reached(1, 60, 1));
        assertTrue(goal.reached(1, 42, 1));
    }
}
