package io.github.noncontextual.playerecho.kits;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** 工程守则第 8 条：保留命名空间在 Java、validate.py、两份 schema、中英文规范里各写一份，任一处没跟上就红。公开导出不含 docs/protocols_public，缺失则跳过 */
class ReservedNamespaceSyncTest {
    private static final Path BOT = Path.of("docs/protocols_public/bot");

    @SuppressWarnings("unchecked")
    @Test void everyCopyListsTheSameReservedNamespaces() throws Exception {
        // 公开导出既不含协议暂存目录也不含导出脚本；开发仓库里目录丢了要红，不能跳过
        Assumptions.assumeTrue(Files.exists(Path.of("tools/release/public_export.py")));
        var f = KitProtocol.class.getDeclaredField("SPECIAL_NS");
        f.setAccessible(true);
        Set<String> java = new TreeSet<>((Set<String>) f.get(null));

        assertEquals(java, words(grab(BOT.resolve("tools/validate.py"), "RESERVED_NS = \\{([^}]*)\\}")), "validate.py");
        for (String schema : new String[] {"bot.schema.json", "style.schema.json"})
            assertEquals(java, words(grab(BOT.resolve("spec/" + schema), "\\(\\?!\\(\\?:([a-z0-9_.|-]+)\\):\\)").replace('|', ' ')), schema);
        assertEquals(java, words(grab(BOT.resolve("spec/bot-protocol-v1.md"), "The namespaces (.*?) are reserved")), "bot-protocol-v1.md");
        assertEquals(java, words(grab(BOT.resolve("spec/bot-protocol-v1.zh-CN.md"), "。((?:`[a-z0-9_.-]+`、?)+) 为保留命名空间")), "bot-protocol-v1.zh-CN.md");
    }

    private static String grab(Path file, String regex) throws Exception {
        var m = Pattern.compile(regex).matcher(Files.readString(file));
        if (!m.find()) throw new AssertionError(file + " 里找不到保留命名空间：" + regex);
        return m.group(1);
    }

    private static Set<String> words(String s) {
        Set<String> out = new TreeSet<>();
        var m = Pattern.compile("[a-z0-9_.-]+").matcher(s);
        while (m.find()) if (!m.group().equals("and")) out.add(m.group());
        return out;
    }
}
