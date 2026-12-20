package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.kits.KitRandom;
import io.github.noncontextual.playerecho.kits.Kits;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static io.github.noncontextual.playerecho.army.EntryStore.*;
import static org.junit.jupiter.api.Assertions.*;

/** pecho_ui_1214 §2.3 引用分桶、§1.1 目录视图，protocols_1214 §3–§4 与随机方案（§4.3）的数据约定 */
class DataProtocolTest {
    private static final String SOLDIER = "preset:troop:null_soldier.spoke";
    private static final String SOLDIER_PROF = "preset:troop:null_soldier";

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static BotEntries.Bot bot(String name, String kit) {
        return new BotEntries.Bot(name, null, "preset:alnum", JsonParser.parseString(kit), new JsonPrimitive("preset:vanilla"), SOLDIER, SOLDIER_PROF);
    }

    @Test void usageCountsEachSourceOnceAndPositionsByRow() {
        var root = new JsonObject();
        var kit = json("{\"name\":\"K\",\"items\":[]}");
        assertEquals(1, add(root, KITS, kit));
        assertEquals(1, add(root, BOTS, bot("twice", """
                {"start":"main","symbols":{"main":[{"w":1,"seq":[{"kit":"custom:1"}]},{"w":0,"seq":[{"kit":"custom:1"}]}]}}""")));
        root.add("factionTemplates", json("""
                {"t":{"squads":[{"positions":[
                  {"id":"a","value":{"treatment":null,"bot":"custom:1","count":4,"reserve":false}},
                  {"id":"b","value":{"treatment":null,"bot":"custom:1","count":4,"reserve":false}}]}]}}"""));
        var k = usage(null, root, KITS, 1);
        assertEquals(1, k.bots(), "one bot naming the kit twice counts once");
        assertEquals(0, k.positions());
        var b = usage(null, root, BOTS, 1);
        assertEquals(2, b.positions());
        assertTrue(b.placed() && !k.placed());
        assertTrue(b.first().startsWith("factionTemplates.t.squads[0].positions[0]"), b.first());
        assertFalse(usage(null, root, BOTS, 2).any());
    }

    @Test void derivedStylesReportDirectChildrenAndBotsAlongTheChain() {
        var root = new JsonObject();
        assertEquals(1, add(root, STYLES, new Styles.Style("底", null, SOLDIER, Map.of(), Map.of(), List.of())));
        assertEquals(2, add(root, STYLES, new Styles.Style("派生", null, "custom:1", Map.of(), Map.of(), List.of())));
        assertEquals(3, add(root, STYLES, new Styles.Style("孙", null, "custom:2", Map.of(), Map.of(), List.of())));
        assertEquals(1, add(root, BOTS, new BotEntries.Bot("b", null, "preset:alnum", new JsonPrimitive(SOLDIER), new JsonPrimitive("preset:vanilla"), "custom:3", SOLDIER_PROF)));
        var u = usage(null, root, STYLES, 1);
        assertEquals(1, u.derived(), "only the direct child is a derived style");
        assertEquals(1, u.bots(), "the bot is reached along the reverse base chain");
        assertEquals(0, usage(null, root, STYLES, 3).derived());
    }

    @Test void styleChainIsReadWithoutDrawing() {
        var first = new Styles.Style("first", null, SOLDIER, Map.of("offhand.totemAt", JsonParser.parseString("{\"dist\":\"uniform\",\"lo\":6,\"hi\":7}")), Map.of(), List.of());
        var second = new Styles.Style("second", null, "custom:1", Map.of(), Map.of(), List.of());
        Map<String, Styles.Style> saved = Map.of("custom:1", first, "custom:2", second);
        var chain = Styles.chain("custom:2", saved::get);
        assertEquals(List.of("custom:2", "custom:1", SOLDIER), chain.stream().map(Styles.Layer::ref).toList());
        assertTrue(chain.get(1).custom().habits().get("offhand.totemAt").isJsonObject(), "the preview keeps the distribution");
        assertNull(Styles.chain("custom:3", saved::get));
    }

    @Test void catalogListsArchivedPresetsInStableOrder() {
        var entries = PresetCatalog.presets(BOTS);
        assertEquals(PresetCatalog.bots().size(), entries.size());
        var sorted = new java.util.ArrayList<>(entries);
        sorted.sort(PresetCatalog.Entry.ORDER);
        var soldier = entries.stream().filter(e -> e.key().id().equals(SOLDIER)).findFirst().orElseThrow();
        assertEquals("troop", soldier.group());
        assertEquals("troop:null_soldier", soldier.family());
        assertTrue(soldier.matches(null) && soldier.matches("troop") && !soldier.matches("person"));
        for (int i = 1; i < sorted.size(); i++) {
            var a = sorted.get(i - 1).group();
            var b = sorted.get(i).group();
            if (a != null && b != null) assertTrue(PresetCatalog.Entry.GROUPS.indexOf(a) <= PresetCatalog.Entry.GROUPS.indexOf(b));
        }
        assertTrue(PresetCatalog.presets(PLANS).stream().anyMatch(e -> e.key().id().equals(KitRandom.NONE)));
        assertTrue(PresetCatalog.presets(RULES).stream().anyMatch(e -> e.key().id().equals("preset:alnum")));
    }

    @Test void kitPlansChainThreeCustomLayersToAPreset() {
        var root = new JsonObject();
        assertEquals(1, add(root, PLANS, json("{\"name\":\"a\",\"base\":\"preset:light\",\"changes\":{\"junk.enabled\":true}}")));
        assertEquals(2, add(root, PLANS, json("{\"name\":\"b\",\"base\":\"custom:1\",\"changes\":{\"junk.count.enabled\":false}}")));
        assertEquals(3, add(root, PLANS, json("{\"name\":\"c\",\"base\":\"custom:2\",\"changes\":{\"replace.armor\":{\"dist\":\"categorical\",\"p\":{\"iron\":3,\"diamond\":1}}}}")));
        assertEquals(0, add(root, PLANS, json("{\"name\":\"d\",\"base\":\"custom:3\",\"changes\":{}}")), "a fourth custom layer is refused");
        var effective = KitRandom.effective(root, "custom:3");
        assertTrue(effective.get("durability.enabled").getAsBoolean(), "the preset's difference is inherited");
        assertFalse(effective.get("junk.count.enabled").getAsBoolean());
        assertEquals(1, KitRandom.source(root, "custom:3", "junk.count.enabled"));
        assertEquals(3, KitRandom.source(root, "custom:3", "durability.enabled"));
        assertEquals(-1, KitRandom.source(root, "custom:3", "count.factor"));
        for (String bad : List.of("{\"replace.armor\":{\"dist\":\"categorical\",\"p\":{\"wood\":1}}}", "{\"junk.kinds\":\"minecraft:dirt\"}",
                "{\"enchant.level.enabled\":1}", "{\"replace.enabled.enabled\":true}"))
            assertThrows(IllegalArgumentException.class, () -> KitRandom.checkChanges(json(bad)), bad);
        assertEquals(0, add(root, PLANS, json("{\"name\":\"x\",\"base\":\"preset:extreme\",\"changes\":{}}")), "unknown preset base");
    }

    @Test void stylesTakeThePublicDistributionsAndLocatedPrefs() {
        String base = SOLDIER;
        for (String bad : List.of("{\"dist\":\"beta\",\"a\":2,\"b\":2}", "{\"dist\":\"uniform\",\"lo\":3,\"hi\":1}",
                "{\"dist\":\"uniform\",\"lo\":1,\"hi\":3,\"mu\":2}", "\"left\"", "true"))
            assertThrows(IllegalArgumentException.class, () -> new Styles.Style("bad", null, base,
                    Map.of("offhand.totemAt", JsonParser.parseString(bad)), Map.of(), List.of()), bad);
        assertThrows(IllegalArgumentException.class, () -> new Styles.Style("bad", null, base, Map.of(), Map.of(), List.of("fly")));
        var key = ResolvedProfile.PrefKey.parse("engage.when[{\"targetWebbed\":true}].critTiming");
        assertEquals(new ResolvedProfile.PrefKey("engage", "when[{\"targetWebbed\":true}]", "critTiming"), key);
        assertEquals(new ResolvedProfile.PrefKey("engage", "byWeapon.mace", "smash"), ResolvedProfile.PrefKey.parse("engage.byWeapon.mace.smash"));
        assertEquals(new ResolvedProfile.PrefKey("phase.ascend", null, "x"), ResolvedProfile.PrefKey.parse("phase.ascend.x"));
        ResolvedProfile rp = RosterFixtures.tree(PresetCatalog.styles().get(base));
        var w = rp.prefs("engage", Map.of());
        if (rp.hasPrefTable("engage", "w") && !w.isEmpty()) {
            String how = w.keySet().iterator().next();
            var located = rp.withMul(Map.of("engage.w." + how, 0.0));
            assertEquals(0.0, located.prefs("engage", Map.of()).get(how));
            var elsewhere = rp.withMul(Map.of("engage.byWeapon.none." + how, 0.0));
            assertEquals(w.get(how), elsewhere.prefs("engage", Map.of()).get(how), "a table that was not hit does not multiply");
        }
        String any = rp.prefCandidates("engage").iterator().next();
        var root = new JsonObject();
        assertEquals(0, add(root, STYLES, new Styles.Style("missing table", null, base, Map.of(), Map.of("engage.byWeapon.none." + any, 2.0), List.of())));
        assertEquals(1, add(root, STYLES, new Styles.Style("whole group", null, base, Map.of(), Map.of("engage." + any, 2.0), List.of())));
    }
}
