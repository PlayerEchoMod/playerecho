package io.github.noncontextual.playerecho.kits;

import io.github.noncontextual.playerecho.brain.core.ItemCategories;
import io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;

/** design/item_categories.md §3.5、§9a */
public final class EnderSupply {
    private EnderSupply() {}

    /** 资源号（同 ShulkerProbe.matches）：图腾、任意烟花、珍珠、风弹、搭路方块、备用潜影盒、矿车、铁轨、箭 */
    public static final int TOTEM = 0, FIREWORK = 3, PEARL = 4, WIND_CHARGE = 5, BLOCK = 7, RESERVE_BOX = 13,
            TNT_CART = 14, RAIL = 15, ARROW = 16;

    private static int resource(ItemCategories.Supply supply) {
        return switch (supply) {
            case gapple -> ShulkerRestock.ENDER_GAPPLE;
            case golden -> ShulkerRestock.ENDER_GOLDEN;
            case totem -> TOTEM;
            case potion -> ShulkerRestock.ENDER_POTION;
            case tntCart -> TNT_CART;
            case rail -> RAIL;
            case arrow -> ARROW;
            case pearl -> PEARL;
            case firework -> FIREWORK;
            case wind -> WIND_CHARGE;
            case block -> BLOCK;
            case reserveBox -> RESERVE_BOX;
        };
    }

    private static final Map<Integer, Double> BELOW;
    public static final int[] KINDS;

    static {
        var limits = new LinkedHashMap<Integer, Double>();
        ItemCategories.get().rows().stream().filter(r -> r.ender() != null)
                .sorted(Comparator.comparingDouble(ItemCategories.Row::supplyOrder).reversed())
                .forEachOrdered(r -> limits.put(resource(r.ender()), r.below()));
        KINDS = limits.keySet().stream().mapToInt(Integer::intValue).toArray();
        BELOW = Map.copyOf(limits);
    }

    public static boolean low(int kind, int have, int kit) {
        return kit > 0 && have < kit * BELOW.getOrDefault(kind, 0.0);
    }

    public static int due(int[] kit, java.util.function.IntUnaryOperator have, java.util.function.IntPredicate stored) {
        for (int kind : KINDS) if (kit[kind] > 0 && low(kind, have.applyAsInt(kind), kit[kind]) && stored.test(kind)) return kind;
        return -1;
    }

    /**
     * 开箱取这一类要 shift 点几组：stacks = 末影箱 27 格里这一类每格的件数（不是这一类为 0），按格号从前往后取（原版 shift 点一次拿走整组，
     * 输入层每一下点的是还剩下的第一格）。身上到 kit 数就停，所以最多多出最后取的那一组；limit = 这一类还能占的组数（背包空格）
     */
    public static int takes(int have, int kit, int[] stacks, int limit) {
        int n = 0;
        for (int count : stacks) {
            if (have >= kit || n >= limit) break;
            if (count <= 0) continue;
            have += count;
            n++;
        }
        return n;
    }
}
