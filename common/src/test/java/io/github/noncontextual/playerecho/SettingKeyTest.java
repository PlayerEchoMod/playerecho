package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.StrikeCommands;
import io.github.noncontextual.playerecho.army.SettingCommands;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.weapons.TntPlan;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import io.github.noncontextual.playerecho.world.SettingKey;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** AG1128 R7 第 3 项：设置项表（SettingKey）取代四份字面键表；命令白名单、存档键与改前逐字相同 */
class SettingKeyTest {
    @Test
    void whitelistsMatchSupportedSettings() {
        assertEquals(List.of("shape", "gates", "layers", "interval", "placement", "density", "hoverHeight", "closeOrder", "closeInterval"), SettingCommands.GATE_KEYS);
        assertEquals(List.of("soldiers", "generals", "commanders", "wraith", "slicee", "underscore", "deploy", "deployWave", "deployGap", "formation", "idlefill", "terrain",
                "squadterrain", "squaddig", "squadplace", "block", "squadblock", "transport", "clear", "automation", "roleskill"), SettingCommands.ARMY_KEYS);
    }

    /** 存档键是存档格式：改了旧档就读不回来 */
    @Test
    void saveKeysAreTheStoredNames() {
        assertEquals("squadTerrain", SettingKey.SQUAD_TERRAIN.save);
        assertEquals("squadDig", SettingKey.SQUAD_DIG.save);
        assertEquals("squadPlace", SettingKey.SQUAD_PLACE.save);
        assertEquals("blockPreference", SettingKey.BLOCK.save);
        assertEquals("squadBlockPreference", SettingKey.SQUAD_BLOCK.save);
        assertEquals("wraith", SettingKey.WRAITH.save);
        assertEquals(LeaderArmy.SQUAD_TERRAIN, SettingKey.SQUAD_TERRAIN.save);
        Set<String> seen = new HashSet<>();
        for (SettingKey k : SettingKey.values()) {
            assertTrue(seen.add(k.group.word + " " + k.command), "duplicate command " + k.command);
            assertFalse(k.value.isEmpty(), k.name());
        }
    }

    @Test
    void squadKeysUseCommandSpelling() {
        for (SettingKey k : SettingKey.of(SettingKey.Group.SQUAD)) {
            assertEquals(k, SettingKey.byCommand(k.command));
        }
        assertNull(SettingKey.byCommand("blockPreference"));
        assertNull(SettingKey.byCommand("waves"));
        assertEquals(SettingKey.GATES, SettingKey.byCommand("gates"));
        assertNull(SettingKey.byCommand("nope"));
    }

    /** CMDV2-1213：config 键小写为正式写法，命令写法、驼峰与存档键照收；TNT / 凋零炮加组前缀，与门的同名键分开 */
    @Test
    void configKeysAreCaseInsensitive() {
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (SettingKey k : SettingKey.values()) {
            assertEquals(k.config().toLowerCase(java.util.Locale.ROOT), k.config(), k.name());
            assertTrue(seen.add(k.config()), "duplicate config key " + k.config());
            assertEquals(k, SettingKey.byConfig(k.config()));
            assertEquals(k, SettingKey.byConfig(k.config().toUpperCase(java.util.Locale.ROOT)));
        }
        assertEquals(SettingKey.DEPLOY_WAVE, SettingKey.byConfig("deployWave"));
        assertEquals(SettingKey.SQUAD_TERRAIN, SettingKey.byConfig("squadTerrain"));
        assertNull(SettingKey.byConfig("blockPreference"));
        assertEquals(SettingKey.GATES, SettingKey.byConfig("gates"));
        assertEquals(SettingKey.TNT_GATES, SettingKey.byConfig("tnt.gates"));
        assertEquals(SettingKey.CANNON_COUNT, SettingKey.byConfig("cannon.count"));
        assertNull(SettingKey.byConfig("waves"));
    }

    /** AG1128 R8.3：tnt / cannon 的 set 键进表；命令写法与存档键同改前 */
    @Test
    void tntAndCannonKeysAreTheOldNames() {
        assertEquals(List.of("waves", "gap", "gates", "carts", "speed", "spread", "batch"), StrikeCommands.TNT_KEYS);
        assertEquals(SettingKey.TNT_GATES, SettingKey.in(SettingKey.Group.TNT, "gates"));
        assertEquals("launch", SettingKey.TNT_SPEED.save);
        assertEquals("counts", SettingKey.CANNON_COUNT.save);
        assertEquals(List.of("cannon", "set", "count", "disc", "3"), List.of(SettingKey.CANNON_COUNT.args("disc", "3")));
        assertEquals(List.of("tnt", "set", "speed", "auto"), List.of(SettingKey.TNT_SPEED.args("auto")));
        var t = new TntPlan.Settings();
        t.waves = 5;
        var o = StrikeStore.tntJson(t);
        assertEquals(List.of("waves", "gap", "gates", "carts", "launch", "spread", "batch"), List.copyOf(o.keySet()));
        var c = StrikeStore.cannonJson(new WitherCannonPattern.Settings());
        assertTrue(c.has("pattern") && c.has("counts"));
    }

    @Test
    void commandShapes() {
        assertEquals(List.of("army", "set", "squadblock", "1", "end_stone"), List.of(SettingKey.SQUAD_BLOCK.args("1", "end_stone")));
        var a = LeaderDispatcher.Action.set("null", SettingKey.GATES, "3");
        assertEquals(List.of("gate", "set", "gates", "3"), a.args());
        assertEquals("faction", a.path());
    }
}
