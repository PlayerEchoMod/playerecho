package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.move.PlanState;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 11-07 回归修复 C2（s2_design「11-07 回归修复」）：找不到路后的原地等是寻路器在等，打法的推进契约按 STEP 记（BotUnit.navWorking），
 * 不再 100 tick 后 forceEnd + 停挂 200 tick、把跳下规则的紧急信号晾着（AC-JUMP，ac_jump_hit）
 */
class NoPathWaitTest {
    @Test
    void noPathWaitLastsUntilTheRetry() {
        PlanState plan = new PlanState();
        assertFalse(plan.waitingNoPath(0), "fresh plan is not waiting");
        plan.invalidate(PlanState.Reason.NO_PATH, 100, new Vec3(0, 0, 0), new PathSearch.Goal(9, -6, 9, 0));
        int until = plan.giveUpUntil;
        assertTrue(until > 100);
        assertTrue(plan.waitingNoPath(100));
        assertTrue(plan.waitingNoPath(until - 1));
        assertFalse(plan.waitingNoPath(until), "the retry tick is the planner searching again, not waiting");
    }

    @Test
    void anAdoptedPathEndsTheWait() {
        PlanState plan = new PlanState();
        plan.invalidate(PlanState.Reason.NO_PATH, 100, new Vec3(0, 0, 0), new PathSearch.Goal(9, -6, 9, 0));
        plan.invalidate(PlanState.Reason.EMERGENCY, 101);
        assertFalse(plan.waitingNoPath(101), "the emergency jump search clears the wait (Navigator: emergencySignal cancels giveUpUntil)");
    }
}
