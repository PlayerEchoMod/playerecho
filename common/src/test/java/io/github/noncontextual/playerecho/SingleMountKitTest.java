package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.army.Auxiliaries;
import io.github.noncontextual.playerecho.kits.KitFiles;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** S2c §2.6–2.8, equipment source audit without the Minecraft registries. */
class SingleMountKitTest {
    record Gear(Set<String> bar, Set<String> carried) {
        boolean has(String id) { return carried.contains("minecraft:" + id); }
        boolean hotbar(String id) { return bar.contains("minecraft:" + id); }
        boolean ranged() { return has("bow") && has("arrow") || has("crossbow") && has("firework_rocket"); }
        boolean flight() { return has("elytra") && has("firework_rocket"); }
    }

    @Test
    void auditEveryMaceKitAndItsPeriods() throws Exception {
        var reg = ContentRegistry.get();
        var report = new TreeSet<String>();
        var missingTotem = new TreeSet<String>();
        var ranged = new TreeSet<String>();
        List<String> kits = Kits.allBuiltinIds();
        var families = KitFamilies.catalog();
        for (String faction : reg.factionIds()) {
            for (String period : EquipmentFixtures.eraIds(faction)) {
                var era = io.github.noncontextual.playerecho.army.TroopFixture.era(faction, period);
                for (var row : io.github.noncontextual.playerecho.army.TroopFixture.rosterOf(era).entrySet()) {
                    var rank = TroopFixture.byKey(faction, row.getKey());
                    assertNotNull(rank);
                    Set<String> variants = new TreeSet<>(List.of(row.getValue()));
                    for (String id : kits) if (io.github.noncontextual.playerecho.kits.KitIds.family(id).equals(io.github.noncontextual.playerecho.kits.KitIds.family(row.getValue()))) variants.add(id);
                    for (String id : variants) {
                        Gear gear = gear(id);
                        if (gear.hotbar("mace")) inspect(id, gear, report, missingTotem, ranged);
                        else if (gear.flight()) report.add("flight d1 " + faction + "/" + period + "/" + row.getKey() + " " + id);
                    }
                }
                for (String person : era.persons()) {
                    String id = EquipmentFixtures.personKit(era, person);
                    List<String> variants = families.get(KitFamilies.family(id));
                    assertNotNull(variants, id);
                    assertTrue(variants.contains(id), id);
                    for (String kit : variants) {
                        Gear gear = gear(kit);
                        if (gear.hotbar("mace")) inspect(kit, gear, report, missingTotem, ranged);
                        if (!gear.has("mace") && gear.flight()) report.add("flight d1 " + faction + "/" + period + "/" + person + " " + kit);
                    }
                }
            }
        }
        report.add("SpokeIsHere leader " + gear("person:SpokeIsHere.null_leader"));
        for (var spec : Auxiliaries.choices()) {
            Gear gear = gear(spec.kit());
            report.add("auxiliary " + spec.kit() + " hotbarMace=" + gear.hotbar("mace") + " totem=" + gear.has("totem_of_undying")
                    + " ranged=" + gear.ranged() + " flight=" + gear.flight());
        }
        Path log = Path.of("build/arch/s2c_kit_audit.txt");
        Files.createDirectories(log.getParent());
        Files.write(log, report, StandardCharsets.UTF_8);
        assertEquals(Set.of("troop:cinder_captain.saparata", "troop:mafia_diamond.ashswagg", "person:Mugm_.blissneth", "person:SargeLAW.missons_harder", "person:ShoeBilly_.cinder"), missingTotem);
        assertEquals(Set.of("troop:null_wraith.spoke", "troop:null_wraith.pre_null", "troop:null_wraith_spear.spoke", "troop:null_wraith_spear.pre_null"), ranged);
        assertTrue(gear("person:SpokeIsHere.null_leader").ranged());
    }

    @Test
    void kitsWithBothShieldAndTotemDefaultToTotemForTheseProfiles() {
        var reg = ContentRegistry.get();
        for (String profile : List.of("null/commander", "null/slicee", "null/wraith", "null/wraith_spear", "law/elytramacer")) {
            String[] path = profile.split("/");
            for (String era : EquipmentFixtures.eraIds(path[0])) {
                var draw = UnitDraw.draw(reg, path[0], path[1], era, Rng.seeded(8), 8);
                assertEquals("totem", draw.profile().str("offhand.default", null), profile + "/" + era);
            }
        }
    }

    private static void inspect(String id, Gear gear, Set<String> report, Set<String> missingTotem, Set<String> ranged) {
        report.add("mace profile " + id + " hotbarMace=" + gear.hotbar("mace") + " totem=" + gear.has("totem_of_undying")
                + " ranged=" + gear.ranged() + " flight=" + gear.flight());
        if (!gear.has("totem_of_undying")) missingTotem.add(id);
        if (gear.ranged()) ranged.add(id);
    }

    static Gear gear(String id) {
        var items = KitFiles.items(id).stream().filter(r -> !r.boxed() && r.id() != null).toList();
        return new Gear(items.stream().filter(r -> r.slot() < 9).map(KitFiles.Row::id).collect(Collectors.toSet()), items.stream().map(KitFiles.Row::id).collect(Collectors.toSet()));
    }
}
