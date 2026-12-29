package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.ItemCategories;
import io.github.noncontextual.playerecho.brain.core.HabitNumbers;
import io.github.noncontextual.playerecho.brain.core.MovementPolicy;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.core.ItemValue;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Snapshot.RestockView.Source;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.PickupRequests.Params;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

/** CHOICE1227 */
record SupplyPlan(Source carried, boolean mapped) {
    static final double SAFE_RANGE = MovementPolicy.supplySafeRange();
    static final long DROP_KEY = AtomFailMemory.key("pickup:drop");
    static final int ENDER_GAPPLE = 11, ENDER_GOLDEN = 12;

    static boolean threatened(Snapshot s) {
        if (s.self.freshHit) return true;
        for (var e : s.targets) if (e.located() && e.dist <= SAFE_RANGE) return true;
        return false;
    }

    static boolean restorative(int resource, Snapshot s) {
        return resource == 1 || resource == ENDER_GAPPLE || resource == ENDER_GOLDEN || resource == 2 && s.self.food < 20;
    }

    static long dropPremise(Snapshot s, int slot) {
        return AtomFailMemory.sig(slot, slot < 0 ? 0 : java.util.Objects.hashCode(s.inv.mainKinds[slot]));
    }

    static long siteKey(Vec3 site) {
        return Moves.pack((int) Math.floor(site.x()), (int) Math.floor(site.y()), (int) Math.floor(site.z()));
    }

    static boolean siteFailed(AtomFailMemory fails, Vec3 site, long now) {
        return fails != null && site != null && !fails.worth(AtomFailMemory.Kind.RESTOCK_SITE, siteKey(site),
                0, (int) now, AtomFailMemory.RETRY_COST);
    }

    static double hv(HabitView h, String key) {
        return h == null ? HabitNumbers.builtInDefault(key) : h.required(key);
    }

    static double walkCost(double distance, boolean combat, HabitView h) {
        return distance * hv(h, "supply.walkTicks") * (combat ? hv(h, "supply.combatWalk") : 1);
    }

    static double ownTripCost(HabitView h) {
        double tier = Math.clamp(hv(h, "tier.reaction"), 0, 3);
        return hv(h, "supply.ownTripTicks") * (1 + (2 - tier) / 6);
    }

    private static final double DIST_DECAY = 0.08;
    private static final SupplyPlan MAP = new SupplyPlan(null, true);

    static int room(Snapshot s, Snapshot.ItemView v, boolean cleared) {
        return s.inv.freeMain() > Snapshot.InventoryView.RESERVE || cleared ? v.room : Math.min(v.room, v.stackRoom);
    }

    static double pickup(Snapshot s, Snapshot.ItemView v, Params prm, AtomFailMemory fails,
                         boolean close, int room, double stashWeight) {
        if (fails != null && !fails.worth(AtomFailMemory.Kind.PICKUP, v.id, AtomFailMemory.cell(v.pos), (int) s.tick, AtomFailMemory.RETRY_COST)) return 0;
        double d = Math.hypot(v.pos.x() - s.self.pos.x(), v.pos.z() - s.self.pos.z());
        if (d > prm.sight()) return 0;
        boolean need = prm.neededItem(s, v);
        // SA1210 §4：不缺、能存进末影箱的，只在不忙（没有命令赶路、没有目标）时捡，不为它腾格
        if (!need && (stashWeight <= 0 || s.commandMove || s.target() != null || !prm.stashable(s, v))) return 0;
        // 已有同类中近战主武器时不再去捡地上的重复/下位剑斧（如持下界合金剑不捡钻石剑）
        if (("SWORD".equals(v.kind) || "AXE".equals(v.kind)) && s.inv.kindCount(v.kind) > 0) return 0;
        if (close && (!need || room <= 0 || !prm.straight(s.self.pos, v.pos))) return 0;
        double dropPenalty = 0;
        if (!need && room <= 0) return 0;
        if (room <= 0) {
            int slot = prm.dropFor(s, v.kind, Math.max(1, v.count));
            if (slot < 0 || fails != null && !fails.worth(AtomFailMemory.Kind.INV, DROP_KEY, dropPremise(s, slot), (int) s.tick,
                    AtomFailMemory.RETRY_COST)) return 0;
            String dk = slot < s.inv.mainKinds.length ? s.inv.mainKinds[slot] : null;
            int dc = slot < s.inv.mainCounts.length ? Math.max(1, s.inv.mainCounts[slot]) : 1;
            dropPenalty = dk == null ? ItemValue.marginal("other", 0)
                    : ItemValue.dropLoss(dk, s.inv.kindCount(dk), dc, s.inv);
        }
        int have = s.inv.kindCount(v.kind);
        int count = room > 0 ? Math.min(room, Math.max(1, v.count)) : Math.max(1, v.count);
        double gain = ItemValue.pickupGain(v.kind, have, count, s.inv) * (need ? 1 : stashWeight);
        double walk = Math.ceil(v.pos.sub(s.self.pos).length() * io.github.noncontextual.playerecho.brain.control.route.Primitives.WALK);
        gain = NeedValue.worth(s, gain, 1 + walk);
        return Math.max(0, gain - dropPenalty) / (1.0 + DIST_DECAY * d);
    }

    private static final String[][] RESOURCE_KINDS = resourceKinds();

    private static String[][] resourceKinds() {
        String[][] legacy={{"TOTEM"},{"APPLE","ENCHANTED_APPLE"},{"FOOD"},{"FIREWORK","FLIGHT_FIREWORK"},{"PEARL"},{"WIND","BREEZE_ROD"},{"INVIS_POTION"},
                {"BLOCKS"},{"FLIGHT_FIREWORK"},{"XP_BOTTLE"},{"POTION","INVIS_POTION"},{"ENCHANTED_APPLE"},{"APPLE"},{"BOX"},null,null,{"ARROW"}};
        var kinds = java.util.Arrays.copyOf(legacy, Integer.SIZE);
        for (var row : ItemCategories.get().rows()) if (row.box() != null)
            kinds[row.box().resource()] = new String[]{row.id()};
        return kinds;
    }

    static String kind(int resource) {
        return resource >= 0 && resource < RESOURCE_KINDS.length && RESOURCE_KINDS[resource] != null
                ? RESOURCE_KINDS[resource][0] : "BOX";
    }

    private static double gain(Snapshot s, int resource) {
        String kind = kind(resource);
        return ItemValue.marginal(kind, s.inv.kindCount(kind), s.inv);
    }

    static Source carried(Snapshot s) {
        Source best = null;
        double value = Double.NEGATIVE_INFINITY;
        for (var src : s.restock.sources) {
            if (s.hpLow && !restorative(src.resource(), s)) continue;
            double score = gain(s, src.resource());
            if (score > value || score == value && best != null && best.slot() >= 9 && src.slot() < 9) {
                best = src;
                value = score;
            }
        }
        return best;
    }

    static boolean usable(Snapshot s, AtomFailMemory fails, double walk, double own) {
        var v = s.restock;
        return v.mapSite != null && walk <= own && (!s.hpLow || restorative(v.mapResource, s))
                && !siteFailed(fails, v.mapSite, s.tick);
    }

    static SupplyPlan choose(Snapshot s, HabitView h, Params prm, AtomFailMemory fails, boolean combat) {
        var v = s.restock;
        Source src = v.allowed && v.candidate != null && !siteFailed(fails, v.candidate, s.tick)
                ? carried(s) : null;
        if (src == null && v.mapSite == null) return null;
        double own = ownTripCost(h);
        double walk = v.mapSite == null ? Double.POSITIVE_INFINITY : walkCost(v.mapDistance, combat, h);
        boolean map = usable(s, fails, walk, own)
                && (src == null || gain(s, v.mapResource) + (own - walk) * hv(h, "supply.tickValue") >= gain(s, src.resource()));
        if (!map && src == null) return null;
        int res = map ? v.mapResource : src.resource();
        String[] kinds = res >= 0 && res < RESOURCE_KINDS.length ? RESOURCE_KINDS[res] : null;
        if (kinds != null && !s.items.isEmpty()) {
            double trip = map ? walk : own;
            boolean close = threatened(s);
            for (var it : s.items) {
                boolean match = false;
                for (String k : kinds) if (k.equals(it.kind) || "BOX".equals(it.kind) && it.contents.contains(k)) {
                    match = true;
                    break;
                }
                if (!match || walkCost(Math.hypot(it.pos.x() - s.self.pos.x(), it.pos.z() - s.self.pos.z()), combat, h) >= trip) continue;
                if (pickup(s, it, prm, fails, close, room(s, it, false), 0) > 0) return null;
            }
        }
        return map ? MAP : new SupplyPlan(src, false);
    }
}
