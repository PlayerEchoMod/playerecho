package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 阵位编号（TODO 4f，docs/SKILLS.md §6.7）：按首领分组，只给活着的兵编号，每组 0..n−1 紧凑。新兵排在组尾；有兵死亡 / 下线 / 换了首领时
 * 只把该组最后一名挪进空出的编号，其余兵编号不变（不来回换位）。0.6.0 前编号是全服递增计数，刷过几批兵后楔形 / 散兵阵位排到上百格外。
 */
public final class FormationSlots<K, G> {
    private final Map<K, G> group = new LinkedHashMap<>();
    private final Map<G, List<K>> members = new HashMap<>();
    private final Map<K, Integer> slots = new HashMap<>();

    /** living：本 tick 活着、要编号的兵 → 所跟的首领（迭代顺序 = 新兵入组的顺序） */
    public void update(Map<K, G> living) {
        if (group.equals(living)) return;
        for (Iterator<Map.Entry<K, G>> it = group.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<K, G> e = it.next();
            if (living.containsKey(e.getKey()) && Objects.equals(living.get(e.getKey()), e.getValue())) continue;
            List<K> list = members.get(e.getValue());
            int slot = slots.remove(e.getKey());
            K tail = list.removeLast();
            if (slot < list.size()) {
                list.set(slot, tail);
                slots.put(tail, slot);
            }
            if (list.isEmpty()) members.remove(e.getValue());
            it.remove();
        }
        for (Map.Entry<K, G> e : living.entrySet()) {
            if (group.containsKey(e.getKey())) continue;
            List<K> list = members.computeIfAbsent(e.getValue(), g -> new ArrayList<>());
            slots.put(e.getKey(), list.size());
            list.add(e.getKey());
            group.put(e.getKey(), e.getValue());
        }
    }

    /** 这名兵所在组的人数；不在任何组里为 0 */
    public int size(K id) {
        G g = group.get(id);
        List<K> l = g == null ? null : members.get(g);
        return l == null ? 0 : l.size();
    }

    /** 编号；不在任何组里为 −1 */
    public int slot(K id) {
        return slots.getOrDefault(id, -1);
    }

    public void clear() {
        group.clear();
        members.clear();
        slots.clear();
    }
}
