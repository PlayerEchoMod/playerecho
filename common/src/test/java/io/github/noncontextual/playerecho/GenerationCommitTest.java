package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.Positions;

import io.github.noncontextual.playerecho.army.NullArmy;

import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.deploy.GenerationCommit;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** What the panel keeps after a confirmed generation (owner 11-07: remember the last setup). */
class GenerationCommitTest {
    private static StrikeSettings freeAdd() {
        StrikeSettings s = new StrikeSettings();
        s.setCount(TroopFixture.SOLDIER.bot, 4); s.setCount(TroopFixture.GENERAL.bot, 2); s.setCount(TroopFixture.COMMANDER.bot, 1); s.setCount(TroopFixture.WRAITH.bot, 3);
        s.toggle(Positions.named("slicee"), true); s.toggle(Positions.named("underscore"), true);
        return s;
    }

    /** The active input is already consumed (cleared) when the operation runs; settle decides what comes back. */
    private static StrikeSettings settled(StrikeSettings draft, GenerationCommit.Outcome outcome) {
        StrikeSettings active = StrikeStore.fromJson(StrikeStore.toJson(draft));
        active.clearGeneration();
        GenerationCommit.settle(active, draft, outcome);
        return active;
    }

    @Test void successfulFreeAddKeepsCountsAndPeopleForTheNextGeneration() {
        StrikeSettings draft = freeAdd();
        StrikeSettings after = settled(draft, new GenerationCommit.Outcome(7, 0, "ok"));
        assertEquals(StrikeStore.toJson(draft), StrikeStore.toJson(after));
        assertEquals(-1, after.fillScope);
    }

    @Test void partialFreeAddAlsoKeepsTheSetup() {
        StrikeSettings after = settled(freeAdd(), new GenerationCommit.Outcome(1, 0, "short"));
        assertEquals(4, after.count(TroopFixture.SOLDIER.bot));
        assertTrue((after.quantity("slicee") > 0) && (after.quantity("underscore") > 0));
    }

    @Test void executedFillPlanIsConsumedBecauseItsNumbersAreALiveGapSnapshot() {
        StrikeSettings draft = new StrikeSettings();
        draft.fillScope = 2;
        draft.fillTargets.put(2, "id:tpl");
        draft.setCount(TroopFixture.SOLDIER.bot, 3);
        draft.toggle(Positions.named("underscore"), true);
        StrikeSettings after = settled(draft, new GenerationCommit.Outcome(0, 1, "transfer only"));
        assertEquals(-1, after.fillScope);
        assertTrue(after.fillTargets.isEmpty());
        assertEquals(0, GenerationDraft.requested(after));
    }

    @Test void zeroEffectRestoresEitherInput() {
        StrikeSettings free = freeAdd();
        assertEquals(StrikeStore.toJson(free), StrikeStore.toJson(settled(free, new GenerationCommit.Outcome(0, 0, "none"))));
        StrikeSettings fill = new StrikeSettings();
        fill.fillScope = 0;
        fill.fillTargets.put(1, "id:tpl");
        fill.setCount(TroopFixture.SOLDIER.bot, 2);
        StrikeSettings after = settled(fill, new GenerationCommit.Outcome(0, 0, "none"));
        assertEquals(0, after.fillScope);
        assertEquals("id:tpl", after.fillTargets.get(1));
        assertEquals(2, after.count(TroopFixture.SOLDIER.bot));
    }
}
