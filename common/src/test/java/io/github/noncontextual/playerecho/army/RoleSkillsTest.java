package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.deploy.GateRoute;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** special_role_autoskills_1210：特殊角色自动技能的定义、缺省全关、存档读写、命令；gate_network_1210 §12.1 #2①：首领个人目的地落盘 */
class RoleSkillsTest {
    @AfterEach void reset() { LeaderArmy.clearAll(); }

    private static LeaderArmy reload() {
        JsonObject root = new JsonObject();
        LeaderArmy.store(root);
        LeaderArmy.clearAll();
        LeaderArmy.load(JsonParser.parseString(root.toString()).getAsJsonObject());
        return LeaderArmy.nul();
    }

    @Test
    void nullOffersUnderscoreWitherAndMobCannonsOthersNothing() {
        assertEquals(List.of(RoleSkills.WITHER, RoleSkills.MOBS), RoleSkills.of(LeaderArmy.nul()).stream().map(RoleSkills.Skill::key).toList());
        assertTrue(RoleSkills.of(LeaderArmy.nul()).stream().allMatch(s -> s.role().equals("_________")));
        assertTrue(RoleSkills.of(LeaderArmy.of("nether")).isEmpty(), "ClownPierce 等别的阵营本期没有可配置项");
    }

    @Test
    void everythingIsOffByDefaultAndOldSavesStayOff() {
        assertTrue(LeaderArmy.nul().roleSkills.isEmpty(), "缺省全关");
        assertNull(LeaderArmy.nul().gateDest, "没设个人目的地 = 随机");
        var back = reload();
        assertTrue(back.roleSkills.isEmpty(), "旧档没写这个字段：读回全关");
        assertNull(back.gateDest);
    }

    @Test
    void switchesAndDestinationRoundTrip() {
        var army = LeaderArmy.nul();
        army.roleSkills.add(RoleSkills.MOBS);
        army.gateDest = GateRoute.track("Saparata");
        var back = reload();
        assertEquals(Set.of(RoleSkills.MOBS), back.roleSkills);
        assertEquals(GateRoute.track("Saparata"), back.gateDest);
        back.gateDest = GateRoute.group(Set.of(2, 5));
        assertEquals(GateRoute.group(Set.of(2, 5)), reload().gateDest);
    }

    @Test
    void unknownSkillKeysInSavesAreDropped() {
        LeaderArmy.nul().roleSkills.add(RoleSkills.MOBS);
        JsonObject root = new JsonObject();
        LeaderArmy.store(root);
        root.getAsJsonObject(LeaderArmy.KEY).getAsJsonObject("null").add("roleSkills",
                JsonParser.parseString("[\"underscore:witherCannon\",\"nobody:thing\",3]"));
        LeaderArmy.clearAll();
        LeaderArmy.load(root);
        assertEquals(Set.of(RoleSkills.WITHER), LeaderArmy.nul().roleSkills);
    }

    @Test
    void commandTogglesOneSkillAndRefusesFactionsWithout() {
        assertTrue(LeaderDispatcher.roleSkill(RoleSkills.WITHER, "on", List.of("null")).ok());
        assertEquals(Set.of(RoleSkills.WITHER), LeaderArmy.nul().roleSkills, "只开这一项，怪物轨道炮仍关");
        assertTrue(LeaderDispatcher.roleSkill(RoleSkills.WITHER, "on", List.of("null")).text().startsWith("已经是"));
        assertTrue(LeaderDispatcher.roleSkill(RoleSkills.WITHER, "off", List.of("null")).ok());
        assertTrue(LeaderArmy.nul().roleSkills.isEmpty());
        assertFalse(LeaderDispatcher.roleSkill("nobody:thing", "on", List.of("null")).ok());
        assertFalse(LeaderDispatcher.roleSkill(RoleSkills.WITHER, "maybe", List.of("null")).ok());
        assertFalse(LeaderDispatcher.roleSkill(RoleSkills.WITHER, "on", List.of("nether")).ok(), "没有 _________ 的阵营不能开");
        assertTrue(LeaderArmy.of("nether").roleSkills.isEmpty());
    }
}
