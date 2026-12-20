package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.PanelCell;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 术语门禁（docs/design/glossary.md）：面向玩家的文字里不许出现禁用词。禁用词、允许的写法、扫哪里都在 common/src/test/resources/terminology.json，
 * 术语表改了那里跟着改。Java 只做词法扫描（不编译）：字符串字面量与文本块，跳过注释和日志行，所以内部 id 里的禁用词也会判红——
 * 那种情况把写法加进 allow 并在术语表写理由。JSON 只看配置里列的键。失败信息逐条 file:line。
 */
class TerminologyGateTest {
    record Hit(String where, String word, String text) {
        @Override public String toString() { return where + "  「" + word + "」  " + text; }
    }

    /** legacy：文件路径 → 只在那个文件里放行的旧版原文（同一句别处出现照样判红） */
    record Rule(String word, Pattern find, Pattern onlyIf, List<String> allow, java.util.Map<String, List<String>> legacy) {
        boolean bad(String s) { return bad("", s); }

        boolean bad(String file, String s) {
            if (onlyIf != null && !onlyIf.matcher(s).find()) return false;
            for (String a : legacy.getOrDefault(file, List.of())) s = s.replace(a, "");
            for (String a : allow) s = s.replace(a, "");
            return find.matcher(s).find();
        }
    }

    record Lit(int line, String text) {}

    static JsonObject config() throws IOException {
        return JsonParser.parseString(Files.readString(Path.of("common/src/test/resources/terminology.json"), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    static List<Rule> rules(JsonObject cfg) {
        List<Rule> out = new ArrayList<>();
        for (JsonElement e : cfg.getAsJsonArray("banned")) {
            JsonObject o = e.getAsJsonObject();
            List<String> allow = new ArrayList<>();
            for (JsonElement a : o.getAsJsonArray("allow")) allow.add(a.getAsString());
            java.util.Map<String, List<String>> legacy = new java.util.HashMap<>();
            if (o.has("legacy")) for (var f : o.getAsJsonObject("legacy").entrySet()) {
                List<String> l = new ArrayList<>();
                for (JsonElement a : f.getValue().getAsJsonArray()) l.add(a.getAsString());
                legacy.put(f.getKey(), l);
            }
            allow.sort(Comparator.comparingInt(String::length).reversed());
            String word = o.get("word").getAsString();
            Pattern find = Pattern.compile(o.has("regex") ? o.get("regex").getAsString() : Pattern.quote(word));
            out.add(new Rule(word, find, o.has("onlyIf") ? Pattern.compile(o.get("onlyIf").getAsString()) : null, allow, legacy));
        }
        return out;
    }

    /** 字符串字面量与文本块（起始行号），跳过 // 与块注释、字符字面量 */
    static List<Lit> literals(String src) {
        List<Lit> out = new ArrayList<>();
        int i = 0, n = src.length(), line = 1;
        while (i < n) {
            char c = src.charAt(i);
            if (c == '\n') { line++; i++; }
            else if (src.startsWith("//", i)) { int j = src.indexOf('\n', i); i = j < 0 ? n : j; }
            else if (src.startsWith("/*", i)) {
                int j = src.indexOf("*/", i + 2); j = j < 0 ? n : j + 2;
                line += count(src, i, j); i = j;
            } else if (src.startsWith("\"\"\"", i)) {
                int j = src.indexOf("\"\"\"", i + 3); j = j < 0 ? n : j;
                out.add(new Lit(line, src.substring(i + 3, j)));
                line += count(src, i, j); i = Math.min(n, j + 3);
            } else if (c == '"' || c == '\'') {
                int j = i + 1;
                StringBuilder b = new StringBuilder();
                while (j < n && src.charAt(j) != c && src.charAt(j) != '\n') {
                    if (src.charAt(j) == '\\' && j + 1 < n) { b.append(src, j, j + 2); j += 2; }
                    else b.append(src.charAt(j++));
                }
                if (c == '"') out.add(new Lit(line, b.toString()));
                i = j + 1;
            } else i++;
        }
        return out;
    }

    private static int count(String s, int from, int to) {
        int k = 0;
        for (int i = from; i < to; i++) if (s.charAt(i) == '\n') k++;
        return k;
    }

    static List<Hit> scan(JsonObject cfg) throws IOException {
        List<Rule> rules = rules(cfg);
        JsonObject src = cfg.getAsJsonObject("sources");
        Pattern log = Pattern.compile(src.get("logLine").getAsString());
        List<Hit> hits = new ArrayList<>();
        for (JsonElement root : src.getAsJsonArray("java")) {
            List<Path> files;
            try (Stream<Path> w = Files.walk(Path.of(root.getAsString()))) {
                files = w.filter(p -> p.toString().endsWith(".java")).sorted().toList();
            }
            assertFalse(files.isEmpty(), "no Java files under " + root.getAsString());
            for (Path f : files) {
                String text = Files.readString(f, StandardCharsets.UTF_8);
                String[] lines = text.split("\n", -1);
                for (Lit l : literals(text)) {
                    if (log.matcher(lines[l.line() - 1]).find()) continue;
                    String file = f.toString().replace('\\', '/');
                    for (Rule r : rules) if (r.bad(file, l.text())) hits.add(new Hit(file + ":" + l.line(), r.word(), l.text()));
                }
            }
        }
        for (JsonElement e : src.getAsJsonArray("json")) {
            JsonObject o = e.getAsJsonObject();
            Path f = Path.of(o.get("path").getAsString());
            assertTrue(Files.isRegularFile(f), "terminology.json names a missing file: " + f);
            Set<String> keys = new java.util.HashSet<>();
            for (JsonElement k : o.getAsJsonArray("keys")) keys.add(k.getAsString());
            for (JsonStr s : jsonStrings(Files.readString(f, StandardCharsets.UTF_8))) {
                if (!keys.contains("*") && !keys.contains(s.key())) continue;
                String file = f.toString().replace('\\', '/');
                for (Rule r : rules) if (r.bad(file, s.text())) hits.add(new Hit(file + ":" + s.line(), r.word(), s.text()));
            }
        }
        return hits;
    }

    record JsonStr(int line, String key, String text) {}

    /** JSON 里每个字符串值（转义原样保留）：所在行、管它的键（数组里的元素算数组所在的键，如 "lore": ["…", "…"]） */
    static List<JsonStr> jsonStrings(String src) {
        record Frame(boolean obj, String[] key, boolean[] expectKey) {}
        java.util.ArrayDeque<Frame> stack = new java.util.ArrayDeque<>();
        List<JsonStr> out = new ArrayList<>();
        int line = 1, n = src.length();
        for (int i = 0; i < n; i++) {
            char c = src.charAt(i);
            Frame top = stack.peek();
            switch (c) {
                case '\n' -> line++;
                case '{' -> stack.push(new Frame(true, new String[]{null}, new boolean[]{true}));
                case '[' -> stack.push(new Frame(false, new String[]{top == null ? null : top.key()[0]}, new boolean[]{false}));
                case '}', ']' -> stack.pop();
                case ',' -> { if (top != null && top.obj()) top.expectKey()[0] = true; }
                case ':' -> { if (top != null) top.expectKey()[0] = false; }
                case '"' -> {
                    int j = i + 1;
                    while (j < n && src.charAt(j) != '"') j += src.charAt(j) == '\\' ? 2 : 1;
                    String s = src.substring(i + 1, Math.min(j, n));
                    if (top != null && top.obj() && top.expectKey()[0]) top.key()[0] = s;
                    else if (top != null) out.add(new JsonStr(line, top.key()[0], s));
                    i = j;
                }
                default -> {}
            }
        }
        return out;
    }

    /** 色盲安全色门禁（owner_rules 红绿色盲规则；REALITY_VS_IDEAL A4）：ui/ 面板代码禁止使用 RED / DARK_RED / DARK_GREEN */
    @Test void uiAvoidsRedGreenFormatting() throws IOException {
        Pattern bad = Pattern.compile("ChatFormatting\\.(RED|DARK_RED|DARK_GREEN)\\b");
        List<String> hits = new ArrayList<>();
        try (Stream<Path> w = Files.walk(Path.of("common/src/main/java/io/github/noncontextual/playerecho/ui"))) {
            for (Path f : w.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
                if (f.getFileName().toString().equals("DevTools.java")) continue; // 队伍原版染色色表
                String[] lines = Files.readString(f, StandardCharsets.UTF_8).split("\n", -1);
                for (int i = 0; i < lines.length; i++) {
                    String s = lines[i].trim();
                    if (s.startsWith("//") || s.startsWith("*")) continue;
                    if (bad.matcher(s).find()) hits.add(f.getFileName() + ":" + (i + 1) + "  " + s);
                }
            }
        }
        assertTrue(hits.isEmpty(), "ui/ must not use RED/DARK_RED/DARK_GREEN (use GOLD/YELLOW/AQUA):\n  " + String.join("\n  ", hits));
    }

    @Test void playerFacingTextUsesGlossaryTerms() throws IOException {
        List<Hit> hits = scan(config());
        StringBuilder b = new StringBuilder(hits.size() + " banned term(s) in player-facing text (docs/design/glossary.md; allow-list in common/src/test/resources/terminology.json):");
        for (Hit h : hits) b.append("\n  ").append(h);
        assertTrue(hits.isEmpty(), b.toString());
    }

    /** panel_rules 守则 15 */
    @Test void unavailableReasonGoesFirstGrayLabelYellowReason() throws IOException {
        assertEquals("不可用：没有待命", StrikePanel.unavailable("没有待命"));
        assertEquals("不可用：没有待命", StrikePanel.unavailable(StrikePanel.unavailable("没有待命")));
        assertNull(StrikePanel.unavailable(null));
        List<net.minecraft.network.chat.Component> l = PanelCell.text().left("出兵").kv("范围", "第 1 队", PanelCell.Tone.VALUE).unavailable(StrikePanel.unavailable("没有待命")).lines();
        assertEquals(List.of("不可用：没有待命", "范围：第 1 队", "", "▶ 左键点击 - 出兵"), l.stream().map(net.minecraft.network.chat.Component::getString).toList());
        assertEquals(net.minecraft.network.chat.TextColor.fromLegacyFormat(net.minecraft.ChatFormatting.GRAY), l.get(0).getStyle().getColor());
        assertEquals(net.minecraft.network.chat.TextColor.fromLegacyFormat(net.minecraft.ChatFormatting.YELLOW), l.get(0).getSiblings().get(0).getStyle().getColor());
        assertEquals(net.minecraft.network.chat.TextColor.fromLegacyFormat(net.minecraft.ChatFormatting.GRAY), l.get(1).getStyle().getColor());
        List<String> old = new ArrayList<>();
        try (Stream<Path> w = Files.walk(Path.of("common/src/main/java"))) {
            for (Path f : w.filter(p -> p.toString().endsWith(".java")).sorted().toList())
                for (Lit lit : literals(Files.readString(f, StandardCharsets.UTF_8)))
                    if (lit.text().contains("不可用 ")) old.add(f.toString().replace('\\', '/') + ":" + lit.line() + "  " + lit.text());
        }
        assertTrue(old.isEmpty(), "old-style 「不可用 …」 lines (use StrikePanel.unavailable):\n  " + String.join("\n  ", old));
    }

    /** 退役词规则（12-16 登记，ENGINEERING_RULES 第 8 条）自己不失灵：12-16 审计列的漏报 / 误报写法逐条钉住 */
    @Test void retiredTermRulesCatchVariantsAndSpareOtherWords() throws IOException {
        java.util.Map<String, Rule> byWord = new java.util.HashMap<>();
        for (Rule r : rules(config())) byWord.put(r.word(), r);
        Rule tier = byWord.get("档 1 / 2 / 3（三档制）"), diff = byWord.get("难度 1 … 难度 5"), set = byWord.get("/pecho set"), spar = byWord.get("dev spar <kit> <档>");
        for (String bad : List.of("档 1 / 2 / 3", "三档", "档位", "第1档（最弱）", "档：3", "档 %s", "档 %d", "[陪练] 档 ")) assertTrue(tier.bad(bad), bad);
        for (String ok : List.of("存档", "读档", "归档", "档案：%s", "命令文档", "换档", "黑手党 铜档", "黑手党 钻档", "内部档值 0–3", "熟练度等级 1")) assertFalse(tier.bad(ok), ok);
        for (String bad : List.of("难度 1", "难度：1", "难度  1", "难度5")) assertTrue(diff.bad(bad), bad);
        for (String ok : List.of("难度：新兵", "难度 10 倍")) assertFalse(diff.bad(ok), ok);
        for (String bad : List.of("/pecho set unitcap", "pecho set unitcap", "/playerecho  set unitcap", "/PECHO SET unitcap")) assertTrue(set.bad(bad), bad);
        for (String ok : List.of("/pecho config unitcap", "/pecho dev ab set null x", "/pecho settings")) assertFalse(set.bad(ok), ok);
        for (String bad : List.of("dev spar sword 3", "dev spar SWORD 3", "dev spar  sword 3", "dev spar <kit> <档>")) assertTrue(spar.bad(bad), bad);
        for (String ok : List.of("dev spar player preset:null:soldier kit sword tier 1", "dev spar stop")) assertFalse(spar.bad(ok), ok);
    }

    /** 门禁自己不失灵：泛称判红，兵种名 / 难度名 / 保留的动作词放行；小写 bot 判红（地图 / Carpet 的也算，那些叫假人），纯英文放行；JSON 数组里的字符串按数组所在的键扫；注释和日志行不扫，字面量和文本块扫 */
    @Test void matcherFlagsGenericUseAndSparesNames() throws IOException {
        List<Rule> rules = rules(config());
        Rule r = rules.getFirst();
        assertTrue(r.bad("首领死了兵会留下"));
        assertTrue(r.bad("NULL 士兵和别的兵"));
        assertFalse(r.bad("NULL 士兵"));
        assertFalse(r.bad("兵种 4、自建 3"));
        assertFalse(r.bad("新兵 / 老兵"));
        assertFalse(r.bad("出兵并回到首领面板，补充兵力"));
        assertFalse(r.bad("Bot 留下"));
        Rule bot = rules.get(1);
        assertTrue(bot.bad("所选编队没有待命 bot"));
        assertTrue(bot.bad("待命 bot已全部移除"));
        assertFalse(bot.bad("所选编队没有待命 Bot"));
        // AI 助手按作者 11-17「统一大写 Bot」裁定的用词区分：别人家的 Carpet 假人 / 地图 NPC 叫「假人」，小写 bot 不再有白名单
        assertTrue(bot.bad("地图 bot 摔伤"));
        assertTrue(bot.bad("Carpet bot摔落"));
        assertFalse(bot.bad("地图假人摔伤"));
        assertFalse(bot.bad("Carpet 假人摔落"));
        assertFalse(bot.bad("VexBot 和 robot"));
        assertFalse(bot.bad("bot packet off server thread"));
        String legacyFile = "common/src/main/java/io/github/noncontextual/playerecho/ui/SpecialItemText.java";
        assertFalse(bot.bad(legacyFile, "主手右键己方 bot 查看信息"), "old lore text is recognised only where legacy() reads it");
        assertTrue(bot.bad("common/src/main/resources/fakesoldiers/factions/null.json", "主手右键己方 bot 查看信息"), "the same sentence shown to players is red");
        assertEquals(List.of(new JsonStr(2, "label", "a"), new JsonStr(3, "lore", "x"), new JsonStr(4, "lore", "y\\\"z"), new JsonStr(5, "id", "k")),
                jsonStrings("{\"items\": [\n {\"label\": \"a\",\n  \"lore\": [\"x\",\n   \"y\\\"z\"],\n  \"id\": \"k\"}]}"));
        List<Lit> l = literals("class A {\n  // \"兵\" in a comment\n  /* \"兵\"\n */ String a = \"x\\\"兵\";\n  char c = '\"';\n  String t = \"\"\"\n    兵\n    \"\"\";\n}\n");
        assertEquals(List.of(new Lit(4, "x\\\"兵"), new Lit(6, "\n    兵\n    ")), l);
    }
}
