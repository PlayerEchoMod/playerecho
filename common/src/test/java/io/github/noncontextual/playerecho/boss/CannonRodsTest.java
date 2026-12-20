package io.github.noncontextual.playerecho.boss;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.kits.KitFiles;
import io.github.noncontextual.playerecho.kits.KitIds;
import io.github.noncontextual.playerecho.kits.PresetDefs;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

import static org.junit.jupiter.api.Assertions.*;

/** 作者 12-17：独立 Bot Wemmbu / FlameFrags 照 rc.4 带轨道炮竿 / 狼炮竿，资格来自手里的竿（ontology §5） */
class CannonRodsTest {
    static final Path RES = Path.of("common/src/main/resources/fakesoldiers");

    static JsonObject json(String file) throws IOException {
        return JsonParser.parseString(Files.readString(RES.resolve(file))).getAsJsonObject();
    }

    /** 独立 Bot 的 kit（权重最大的候选） */
    static String kitOf(String summonName) {
        var bot = PresetCatalog.bots().get(KitIds.summonBot(summonName));
        assertNotNull(bot, summonName);
        String ref = PresetDefs.candidates("kit", bot.kit()).stream().max(Comparator.comparingDouble(PresetDefs.Candidate::weight)).orElseThrow().key().id();
        return ref.startsWith(PresetCatalog.PRESET) ? ref.substring(PresetCatalog.PRESET.length()) : ref;
    }

    static long rods(String kit, String tool, boolean boxed) {
        return KitFiles.items(kit).stream().filter(r -> tool.equals(r.tool()) && r.boxed() == boxed).count();
    }

    @Test void wemmbuCarriesTheRc4OrbitalRods() throws IOException {
        String kit = kitOf("Wemmbu");
        assertEquals("person:Wemmbu.kingdoms", kit);
        assertEquals(3, rods(kit, "stab", false));
        assertEquals(3, rods(kit, "nuke", false));
        assertEquals(14, rods(kit, "stab", true));
        assertEquals(13, rods(kit, "nuke", true));
    }

    @Test void flameFragsKitPlacesAWolfCannonRod() throws IOException {
        String kit = kitOf("FlameFrags");
        assertEquals("person:FlameFrags.law_war", kit);
        assertEquals(1, rods(kit, "wolf_cannon", false));
    }

    @Test void rodsNeedNoArmyAndCarryTheRc4Cooldowns() {
        for (String id : new String[]{Abilities.ORBITAL_CANNON, Abilities.WOLF_CANNON}) {
            var a = Abilities.byId(id);
            assertEquals(Abilities.Source.ITEM, a.use(), id);
            assertEquals(Abilities.ArmyCheck.NONE, a.army(), id);
            assertFalse(a.member(), id);
        }
        // rc.4 bosses/wemmbu.json abilityCooldown 360，bosses/flamefrags.json 800；狼炮 48 格内放（BossSummons rc.4）
        assertEquals(360, Abilities.byId(Abilities.ORBITAL_CANNON).cooldown());
        assertEquals(800, Abilities.byId(Abilities.WOLF_CANNON).cooldown());
        assertEquals(48, Abilities.byId(Abilities.WOLF_CANNON).maxRange());
        assertEquals(96, Abilities.byId(Abilities.ORBITAL_CANNON).maxRange());
    }

    /**
     * 自动放竿的是 SoloBots.spawn 生成的独立 Bot（Placement.single，standalone() 为 false），判定用 SoloBots 那一条；
     * Bot 发射点走与真人同一条方块命中（OrbitalCannon.aimedBlock），不直接打敌人脚下的坐标。实机行为在 GameTest ac_boss_wolf_gesture
     */
    @Test void rodsFireForSoloBotsThroughThePlayersBlockHit() throws IOException {
        String code = Files.readString(Path.of("common/src/main/java/io/github/noncontextual/playerecho/boss/CannonRods.java")).replaceAll("(?s)/\\*.*?\\*/|//[^\n]*", "");
        assertTrue(code.contains("SoloBots.is(u)"), "same predicate as SoloBots");
        assertFalse(code.contains(".standalone()"), "standalone() is false for formal solo Bots");
        assertFalse(code.contains("enemy.blockPosition()"), "no launch at a raw coordinate under the enemy");
        assertEquals(2, code.split("aimedBlock\\(self, enemy\\.position\\(\\)", -1).length - 1, "orbital and wolf both aim through the block hit");
        for (String weapon : new String[]{"OrbitalCannon", "WolfCannon"}) {
            String w = Files.readString(Path.of("common/src/main/java/io/github/noncontextual/playerecho/weapons/" + weapon + ".java"));
            assertFalse(w.contains("player.pick("), weapon + " players aim through the same OrbitalCannon.aimedBlock");
        }
    }
}
