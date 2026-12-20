package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.ui.StrikeMainPage;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** design/army_model.md S4：每支军队各一份设置的存档形态；能力从阵营文件读；主面板按军队排格 */
class PanelArmyTest {
    private static final UUID ME = UUID.fromString("11111111-2222-3333-4444-555555555555");

    @Test void theNullArmysSettingsStayWhereTheyWereAndOtherArmiesNestUnderArmies() {
        var nul = new StrikeSettings();
        nul.setCount(TroopFixture.SOLDIER.bot, 3);
        var root = new JsonObject();
        assertTrue(StrikeStore.write(root, ME, ContentRegistry.NULL, nul));
        String before = root.toString();
        // 存档格式不改：NULL 军那一份写出来和不带军队的旧入口逐字相同
        var again = new JsonObject();
        StrikeStore.write(again, ME, LeaderArmy.ROOT_KEYED, nul);
        assertEquals(before, again.toString());

        var other = new StrikeSettings();
        other.setCount(TroopFixture.SOLDIER.bot, 7);
        assertTrue(StrikeStore.write(root, ME, "law", other));
        JsonObject mine = root.getAsJsonObject(StrikeStore.KEY).getAsJsonObject(ME.toString());
        assertTrue(mine.getAsJsonObject(StrikeStore.ARMIES).has("law"));
        assertEquals(3, StrikeStore.fromJson(mine).count(TroopFixture.SOLDIER.bot), "the NULL army's own keys are untouched");
        assertEquals(7, StrikeStore.read(root, ME, "law").count(TroopFixture.SOLDIER.bot));
        assertEquals(3, StrikeStore.read(root, ME, ContentRegistry.NULL).count(TroopFixture.SOLDIER.bot));
        assertEquals(0, StrikeStore.read(root, ME, "nether").count(TroopFixture.SOLDIER.bot), "an army without saved settings reads the defaults");
        assertFalse(StrikeStore.write(root, ME, "law", other), "an unchanged write reports no change");

        // 再写 NULL 的那一份，别的军队的不丢
        nul.setCount(TroopFixture.SOLDIER.bot, 4);
        assertTrue(StrikeStore.write(root, ME, ContentRegistry.NULL, nul));
        assertEquals(7, StrikeStore.read(root, ME, "law").count(TroopFixture.SOLDIER.bot));
        assertEquals(4, StrikeStore.read(root, ME, ContentRegistry.NULL).count(TroopFixture.SOLDIER.bot));
    }

    @Test void abilitiesAndFeaturesComeFromTheFactionFile() {
        for (String key : new String[]{"witherCannon", "totemRecall", "spokeNight", "deathSound"})
            assertTrue(io.github.noncontextual.playerecho.kits.Abilities.factionAbilities("null").contains(key), key);
        assertFalse(io.github.noncontextual.playerecho.kits.Abilities.factionAbilities("null").contains("netherGate"), "era features are not faction abilities");
        for (String f : io.github.noncontextual.playerecho.kits.Abilities.PER_LEADER) assertTrue(io.github.noncontextual.playerecho.kits.Abilities.offered("null", f), f);
        assertTrue(EquipmentFixtures.declaresRank("null", "wraith") && EquipmentFixtures.declaresPerson("null", "slicee") && EquipmentFixtures.declaresPerson("null", "underscore"));
        assertFalse(EquipmentFixtures.declaresPerson("null", "nobody"));
        assertEquals(2, FactionDefs.leaderIds("null").size());
        // 没有阵营文件的军队 id（只有测试会建）按 NULL 的内容取
        assertTrue(io.github.noncontextual.playerecho.kits.Abilities.factionAbilities("no_such_faction").contains("witherCannon") && io.github.noncontextual.playerecho.kits.Abilities.offered("no_such_faction", io.github.noncontextual.playerecho.kits.Abilities.HORN));
        for (String id : LeaderDispatcher.ABILITY_ACTIONS) assertTrue(LeaderDispatcher.declared("null", id), id);
        for (String id : LeaderDispatcher.DEPLOY_ACTIONS) assertTrue(LeaderDispatcher.declared("null", id), id);
        assertFalse(LeaderDispatcher.declared("null", "noSuchAction"));
    }

    /** NULL / Spoke：固定布局少滞留图腾一格（作者 11-15：原剧只有 JamatoP 有，开发者面板没开就不画）；没有信物格（作者 11-15「信物也删掉」） */
    @Test void theNullArmysMainPanelIsTheFixedLayout() {
        StrikePanel.Control[] want = PanelFixtures.layout(StrikePanel.View.MAIN).clone();
        want[StrikePanel.TOTEM_RECALL_CELL] = null;
        assertArrayEquals(want, StrikeMainPage.layoutFor(java.util.List.of("null")));
    }

    /** generation_1206 G5.6、G5b；summon_v2 SV2.4 第 5 条（作者 12-06 推翻）：除技能内容外与 NULL 逐控件同位 */
    @Test void theDevTotemsMainPanelFollowsTheNullLayout() {
        StrikePanel.Control[] nul = StrikeMainPage.layoutFor(java.util.List.of("null")), dev = StrikeMainPage.layoutFor(java.util.List.of(FactionDefs.personalArmy(ME)));
        List<StrikePanel.Control> abilities = List.of(StrikePanel.Control.GATE, StrikePanel.Control.TNT, StrikePanel.Control.MOB_ORBITAL,
                StrikePanel.Control.CANNON, StrikePanel.Control.TOTEM_RECALL);
        for (int i = 0; i < nul.length; i++) {
            boolean ability = dev[i] != null && abilities.contains(dev[i]) || nul[i] != null && abilities.contains(nul[i]);
            if (ability) assertEquals(StrikePanel.GATE_CELL / 9, i / 9, "cell " + i + ": abilities stay in the NULL ability row");
            else assertEquals(nul[i], dev[i], "cell " + i + " holds the same control as the NULL panel");
        }
        assertTrue(abilities.contains(dev[StrikePanel.GATE_CELL]), "Dev abilities start where the NULL ones do");
    }
    /** generation_1206 G5d：Dev 生成页 = NULL 生成页，单位区换成卡格，外援格的位置是「添加卡」，别的格逐控件同位 */
    @Test void theDevGenerationPageIsTheNullOneWithAnAddCardCell() {
        StrikePanel.Control[] nul = StrikePanel.genLayout(List.of(new StrikePanel.Section(LeaderArmy.of("null"), 0)), null),
                dev = StrikePanel.genLayout(List.of(new StrikePanel.Section(LeaderArmy.of(FactionDefs.personalArmy(ME)), 0)), null);
        int added = 0;
        for (int i = 0; i < nul.length; i++) {
            if (dev[i] == StrikePanel.Control.ADD_CARD) {
                added++;
                assertEquals(StrikePanel.Control.AUXILIARIES, nul[i], "cell " + i + ": add-card sits where NULL lists auxiliaries");
            } else if (dev[i] == StrikePanel.Control.CARD) assertTrue(i < StrikePanel.GEN_PRESET_ROW, "cell " + i + ": cards stay above the preset row");
            else assertEquals(nul[i], dev[i], "cell " + i + " holds the same control as the NULL generation page");
        }
        assertEquals(1, added, "one add-card cell");
    }
}
