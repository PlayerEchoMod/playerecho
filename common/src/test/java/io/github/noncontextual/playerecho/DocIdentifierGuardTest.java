package io.github.noncontextual.playerecho;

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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 现行文档里的过期标识符（AG1128 R10，U-G11 方案 A）：docs 下（不含 history / waves / research / release / archive）反引号里的
 * 驼峰类名要在 src 里出现过，playerecho.* 开关要在 switches.tsv 或 src/main 的字面量里。逐文件计数，基线 arch/doc_stale_identifiers.txt，只准减。
 * 一行写明「不存在 / 已删 / 改名」的是在讲历史，不算。映射名漂移（Yarn 名，代码是 Mojang 名）也算过期，留在基线里逐份改。
 */
class DocIdentifierGuardTest {
    static final Path DOCS = Path.of("docs");
    static final List<Path> SOURCES = List.of(Path.of("common/src"), Path.of("fabric/src"));
    static final Set<String> NOT_CURRENT = Set.of("history", "waves", "research", "release");
    static final Pattern TICK = Pattern.compile("`([^`\\n]+)`");
    static final Pattern CAMEL = Pattern.compile("(?<![\\w-])[A-Z][a-z0-9]+(?:[A-Z][A-Za-z0-9]*)+\\b");
    static final Pattern SWITCH = Pattern.compile("(?<![\\w.]{2})playerecho\\.[A-Za-z]\\w*");  // -Dplayerecho.x 的 D 不挡
    static final List<String> HISTORY = List.of("不存在", "测法缺失", "已删", "删了", "删掉", "删除", "改名", "原名", "旧名", "rename", "已不在");
    static final Pattern WORD = Pattern.compile("[A-Za-z_]\\w*"), STR_KEY = Pattern.compile("\"(playerecho\\.[\\w.]+)\"");

    static final String HEADER = """
            # 现行文档过期标识符棘轮（AG1128 R10，U-G11）：docs 下（不含 history / waves / research / release / archive）反引号里 src 已没有的驼峰类名、
            # 不在 switches.tsv / 代码里的 playerecho.* 开关，逐文件。一行「文件 次数」。变多 = 红（改成现名；讲历史的行写明「已删 / 改名」）；只准减。
            """;

    record Known(Set<String> words, Set<String> keys) {}

    static Known known() throws IOException {
        Set<String> words = new HashSet<>(), keys = new HashSet<>();
        for (Path source : SOURCES) {
            try (Stream<Path> fs = Files.walk(source)) {
                for (Path f : (Iterable<Path>) fs.filter(x -> x.toString().endsWith(".java"))::iterator) {
                    String t = Files.readString(f, StandardCharsets.UTF_8);
                    for (Matcher m = WORD.matcher(t); m.find(); ) words.add(m.group());
                    if (f.startsWith(source.resolve("main"))) for (Matcher m = STR_KEY.matcher(t); m.find(); ) keys.add(m.group(1));
                }
            }
        }
        // 数据里的名字（人物 XXX、物品标记）也是现行标识符：人物差异写进数据后，代码里不再有这些名字（ontology §8 第 3 步）
        try (Stream<Path> fs = Files.walk(Path.of("common", "src", "main", "resources", "fakesoldiers"))) {
            for (Path f : (Iterable<Path>) fs.filter(x -> x.toString().endsWith(".json"))::iterator)
                for (Matcher m = WORD.matcher(Files.readString(f, StandardCharsets.UTF_8)); m.find(); ) words.add(m.group());
        }
        for (String l : ArchScan.baselineLines("switches.tsv")) keys.add(l.split("\t")[0]);
        return new Known(words, keys);
    }

    static List<String> stale(String doc, Known k) {
        List<String> out = new ArrayList<>();
        for (String line : doc.split("\n")) {
            if (HISTORY.stream().anyMatch(line::contains)) continue;
            for (Matcher t = TICK.matcher(line); t.find(); ) {
                String span = t.group(1);
                for (Matcher m = CAMEL.matcher(span); m.find(); ) if (!k.words().contains(m.group())) out.add(m.group());
                for (Matcher m = SWITCH.matcher(span); m.find(); ) {
                    String key = m.group();
                    if (!k.keys().contains(key) && !k.words().contains(key.substring("playerecho.".length()))) out.add(key);
                }
            }
        }
        return out;
    }

    static Map<String, List<String>> scan() throws IOException {
        Known k = known();
        Map<String, List<String>> got = new TreeMap<>();
        try (Stream<Path> fs = Files.walk(DOCS)) {
            for (Path f : (Iterable<Path>) fs.filter(x -> x.toString().endsWith(".md")).sorted()::iterator) {
                String rel = DOCS.relativize(f).toString().replace('\\', '/');
                if (NOT_CURRENT.contains(rel.split("/")[0]) || rel.contains("archive/")) continue;
                List<String> s = stale(Files.readString(f, StandardCharsets.UTF_8), k);
                if (!s.isEmpty()) got.put(rel, s);
            }
        }
        return got;
    }

    @Test
    void docsNameOnlyLiveIdentifiersOnlyShrink() throws IOException {
        DevTree.only();
        Map<String, List<String>> got = scan();
        Map<String, Integer> counts = new TreeMap<>();
        got.forEach((f, l) -> counts.put(f, l.size()));
        String d = ArchScan.countDiff("doc_stale_identifiers.txt", counts, HEADER);
        if (d != null) {
            StringBuilder names = new StringBuilder();
            for (String line : d.split("\n")) {
                Matcher m = Pattern.compile("变多 (\\S+)：").matcher(line);
                if (m.find()) names.append("\n  ").append(m.group(1)).append(" 过期的：").append(new java.util.TreeSet<>(got.get(m.group(1))));
            }
            d += names;
        }
        assertTrue(d == null, "现行文档里的过期标识符（common/src/test/resources/arch/doc_stale_identifiers.txt）：\n  " + d);
    }

    /** U-G13 方案 B：docs/waves/README.md 波次表的每一行（除「未开始」与「收尾」）有波文件，每个波文件在表里 */
    @Test
    void waveTableMatchesWaveFiles() throws IOException {
        DevTree.only();
        List<String> lines = Files.readAllLines(DOCS.resolve("waves/README.md"), StandardCharsets.UTF_8);
        Set<String> rows = new java.util.TreeSet<>(), started = new java.util.TreeSet<>();
        boolean in = false;
        for (String l : lines) {
            if (l.startsWith("## ")) in = l.startsWith("## 波次");
            if (!in || !l.startsWith("| ")) continue;
            String[] c = l.split("\\|");
            String wave = c[1].trim();
            if (wave.equals("波") || wave.startsWith("---") || wave.equals("收尾")) continue;
            rows.add(wave);
            if (!c[c.length - 1].contains("未开始")) started.add(wave);
        }
        Set<String> files = new java.util.TreeSet<>();
        try (Stream<Path> fs = Files.list(DOCS.resolve("waves"))) {
            fs.map(f -> f.getFileName().toString()).filter(n -> n.endsWith(".md") && !n.equals("README.md")).forEach(n -> files.add(n.substring(0, n.length() - 3)));
        }
        List<String> bad = new ArrayList<>();
        for (String f : files) if (!rows.contains(f)) bad.add("docs/waves/" + f + ".md 没在波次表里");
        for (String w : started) if (!files.contains(w)) bad.add("波次表的 " + w + " 已开始但没有 docs/waves/" + w + ".md");
        assertTrue(bad.isEmpty(), "docs/waves/README.md 波次表 ↔ docs/waves：\n  " + String.join("\n  ", bad));
    }

    @Test
    void docScannerCatchesPlantedCases() {
        Known k = new Known(Set.of("Tokens", "SoldierHost", "ServerPlayer"), Set.of("playerecho.live"));
        String doc = """
                `Tokens.giveBack` 与 `NullTotem.giveBack`；`ServerPlayer` 对 `PlayerEntity`；`-Dplayerecho.live=true` `-Dplayerecho.gone=true`
                `-PgtOrigin=x` 不算；NullTotem 不在反引号里不算
                `LegacyShadow` 已改名 SoldierHost（讲历史，不算）
                """;
        assertEquals(List.of("NullTotem", "PlayerEntity", "playerecho.gone"), stale(doc, k));
    }
}
