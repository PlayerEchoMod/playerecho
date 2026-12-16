package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;

import java.util.EnumMap;
import java.util.Map;

/** 全背包与副手可用库存，冷却中按零计。 */
public final class Stock {
    public enum Item { BLOCKS, PEARL, WIND, ROCKET, BUCKET }

    public static final Stock EMPTY = new Stock(new EnumMap<>(Item.class), false);

    private final EnumMap<Item, Integer> n;
    /** 鞘翅能用（穿着 / 快捷栏 / 背包、耐久够、过了滑翔熟练度门），由调用方判 */
    public final boolean wings;

    private Stock(EnumMap<Item, Integer> n, boolean wings) {
        this.n = n;
        this.wings = wings;
    }

    public static Stock of(Map<Item, Integer> counts, boolean wings) {
        EnumMap<Item, Integer> m = new EnumMap<>(Item.class);
        m.putAll(counts);
        return new Stock(m, wings);
    }

    public int n(Item i) {
        return n.getOrDefault(i, 0);
    }

    public static Stock of(Snapshot s, int blocks, boolean wings) {
        EnumMap<Item, Integer> m = new EnumMap<>(Item.class);
        m.put(Item.BLOCKS, blocks);
        m.put(Item.PEARL, ready(s, ItemIds.PEARL));
        m.put(Item.WIND, ready(s, ItemIds.WIND));
        m.put(Item.ROCKET, ready(s, ItemIds.ROCKET));
        m.put(Item.BUCKET, ready(s, ItemIds.WATER_BUCKET));
        return new Stock(m, wings);
    }

    private static int ready(Snapshot s, String id) {
        return s.self.cooldownTicks(id) > 0 ? 0 : s.inv.count(id);
    }

    @Override
    public String toString() {
        return n + (wings ? " wings" : "");
    }
}
