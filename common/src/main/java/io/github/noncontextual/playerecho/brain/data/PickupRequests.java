package io.github.noncontextual.playerecho.brain.data;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemValue;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.ItemCategories;
import com.google.gson.JsonObject;

import java.util.Map;

import static io.github.noncontextual.playerecho.brain.data.JsonReq.integer;
import static io.github.noncontextual.playerecho.brain.data.JsonReq.num;

/** AC-PICKUP-COMMANDED-1, SKILLS §4.10. */
public final class PickupRequests {
    private static final PerRegistry<Params> SHARED = new PerRegistry<>(r -> Params.of(r.skill("pickupNeeded").json));

    static final String INVIS = "INVIS_POTION";

    private PickupRequests() {}

    public static Params get() {
        return SHARED.get();
    }

    public record Params(double sight, double direct, int quiet, int retryAfter, int dropPatience, int pickupBase, double pickupPerBlock,
                         int lostGrace, Map<String, Integer> want, Map<String, String> requires, int blocksLowWater) {
        public static Params of(JsonObject o) {
            var want = new java.util.LinkedHashMap<String, Integer>();
            var requires = new java.util.LinkedHashMap<String, String>();
            int busy = 0;
            for (var row : ItemCategories.get().rows()) {
                if (row.want() != null) want.put(row.id(), row.want());
                if (!row.requires().isEmpty()) requires.put(row.id(), String.join("|", row.requires()));
                if ("BLOCKS".equals(row.id())) busy = row.wantBusy();
            }
            return new Params(num(o, "sight"), num(o, "direct"), integer(o, "quiet"), integer(o, "retryAfter"), integer(o, "dropPatience"),
                    integer(o, "pickupPatience.base"), num(o, "pickupPatience.perBlock"), integer(o, "lostGrace"),
                    Map.copyOf(want), Map.copyOf(requires), busy);
        }

        /** 直着按 W 走过去就行：近，且不在比安全落差更低的沿下（EDGE1223：沿下的交给寻路，落差由它按血量批） */
        public boolean straight(io.github.noncontextual.playerecho.brain.core.Vec3 self, io.github.noncontextual.playerecho.brain.core.Vec3 to) {
            return Math.hypot(to.x() - self.x(), to.z() - self.z()) <= direct && self.y() - to.y() <= NullTuning.get().nav.maxFall();
        }

        /** wantedItemNearby 的情境。不忙时能存进末影箱的也算（SA1210 §4） */
        public boolean wantedNearby(Snapshot s, boolean busy) {
            for (Snapshot.ItemView item : s.items) {
                if (Math.hypot(item.pos.x() - s.self.pos.x(), item.pos.z() - s.self.pos.z()) > sight) continue;
                if (neededItem(s, item) && (!"BLOCKS".equals(item.kind) || blocksWanted(s.inv.kindCount("BLOCKS"), busy, s.need == Need.SUPPLY))) return true;
                if (!busy && stashable(s, item)) return true;
            }
            return false;
        }

        /** 这件掉落物自己缺：种类缺，或是装着缺的种类的潜影盒（SA1210 §4） */
        public boolean neededItem(Snapshot s, Snapshot.ItemView item) {
            if (needed(s, item.kind)) return true;
            if (!"BOX".equals(item.kind)) return false;
            for (String k : item.contents) if (needed(s, k)) return true;
            return false;
        }

        /**
         * 不缺、但本军用得上、捡了能存进末影箱（SA1210 §4）：消耗品（want 里有的种类）、能存（RestockView.stashable）、捡了不占最后 RESERVE + 1 格；
         * 已缺的走 neededItem，不在这里重复
         */
        public boolean stashable(Snapshot s, Snapshot.ItemView item) {
            return s.restock.stashable && item.kind != null && (want.containsKey(item.kind) || INVIS.equals(item.kind))
                    && s.inv.freeMain() > Snapshot.InventoryView.RESERVE + 1 && !neededItem(s, item);
        }

        private boolean blocksWanted(int count, boolean busy, boolean onTrip) {
            return !busy || onTrip || count < blocksLowWater;
        }

        private boolean hasRequired(Snapshot s, String kind) {
            String req = requires.get(kind);
            if (req == null) return true;
            for (String part : req.split("\\|")) {
                if (s.inv.kindCount(part) > 0 || "GLIDER".equals(part) && ItemIds.ELYTRA.equals(s.self.chestSlot)) return true;
            }
            return false;
        }

        /** design/item_categories.md §3.4；空护甲格（碎甲）对应的部位同样列为刚需 1 件，包满时丢便宜货腾格去捡 */
        Integer limit(Snapshot s, String kind) {
            if (INVIS.equals(kind)) return s.inv.invisKeep;
            int armor = armorSlot(kind);
            if (armor >= 0) return s.wear.open[armor] ? 1 : null;
            return want.get(kind);
        }

        private static int armorSlot(String kind) {
            return switch (kind) {
                case "HELMET" -> 0;
                case "CHESTPLATE" -> 1;
                case "LEGGINGS" -> 2;
                case "BOOTS" -> 3;
                default -> -1;
            };
        }

        public boolean needed(Snapshot s, String kind) {
            Integer limit = kind == null ? null : limit(s, kind);
            return limit != null && s.inv.kindCount(kind) < limit && hasRequired(s, kind);
        }

        /** 丢掉这一格后该类物品是否会低于目标上限或失去唯一核心武器/工具（即这一格仍属于刚需，不应被当成多余品丢掉） */
        public boolean essentialSlot(Snapshot s, int slot, String kind) {
            if (kind == null) return false;
            if (ItemCategories.get().keepLast(kind)) return s.inv.kindCount(kind) - s.inv.mainCounts[slot] < 1;
            Integer limit = limit(s, kind);
            if (limit == null || !hasRequired(s, kind)) return false;
            return s.inv.kindCount(kind) - s.inv.mainCounts[slot] < limit;
        }

        /** 为捡 / 收一件 kind 腾格时丢哪一组（SA1210 §9）：边际损失（ItemValue.slotLoss）最低、低于这一件的边际增益、不是刚需、不是手上那格；同损失取数量少的。−1 = 没有 */
        public int dropFor(Snapshot s, String kind) {
            return dropFor(s, kind, 1);
        }

        /** 同上，为一组 count 件腾格（增益按 ItemValue.pickupGain） */
        public int dropFor(Snapshot s, String kind, int count) {
            // GROUP1226
            double cap = armorSlot(kind) >= 0 && needed(s, kind) ? Double.POSITIVE_INFINITY
                    : ItemValue.pickupGain(kind, s.inv.kindCount(kind), Math.max(1, count), s.inv);
            int best = -1;
            double bestLoss = Double.POSITIVE_INFINITY;
            for (int i = 0; i < 36; i++) {
                String k = s.inv.mainKinds[i];
                if (k == null || i == s.inv.selected || essentialSlot(s, i, k)) continue;
                double loss = ItemValue.slotLoss(s.inv, i);
                if (loss >= cap) continue;
                if (loss < bestLoss || loss == bestLoss && s.inv.mainCounts[i] < s.inv.mainCounts[best]) { best = i; bestLoss = loss; }
            }
            return best;
        }
    }
}
