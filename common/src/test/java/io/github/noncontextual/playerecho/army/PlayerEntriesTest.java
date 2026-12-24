package io.github.noncontextual.playerecho.army;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.kits.KitStore;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PlayerEntriesTest {
    private static <T> Players.Entries entries(EntryStore.Table<T> table, T value) {
        var root = new com.google.gson.JsonObject();
        assertEquals(1, EntryStore.add(root, table, value));
        return new Players.Entries(root);
    }

    private static final long[] SEEDS = {1L, 42L, 0x5EEDL};

    @Test
    void independentCatalogsAreClosed() {
        var root = new JsonObject();
        PresetCatalog.bots().forEach((id, bot) -> assertNull(EntryStore.problem(root, EntryStore.BOTS, 0, bot), id));
        PresetCatalog.styles().forEach((id, style) -> assertNotNull(RosterFixtures.tree(style), id));
        PresetCatalog.proficiencies().forEach((id, def) -> assertNotNull(def.base(), id));
        assertTrue(PresetCatalog.styles().containsKey("preset:person:JamatoP"));
        assertFalse(PresetCatalog.bots().containsKey("preset:mctiers:mace.standard"));
        for (var e : Map.of("JamatoP", "preset:troop:null_soldier.jamato", "SpokeIsHere", "preset:troop:null_soldier.spoke").entrySet()) {
            var bot = PresetCatalog.bots().get("preset:person:" + e.getKey());
            assertEquals(PresetCatalog.profile(e.getValue()).layers(), PresetCatalog.profile(bot.styleRef().id()).layers(), e.getKey() + " plays on the NULL soldier layer of its era");
        }
        assertEquals(List.of("defaults"), PresetCatalog.profile(PresetCatalog.bots().get("preset:person:FlameFrags.law_war").styleRef().id()).chain);
    }

    @Test
    void basePersonPresetsUseTheirInGameName() {
        PresetCatalog.bots().forEach((id, bot) -> {
            if (!id.startsWith("preset:person:") || id.contains(".")) return;
            String ign = id.substring("preset:person:".length());
            assertEquals(ign, bot.name(), id);
            assertEquals(ign, bot.nick(), id);
        });
    }

    @Test
    void presetStyleValidatesOverridesAndDrawsHabitsAtSpawn() {
        var row = JsonParser.parseString("""
                {"habits":{"offhand.totemAt":{"dist":"uniform","lo":6,"hi":7}}}
                """).getAsJsonObject();
        var preset = PresetCatalog.style("preset:neutral", row);
        var rng = Rng.seeded(42);
        assertNotEquals(preset.draw(rng).habits(), preset.draw(rng).habits());
        row.add("habits", JsonParser.parseString("{\"tier.base\":1}"));
        assertThrows(IllegalArgumentException.class, () -> PresetCatalog.style("preset:neutral", row));
        row.remove("habits");
        for (String bad : List.of("{\"engage\":1}", "{\"maceOpener.elytra\":-1}", "{\"maceOpener.elytra\":\"1\"}")) {
            row.add("prefs", JsonParser.parseString(bad));
            assertThrows(IllegalArgumentException.class, () -> PresetCatalog.style("preset:neutral", row), bad);
        }
    }

    @Test
    void proficiencyDrawAndPinRespectCorrections() {
        var drawn = new Proficiencies.Proficiency("drawn", "minecraft:experience_bottle",
                JsonParser.parseString("{\"dist\":\"empirical\",\"values\":{\"1\":1,\"3\":2,\"5\":1}}"), 1, Map.of());
        String profile = "null/spoke/soldier";
        for (long s : SEEDS) {
            double base = Proficiencies.custom(drawn, new Proficiencies.Seat(0), Rng.seeded(s)).get("tier.base");
            assertTrue(base >= 1 && base <= 3);
            assertEquals(Proficiencies.custom(drawn, new Proficiencies.Seat(0), Rng.seeded(s)), Proficiencies.custom(drawn, new Proficiencies.Seat(0), Rng.seeded(s)));
            assertEquals(2.0, Proficiencies.custom(drawn, new Proficiencies.Seat(3), Rng.seeded(s)).get("tier.base"), "bot tier 3 (level) pins the base at tier 2.0");
        }
        assertThrows(IllegalArgumentException.class, () -> new Proficiencies.Proficiency("bad", null, new JsonPrimitive(6), 0, Map.of()));
        JsonPrimitive three = new JsonPrimitive(3);
        assertThrows(IllegalArgumentException.class, () -> new Proficiencies.Proficiency("bad", null, new JsonPrimitive(2.5), 0, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new Proficiencies.Proficiency("bad", null, three, 5, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new Proficiencies.Proficiency("bad", null, three, 0, Map.of("reaction", -5)));
        assertThrows(IllegalArgumentException.class, () -> new Proficiencies.Proficiency("bad", null, three, 0, Map.of("reacton", 0)), "unknown keys fail even at zero");
        for (String bad : List.of("{\"dist\":\"empirical\",\"values\":{\"6\":1}}", "{\"dist\":\"empirical\",\"values\":{\"1\":0}}",
                "{\"dist\":\"uniform\",\"lo\":1,\"hi\":5}", "{\"dist\":\"empirical\",\"values\":{\"1\":-1,\"2\":2}}"))
            assertThrows(IllegalArgumentException.class, () -> new Proficiencies.Proficiency("bad", null, JsonParser.parseString(bad), 0, Map.of()), bad);
        assertEquals(Map.of("reaction", 1), new Proficiencies.Proficiency("zeros dropped", null, three, 0, Map.of("reaction", 1, "bridge", 0)).skills());
    }

    @Test
    void customStyleOverridesHabitsAndMultipliesPrefs() {
        String base = "preset:troop:null_soldier.spoke";
        ResolvedProfile rp = RosterFixtures.tree(PresetCatalog.styles().get(base));
        String group = null, how = null;
        for (String g : ContentRegistry.get().defaultsBlock("prefs").keySet()) {
            var w = rp.prefs(g, Map.of());
            var hit = w.entrySet().stream().filter(x -> x.getValue() > 0).findFirst();
            if (hit.isPresent()) {
                group = g;
                how = hit.get().getKey();
                break;
            }
        }
        assertNotNull(group);
        Map<String, JsonElement> habits = new LinkedHashMap<>();
        habits.put("invisibility.renew", new JsonPrimitive(1));
        habits.put("offhand.default", JsonParser.parseString("{\"dist\":\"categorical\",\"p\":{\"totem\":1}}"));
        habits.put("offhand.totemAt", JsonParser.parseString("{\"dist\":\"uniform\",\"lo\":6,\"hi\":6.5}"));
        var first = new Styles.Style("first", "minecraft:iron_sword", base, habits, Map.of(group + "." + how, 2.0), java.util.List.of());
        var second = new Styles.Style("second", null, "custom:1", Map.of(), Map.of(group + "." + how, 1.5), java.util.List.of());
        Map<String, Styles.Style> saved = Map.of("custom:1", first, "custom:2", second);
        Styles.Resolved r = Styles.resolve("custom:2", Rng.seeded(3), saved::get);
        assertEquals(base, r.root());
        assertEquals(1.0, r.habits().get("invisibility.renew"));
        assertEquals("totem", r.habits().get("offhand.default"));
        double at = (Double) r.habits().get("offhand.totemAt");
        assertTrue(at >= 6 && at <= 6.5);
        assertEquals(3.0, r.prefs().get(group + "." + how), 1e-12);
        assertEquals(rp.prefs(group, Map.of()).get(how) * 3.0, RosterFixtures.tree(r).prefs(group, Map.of()).get(how), 1e-9);
        assertNull(Styles.resolve("custom:9", Rng.seeded(3), saved::get));
        var loop = new Styles.Style("loop", null, "custom:1", Map.of(), Map.of(), java.util.List.of());
        assertNull(Styles.resolve("custom:1", Rng.seeded(3), no -> loop), "a base cycle stops");
        assertThrows(IllegalArgumentException.class, () -> new Styles.Style("bad", null, base, Map.of("tier.base", new JsonPrimitive(1)), Map.of(), java.util.List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Styles.Style("bad", null, base, Map.of(), Map.of("engage", 1.0), java.util.List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Styles.Style("bad", null, "soldier", Map.of(), Map.of(), java.util.List.of()));
    }

    /** (c) 自建存档往返；编号同自建 kit（删除不回收、手改存档也不撞号）；被 Bot 引用的打法 / 熟练度删不掉并回引用数 */
    @Test
    void customEntriesRoundTripAndRefuseDeletingWhatBotsUse() {
        JsonObject root = new JsonObject();
        String preset = "preset:troop:null_soldier.spoke";
        var style = new Styles.Style("隐身锤手", "minecraft:mace", preset, Map.of("invisibility.renew", new JsonPrimitive(1)), Map.of(), java.util.List.of());
        var prof = new Proficiencies.Proficiency("三档", null, new JsonPrimitive(3), 0, Map.of());
        assertEquals(1, EntryStore.add(root, EntryStore.STYLES, style));
        assertEquals(2, EntryStore.add(root, EntryStore.STYLES, new Styles.Style("派生", null, "custom:1", Map.of(), Map.of(), java.util.List.of())));
        assertEquals(3, EntryStore.add(root, EntryStore.STYLES, new Styles.Style("临时", null, preset, Map.of(), Map.of(), java.util.List.of())));
        assertEquals(1, EntryStore.add(root, EntryStore.PROFICIENCIES, prof));
        assertEquals(0, EntryStore.add(root, EntryStore.STYLES, new Styles.Style("断底", null, "custom:7", Map.of(), Map.of(), java.util.List.of())), "base must exist");
        var bot = new BotEntries.Bot("锤手", null, "preset:alnum", new JsonPrimitive(preset),
                new JsonPrimitive("preset:vanilla"), "custom:1", "custom:1");
        assertEquals(1, EntryStore.add(root, EntryStore.BOTS, bot));
        assertEquals(0, EntryStore.add(root, EntryStore.BOTS, new BotEntries.Bot("x", "Test", null, bot.kit(), bot.skin(), "custom:8", preset)));

        JsonObject reread = JsonParser.parseString(new Gson().toJson(root)).getAsJsonObject();
        assertEquals(style, EntryFixtures.get(reread, EntryStore.STYLES, 1));
        assertEquals(prof, EntryFixtures.get(reread, EntryStore.PROFICIENCIES, 1));
        assertEquals(bot, EntryFixtures.get(reread, EntryStore.BOTS, 1));
        assertEquals(List.of(1, 2, 3), EntryStore.list(reread, EntryStore.STYLES).stream().map(EntryStore.Row::no).toList());

        assertEquals(2, EntryFixtures.delete(root, EntryStore.STYLES, 1), "one bot + one derived style use it");
        assertEquals(1, EntryFixtures.delete(root, EntryStore.PROFICIENCIES, 1), "one bot uses it");
        assertNotNull(EntryFixtures.get(root, EntryStore.STYLES, 1));
        assertEquals(0, EntryFixtures.delete(root, EntryStore.STYLES, 3));
        assertEquals(-1, EntryFixtures.delete(root, EntryStore.STYLES, 3));
        assertFalse(EntryStore.set(root, EntryStore.STYLES, 1, new Styles.Style("环", null, "custom:2", Map.of(), Map.of(), java.util.List.of())), "base cycle refused");
        assertTrue(EntryStore.set(root, EntryStore.STYLES, 1, new Styles.Style("改名", "minecraft:mace", preset, Map.of(), Map.of(), java.util.List.of())));
        assertEquals("改名", EntryFixtures.get(root, EntryStore.STYLES, 1).name());

        JsonObject kits = new JsonObject();
        kits.add("kits", new com.google.gson.JsonArray());
        List<Integer> kitNos = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            int no = KitStore.takeNo(kits);
            JsonObject row = new JsonObject();
            row.addProperty(KitStore.NO, no);
            kits.getAsJsonArray("kits").add(row);
            kitNos.add(no);
        }
        kits.getAsJsonArray("kits").remove(2);
        kitNos.add(KitStore.takeNo(kits));
        assertEquals(List.of(1, 2, 3, 4), kitNos);
        assertEquals(4, EntryStore.add(root, EntryStore.STYLES, style), "deleted #3 is not reused, same as kits");
        root.getAsJsonObject("styles").addProperty(EntryStore.NEXT, 1);
        JsonObject hand = new JsonObject();
        hand.addProperty(KitStore.NO, 9);
        hand.addProperty("name", "手改");
        hand.addProperty("base", preset);
        root.getAsJsonObject("styles").getAsJsonArray(EntryStore.ROWS).add(hand);
        assertEquals(10, EntryStore.add(root, EntryStore.STYLES, style), "max used + 1 wins over a stale counter");

        root.getAsJsonObject("bots").getAsJsonArray(EntryStore.ROWS).add(JsonParser.parseString("{\"no\":5,\"name\":\"坏\",\"nick\":\"has space\"}"));
        assertEquals(List.of(1), EntryStore.list(root, EntryStore.BOTS).stream().map(EntryStore.Row::no).toList(), "a corrupt row is skipped");
        JsonObject broken = new JsonObject();
        broken.addProperty("styles", 3);
        assertEquals(0, EntryStore.add(broken, EntryStore.STYLES, style), "a corrupt key is not overwritten");
        assertEquals(3, broken.get("styles").getAsInt());
    }

    /** UESC1216 退役的习惯与偏好组：旧存档读入时只丢这几项，打法本身照读、能派生、重存后不再带、能出兵 */
    @Test
    void retiredKeysInAnOldSaveAreDroppedNotTheWholeStyle() {
        JsonObject root = new JsonObject();
        String preset = "preset:null:soldier";
        assertEquals(1, EntryStore.add(root, EntryStore.STYLES, new Styles.Style("旧档", null, preset, Map.of("invisibility.renew", new JsonPrimitive(1)), Map.of(), List.of())));
        JsonObject row = root.getAsJsonObject("styles").getAsJsonArray(EntryStore.ROWS).get(0).getAsJsonObject();
        JsonObject habits = row.getAsJsonObject("habits");
        habits.addProperty("pearl.arc", "low");
        habits.addProperty("pearl.escapeTarget.away", 0.7);
        habits.addProperty("descend.order", "elytra,pearl,wind,water");
        JsonObject prefs = new JsonObject();
        prefs.addProperty("escape.w.pearlThrow:escape", 2);
        prefs.addProperty("heal.eat:heal", 0.5);
        prefs.addProperty("approach.arcApproach", 0.3);
        row.add("prefs", prefs);
        JsonObject reread = JsonParser.parseString(new Gson().toJson(root)).getAsJsonObject();
        var old = EntryFixtures.get(reread, EntryStore.STYLES, 1);
        assertNotNull(old, "the style loads");
        assertEquals(Map.of("invisibility.renew", new JsonPrimitive(1)), old.habits());
        assertEquals(Map.of(), old.prefs());
        assertEquals(2, EntryStore.add(reread, EntryStore.STYLES, new Styles.Style("派生", null, "custom:1", Map.of(), Map.of(), List.of())), "a derived style still links");
        assertTrue(EntryStore.set(reread, EntryStore.STYLES, 1, old));
        JsonObject saved = reread.getAsJsonObject("styles").getAsJsonArray(EntryStore.ROWS).get(0).getAsJsonObject();
        assertFalse(saved.toString().contains("pearl.arc") || saved.toString().contains("escape.w"), saved.toString());
        var p = Players.player(null, Players.DEFAULT_BOT).select(Players.DEFAULT_BOT, "OldSave", null, null, "custom:2", null, 2);
        var spec = RosterFixtures.resolve(p, new Players.Entries(reread), n -> false, s -> false);
        var profile = Players.resolveHabits(spec, new java.util.UUID(1, 2), 3, null).profile();
        assertEquals(1, profile.need("invisibility.renew"));
        assertThrows(IllegalArgumentException.class, () -> new Styles.Style("bad", null, preset, Map.of("pearl", new JsonPrimitive(1)), Map.of(), List.of()),
                "only the retired leaves are tolerated, not a bare group");
        for (String typo : List.of("descend.typo", "pearl.use", "choiceJitter.items.9"))
            assertThrows(IllegalArgumentException.class, () -> new Styles.Style("bad", null, preset, Map.of(typo, new JsonPrimitive(1)), Map.of(), List.of()), typo);
    }

    @Test
    void botsBecomePlayers() {
        var bot = PresetCatalog.bots().get("preset:troop:null_soldier.spoke");
        Players.Player preset = BotEntries.toPlayer(bot);
        assertEquals("preset:troop:null_soldier.spoke", preset.style());
        assertEquals("preset:troop:null_soldier", preset.proficiency());
        assertEquals(List.of("troop:null_soldier.spoke"), preset.kit().labels());
        assertEquals(List.of("null"), preset.skin().labels());
        assertEquals(PresetCatalog.PRESET + NameRules.DEFAULT, preset.naming(), "preset: naming stays a built-in ref");
        for (String name : new String[]{null, "bad name"})
            assertThrows(IllegalArgumentException.class, () -> new BotEntries.Bot("x", name, null, bot.kit(), bot.skin(), bot.styleRef().id(), bot.proficiencyRef().id()));
        assertThrows(IllegalArgumentException.class, () -> new BotEntries.Bot("x", "Hero", "preset:alnum", bot.kit(), bot.skin(), bot.styleRef().id(), bot.proficiencyRef().id()));
    }

    @Test
    void styleOverridesUseDefaultLeavesBeyondTheDisplayList() {
        String key = "spacing.hitDistance";
        assertFalse(RosterFixtures.habitKeys().contains(key));
        var row = JsonParser.parseString("""
                {"habits":{"spacing.hitDistance":2.25, "mace.swapLead":"afterJump",
                  "spacing.hitTolerance":0.3, "strafe.keepDistance.0":2.5, "view.fov":95}}
                """).getAsJsonObject();
        var preset = PresetCatalog.style("preset:neutral", row);
        assertEquals(2.25, preset.habits().get(key));
        var style = new Styles.Style("gym", null, Players.DEFAULT_BOT, EntryStore.styleHabits(row), Map.of(), List.of());
        var p = Players.player(null, Players.DEFAULT_BOT).select(Players.DEFAULT_BOT, "GymTest", null, null, "custom:1", null, 2);
        var spec = RosterFixtures.resolve(p, entries(EntryStore.STYLES, style), n -> false, s -> false);
        var profile = Players.resolveHabits(spec, new java.util.UUID(1, 2), 3, null).profile();
        assertEquals(2.25, profile.need(key));
        assertEquals(0.3, profile.need("spacing.hitTolerance"));
        assertEquals(2.5, profile.need("strafe.keepDistance.0"));
        assertEquals(95, profile.need("view.fov"));
        assertEquals("afterJump", profile.str("mace.swapLead", null));
        for (String bad : List.of("spacing", "spacing.typo", "spacing.hitDistance.perUnit.mu", "spacing.hitDistance.status")) {
            row.getAsJsonObject("habits").addProperty(bad, 1);
            assertTrue(assertThrows(IllegalArgumentException.class, () -> PresetCatalog.style("preset:neutral", row)).getMessage().contains(bad));
            assertTrue(assertThrows(IllegalArgumentException.class, () -> new Styles.Style("bad", null, Players.DEFAULT_BOT,
                    EntryStore.styleHabits(row), Map.of(), List.of())).getMessage().contains(bad));
            row.getAsJsonObject("habits").remove(bad);
        }
    }

    /** (d) 短清单的键都在 defaults.json 的 habits 里 */
    @Test
    void shortListHabitsExistInDefaults() {
        JsonObject habits = ContentRegistry.get().defaultsBlock("habits");
        assertEquals(11, RosterFixtures.habitKeys().size());
        assertEquals(RosterFixtures.habitKeys().size(), new java.util.HashSet<>(RosterFixtures.habitKeys()).size());
        for (String key : RosterFixtures.habitKeys()) {
            if (habits.getAsJsonObject("mace").getAsJsonObject("draw").getAsJsonObject("habits").has(key)) continue;
            JsonElement at = habits;
            for (String seg : key.split("\\.")) at = at != null && at.isJsonObject() ? at.getAsJsonObject().get(seg) : null;
            assertNotNull(at, key + " is not in defaults.json habits");
        }
    }
}
