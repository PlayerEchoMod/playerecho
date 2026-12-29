package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.brain.core.Rng;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import static io.github.noncontextual.playerecho.army.EntryStore.*;
import static org.junit.jupiter.api.Assertions.*;

/** protocols_1214 §1.2 引用分派、§2–§4 三类数据包文件、§9 整轮发布与重载 */
class PackDefsTest {
    private static final Predicate<String> NO_KITS = id -> false;
    static final String WATCH = """
            {"format":1,"name":"码头巡卫","naming":"preset:alnum",
             "kit":{"start":"main","symbols":{"main":[{"w":3,"seq":[{"kit":"preset:troop:null_soldier.spoke"}]},{"w":1,"seq":[{"kit":"preset:troop:null_general.spoke"}]}]}},
             "skin":"preset:null",
             "playerecho:":{"style":"harbor:patrol","proficiency":"harbor:trained"}}""";
    static final String PATROL = """
            {"format":1,"name":"近岸巡逻","icon":"minecraft:compass",
             "playerecho:":{"base":"preset:neutral",
               "habits":{"follow.absentFree":{"dist":"uniform","lo":200,"hi":400,"int":true}},
               "prefs":{"engage.critTiming":0.8},"actions":[]}}""";
    static final String TRAINED = """
            {"format":1,"name":"熟手","icon":"minecraft:book",
             "playerecho:":{"base":{"dist":"empirical","values":{"1":1,"2":3,"3":1}},"all":0,"skills":{"reaction":1,"bridge":-1}}}""";

    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @AfterEach
    void clear() {
        PackDefs.clear();
    }

    private static PackDefs.Source src(Table<?> t, String ref, String text) {
        return new PackDefs.Source("port-map", t, ref, text);
    }

    private static List<PackDefs.Source> harbor() {
        return new ArrayList<>(List.of(src(BOTS, "harbor:watch", WATCH), src(STYLES, "harbor:patrol", PATROL), src(PROFICIENCIES, "harbor:trained", TRAINED)));
    }

    private static List<String> problems(List<PackDefs.Source> sources) {
        return PackDefs.compile(sources, NO_KITS).problems();
    }

    private static String only(List<PackDefs.Source> sources) {
        var p = problems(sources);
        assertEquals(1, p.size(), p.toString());
        return p.getFirst();
    }

    @Test void retiredHabitAndPrefKeysInAPackStyleAreDropped() {
        var sources = harbor();
        sources.set(1, src(STYLES, "harbor:patrol", PATROL.replace("\"prefs\":{", "\"prefs\":{\"escape.w.pearlThrow:escape\":2,")
                .replace("\"habits\":{", "\"habits\":{\"pearl.arc\":\"low\",\"descend.order\":\"elytra,pearl\",")));
        assertEquals(List.of(), PackDefs.apply(sources, NO_KITS));
        var style = Players.Entries.NONE.style("harbor:patrol");
        assertEquals(java.util.Set.of("follow.absentFree"), style.habits().keySet());
        assertEquals(java.util.Set.of("engage.critTiming"), style.prefs().keySet());
        assertNotNull(Styles.resolve("harbor:patrol", Rng.seeded(1), Players.Entries.NONE::style));
    }

    @Test void designExamplesLoadAndResolveFromEveryEntry() {
        assertEquals(List.of(), PackDefs.apply(harbor(), NO_KITS));
        var none = Players.Entries.NONE;
        var bot = none.bot("harbor:watch");
        assertEquals("码头巡卫", bot.name());
        assertEquals("harbor:patrol", bot.styleRef().id());
        assertEquals("近岸巡逻", none.style("harbor:patrol").name());
        assertEquals(1, none.proficiency("harbor:trained").skills().get("reaction"));
        assertNull(none.styleProblem("harbor:patrol"));
        assertNull(none.problem(Players.player(null, "harbor:watch")));
        var resolved = Styles.resolve("harbor:patrol", Rng.seeded(1), none::style);
        assertNotNull(resolved);
        double absent = (Double) resolved.habits().get("follow.absentFree");
        assertTrue(absent >= 200 && absent <= 400 && absent == Math.rint(absent));
        assertTrue(PresetCatalog.presets(BOTS).stream().anyMatch(e -> e.key().id().equals("harbor:watch") && !e.custom()));
        assertTrue(PresetCatalog.presets(STYLES).stream().anyMatch(e -> e.key().id().equals("harbor:patrol") && e.name().equals("近岸巡逻")));
        var opts = BotSelection.suggest(List.of("style", ""), List.of("style"), t -> List.of());
        assertTrue(opts.contains("harbor:patrol"), opts.toString());
    }

    @Test void privateRowsMayReferencePackDefinitions() {
        PackDefs.apply(harbor(), NO_KITS);
        var root = new JsonObject();
        assertEquals(1, add(root, STYLES, new Styles.Style("派生", null, "harbor:patrol", java.util.Map.of(), java.util.Map.of(), List.of())));
        var bot = new BotEntries.Bot("b", null, "preset:alnum", new com.google.gson.JsonPrimitive("preset:troop:null_soldier.spoke"),
                new com.google.gson.JsonPrimitive("preset:vanilla"), "custom:1", "harbor:trained");
        assertEquals(1, add(root, BOTS, bot));
        var chain = Styles.chain("custom:1", new Players.Entries(root)::style);
        assertEquals(List.of("custom:1", "harbor:patrol", "preset:neutral"), chain.stream().map(Styles.Layer::ref).toList());
    }

    @Test void referencePrecedenceNeverFallsBackAcrossSources() {
        var sources = harbor();
        sources.add(src(STYLES, "troop:null_soldier.spoke", PATROL.replace("近岸巡逻", "冒名")));
        PackDefs.apply(sources, NO_KITS);
        var none = Players.Entries.NONE;
        assertEquals("冒名", none.style("troop:null_soldier.spoke").name());
        assertNull(none.style("preset:troop:null_soldier.spoke"), "preset: only reads the built-in table");
        assertNotNull(PresetCatalog.styles().get("preset:troop:null_soldier.spoke"));
        assertNull(none.bot("harbor:patrol"), "same id under another type is independent");
        assertNull(none.bot("custom:1"), "custom: needs a partition");
        assertNull(none.bot("preset:harbor:watch"));
        assertFalse(PresetCatalog.isRef("preset:custom:3"));
        assertFalse(PresetCatalog.isRef("harbor:../x"));
        assertFalse(PresetCatalog.isRef("local:e1"));
        assertTrue(PresetCatalog.isRef("harbor:north/watch"));
    }

    @Test void reloadReplacesTheWholeCatalogAndFailureKeepsTheLastGoodOne() {
        PackDefs.apply(harbor(), NO_KITS);
        var next = List.of(src(STYLES, "harbor:night", PATROL.replace("近岸巡逻", "夜巡")));
        assertEquals(List.of(), PackDefs.apply(next, NO_KITS));
        assertNull(PackDefs.bot("harbor:watch"));
        assertNull(PackDefs.style("harbor:patrol"));
        assertEquals("夜巡", PackDefs.style("harbor:night").name());
        var broken = List.of(src(STYLES, "harbor:other", PATROL), src(BOTS, "harbor:bad", "{\"format\":2}"));
        assertEquals(1, PackDefs.apply(broken, NO_KITS).size());
        assertNull(PackDefs.style("harbor:other"), "nothing from a failed round is published");
        assertNotNull(PackDefs.style("harbor:night"));
        PackDefs.clear();
        assertNull(PackDefs.style("harbor:night"));
    }

    @Test void badFilesAreReportedWithPackPathAndCode() {
        var s = harbor();
        s.set(0, src(BOTS, "harbor:watch", WATCH.replace("\"format\":1", "\"format\":2")));
        assertEquals("port-map data/harbor/playerecho/bots/watch.json $.format [FORMAT] 只支持 format 1，收到 2", only(s));
        s.set(0, src(BOTS, "harbor:watch", WATCH.replace("\"skin\"", "\"skni\"")));
        assertTrue(only(s).contains("[UNKNOWN]"));
        s.set(0, src(BOTS, "harbor:watch", WATCH.replace("\"name\":\"码头巡卫\"", "\"name\":\"码头巡卫\",\"name\":\"x\"")));
        assertTrue(only(s).contains("[FORMAT]"));
        s.set(0, src(BOTS, "harbor:watch", WATCH.replace("\"naming\":\"preset:alnum\"", "\"nick\":\"Watch\",\"naming\":\"preset:alnum\"")));
        assertTrue(only(s).contains("[FIELD]"));
        s.set(0, src(BOTS, "harbor:watch", WATCH.replace("preset:troop:null_general.spoke", "harbor:missing")));
        assertEquals("port-map data/harbor/playerecho/bots/watch.json $.kit[1] [REF] 找不到 kit harbor:missing", only(s));
        s.set(0, src(BOTS, "harbor:watch", WATCH.replace("\"style\":\"harbor:patrol\"", "\"style\":\"custom:7\"")));
        assertTrue(only(s).contains("$[\"playerecho:\"].style [SCOPE]"), only(s));
        s.set(0, src(BOTS, "harbor:watch", WATCH.replace("preset:troop:null_general.spoke", "preset:dev_leader")));
        assertTrue(only(s).contains("[SCOPE]"));
        s.set(0, src(BOTS, "harbor:watch", WATCH.replace("\"w\":1", "\"w\":-1")));
        assertTrue(only(s).contains("[FIELD]"));
        s.set(0, src(BOTS, "harbor:watch", "{not json"));
        assertTrue(only(s).contains("[FORMAT]"));
        s.set(0, src(BOTS, "preset:watch", WATCH));
        assertTrue(only(s).contains("[SCOPE]"));
        s.set(0, src(BOTS, "harbor:watch", null));
        assertTrue(only(s).contains("[FORMAT]"));
    }

    @Test void kitReferencesReachDataPackKits() {
        var s = harbor();
        s.set(0, src(BOTS, "harbor:watch", WATCH.replace("preset:troop:null_general.spoke", "harbor:crate")));
        assertEquals(List.of(), PackDefs.compile(s, "harbor:crate"::equals).problems());
    }

    @Test void stylesRejectCyclesDepthAndUnknownVocabulary() {
        var s = harbor();
        s.add(src(STYLES, "harbor:a", PATROL.replace("preset:neutral", "harbor:b")));
        s.add(src(STYLES, "harbor:b", PATROL.replace("preset:neutral", "harbor:a")));
        var p = problems(s);
        assertEquals(2, p.size(), p.toString());
        assertTrue(p.getFirst().contains("[CYCLE]") && p.getFirst().contains("harbor:a → harbor:b → harbor:a"), p.getFirst());

        List<PackDefs.Source> deep = harbor();
        for (int i = 1; i <= 16; i++) deep.add(src(STYLES, "harbor:d" + i, PATROL.replace("preset:neutral", i == 1 ? "preset:neutral" : "harbor:d" + (i - 1))));
        assertEquals(List.of(), problems(deep), "16 derived layers are allowed");
        deep.add(src(STYLES, "harbor:d17", PATROL.replace("preset:neutral", "harbor:d16")));
        assertTrue(only(deep).contains("[DEPTH]"));

        s = harbor();
        s.set(1, src(STYLES, "harbor:patrol", PATROL.replace("engage.critTiming", "engage.crti")));
        assertTrue(only(s).contains("[FIELD]"));
        s.set(1, src(STYLES, "harbor:patrol", PATROL.replace("\"lo\":200", "\"lo\":500")));
        assertTrue(only(s).contains("[FIELD]"), only(s));
        s.set(1, src(STYLES, "harbor:patrol", PATROL.replace("\"actions\":[]", "\"actions\":[\"fly\"]")));
        assertTrue(only(s).contains("[FIELD]"));
        s.set(1, src(STYLES, "harbor:patrol", PATROL.replace("minecraft:compass", "minecraft:barrier")));
        assertTrue(only(s).contains("$.icon [ICON]"));
        s.set(1, src(STYLES, "harbor:patrol", PATROL.replace("\"base\":\"preset:neutral\"", "\"base\":\"preset:nobody\"")));
        assertTrue(only(s).contains("[REF]"));
    }

    @Test void proficiencyRequiresBaseAndKnownSkills() {
        var s = harbor();
        s.set(2, src(PROFICIENCIES, "harbor:trained", TRAINED.replace("\"base\":{\"dist\":\"empirical\",\"values\":{\"1\":1,\"2\":3,\"3\":1}},", "")));
        assertTrue(only(s).contains("$[\"playerecho:\"].base [FIELD]"), only(s));
        s.set(2, src(PROFICIENCIES, "harbor:trained", TRAINED.replace("reaction", "reacton")));
        assertTrue(only(s).contains("reacton"));
        s.set(2, src(PROFICIENCIES, "harbor:trained", TRAINED.replace("\"reaction\":1", "\"reaction\":5")));
        assertTrue(only(s).contains("[FIELD]"));
        s.set(2, src(PROFICIENCIES, "harbor:trained", TRAINED.replace("\"3\":1}", "\"6\":1}")));
        assertTrue(only(s).contains("[FIELD]"));
        s.set(2, src(PROFICIENCIES, "harbor:trained", TRAINED.replace("\"all\":0", "\"all\":0.5")));
        assertTrue(only(s).contains("[FIELD]"));
        s.set(2, src(PROFICIENCIES, "harbor:trained", TRAINED.replace("\"all\":0", "\"tier\":1")));
        assertTrue(only(s).contains("[UNKNOWN]"));
    }

    @Test void decodeEncodeRoundTripIsStable() {
        PackDefs.apply(harbor(), NO_KITS);
        for (var e : List.of(java.util.Map.entry(BOTS, (Object) PackDefs.bot("harbor:watch")), java.util.Map.entry(STYLES, (Object) PackDefs.style("harbor:patrol")),
                java.util.Map.entry(PROFICIENCIES, (Object) PackDefs.proficiency("harbor:trained")))) {
            JsonObject once = encode(e.getKey(), e.getValue());
            JsonObject twice = encode(e.getKey(), e.getKey().decode().apply(once));
            assertEquals(once, twice, e.getKey().key());
        }
        var kit = BOTS.encode().apply(PackDefs.bot("harbor:watch")).get("kit");
        assertEquals(JsonParser.parseString(WATCH).getAsJsonObject().get("kit"), kit, "group order and weights survive");
    }

    @Test void privateStyleOnTopOfA16LayerPackChainIsRejectedBeforeSpawn() {
        List<PackDefs.Source> deep = harbor();
        for (int i = 1; i <= 16; i++) deep.add(src(STYLES, "harbor:d" + i, PATROL.replace("preset:neutral", i == 1 ? "preset:neutral" : "harbor:d" + (i - 1))));
        assertEquals(List.of(), PackDefs.apply(deep, NO_KITS));
        var root = new JsonObject();
        assertEquals(0, add(root, STYLES, new Styles.Style("17", null, "harbor:d16", java.util.Map.of(), java.util.Map.of(), List.of())));
        assertEquals(1, add(root, STYLES, new Styles.Style("ok", null, "harbor:d15", java.util.Map.of(), java.util.Map.of(), List.of())));
        assertNull(new Players.Entries(root).styleProblem("custom:1"));
        assertNull(Players.Entries.NONE.styleProblem("harbor:d16"));
    }

    @Test void distributionsAndPreferenceProductsAreCheckedAtLoad() {
        var s = harbor();
        for (String dist : List.of("{\"dist\":\"uniform\",\"lo\":0,\"hi\":2147483647,\"int\":true}",
                "{\"dist\":\"uniform\",\"lo\":0.5,\"hi\":3,\"int\":true}",
                "{\"dist\":\"empirical\",\"values\":{\"200\":0,\"300\":0}}",
                "{\"dist\":\"empirical\",\"values\":{\"200\":-1,\"300\":2}}",
                "{\"dist\":\"empirical\",\"values\":{\"200\":1,\"200.0\":1}}")) {
            s.set(1, src(STYLES, "harbor:patrol", PATROL.replace("{\"dist\":\"uniform\",\"lo\":200,\"hi\":400,\"int\":true}", dist)));
            assertTrue(only(s).contains("[FIELD]"), dist + " " + only(s));
        }
        s = harbor();
        s.set(1, src(STYLES, "harbor:patrol", PATROL.replace("0.8", "1e308")));
        s.add(src(STYLES, "harbor:twice", PATROL.replace("0.8", "1e308").replace("preset:neutral", "harbor:patrol")));
        assertTrue(only(s).contains("styles/twice.json $[\"playerecho:\"].prefs [RANGE]"), only(s));
    }

    @Test void brainFieldsOutsideTheBlockNullsAndLegacyNicksAreRejected() {
        var s = harbor();
        s.set(2, src(PROFICIENCIES, "harbor:trained", "{\"format\":1,\"name\":\"x\",\"base\":1,\"playerecho:\":{}}"));
        assertTrue(only(s).contains("$.base [FIELD]"), only(s));
        s = harbor();
        s.set(0, src(BOTS, "harbor:watch", WATCH.replace("\"skin\":\"preset:null\",", "\"skin\":\"preset:null\",\"style\":\"harbor:patrol\",")));
        assertTrue(only(s).contains("$.style [FIELD]"), only(s));
        s.set(0, src(BOTS, "harbor:watch", WATCH.replace("\"naming\":\"preset:alnum\"", "\"nick\":null,\"naming\":\"preset:alnum\"")));
        assertTrue(only(s).contains("$.nick [FIELD]"), only(s));
        s.set(0, src(BOTS, "harbor:watch", WATCH.replace("\"naming\":\"preset:alnum\"", "\"nick\":\"spongsandwillsion\"")));
        assertTrue(only(s).contains("[FIELD]"), only(s));
        assertFalse(PresetCatalog.isRef("..:x"));
        assertFalse(PresetCatalog.isRef(".:x"));
    }

    /** 公开协议暂存目录的示例包与代码同一口径；公开导出不含该目录，缺失则跳过 */
    @Test void publicExamplePackLoads() throws java.io.IOException {
        for (var pack : java.util.Map.of("bot", 4, "army", 5).entrySet()) {
            var data = java.nio.file.Path.of("docs/protocols_public/" + pack.getKey() + "/examples/data");
            org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.isDirectory(data));
            List<PackDefs.Source> sources = new ArrayList<>();
            for (Table<?> t : PackDefs.ALL) {
                var dir = data.resolve("example/playerecho").resolve(PackDefs.dir(t));
                if (!java.nio.file.Files.isDirectory(dir)) continue;
                try (var files = java.nio.file.Files.list(dir)) {
                    for (var f : files.sorted().toList()) {
                        String name = f.getFileName().toString();
                        sources.add(new PackDefs.Source("examples", t, "example:" + name.substring(0, name.length() - 5), java.nio.file.Files.readString(f)));
                    }
                }
            }
            assertEquals(pack.getValue(), sources.size(), pack.getKey());
            assertEquals(List.of(), problems(sources), pack.getKey());
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> JsonObject encode(Table<T> t, Object v) {
        return t.encode().apply((T) v);
    }

    /** 皮肤库引用 library:GuardA（文件名可有大写）合法，不再被小写资源名检查拒绝；单写与皮肤池都过 */
    @Test void libraryRefsWithCapitalsPass() {
        for (String skin : List.of("\"library:GuardA\"", "[\"library:GuardA\",\"preset:vanilla\"]")) {
            var s = harbor();
            s.set(0, src(BOTS, "harbor:watch", WATCH.replace("\"skin\":\"preset:null\"", "\"skin\":" + skin)));
            assertEquals(List.of(), problems(s), skin);
        }
    }

    /** HEADER1219：各类型共用抬头 */
    @Test void packEntriesShareOneHeader() {
        String style = """
                {"format":1,"name":{"zh_cn":"巡逻","en_us":"Patrol"},"icon":"minecraft:compass","group":"港口","era":"%s",
                 "playerecho:":{"base":"preset:neutral","habits":{},"prefs":{},"actions":[]}}""";
        assertEquals(List.of(), PackDefs.apply(List.of(src(STYLES, "harbor:a", style.formatted("冬")), src(STYLES, "harbor:b", style.formatted("夏"))), NO_KITS));
        var header = PackDefs.header(STYLES, "harbor:a");
        assertEquals("巡逻", header.name("zh_cn"));
        assertEquals("Patrol", header.name("fr_fr"));
        assertEquals("minecraft:compass", header.icon());
        var rows = PresetCatalog.presets(STYLES).stream().filter(e -> e.key().id().startsWith("harbor:")).toList();
        assertEquals(List.of("Patrol（冬）", "Patrol（夏）"), rows.stream().map(PresetCatalog.Entry::name).sorted().toList(), "重名的后面写时期");
        assertEquals(1, rows.stream().map(PresetCatalog.Entry::family).distinct().count(), "同 group 合成一格");
    }
}
