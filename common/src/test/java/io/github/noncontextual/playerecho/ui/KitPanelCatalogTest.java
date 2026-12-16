package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.kits.Kits;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class KitPanelCatalogTest {
    @Test void summonPickersUseTheBotCatalog() throws Exception {
        Path ui = Path.of("common/src/main/java/io/github/noncontextual/playerecho/ui");
        String source = Files.readString(ui.resolve("StrikeCards.java"));
        String bots = Files.readString(ui.resolve("BotPanel.java"));
        assertTrue(bots.contains("PresetCatalog.catalog(viewer.getUUID(), EntryStore.BOTS)"));
        assertTrue(source.contains("BotPanel.pick(") && !source.contains("PresetCatalog.bots()"));
        assertFalse(source.contains("KitPanel.pick("));
        assertFalse(source.contains("KitPanelCatalog") || source.contains("Kits.list(")
                || source.contains("Kits.order(") || source.contains("KitFamilies.catalog()") || source.contains("KitEraPage"));
        assertTrue(Files.readString(ui.resolve("KitPanel.java")).contains("KitPanelCatalog.list(server, viewer.getUUID())"));
    }

    @Test void wraithCardsAreThreeRoleFamiliesWithTwoErasEach() {
        var wraith = KitPanelCatalog.ordered(List.of()).stream()
                .filter(entry -> entry.family().startsWith("null:wraith")).toList();
        assertEquals(3, wraith.size());
        for (var entry : wraith) {
            assertNotEquals("Wraith", entry.name());
            assertEquals(2, entry.eras().size(), entry.name());
        }
    }

    @Test void leaderKitsStayOutsidePersonFamilies() {
        var entries = KitPanelCatalog.ordered(List.of());
        var families = KitFamilies.catalog();
        assertEquals(families.size(), entries.size());
        for (var entry : entries) {
            assertEquals(families.get(entry.family()), entry.eras());
            if (KitFamilies.personFamily(entry.family()))
                assertTrue(entry.eras().stream().noneMatch(io.github.noncontextual.playerecho.kits.EquipmentFixtures::isLeaderId), entry.family());
        }
        var leader = entries.stream().filter(e -> e.family().equals(Kits.LEADER_JAMATO)).findFirst().orElseThrow();
        var person = entries.stream().filter(e -> e.family().equals("person:JamatoP")).findFirst().orElseThrow();
        assertEquals(Kits.Category.LEADER, leader.category());
        assertEquals(Kits.Category.PERSON, person.category());
        assertEquals("JamatoP · 首领", leader.name());
        assertEquals("JamatoP", person.name());
    }
}
