package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.PresetDefs;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 人物卡搬进打法表与熟练度表之后（player_layer_1213 §4d）：人物的原剧打法只在 presets.json 的打法行，档位只在熟练度行；
 * 非 NULL 的 Bot 不落到 NULL 阵营档案
 */
class PersonCardsTest {
    private static Styles.Resolved style(String id) {
        return PresetCatalog.styles().get(PresetCatalog.PRESET + id);
    }

    private static JsonObject rows(String type) {
        return PresetDefs.definitions().getAsJsonObject(type);
    }

    @Test
    void personHabitsLiveOnTheirStyleRows() {
        var wemmbu = style("person:Wemmbu").habits();
        assertEquals("ground", wemmbu.get("dive.takeoff"));
        assertEquals(0.88, wemmbu.get("mace.opener.elytra"));
        assertEquals(1.0, wemmbu.get("breachSwap.use"));
        for (String id : new String[]{"person:FerreMC", "person:ShoeBilly_", "person:TorrinTheTitan"})
            assertEquals(wemmbu, style(id).habits(), id + " plays like boss Wemmbu (owner 12-10)");
        assertEquals(PresetCatalog.PRESET + "person:Wemmbu", PresetCatalog.bots().get("preset:person:Marlowww.mafia").styleRef().id(), "owner 12-16: Marlowww plays like Wemmbu");
        assertEquals(Map.of("dive.boost.use", 0.0, "elytra.steepScale", 0.0, "firework.afterLift", 0.0, "style.crossbow", 8.0, "firework.mace", 0.0), style("person:SpokeIsHere").habits());
        assertEquals(Map.of("maceShield.use", 2.0, "heal.jump", "false"), style("person:JamatoP").habits());
        assertEquals(Map.of("style.tntCart", 4.0), style("person:smokebomb_").habits());
        assertTrue(style("person:LettuceK").habits().isEmpty(), "LettuceK's card only had tier.* entries, now on his proficiency");
    }

    @Test
    void noStyleRowCarriesTiersOrCards() {
        for (var e : rows("styles").entrySet()) {
            var row = e.getValue().getAsJsonObject();
            assertFalse(row.has("card"), e.getKey());
            if (row.has("habits")) for (String key : row.getAsJsonObject("habits").keySet())
                assertFalse(key.startsWith("tier."), e.getKey() + "." + key);
        }
    }

    /** 作者 12-16「应当 1」：Wemmbu 等级 1，全部技能到顶（旧卡上 36 项 tier.* = 3）；SpokeIsHere 烟花锤强 2 级（旧卡 skills.firework +1 档） */
    @Test
    void personLevelsLiveOnTheirProficiencyRows() {
        var wemmbu = PresetCatalog.proficiencies().get("preset:person:Wemmbu");
        assertEquals(1, wemmbu.base().getAsInt());
        var pins = Proficiencies.pinsAt(1, wemmbu);
        var spec = io.github.noncontextual.playerecho.brain.data.TierDistribution.skillSpec(ContentRegistry.get());
        for (String k : Proficiencies.tierKeys()) assertEquals((double) Math.min(3, spec.apply(k)[1]), pins.get("tier." + k).doubleValue(), k);
        assertEquals(3.0, pins.get("tier.maceSmash"));
        var spoke = PresetCatalog.proficiencies().get("preset:person:SpokeIsHere").skills();
        assertEquals(-2, spoke.get("glide"));
        assertNull(spoke.get("firework"), "firework smashes are not his strong side");
    }

    /**
     * 作者 12-16「非 null 习惯，先随机」：不标 NULL 的 Bot 打法不带 NULL 阵营的习惯（工程守则第 8 条）。
     * ontology §8 第 1 步之后打法自带一层、不再写阵营地址，用 NULL 统一的 80% 副手图腾当指纹
     */
    @Test
    void nonNullBotsNeverResolveToTheNullFaction() {
        for (var e : rows("styles").entrySet()) assertFalse(e.getValue().getAsJsonObject().has("profile"), e.getKey() + ": styles carry their own layer, no faction/era/rank lookup");
        for (var e : rows("proficiencies").entrySet()) assertFalse(e.getValue().getAsJsonObject().has("profile"), e.getKey());
        var nullOffhand = ContentRegistry.get().unit(ContentRegistry.NULL, null).habit("offhand.default");
        int neutral = 0;
        for (var e : PresetCatalog.bots().entrySet()) {
            // 阵营标签已删（ontology §2.1）：NULL 与否看同键 kit 的标签
            boolean nul = "NULL".equals(Kits.builtinLabel(PresetCatalog.id(e.getKey())).faction());
            var profile = PresetCatalog.profile(e.getValue().styleRef().id());
            if (!nul) assertNotEquals(nullOffhand, profile.habit("offhand.default"), e.getKey() + " is not NULL but its style carries the NULL faction habits");
            if (profile.chain.equals(java.util.List.of("defaults"))) neutral++;
        }
        assertEquals(59, neutral, "Bots on neutral habits (Jaden_MAN carries offhand.riptide on his style, ontology §8 step 4)");
    }

    @Test
    void neutralIsOnlyTheGlobalDefaults() {
        var reg = ContentRegistry.get();
        var p = PresetCatalog.profile("commander");
        assertEquals(java.util.List.of("defaults"), p.chain, "a legacy one-segment address reads as neutral, not NULL");
        assertEquals(reg.unit(ContentRegistry.NEUTRAL, null, null).habitTree(), p.habitTree());
        assertEquals(p.habitTree(), PresetCatalog.profile("preset:neutral").habitTree());
        assertNotEquals(reg.unit(ContentRegistry.NULL, null, null).habit("offhand"), p.habit("offhand"), "NULL's 80% totem offhand is not inherited");
    }

    /** 旧存档（补给托管里的 UnitSpec）写的「阵营/时期/兵种」地址换成同内容的内置打法，不回查兵种表 */
    @Test
    void legacyAddressesReadTheExpandedStyle() {
        assertEquals(PresetCatalog.profile("preset:person:slicee").layers(), PresetCatalog.profile("null/spoke/slicee").layers());
        assertEquals(PresetCatalog.profile("preset:person:Ashswagg").layers(), PresetCatalog.profile("mafia/ashswagg/").layers());
    }
}
