package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.move.TravelIntent;
import io.github.noncontextual.playerecho.brain.control.route.MeansKind;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.Rng;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** W5R-S1：锤兵改不改地形看 M0 选没选交 FollowLift 执行的手段（鞘翅族 / 风弹跳 / 珍珠），不只认带烟花的 ELYTRA */
class MaceLiftPreferenceTest {
    /** SoldierHost 喂 flightPreference 的同一式（m0Lift = travelOrder && pendingLift，routed = 航线非空） */
    static boolean edits(MeansKind flight, boolean m0Lift, boolean calling, boolean rockets, boolean wings, boolean routed, boolean canTry) {
        var c = new CommandLayer(0, new CommandLayer.Home(5, .4, .6, 60, 0), Rng.seeded(71));
        boolean preferred = flight != null || calling;
        c.flightPreference(preferred || m0Lift, TravelIntent.liftUsable(flight, m0Lift, rockets, wings), flight == null && m0Lift || routed, canTry);
        return c.groundEdits();
    }

    @Test
    void windJumpOrPearlChosenByM0KeepsTheMaceOffTheGroundEdits() {
        assertFalse(edits(null, true, false, false, true, false, true), "M0 chose a wind jump / pearl, no rockets, no flight route needed");
        assertFalse(edits(null, true, false, false, false, false, true), "pearl without wings");
        assertTrue(edits(null, true, false, false, true, false, false), "FollowLift has no tries left");
    }

    @Test
    void windGlideNeedsWingsAndARouteNotRockets() {
        assertFalse(edits(MeansKind.WIND_GLIDE, true, false, false, true, true, true));
        assertTrue(edits(MeansKind.WIND_GLIDE, true, false, false, false, true, true), "wings unusable");
        assertTrue(edits(MeansKind.WIND_GLIDE, true, false, false, true, false, true), "glide route refused");
    }

    @Test
    void elytraAndTheHornRouteStillNeedRockets() {
        assertFalse(edits(MeansKind.ELYTRA, true, false, true, true, true, true));
        assertTrue(edits(MeansKind.ELYTRA, true, false, false, true, true, true), "ELYTRA without rockets");
        assertFalse(edits(null, false, true, true, true, true, true), "horn call with rockets and a route");
        assertTrue(edits(null, false, true, false, true, true, true), "horn call without rockets");
    }

    @Test
    void nothingChosenLeavesTheGroundFallbackOpen() {
        assertTrue(edits(null, false, false, true, true, true, true));
        assertTrue(edits(null, false, false, false, false, false, false), "no rockets, no wind, no pearl: may pillar / dig");
    }
}
