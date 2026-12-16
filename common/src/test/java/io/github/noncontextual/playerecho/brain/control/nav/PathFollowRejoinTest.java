package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** TR1208 F4（design/trench_1208.md §7）：跟路时兵跑出路头、序号没前进，前几步里直走接得上就从那里接着跟，接不上才 why=1 */
class PathFollowRejoinTest {
    /** 从 (0, 0, 0) 往 +x 走 n 格 */
    private static Path east(int n) {
        List<Path.Step> steps = new ArrayList<>();
        steps.add(new Path.Step(0, 0, 0, Moves.Kind.START, null));
        for (int i = 1; i <= n; i++) steps.add(new Path.Step(i, 0, 0, Moves.Kind.WALK, null));
        return new Path(List.copyOf(steps), true);
    }

    private static PathFollow.Drive first(BlockGrid g, Path p, double x, double y, double z) {
        PathFollow f = new PathFollow();
        f.set(p);
        return f.tick(g, PathSearchTest.P, x, y, z, true, false, false);
    }

    @Test
    void aSoldierThreeCellsDownTheRouteAndToTheSideJoinsAheadInsteadOfReplanning() {
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        Path p = east(20);
        // 序号 0，兵在 (3.5, 2.7)：路点 0..2 都在 2 格外，旧行为第一 tick 就 why=1
        assertTrue(PathFollow.offPath(g, p, 0, PathSearchTest.P.deviation(), 3.5, 0, 2.7, true));
        PathFollow f = new PathFollow();
        f.set(p);
        PathFollow.Drive d = f.tick(g, PathSearchTest.P, 3.5, 0, 2.7, true, false, false);
        assertFalse(d.replan);
        assertTrue(f.index() >= 2, "the route behind the soldier is skipped, index " + f.index());
        assertTrue(d.aimX >= 3.5, "aims at a node ahead, not back at the head: aimX " + d.aimX);
        double x = 3.5, z = 2.7;
        for (int t = 0; t < 200 && !d.done; t++) {
            assertFalse(d.replan, "tick " + t);
            double dx = d.aimX - x, dz = d.aimZ - z, l = Math.hypot(dx, dz);
            if (l > 1e-6) {
                x += dx / l * Math.min(0.25, l);
                z += dz / l * Math.min(0.25, l);
            }
            d = f.tick(g, PathSearchTest.P, x, 0, z, true, false, false);
        }
        assertTrue(d.done, "walks the rest of the route");
    }

    @Test
    void noJoinThroughAWallOrFromAnotherLayer() {
        Path p = east(20);
        PathSearchTest.Grid wall = new PathSearchTest.Grid().box(-2, 0, 1, 12, 1, 1, Cell.SOLID);
        PathFollow.Drive d = first(wall, p, 3.5, 0, 2.7);
        assertTrue(d.replan);
        assertEquals(1, d.why);
        PathSearchTest.Grid ledge = new PathSearchTest.Grid().box(2, 0, 2, 5, 2, 4, Cell.SOLID);
        d = first(ledge, p, 3.5, 3, 2.7);
        assertTrue(d.replan, "standing three blocks above the route");
        assertEquals(1, d.why);
    }

    @Test
    void noJoinPastAnEditStep() {
        PathSearchTest.Grid g = new PathSearchTest.Grid().set(1, -1, 0, Cell.OPEN);
        List<Path.Step> steps = new ArrayList<>(east(20).steps());
        steps.set(1, new Path.Step(1, 0, 0, Moves.Kind.BRIDGE, new long[]{Moves.pack(1, -1, 0)}));
        PathFollow.Drive d = first(g, new Path(List.copyOf(steps), true), 3.5, 0, 2.7);
        assertTrue(d.replan, "nodes past a block not yet placed are not join targets");
        assertEquals(1, d.why);
    }
}
