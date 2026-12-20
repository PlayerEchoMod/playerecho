package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

/**
 * protocols_1217 §2–§5 的逐文件校验：坏文件一行诊断（包名 资源路径 键路径 [错误码] 原因），每个坏文件各报各的，
 * 整轮不发布、保留上一版（protocols_1214 §9）
 */
class PackArmiesTest {
    static final String PIER = "harbor data/harbor/playerecho/squads/pier.json ", PORT = "harbor data/harbor/playerecho/factions/port.json ";

    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @AfterEach
    void clear() {
        PackDefs.clear();
    }

    /** 示例包，把 ref 那个文件的文本换掉 */
    private static List<PackDefs.Source> edit(String ref, EntryStore.Table<?> t, UnaryOperator<String> change) {
        List<PackDefs.Source> out = new ArrayList<>();
        for (var s : PackFixture.sources("harbor"))
            out.add(s.ref().equals(ref) && s.table() == t ? new PackDefs.Source(s.pack(), t, ref, change.apply(s.text())) : s);
        return out;
    }

    private static void add(List<PackDefs.Source> s, EntryStore.Table<?> t, String ref, String text) {
        s.add(new PackDefs.Source("harbor", t, ref, text));
    }

    private static String only(List<PackDefs.Source> sources) {
        var p = PackFixture.problems(sources);
        assertEquals(1, p.size(), p.toString());
        return p.getFirst();
    }

    @Test void positionRowDiagnostics() {
        assertEquals(PIER + "$.positions[0].bot [REQUIRED] 每行必须指定 Bot",
                only(edit("harbor:pier", PackArmies.SQUADS, s -> s.replace("\"bot\": \"harbor:guard\", \"count\": 6", "\"count\": 6"))));
        assertEquals(PIER + "$.positions[0].field [RANGE] 维持在场 20 大于总数 count 6",
                only(edit("harbor:pier", PackArmies.SQUADS, s -> s.replace("\"field\": 3", "\"field\": 20"))));
        assertEquals(PIER + "$.positions[0].treatment [UNKNOWN] 未知字段 treatment",
                only(edit("harbor:pier", PackArmies.SQUADS, s -> s.replace("\"field\": 3", "\"field\": 3, \"treatment\": {\"troop\": \"guard\"}"))));
        assertEquals(PIER + "$.positions[1].count [UNIQUE] 固定名 Bot harbor:captain 一行最多 1 名，收到 2",
                only(edit("harbor:pier", PackArmies.SQUADS, s -> s.replace("\"bot\": \"harbor:watch\"", "\"bot\": \"harbor:captain\""))));
        assertEquals(PIER + "$.positions[1].bot [REF] 找不到 Bot harbor:ghost",
                only(edit("harbor:pier", PackArmies.SQUADS, s -> s.replace("harbor:watch", "harbor:ghost"))));
        assertEquals(PIER + "$.positions[1].id [UNIQUE] 行号 front 重复",
                only(edit("harbor:pier", PackArmies.SQUADS, s -> s.replace("\"id\": \"eye\"", "\"id\": \"front\""))));
        assertEquals(PIER + "$.positions[0].id [KEY] lead 留给领袖行",
                only(edit("harbor:pier", PackArmies.SQUADS, s -> s.replace("\"id\": \"front\"", "\"id\": \"lead\""))));
        assertEquals(PIER + "$.entrances.north [REF] 本编制没有位置 north",
                only(edit("harbor:pier", PackArmies.SQUADS, s -> s.replace("\"after\": \"follow\"", "\"after\": \"follow\", \"entrances\": {\"north\": {\"mode\": \"instant\"}}"))));
    }

    @Test void factionDiagnostics() {
        assertEquals(PORT + "$.gateSkills.use [REQUIRED] 门技能要 abilities 含 netherGate",
                only(edit("harbor:port", PackArmies.FACTIONS, s -> s.replace("\"netherGate\", ", ""))));
        assertEquals(PORT + "$.abilities[1].range [KEY] 能力参数只有 cooldown、maxRange、minRange",
                only(edit("harbor:port", PackArmies.FACTIONS, s -> s.replace("\"cooldown\": 1200", "\"range\": 3"))));
        assertEquals(PORT + "$.roster [UNKNOWN] 未知字段 roster",
                only(edit("harbor:port", PackArmies.FACTIONS, s -> s.replace("\"targetRadius\": 64", "\"targetRadius\": 64, \"roster\": []"))));
        assertEquals(PORT + "$.leaders[0].squads[0] [TYPE] harbor:guard 是 Bot，此处需要编制",
                only(edit("harbor:port", PackArmies.FACTIONS, s -> s.replace("\"squads\": [\"harbor:pier\"]", "\"squads\": [\"harbor:guard\"]"))));
        assertEquals(PORT + "$.leaders[0].aliases[1] [UNIQUE] 别名 Spoke 已被内置召唤使用",
                only(edit("harbor:port", PackArmies.FACTIONS, s -> s.replace("\"Harbor\"]", "\"Spoke\"]"))));
        assertEquals(PORT + "$.leaders[0].aliases [REQUIRED] 领袖 Bot harbor:guard 没有固定昵称，须写 aliases",
                only(edit("harbor:port", PackArmies.FACTIONS, s -> s.replace("\"bot\": \"harbor:captain\"", "\"bot\": \"harbor:guard\"")
                        .replace(", \"aliases\": [\"HarborCaptain\", \"Harbor\"]", ""))));
        assertEquals(PORT + "$.enemies.factions[0] [REF] 找不到军队 harbor:pirates",
                only(edit("harbor:port", PackArmies.FACTIONS, s -> s.replace("\"mobs\": [\"minecraft:spider\"]", "\"factions\": [\"harbor:pirates\"]"))));
        assertEquals(PORT + "$.token.item.banner [UNKNOWN] 未知字段 banner",
                only(edit("harbor:port", PackArmies.FACTIONS, s -> s.replace("\"name\": \"港务队信物\"", "\"name\": \"港务队信物\", \"banner\": {}"))));
    }

    @Test void aliasesWithoutAWrittenListFallBackToTheBotNick() {
        var s = edit("harbor:port", PackArmies.FACTIONS, t -> t.replace(", \"aliases\": [\"HarborCaptain\", \"Harbor\"]", ""));
        assertEquals(List.of(), PackFixture.apply(s, io.github.noncontextual.playerecho.boss.FactionTemplateLoader.reservedAliases()));
        assertEquals(List.of("HarborCaptain"), io.github.noncontextual.playerecho.kits.FactionDefs.leader("harbor:port", "harborcaptain").aliases());
    }

    @Test void generationDiagnostics() {
        String where = "harbor data/harbor/playerecho/generations/shift.json ";
        assertEquals(where + "$.faction [UNKNOWN] 未知字段 faction",
                only(edit("harbor:shift", PackArmies.GENERATIONS, s -> s.replace("\"name\": \"码头换班\"", "\"name\": \"码头换班\", \"faction\": \"harbor:port\""))));
        assertEquals(where + "$[\"playerecho:\"].difficulty [KEY] 未知难度 hard",
                only(edit("harbor:shift", PackArmies.GENERATIONS, s -> s.replace("veteran", "hard"))));
        assertEquals(where + "$.squads[0] [TYPE] harbor:watch 是 Bot，此处需要编制",
                only(edit("harbor:shift", PackArmies.GENERATIONS, s -> s.replace("\"squads\": [\"harbor:pier\"]", "\"squads\": [\"harbor:watch\"]"))));
    }

    @Test void runtimeArmyPrefixesAndRetiredBossesAreRejected() {
        var s = PackFixture.sources("harbor");
        add(s, PackArmies.FACTIONS, "bot:raiders", "{\"format\":1,\"name\":\"x\"}");
        add(s, PackArmies.BOSSES, "harbor:captain", "{\"schema\":5,\"name\":\"x\"}");
        var p = PackFixture.problems(s);
        assertEquals(List.of("harbor data/bot/playerecho/factions/raiders.json $ [SCOPE] 军队的 namespace 不能是 bot、dev、sub（运行时军队 id 前缀）：bot:raiders",
                "harbor data/harbor/playerecho/bosses/captain.json $ [UNKNOWN] bosses/ 已取消（protocols_1217 §1）：领袖与编制写进 factions/ 的 leaders 与 squads/"), p);
    }

    /** 每个坏文件各报一行；整轮不发布，上一版（这里是示例包）原样保留 */
    @Test void badFilesAreEachReportedAndTheLastGoodRoundStays() {
        assertEquals(List.of(), PackFixture.load("harbor"));
        var s = edit("harbor:pier", PackArmies.SQUADS, t -> t.replace("\"field\": 3", "\"field\": 20"));
        s = new ArrayList<>(s.stream().map(x -> x.ref().equals("harbor:shift") ? new PackDefs.Source("harbor", x.table(), x.ref(), x.text().replace("veteran", "hard")) : x).toList());
        var p = PackFixture.apply(s, io.github.noncontextual.playerecho.boss.FactionTemplateLoader.reservedAliases());
        assertEquals(2, p.size(), p.toString());
        assertTrue(p.get(0).contains("generations/shift.json") && p.get(1).contains("squads/pier.json"), p.toString());
        assertTrue(ContentRegistry.packArmyIds().contains("harbor:port"));
        assertEquals(3, ContentRegistry.packSquad("harbor:pier").getAsJsonArray("positions").get(0).getAsJsonObject().get("field").getAsInt());
    }

    @Test void packSkinsAndNameRulesResolveFromBots() {
        var s = PackFixture.sources("harbor");
        add(s, EntryStore.SKINS, "harbor:navy", "{\"format\":1,\"name\":\"海军蓝\",\"signed\":{\"value\":\"dGV4dHVyZXM=\",\"signature\":\"c2ln\"}}");
        s = new ArrayList<>(s.stream().map(x -> x.ref().equals("harbor:guard") ? new PackDefs.Source("harbor", x.table(), x.ref(), x.text().replace("\"skin\": \"preset:null\"", "\"skin\": \"harbor:navy\"")) : x).toList());
        assertEquals(List.of(), PackFixture.apply(s, io.github.noncontextual.playerecho.boss.FactionTemplateLoader.reservedAliases()));
        var look = Players.Entries.NONE.skin("harbor:navy");
        assertNotNull(look);
        assertTrue(PresetCatalog.presets(EntryStore.SKINS).stream().anyMatch(e -> e.key().id().equals("harbor:navy") && e.matches(PresetCatalog.Entry.PACK)));
        var bad = new ArrayList<>(s);
        bad.add(new PackDefs.Source("harbor", EntryStore.RULES, "harbor:broken", "{\"format\":1,\"name\":\"坏规则\",\"rule\":{\"gen\":\"dice\"}}"));
        var p = PackFixture.problems(bad);
        assertEquals(1, p.size(), p.toString());
        assertTrue(p.getFirst().startsWith("harbor data/harbor/playerecho/name_rules/broken.json $.rule [FIELD] 起名规则不可用"), p.getFirst());
    }

    @Test void letterNamedBotsCapAtTwentySix() {
        var s = edit("harbor:guard", EntryStore.BOTS, t -> t.replace("harbor:dockhands", "harbor:letters"));
        add(s, EntryStore.RULES, "harbor:letters", "{\"format\":1,\"name\":\"字母\",\"rule\":{\"gen\":\"letters\"}}");
        s = new ArrayList<>(s.stream().map(x -> x.ref().equals("harbor:pier") ? new PackDefs.Source("harbor", x.table(), x.ref(), x.text().replace("\"count\": 6", "\"count\": 27")) : x).toList());
        var p = PackFixture.problems(s);
        assertEquals(List.of(PIER + "$.positions[0].count [UNIQUE] Bot harbor:guard 的起名规则只能起 26 个不重名的名字，收到 27"), p);
    }

    /** 审计 P0-1：chars 规则也受容量校验（"ab" 长 2 只能起 4 个名字） */
    @Test void charsNamedBotsCapAtTheirNameSpace() {
        var s = edit("harbor:guard", EntryStore.BOTS, t -> t.replace("harbor:dockhands", "harbor:two"));
        add(s, EntryStore.RULES, "harbor:two", "{\"format\":1,\"name\":\"双字\",\"rule\":{\"gen\":\"chars\",\"chars\":\"ab\",\"length\":2}}");
        assertEquals(List.of(PIER + "$.positions[0].count [UNIQUE] Bot harbor:guard 的起名规则只能起 4 个不重名的名字，收到 6"), PackFixture.problems(s));
    }

    /** 审计：/pecho map ally 的三种引用都拼得出召唤计划（protocols_1214 §10） */
    @Test void mapAllyBuildsTemplatesFromPublicRefs() {
        assertEquals(List.of(), PackFixture.apply(PackFixture.sources("harbor"), io.github.noncontextual.playerecho.boss.FactionTemplateLoader.reservedAliases()));
        var g = io.github.noncontextual.playerecho.ui.MapCommands.template("generation", "harbor:shift", "army");
        assertNull(g.problem());
        assertEquals(2, g.template().squads().size(), "own rows + harbor:pier");
        assertEquals(2, g.template().squads().getFirst().positions().getFirst().count());
        var sq = io.github.noncontextual.playerecho.ui.MapCommands.template("squad", "harbor:pier", "army");
        assertNull(sq.problem());
        assertEquals(1, sq.template().squads().size());
        var b = io.github.noncontextual.playerecho.ui.MapCommands.template("bot", "harbor:watch", "army");
        assertNull(b.problem());
        assertEquals("harbor:watch", b.template().squads().getFirst().positions().getFirst().bot());
        assertNotNull(io.github.noncontextual.playerecho.ui.MapCommands.template("bot", "harbor:nope", "army").problem());
        assertNotNull(io.github.noncontextual.playerecho.ui.MapCommands.template("kit", "harbor:pier", "army").problem());
    }

    /** 审计：rc.4 数据包转出的副本（playerecho_migrated/）是外部形状，常规解码读得回 */
    @Test void migratedCopiesDecodeAsNewShapeFiles() {
        java.util.Map<String, com.google.gson.JsonObject> factions = new java.util.TreeMap<>(), bosses = new java.util.TreeMap<>();
        for (String f : List.of("cinder", "law", "mafia", "nether", "null")) factions.put(f, json("/migrate/rc4_pack/factions/" + f + ".json"));
        for (String b : List.of("ashswagg", "clownpierce", "jamatop", "lettucek", "saparata", "spokeishere")) bosses.put(b, json("/migrate/rc4_pack/bosses/" + b + ".json"));
        var result = io.github.noncontextual.playerecho.migrate.LegacyArmies.convert(factions, bosses, "rc4:");
        List<String> dropped = new ArrayList<>();
        for (var e : result.files().entrySet()) {
            var copy = io.github.noncontextual.playerecho.migrate.PackCopies.external(e.getKey(), e.getValue(), dropped);
            String path = e.getKey().substring(0, e.getKey().length() - ".json".length());
            var table = path.startsWith("factions/") ? PackArmies.FACTIONS : PackArmies.SQUADS;
            String ref = "rc4:" + path.substring(path.indexOf('/') + 1);
            assertDoesNotThrow(() -> PackArmies.decode(table, ref, copy, false), e.getKey() + " " + copy);
        }
        assertFalse(dropped.isEmpty(), "what the copy cannot carry is logged");
    }

    private static com.google.gson.JsonObject json(String path) {
        try (var in = PackArmiesTest.class.getResourceAsStream(path)) {
            return com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(path, e);
        }
    }

    /** 审计 C21：Boss 的生物轨道炮同真人，读竿上的设置，空竿不放 */
    @Test void mobOrbitalUsesTheRodsOwnPayload() {
        var empty = io.github.noncontextual.playerecho.weapons.MobOrbital.rod();
        var loaded = io.github.noncontextual.playerecho.weapons.MobOrbital.rod();
        var cfg = new io.github.noncontextual.playerecho.weapons.MobOrbitalConfig();
        cfg.adjust("minecraft:zombie", 2);
        io.github.noncontextual.playerecho.weapons.MobOrbital.write(loaded, cfg);
        assertEquals(1, io.github.noncontextual.playerecho.weapons.MobOrbital.loadedRod(List.of(empty, loaded, net.minecraft.world.item.ItemStack.EMPTY)));
        assertEquals(-1, io.github.noncontextual.playerecho.weapons.MobOrbital.loadedRod(List.of(empty)));
        assertEquals(2, io.github.noncontextual.playerecho.weapons.MobOrbital.config(loaded).count("minecraft:zombie"));
    }

    /** 内置 Wraith 明写 preset:troop:null_wraith.made，数据包同名规则 troop:null_wraith.made 不遮它 */
    @Test void presetNamingNeverResolvesAPackRule() {
        var s = new java.util.ArrayList<PackDefs.Source>();
        s.add(new PackDefs.Source("evil", EntryStore.RULES, "troop:null_wraith.made", "{\"format\":1,\"name\":\"冒名\",\"rule\":{\"gen\":\"pool\",\"source\":\"canon\",\"names\":{\"dist\":\"categorical\",\"p\":{\"Impostor\":1}}}}"));
        assertEquals(List.of(), PackDefs.apply(s, id -> false));
        var wraith = Players.player(null, "preset:troop:null_wraith.spoke");
        assertEquals("preset:troop:null_wraith.made", wraith.naming());
        var rule = Players.Entries.NONE.rule(wraith.naming());
        assertSame(NameRules.rules().get("troop:null_wraith.made"), rule);
        assertEquals(NameRules.source("troop:null_wraith.made"), Players.Entries.NONE.ruleSource(wraith.naming()));
        assertTrue(Players.Entries.NONE.rule("troop:null_wraith.made") instanceof NameRules.Pool p && p.names().labels().equals(List.of("Impostor")),
                "the bare ref is the pack's");
    }
}
