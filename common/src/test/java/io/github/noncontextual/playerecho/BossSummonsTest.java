package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.boss.BossFixtures;
import io.github.noncontextual.playerecho.ui.SpecialItemsCatalog;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.boss.SummonRequests;
import io.github.noncontextual.playerecho.boss.FactionTemplateLoader;
import io.github.noncontextual.playerecho.boss.JamatoBoss;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.deploy.BossGatePresets;
import io.github.noncontextual.playerecho.deploy.StrikeLayouts;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class BossSummonsTest {
    @Test
    void devPresetsUseTheSummonListAndResolveTheWholeRoster() {
        var presets = FactionTemplateLoader.builtins();
        assertEquals(6, presets.size(), "Wemmbu / FlameFrags are standalone Bots now (protocols_1217 §7)");
        var kinds = SummonRequests.presetKinds().stream().map(JamatoBoss.Summonable::id).sorted().toList();
        assertEquals(presets.stream().map(t -> t.id()).sorted().toList(), kinds.stream().filter(id -> !id.startsWith("preset:")).toList());
        assertEquals(List.of("preset:person:FlameFrags.law_war", "preset:person:Wemmbu.kingdoms"), kinds.stream().filter(id -> id.startsWith("preset:")).toList());
        for (var template : presets) for (var squad : template.squads()) {
            assertTrue(template.size() > 0, template.name());
            assertNull(io.github.noncontextual.playerecho.army.Positions.check(squad.positions(), null, new java.util.HashSet<>()));
        }
        var spoke = FactionTemplateLoader.builtin("spokeishere");
        assertEquals(39, spoke.size());
        var def = BossSummons.spec(spoke.id());
        assertEquals(7, BossFixtures.reserveCap(def), "首批待命 = min(30 − 14, ⌈1.5 × 14⌉ − 14)（ontology §9.4），其余 9 名留在剩余数里");
        assertEquals(14, def.squad().positions().stream().filter(p -> "soldier".equals(io.github.noncontextual.playerecho.army.TroopFixture.key(p)) && !p.reserveOnly()).findFirst().orElseThrow().field());
    }

    @Test
    void loadsAllFiveSummonSpecsAndAliases() {
        BossSummons.Spec clown = BossSummons.spec("clownpierce");
        assertNotNull(clown);
        assertEquals("ClownPierce", clown.name());
        assertEquals("nether", clown.army());
        assertEquals("clownpierce", clown.preset());
        assertEquals("pairs", clown.deploy());
        assertEquals(8, BossFixtures.reserveCap(clown), "min(32 − 16, ⌈1.5 × 16⌉ − 16)");
        assertFalse(clown.recipes().contains("gate.raid"));
        assertEquals(io.github.noncontextual.playerecho.deploy.GateSkills.Deploy.PAIRS, io.github.noncontextual.playerecho.boss.GateSkillRunner.config("nether").deploy());
        assertEquals(12, io.github.noncontextual.playerecho.boss.GateSkillRunner.config("nether").gates());
        assertTrue(clown.recipes().contains("tntMinecart"));
        assertEquals(360 * 4, clown.abilityCooldown());

        BossSummons.Spec law = BossSummons.spec("lettucek");
        assertNotNull(law);
        assertEquals("LettuceK", law.name());
        assertEquals("law", law.army());
        assertEquals("horn", BossFixtures.entranceMode(law));
        assertEquals(32, BossFixtures.reserveCap(law), "没有补兵门技能也按 §9.4 首批：m1 7 + m12 25");
        assertTrue(law.recipes().contains("hornRaid"));
        // P-117：Boss 模板首领在 law:LettuceK 之上 10、12 两格各一个普通图腾；玩家拿这套 kit 组的自定义阵营不带
        assertEquals("person:LettuceK.law_leader", io.github.noncontextual.playerecho.army.EntryFixtures.preset(law.squad().commander().value().bot(), null, null, null, 2).kit());
        assertEquals(java.util.Set.of("10", "12"), law.squad().commander().value().lead().addItems().keySet());
        for (var e : law.squad().commander().value().lead().addItems().entrySet())
            assertEquals("minecraft:totem_of_undying", e.getValue().getAsJsonObject().get("id").getAsString(), e.getKey());
        assertNull(io.github.noncontextual.playerecho.army.EntryFixtures.preset("preset:person:LettuceK.law_leader", null, null, null, 2).addItems());

        BossSummons.Spec spoke = BossSummons.spec("spokeishere");
        assertNotNull(spoke);
        assertEquals("SpokeIsHere", spoke.name());
        assertEquals("null", spoke.army());
        assertEquals("spokeishere", spoke.preset());
        assertEquals(7, BossFixtures.reserveCap(spoke));
        assertFalse(spoke.recipes().contains("antiMaceGate"), "防空门是门技能，不是配方（ontology §9.2）");
        assertTrue(spoke.recipes().contains("mobOrbital"));
        assertTrue(spoke.recipes().contains("tntMinecart"));
        assertTrue(spoke.recipes().contains("witherCannon"));
        assertEquals(400 * 4, spoke.abilityCooldown());

        // protocols_1217 §7：Wemmbu / FlameFrags 改为独立 Bot，/pecho summon 的名字留作别名（KitIds.summonBot）
        assertNull(BossSummons.spec("wemmbu"));
        assertEquals("preset:person:Wemmbu.kingdoms", io.github.noncontextual.playerecho.kits.KitIds.summonBot("Wemmbu"));
        assertEquals("preset:person:FlameFrags.law_war", io.github.noncontextual.playerecho.kits.KitIds.summonBot("flame"));
        var wemmbuBot = io.github.noncontextual.playerecho.army.EntryFixtures.preset(io.github.noncontextual.playerecho.kits.KitIds.summonBot("Wemmbu"), null, null, null, 2);
        assertNotNull(JamatoBoss.resolve("FlameFrags"));
        assertEquals("preset:person:FlameFrags.law_war", JamatoBoss.resolve("flame").id());

        BossSummons.Spec saps = BossSummons.spec("saparata");
        assertNotNull(saps);
        assertEquals("Saparata", saps.name());
        assertEquals("cinder", saps.army());
        assertEquals("saparata", saps.preset());
        assertEquals(io.github.noncontextual.playerecho.boss.FactionTemplate.Mode.INSTANT, saps.squad().arrival(saps.squad().commander()).mode());
        assertEquals(io.github.noncontextual.playerecho.boss.FactionTemplate.Mode.AIRDROP, saps.squad().entrance().mode());
        assertEquals(8, BossFixtures.reserveCap(saps), "min(32 − 16, ⌈1.5 × 16⌉ − 16)");
        assertTrue(saps.squad().positions().stream().anyMatch(p -> "ShoeBilly_".equals(p.aux())));
        assertTrue(saps.recipes().contains("hornRaid"));
        assertTrue(saps.recipes().contains("hornReinforce"));

        FactionDefs.HornDef callHorn = FactionDefs.horn("cinder");
        assertEquals("call", callHorn.variant());
        assertEquals("minecraft:call_goat_horn", callHorn.instrument());
        assertTrue(callHorn.airdrop());
        assertEquals(32, callHorn.dropHeight());
        assertEquals(260, callHorn.slowFallTicks());
        assertTrue(callHorn.auto());
        assertFalse(callHorn.call());

        Map<String, String> bosses = Map.of(
                "ClownPierce", "clownpierce",
                "LettuceK", "lettucek",
                "SpokeIsHere", "spokeishere",
                "Saparata", "saparata"
        );
        assertEquals("lettucek", BossSummons.resolveAlias("Law", bosses));
        assertEquals("spokeishere", BossSummons.resolveAlias("Spoke", bosses));
        assertEquals("clownpierce", BossSummons.resolveAlias("Clown", bosses));
        assertEquals("saparata", BossSummons.resolveAlias("Saps", bosses));
        assertEquals("saparata", BossSummons.resolveAlias("Cinder", bosses));

        // 回归：BossSummons.jamato 为 null 时（如 Spoke/Clown/Law/Saparata 召唤中），locks / hostileArmy 绝不抛 NPE
        assertFalse(BossSummons.locks(LeaderArmy.nul(), java.util.UUID.randomUUID()));
        assertFalse(JamatoBoss.hostileArmy(LeaderArmy.nul(), "law"));

        // Spoke 不俯冲加速、不陡拉、升空后不补烟花；烟花锤不是他的强项（熟练度不加），NULL 指挥官更弱 2 级
        var spokeBot = io.github.noncontextual.playerecho.army.EntryFixtures.preset(spoke.squad().commander().value().bot(), null, null, null, 2);
        assertEquals(0.0, ((Number) spokeBot.habits().get("dive.boost.use")).doubleValue());
        assertEquals(0.0, ((Number) spokeBot.habits().get("elytra.steepScale")).doubleValue());
        assertEquals(0.0, ((Number) spokeBot.habits().get("firework.afterLift")).doubleValue());
        assertEquals(2.5, spokeBot.habits().get("tier.firework"));
        assertEquals(2, io.github.noncontextual.playerecho.army.PresetCatalog.proficiencies().get("preset:troop:null_commander.spoke").skills().get("firework"));
        spokeFireworkIsBase(spoke);
        assertTrue(((Number) spokeBot.habits().get("style.crossbow")).doubleValue() > 2);

        // Wemmbu 烟花直拉/俯冲最大化，高空致密锤偏好，风弹偏好小
        assertEquals(3.0, ((Number) wemmbuBot.habits().get("tier.firework")).doubleValue());
        assertEquals(1.0, ((Number) wemmbuBot.habits().get("dive.boost.use")).doubleValue());
        assertEquals(2.0, ((Number) wemmbuBot.habits().get("elytra.steepScale")).doubleValue());
        assertEquals(1.0, ((Number) wemmbuBot.habits().get("densityHighFall.use")).doubleValue());
        assertTrue(((Number) wemmbuBot.habits().get("mace.opener.elytra")).doubleValue() > 0.8);
        assertTrue(((Number) wemmbuBot.habits().get("mace.opener.windJump")).doubleValue() < 0.1);
    }

    @Test
    void gateBossesHaveNineSituationalPortalPresets() {
        for (String boss : new String[]{"jamatop", "spokeishere", "clownpierce"}) {
            var all = BossGatePresets.all(boss);
            assertEquals(9, all.size(), boss + " should have 9 portal presets");
            for (int i = 0; i < 9; i++) {
                assertEquals(i + 1, all.get(i).kind().slot);
                StrikeSettings s = all.get(i).toSettings();
                assertTrue(s.shape >= 0 && s.shape < StrikeLayouts.SHAPES.length);
                assertTrue(s.gates >= 1 && s.layers >= 1);
            }
            assertEquals(BossGatePresets.Kind.TIGHT_BURST, BossGatePresets.pickReinforce(boss, 10, 1).kind());
            assertEquals(BossGatePresets.Kind.DOUBLE_SIEGE, BossGatePresets.pickReinforce(boss, 24, 3).kind());
            assertEquals(BossGatePresets.Kind.REAR_REINFORCE, BossGatePresets.pickReinforce(boss, 24, 1).kind());
            assertEquals(BossGatePresets.Kind.AERIAL_PURSUIT, BossGatePresets.pickRaid(boss, true, 1).kind());
            assertEquals(BossGatePresets.Kind.DOUBLE_SIEGE, BossGatePresets.pickRaid(boss, false, 2).kind());
            assertEquals(BossGatePresets.Kind.SPIRAL_AMBUSH, BossGatePresets.pickRaid(boss, false, 1).kind());
            assertEquals(BossGatePresets.Kind.AERIAL_PURSUIT, BossGatePresets.pickEntranceBatch(boss, true, 1).kind());
            assertEquals(BossGatePresets.Kind.DOUBLE_SIEGE, BossGatePresets.pickEntranceBatch(boss, false, 2).kind());
            assertEquals(BossGatePresets.Kind.SURROUND_RING, BossGatePresets.pickEntranceBatch(boss, false, 1).kind());
        }
        assertEquals(StrikeSettings.Deploy.PAIRS, BossGatePresets.of("clownpierce", BossGatePresets.Kind.SURROUND_RING).deploy());
        assertEquals(StrikeSettings.Deploy.SURGE, BossGatePresets.of("spokeishere", BossGatePresets.Kind.SURROUND_RING).deploy());
    }

    @Test
    void specialItemsCatalogOrdersByCategoryAndSubtype() {
        assertEquals(SpecialItemsCatalog.CAT_WEAPON, SpecialItemsCatalog.category("netherite_sword"));
        assertEquals(SpecialItemsCatalog.CAT_WEAPON, SpecialItemsCatalog.category("mace"));
        assertEquals(SpecialItemsCatalog.CAT_ARMOR, SpecialItemsCatalog.category("netherite_helmet"));
        assertEquals(SpecialItemsCatalog.CAT_ARMOR, SpecialItemsCatalog.category("elytra"));
        assertEquals(SpecialItemsCatalog.CAT_ARMOR, SpecialItemsCatalog.category("shield"));
        assertEquals(SpecialItemsCatalog.CAT_UTILITY, SpecialItemsCatalog.category("netherite_pickaxe"));

        assertTrue(SpecialItemsCatalog.subOrder("netherite_sword") < SpecialItemsCatalog.subOrder("netherite_axe"));
        assertTrue(SpecialItemsCatalog.subOrder("netherite_axe") < SpecialItemsCatalog.subOrder("mace"));
        assertTrue(SpecialItemsCatalog.subOrder("mace") < SpecialItemsCatalog.subOrder("trident"));
        assertTrue(SpecialItemsCatalog.subOrder("trident") < SpecialItemsCatalog.subOrder("bow"));

        assertTrue(SpecialItemsCatalog.subOrder("netherite_helmet") < SpecialItemsCatalog.subOrder("netherite_chestplate"));
        assertTrue(SpecialItemsCatalog.subOrder("netherite_chestplate") < SpecialItemsCatalog.subOrder("netherite_leggings"));
        assertTrue(SpecialItemsCatalog.subOrder("netherite_leggings") < SpecialItemsCatalog.subOrder("netherite_boots"));
        assertTrue(SpecialItemsCatalog.subOrder("netherite_boots") < SpecialItemsCatalog.subOrder("elytra"));
        assertTrue(SpecialItemsCatalog.subOrder("elytra") < SpecialItemsCatalog.subOrder("shield"));
    }

    /** Boss 首领档案（spoke.profile()）同种子出兵：烟花锤就是他的基础等级；钉等级同理 */
    private static void spokeFireworkIsBase(BossSummons.Spec spoke) {
        for (int level = 1; level <= 5; level++)
            assertEquals(io.github.noncontextual.playerecho.army.Proficiencies.tierOf(level), io.github.noncontextual.playerecho.army.EntryFixtures.preset(
                    spoke.squad().commander().value().bot(), null, null, null, level).habits().get("tier.firework"));
    }
}
