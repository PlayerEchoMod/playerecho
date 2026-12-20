package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.Auxiliaries;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIcons;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class AuxiliarySquadsTest {
    @Test void namedSlotsMatchTheSavedSlotSnapshot() throws Exception {
        try (var in = getClass().getResourceAsStream("/fakesoldiers/named_squad_slots.tsv")) {
            assertNotNull(in);
            List<String> rows = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().skip(1).toList();
            assertEquals(122, rows.size());
            for (String row : rows) {
                String[] fields = row.split("\t");
                if ("-".equals(fields[1])) {
                    assertNull(Squad.auxiliaryAccount(Integer.parseInt(fields[0])), row);
                    continue;
                }
                String[] ref = fields[1].split(":", 2);
                int slot = ref[0].equals("aux") ? Squad.accountSlot(ref[1]) : Squad.personPool(ref[1]);
                assertEquals(Integer.parseInt(fields[0]), slot, fields[1]);
            }
        }
        assertEquals(28, Squad.POOL_BASE);
        assertEquals(48, Squad.AUXILIARIES);
    }

    @Test void everyAuxiliaryUsesOneUniqueSlot() {
        var data = Kits.auxiliarySquads();
        assertEquals(159, Squad.COUNT);
        assertEquals(82, Squad.COUNT - 77);
        data.forEach((family, slot) -> assertEquals(KitIcons.personName(family), Squad.auxiliaryAccount(slot), family));
        assertNull(Squad.auxiliaryAccount(145));

        var accountsBySlot = new HashMap<Integer, String>();
        for (UnitSpec spec : Auxiliaries.choices()) {
            String normalized = spec.name().toLowerCase(Locale.ROOT);
            int slot = Squad.auxiliaryPool(normalized);
            assertEquals(spec.name(), Squad.auxiliaryAccount(slot), spec.kit());
            assertEquals(slot, Squad.poolOf(LeaderArmy.ROOT_KEYED, "0aux:" + normalized), spec.kit());
            String previous = accountsBySlot.putIfAbsent(slot, normalized);
            assertTrue(previous == null || previous.equals(normalized), spec.kit());
        }
        assertEquals(62, accountsBySlot.size());
    }

    @Test void generationPresetAndArmySaveRoundTripOldAndNewAuxiliaries() {
        var settings = new StrikeSettings();
        String oldRef = "aux:preset:person:Leow0ok.law_war", newRef = "aux:preset:person:ApexPoint.bat";
        // 旧存档的外援旧 Bot 键（preset:person:Leow0ok）由 migrate 在读档时换掉（MigrationFixturesTest），这里只走现行键
        for (String id : List.of(oldRef, newRef)) settings.toggle(io.github.noncontextual.playerecho.army.Positions.auxiliary(id.substring(4)), true);
        var original = Auxiliaries.selected(settings);
        assertEquals(List.of(oldRef, newRef), original.stream().map(spec -> spec.placement().account()).toList());

        LeaderArmy army = LeaderArmy.nul();
        try {
            army.join("leow0ok", 57);
            army.join("apexpoint", 77);
            var saved = new JsonObject();
            saved.add("army", army.file.json());
            saved.add("preset", StrikeStore.generationJson(settings));
            var loaded = JsonParser.parseString(saved.toString()).getAsJsonObject();
            army.file.read(loaded.getAsJsonObject("army"));
            var restored = Auxiliaries.selected(StrikeStore.fromJson(loaded.getAsJsonObject("preset")));
            assertEquals(original, restored);
            assertEquals(57, army.squadOf("leow0ok"));
            assertEquals(77, army.squadOf("apexpoint"));
            for (UnitSpec spec : restored)
                assertEquals(Squad.auxiliaryPool(spec.name()), army.squadOf(spec.name().toLowerCase(Locale.ROOT)), spec.kit());
        } finally {
            LeaderArmy.clearAll();
        }
    }
}
