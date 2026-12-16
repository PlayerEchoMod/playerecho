package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.ItemCategories;
import io.github.noncontextual.playerecho.brain.core.ItemCategories.Ctx;
import io.github.noncontextual.playerecho.brain.core.ItemCategories.Row;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;

/** design/item_categories.md §3.3、§9a–9b */
public final class LoadoutPlan {
    private LoadoutPlan() {}

    public record Move(int from, int to) {}
    public record Plan(int[] perm, Move next) {}

    public static final class Inv {
        public final String[] kinds = new String[36];
        public int reserved = -1, borrowed;
        public final String[] marks = new String[36];
        /** 副手里的种类（同 kinds 的口径，空 = null）：图腾 / 烟花 / 盾在副手也算有（R2-3） */
        public String offhand;
        public final boolean[] held = new boolean[9];
        /** 快捷栏各格最近一次使用的 tick（HotbarRecency，{@link #target} 按它换最久没用的）；now = 本 tick */
        public final long[] lastUse = new long[9];
        public long now;

        /**
         * 运行中：快照的 mainKinds 与 flex 格。只填了锤视图格号的快照（单测夹具）按那些格号补种类、按第一格空格补"有东西"；
         * 宿主建的快照两份口径同一次扫描出来，补不进任何东西
         */
        public static Inv of(Snapshot s) {
            return of(s, ItemCategories.get());
        }

        public static Inv of(Snapshot s, ItemCategories table) {
            Inv v = new Inv();
            System.arraycopy(s.inv.mainKinds, 0, v.kinds, 0, 36);
            v.reserved = s.mace.backpackFlex;
            v.borrowed = s.inv.borrowed;
            if (s.inv.returnTo >= 0) v.borrowed |= 1 << s.inv.returnTo;
            v.offhand = s.inv.offhandKind;
            MaceView m = s.mace;
            table.fillHints(m, s.inv, v.kinds, v.marks);
            for (int h = 0; h < 9; h++) if (v.kinds[h] == null && (m.emptySlot < 0 || h < m.emptySlot)) v.kinds[h] = "OTHER";
            v.recency(HotbarRecency.active(), s.tick);
            if (m.wearingElytra) v.hold(m.chestHotbar);
            if (m.airSkillActive) v.hold(m.mace).hold(m.wind).hold(m.firework).hold(m.chestHotbar).hold(m.elytraHotbar);
            if ("tntCart".equals(s.primary)) {
                v.hold(s.inv.slotOf(ItemIds.RAIL))
                        .hold(s.inv.slotOf(ItemIds.TNT_CART))
                        .hold(s.inv.slotOf(ItemIds.FLINT))
                        .hold(s.inv.slotOf(ItemIds.FLAME_BOW))
                        .hold(s.inv.slotOf(ItemIds.LOADED_CART_CROSSBOW))
                        .hold(s.inv.slotOf(ItemIds.CART_CROSSBOW));
            }
            return v;
        }

        /** 按这名兵的使用记录填 lastUse（null = 没有记录，各格同龄，按格号从右往左） */
        public Inv recency(HotbarRecency r, long tick) {
            now = tick;
            if (r != null) for (int h = 0; h < 9; h++) lastUse[h] = r.last(h);
            return this;
        }

        /** 快捷栏格 slot 在用（取物不挤）；不是快捷栏格不记 */
        public Inv hold(int slot) {
            if (slot >= 0 && slot < 9) held[slot] = true;
            return this;
        }

        public void mark(MaceView m) {
            ItemCategories.get().fillHints(m, null, kinds, marks);
        }
    }

    static final long HELD_COST = 100_000;

    private static final Map<String, Cat> CATS = Arrays.stream(Cat.values())
            .collect(Collectors.toUnmodifiableMap(Cat::name, c -> c));

    public static Cat cat(String kind) {
        if (kind == null) return Cat.EMPTY;
        Row row = ItemCategories.get().row(kind);
        return row == null ? Cat.OTHER : CATS.getOrDefault(row.cat(), Cat.OTHER);
    }

    public static int target(Inv inv, String kind, int inUse) {
        var table = ItemCategories.get();
        var eat = table.eat();
        if (eat.fallback().equals(kind))
            for (int h = 0; h < 9; h++) if (eat.holds(inv.kinds[h]) && !inv.held[h]) return h;
        return pick(table, inv, inUse);
    }

    private static int pick(ItemCategories table, Inv inv, int inUse) {
        for (int h = 0; h < 9; h++) if (inv.kinds[h] == null && !inv.held[h]) return h;
        int best = -1;
        double top = Double.NEGATIVE_INFINITY;
        for (int h = 8; h >= 0; h--) {
            double v = score(table, inv, h, inUse);
            if (v > top) {
                top = v;
                best = h;
            }
        }
        return top <= -HELD_COST / 2 ? -1 : best;
    }

    private static double score(ItemCategories table, Inv inv, int h, int inUse) {
        double v = Math.min(inv.now - inv.lastUse[h], HELD_COST / 4);
        if (h == inUse && inv.kinds[h] != null || inv.held[h]) v -= HELD_COST;
        Row row = table.row(inv.kinds[h]);
        if (row != null) v -= Double.isInfinite(row.swapCost()) ? HELD_COST : row.swapCost();
        return v;
    }

    public static Plan plan(Inv inv, Ctx ctx) {
        return plan(inv, ctx, ItemCategories.get());
    }

    public static Plan plan(Inv inv, Ctx ctx, ItemCategories table) {
        return new Planner(inv, ctx, table).run();
    }

    /** design/item_categories.md §9d.3 */
    public static boolean retain(Inv inv, Ctx ctx, Move back) {
        var table = ItemCategories.get();
        int hot = back.to;
        Row row = table.row(inv.kinds[hot]), mark = table.row(inv.marks[hot]);
        if (row == null) return false;
        if (row.resident(ctx) || mark != null && mark.resident(ctx)) return true;
        if (!table.eat().holds(row.id()) && !row.id().equals(table.eat().fallback()) && !table.fill(ctx.spawn())) return false;
        Planner after = new Planner(inv, ctx, table);
        after.swap(back.from, hot);
        after.borrowed &= ~(1 << hot);
        int[] perm = after.run().perm();
        for (int i = 0; i < 9; i++) if (perm[i] == hot) return true;
        return false;
    }

    public static Move weapon(Inv inv, Ctx ctx) {
        var table = ItemCategories.get();
        for (int h = 0; h < 9; h++) if (table.weapon(inv.kinds[h])) return null;
        Planner planner = new Planner(inv, ctx, table);
        int[] perm = planner.run().perm();
        for (int h = 0; h < 9; h++) {
            int src = perm[h];
            if (h != inv.reserved && src >= 9 && table.weapon(inv.kinds[src])) return new Move(src, h);
        }
        for (int i = 9; i < 36; i++) if (table.weapon(inv.kinds[i])) {
            int dst = planner.destination(inv.kinds, inv.marks, -1);
            return dst < 0 ? null : new Move(i, dst);
        }
        return null;
    }

    private record Request(Row row, double priority) {}

    private static final class Planner {
        final Inv inv;
        final Ctx ctx;
        final ItemCategories table;
        final ItemCategories.Eat eat;
        final Set<String> resident = new HashSet<>(), keep = new HashSet<>();
        final String[] kinds, marks;
        final int[] perm = new int[36];
        int borrowed;
        Move first;

        Planner(Inv inv, Ctx ctx, ItemCategories table) {
            this.inv = inv;
            borrowed = inv.borrowed;
            this.ctx = ctx;
            this.table = table;
            eat = table.eat();
            kinds = inv.kinds.clone();
            marks = inv.marks.clone();
            for (int i = 0; i < 36; i++) perm[i] = kinds[i] == null ? -1 : i;
        }

        Plan run() {
            var requests = new ArrayList<Request>();
            for (Row row : table.rows()) {
                if (row.resident(ctx)) {
                    resident.add(row.id());
                    requests.add(new Request(row, row.priority(ctx)));
                }
                if (row.keepAlways() || row.keep()) keep.add(row.id());
            }
            keep.addAll(resident);
            requests.add(new Request(null, eat.priority()));
            requests.sort(Comparator.comparingDouble(Request::priority).reversed());
            for (Request request : requests) {
                Row row = request.row;
                if (row == null) {
                    meal();
                    continue;
                }
                if (row.offhand() && row.id().equals(inv.offhand)) continue;
                int src = slot(row.refines() == null ? kinds : marks, row.id(), 0);
                if (src >= 9) swap(src, destination(kinds, marks, row.slot()));
            }
            if (table.fill(ctx.spawn())) fill();
            return new Plan(perm, first);
        }

        private boolean hasHold(String[] k) {
            if (eat.holds(inv.offhand)) return true;
            for (int h = 0; h < 9; h++) if (eat.holds(k[h])) return true;
            return false;
        }

        private void meal() {
            if (hasHold(kinds)) return;
            int food = slot(kinds, eat.fallback(), 0);
            for (String id : eat.hold()) {
                int src = slot(kinds, id, 9);
                if (src < 0) continue;
                if (food >= 0 && food < 9 && (borrowed & (1 << food)) != 0) return;
                boolean replace = food >= 0 && food < 9 && food != inv.reserved && !inv.held[food];
                swap(src, replace ? food : destination(kinds, marks, -1));
                return;
            }
            if (food >= 9 && !eat.fallback().equals(inv.offhand)) swap(food, destination(kinds, marks, -1));
        }

        private int destination(String[] k, String[] labels, int preferred) {
            Inv view = new Inv();
            view.now = inv.now;
            boolean protectFood = !hasHold(k), empty = false;
            for (int h = 0; h < 9; h++) {
                view.kinds[h] = k[h];
                view.lastUse[h] = inv.lastUse[h];
                view.held[h] = h == inv.reserved || inv.held[h] || keep.contains(k[h]) || keep.contains(labels[h])
                        || protectFood && eat.fallback().equals(k[h]);
                if (!view.held[h] && k[h] == null) empty = true;
            }
            if (!empty && preferred >= 0 && !view.held[preferred]) return preferred;
            return pick(table, view, -1);
        }

        private void fill() {
            int empty = 0;
            for (int h = 0; h < 9; h++) if (kinds[h] == null && !inv.held[h]) empty++;
            for (int h = 0; h < 9 && empty > table.workSlots(); h++) {
                if (kinds[h] != null || inv.held[h] || h == inv.reserved) continue;
                double best = Double.NEGATIVE_INFINITY;
                int src = -1;
                for (int i = 9; i < 36; i++) {
                    Row row = table.row(marks[i] == null ? kinds[i] : marks[i]);
                    if (row == null || !row.fill() || row.priority() == null || resident.contains(row.id())) continue;
                    double p = row.priority(ctx);
                    if (p > best) {
                        best = p;
                        src = i;
                    }
                }
                if (src < 0) break;
                swap(src, h);
                empty--;
            }
        }

        private static int slot(String[] k, String id, int start) {
            for (int i = start; i < k.length; i++) if (id.equals(k[i])) return i;
            return -1;
        }

        private void swap(int src, int dst) {
            if (dst < 0) return;
            if (first == null) first = new Move(src, dst);
            String kind = kinds[dst], mark = marks[dst];
            int old = perm[dst];
            kinds[dst] = kinds[src];
            marks[dst] = marks[src];
            perm[dst] = perm[src];
            kinds[src] = kind;
            marks[src] = mark;
            perm[src] = old;
        }
    }
}
