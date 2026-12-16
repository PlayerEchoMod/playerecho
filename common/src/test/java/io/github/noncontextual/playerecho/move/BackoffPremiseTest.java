package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** backoff_audit_1207 §6.3 H1 / H3 / H4：前提变了立刻重试，前提不变不立刻重复 */
class BackoffPremiseTest {
    @Test
    void noPathHoldEndsWhenThePremiseChanges() {
        PlanState plan = new PlanState();
        AtomFailMemory fails = new AtomFailMemory();
        long premise = PlanState.navPremise(1L, 2L, 16, 0, 0), goal = 2L;
        plan.invalidate(PlanState.Reason.NO_PATH, 100, Vec3.ZERO, null);
        assertFalse(plan.premiseHold(premise, goal, fails, 100), "first look: records the failure");
        assertEquals(100 + Primitives.RETRY_HALF_NAV, plan.giveUpUntil, "first strike: one half-life instead of the fixed hold");
        assertEquals(1, fails.strikes(AtomFailMemory.Kind.NAV, goal));
        assertFalse(plan.premiseHold(premise, goal, fails, 101), "same premise: keep waiting");
        assertTrue(plan.waitingNoPath(101));
        assertTrue(plan.premiseHold(PlanState.navPremise(1L, 2L, 17, 0, 0), goal, fails, 102), "picked up a block: retry now");
        assertFalse(plan.waitingNoPath(102));
        // 同前提再没路：次数加一，等待翻倍
        plan.invalidate(PlanState.Reason.NO_PATH, 200, Vec3.ZERO, null);
        plan.premiseHold(premise, goal, fails, 200);
        assertEquals(200 + 2 * Primitives.RETRY_HALF_NAV, plan.giveUpUntil);
    }

    @Test
    void navPremiseCoversEachField() {
        long base = PlanState.navPremise(1L, 2L, 16, 3, 4);
        assertNotEquals(base, PlanState.navPremise(9L, 2L, 16, 3, 4), "moved");
        assertNotEquals(base, PlanState.navPremise(1L, 9L, 16, 3, 4), "goal cell");
        assertNotEquals(base, PlanState.navPremise(1L, 2L, 15, 3, 4), "blocks in hand");
        assertNotEquals(base, PlanState.navPremise(1L, 2L, 16, 5, 4), "blocks changed near feet");
        assertNotEquals(base, PlanState.navPremise(1L, 2L, 16, 3, 5), "blocks changed near goal");
    }

    @Test
    void waterExitPlaceFailureOnlyHoldsThatCell() {
        AtomFailMemory f = new AtomFailMemory();
        long cell = 42L, premise = WaterExitTakeover.placePremise(10, 7L);
        f.record(AtomFailMemory.Kind.PLACE, cell, premise, 0);
        double calm = AtomFailMemory.cost(1);
        assertFalse(f.worth(AtomFailMemory.Kind.PLACE, cell, premise, 1, Primitives.RETRY_HALF_PLACE, calm), "same premise: not at once");
        assertEquals(0, f.strikes(AtomFailMemory.Kind.PLACE, 43L), "another cell is untouched");
        assertTrue(f.worth(AtomFailMemory.Kind.PLACE, cell, premise, Primitives.RETRY_HALF_PLACE, Primitives.RETRY_HALF_PLACE, calm), "one click gap later");
        f.record(AtomFailMemory.Kind.PLACE, cell, premise, 10);
        f.record(AtomFailMemory.Kind.PLACE, cell, premise, 10);
        assertTrue(f.worth(AtomFailMemory.Kind.PLACE, cell, premise, 11, Primitives.RETRY_HALF_PLACE, AtomFailMemory.cost(0.05)), "drowning: retry next tick");
        assertTrue(f.worth(AtomFailMemory.Kind.PLACE, cell, WaterExitTakeover.placePremise(10, 8L), 11, Primitives.RETRY_HALF_PLACE, calm), "drifted a cell");
    }

    @Test
    void stuckDigAndWebCutRetryOnNewToolOrSurroundings() {
        AtomFailMemory f = new AtomFailMemory();
        long premise = Unstick.premise(100L, 7L, 0);
        f.record(AtomFailMemory.Kind.UNSTICK, 0, premise, 0);
        int stone = 30;
        assertFalse(f.worth(AtomFailMemory.Kind.UNSTICK, 0, premise, 5, stone, AtomFailMemory.cost(1)), "same tool, same cell: not at once");
        assertTrue(f.worth(AtomFailMemory.Kind.UNSTICK, 0, Unstick.premise(101L, 7L, 0), 5, stone, AtomFailMemory.cost(1)), "new tool in hand");
        f.record(AtomFailMemory.Kind.WEB_CUT, 5L, premise, 0);
        assertFalse(f.worth(AtomFailMemory.Kind.WEB_CUT, 5L, premise, 1, 4, AtomFailMemory.cost(1)));
        assertTrue(f.worth(AtomFailMemory.Kind.WEB_CUT, 5L, Unstick.premise(100L, 7L, 1), 1, 4, AtomFailMemory.cost(1)), "blocks around changed");
        assertNotEquals(premise, Unstick.premise(100L, 8L, 0), "moved");
    }
}
