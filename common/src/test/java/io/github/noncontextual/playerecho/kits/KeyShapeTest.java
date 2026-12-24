package io.github.noncontextual.playerecho.kits;

import io.github.noncontextual.playerecho.army.PresetCatalog;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ontology §2：内置键的形状、按类型分的旧键别名、代码里不再写旧键 */
class KeyShapeTest {
    private static final Pattern XXX = Pattern.compile("[A-Za-z0-9_]{1,16}");
    private static final Pattern KEY = Pattern.compile("(person|troop|mctiers):([A-Za-z0-9_]+)(\\.([a-z0-9_]+))?");
    /** 不属于谁的保留键：中性打法 / 熟练度、开发者领袖、不分阵营的起名生成器（作者 12-17） */
    private static final Set<String> RESERVED = Set.of("neutral", "dev_leader", "alnum", "underscored", "letters", "smp");
    /** key_map_1217 审过的两个超 16 字符的 XXX（17 字符），待作者定名；新增的一律不许超 */
    private static final Set<String> LONG_XXX = Set.of("spongsandwillsion", "null_wraith_spear");

    private static void shape(String type, String id, boolean needsY) {
        if (RESERVED.contains(id)) return;
        Matcher m = KEY.matcher(id);
        assertTrue(m.matches(), type + " " + id);
        assertTrue(XXX.matcher(m.group(2)).matches() || LONG_XXX.contains(m.group(2)), type + " " + id + ": XXX");
        if (needsY) assertTrue(m.group(4) != null, type + " " + id + ": no .Y");
    }

    private static List<String> ids(Map<String, ?> refs) {
        return refs.keySet().stream().map(r -> r.substring(KitIds.PRESET.length())).toList();
    }

    @Test
    void builtinKeysHaveTheOntologyShape() {
        for (String id : Kits.allBuiltinIds()) shape("kit", id, true);
        shape("kit", KitPacks.DEV_LEADER, true);
        for (String id : ids(PresetCatalog.bots())) shape("bot", id, true);
        for (String id : ids(PresetCatalog.styles())) shape("style", id, false);
        for (String id : ids(PresetCatalog.proficiencies())) shape("proficiency", id, false);
        for (String id : io.github.noncontextual.playerecho.army.NameRules.rules().keySet()) shape("naming", id, true);
    }

    @Test
    void aliasesAreTypedAndLandOnLiveKeys() {
        assertEquals("troop:law_elite.lettuce", KitIds.canonical(KitIds.Type.KIT, "law:commander"));
        assertEquals("preset:troop:law_commander", KitIds.ref(KitIds.Type.STYLE, "preset:law:commander"));
        assertEquals("preset:troop:law_commander", KitIds.ref(KitIds.Type.PROFICIENCY, "preset:law:commander"));
        assertEquals("preset:neutral", KitIds.ref(KitIds.Type.STYLE, "preset:soldier"));
        assertEquals("preset:troop:null_soldier", KitIds.ref(KitIds.Type.PROFICIENCY, "preset:soldier"));
        assertEquals("preset:troop:null_soldier.spoke", KitIds.ref(KitIds.Type.STYLE, "null/spoke/soldier"));
        assertEquals("preset:troop:null_commander", KitIds.ref(KitIds.Type.PROFICIENCY, "preset:commander"));
        assertEquals("person:underscore.null", KitIds.canonical(KitIds.Type.BOT, "person:_________"));
        assertEquals("preset:soldier", KitIds.ref(KitIds.Type.KIT, "preset:soldier"), "no guessing across types");
        assertEquals("custom:3", KitIds.ref(KitIds.Type.KIT, "custom:3"));

        Set<String> kits = new HashSet<>(Kits.allBuiltinIds());
        Map<KitIds.Type, List<String>> live = Map.of(KitIds.Type.KIT, List.copyOf(kits), KitIds.Type.BOT, ids(PresetCatalog.bots()),
                KitIds.Type.STYLE, ids(PresetCatalog.styles()), KitIds.Type.PROFICIENCY, ids(PresetCatalog.proficiencies()),
                KitIds.Type.NAMING, List.copyOf(io.github.noncontextual.playerecho.army.NameRules.rules().keySet()));
        for (var t : KitIds.Type.values())
            for (var e : KitIds.aliases(t).entrySet()) {
                assertTrue(live.get(t).contains(e.getValue()), t + " alias " + e.getKey() + " -> missing " + e.getValue());
                assertFalse(live.get(t).contains(e.getKey()), t + " old key " + e.getKey() + " is still live");
            }
    }

    @Test
    void codeNoLongerSpellsOldKeys() throws IOException {
        Set<String> old = new HashSet<>();
        for (var t : KitIds.Type.values())
            for (var e : KitIds.aliases(t).entrySet()) {
                old.add("\"" + KitIds.PRESET + e.getKey() + "\"");
                if (e.getKey().indexOf(':') > 0) old.add("\"" + e.getKey() + "\"");
            }
        // 拼接写法 family + ".<旧时期名>" 也算旧键：旧 kit 键的时期段里，现行键没有用到的
        Set<String> liveY = new HashSet<>();
        for (String id : Kits.allBuiltinIds()) if (id.indexOf('.') > 0) liveY.add(id.substring(id.lastIndexOf('.') + 1));
        for (String id : KitIds.aliases(KitIds.Type.KIT).keySet())
            if (id.indexOf('.') > 0 && !liveY.contains(id.substring(id.lastIndexOf('.') + 1))) old.add("\"" + id.substring(id.lastIndexOf('.')) + "\"");
        Set<String> allowed = Set.of("KitModifier.java:\".p\""); // 报错里的字段路径
        Pattern quoted = Pattern.compile("\"[^\"\\n]{1,80}\"");
        List<String> hits = new ArrayList<>();
        Path main = Path.of("common", "src", "main", "java");
        try (Stream<Path> files = Files.walk(main)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                Matcher m = quoted.matcher(Files.readString(p));
                while (m.find())
                    if (old.contains(m.group()) && !allowed.contains(p.getFileName() + ":" + m.group())) hits.add(p.getFileName() + " " + m.group());
            }
        }
        assertEquals(List.of(), hits);
    }

    /**
     * ontology §8 第 3 步：主代码不按人名 / kit 键 / Bot 键分支——资格问能力表，人物差异写进数据。
     * 名单 = 数据里出现的全部 person / troop 键（带不带 preset:）、人物 id 与固定名、两个 NULL 人物的昵称。
     * LEFTOVERS 是第 4 步（军衔表 / 时期 / 旧设置键）要清掉的已知字面量，清一个删一行；删了代码没删这行也会红
     */
    static final Set<String> LEFTOVERS = Set.of(
            "KitEraPage.java:troop:null_wraith",
            "Players.java:preset:troop:null_soldier.spoke", "SoloBots.java:troop:null_soldier.spoke",
            // 开发者工具的样板兵
            "DevTools.java:slicee", "DevTools.java:preset:person:slicee.null",
            // 旧设置键（存档 / 命令兼容）与 SMP 名字语法的词元
            "SettingKey.java:slicee", "SettingKey.java:underscore", "SmpNames.java:underscore",
            // Law 决战地图的坐标补丁（地图数据，不是行为分支）
            "LawFightPatches.java:FlameFrags", "LawFightPatches.java:Jaden_MAN", "LawFightPatches.java:LettuceK",
            "LawFightPatches.java:Marlowww", "LawFightPatches.java:MinuteTech", "LawFightPatches.java:Wemmbu",
            // 注释里举的例子
            "McTiers.java:mctiers:sword.standard");

    @Test
    void codeSpellsNoPersonNamesOrKitKeys() throws IOException {
        Set<String> names = new HashSet<>(Set.of("_________", "_slicee"));
        Pattern key = Pattern.compile("(preset:)?(person|troop|mctiers):[A-Za-z0-9_.\\-]+");
        Path data = Path.of("common", "src", "main", "resources", "fakesoldiers");
        try (Stream<Path> files = Files.walk(data)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".json")).toList()) {
                var root = com.google.gson.JsonParser.parseString(Files.readString(p));
                collect(root, key, names);
                if (p.getParent().getFileName().toString().equals("factions") && root.isJsonObject() && root.getAsJsonObject().has("persons"))
                    for (var e : root.getAsJsonObject().getAsJsonObject("persons").entrySet()) {
                        if (!e.getValue().isJsonObject()) continue;
                        names.add(e.getKey());
                        var n = e.getValue().getAsJsonObject().get("name");
                        if (n != null && n.isJsonPrimitive()) names.add(n.getAsString());
                    }
            }
        }
        for (String id : Kits.allBuiltinIds()) { names.add(id); names.add(KitIds.PRESET + id); }
        for (String ref : PresetCatalog.bots().keySet()) { names.add(ref); names.add(ref.substring(KitIds.PRESET.length())); }
        for (String k : List.copyOf(names)) {
            var m = KEY.matcher(k.startsWith(KitIds.PRESET) ? k.substring(KitIds.PRESET.length()) : k);
            if (m.matches() && m.group(1).equals("person")) names.add(m.group(2));
        }
        assertTrue(names.contains("preset:person:underscore.null") && names.contains("underscore") && names.contains("SpokeIsHere"), "名单收全了");
        Pattern quoted = Pattern.compile("\"([^\"\\n]{1,80})\"");
        Set<String> hits = new java.util.TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("common", "src", "main", "java"))) {
            for (Path p : files.filter(f -> f.toString().endsWith(".java") && !f.getFileName().toString().equals("KitIds.java")).toList()) {
                Matcher m = quoted.matcher(Files.readString(p));
                while (m.find()) if (names.contains(m.group(1))) hits.add(p.getFileName() + ":" + m.group(1));
            }
        }
        Set<String> fresh = new java.util.TreeSet<>(hits), stale = new java.util.TreeSet<>(LEFTOVERS);
        fresh.removeAll(LEFTOVERS);
        stale.removeAll(hits);
        assertEquals(Set.of(), fresh, "主代码新出现的人名 / kit 键：改成问能力表或写进数据");
        assertEquals(Set.of(), stale, "已清掉的遗留项：从 LEFTOVERS 删掉");
    }

    private static void collect(com.google.gson.JsonElement e, Pattern key, Set<String> out) {
        if (e.isJsonObject()) for (var en : e.getAsJsonObject().entrySet()) { if (key.matcher(en.getKey()).matches()) out.add(en.getKey()); collect(en.getValue(), key, out); }
        else if (e.isJsonArray()) for (var v : e.getAsJsonArray()) collect(v, key, out);
        else if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() && key.matcher(e.getAsString()).matches()) out.add(e.getAsString());
    }
}
