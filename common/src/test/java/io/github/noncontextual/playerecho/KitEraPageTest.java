package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.RosterFixtures;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.ui.KitEraPage;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.world.WorldState;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class KitEraPageTest {
    @Test
    void currentEraComesFirstAndOtherErasSortByPeriod() {
        var families = KitFamilies.catalog();
        var spoke = FactionDefs.era("null", "spoke");
        var jamato = FactionDefs.era("null", "jamato");
        var soldier = families.get("null:soldier");
        var wemmbu = families.get(Kits.WEMMBU);
        assertEquals("null:soldier", KitFamilies.ordered(soldier, KitFamilies.current("null:soldier", soldier, spoke)).getFirst());
        assertEquals("null:soldier.jamato", KitFamilies.ordered(soldier, KitFamilies.current("null:soldier", soldier, jamato)).getFirst());
        assertEquals("null:wraith", KitFamilies.current("null:wraith", families.get("null:wraith"), jamato));

        var order = KitFamilies.ordered(wemmbu, KitFamilies.current(Kits.WEMMBU, wemmbu, jamato));
        assertEquals(Kits.WEMMBU, order.getFirst());
        var rest = order.subList(1, order.size()).stream().map(KitFamilies::period).toList();
        assertEquals(rest.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList(), rest);
    }

    @Test
    void savedPreferenceForRemovedEraFallsBackToFamilyDefault() {
        var root = WorldState.root();
        var player = UUID.fromString("e0cc9926-1d68-42ac-97f4-b07dcf7d0463");
        var families = KitFamilies.catalog();
        var armyEra = FactionDefs.era("null", "spoke");
        var previous = root.remove(KitStore.ERA_PREFERENCES);
        try {
            for (String removed : List.of("person:antaggg.antagg_soldier", "person:Flowtives.flowtiveschungie")) {
                String family = KitFamilies.family(removed);
                var ids = families.get(family);
                String valid = ids.stream().filter(id -> !id.equals(family)).findFirst().orElseThrow();
                KitStore.putPreferredEra(root, player, family, valid);
                assertEquals(valid, KitFamilies.claimCurrent(family, ids, armyEra, player));
                KitStore.putPreferredEra(root, player, family, removed);
                assertFalse(ids.contains(removed));
                assertEquals(family, KitFamilies.claimCurrent(family, ids, armyEra, player));
            }
        } finally {
            if (previous == null) root.remove(KitStore.ERA_PREFERENCES);
            else root.add(KitStore.ERA_PREFERENCES, previous);
        }
    }

    @Test
    void pagesCoverEveryEraAndClampWhenReturning() {
        var ids = KitFamilies.catalog().get(Kits.WEMMBU);
        var ordered = KitFamilies.ordered(ids, Kits.WEMMBU);
        assertTrue(ordered.size() > PanelClick.LIST);
        assertEquals(2, KitEraPage.pages(ordered.size()));
        var first = KitEraPage.slice(ordered, 0);
        var second = KitEraPage.slice(ordered, 1);
        assertEquals(45, first.size());
        assertEquals(Kits.WEMMBU, first.getFirst());
        assertEquals(ordered.size() - 45, second.size());
        var combined = new ArrayList<>(first);
        combined.addAll(second);
        assertEquals(ordered, combined);
        assertEquals(first, KitEraPage.slice(ordered, -1));
        assertEquals(second, KitEraPage.slice(ordered, 5));
        assertEquals(1, KitEraPage.pages(45));
        assertEquals(2, KitEraPage.pages(46));
        assertEquals(1, KitEraPage.pages(0));
    }

    @Test
    void addingAnEraDoesNotChangeFamilyNumbers() {
        var kits = List.of(kit("null:soldier"), kit("null:soldier.jamato"), kit("null:general"));
        var defaults = List.of(kits.getFirst(), kits.getLast());
        assertEquals(2, Kits.order(kits, Kits.Category.TROOP).size());
        assertEquals(Kits.number(defaults, 1), Kits.number(kits, 2));
        assertEquals(Kits.number(kits, 0), Kits.number(kits, 1));
        assertEquals(1, Kits.resolve(kits, "null:soldier.jamato").index());
        assertEquals(0, Kits.resolve(kits, "troop " + Kits.number(kits, 0)).index());
    }

    @Test
    void templateRoundTripKeepsPinnedEraAndRejectsTheSamePersonTwice() {
        String key = "person:SargeLAW.sargelawmissions";
        var row = Positions.named("SargeLAW").choose("preset:" + key);
        var template = new SquadTemplates.Template("pinned", List.of(row));
        assertEquals(template, RosterFixtures.of(template.json()));
        assertEquals("preset:" + key, template.account("SargeLAW").value().bot());
        assertNotNull(SquadTemplates.check(new SquadTemplates.Template("pinned", List.of(Positions.named("SargeLAW"), row)), "law"));
    }

    private static Kits.Kit kit(String key) {
        return new Kits.Kit(Kits.builtinName(key), List.of(), null, key, null, false);
    }
}
