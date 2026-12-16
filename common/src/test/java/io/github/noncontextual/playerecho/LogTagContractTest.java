package io.github.noncontextual.playerecho;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** AG1128 R8.7（U-G9）：analyze.py 解析的日志标签登记在 tools/replay/log_tags.txt，Java 里改了格式这里红，不让工具悄悄失效 */
class LogTagContractTest {
    private static final Path TAGS = Path.of("tools/replay/log_tags.txt"), TOOL = Path.of("tools/replay/analyze.py");

    @Test
    void everyParsedTagIsStillProducedAndRegistered() throws Exception {
        DevTree.only();
        Map<String, String> texts = ArchScan.texts();
        // 片段可以含格式占位（%s / {}）。去掉注释，保留源码字符串
        StringBuilder lits = new StringBuilder();
        for (String code : texts.values()) lits.append(ArchScan.strip(code, true, null)).append('\n');
        String producers = lits.toString();
        Set<String> registered = new TreeSet<>();
        List<String> missing = new ArrayList<>();
        for (String line : Files.readAllLines(TAGS, StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] f = line.split("\t");
            registered.add(f[0]);
            for (int i = 1; i < f.length; i++) if (!producers.contains(f[i])) missing.add(f[0] + " 「" + f[i] + "」");
        }
        assertTrue(missing.isEmpty(), "analyze.py 解析的日志行在 Java 里找不到（改了格式就同改 analyze.py 与 log_tags.txt）：" + missing);
        Set<String> parsed = new TreeSet<>();
        Matcher tag = Pattern.compile("\\\\\\[([a-z][a-z0-9-]*)\\\\\\]").matcher(Files.readString(TOOL, StandardCharsets.UTF_8));
        while (tag.find()) parsed.add("[" + tag.group(1) + "]");
        parsed.removeAll(registered);
        assertTrue(parsed.isEmpty(), "analyze.py 解析了没登记的标签（登记到 tools/replay/log_tags.txt）：" + parsed);
        assertTrue(registered.size() >= 4, "registry read: " + registered);
    }
}
