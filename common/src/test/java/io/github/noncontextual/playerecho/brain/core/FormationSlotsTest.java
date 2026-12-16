package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/** TODO 4f：阵位编号按首领分组、只数活着的兵、紧凑；死一名只挪组尾一名；连刷多批也不涨 */
class FormationSlotsTest {
    private static TreeSet<Integer> slots(FormationSlots<String, String> s, Map<String, String> living, String group) {
        TreeSet<Integer> out = new TreeSet<>();
        living.forEach((k, g) -> {
            if (g.equals(group)) out.add(s.slot(k));
        });
        return out;
    }

    private static TreeSet<Integer> range(int n) {
        TreeSet<Integer> out = new TreeSet<>();
        for (int i = 0; i < n; i++) out.add(i);
        return out;
    }

    @Test
    void compactAcrossWavesAndDeaths() {
        FormationSlots<String, String> s = new FormationSlots<>();
        Map<String, String> living = new LinkedHashMap<>();
        int next = 0;
        // 连刷 20 批、每批 6 名、上一批全死：0.6.0 的递增计数会排到 114，紧凑编号一直在 0..5
        for (int wave = 0; wave < 20; wave++) {
            living.clear();
            for (int k = 0; k < 6; k++) living.put("u" + next++, "A");
            s.update(living);
            assertEquals(range(6), slots(s, living, "A"), "wave " + wave);
        }
        // 死编号 1：只有原来的 5 号挪进 1，其余不动
        Map<String, Integer> before = new LinkedHashMap<>();
        living.keySet().forEach(k -> before.put(k, s.slot(k)));
        String dead = living.keySet().stream().filter(k -> s.slot(k) == 1).findFirst().orElseThrow();
        String tail = living.keySet().stream().filter(k -> s.slot(k) == 5).findFirst().orElseThrow();
        living.remove(dead);
        s.update(living);
        assertEquals(range(5), slots(s, living, "A"));
        for (String k : living.keySet()) {
            if (k.equals(tail)) assertEquals(1, s.slot(k));
            else assertEquals(before.get(k), s.slot(k), k + " kept its slot");
        }
        assertEquals(-1, s.slot(dead));
        // 名册没变：编号不变
        Map<String, Integer> same = new LinkedHashMap<>();
        living.keySet().forEach(k -> same.put(k, s.slot(k)));
        s.update(new LinkedHashMap<>(living));
        living.keySet().forEach(k -> assertEquals(same.get(k), s.slot(k)));
    }

    @Test
    void groupsByLeaderAndLeaderChangeMovesToNewGroup() {
        FormationSlots<String, String> s = new FormationSlots<>();
        Map<String, String> living = new LinkedHashMap<>();
        for (int k = 0; k < 4; k++) living.put("a" + k, "A");
        for (int k = 0; k < 3; k++) living.put("b" + k, "B");
        s.update(living);
        assertEquals(range(4), slots(s, living, "A"));
        assertEquals(range(3), slots(s, living, "B"));
        living.put("a0", "B");
        s.update(living);
        assertEquals(range(3), slots(s, living, "A"));
        assertEquals(range(4), slots(s, living, "B"));
        assertEquals(3, s.slot("a0"), "joins the new leader's group at the end");
    }
}
