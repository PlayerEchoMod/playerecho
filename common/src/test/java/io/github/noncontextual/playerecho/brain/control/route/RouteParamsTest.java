package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RouteParamsTest {
    @Test
    void readsTheSameJsonAsTheSearch() {
        RouteParams r = RouteParams.get();
        assertEquals(NullTuning.get().nav.placePenalty(), r.placePenalty());
        assertEquals(NullTuning.get().nav.breakPenalty(), r.breakPenalty());
        assertEquals(NullTuning.get().webCutTicks, r.webCutTicks());
        assertEquals(60, r.placePenalty());
        assertEquals(20, r.breakPenalty(), "skills/pursue.json L: breakPenalty 20 since e07b59e9");
    }

    @Test
    void pillarStepKeepsEachSitesOldValue() {
        assertEquals(Moves.JUMP_UP + Moves.PLACE, Primitives.pillarStep(0), 0, "ClimbColumns.pillarTicks per block");
        assertEquals(Moves.JUMP_UP + Moves.PLACE + 60, Primitives.pillarStep(RouteParams.get().placePenalty()), 0, "old WaterExit.PILLAR literal");
        assertEquals(19, Primitives.pillarStep(0), 0, "9 + 10 before the move to Primitives");
    }

    /** 11-20 从 nav / skill 搬来的值与搬前一致 */
    @Test
    void movedValuesKeepTheirOldNumbers() {
        assertEquals(20, RouteParams.get().webCutTicks(), "pursue.json webCutTicks");
        assertEquals(7, RouteParams.WIND_DY);
        assertEquals(4, RouteParams.WIND_XZ);
        assertEquals(RouteParams.WIND_DY, io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.WIND_DY);
        assertEquals(RouteParams.WIND_XZ, io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.WIND_XZ);
    }

    @Test
    void blockScaleIsTheOldMovesFormula() {
        assertEquals(1, RouteParams.blockScale(Integer.MAX_VALUE));
        for (int n : new int[]{0, 1, 7, 20, 32, 63, 64, 65, 500})
            assertEquals(Math.max(1, 64.0 / Math.max(n, 1)), RouteParams.blockScale(n), 0, "n=" + n);
    }

    @Test
    void budgetSurchargeIsBitIdentical() {
        double[] bases = {60, 60 * 1.7 * 0.83, 191.99, 1e-3};
        for (double b : bases) for (int used = 0; used <= 13; used++) {
            double frac = (double) used / 13;
            assertEquals(Double.doubleToLongBits(b * 2 * frac * frac), Double.doubleToLongBits(RouteParams.budgetSurcharge(b, frac)));
        }
    }

    @Test
    void descendDetourIsTheOldNavigatorFormula() {
        for (int steps = 0; steps < 200; steps += 7) for (double h = 0; h < 60; h += 3.3)
            assertEquals(steps > 3 * h + 20, RouteParams.descendDetour(steps, h));
    }
}
