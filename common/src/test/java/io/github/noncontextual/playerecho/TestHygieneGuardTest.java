package io.github.noncontextual.playerecho;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** GameTest 侧的守卫（AG1128 R10）：公共夹具（U-G5）、C19 测试口径棘轮（U-G6）、隔离清单（U-G7）。基线在 common/src/test/resources/arch/，只准缩 */
class TestHygieneGuardTest {
    static final Path GT = Path.of("fabric/src/gametest/java/io/github/noncontextual/playerecho");
    static final Path ENVS = Path.of("fabric/src/gametest/resources/data/fakesoldiers-gametest/test_environment");
    static final Path QUARANTINE = Path.of("tools/gt/quarantine.txt");

    @Test
    void smokeOnlyContainsUniqueNonQuarantinedEnvironments() throws IOException {
        var excluded = new TreeSet<>(GameTestOrder.names(QUARANTINE));
        var seen = new TreeSet<String>();
        for (String env : GameTestOrder.names(QUARANTINE.resolveSibling("smoke.txt"))) {
            assertTrue(seen.add(env) && !excluded.contains(env) && Files.exists(ENVS.resolve(env + ".json")), env);
        }
        assertTrue(!seen.isEmpty());
    }

    @Test
    void explicitOrderKeepsAllBatchesOnceAndRejectsPartialOrEmptyRuns(@org.junit.jupiter.api.io.TempDir Path dir) throws IOException {
        var file = dir.resolve("order.txt");
        Files.writeString(file, "\uFEFF# environments\r\n second\t说明\r\n\n  # ignored\nfirst\nsecond\n");
        var batches = List.of("first.0", "second.0", "other.0", "second.1");
        assertEquals(List.of("second.0", "second.1", "first.0"),
                GameTestOrder.select(file, batches, s -> s.substring(0, s.indexOf('.'))));
        Files.writeString(file, "first.0\nmissing\n");
        var missing = assertThrows(IllegalArgumentException.class, () -> GameTestOrder.select(file, batches, s -> s));
        assertTrue(missing.getMessage().contains("missing"));
        Files.writeString(file, "# nothing selected\n");
        assertThrows(IllegalArgumentException.class, () -> GameTestOrder.select(file, batches, s -> s));
    }

    @Test
    void allGameTestsAreRegisteredInFabric() throws IOException {
        var registered = new TreeSet<String>();
        var mod = Path.of("fabric/src/gametest/resources/fabric.mod.json");
        try (var reader = Files.newBufferedReader(mod, StandardCharsets.UTF_8)) {
            var entries = JsonParser.parseReader(reader).getAsJsonObject().getAsJsonObject("entrypoints")
                    .getAsJsonArray("fabric-gametest");
            for (var entry : entries) assertTrue(registered.add(entry.getAsString()), "重复登记 " + entry);
        }
        var annotation = Pattern.compile("@GameTest\\s*\\(");
        var missing = new TreeSet<String>();
        for (var file : gametests().entrySet()) {
            if (!annotation.matcher(file.getValue()).find()) continue;
            String name = getClass().getPackageName() + "." + file.getKey().replace('/', '.').replaceFirst("\\.java$", "");
            if (!registered.remove(name)) missing.add(name);
        }
        assertTrue(missing.isEmpty() && registered.isEmpty(), "漏登记 " + missing + "，多余登记 " + registered);
    }

    /** rel → 抹掉注释、留字符串的源码 */
    static Map<String, String> gametests() throws IOException {
        Map<String, String> out = new TreeMap<>();
        try (Stream<Path> files = Files.walk(GT)) {
            for (Path f : (Iterable<Path>) files.filter(x -> x.toString().endsWith(".java")).sorted()::iterator)
                out.put(GT.relativize(f).toString().replace('\\', '/'), ArchScan.strip(Files.readString(f, StandardCharsets.UTF_8), true, null));
        }
        return out;
    }

    static int count(Pattern p, String code) {
        int n = 0;
        for (Matcher m = p.matcher(code); m.find(); ) n++;
        return n;
    }

    static final Set<String> FIXTURE_HOMES = Set.of("GtFixtures.java", "LoreAsserts.java");
    static final Pattern FIXTURE_DEF = Pattern.compile("(?m)^\\s*(?:(?:private|public|protected)\\s+)?static\\s+[\\w<>\\[\\].,? ]+?\\s+(master|killMaster|fill|fillQuiet|fillUpdate|click|press|lore|panel)\\s*\\(");
    static final Pattern LORE_READ = Pattern.compile("\\.get\\(\\s*(?:net\\.minecraft\\.core\\.component\\.)?DataComponents\\.LORE\\s*\\)");
    /** C19 写死格位：getItem(3) / getSlot(3) / clicked(3, …) / click(p, 3…) */
    static final Pattern SLOT_LITERAL = Pattern.compile("\\b(?:getItem|getSlot)\\(\\s*\\d+\\s*\\)|\\bclicked\\(\\s*\\d+\\s*,|\\bclick\\(\\s*[\\w.]+\\s*,\\s*\\d+\\s*[,)]");
    /** C19 整串说明：拍平成一个字符串再比（LoreAsserts.text、String.valueOf(说明组件)） */
    static final Pattern WHOLE_LORE = Pattern.compile("\\bLoreAsserts\\.text\\(|String\\.valueOf\\(\\s*LoreAsserts\\.raw\\(");

    static final String FIXTURE_HEADER = """
            # GameTest 私有夹具副本棘轮（AG1128 R10，U-G5）：测试类里自己定义的 master / killMaster / fill / click / press / lore / panel，逐文件。
            # 一行「文件 次数」。变多 = 红（用 GtFixtures、读说明用 LoreAsserts）；只准减，减了把基线降下来。
            """;
    static final String SLOT_HEADER = """
            # C19 写死格位棘轮（AG1128 R10，U-G6）：GameTest 里 getItem(数字) / getSlot(数字) / clicked(数字, …) / click(玩家, 数字…)，逐文件。
            # 一行「文件 次数」。变多 = 红（面板格按控件查：StrikePanel.slot(view, Control)、GtFixtures.click(ctx, p, Control, 键)；背包按物品查：KitFind）；只准减。
            """;
    static final String LORE_HEADER = """
            # C19 整串说明棘轮（AG1128 R10，U-G6）：GameTest 里把说明拍平成一串再比（LoreAsserts.text、String.valueOf(LoreAsserts.raw(…))），逐文件。
            # 一行「文件 次数」。变多 = 红（按段查：LoreAsserts.kv / action / intro / lines）；只准减。
            """;

    Map<String, Integer> counts(Pattern p, Set<String> skip) throws IOException {
        Map<String, Integer> got = new TreeMap<>();
        for (var e : gametests().entrySet()) {
            if (skip.contains(e.getKey())) continue;
            int n = count(p, e.getValue());
            if (n > 0) got.put(e.getKey(), n);
        }
        return got;
    }

    @Test
    void fixtureCopiesOnlyShrink() throws IOException {
        String d = ArchScan.countDiff("gt_fixture_copies.txt", counts(FIXTURE_DEF, FIXTURE_HOMES), FIXTURE_HEADER);
        assertTrue(d == null, "GameTest 私有夹具副本（common/src/test/resources/arch/gt_fixture_copies.txt；用 GtFixtures）：\n  " + d);
    }

    @Test
    void loreReadsOnlyInLoreAsserts() throws IOException {
        Map<String, Integer> got = counts(LORE_READ, Set.of("LoreAsserts.java"));
        assertTrue(got.isEmpty(), "GameTest 直接读 DataComponents.LORE（改用 LoreAsserts.lines / kv / raw）：" + got);
    }

    @Test
    void c19SlotLiteralsOnlyShrink() throws IOException {
        String d = ArchScan.countDiff("c19_slot_literals.txt", counts(SLOT_LITERAL, FIXTURE_HOMES), SLOT_HEADER);
        assertTrue(d == null, "C19 写死格位（common/src/test/resources/arch/c19_slot_literals.txt）：\n  " + d);
    }

    @Test
    void c19WholeLoreOnlyShrink() throws IOException {
        String d = ArchScan.countDiff("c19_whole_lore.txt", counts(WHOLE_LORE, FIXTURE_HOMES), LORE_HEADER);
        assertTrue(d == null, "C19 整串说明（common/src/test/resources/arch/c19_whole_lore.txt）：\n  " + d);
    }

    @Test
    void hygieneScannersCatchPlantedCases() {
        String plant = ArchScan.strip("""
                class P {
                    private static void master(GameTestHelper ctx, String n, Vec3 r) {}
                    static java.util.List<String> lore(ItemStack s) { return null; }
                    // private static void click(ServerPlayer p, int slot) {}
                    void t() {
                        var l = s.get(net.minecraft.core.component.DataComponents.LORE);
                        p.getInventory().getItem(3); menu.getSlot(12); menu.clicked(5, 0, ClickType.PICKUP, p); GtFixtures.click(p, 7);
                        p.getInventory().getItem(slot); StrikePanel.slot(v, c);
                        String a = LoreAsserts.text(s), b = String.valueOf(LoreAsserts.raw(s));
                    }
                }
                """, true, null);
        assertEquals(2, count(FIXTURE_DEF, plant));
        assertEquals(1, count(LORE_READ, plant));
        assertEquals(4, count(SLOT_LITERAL, plant));
        assertEquals(2, count(WHOLE_LORE, plant));
    }

    // ---------------- 隔离清单（U-G7） ----------------

    /** 表头「# 类：」那几行里定义的类名 */
    static final Pattern CLASS_DEF = Pattern.compile("^#\\s+([A-Z][A-Z?-]*)\\s*=");

    @Test
    void quarantineEntriesAreRealAndClassified() throws IOException {
        DevTree.only();
        List<String> lines = Files.readAllLines(QUARANTINE, StandardCharsets.UTF_8);
        Set<String> classes = new TreeSet<>();
        for (String l : lines) {
            Matcher m = CLASS_DEF.matcher(l);
            if (m.find()) classes.add(m.group(1));
        }
        assertTrue(classes.size() >= 6, "quarantine.txt 表头没有类定义（# A = …）：" + classes);
        Set<String> envs = new TreeSet<>();
        try (Stream<Path> fs = Files.list(ENVS)) {
            fs.forEach(f -> envs.add(f.getFileName().toString().replaceFirst("\\.json$", "")));
        }
        List<String> bad = new ArrayList<>();
        Set<String> seen = new TreeSet<>();
        for (String l : lines) {
            if (l.isBlank() || l.startsWith("#")) continue;
            String[] f = l.split("\t", -1);
            if (f.length < 3) {
                bad.add("不是「环境<TAB>类<TAB>说明」：" + l);
                continue;
            }
            if (!envs.contains(f[0])) bad.add("环境不存在：" + f[0]);
            if (!classes.contains(f[1])) bad.add("类没在表头定义：" + f[0] + " " + f[1]);
            if (!seen.add(f[0])) bad.add("重复：" + f[0]);
        }
        assertTrue(bad.isEmpty(), "tools/gt/quarantine.txt：\n  " + String.join("\n  ", bad));
    }
}
