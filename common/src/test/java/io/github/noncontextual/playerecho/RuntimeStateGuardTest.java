package io.github.noncontextual.playerecho;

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
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AG1128 R6（S-T1）：持有 static 可变状态的类都在 RuntimeState 登记（停服 / 换存档怎么清），登记不了的在基线 arch/runtime_state_baseline.txt
 * 里各带一行理由；基线只准缩。停服钩子只许 RuntimeState 挂（表外不再另挂 STOPPING / STOPPED）
 */
class RuntimeStateGuardTest {
    static final String COLL = "(HashMap|ArrayList|HashSet|LinkedHashMap|LinkedHashSet|ArrayDeque|ConcurrentHashMap|ConcurrentLinkedQueue|CopyOnWriteArrayList"
            + "|IdentityHashMap|WeakHashMap|TreeMap|TreeSet|EnumMap|LinkedList|\\w*OpenHash\\w*|AtomicLong|AtomicInteger|AtomicReference|AtomicBoolean|BitSet)";
    /** 非 final 的 static 字段 */
    static final Pattern NON_FINAL = Pattern.compile("^[ \\t]*(?:(?:public|protected|private)\\s+)?static\\s+(?:volatile\\s+|transient\\s+)*(?!final\\b)([\\w.$<>,\\[\\] ?]+?)\\s+(\\w+)\\s*(=|;|,)", Pattern.MULTILINE);
    /** static final 的可变容器 / 数组 */
    static final Pattern MUTABLE_FINAL = Pattern.compile("^[ \\t]*(?:(?:public|protected|private)\\s+)?static\\s+final\\s+(?:volatile\\s+)?[\\w.$<>,\\[\\] ?]+?\\s+(\\w+)\\s*=\\s*(?:new\\s+(?:[\\w.]+\\.)?"
            + COLL + "\\b|new\\s+\\w+(?:\\.\\w+)*\\s*\\[)", Pattern.MULTILINE);
    static final Pattern OWNER = Pattern.compile("(?:started|stopping|stopped|reloaded|stoppedAndReloaded)\\(\"(\\w+)\"");
    static final Pattern DELEGATE = Pattern.compile("managedBy\\(\"(\\w+)\",\\s*\"(\\w+)\"\\)");
    static final Pattern PROCESS_OWNER = Pattern.compile("processLifetime\\((\\w+)\\.class\\)");
    static final Pattern STOP_HOOK = Pattern.compile("Hooks\\.STOPP(?:ING|ED)\\.register\\(");
    static final Path BASELINE = Path.of("common/src/test/resources/arch/runtime_state_baseline.txt");
    private static final Set<String> BASELINE_LIFETIMES = Set.of("jvm-constant", "per-run-diagnostics", "test-only");

    /** 文件 → 它的 static 可变字段名 */
    static Map<String, List<String>> staticState(Map<String, String> texts) {
        Map<String, List<String>> out = new TreeMap<>();
        for (var t : texts.entrySet()) {
            String s = DataSingleSourceTest.stripComments(t.getValue()).replaceAll("(?m)//.*$", "");
            List<String> names = new ArrayList<>();
            Matcher m = NON_FINAL.matcher(s);
            while (m.find()) {
                String[] type = m.group(1).trim().split("\\s+");
                if (Set.of("class", "interface", "enum", "record", "void", "abstract").contains(type[type.length - 1])) continue;
                names.add(m.group(2));
            }
            m = MUTABLE_FINAL.matcher(s);
            while (m.find()) names.add(m.group(1));
            if (!names.isEmpty()) out.put(t.getKey(), names);
        }
        return out;
    }

    static String simple(String file) {
        String f = file.substring(file.lastIndexOf('/') + 1);
        return f.substring(0, f.length() - ".java".length());
    }

    @Test
    void everyClassWithStaticStateIsRegisteredOrBaselined() throws IOException {
        Map<String, String> texts = ArchScan.texts();
        Set<String> owners = new TreeSet<>();
        Matcher m = OWNER.matcher(texts.get("boot/RuntimeState.java"));
        while (m.find()) owners.add(m.group(1));
        m = PROCESS_OWNER.matcher(texts.get("boot/RuntimeState.java"));
        while (m.find()) assertTrue(owners.add(m.group(1)), "运行期状态重复登记：" + m.group(1));
        Map<String, String> delegates = new TreeMap<>();
        m = DELEGATE.matcher(texts.get("boot/RuntimeState.java"));
        while (m.find()) assertNull(delegates.put(m.group(1), m.group(2)), "运行期状态重复委托：" + m.group(1));
        for (String name : delegates.keySet()) {
            Set<String> seen = new TreeSet<>();
            String owner = name;
            while (delegates.containsKey(owner)) {
                assertTrue(seen.add(owner), "运行期状态委托成环：" + seen);
                owner = delegates.get(owner);
            }
            assertTrue(owners.contains(owner), name + " 委托给未登记的运行期所有者 " + owner);
        }
        owners.addAll(delegates.keySet());
        Map<String, List<String>> state = staticState(texts);
        Map<String, String> base = new TreeMap<>();
        for (String l : Files.readAllLines(BASELINE, StandardCharsets.UTF_8)) {
            if (l.isBlank() || l.startsWith("#")) continue;
            String[] p = l.split("\t", 3);
            assertTrue(p.length == 3 && allowedLifetimes(p[1]) && !p[2].isBlank(), "baseline line needs a lifetime and reason: " + l);
            assertNull(base.put(p[0], p[1] + "\t" + p[2]), "duplicate baseline entry: " + p[0]);
        }
        List<String> bad = new ArrayList<>(), fresh = new ArrayList<>();
        for (var e : state.entrySet()) {
            String f = e.getKey();
            if (owners.contains(simple(f)) || f.equals("boot/RuntimeState.java")) {
                if (base.containsKey(f)) bad.add("已登记、基线该删：" + f);
                continue;
            }
            fresh.add(f + "\t" + base.getOrDefault(f, "待定：" + e.getValue()));
        }
        bad.addAll(unregistered(state, owners, base.keySet()));
        for (String f : base.keySet()) if (!state.containsKey(f) || owners.contains(simple(f))) bad.add("基线过期（已没有 static 可变状态或已登记）：" + f);
        for (String o : owners) if (state.keySet().stream().noneMatch(f -> simple(f).equals(o)) && !texts.containsKey(o + ".java")
                && texts.keySet().stream().noneMatch(f -> simple(f).equals(o))) bad.add("RuntimeState 登记了不存在的类：" + o);
        if (!bad.isEmpty()) {
            Path out = Path.of("build/arch/runtime_state_baseline.txt");
            Files.createDirectories(out.getParent());
            Files.write(out, fresh, StandardCharsets.UTF_8);
        }
        assertTrue(bad.isEmpty(), "运行期状态登记（RuntimeState / arch/runtime_state_baseline.txt，只准缩；今天的全量 build/arch/runtime_state_baseline.txt）：\n  "
                + String.join("\n  ", bad));
    }

    private static boolean allowedLifetimes(String tags) {
        List<String> parts = List.of(tags.split(",", -1));
        return BASELINE_LIFETIMES.containsAll(parts) && parts.stream().distinct().count() == parts.size();
    }

    private static List<String> unregistered(Map<String, List<String>> state, Set<String> owners, Set<String> baseline) {
        return state.entrySet().stream()
                .filter(e -> !owners.contains(simple(e.getKey())) && !baseline.contains(e.getKey()) && !e.getKey().equals("boot/RuntimeState.java"))
                .map(e -> "新的 static 可变状态没登记：" + e.getKey() + " " + e.getValue()).toList();
    }

    @Test
    void onlyRuntimeStateHooksServerStop() throws IOException {
        List<String> bad = ArchScan.texts().entrySet().stream()
                .filter(t -> !t.getKey().equals("boot/RuntimeState.java") && !t.getKey().startsWith("platform/") && STOP_HOOK.matcher(DataSingleSourceTest.stripComments(t.getValue())).find())
                .map(Map.Entry::getKey).collect(Collectors.toList());
        assertTrue(bad.isEmpty(), "停服钩子只许 RuntimeState 挂（登记一项 stopping / stopped）：" + bad);
    }

    @Test
    void scannerCatchesPlantedCases() {
        Map<String, List<String>> got = staticState(Map.of("A.java", """
                class A {
                    static int counter;
                    private static volatile boolean on = true;
                    static final Map<String, Integer> T = new HashMap<>();
                    static final int[] HIST = new int[4];
                    static final int K = 3;
                    static final List<String> FIXED = List.of("a");
                    static class Inner {}
                    // static int commented;
                }
                """));
        assertEquals(List.of("counter", "on", "T", "HIST"), got.get("A.java"));
        assertEquals(1, unregistered(got, Set.of(), Set.of()).size());
        assertEquals(List.of(), unregistered(got, Set.of("A"), Set.of()));
        assertTrue(allowedLifetimes("jvm-constant,test-only"));
        for (String invalid : List.of("", "per-world", "per-reload", "test-only,test-only", "jvm-constant,"))
            assertFalse(allowedLifetimes(invalid), invalid);
    }
}
