package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.PatchedRegistry;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 参数树加键 / 删键 / 重排不改别的键的抽值（11-04 N1 录像分叉的回归）：同一兵（种子）、同一兵种，整条出兵抽签链 UnitDraw 跑两份数据，
 * 除了动过的键，drawn / labels / 抽完的习惯树逐项相同，抽完之后战斗流的下一个数也相同
 */
class DrawKeyStabilityTest {
    private static final String[] RANKS = {"soldier", "commander"};
    private static final int SEEDS = 40;
    private static final String NEED = "{\"avoid\": {\"offset\": 0}, \"heal\": {\"offset\": 0}, \"fight\": {\"offset\": 0}, \"command\": {\"offset\": 0},"
            + " \"supply\": {\"offset\": 0}, \"idle\": {\"offset\": 0}, \"status\": \"probe\"}";
    private static final String PROBE = "{\"perUnit\": {\"dist\": \"lognormal\", \"median\": 1.0, \"sigma\": 0.5}, \"status\": \"probe\"}";

    record Draw(Map<String, Double> drawn, Map<String, String> labels, JsonObject tree, long after) {}

    static Draw unit(ContentRegistry reg, String rank, long seed) {
        Rng combat = Rng.seeded(seed);
        HabitDraw.Result r = UnitDraw.unit(reg, rank, combat, seed);
        return new Draw(r.drawn(), r.labels(), r.profile().habitTree(), combat.nextLong());
    }

    static long seed(int i) {
        return 0x5EED_0000L + i * 7919L;
    }

    /** defaults.json 的 habits 改一处后加载 */
    static ContentRegistry patched(Consumer<JsonObject> habits) throws Exception {
        return PatchedRegistry.load(ContentRegistry.DEFAULTS, o -> habits.accept(o.getAsJsonObject("habits")));
    }

    /** 在 o 的 after 键后面插入 key（after 为 null 插在最前），其余顺序不变 */
    static void insertAfter(JsonObject o, String after, String key, JsonElement v) {
        Map<String, JsonElement> old = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : o.entrySet()) old.put(e.getKey(), e.getValue());
        for (String k : old.keySet()) o.remove(k);
        if (after == null) o.add(key, v);
        for (Map.Entry<String, JsonElement> e : old.entrySet()) {
            o.add(e.getKey(), e.getValue());
            if (e.getKey().equals(after)) o.add(key, v);
        }
    }

    static void reverse(JsonObject o) {
        List<Map.Entry<String, JsonElement>> es = new ArrayList<>();
        for (Map.Entry<String, JsonElement> e : o.entrySet()) es.add(Map.entry(e.getKey(), e.getValue()));
        for (Map.Entry<String, JsonElement> e : es) o.remove(e.getKey());
        for (int i = es.size() - 1; i >= 0; i--) o.add(es.get(i).getKey(), es.get(i).getValue());
    }

    static boolean ignored(String k, Set<String> paths) {
        for (String p : paths) if (k.equals(p) || k.startsWith(p + ".")) return true;
        return false;
    }

    /** 两张表按键排序后第一个不同的键与两边的值；全同为 null */
    static String firstDiff(Map<String, ?> a, Map<String, ?> b, Set<String> skip) {
        TreeSet<String> keys = new TreeSet<>(a.keySet());
        keys.addAll(b.keySet());
        int n = 0;
        String first = null;
        for (String k : keys) {
            if (ignored(k, skip) || Objects.equals(a.get(k), b.get(k))) continue;
            n++;
            if (first == null) first = k + ": " + a.get(k) + " -> " + b.get(k);
        }
        return first == null ? null : first + " (" + n + " keys differ)";
    }

    static JsonObject without(JsonObject tree, Set<String> paths) {
        JsonObject t = tree.deepCopy();
        for (String p : paths) {
            String[] seg = p.split("\\.");
            JsonObject cur = t;
            for (int i = 0; i < seg.length - 1 && cur != null; i++)
                cur = cur.get(seg[i]) instanceof JsonObject next ? next : null;
            if (cur != null) cur.remove(seg[seg.length - 1]);
        }
        return t;
    }

    static void sameDraws(ContentRegistry a, ContentRegistry b, Set<String> skip, String what) {
        for (String rank : RANKS) {
            for (int i = 0; i < SEEDS; i++) {
                long s = seed(i);
                Draw x = unit(a, rank, s), y = unit(b, rank, s);
                String where = what + " / " + rank + " / seed " + s;
                assertNull(firstDiff(x.drawn(), y.drawn(), skip), where + ": drawn");
                assertNull(firstDiff(x.labels(), y.labels(), skip), where + ": labels");
                assertEquals(without(x.tree(), skip), without(y.tree(), skip), where + ": habit tree");
                assertEquals(x.after(), y.after(), where + ": combat stream after the draw");
            }
        }
    }

    /** 11-04 N1 的原样：need.<id>.offset 全为普通数字（不抽签），插在 invisibility 后面 */
    @Test
    void plainNumberKeyKeepsEveryDraw() throws Exception {
        ContentRegistry real = patched(h -> {});
        ContentRegistry need = patched(h -> insertAfter(h, "invisibility", "need", JsonParser.parseString(NEED)));
        sameDraws(real, need, Set.of("need"), "+need (plain numbers)");
    }

    /** 新加 perUnit 习惯（顶层最前面一个、已有节点 tap 里最前面一个）：只有它自己是新抽值，别的键与战斗流都不动 */
    @Test
    void perUnitKeyKeepsEveryOtherDraw() throws Exception {
        ContentRegistry real = patched(h -> {});
        ContentRegistry probe = patched(h -> {
            JsonObject top = new JsonObject();
            top.add("x", JsonParser.parseString(PROBE));
            insertAfter(h, null, "drawProbe", top);
            insertAfter(h.getAsJsonObject("tap"), null, "probe", JsonParser.parseString(PROBE));
        });
        sameDraws(real, probe, Set.of("drawProbe", "tap.probe"), "+perUnit probes");
        Draw d = unit(probe, "soldier", seed(0));
        assertTrue(d.drawn().containsKey("drawProbe.x") && d.drawn().containsKey("tap.probe"), "probes are drawn");
    }

    /** 删一个已有的 perUnit 习惯（tap.noResetRate）、把顶层习惯与每个顶层节点的直接子键倒序：别的键与战斗流都不动 */
    @Test
    void removingAndReorderingKeysKeepsOtherDraws() throws Exception {
        ContentRegistry real = patched(h -> {});
        ContentRegistry removed = patched(h -> h.getAsJsonObject("tap").remove("noResetRate"));
        sameDraws(real, removed, Set.of("tap.noResetRate"), "-tap.noResetRate");
        ContentRegistry reordered = patched(h -> {
            for (Map.Entry<String, JsonElement> e : h.entrySet()) if (e.getValue() instanceof JsonObject o) reverse(o);
            reverse(h);
        });
        sameDraws(real, reordered, Set.of(), "reversed key order");
    }

    @Test
    void sameSeedSameUnitAndSeedsDiffer() throws Exception {
        ContentRegistry reg = ContentRegistry.load(ContentRegistry.classpath());
        for (String rank : RANKS) {
            Draw a = unit(reg, rank, seed(1)), b = unit(reg, rank, seed(1)), c = unit(reg, rank, seed(2));
            assertEquals(a.drawn(), b.drawn(), rank);
            assertEquals(a.labels(), b.labels(), rank);
            assertEquals(a.tree(), b.tree(), rank);
            assertEquals(a.after(), b.after(), rank);
            assertNotEquals(a.drawn(), c.drawn(), rank + ": two soldiers differ");
        }
    }
}
