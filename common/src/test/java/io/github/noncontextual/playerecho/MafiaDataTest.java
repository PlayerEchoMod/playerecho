package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitEras;
import io.github.noncontextual.playerecho.kits.KitFill;
import io.github.noncontextual.playerecho.kits.Kits;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class MafiaDataTest {
    private static final String LEADER = "mafia:Ashswagg";
    private static final List<String> POOL_ORDER = List.of("copper", "iron", "gold", "diamond", "untrimmed");
    private static final List<String> TIERS = List.of("untrimmed", "copper", "iron", "gold", "diamond");
    private static final Set<String> ARMOUR = Set.of("netherite_helmet", "netherite_chestplate", "netherite_leggings", "netherite_boots");
    private static final Map<String, Integer> MAIN_INVISIBILITY = Map.of("untrimmed", 19, "copper", 14, "iron", 14, "gold", 4, "diamond", 10);
    private static final Map<String, Integer> ENDER_INVISIBILITY = Map.of("untrimmed", 4, "copper", 0, "iron", 0, "gold", 1, "diamond", 1);

    @Test
    void rosterAndBossUseTheAshswaggEra() {
        FactionDefs.Era era = FactionDefs.leaderKitOwner(LEADER);
        assertNotNull(era);
        assertEquals("mafia", era.faction());
        assertEquals("ashswagg", era.id());
        assertEquals(List.of(LEADER), era.leaderKits());
        assertEquals(POOL_ORDER, Arrays.stream(NullArmy.Rank.roster(era.faction())).map(r -> r.key).toList());
        assertEquals(TIERS, List.copyOf(era.roster().keySet()));
        for (int i = 0; i < POOL_ORDER.size(); i++) {
            String tier = POOL_ORDER.get(i);
            assertEquals("mafia:" + tier, era.roster().get(tier));
            var rank = NullArmy.Rank.byKey(era.faction(), tier);
            assertEquals(28 + i, Squad.pool(rank), tier);
        }
        assertEquals("无纹饰", NullArmy.Rank.byKey(era.faction(), "untrimmed").label);

        BossSummons.Spec boss = BossSummons.spec("ashswagg");
        assertNotNull(boss);
        assertFalse(boss.solo());
        assertFalse(boss.spawnLeader());
        assertEquals(era.faction(), boss.army());
        assertEquals(era.id(), boss.era());
        assertEquals(FactionDefs.DeployMode.STEALTH, FactionDefs.deployMode(era.faction()));
        assertEquals(FactionDefs.DeployMode.STEALTH, FactionDefs.deployMode("law"));
        assertEquals(FactionDefs.DeployMode.PORTAL, FactionDefs.deployMode("null"));
        assertFalse(era.has(FactionDefs.Feature.NETHER_GATE));
        assertTrue(era.has(FactionDefs.Feature.HORN));
        assertTrue(FactionDefs.deployFromTokenPanel(era.faction()));
        var troops = boss.squad().positions().stream().collect(java.util.stream.Collectors.toMap(p -> p.troop(), p -> p.count()));
        assertEquals(era.roster().keySet(), troops.keySet());
        assertEquals(Map.of("untrimmed", 4, "copper", 4, "iron", 3, "gold", 2, "diamond", 1), troops);
        assertTrue(boss.squad().positions().stream().allMatch(p -> p.aux() == null));
        assertTrue(BossSummons.spec("lettucek").spawnLeader());
    }

    @Test
    void troopKitsUseNetheriteWithEyeTrimOnlyOnTieredChestplates() {
        for (String tier : TIERS) {
            String id = "mafia:" + tier;
            var kit = Kits.factionKits().get(id);
            boolean diamond = tier.equals("diamond"), gold = tier.equals("gold");
            assertEquals("troop", kit.category());
            assertNull(kit.trimMaterial(), tier);
            var rows = kit.rows().stream().map(KitRow::new).toList();
            var armour = rows.stream().filter(row -> row.slot().startsWith("armor.")).toList();
            assertEquals(ARMOUR, armour.stream().map(KitRow::item).collect(Collectors.toSet()), tier);
            assertEquals(4, armour.size(), tier);
            for (var row : armour) assertNotNull(row.component("enchantments"), tier + " " + row.item());
            var trimmed = rows.stream().filter(row -> row.component("trim") != null).toList();
            if (tier.equals("untrimmed")) {
                assertTrue(trimmed.isEmpty(), tier);
            } else {
                assertEquals(1, trimmed.size(), tier);
                var chest = trimmed.getFirst();
                assertEquals("netherite_chestplate", chest.item(), tier);
                assertEquals("minecraft:eye", chest.component("trim").get("pattern").getAsString(), tier);
                assertEquals("minecraft:" + tier, chest.component("trim").get("material").getAsString(), tier);
            }
            assertEquals(tier.equals("untrimmed") || gold ? 6 : 7, Kits.builtinVersion(id), tier);

            var offhand = rows.stream().filter(row -> row.slot().equals("weapon.offhand")).findFirst().orElseThrow();
            assertEquals("shield", offhand.item(), tier);
            assertEquals(3, offhand.component("enchantments").get("minecraft:unbreaking").getAsInt(), tier);
            assertEquals(1, offhand.component("enchantments").get("minecraft:mending").getAsInt(), tier);
            assertEquals(1, count(rows, "shield"), tier);
            assertEquals(0, count(rows, "totem_of_undying"), tier);
            assertEquals(1, count(rows, "netherite_sword"), tier);
            assertEquals(1, count(rows, "netherite_axe"), tier);
            assertEquals(diamond ? 1 : 0, count(rows, "mace"), tier);
            assertEquals(1, count(rows, "elytra"), tier);
            assertEquals(64, count(rows, "dark_oak_log"), tier);
            assertEquals(diamond ? 0 : 64, count(rows, "cobweb"), tier);
            assertEquals(diamond ? 48 : gold ? 32 : 16, count(rows, "ender_pearl"), tier);
            assertEquals(diamond ? 128 : 64, count(rows, "golden_apple"), tier);
            assertEquals(diamond || gold ? 32 : tier.equals("iron") ? 8 : 0, count(rows, "enchanted_golden_apple"), tier);
            assertEquals(diamond || gold ? 64 : 0, count(rows, "wind_charge"), tier);
            assertEquals(diamond ? 64 : 0, count(rows, "breeze_rod"), tier);
        }
        assertEquals("leader", Kits.factionKits().get(LEADER).category());
        assertFalse(Kits.factionKits().containsKey("person:Ashswagg"));
        assertFalse(KitEras.has("person:Ashswagg"));
    }

    @Test
    void allMafiaTiersCarryAndUseLongInvisibilitySplashPotions() {
        for (String tier : TIERS) {
            var rows = Kits.factionKits().get("mafia:" + tier).rows().stream().map(KitRow::new).toList();
            var main = rows.stream().filter(row -> row.slot().startsWith("hotbar.") || row.slot().startsWith("inventory.")).toList();
            assertEquals("diamond".equals(tier) ? 28 : 30, main.size(), tier + " leaves space for the ender chest");
            assertTrue(main.size() <= KitFill.MAX_USED - 1, tier + " stays within KitFill.MAX_USED with room for ender chest");
            assertEquals(MAIN_INVISIBILITY.get(tier), countLongInvisibility(main), tier);
            assertEquals(ENDER_INVISIBILITY.get(tier), countLongInvisibility(rows.stream()
                    .filter(row -> row.slot().startsWith("enderchest.")).toList()), tier);
            var profile = UnitDraw.draw(ContentRegistry.get(), "mafia", tier, Rng.seeded(41), 41).profile();
            assertEquals(1, profile.num("invisibility.renew", -1), tier);
            assertEquals(1, profile.num("arrival.buffs", -1), tier);
        }
    }

    @Test
    void leaderKitIsIssuedAsAReusableFishingRodToken() {
        assertTrue(EquipmentFixtures.isLeaderId(LEADER));
        assertTrue(Kits.isTokenOnlyKit(LEADER));
        assertFalse(Kits.isTokenOnlyKit("law:LettuceK"));
        var token = Tokens.def("mafia");
        assertEquals("minecraft:fishing_rod", token.item());
        assertEquals("sneakUse", token.open());
        assertTrue(token.unbreakable());
        assertTrue(token.voidOnHook());
        assertFalse(token.voidOnPop());
    }

    private static int count(List<KitRow> rows, String item) {
        return rows.stream().filter(row -> row.item().equals(item)).mapToInt(KitRow::count).sum();
    }

    private static int countLongInvisibility(List<KitRow> rows) {
        return rows.stream().filter(row -> row.spec().contains("potion:\"" + KitFill.LONG_INVIS + "\"")
                && row.item().equals("splash_potion")).mapToInt(KitRow::count).sum();
    }

    private record KitRow(String slot, String spec, int count) {
        KitRow(String[] row) {
            this(row[0], row[1], Integer.parseInt(row[2]));
        }

        String item() {
            return spec.split("\\[", 2)[0].substring("minecraft:".length());
        }

        JsonObject component(String name) {
            var matcher = Pattern.compile("(?:\\[|,)minecraft:" + name + "=(\\{[^{}]*\\})").matcher(spec);
            return matcher.find() ? JsonParser.parseString(matcher.group(1)).getAsJsonObject() : null;
        }
    }

    /** mafia 既无指挥官也无士兵：领袖 kit 的预设打法不带兵种层，= mafia 阵营层 + 全局默认（design/player_layer_1213.md §4a） */
    @Test
    void leaderPresetStyleSkipsTheMissingRankLayer() {
        String profile = io.github.noncontextual.playerecho.army.EntryFixtures.preset("preset:person:Ashswagg", null, null, null, 2).profile();
        assertEquals("mafia/ashswagg/", profile);
        assertEquals(List.of("mafia", "defaults"),
                io.github.noncontextual.playerecho.army.Roster.resolved(profile).chain.stream().filter(c -> !c.contains("/eras/")).toList());
        assertNotNull(io.github.noncontextual.playerecho.brain.assign.UnitDraw.draw(ContentRegistry.get(), "mafia", null, "ashswagg", Rng.seeded(7), 7));
    }
}
