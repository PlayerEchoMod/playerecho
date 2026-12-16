package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;

/**
 * 每种移动道具身上有几个（O11 M1，docs/design/movement_fit_o11.md §2.7、§3.2）。口径只有一条：
 * <ul>
 *   <li>{@link #n} = 可用数 n：背包 36 格 + 副手的总数（快照 inv.counts / kindCount）；物品冷却中按 0。选路打分的 g(n) 只读它。</li>
 *   <li>{@link #inHotbar} = 在快捷栏（不用先取物就能出手）。现行的可行性门（珍珠过沟、赶路珍珠、下高处）读的是它，O11 改为读 n 前保持不变。</li>
 * </ul>
 * 没有快照的调用处（寻路块数预算等）读 BLOCK 用 brain/perception/SnapshotBuilder.blockCount(实体)：同一判定（种类 BLOCKS，含副手）。
 */
public final class ItemCounts {
    public enum Item {
        BLOCK(null, "BLOCKS", ItemIds.BLOCK),
        PEARL(ItemIds.PEARL, null, ItemIds.PEARL),
        WIND(ItemIds.WIND, null, ItemIds.WIND),
        FIREWORK(null, "FLIGHT_FIREWORK", ItemIds.FLIGHT_ROCKET),
        WATER_BUCKET(ItemIds.WATER_BUCKET, null, ItemIds.WATER_BUCKET);

        /** 物品 id（按 id 数、查冷却），或快照的种类名（kindCount）；selector 查快捷栏 */
        final String id, kind, selector;

        Item(String id, String kind, String selector) {
            this.id = id;
            this.kind = kind;
            this.selector = selector;
        }
    }

    private final Snapshot s;

    private ItemCounts(Snapshot s) {
        this.s = s;
    }

    public static ItemCounts of(Snapshot s) {
        return new ItemCounts(s);
    }

    public int n(Item i) {
        if (cooling(i)) return 0;
        return i.id != null ? s.inv.count(i.id) : s.inv.kindCount(i.kind);
    }

    public boolean inHotbar(Item i) {
        return s.inv.slotOf(i.selector) >= 0;
    }

    public boolean cooling(Item i) {
        return i.id != null && s.self.itemCooldowns.containsKey(i.id);
    }
}
