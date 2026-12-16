package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.core.Situations;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AG1128 R6 第 5 项（配置即数据）：common/src/main/resources/fakesoldiers 下的数据文件只放值、表、分布，不放表达式 / 条件。
 * 允许的「条件样」写法只有两种，都是查表：偏好表 prefs.*.when[].if（键 ∈ ContentRegistry.BUCKETS、值是字面量，按桶变量相等匹配）、
 * 需要层引用情境标签（need_transitions rows[].when、needs.*.requires 里的标签 id，由 Situations 的 Java 谓词算）。
 * 符号引用也是查表：situations.json 的 tags.rows[].fn 谓词名、「habit:retreatHp.enter」这类习惯引用（AI 助手 11-28，AG1128 R7 第 6 项）；
 * 算式一律写成结构化字段（{"base": "kitReach", "add": 0.5}、{"sum": ["health", "absorption"]}），任何文件、任何位置（含命名空间串）都不许字符串算式
 */
class ConfigAsDataTest {
    static final Path DATA = Path.of("common/src/main/resources/fakesoldiers");
    static final Pattern FORBIDDEN_KEY = Pattern.compile("(?i)expr|expression|formula|script|eval|lambda|cond|condition|conditions|predicate|unless|onlyIf|code");
    /** 带符号的算式：a+b、x >= 3、p && q、0.5+kitReach；两个字面数之比（证据计数「5/140」）是值 */
    static final Pattern EXPRESSION = Pattern.compile("[A-Za-z_][\\w.]*\\s*(\\+|\\*|/|<=?|>=?|==|!=|&&|\\|\\|)\\s*[\\w.(]|[\\d.]+\\s*(\\+|\\*|/|<=?|>=?|==|!=|&&|\\|\\|)\\s*[A-Za-z_(]");
    /** 说明文字：键以这些结尾或以 _ 开头；faction_kits.builtinVersions 的 v* 是版本说明 */
    static final Pattern PROSE = Pattern.compile("[\u4e00-\u9fff]");
    static final Pattern DOC_KEY = Pattern.compile("(?i)^_.*|.*(status|note|evidence|doc|source|why|reason|lore|desc|description|text|title|name|label|value|signature)$");

    @Test
    void dataFilesHoldValuesNotExpressions() throws IOException {
        Set<String> tags = Situations.rows().stream().map(Situations.Row::id).collect(Collectors.toSet());
        List<String> bad = new ArrayList<>();
        try (Stream<Path> files = Files.walk(DATA)) {
            for (Path f : (Iterable<Path>) files.filter(x -> x.toString().endsWith(".json")).sorted()::iterator) {
                String rel = DATA.relativize(f).toString().replace('\\', '/');
                walk(JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)), rel, "", "", tags, bad);
            }
        }
        assertTrue(bad.isEmpty(), "数据文件里有表达式 / 条件字段（配置只放值、表、分布；条件写成 Java 谓词或桶变量查表）：\n  " + String.join("\n  ", bad));
    }

    private static void walk(JsonElement e, String file, String path, String key, Set<String> tags, List<String> bad) {
        if (e.isJsonObject()) {
            for (var x : e.getAsJsonObject().entrySet()) {
                String k = x.getKey(), p = path + "." + k;
                if (FORBIDDEN_KEY.matcher(k).matches()) bad.add(file + p + "：条件 / 表达式键 " + k);
                if (k.equals("if")) {
                    if (!path.matches(".*\\.when\\[\\d+]")) bad.add(file + p + "：if 只许在偏好表的 when 行里");
                    else if (!x.getValue().isJsonObject()) bad.add(file + p + "：if 要是「桶变量 → 字面量」表");
                    else for (var c : x.getValue().getAsJsonObject().entrySet()) {
                        if (!ContentRegistry.BUCKETS.contains(c.getKey())) bad.add(file + p + "." + c.getKey() + "：不是桶变量（ContentRegistry.BUCKETS）");
                        if (!c.getValue().isJsonPrimitive()) bad.add(file + p + "." + c.getKey() + "：桶值要是字面量");
                    }
                    continue;
                }
                if (file.equals("need_transitions.json") && k.equals("when") || file.equals("needs.json") && k.equals("requires")) {
                    for (JsonElement r : x.getValue().isJsonArray() ? x.getValue().getAsJsonArray().asList() : List.of(x.getValue()))
                        if (!r.isJsonPrimitive() || !tags.contains(r.getAsString())) bad.add(file + p + "：" + r + " 不是情境标签 id");
                    continue;
                }
                if (file.equals("faction_kits.json") && path.equals(".builtinVersions") && k.startsWith("v")) continue;
                // 导入的成书内容是原版物品数据（点击事件里的 /function 是书页文字，照 VexBot 原样，kit_eras.md §2.3），不是我方配置
                if (file.equals("kit_eras.json") && k.endsWith("book_content")) continue;
                walk(x.getValue(), file, p, k, tags, bad);
            }
        } else if (e.isJsonArray()) {
            int i = 0;
            for (JsonElement x : e.getAsJsonArray()) walk(x, file, path + "[" + i++ + "]", key, tags, bad);
        } else if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() && !DOC_KEY.matcher(key).matches()) {
            String s = e.getAsString();
            // 物品串的组件段（minecraft:x[…]）不是算式，去掉后照查；带中文的是说明文字
            String bare = s.matches("^[a-z0-9_.-]+:[a-z0-9_./-]+\\[.*]$") ? s.substring(0, s.indexOf('[')) : s;
            if (!PROSE.matcher(s).find() && EXPRESSION.matcher(bare).find()) bad.add(file + path + "：像算式 / 条件的字符串 \"" + s + "\"");
        }
    }

    @Test
    void scannerCatchesPlantedCases() {
        List<String> bad = new ArrayList<>();
        Set<String> tags = Set.of("lowHp");
        walk(JsonParser.parseString("""
                {"a": {"enter": "kitReach+0.5", "exit": "0.5+kitReach", "ref": "habit:x+1", "ok": "habit:retreatHp.enter", "n": "5/140", "condition": {"x": 1}},
                 "prefs": {"engage": {"when": [{"if": {"weapon": "sword"}, "w": {}}, {"if": {"hp": {"lt": 3}}}]}},
                 "note": "a + b 是说明", "item": "minecraft:netherite_sword[minecraft:enchantments={sharpness:5}]"}
                """), "x.json", "", "", tags, bad);
        assertEquals(6, bad.size(), String.join("\n", bad));
    }
}
