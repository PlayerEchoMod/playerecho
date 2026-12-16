package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** W5R-S3（commander_build_empty_materials，part_03.log:15240-15421）：异步搜索期间兵走离 START 3 格，采纳的长路不在下一 tick 以 why=1 作废 */
class RetargetBridgeTest {
    /** 从 (0, 0, 0) 往 −x 走 n 格、再往 +z 拐（远处的梯子口在反方向） */
    private static Path away(int n) {
        List<Path.Step> steps = new ArrayList<>();
        steps.add(new Path.Step(0, 0, 0, Moves.Kind.START, null));
        for (int i = 1; i <= n; i++) steps.add(new Path.Step(-i, 0, 0, Moves.Kind.WALK, null));
        for (int i = 1; i <= n; i++) steps.add(new Path.Step(-n, 0, i, Moves.Kind.WALK, null));
        return new Path(List.copyOf(steps), true);
    }

    /** 照 drive 的瞄点每 tick 走 0.25 格，ticks 内 PathFollow 要求重找的次数 */
    private static int replans(Path p, double x, double z, int ticks) {
        PathFollow f = new PathFollow();
        f.set(p);
        int n = 0;
        for (int t = 0; t < ticks; t++) {
            PathFollow.Drive d = f.tick(new PathSearchTest.Grid(), PathSearchTest.P, x, 0, z, true, false, false);
            if (d.replan) {
                n++;
                break;
            }
            double dx = d.aimX - x, dz = d.aimZ - z, l = Math.hypot(dx, dz);
            if (l > 1e-6) {
                x += dx / l * Math.min(0.25, l);
                z += dz / l * Math.min(0.25, l);
            }
        }
        return n;
    }

    @Test
    void aSoldierThatWalkedThreeCellsOffTheHeadIsBridgedBackInsteadOfReplanning() {
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        Path found = away(20);
        assertTrue(Retarget.staleHead(g, found, 3.5, 0, 0.5, true, 2.0));
        assertNull(Retarget.joinHead(found, 3, 0, 0));
        // TR1208 F4：照原样采纳也不再第一 tick why=1（跟路时从兵这里接上前方路点）
        assertEquals(0, replans(found, 3.5, 0.5, 1), "adopted as is: the follow rejoins the route instead of the old why=1 storm");
        Path bridged = Retarget.bridgeHead(g, PathSearchTest.P, found, 3, 0, 0);
        assertNotNull(bridged);
        assertEquals(Moves.Kind.START, bridged.get(0).kind());
        assertEquals(3, bridged.get(0).x());
        assertEquals(found.last(), bridged.last());
        assertEquals(found.size() + 3, bridged.size());
        assertFalse(Retarget.staleHead(g, bridged, 3.5, 0, 0.5, true, 2.0));
        assertEquals(0, replans(bridged, 3.5, 0.5, 100), "walks back onto the found route without asking to replan");
    }

    @Test
    void bridgesToTheNearestCellOfTheRouteNotAlwaysItsHead() {
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        Path found = away(20);
        // 兵在路的第 6 格旁边 3 格（搜索期间沿着路的方向走了，偏到一侧）
        Path bridged = Retarget.bridgeHead(g, PathSearchTest.P, found, -6, 0, 3);
        assertNotNull(bridged);
        assertEquals(found.size() - 6 + 3, bridged.size());
        assertEquals(-6, bridged.get(3).x());
        assertEquals(0, bridged.get(3).z());
        assertEquals(-7, bridged.get(4).x());
    }

    @Test
    void noBridgeThroughAWallAcrossALayerOrOverAnEdit() {
        Path found = away(20);
        PathSearchTest.Grid wall = new PathSearchTest.Grid().box(1, 0, -3, 1, 1, 3, Cell.SOLID);
        assertNull(Retarget.bridgeHead(wall, PathSearchTest.P, found, 3, 0, 0), "a wall between the soldier and the route");
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        assertNull(Retarget.bridgeHead(g, PathSearchTest.P, found, 3, 1, 0), "the soldier stands a layer above the route");
        assertNull(Retarget.bridgeHead(g, PathSearchTest.P, found, 0, 0, 0), "already on the head: joinHead / adopt as is");
        List<Path.Step> edit = new ArrayList<>(found.steps());
        edit.set(1, new Path.Step(-1, 0, 0, Moves.Kind.BRIDGE, new long[]{Moves.pack(-1, -1, 0)}));
        Path withEdit = new Path(List.copyOf(edit), true);
        Path b = Retarget.bridgeHead(g, PathSearchTest.P, withEdit, -6, 0, 3);
        assertNotNull(b);
        assertEquals(0, b.get(9).x(), "cells past the first edit step are not bridge targets: only the head is");
        assertEquals(0, b.get(9).z());
        assertEquals(Moves.Kind.BRIDGE, b.get(10).kind());
    }
}
