package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.WaterExit;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WaterExitTakeoverTest {
    @Test
    void onlyAnUnfinishedTerrainExitNeedsHands() {
        assertTrue(WaterExitTakeover.handWork(WaterExit.Kind.PLACE, false));
        assertTrue(WaterExitTakeover.handWork(WaterExit.Kind.DIG, false));
        assertFalse(WaterExitTakeover.handWork(WaterExit.Kind.PLACE, true));
        assertFalse(WaterExitTakeover.handWork(WaterExit.Kind.DIG, true));
        assertFalse(WaterExitTakeover.handWork(WaterExit.Kind.BANK, false));
        assertFalse(WaterExitTakeover.handWork(WaterExit.Kind.AIR, false));
        assertFalse(WaterExitTakeover.handWork(null, false));
    }

    @Test
    void firstExitClearsThePreviousPathAndRequestsReplanning() {
        PlanState plan = new PlanState();
        Path partial = new Path(List.of(new Path.Step(0, 64, 0, Moves.Kind.START, null),
                new Path.Step(1, 64, 0, Moves.Kind.SWIM, null)), false);
        plan.follow.set(partial);
        plan.direct = true;
        plan.waitPos = plan.stuckPos = Vec3.ZERO;
        plan.giveUpUntil = 200;
        plan.stuckSince = 80;

        plan.takeOverForWaterExit(100);

        assertNull(plan.follow.path());
        assertFalse(plan.direct);
        assertNull(plan.waitPos);
        assertFalse(plan.waitingNoPath(100));
        assertNull(plan.stuckPos);
        assertEquals(Integer.MIN_VALUE, plan.stuckSince);
        assertTrue(plan.replan);
    }
}
