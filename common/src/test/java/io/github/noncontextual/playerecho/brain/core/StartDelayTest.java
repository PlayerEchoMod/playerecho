package io.github.noncontextual.playerecho.brain.core;

import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StartDelayTest {
    private static final UUID ID = new UUID(1, 2);
    private static final Vec3 SELF = new Vec3(0, 64, 0);
    private static final CommandLayer.Params P = new CommandLayer.Params(2.5, 8);
    private static final CommandLayer.Leader LEADER = new CommandLayer.Leader(ID, "w", new Vec3(30, 64, 0), 0);

    private static CommandLayer layer() {
        var c = new CommandLayer(0, new CommandLayer.Home(3, .5, .5, 60, 0), Rng.seeded(31));
        c.startDelay(Rng.seeded(91), new StartDelay.Params(12, 3, 0, 1, 60));
        c.startReaction(3, true);
        return c;
    }

    private static CommandLayer.Order step(CommandLayer c, long tick, boolean target) {
        return c.update(tick, FormationKind.WEDGE, ID, LEADER, "w", SELF, target, P);
    }

    @Test void waitsOncePerMovementEpisodeAndUsesAbsoluteTicks() {
        var c = layer();
        assertFalse(step(c, 100, false).move());
        assertTrue(c.starting());
        assertEquals(103, c.wakeAt());
        assertFalse(step(c, 102, false).move());
        assertTrue(step(c, 110, false).move(), "LOD does not stretch the pause");
        assertFalse(c.starting());
        assertEquals(-1, c.wakeAt());
        assertTrue(step(c, 111, false).move(), "a moving leader does not restart the pause");
    }

    @Test void resumesAfterArrivingWithANewReactionPause() {
        var c = layer();
        step(c, 0, false);
        assertTrue(step(c, 3, false).move());
        c.update(4, FormationKind.WEDGE, ID, LEADER, "w", new Vec3(30, 64, 0), false, P);
        assertFalse(step(c, 5, false).move());
        assertEquals(8, c.wakeAt());
        assertTrue(step(c, 8, false).move());
    }

    @Test void combatInterruptsImmediatelyAndRegroupUsesOnlyItsExistingDelay() {
        var c = layer();
        step(c, 0, false);
        assertEquals(CommandLayer.Mode.ENGAGE, step(c, 1, true).mode());
        assertFalse(c.starting());
        // 交战跳过了起步延迟：丢目标那一 tick 命令照常要走（不加反应停顿），需要层据此换到执行命令、开归队（v3_contracts §7）
        assertTrue(step(c, 2, false).move());
        assertFalse(c.starting());
        c.returns().begin(2, ReturnCommitment.Reason.TARGET_LOST);
        assertFalse(step(c, 3, false).move());
        assertEquals(CommandLayer.Mode.REGROUP, c.mode());
        assertEquals(10, c.wakeAt());
        assertTrue(step(c, 10, false).move());
        assertFalse(c.starting());
    }

    @Test void dangerOrAirborneMotionCancelsPendingPauseWithoutPausingAgainOnLanding() {
        var c = layer();
        step(c, 0, false);
        c.startReaction(3, false);
        assertTrue(step(c, 1, false).move());
        c.startReaction(3, true);
        assertTrue(step(c, 2, false).move());
        var airborne = layer();
        airborne.grounded(false);
        assertTrue(step(airborne, 0, false).move());
        airborne.grounded(true);
        assertTrue(step(airborne, 1, false).move());
    }

    @Test void worldChangeDiscardsOldDeadline() {
        var c = layer();
        step(c, 0, false);
        var other = new CommandLayer.Leader(ID, "other", LEADER.pos(), 0);
        assertFalse(c.update(50, FormationKind.WEDGE, ID, other, "other", SELF, false, P).move());
        assertEquals(53, c.wakeAt());
    }

    @Test void configuredTierEndpointsAndLognormalPopulationRemainDistinct() {
        int[][] values = new int[2][10000];
        for (int k = 0; k < 2; k++) {
            var gate = new StartDelay(Rng.seeded(713), new StartDelay.Params(12, 3, 0.35, 1, 60));
            for (int i = 0; i < values[k].length; i++) {
                gate.waiting(0, false, true, k * 3);
                assertTrue(gate.waiting(0, true, true, k * 3));
                values[k][i] = (int) gate.wakeAt();
                assertTrue(values[k][i] >= 1 && values[k][i] <= 60);
            }
            Arrays.sort(values[k]);
        }
        assertEquals(12, values[0][5000]);
        assertEquals(3, values[1][5000]);
        assertTrue(values[0][9000] > values[0][1000] + 6);
        assertTrue(values[1][9000] > values[1][1000]);
    }

    @Test void reactionDrawsDoNotConsumeHomeOrCombatRandomStreams() {
        Rng home = Rng.seeded(41), originalHome = Rng.seeded(41);
        Rng combat = Rng.seeded(79), originalCombat = Rng.seeded(79);
        var a = new CommandLayer(0, new CommandLayer.Home(3, .5, .5, 60, 0), home);
        var b = new CommandLayer(0, new CommandLayer.Home(3, .5, .5, 60, 0), originalHome);
        a.startDelay(Rng.seeded(91), new StartDelay.Params(12, 3, 0.35, 1, 60));
        step(a, 0, false);
        step(b, 0, false);
        for (int i = 0; i < 20; i++) {
            assertEquals(originalHome.nextLong(), home.nextLong());
            assertEquals(originalCombat.nextLong(), combat.nextLong());
        }
    }
}
