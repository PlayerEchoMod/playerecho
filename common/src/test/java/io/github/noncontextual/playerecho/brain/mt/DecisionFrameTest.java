package io.github.noncontextual.playerecho.brain.mt;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DecisionFrameTest {
    private static final DecisionFrame.Stamp STAMP = new DecisionFrame.Stamp(1, 12, 2, 4);

    @Test
    void freezesIndexOrderAndDimensions() {
        var observer = player(1, "overworld", 0);
        var first = player(2, "overworld", -1);
        var second = player(3, "overworld", -2);
        var input = new ArrayList<>(List.of(observer, player(4, "nether", 0), first, second));
        var frame = new DecisionFrame(STAMP, input);
        input.clear();

        var nearby = new ArrayList<DecisionFrame.Player>();
        frame.nearby(observer, 32, nearby::add);
        assertEquals(List.of(first, second, observer), nearby);
        assertEquals(observer, frame.player(observer.id()));
    }

    @Test
    void threatExclusionKeepsIndexOrderAndRequiresTheFrozenTeam() {
        var observer = new DecisionFrame.Player(new UUID(0, 1), 1, "overworld", 0, 0, 0, 3);
        var ally = new DecisionFrame.Player(new UUID(0, 2), 2, "overworld", -1, 0, 0, 3);
        var unaffiliated = player(3, "overworld", -8);
        var enemy = new DecisionFrame.Player(new UUID(0, 4), 4, "overworld", 20, 0, 0, 2);
        var frame = new DecisionFrame(STAMP, List.of(observer, enemy, ally, unaffiliated));
        var candidates = PlayerProximity.decide(frame, observer);
        assertEquals(List.of(ally, unaffiliated, observer), candidates.atRadius(PlayerProximity.MATES, 0));
        assertEquals(List.of(unaffiliated, enemy), candidates.atRadius(PlayerProximity.THREATS, 3));
        assertNull(candidates.atRadius(PlayerProximity.THREATS, 0));
        assertNull(candidates.atRadius(PlayerProximity.THREATS, 2));
    }

    @Test
    void invalidatesOnLifecycleVersionsAndBodyChanges() {
        var observer = player(1, "overworld", 0);
        var frame = new DecisionFrame(STAMP, List.of(observer));

        assertTrue(frame.current(STAMP, observer));
        assertFalse(frame.current(new DecisionFrame.Stamp(2, 12, 2, 4), observer));
        assertFalse(frame.current(new DecisionFrame.Stamp(1, 13, 2, 4), observer));
        assertFalse(frame.current(new DecisionFrame.Stamp(1, 12, 3, 4), observer));
        assertFalse(frame.current(new DecisionFrame.Stamp(1, 12, 2, 5), observer));
        assertFalse(frame.current(STAMP, new DecisionFrame.Player(observer.id(), 99, "overworld", 0, 0, 0)));
        assertFalse(frame.current(STAMP, player(1, "nether", 0)));
        assertFalse(frame.current(STAMP, player(1, "overworld", 1)));
    }

    private static DecisionFrame.Player player(int id, String dimension, double x) {
        return new DecisionFrame.Player(new UUID(0, id), id, dimension, x, 0, 0);
    }
}
