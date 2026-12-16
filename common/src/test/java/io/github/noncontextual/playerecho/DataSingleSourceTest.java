package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.core.HabitNumbers;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AG1128 R6（S-T9）：参数只有一个来源。数据在 JSON，Java 只校验；同一个键不许既在 JSON 里、又在 Java 里写一个数字兜底
 * （attention.nearFull 11-28 前 JSON 24 / Java 12 就是这样漂的）。
 */
class DataSingleSourceTest {
    static final Path DATA = Path.of("common/src/main/resources/fakesoldiers");
    /** 从 JSON 读的参数记录（of(JsonObject) / read(…)）不许再带字面量 DEFAULT、也不许按 DEFAULT 的分量兜底 */
    static final Pattern RECORD_DEFAULT = Pattern.compile("static final \\w*Params DEFAULT = new \\w*Params\\(");
    static final Pattern JSON_READER = Pattern.compile("static \\w*Params (of|read)\\((JsonObject|java\\.util\\.function\\.\\w+)");
    static final Pattern FIELD_FALLBACK = Pattern.compile("\\(\\w+, \"[A-Za-z0-9_.]+\", d\\.\\w+\\)");
    /** 习惯 / 数据键带数字兜底，包括旧存档的 has/get 读法。 */
    static final Pattern NUM_FALLBACK = Pattern.compile(
            "\\.(?:num|integer)\\(\"(?<habit>[A-Za-z0-9_.]+)\",\\s*\\(?(?:double|int)?\\)?\\s*-?[0-9][0-9_.eEdD]*\\s*\\)"
            + "|\\b(?<object>[\\w.$]+)\\s*\\.\\s*has\\s*\\(\\s*\"(?<field>[A-Za-z0-9_.]+)\"\\s*\\)\\s*\\?\\s*"
            + "\\k<object>\\s*\\.\\s*get\\s*\\(\\s*\"\\k<field>\"\\s*\\)\\s*\\.\\s*getAs(?:Byte|Short|Int|Long|Float|Double|Number)\\s*\\(\\s*\\)"
            + "\\s*:\\s*[+-]?\\s*(?:[0-9][0-9_]*(?:\\.[0-9_]*)?|\\.[0-9][0-9_]*)(?:[eE][+-]?[0-9][0-9_]*)?[dDfFlL]?(?=\\s*(?:[,;):}\\]]|$))");
    private static final Pattern PRIVATE_JSON_READER = Pattern.compile(
            "\\bprivate\\s+(?:static\\s+)?(?:<[^\\n]+>\\s+)?(?:boolean|int|long|float|double|String|Boolean|Integer|Double|[A-Z])"
                    + "\\s+(\\w+)\\s*\\(\\s*(?:[\\w.]+\\.)?JsonObject\\s+\\w+\\s*,\\s*String\\s+\\w+\\s*,"
                    + "\\s*(?:boolean|int|long|float|double|String|Boolean|Integer|Double|[A-Z]\\b)\\s+\\w+\\s*\\)");
    static final String HEADER = """
            # 数字兜底棘轮基线（AG1128 R6 S-T9；DataSingleSourceTest.javaFallbacksForJsonKeysOnlyShrink）
            # 一行「文件 次数」：num("键", 数) 与 has/get 的字面量数字三元兜底。新增默认值走 JSON，存档兼容项按文件只准减少。
            """;
    static final Pattern PROFILE_DECLARATION = Pattern.compile("\\bProfParams\\s+(\\w+)\\s*[=;,)\\[]");
    static final Pattern PROFILE_INFERENCE = Pattern.compile("\\bvar\\s+(\\w+)\\s*=\\s*[^;\\n]*"
            + "(?:\\bTierLerp\\s*\\.\\s*(?:of|at)|\\bMaceKit\\s*\\.\\s*params|\\.\\s*(?:prof|tier))\\s*\\(");
    static final Pattern PROFILE_LITERAL = Pattern.compile(
            "(\\.\\s*(?:prof|(?:prof|tier)\\s*\\([^()]*\\))|\\b\\w+)\\s*\\.\\s*num\\s*\\("
                    + "\\s*(?:\"[A-Za-z0-9_.]+\"|[A-Za-z_$][\\w.$]*)\\s*,"
                    + "\\s*(?:\\((?:double|int|float|long)\\)\\s*)?[+-]?(?:[0-9]|\\.[0-9])[A-Za-z0-9_.+-]*\\s*\\)");
    static final String PROFILE_HEADER = """
            # ProfParams 字面量兜底基线（AG1128 R12；DataSingleSourceTest.proficiencyLiteralFallbacksOnlyShrink）
            # 每行「文件 次数」，只准减。必备参数走 need，缺键作为分支的判断用 Double.NaN。
            """;

    @Test
    void privateJsonReadersUseJsonReq() throws IOException {
        var found = new ArrayList<String>();
        for (var source : ArchScan.texts().entrySet()) {
            if (source.getKey().equals("brain/data/JsonReq.java")) continue;
            PRIVATE_JSON_READER.matcher(ArchScan.strip(source.getValue(), false, null)).results()
                    .forEach(m -> found.add(source.getKey() + "#" + m.group(1)));
        }
        assertEquals(List.of(), found, "Use JsonReq for keyed JSON readers with defaults");
    }

    @Test
    void migratedDefaultsMatchOriginalJavaLiterals() throws IOException {
        Map<String, JsonElement> files = new TreeMap<>();
        HabitNumbers missing = (path, fallback) -> fallback;
        for (String line : Files.readAllLines(Path.of("common/src/test/resources/arch/json_migrated_defaults.tsv"))) {
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] columns = line.split("\t");
            if (!files.containsKey(columns[0])) files.put(columns[0], JsonParser.parseString(Files.readString(DATA.resolve(columns[0]))));
            JsonElement value = files.get(columns[0]);
            String[] path = columns[1].substring(1).split("/");
            for (String part : path) value = value.isJsonArray() ? value.getAsJsonArray().get(Integer.parseInt(part)) : value.getAsJsonObject().get(part);
            double old = Double.parseDouble(columns[2]);
            assertTrue(value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber(), line);
            assertEquals(old, value.getAsDouble(), line);
            if (path[0].equals("requiredNumericHabits")) assertEquals(old, missing.required(path[1]), line);
            if (path[0].equals("habits")) {
                int end = path[path.length - 1].equals("value") ? path.length - 1 : path.length;
                assertEquals(old, missing.required(String.join(".", java.util.Arrays.copyOfRange(path, 1, end))), line);
            }
        }
    }

    @Test
    void paramRecordsReadFromJsonCarryNoJavaDefault() throws IOException {
        List<String> bad = new ArrayList<>();
        for (var t : ArchScan.texts().entrySet()) {
            String s = t.getValue();
            if (RECORD_DEFAULT.matcher(s).find() && JSON_READER.matcher(s).find()) bad.add(t.getKey() + "：既有字面量 DEFAULT、又从 JSON 读");
            Matcher m = FIELD_FALLBACK.matcher(s);
            while (m.find()) bad.add(t.getKey() + "：按 DEFAULT 分量兜底 " + m.group());
        }
        assertTrue(bad.isEmpty(), "参数记录的数在 JSON，Java 只校验（缺键抛，brain/data/JsonReq）：\n  " + String.join("\n  ", bad));
    }

    @Test
    void javaFallbacksForJsonKeysOnlyShrink() throws IOException {
        Set<String> keys = jsonPaths();
        Map<String, Integer> got = new TreeMap<>();
        for (var t : ArchScan.texts().entrySet()) {
            Matcher m = NUM_FALLBACK.matcher(stripComments(t.getValue()));
            int n = 0;
            while (m.find()) if (m.group("field") != null || keys.contains(m.group("habit"))) n++;
            if (n > 0) got.put(t.getKey(), n);
        }
        String d = ArchScan.countDiff("json_java_fallbacks.txt", got, HEADER);
        assertTrue(d == null, "JSON 键的 Java 数字兜底（common/src/test/resources/arch/json_java_fallbacks.txt；改 need(键)）：\n  " + d);
    }

    @Test
    void proficiencyLiteralFallbacksOnlyShrink() throws IOException {
        Map<String, Integer> got = new TreeMap<>();
        for (var source : ArchScan.texts().entrySet()) {
            int count = profileLiterals(ArchScan.strip(source.getValue(), true, null));
            if (count > 0) got.put(source.getKey(), count);
        }
        String d = ArchScan.countDiff("prof_literal_fallbacks.txt", got, PROFILE_HEADER);
        assertTrue(d == null, "ProfParams 的数字在档表（新调用改用 need）：\n  " + d);
    }

    private static int profileLiterals(String source) {
        Set<String> params = new HashSet<>();
        PROFILE_DECLARATION.matcher(source).results().forEach(m -> params.add(m.group(1)));
        PROFILE_INFERENCE.matcher(source).results().forEach(m -> params.add(m.group(1)));
        return (int) PROFILE_LITERAL.matcher(source).results()
                .filter(m -> params.contains(m.group(1)) || m.group(1).startsWith(".")).count();
    }

    /** 类加载时抓进 static final 的注册表数据（reload 换不掉）；R6 S-T3 起改 PerRegistry / 每次取 */
    static final Pattern STATIC_COPY = Pattern.compile("static final [^=;(]+=[^;]*?\\b(NullTuning|ContentRegistry)\\.get\\(\\)", Pattern.DOTALL);
    /** 进程内固定、reload 由 DataReload.structural 拒绝改动的结构性数据 */
    static final Set<String> STATIC_COPY_ALLOW = Set.of("army/LeaderDispatcher.java");

    @Test
    void registryDataIsNotCopiedIntoStaticFinals() throws IOException {
        List<String> bad = new ArrayList<>();
        for (var t : ArchScan.texts().entrySet()) {
            if (STATIC_COPY_ALLOW.contains(t.getKey())) continue;
            Matcher m = STATIC_COPY.matcher(stripComments(t.getValue()));
            while (m.find()) if (!m.group().contains("PerRegistry<")) bad.add(t.getKey() + "：" + m.group().replaceAll("\\s+", " "));
        }
        assertTrue(bad.isEmpty(), "注册表数据抓进了 static final（/playerecho reload 换不掉；用 brain/data/PerRegistry 或每次 get()）：\n  " + String.join("\n  ", bad));
    }

    @Test
    void scannerCatchesPlantedCases() {
        assertTrue(PRIVATE_JSON_READER.matcher("private static double read(JsonObject row, String name, double absent) { return absent; }").find());
        assertTrue(PRIVATE_JSON_READER.matcher("private boolean option(com.google.gson.JsonObject row, String name, boolean d) { return d; }").find());
        assertFalse(PRIVATE_JSON_READER.matcher("private boolean inRange(JsonObject row, String name, int lo, int hi) { return false; }").find());
        assertTrue(STATIC_COPY.matcher("private static final NavParams P = NullTuning.get().nav;").find());
        assertFalse(STATIC_COPY.matcher("private static final PerRegistry<X> P = new PerRegistry<>(r -> r.skill(\"x\"));").find());
        assertTrue(NUM_FALLBACK.matcher("double r = h.num(\"spacing.hitDistance\", 3.2);").find());
        assertTrue(NUM_FALLBACK.matcher("(int) hv.num(\"follow.start.max\", 60)").find());
        assertFalse(NUM_FALLBACK.matcher("hv.need(\"follow.start.max\")").find());
        assertFalse(NUM_FALLBACK.matcher("h.num(\"x\", fallback)").find());
        Matcher ternary = NUM_FALLBACK.matcher("""
                int n = row.has("count")
                        ? row.get("count").getAsInt() : -2;
                double s = row.has("scale") ? row.get("scale").getAsDouble() : .5e-1;
                int x = row.has("count") ? row.get("count").getAsInt() : fallback;
                int y = row.has("count") ? row.get("other").getAsInt() : 0;
                """);
        assertEquals(List.of("count", "scale"), ternary.results().map(m -> m.group("field")).toList());
        assertEquals(4, profileLiterals("""
                void step(ProfParams row, HabitView habit) {
                    row.num(NEW_KEY, 3);
                    mounted.prof("bow").num("missing", -0.5);
                    ctx.prof.num("fallback", 13);
                    var inferred = TierLerp.at(tiers, 3);
                    inferred.num("old", .5);
                    habit.num("optional", 1);
                    row.num("optional", Double.NaN);
                    row.need("required");
                }
                """));
        assertTrue(FIELD_FALLBACK.matcher("num(o, \"startBelow\", d.startBelow)").find());
        assertTrue(RECORD_DEFAULT.matcher("public static final Params DEFAULT = new Params(12, 3);").find());
    }

    /** resources/fakesoldiers 下所有 JSON 的点分路径与它们的每个后缀（"habits.tap.noResetRate" → "tap.noResetRate"、"noResetRate"） */
    static Set<String> jsonPaths() throws IOException {
        Set<String> out = new HashSet<>();
        try (Stream<Path> files = Files.walk(DATA)) {
            for (Path f : (Iterable<Path>) files.filter(x -> x.toString().endsWith(".json"))::iterator)
                walk(JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)), "", out);
        }
        Set<String> all = new HashSet<>();
        for (String p : out) {
            String[] seg = p.split("\\.");
            for (int i = 0; i < seg.length; i++) all.add(String.join(".", java.util.Arrays.copyOfRange(seg, i, seg.length)));
        }
        return all;
    }

    private static void walk(JsonElement e, String at, Set<String> out) {
        if (!e.isJsonObject()) return;
        for (var x : e.getAsJsonObject().entrySet()) {
            String p = at.isEmpty() ? x.getKey() : at + "." + x.getKey();
            out.add(p);
            walk(x.getValue(), p, out);
        }
    }

    static String stripComments(String s) {
        return s.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)^\\s*//.*$", "");
    }
}
