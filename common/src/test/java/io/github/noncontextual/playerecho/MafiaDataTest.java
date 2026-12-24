package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitFiles;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class MafiaDataTest {
    private static final String LEADER = "person:Ashswagg.mafia_leader";
    private static final List<String> POOL_ORDER = List.of("copper", "iron", "gold", "diamond", "untrimmed");
    private static final List<String> TIERS = List.of("untrimmed", "copper", "iron", "gold", "diamond");
    private static final Set<String> ARMOUR = Set.of("netherite_helmet", "netherite_chestplate", "netherite_leggings", "netherite_boots");
    private static final Map<String, Integer> MAIN_INVISIBILITY = Map.of("untrimmed", 19, "copper", 14, "iron", 14, "gold", 4, "diamond", 10);
    private static final Map<String, Integer> ENDER_INVISIBILITY = Map.of("untrimmed", 4, "copper", 0, "iron", 0, "gold", 1, "diamond", 1);

    @Test
    void rosterAndBossUseTheAshswaggEra() {
        FactionDefs.Leader era = FactionDefs.leaderKitOwner(LEADER);
        assertNotNull(era);
        assertEquals("mafia", era.faction());
        assertEquals("ashswagg", era.id());
        assertEquals(List.of(LEADER), era.leaderKits());
        assertEquals(POOL_ORDER, Arrays.stream(TroopFixture.roster(era.faction())).map(r -> r.key).toList());
        assertEquals(TIERS, List.copyOf(io.github.noncontextual.playerecho.army.TroopFixture.rosterOf(era).keySet()));
        for (int i = 0; i < POOL_ORDER.size(); i++) {
            String tier = POOL_ORDER.get(i);
            assertEquals("troop:mafia_" + tier + ".ashswagg", io.github.noncontextual.playerecho.army.TroopFixture.rosterOf(era).get(tier));
            var rank = TroopFixture.byKey(era.faction(), tier);
            assertEquals(28 + i, TroopFixture.pool(rank), tier);
        }
        assertEquals("黑手党 无纹饰", TroopFixture.byKey(era.faction(), "untrimmed").label);

        BossSummons.Spec boss = BossSummons.spec("ashswagg");
        assertNotNull(boss);
        assertFalse(boss.spawnLeader());
        assertEquals(era.faction(), boss.army());
        assertEquals(era.id(), boss.preset());
        assertEquals(FactionDefs.DeployMode.STEALTH, FactionDefs.deployMode(era.faction()));
        assertEquals(FactionDefs.DeployMode.STEALTH, FactionDefs.deployMode("law"));
        assertEquals(FactionDefs.DeployMode.PORTAL, FactionDefs.deployMode("null"));
        assertFalse(io.github.noncontextual.playerecho.kits.Abilities.token(era).allows(io.github.noncontextual.playerecho.kits.Abilities.NETHER_GATE));
        assertTrue(io.github.noncontextual.playerecho.kits.Abilities.token(era).allows(io.github.noncontextual.playerecho.kits.Abilities.HORN));
        assertTrue(FactionDefs.deployFromTokenPanel(era.faction()));
        var troops = boss.squad().positions().stream().collect(java.util.stream.Collectors.toMap(p -> io.github.noncontextual.playerecho.army.TroopFixture.key(p), p -> p.count()));
        assertEquals(io.github.noncontextual.playerecho.army.TroopFixture.rosterOf(era).keySet(), troops.keySet());
        assertEquals(Map.of("untrimmed", 14, "copper", 12, "iron", 10, "gold", 6, "diamond", 2), troops);
        assertTrue(boss.squad().positions().stream().allMatch(p -> p.aux() == null));
        assertTrue(BossSummons.spec("lettucek").spawnLeader());
    }

    @Test
    void troopKitsUseNetheriteWithEyeTrimOnlyOnTieredChestplates() {
        for (String tier : TIERS) {
            String id = "troop:mafia_" + tier + ".ashswagg";
            boolean diamond = tier.equals("diamond"), gold = tier.equals("gold");
            assertEquals(Kits.Category.TROOP, Kits.builtinLabel(id).category());
            var rows = KitFiles.items(id);
            var armour = rows.stream().filter(row -> row.slot() >= 36 && row.slot() < 40).toList();
            assertEquals(ARMOUR, armour.stream().map(MafiaDataTest::item).collect(Collectors.toSet()), tier);
            assertEquals(4, armour.size(), tier);
            for (var row : armour) assertNotNull(row.component("enchantments"), tier + " " + item(row));
            var trimmed = rows.stream().filter(row -> row.component("trim") != null).toList();
            if (tier.equals("untrimmed")) {
                assertTrue(trimmed.isEmpty(), tier);
            } else {
                assertEquals(1, trimmed.size(), tier);
                var chest = trimmed.getFirst();
                assertEquals("netherite_chestplate", item(chest), tier);
                assertEquals("minecraft:eye", chest.component("trim").get("pattern").getAsString(), tier);
                assertEquals("minecraft:" + tier, chest.component("trim").get("material").getAsString(), tier);
            }
            assertEquals(tier.equals("untrimmed") || gold ? 7 : 8, Kits.builtinVersion(id), tier);

            var offhand = rows.stream().filter(row -> row.slot() == 40).findFirst().orElseThrow();
            assertEquals("shield", item(offhand), tier);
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
        assertEquals("leader", io.github.noncontextual.playerecho.kits.KitFiles.ids().contains(LEADER) ? Kits.builtinLabel(LEADER).category().name().toLowerCase(java.util.Locale.ROOT) : null);
        assertEquals(List.of(LEADER), Kits.allBuiltinIds().stream().filter(id -> id.startsWith("person:Ashswagg.")).toList());
    }

    @Test
    void allMafiaTiersCarryAndUseLongInvisibilitySplashPotions() {
        for (String tier : TIERS) {
            String id = "troop:mafia_" + tier + ".ashswagg";
            var main = KitFiles.main(id);
            assertTrue(main.size() <= 36 - io.github.noncontextual.playerecho.brain.core.Snapshot.InventoryView.RESERVE, tier + " leaves the free slot");
            assertEquals(MAIN_INVISIBILITY.get(tier), countLongInvisibility(main), tier);
            assertEquals(ENDER_INVISIBILITY.get(tier), countLongInvisibility(KitFiles.ender(id)), tier);
            var profile = UnitDraw.draw(ContentRegistry.get(), "mafia", tier, Rng.seeded(41), 41).profile();
            assertEquals(1, profile.num("invisibility.renew", -1), tier);
            assertEquals(1, profile.num("arrival.buffs", -1), tier);
        }
    }

    @Test
    void leaderKitIsIssuedAsAReusableFishingRodToken() {
        assertTrue(EquipmentFixtures.isLeaderId(LEADER));
        assertTrue(KitIssue.isTokenOnlyKit(LEADER));
        assertFalse(KitIssue.isTokenOnlyKit("person:LettuceK.law_leader"));
        var token = Tokens.def("mafia");
        assertEquals("minecraft:fishing_rod", token.item());
        assertEquals("sneakUse", token.open());
        assertTrue(token.unbreakable());
        assertTrue(token.voidOnHook());
        assertFalse(token.voidOnPop());
    }

    private static String item(KitFiles.Row row) {
        return row.id().substring("minecraft:".length());
    }

    private static int count(List<KitFiles.Row> rows, String item) {
        return rows.stream().filter(row -> row.is(item)).mapToInt(KitFiles.Row::count).sum();
    }

    private static int countLongInvisibility(List<KitFiles.Row> rows) {
        return rows.stream().filter(row -> row.is("splash_potion") && "minecraft:long_invisibility".equals(row.potion())).mapToInt(KitFiles.Row::count).sum();
    }

    /** mafia 既无指挥官也无士兵：领袖 kit 的预设打法不带兵种层，= mafia 阵营层 + 全局默认（design/player_layer_1213.md §4a；ontology §8 第 1 步后是打法自带的一层） */
    @Test
    void leaderPresetStyleSkipsTheMissingRankLayer() {
        String profile = io.github.noncontextual.playerecho.army.EntryFixtures.preset("preset:person:Ashswagg.mafia_leader", null, null, null, 2).profile();
        assertEquals("preset:person:Ashswagg", profile);
        var own = io.github.noncontextual.playerecho.army.PresetCatalog.profile(profile);
        assertEquals(List.of(profile, "defaults"), own.chain);
        assertEquals(ContentRegistry.get().unit("mafia", null, "ashswagg").habitTree(), own.habitTree());
        assertNotNull(io.github.noncontextual.playerecho.brain.assign.UnitDraw.draw(ContentRegistry.get(), "mafia", null, "ashswagg", Rng.seeded(7), 7));
    }
}
