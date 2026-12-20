package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.move.GroundIntent;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.move.CoarseTrunk;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.StuckWatch;
import io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseLeg;
import io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseRoute;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** W5-4（W5.md「W5 L2b 落地」）：兜底挖开一步后 M0 释放、连挖 rearm 生效；粗路线比价的 debug 行读到有限 walkCost */
class StuckDigChainTest {
    @Test
    void stepOpenedReleasesTheNoPathHold() {
        GroundIntent m0 = new GroundIntent();
        Vec3 dest = new Vec3(40, 0, 0);
        m0.unreachable(dest, 100);
        assertTrue(m0.holding(dest, 150), "no-path hold for the same dest");
        Navigator.stepOpened(m0, new StuckWatch(80), 1, 0, 39, 150, 140);
        assertFalse(m0.holding(dest, 150), "own dig opened the terrain: hold released, Navigator clears giveUpUntil and searches again");
    }

    /** 同 Navigator.stuckDig：挖完最后一块（editTick 140）后走进去，150 结束这一步；之后每 tick active = !editingElse */
    @Test
    void chainRearmSurvivesItsOwnEdits() {
        int delay = 80, lastDig = 140, end = 150;
        StuckWatch w = new StuckWatch(delay);
        int own = Navigator.stepOpened(new GroundIntent(), w, 1, 0, 39, end, lastDig);
        int fired = -1;
        for (int t = end; t <= end + delay && fired < 0; t++) if (w.tick(1, 0, 39, !Navigator.editingElse(t, lastDig, own), t)) fired = t;
        assertEquals(end + Navigator.STUCK_DIG_CHAIN, fired, "next step STUCK_DIG_CHAIN ticks later, not 41 + delay");
        // 旧判据（editing(now, 40) 含自己这一步）：同一 tick active 为假，锚点被清，要等 41 + delay
        StuckWatch old = new StuckWatch(delay);
        old.rearm(1, 0, 39, end, Navigator.STUCK_DIG_CHAIN);
        int oldFired = -1;
        for (int t = end; t <= lastDig + 41 + delay && oldFired < 0; t++) if (old.tick(1, 0, 39, t - lastDig > 40, t)) oldFired = t;
        assertEquals(lastDig + 41 + delay, oldFired);
    }

    @Test
    void otherEditsStillCountAsEditing() {
        assertTrue(Navigator.editingElse(160, 155, 140), "a path edit after the step");
        assertFalse(Navigator.editingElse(160, 140, 140), "own step");
        assertFalse(Navigator.editingElse(200, 155, 140), "older than 40 ticks");
        assertTrue(Navigator.editingElse(160, 140, Integer.MIN_VALUE), "no own step recorded");
    }

    @Test
    void coarseVerdictReadsWalkCostBeforeTheVerdictClears() {
        // 平地 + z = 10 一堵 x −100…100 的墙，终点在墙后 60 格外：粗层接管并给路线
        BlockGrid g = new BlockGrid() {
            @Override
            public int cell(int x, int y, int z) {
                if (Math.abs(x) > 104 || Math.abs(z) > 104) return Cell.UNLOADED;
                if (z == 10 && Math.abs(x) <= 100 && y >= 0 && y <= 5) return Cell.SOLID;
                return y < 0 ? Cell.SOLID : Cell.OPEN;
            }

            @Override
            public int breakTicks(int x, int y, int z) {
                return NO_BREAK;
            }

            @Override
            public boolean hasBlocks() {
                return false;
            }
        };
        CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        CoarseLeg leg = new CoarseLeg();
        for (int t = 0; t < 400 && !leg.fresh(); t++) leg.steer(0, 0, -40, 0, 0, 20, r, "a", false, g, t);
        assertTrue(leg.fresh());
        CoarseTrunk.CoarseCall c = CoarseTrunk.coarseCall(leg, 0, 500);
        assertTrue(c.dig());
        assertFalse(leg.active(), "verdict dig cleared the waypoints");
        assertTrue(c.walk() > 0 && c.walk() < Double.POSITIVE_INFINITY, "walk read before clear: " + c.walk());
        assertEquals(Double.POSITIVE_INFINITY, leg.walkCost(), "reading after the verdict is the old bug");
    }
}
