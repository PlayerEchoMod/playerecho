package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import com.google.gson.JsonObject;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GenerationPersonsTest {
    private static final UUID PLAYER = new UUID(17, 29);

    @Test void templatesCountMembersEvenWithoutLooseRows() {
        var draft = new StrikeSettings();
        draft.selectTemplate("group", true);
        assertEquals(41, GenerationDraft.requested(draft, LeaderArmy.nullEra(), id -> 41));
        draft.setCount(NullArmy.Rank.SOLDIER, 2);
        assertEquals(43, GenerationDraft.requested(draft, LeaderArmy.nullEra(), id -> 41));
    }

    @Test void underscoreHasItsOwnRequestedSlotAndSurvivesDiskRoundtrip() {
        StrikeSettings draft = new StrikeSettings();
        draft.setCount(NullArmy.Rank.SOLDIER, 2);
        draft.toggle(Positions.named("underscore"), true);
        assertTrue((draft.quantity("underscore") > 0));
        assertFalse((draft.quantity("slicee") > 0));
        assertEquals(3, GenerationDraft.requested(draft, LeaderArmy.nullEra()));
        JsonObject root = new JsonObject();
        StrikeStore.write(root, PLAYER, ContentRegistry.NULL, draft);
        StrikeSettings loaded = StrikeStore.read(root, PLAYER, ContentRegistry.NULL);
        assertTrue((loaded.quantity("underscore") > 0));
        assertFalse((loaded.quantity("slicee") > 0));
        assertEquals(3, GenerationDraft.requested(loaded, LeaderArmy.nullEra()));
        loaded.toggle(Positions.named("slicee"), true);
        assertEquals(4, GenerationDraft.requested(loaded, LeaderArmy.nullEra()));
    }

    @Test void eachPersonConsumesOnlyItsOwnIndependentTemplateBudget() {
        StrikeSettings draft = new StrikeSettings();
        draft.toggle(Positions.named("slicee"), true);
        draft.toggle(Positions.named("underscore"), true);
        Set<String> budget = new java.util.LinkedHashSet<>(draft.positions.stream().map(p -> p.aux()).toList());
        assertEquals(Set.of("slicee", "underscore"), budget);
        assertTrue(budget.remove("underscore"));
        assertFalse(budget.remove("underscore"), "repeated template occurrences may only spawn the unique person once");
        assertTrue(budget.contains("slicee"), "an underscore template must not consume the slicee allocation");
        assertEquals(1, draft.quantity("underscore"));
        assertTrue(budget.remove("slicee"));
        assertTrue(budget.isEmpty());
    }

    @Test void generationConsumptionClearsBothPeopleAndCanRestoreBothOnNoEffect() {
        StrikeSettings selected = new StrikeSettings();
        selected.toggle(Positions.named("slicee"), true); selected.toggle(Positions.named("underscore"), true);
        selected.setCount(NullArmy.Rank.SOLDIER, 5);
        StrikeSettings consumed = StrikeStore.fromJson(StrikeStore.toJson(selected));
        consumed.clearGeneration();
        assertFalse((consumed.quantity("slicee") > 0));
        assertFalse((consumed.quantity("underscore") > 0));
        assertEquals(0, GenerationDraft.requested(consumed, LeaderArmy.nullEra()));
        consumed.copyGenerationFrom(selected);
        assertTrue((consumed.quantity("slicee") > 0));
        assertTrue((consumed.quantity("underscore") > 0));
        assertEquals(7, GenerationDraft.requested(consumed, LeaderArmy.nullEra()));
        selected.toggle(Positions.named("slicee"), false);
        assertTrue((selected.quantity("underscore") > 0), "changing one toggle must not clear the other role");
    }

    @Test void savingTheNewFieldPreservesUnrecognizedSaveExtensions() {
        JsonObject root = new JsonObject(), saved = new JsonObject(), extension = new JsonObject(), all = new JsonObject();
        extension.addProperty("future", 42);saved.add("extension", extension);
        all.add(PLAYER.toString(), saved);root.add(StrikeStore.KEY, all);
        StrikeSettings draft = StrikeStore.read(root, PLAYER, ContentRegistry.NULL);draft.toggle(Positions.named("underscore"), true);
        assertTrue(StrikeStore.write(root, PLAYER, ContentRegistry.NULL, draft));
        JsonObject back = root.getAsJsonObject(StrikeStore.KEY).getAsJsonObject(PLAYER.toString());
        assertEquals(extension, back.getAsJsonObject("extension"));
        assertEquals(draft.positions, StrikeStore.fromJson(back).positions);
        assertFalse(StrikeStore.write(root, PLAYER, ContentRegistry.NULL, draft), "saving the unchanged selection must remain idempotent");
    }

    @Test void unknownPersonsAreNotSilentlyMappedToSlicee() {
        StrikeSettings draft = new StrikeSettings();
        assertThrows(IllegalArgumentException.class, () -> Positions.named("future_person"));
        draft.toggle(Positions.named("slicee").choose("preset:future_person"), true);
        assertNotNull(Positions.check(draft.positions, LeaderArmy.nullEra(), null, new java.util.HashSet<>()));
    }
}
