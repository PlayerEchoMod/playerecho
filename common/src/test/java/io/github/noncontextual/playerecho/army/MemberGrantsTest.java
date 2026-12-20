package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.deploy.GateRoute;
import io.github.noncontextual.playerecho.kits.Abilities;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** ontology §5.1：成员授权的可选项、缺省全关、存档读写与 rc.4 开关迁移、命令；gate_network_1210 §12.1 #2①：首领个人目的地落盘 */
class MemberGrantsTest {
    static final String BOT = "preset:person:underscore.null";
    static final String WITHER = Abilities.grantKey(Abilities.WITHER_CANNON, BOT), MOBS = Abilities.grantKey(Abilities.MOB_ORBITAL, BOT);

    @AfterEach void reset() {
        LeaderArmy.clearAll();
        io.github.noncontextual.playerecho.world.WorldState.root().remove(LeaderArmy.PRESET_KEY);
    }

    private static LeaderArmy reload() {
        JsonObject root = new JsonObject();
        LeaderArmy.store(root);
        LeaderArmy.clearAll();
        LeaderArmyFile.load(JsonParser.parseString(root.toString()).getAsJsonObject());
        return LeaderArmy.nul();
    }

    @Test
    void optionsFollowTheTimingActionAndWhatTheTokenOpens() {
        assertEquals(List.of(WITHER, MOBS), MemberGrants.of(LeaderArmy.nul()).stream().map(MemberGrants.Option::key).toList(),
                "打法带 underscoreCannon 的 Bot × 信物开着的凋零炮、生物轨道炮");
        assertTrue(MemberGrants.of(LeaderArmy.of("nether")).isEmpty(), "下界王国的信物两项都没开");
        io.github.noncontextual.playerecho.army.TroopFixture.setEra(LeaderArmy.nul(), "jamato");
        assertEquals(List.of(WITHER), MemberGrants.of(LeaderArmy.nul()).stream().map(MemberGrants.Option::key).toList(), "Jamato 时期没有生物轨道炮");
    }

    @Test
    void everythingIsOffByDefaultAndOldSavesStayOff() {
        assertTrue(LeaderArmy.nul().grants.isEmpty(), "缺省全关");
        assertNull(LeaderArmy.nul().gateDest, "没设个人目的地 = 随机");
        var back = reload();
        assertTrue(back.grants.isEmpty(), "旧档没写这个字段：读回全关");
        assertNull(back.gateDest);
    }

    @Test
    void grantsAndDestinationRoundTrip() {
        var army = LeaderArmy.nul();
        army.grants.add(MOBS);
        army.gateDest = GateRoute.track("Saparata");
        var back = reload();
        assertEquals(Set.of(MOBS), back.grants);
        assertEquals(GateRoute.track("Saparata"), back.gateDest);
        back.gateDest = GateRoute.group(Set.of(2, 5));
        assertEquals(GateRoute.group(Set.of(2, 5)), reload().gateDest);
    }

    @Test
    void rc4RoleSwitchesMigrateToGrantsAndUnknownKeysAreDropped() {
        JsonObject root = new JsonObject();
        LeaderArmy.nul().grants.add(MOBS);
        LeaderArmy.store(root);
        var army = root.getAsJsonObject(LeaderArmy.KEY).getAsJsonObject("null");
        army.remove("memberGrants");
        army.add("roleSkills", JsonParser.parseString("[\"underscore:witherCannon\",\"nobody:thing\",3]"));
        var report = io.github.noncontextual.playerecho.migrate.Migrations.world(root, "test");
        assertEquals(2, report.unresolved().size(), "认不出的两项写进迁移日志");
        LeaderArmy.clearAll();
        LeaderArmyFile.load(root);
        assertEquals(Set.of(WITHER), LeaderArmy.nul().grants);
        assertEquals(Set.of(WITHER), reload().grants, "迁移后按新字段写回");
    }

    @Test
    void commandTogglesOneGrantAndRefusesArmiesWhoseTokenLacksIt() {
        assertTrue(SettingCommands.roleSkill(WITHER, "on", List.of("null")).ok());
        assertEquals(Set.of(WITHER), LeaderArmy.nul().grants, "只开这一项，生物轨道炮仍关");
        assertTrue(SettingCommands.roleSkill(WITHER, "on", List.of("null")).text().startsWith("已经是"));
        assertTrue(SettingCommands.roleSkill("underscore:witherCannon", "off", List.of("null")).ok(), "rc.4 写法照认");
        assertTrue(LeaderArmy.nul().grants.isEmpty());
        assertFalse(SettingCommands.roleSkill("nobody:thing", "on", List.of("null")).ok());
        assertFalse(SettingCommands.roleSkill(WITHER, "maybe", List.of("null")).ok());
        assertFalse(SettingCommands.roleSkill(WITHER, "on", List.of("nether")).ok(), "信物没开凋零炮的军队不能授权");
        assertTrue(LeaderArmy.of("nether").grants.isEmpty());
    }
}
