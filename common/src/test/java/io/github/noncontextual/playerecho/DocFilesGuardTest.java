package io.github.noncontextual.playerecho;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** C28：文档新增。规则写在 docs/WORKSPACE.md「新建文档」 */
class DocFilesGuardTest {
    static final Path DESIGN = Path.of("docs/design");
    static final Set<String> FOLDERS = Set.of("design", "history", "i18n", "protocols_public", "release", "research", "waves");
    static final int MAX_LINES = 120, HEAD_LINES = 12;
    static final Pattern NAME = Pattern.compile("[a-z0-9_]+_(0[1-9]|1[0-2])[0-3]\\d\\.md");
    static final Pattern CODE = Pattern.compile("^代码：.*`[\\w/.]+`"), REPLACES = Pattern.compile("^取代：\\s*(\\S+)");
    static final Pattern LINK = Pattern.compile("^\\| \\[[^]]+]\\(([^)/]+\\.md)\\)", Pattern.MULTILINE);

    static Set<String> markdown(Path dir, String prefix) throws IOException {
        Set<String> out = new TreeSet<>();
        try (Stream<Path> fs = Files.list(dir)) {
            fs.map(f -> f.getFileName().toString()).filter(n -> n.endsWith(".md")).forEach(n -> out.add(prefix + n));
        }
        return out;
    }

    static Set<String> notes() throws IOException {
        Set<String> out = markdown(DESIGN, "");
        out.remove("README.md");
        return out;
    }

    static List<String> diff(Set<String> want, Set<String> got, String extra, String missing) {
        List<String> bad = new ArrayList<>();
        for (String f : got) if (!want.contains(f)) bad.add(f + "：" + extra);
        for (String f : want) if (!got.contains(f)) bad.add(f + "：" + missing);
        return bad;
    }

    /** old：按稿名取旧稿正文，没有这份稿返回 null */
    static List<String> noteProblems(String name, String text, Function<String, String> old) {
        List<String> bad = new ArrayList<>(), lines = text.lines().toList();
        if (!NAME.matcher(name).matches()) bad.add("文件名要写成 <主题>_<MMDD>.md");
        if (lines.size() > MAX_LINES) bad.add(lines.size() + " 行，超过 " + MAX_LINES);
        List<String> head = lines.subList(0, Math.min(HEAD_LINES, lines.size()));
        if (head.stream().noneMatch(l -> CODE.matcher(l).find())) bad.add("开头缺「代码：」行，要用反引号写出类名");
        Matcher r = head.stream().map(REPLACES::matcher).filter(Matcher::find).findFirst().orElse(null);
        if (r == null) bad.add("开头缺「取代：」行，没有就写「无」");
        else if (!r.group(1).equals("无")) {
            String before = r.group(1).replace("`", "").replace(".md", ""), stem = name.replace(".md", ""), body = old.apply(before);
            if (body == null) bad.add("取代的 " + before + " 不存在");
            else if (!body.contains("> 已被 " + stem + " 取代")) bad.add(before + " 开头缺「> 已被 " + stem + " 取代」");
        }
        return bad;
    }

    static String read(String stem) {
        for (Path f : List.of(DESIGN.resolve(stem + ".md"), DESIGN.resolve("archive/" + stem + ".md")))
            if (Files.exists(f)) try {
                return Files.readString(f, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        return null;
    }

    static void clean(List<String> bad) {
        assertTrue(bad.isEmpty(), "docs/WORKSPACE.md「新建文档」（C28）：\n  " + String.join("\n  ", bad));
    }

    @Test
    void closedShelvesTakeNoNewFiles() throws IOException {
        DevTree.only();
        Set<String> got = markdown(Path.of("."), "");
        got.addAll(markdown(Path.of("docs"), "docs/"));
        got.addAll(markdown(Path.of("docs/waves"), "docs/waves/"));
        List<String> bad = diff(new TreeSet<>(ArchScan.baselineLines("doc_files.txt")), got,
                "这里不再加文档，写进现有的那份", "文件没了，删掉 arch/doc_files.txt 里这一行");
        try (Stream<Path> fs = Files.list(Path.of("docs"))) {
            fs.filter(Files::isDirectory).map(f -> f.getFileName().toString()).filter(n -> !FOLDERS.contains(n)).sorted()
                    .forEach(n -> bad.add("docs/" + n + "/：不加新文件夹"));
        }
        clean(bad);
    }

    @Test
    void newDesignNotesHaveTheHeader() throws IOException {
        DevTree.only();
        Set<String> before = new TreeSet<>(ArchScan.baselineLines("design_notes_before_1223.txt")), now = notes();
        List<String> bad = new ArrayList<>();
        for (String n : before) if (!now.contains(n)) bad.add(n + "：稿没了，删掉 arch/design_notes_before_1223.txt 里这一行");
        for (String n : now)
            if (!before.contains(n))
                for (String p : noteProblems(n, Files.readString(DESIGN.resolve(n), StandardCharsets.UTF_8), DocFilesGuardTest::read)) bad.add(n + "：" + p);
        clean(bad);
    }

    @Test
    void designIndexListsEveryNote() throws IOException {
        DevTree.only();
        Set<String> listed = new TreeSet<>();
        for (Matcher m = LINK.matcher(Files.readString(DESIGN.resolve("README.md"), StandardCharsets.UTF_8)); m.find(); ) listed.add(m.group(1));
        String run = "索引过期，跑 python tools/docs/design_index.py";
        clean(diff(listed, notes(), run, run));
    }

    @Test
    void scannerCatchesPlantedCases() {
        String good = "# 题\n\n代码：`input/LedgeGuard`\n取代：无\n";
        assertEquals(List.of(), noteProblems("ledge_1224.md", good, s -> null));
        assertEquals(1, noteProblems("ledge.md", good, s -> null).size());
        assertEquals(1, noteProblems("ledge_1224.md", good + "x\n".repeat(MAX_LINES), s -> null).size());
        assertEquals(2, noteProblems("ledge_1224.md", "# 题\n", s -> null).size());
        String next = good.replace("无", "ledge_guard");
        assertEquals(1, noteProblems("ledge_1224.md", next, s -> null).size());
        assertEquals(1, noteProblems("ledge_1224.md", next, s -> "# 旧").size());
        assertEquals(List.of(), noteProblems("ledge_1224.md", next, s -> "> 已被 ledge_1224 取代"));
        assertEquals(2, diff(Set.of("a"), Set.of("b"), "多", "少").size());
    }
}
