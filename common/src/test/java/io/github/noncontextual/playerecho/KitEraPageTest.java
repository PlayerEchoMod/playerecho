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
        var spoke = io.github.noncontextual.playerecho.army.TroopFixture.era("null", "spoke");
        var jamato = io.github.noncontextual.playerecho.army.TroopFixture.era("null", "jamato");
        var soldier = families.get("troop:null_soldier");
        var wemmbu = families.get("person:Wemmbu");
        assertEquals("troop:null_soldier.spoke", KitFamilies.ordered(soldier, KitFamilies.current("troop:null_soldier", soldier, spoke)).getFirst());
        assertEquals("troop:null_soldier.jamato", KitFamilies.ordered(soldier, KitFamilies.current("troop:null_soldier", soldier, jamato)).getFirst());
        assertEquals("troop:null_wraith.spoke", KitFamilies.current("troop:null_wraith", families.get("troop:null_wraith"), jamato));

        var order = KitFamilies.ordered(wemmbu, KitFamilies.current("person:Wemmbu", wemmbu, jamato));
        assertEquals("person:Wemmbu.kingdoms", order.getFirst());
        var rest = order.subList(1, order.size()).stream().map(KitFamilies::period).toList();
        assertEquals(rest.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList(), rest);
    }

    @Test
    void savedPreferenceForRemovedEraFallsBackToFamilyDefault() {
        var root = WorldState.root();
        var player = UUID.fromString("e0cc9926-1d68-42ac-97f4-b07dcf7d0463");
        var families = KitFamilies.catalog();
        var armyEra = io.github.noncontextual.playerecho.army.TroopFixture.era("null", "spoke");
        var previous = root.remove(KitStore.ERA_PREFERENCES);
        try {
            for (String removed : List.of("person:SargeLAW.prison", "person:Swight.diamond")) {
                String family = KitFamilies.family(removed);
                var ids = families.get(family);
                String valid = ids.stream().filter(id -> !id.equals(KitFamilies.defaultKit(family))).findFirst().orElseThrow();
                KitStore.putPreferredEra(root, player, family, valid);
                assertEquals(valid, KitFamilies.claimCurrent(family, ids, armyEra, player));
                KitStore.putPreferredEra(root, player, family, removed);
                assertFalse(ids.contains(removed));
                assertEquals(KitFamilies.defaultKit(family), KitFamilies.claimCurrent(family, ids, armyEra, player));
            }
        } finally {
            if (previous == null) root.remove(KitStore.ERA_PREFERENCES);
            else root.add(KitStore.ERA_PREFERENCES, previous);
        }
    }

    @Test
    void pagesCoverEveryEraAndClampWhenReturning() {
        var ids = java.util.stream.Stream.concat(java.util.stream.Stream.of("person:Wemmbu.kingdoms"), java.util.stream.IntStream.range(0, PanelClick.GRID + 5).mapToObj(i -> "person:Wemmbu.era" + i)).toList();
        var ordered = KitFamilies.ordered(ids, "person:Wemmbu.kingdoms");
        int per = PanelClick.GRID, pages = KitEraPage.pages(ordered.size());
        assertTrue(ordered.size() > per);
        assertEquals((ordered.size() + per - 1) / per, pages);
        var first = KitEraPage.slice(ordered, 0);
        assertEquals(per, first.size());
        assertEquals("person:Wemmbu.kingdoms", first.getFirst());
        var combined = new ArrayList<String>();
        for (int page = 0; page < pages; page++) combined.addAll(KitEraPage.slice(ordered, page));
        assertEquals(ordered, combined);
        assertEquals(first, KitEraPage.slice(ordered, -1));
        assertEquals(KitEraPage.slice(ordered, pages - 1), KitEraPage.slice(ordered, pages + 3));
        assertEquals(1, KitEraPage.pages(per));
        assertEquals(2, KitEraPage.pages(per + 1));
        assertEquals(1, KitEraPage.pages(0));
    }

    @Test
    void addingAnEraDoesNotChangeFamilyNumbers() {
        var kits = List.of(kit("troop:null_soldier.spoke"), kit("troop:null_soldier.jamato"), kit("troop:null_general.spoke"));
        var defaults = List.of(kits.getFirst(), kits.getLast());
        assertEquals(2, Kits.order(kits, Kits.Category.TROOP).size());
        assertEquals(Kits.number(defaults, 1), Kits.number(kits, 2));
        assertEquals(Kits.number(kits, 0), Kits.number(kits, 1));
        assertEquals(1, Kits.resolve(kits, "troop:null_soldier.jamato").index());
        assertEquals(0, Kits.resolve(kits, "troop " + Kits.number(kits, 0)).index());
    }

    @Test
    void templateRoundTripKeepsPinnedEraAndRejectsTheSamePersonTwice() {
        String key = "person:SargeLAW.missions";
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
