package io.github.noncontextual.playerecho.migrate;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.kits.KitIds;
import io.github.noncontextual.playerecho.unit.Position;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ontology §8.1 迁移夹具：migrate/ 下是 rc.4（649803cbc）的真实旧形状（存档取自 12-16 的 rc.4 世界与 11-02 的 0.9.x 世界，UUID 与生成名已匿名），
 * 迁移结果与同名 .golden.json 逐字相等；对结果再跑一次没有改动；key_aliases.json 的每条别名都由生成的分区走一遍；
 * rc.4 内置 factions/ + bosses/ 经转换器得到的军队与编制与现行内置资源逐项比，差异只许是 rc4_armies.diff.txt 里声明的。
 * 基线缺失或不符时把今天的结果写到 build/migrate-golden/，确认后拷回 src/test/resources/migrate/
 */
class MigrationFixturesTest {
    private static final Path OUT = Path.of("build", "migrate-golden");

    static JsonObject resource(String path) {
        try (InputStream in = MigrationFixturesTest.class.getResourceAsStream(path)) {
            if (in == null) return null;
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException e) {
            throw new IllegalStateException(path, e);
        }
    }

    static String text(String path) {
        try (InputStream in = MigrationFixturesTest.class.getResourceAsStream(path)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException e) {
            throw new IllegalStateException(path, e);
        }
    }

    static String pretty(JsonElement e) {
        return new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeNulls().create().toJson(e) + "\n";
    }

    /** 名字 → 今天的结果；不符的全部写出后一次报错 */
    static void golden(String... pairs) throws IOException {
        List<String> bad = new ArrayList<>();
        for (int i = 0; i < pairs.length; i += 2) {
            String name = pairs[i], actual = pairs[i + 1];
            if (actual.equals(text("/migrate/" + name))) continue;
            Files.createDirectories(OUT);
            Files.writeString(OUT.resolve(name), actual, StandardCharsets.UTF_8);
            bad.add(name);
        }
        assertTrue(bad.isEmpty(), "迁移结果与 migrate/" + bad + " 不符（今天的结果在 " + OUT.toAbsolutePath() + "）");
    }

    @Test void worldSave() throws IOException {
        JsonObject root = resource("/migrate/world_rc4.json");
        Report first = Migrations.world(root, "world_rc4");
        golden("world_rc4.golden.json", pretty(root), "world_rc4.report.txt", report(first));
        assertNoLegacyShape(root, "world_rc4");
        positionsParse(root);
        assertIdempotent(root, r -> Migrations.world(r, "again"));
    }

    @Test void oldSquadTemplatesAndArmyDraftsKeepTheirTroops() {
        JsonObject root = JsonParser.parseString("""
                {"leaderTemplates":{"u":{"null":[{"name":"A","soldier":3,"general":1,"commander":0,"wraith":0,"persons":[]}]}},
                 "leaderOrders":{"nether":{"squads":[{"template":{"name":"B","soldier":5,"general":0,"commander":0,"persons":[],"owner":"u"}}]}},
                 "strikeSettings":{"u":{"armies":{"nether":{"soldiers":0,"counts":{"soldier":60},"persons":[]}}}}}""").getAsJsonObject();
        Migrations.world(root, "templates");
        var a = Position.read(root.getAsJsonObject("leaderTemplates").getAsJsonObject("u").getAsJsonArray("null").get(0).getAsJsonObject().getAsJsonArray("positions"), true);
        assertEquals(List.of(3, 1), a.stream().map(Position::count).toList());
        var b = root.getAsJsonObject("leaderOrders").getAsJsonObject("nether").getAsJsonArray("squads").get(0).getAsJsonObject().getAsJsonObject("template");
        assertEquals("u", b.get("owner").getAsString());
        var c = root.getAsJsonObject("strikeSettings").getAsJsonObject("u").getAsJsonObject("armies").getAsJsonObject("nether");
        for (JsonObject o : List.of(b, c)) for (var row : Position.read(o.getAsJsonArray("positions"), true))
            assertTrue(row.bot().contains("nether_soldier"), row.bot());
    }

    @Test void sharedSettings() throws IOException {
        JsonObject doc = resource("/migrate/config_scope_rc4.json");
        JsonObject settings = doc.getAsJsonObject("settings");
        Migrations.shared(settings, "config_scope_rc4");
        golden("config_scope_rc4.golden.json", pretty(doc));
        assertNoLegacyShape(settings, "config_scope_rc4");
        positionsParse(settings);
        assertIdempotent(settings, r -> Migrations.shared(r, "again"));
    }

    @Test void playerPartition() throws IOException {
        JsonObject root = resource("/migrate/player_rc4.json");
        Report first = Migrations.player(root, "player_rc4");
        golden("player_rc4.golden.json", pretty(root), "player_rc4.report.txt", report(first));
        assertNoLegacyShape(root, "player_rc4");
        positionsParse(root);
        assertIdempotent(root, r -> Migrations.player(r, "again"));
    }

    @Test void datapackFiles() throws IOException {
        JsonObject pack = resource("/migrate/pack_rc4.json");
        JsonObject out = new JsonObject();
        for (var e : pack.entrySet()) {
            if (e.getKey().startsWith("_")) continue;
            String type = e.getKey().split("/")[3];
            JsonObject before = e.getValue().getAsJsonObject();
            JsonObject now = PackMigration.convert(type, before);
            if (e.getKey().endsWith("current.json")) assertSame(before, now, "a file already in the current shape is returned as is (no log, no copy)");
            assertEquals(now, PackMigration.convert(type, now), "converting a converted file changes nothing: " + e.getKey());
            out.add(e.getKey(), now);
        }
        golden("pack_rc4.golden.json", pretty(out));
    }

    @Test void sharePack() throws IOException {
        JsonObject pack = resource("/migrate/sharepack_rc4.json");
        Report report = new Report("sharepack");
        JsonObject out = PackMigration.sharePack(pack, report);
        assertEquals(3, report.counts().get("分享条目"));
        golden("sharepack_rc4.golden.json", pretty(out));
        Report again = new Report("again");
        assertEquals(out, PackMigration.sharePack(out, again));
        assertTrue(again.counts().isEmpty());
    }

    /** 每条别名：引用换成现行键，且一份用到全部别名的分区迁移后不剩旧键 */
    @Test void everyAliasIsMigrated() {
        JsonObject root = new JsonObject();
        JsonObject overrides = new JsonObject();
        JsonArray bots = new JsonArray(), styles = new JsonArray();
        int no = 0;
        for (var e : KitIds.aliases(KitIds.Type.KIT).entrySet()) {
            assertEquals(KitIds.PRESET + e.getValue(), Legacy.ref(KitIds.Type.KIT, KitIds.PRESET + e.getKey()), "kit " + e.getKey());
            assertEquals(e.getValue(), Legacy.kitId(e.getKey()), "kit id " + e.getKey());
            overrides.add(e.getKey(), new JsonObject());
            JsonObject row = new JsonObject();
            row.addProperty("no", ++no);
            row.addProperty("kit", KitIds.PRESET + e.getKey());
            bots.add(row);
        }
        for (var e : KitIds.aliases(KitIds.Type.BOT).entrySet()) {
            assertEquals(KitIds.PRESET + e.getValue(), Legacy.ref(KitIds.Type.BOT, KitIds.PRESET + e.getKey()), "bot " + e.getKey());
            assertEquals("aux:" + KitIds.PRESET + e.getValue(), Legacy.aux("aux:" + KitIds.PRESET + e.getKey()), "aux " + e.getKey());
        }
        for (var e : KitIds.aliases(KitIds.Type.STYLE).entrySet()) {
            String written = e.getKey().indexOf('/') > 0 && e.getKey().indexOf(':') < 0 ? e.getKey() : KitIds.PRESET + e.getKey();
            assertEquals(KitIds.PRESET + e.getValue(), Legacy.ref(KitIds.Type.STYLE, written), "style " + e.getKey());
            JsonObject row = new JsonObject();
            row.addProperty("no", ++no);
            row.addProperty("style", KitIds.PRESET + e.getKey());
            bots.add(row);
            JsonObject style = new JsonObject();
            style.addProperty("no", no);
            style.addProperty("base", KitIds.PRESET + e.getKey());
            styles.add(style);
        }
        for (var e : KitIds.aliases(KitIds.Type.PROFICIENCY).entrySet()) {
            assertEquals(KitIds.PRESET + e.getValue(), Legacy.ref(KitIds.Type.PROFICIENCY, KitIds.PRESET + e.getKey()), "proficiency " + e.getKey());
            JsonObject row = new JsonObject();
            row.addProperty("no", ++no);
            row.addProperty("proficiency", KitIds.PRESET + e.getKey());
            bots.add(row);
        }
        JsonArray rules = new JsonArray();
        for (var e : KitIds.aliases(KitIds.Type.NAMING).entrySet()) {
            assertEquals(KitIds.PRESET + e.getValue(), Legacy.ref(KitIds.Type.NAMING, KitIds.PRESET + e.getKey()), "naming " + e.getKey());
            JsonObject row = new JsonObject();
            row.addProperty("no", ++no);
            row.addProperty("naming", KitIds.PRESET + e.getKey());
            bots.add(row);
        }
        // 旧 Wraith 池的位置（规则里写 names: "@wraith"）→ 现行内置池的副本
        rules.add(JsonParser.parseString("{\"no\": 1, \"name\": \"old\", \"rule\": {\"gen\": \"pool\", \"names\": \"@wraith\"}}"));
        JsonObject mix = new JsonObject();
        KitIds.aliases(KitIds.Type.KIT).keySet().forEach(k -> mix.addProperty(KitIds.PRESET + k, 1));
        JsonObject mixed = new JsonObject();
        mixed.addProperty("no", ++no);
        mixed.add("kit", mix);
        bots.add(mixed);
        root.add("kitOverrides", overrides);
        root.add("bots", table(bots));
        root.add("styles", table(styles));
        root.add("nameRules", table(rules));
        Migrations.player(root, "aliases");
        assertEquals(io.github.noncontextual.playerecho.army.NameRules.builtinRule(KitIds.canonical(KitIds.Type.NAMING, "pool")).get("names"),
                root.getAsJsonObject("nameRules").getAsJsonArray("rows").get(0).getAsJsonObject().getAsJsonObject("rule").get("names"));
        for (String key : root.getAsJsonObject("kitOverrides").keySet())
            assertFalse(KitIds.aliases(KitIds.Type.KIT).containsKey(key), "kitOverrides key left in the old shape: " + key);
        for (JsonElement raw : root.getAsJsonObject("bots").getAsJsonArray("rows")) {
            JsonObject row = raw.getAsJsonObject();
            check(row, "kit", KitIds.Type.KIT);
            check(row, "style", KitIds.Type.STYLE);
            check(row, "proficiency", KitIds.Type.PROFICIENCY);
            check(row, "naming", KitIds.Type.NAMING);
        }
        for (JsonElement raw : root.getAsJsonObject("styles").getAsJsonArray("rows")) check(raw.getAsJsonObject(), "base", KitIds.Type.STYLE);
    }

    private static JsonObject table(JsonArray rows) {
        JsonObject t = new JsonObject();
        t.addProperty("format", 1);
        t.addProperty("nextNo", rows.size() + 1);
        t.add("rows", rows);
        return t;
    }

    private static void check(JsonObject row, String field, KitIds.Type type) {
        if (row.get(field) instanceof JsonObject mix) {
            for (String k : mix.keySet()) {
                String id = k.substring(KitIds.PRESET.length());
                assertFalse(KitIds.aliases(type).containsKey(id) && !KitIds.aliases(type).get(id).equals(id), field + " key left as an old key: " + k);
            }
            return;
        }
        if (!(row.get(field) instanceof JsonPrimitive p)) return;
        String id = p.getAsString().substring(KitIds.PRESET.length());
        assertFalse(KitIds.aliases(type).containsKey(id) && !KitIds.aliases(type).get(id).equals(id), field + " left as an old key: " + p.getAsString());
    }

    /** rc.4 内置 factions/ + bosses/ 经转换器 → 军队 + 编制；与现行内置资源比，差异逐条写出并与声明表比 */
    @Test void rc4BuiltinsConvertToTheCurrentArmies() throws IOException {
        Map<String, JsonObject> factions = new TreeMap<>(), bosses = new TreeMap<>();
        for (String f : List.of("cinder", "law", "mafia", "nether", "null")) factions.put(f, resource("/migrate/rc4_pack/factions/" + f + ".json"));
        for (String b : List.of("ashswagg", "clownpierce", "flamefrags", "jamatop", "lettucek", "saparata", "spokeishere", "wemmbu"))
            bosses.put(b, resource("/migrate/rc4_pack/bosses/" + b + ".json"));
        LegacyArmies.Result result = LegacyArmies.convert(factions, bosses, KitIds.PRESET);
        JsonObject all = new JsonObject();
        result.files().forEach(all::add);
        JsonObject solo = new JsonObject();
        result.soloBots().forEach(solo::addProperty);
        all.add("_soloBots", solo);
        all.add("_dropped", Legacy.strings(result.dropped()));

        List<String> diffs = new ArrayList<>();
        for (var e : result.files().entrySet()) {
            JsonObject current = resource("/fakesoldiers/" + e.getKey());
            if (current == null) { diffs.add(e.getKey() + "\t没有对应的现行文件"); continue; }
            diff(e.getKey(), strip(e.getValue()), strip(current), diffs);
        }
        JsonObject aliases = resource("/fakesoldiers/key_aliases.json").getAsJsonObject("summonBots");
        for (var e : result.soloBots().entrySet())
            if (!(aliases.get(e.getKey()) instanceof JsonPrimitive p) || !p.getAsString().equals(e.getValue())) diffs.add("summonBots." + e.getKey() + "\t" + e.getValue() + " vs " + aliases.get(e.getKey()));
        golden("rc4_armies.golden.json", pretty(all), "rc4_armies.diff.txt", String.join("\n", diffs) + "\n");
        // 审计：玩家模板覆盖按 key_aliases.json mergedRows 改行号；表须与转换器并掉的预备行一致
        JsonObject merged = new JsonObject();
        result.merged().forEach((k, v) -> { JsonObject o = new JsonObject(); v.forEach(o::add); merged.add(k, o); });
        assertEquals(resource("/fakesoldiers/key_aliases.json").getAsJsonObject("mergedRows"), merged);
    }

    private static Map<String, JsonObject> rc4Factions() {
        Map<String, JsonObject> factions = new TreeMap<>();
        for (String f : List.of("cinder", "law", "mafia", "nether", "null")) factions.put(f, resource("/migrate/rc4_pack/factions/" + f + ".json"));
        return factions;
    }

    /** 审计：schema 4 的多队模板每队一份编制，领袖项带全部编制（不只转第一队） */
    @Test void multiSquadTemplatesKeepEverySquad() {
        JsonObject boss = resource("/migrate/rc4_pack/bosses/clownpierce.json");
        JsonObject second = boss.getAsJsonArray("squads").get(0).getAsJsonObject().deepCopy();
        JsonArray rows = new JsonArray();
        for (JsonElement r : second.getAsJsonArray("positions"))
            if (!r.getAsJsonObject().getAsJsonObject("value").getAsJsonObject("treatment").has("leader")) rows.add(r);
        second.add("positions", rows);
        boss.getAsJsonArray("squads").add(second);
        var result = LegacyArmies.convert(rc4Factions(), Map.of("clownpierce", boss), "rc4:");
        assertTrue(result.files().containsKey("squads/nether/clownpierce.json"));
        assertTrue(result.files().containsKey("squads/nether/clownpierce_2.json"), result.files().keySet().toString());
        JsonObject leader = result.files().get("factions/nether.json").getAsJsonArray("leaders").get(0).getAsJsonObject();
        assertEquals(Legacy.strings(List.of("rc4:nether/clownpierce", "rc4:nether/clownpierce_2")), leader.get("squads"));
        assertEquals("clownpierce", result.origin().get("squads/nether/clownpierce_2.json"));
        assertTrue(result.dropped().stream().noneMatch(d -> d.contains("只转第一队")), result.dropped().toString());
    }

    /** 审计：同一阵营三位领袖（排序比较器不再边比边删 _era）；空编队与坏文件只坏自己，别的照转 */
    @Test void conversionFailuresStayInTheirOwnFile() {
        JsonObject spoke = resource("/migrate/rc4_pack/bosses/spokeishere.json"), jamato = resource("/migrate/rc4_pack/bosses/jamatop.json");
        Map<String, JsonObject> bosses = new TreeMap<>();
        bosses.put("a", spoke);
        bosses.put("b", jamato);
        bosses.put("c", spoke.deepCopy());
        JsonObject empty = spoke.deepCopy();
        empty.add("squads", new JsonArray());
        bosses.put("d", empty);
        JsonObject broken = spoke.deepCopy();
        broken.getAsJsonArray("squads").get(0).getAsJsonObject().addProperty("positions", "oops");
        bosses.put("e", broken);
        var result = assertDoesNotThrow(() -> LegacyArmies.convert(rc4Factions(), bosses, "rc4:"));
        assertEquals(3, result.files().get("factions/null.json").getAsJsonArray("leaders").size());
        assertEquals(java.util.Set.of("bosses/e"), result.failed());
        assertTrue(result.dropped().stream().anyMatch(d -> d.startsWith("bosses/d.json")), result.dropped().toString());
        for (JsonElement l : result.files().get("factions/null.json").getAsJsonArray("leaders")) assertFalse(l.getAsJsonObject().has("_era"));
    }

    /** 审计：带 format 头的新形状文件哪怕误写了 ranks 也不当旧阵营（交给常规解码报错） */
    @Test void newShapeFilesAreNotLegacy() {
        assertFalse(LegacyArmies.legacyFaction(JsonParser.parseString("{\"format\":1,\"name\":\"A\",\"ranks\":{}}").getAsJsonObject()));
        assertTrue(LegacyArmies.legacyFaction(resource("/migrate/rc4_pack/factions/null.json")));
    }

    /** 审计：带本阵营前缀的兵种键沿用当前时期（rc.4 同此）；别的阵营前缀取那个阵营的第一个时期 */
    @Test void prefixedTroopKeepsTheEra() {
        assertEquals(Legacy.troop("null", "jamato", "soldier"), Legacy.troop("null", "jamato", "null/soldier", true));
        assertNotEquals(Legacy.troop("null", null, "soldier"), Legacy.troop("null", "jamato", "null/soldier", true));
        assertEquals(Legacy.troop("law", null, "lawman"), Legacy.troop("null", "jamato", "law/lawman", true));
    }

    /** 审计：迁移后的自建模板领袖配方不再带门技能；内置模板并掉的预备行的覆盖不再指向不存在的行 */
    @Test void migratedPartitionDropsGateSkillsAndRemapsMergedRows() {
        JsonObject root = resource("/migrate/player_rc4.json");
        Migrations.player(root, "player_rc4");
        String text = root.toString();
        for (String gate : Rows.GATE_SKILLS) assertFalse(text.contains("\"ability\":\"" + gate + "\""), gate);
        JsonObject spoke = root.getAsJsonObject(PlayerMigration.OVERRIDES).getAsJsonObject("templates").getAsJsonObject("spokeishere");
        JsonObject group = spoke.getAsJsonArray("squads").get(0).getAsJsonObject();
        for (JsonElement p : group.getAsJsonArray("positions")) assertNotEquals("r1", p.getAsJsonObject().get("id").getAsString());
        assertEquals("r1", group.getAsJsonArray("unmigrated").get(0).getAsJsonObject().get("id").getAsString(), "Bot change of a merged reserve row is kept aside, not lost");
        JsonObject countOnly = JsonParser.parseString("""
                {"factionOverrides":{"templates":{"spokeishere":{"squads":[{"positions":[{"id":"r1","value":{"count":4}}]}]}}}}""").getAsJsonObject();
        Migrations.player(countOnly, "count");
        JsonObject patch = countOnly.getAsJsonObject(PlayerMigration.OVERRIDES).getAsJsonObject("templates").getAsJsonObject("spokeishere")
                .getAsJsonArray("squads").get(0).getAsJsonObject().getAsJsonArray("positions").get(0).getAsJsonObject();
        assertEquals("m1", patch.get("id").getAsString());
        assertEquals(14 + 4, patch.getAsJsonObject("value").get("count").getAsInt(), "main 14 + reserve 4");
        assertIdempotent(countOnly, r -> Migrations.player(r, "again"));
    }

    private static JsonElement strip(JsonElement e) {
        if (e instanceof JsonObject o) {
            JsonObject out = new JsonObject();
            for (var x : new TreeMap<>(o.asMap()).entrySet()) if (!x.getKey().startsWith("_")) out.add(x.getKey(), strip(x.getValue()));
            return out;
        }
        if (e instanceof JsonArray a) {
            JsonArray out = new JsonArray();
            a.forEach(x -> out.add(strip(x)));
            return out;
        }
        return e;
    }

    private static void diff(String path, JsonElement got, JsonElement want, List<String> out) {
        if (got == null ? want == null : got.equals(want)) return;
        if (got instanceof JsonObject g && want instanceof JsonObject w) {
            var keys = new java.util.TreeSet<>(g.keySet());
            keys.addAll(w.keySet());
            for (String k : keys) diff(path + "." + k, g.get(k), w.get(k), out);
            return;
        }
        if (got instanceof JsonArray g && want instanceof JsonArray w && g.size() == w.size()) {
            for (int i = 0; i < g.size(); i++) diff(path + "[" + i + "]", g.get(i), w.get(i), out);
            return;
        }
        out.add(path + "\t转换 " + got + "\t现行 " + want);
    }

    private static String report(Report r) {
        StringBuilder sb = new StringBuilder();
        new TreeMap<>(r.counts()).forEach((k, v) -> sb.append(k).append('\t').append(v).append('\n'));
        r.unresolved().forEach(u -> sb.append("unresolved\t").append(u).append('\n'));
        return sb.toString();
    }

    private static void assertIdempotent(JsonObject migrated, java.util.function.Function<JsonObject, Report> again) {
        JsonObject copy = migrated.deepCopy();
        Report r = again.apply(copy);
        assertEquals(migrated, copy, "migrating a migrated record changes nothing");
        assertTrue(r.counts().isEmpty(), "second run reports no changes: " + r.counts());
    }

    /** 迁移后不剩 rc.4 的形状：位置行 value 外壳、treatment、nullEra、时期 era / period、roleSkills、schema 4 */
    private static void assertNoLegacyShape(JsonElement e, String path) {
        if (e instanceof JsonObject o) {
            for (String k : List.of("nullEra", "treatment", "period", "roleSkills", "rankFaction"))
                assertFalse(o.has(k), path + " still has " + k);
            if (o.get("schema") instanceof JsonPrimitive p && p.isNumber()) assertNotEquals(4, p.getAsInt(), path + " schema");
            if (o.get("positions") instanceof JsonArray rows)
                for (JsonElement row : rows) assertFalse(row instanceof JsonObject r && r.has("value") && !path.contains("factionOverrides"), path + ".positions in the rc.4 row shape");
            for (var x : o.entrySet()) if (!x.getKey().equals("unmigrated")) assertNoLegacyShape(x.getValue(), path + "." + x.getKey());
        } else if (e instanceof JsonArray a) for (int i = 0; i < a.size(); i++) assertNoLegacyShape(a.get(i), path + "[" + i + "]");
    }

    /** 迁移后的每份位置行都能被运行时读法（只认现行形状）读出 */
    private static void positionsParse(JsonElement e) {
        if (e instanceof JsonObject o) {
            if (o.get("positions") instanceof JsonArray rows && rows.size() > 0 && rows.get(0) instanceof JsonObject first && !first.has("value"))
                assertDoesNotThrow(() -> Position.read(rows, false), "positions " + rows);
            o.entrySet().forEach(x -> positionsParse(x.getValue()));
        } else if (e instanceof JsonArray a) a.forEach(MigrationFixturesTest::positionsParse);
    }

    /**
     * 3ed01ffec 起打开过的分区已是 v2，却可能有起名旧引用（naming: preset:pool、自建规则 names: "@wraith"）；
     * dataVersion 3 的这一步只改起名，其余字段不动，重跑不变；真实入口（Migrator.player）与测试入口同一条
     */
    @Test void v2PartitionGetsOnlyTheNamingStep() {
        JsonObject root = resource("/migrate/player_v2_naming.json"), before = root.deepCopy();
        Report report = Migrations.playerFrom(root, "player_v2_naming");
        assertEquals(io.github.noncontextual.playerecho.world.Migration.CURRENT, io.github.noncontextual.playerecho.world.Migration.version(root));
        assertEquals(3, io.github.noncontextual.playerecho.world.Migration.CURRENT);
        JsonArray bots = root.getAsJsonObject("bots").getAsJsonArray("rows");
        assertEquals("preset:" + KitIds.canonical(KitIds.Type.NAMING, "pool"), bots.get(0).getAsJsonObject().get("naming").getAsString());
        assertEquals("preset:troop:null_wraith.canon_spoke", bots.get(0).getAsJsonObject().get("naming").getAsString());
        assertEquals(before.getAsJsonObject("bots").getAsJsonArray("rows").get(1), bots.get(1), "only naming refs change");
        JsonObject rule = root.getAsJsonObject("nameRules").getAsJsonArray("rows").get(0).getAsJsonObject().getAsJsonObject("rule");
        assertEquals(KitIds.nameRules().getAsJsonObject(KitIds.canonical(KitIds.Type.NAMING, "pool")).get("names"), rule.get("names"));
        assertNotNull(report);
        JsonObject again = root.deepCopy();
        Migrations.playerFrom(again, "again");
        assertEquals(root, again, "idempotent");
        JsonObject live = before.deepCopy();
        assertTrue(new Migrations().player(java.util.UUID.randomUUID(), live));
        assertEquals(root, live, "the installed migrator runs the same step");
        JsonObject current = root.deepCopy();
        assertFalse(io.github.noncontextual.playerecho.world.Migration.version(current) < io.github.noncontextual.playerecho.world.Migration.CURRENT, "a v3 partition is not migrated again");
    }
}
