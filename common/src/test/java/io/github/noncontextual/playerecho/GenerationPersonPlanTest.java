package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.army.Reinforcement;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.Placement;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class GenerationPersonPlanTest {
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-00000000abcd");
    private static final String U = "underscore";

    private static List<Reinforcement.Step> plan(int target, int source, String bot, Set<String> used) {
        var row = Positions.named(U).choose("custom:1");
        var seat = io.github.noncontextual.playerecho.army.Positions.placement(OWNER, row, bot, null, false);
        var members = Map.of("other", new NullArmy.SummonMember("life", seat, true, source));
        return Reinforcement.vacancies(target, row, "custom:1", OWNER, Squad.personPool(U), members, List.of("other"), used);
    }

    @Test void slotNotPresentSpawnsIntoThatSquad() {
        var step = plan(2, 3, "custom:1", new HashSet<>()).getFirst();
        assertEquals(2, step.squad());
        assertNull(step.source());
    }

    @Test void personInTheirOwnPoolIsPulledByActualName() {
        var step = plan(2, Squad.personPool(U), "custom:1", new HashSet<>()).getFirst();
        assertEquals("other", step.source());
        assertEquals("life", step.life());
    }

    @Test void differentBotAndUnknownAreNotCounted() {
        assertNull(plan(2, 2, "custom:2", new HashSet<>()).getFirst().source());
        assertNull(plan(2, Squad.personPool(U), null, new HashSet<>()).getFirst().source());
    }

    @Test void filledAndElsewhereAreDistinct() {
        assertTrue(plan(2, 2, "custom:1", new HashSet<>()).isEmpty());
        assertNull(plan(2, 5, "custom:1", new HashSet<>()).getFirst().source());
    }

    @Test void twoSquadsWantingTheSamePersonOnlyPullOnce() {
        var used = new HashSet<String>();
        assertEquals("other", plan(2, Squad.personPool(U), "custom:1", used).getFirst().source());
        assertNull(plan(5, Squad.personPool(U), "custom:1", used).getFirst().source());
    }

    @Test void selectionOnlyFundsMatchingVacanciesAndNeverConsumesTheDraft() {
        var draft = new io.github.noncontextual.playerecho.deploy.StrikeSettings();
        var empty = plan(2, 3, "custom:1", new HashSet<>());
        var pooled = plan(2, Squad.personPool(U), "custom:1", new HashSet<>());
        assertTrue(Reinforcement.selected(empty, draft).isEmpty());
        assertEquals(pooled, Reinforcement.selected(pooled, draft));
        draft.positions.add(empty.getFirst().draft(1));
        assertTrue(Reinforcement.selected(List.of(), draft).isEmpty());
        assertEquals(empty, Reinforcement.selected(empty, draft));
        assertEquals(1, draft.quantity("2/underscore"));
    }
}
