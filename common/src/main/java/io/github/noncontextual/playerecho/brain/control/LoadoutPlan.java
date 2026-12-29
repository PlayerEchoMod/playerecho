package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.ItemCategories;
import io.github.noncontextual.playerecho.brain.core.ItemDemand;
import io.github.noncontextual.playerecho.brain.core.ItemCategories.Ctx;
import io.github.noncontextual.playerecho.brain.core.ItemCategories.Row;

import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

/** 快捷栏放什么：每格一个分，低的让高的（design/item_categories.md §10） */
public final class LoadoutPlan {
    private LoadoutPlan() {}

    /** gain = 换完多几分 */
    public record Move(int from, int to, double gain) {
        public Move(int from, int to) { this(from, to, 0); }
    }

    /** 手边每多一件同样的，再来一份就少值一半 */
    private static final double COPY = 0.5;

    public static final class Inv {
        public final String[] kinds = new String[36], marks = new String[36];
        public final int[] counts = new int[36];
        /** 副手里的种类（同 kinds 的口径，空 = null）：图腾 / 烟花 / 盾在副手也算有一份 */
        public String offhand;
        public int offhandCount;
        /** 这一格正在用，不动 */
        public final boolean[] held = new boolean[9];
        public ItemDemand demand;
        public long now;

        /**
         * 运行中：快照的 mainKinds。只填了锤视图格号的快照（单测夹具）按那些格号补种类、按第一格空格补"有东西"；
         * 宿主建的快照两份口径同一次扫描出来，补不进任何东西
         */
        public static Inv of(Snapshot s) {
            return of(s, ItemCategories.get());
        }

        public static Inv of(Snapshot s, ItemCategories table) {
            Inv v = new Inv();
            System.arraycopy(s.inv.mainKinds, 0, v.kinds, 0, 36);
            System.arraycopy(s.inv.mainCounts, 0, v.counts, 0, 36);
            v.offhand = s.inv.offhandKind;
            v.offhandCount = s.inv.offhandCount;
            MaceView m = s.mace;
            table.fillHints(m, s.inv, v.kinds, v.marks);
            for (int h = 0; h < 9; h++) if (v.kinds[h] == null && (m.emptySlot < 0 || h < m.emptySlot)) v.kinds[h] = "OTHER";
            v.demand = s.demand;
            v.now = s.tick;
            if (m.wearingElytra) v.hold(m.chestHotbar);
            if (m.airSkillActive) v.hold(m.mace).hold(m.wind).hold(m.firework).hold(m.chestHotbar).hold(m.elytraHotbar);
            for (String item : s.reservedItems) v.hold(s.inv.slotOf(item));
            return v;
        }

        /** 快捷栏格 slot 在用；不是快捷栏格不记 */
        public Inv hold(int slot) {
            if (slot >= 0 && slot < 9) held[slot] = true;
            return this;
        }

        public void mark(MaceView m) {
            ItemCategories.get().fillHints(m, null, kinds, marks);
        }

        public String id(int slot) {
            return marks[slot] == null ? kinds[slot] : marks[slot];
        }

        void swap(int a, int b) {
            String kind = kinds[a], mark = marks[a];
            int count = counts[a];
            counts[a] = counts[b];
            counts[b] = count;
            kinds[a] = kinds[b];
            marks[a] = marks[b];
            kinds[b] = kind;
            marks[b] = mark;
        }
    }

    private static final Map<String, Cat> CATS = Arrays.stream(Cat.values())
            .collect(Collectors.toUnmodifiableMap(Cat::name, c -> c));

    public static Cat cat(String kind) {
        if (kind == null) return Cat.EMPTY;
        Row row = ItemCategories.get().row(kind);
        return row == null ? Cat.OTHER : CATS.getOrDefault(row.cat(), Cat.OTHER);
    }

    /** slot 那件放在快捷栏值几分：没被要过按类别表的起始分，被要过按那一招估的血；空格 0 */
    static double score(Inv inv, Ctx ctx, int slot) {
        String id = inv.id(slot);
        Row row = id == null ? null : ItemCategories.get().row(id);
        if (row == null) return 0;
        double v = row.start(ctx);
        if (inv.demand != null) v = inv.demand.score(id, inv.now, v, slot < 9);
        int have = row.offhand() && id.equals(inv.offhand) ? Math.max(1, inv.offhandCount) : 0;
        for (int h = 0; h < Math.min(slot, 9); h++) if (id.equals(inv.id(h))) have += Math.max(1, inv.counts[h]);
        return have == 0 ? v : row.keepLast() || row.want() != null && row.want() == 1 ? 0 : v * Math.pow(COPY, have);
    }

    /** 换进来的放哪格：空格，没有就分最低的；在用的、手上拿着东西的 inUse 不动。没有为 −1 */
    public static int target(Inv inv, int inUse, Ctx ctx) {
        for (int h = 0; h < 9; h++) if (inv.kinds[h] == null && !inv.held[h]) return h;
        int low = -1;
        double least = Double.POSITIVE_INFINITY;
        for (int h = 8; h >= 0; h--) {
            if (inv.held[h] || h == inUse) continue;
            double v = score(inv, ctx, h);
            if (v < least) {
                least = v;
                low = h;
            }
        }
        return low;
    }

    /** 背包里分最高的换下快捷栏里分最低的；差不多为 null */
    public static Move next(Inv inv, Ctx ctx) {
        int to = target(inv, -1, ctx), from = -1;
        if (to < 0) return null;
        double top = 0;
        for (int i = 9; i < 36; i++) {
            double v = score(inv, ctx, i);
            if (v > top) {
                top = v;
                from = i;
            }
        }
        double gain = top - score(inv, ctx, to);
        return from < 0 || inv.kinds[to] != null && gain <= NeedLayer.Table.get().tieBand() ? null : new Move(from, to, gain);
    }

    /** 出生摆放：一直换到没有更好的；返回每格该放第几格的东西，−1 = 空 */
    public static int[] arrange(Inv inv, Ctx ctx) {
        int[] perm = new int[36];
        for (int i = 0; i < 36; i++) perm[i] = inv.kinds[i] == null ? -1 : i;
        for (int n = 0; n < 36; n++) {
            Move m = next(inv, ctx);
            if (m == null) break;
            inv.swap(m.from, m.to);
            int old = perm[m.to];
            perm[m.to] = perm[m.from];
            perm[m.from] = old;
        }
        return perm;
    }

    /** 快捷栏一把武器都没有时，背包里分最高的那把 */
    public static Move weapon(Inv inv, Ctx ctx) {
        var table = ItemCategories.get();
        for (int h = 0; h < 9; h++) if (table.weapon(inv.kinds[h])) return null;
        int from = -1;
        for (int i = 9; i < 36; i++)
            if (table.weapon(inv.kinds[i]) && (from < 0 || score(inv, ctx, i) > score(inv, ctx, from))) from = i;
        int to = from < 0 ? -1 : target(inv, -1, ctx);
        return to < 0 ? null : new Move(from, to);
    }
}
