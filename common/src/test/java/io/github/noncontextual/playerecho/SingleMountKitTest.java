package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.army.Auxiliaries;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitEras;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.kits.KitFill;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** S2c §2.6–2.8, equipment source audit without the Minecraft registries. */
class SingleMountKitTest {
    private static final String IMPORTED_UNDERSCORE = KitFill.UNDERSCORE + "._________";

    record Sources(JsonObject factions, JsonObject nullKits, JsonObject bosses, JsonObject characters) {}

    record Gear(Set<String> bar, Set<String> carried) {
        boolean has(String id) { return carried.contains("minecraft:" + id); }
        boolean hotbar(String id) { return bar.contains("minecraft:" + id); }
        boolean ranged() { return has("bow") && has("arrow") || has("crossbow") && has("firework_rocket"); }
        boolean flight() { return has("elytra") && has("firework_rocket"); }
    }

    @Test
    void auditEveryMaceKitAndItsPeriods() throws Exception {
        var sources = new Sources(read("faction_kits.json").getAsJsonObject("kits"), read("kit_null.json").getAsJsonObject("kits"),
                read("boss_kits.json"), read("lawfight_characters.json"));
        var reg = ContentRegistry.get();
        var report = new TreeSet<String>();
        var missingTotem = new TreeSet<String>();
        var ranged = new TreeSet<String>();
        List<String> kits = Kits.allBuiltinIds();
        var families = KitFamilies.catalog();
        for (String faction : reg.factionIds()) {
            for (String period : EquipmentFixtures.eraIds(faction)) {
                var era = FactionDefs.era(faction, period);
                for (var row : era.roster().entrySet()) {
                    var rank = NullArmy.Rank.byKey(faction, row.getKey());
                    assertNotNull(rank);
                    Set<String> variants = new TreeSet<>(List.of(row.getValue()));
                    for (String id : kits) if (id.startsWith(row.getValue() + ".")) variants.add(id);
                    for (String id : variants) {
                        Gear gear = gear(id, sources);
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
                        Gear gear = gear(kit, sources);
                        if (gear.hotbar("mace")) inspect(kit, gear, report, missingTotem, ranged);
                        if (!gear.has("mace") && gear.flight()) report.add("flight d1 " + faction + "/" + period + "/" + person + " " + kit);
                    }
                }
            }
        }
        report.add("SpokeIsHere leader " + gear("null:SpokeIsHere", sources));
        for (var spec : Auxiliaries.choices()) {
            Gear gear = gear(spec.kit(), sources);
            report.add("auxiliary " + spec.kit() + " hotbarMace=" + gear.hotbar("mace") + " totem=" + gear.has("totem_of_undying")
                    + " ranged=" + gear.ranged() + " flight=" + gear.flight());
        }
        Path log = Path.of("build/arch/s2c_kit_audit.txt");
        Files.createDirectories(log.getParent());
        Files.write(log, report, StandardCharsets.UTF_8);
        assertEquals(Set.of("cinder:captain", "mafia:diamond", "person:Mugm_.mugmblissneth", "person:SargeLAW.sargelawmissons_harder", "person:ShoeBilly_"), missingTotem);
        assertEquals(Set.of("null:wraith", "null:wraith.pre_null", "null:wraith_spear", "null:wraith_spear.pre_null"), ranged);
        assertTrue(gear("null:SpokeIsHere", sources).ranged());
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

    static Gear gear(String id, Sources sources) throws Exception {
        if (KitFill.UNDERSCORE.equals(id)) {
            var items = KitFillTest.kit(new KitFillTest.Ops(), id);
            var bar = items.subList(0, 9).stream().filter(item -> item.count() > 0).map(KitFillTest.Tok::item).collect(Collectors.toSet());
            var carried = items.stream().filter(item -> item.count() > 0).map(KitFillTest.Tok::item).collect(Collectors.toSet());
            return new Gear(bar, carried);
        }
        var bar = new HashSet<String>();
        var carried = new HashSet<String>();
        var era = KitEras.era(id);
        JsonArray items = sources.bosses().has(id) ? sources.bosses().getAsJsonObject(id).getAsJsonArray("items")
                : era != null ? era.items() : sources.nullKits().getAsJsonArray(id);
        if (items != null) {
            for (int i = 0; i < items.size(); i++) {
                if (!(items.get(i) instanceof JsonObject item) || !item.has("id")) continue;
                String itemId = item.get("id").getAsString();
                carried.add(itemId);
                if (i < 9) bar.add(itemId);
            }
        } else {
            var kit = sources.factions().getAsJsonObject(id);
            if (kit != null && kit.has("rowsFrom")) kit = sources.factions().getAsJsonObject(kit.get("rowsFrom").getAsString());
            JsonArray rows = kit == null ? sources.characters().getAsJsonArray(Kits.characterName(id)) : kit.getAsJsonArray("rows");
            assertNotNull(rows, id);
            for (var row : rows) {
                var triple = row.getAsJsonArray();
                String slot = triple.get(0).getAsString();
                if (slot.startsWith("enderchest.")) continue;
                String item = triple.get(1).getAsString().split("\\[", 2)[0];
                carried.add(item);
                if (slot.startsWith("hotbar.") || slot.matches("container\\.[0-8]")) bar.add(item);
            }
        }
        if (id.equals(IMPORTED_UNDERSCORE)) {
            // Kits.imported adds the two flight tools used by the person summon.
            carried.addAll(Set.of("minecraft:elytra", "minecraft:firework_rocket"));
        }
        return new Gear(bar, carried);
    }

    static JsonObject read(String name) throws Exception {
        try (var in = SingleMountKitTest.class.getResourceAsStream("/fakesoldiers/" + name)) {
            assertNotNull(in, name);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
