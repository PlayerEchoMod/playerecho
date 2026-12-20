package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.brain.core.Snapshot;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import io.github.noncontextual.playerecho.brain.core.Prof;

/**
 * 快照按字段组的变化率（docs/design/snapshot_on_demand.md §1，只作测量）：debug 类别 snap 且剖析开着时，每次建完快照按组算一个值哈希，
 * 与这名兵上一次决策的同组哈希比，计数 chg:&lt;组&gt;:&lt;上一次决策的需要&gt;（累计 = 变了的次数，次数 = 决策数）。反射遍历慢，只在单独的测量跑里开，
 * 不和计时同跑。只读快照，不碰世界，不改行为。
 */
final class SnapChange {
    public static final boolean ON = io.github.noncontextual.playerecho.brain.core.DebugCat.SNAP.on;

    private record Group(String name, Function<Snapshot, Object> of, Set<String> only) {}

    private static final Set<String> PROBE_ITEMS = Set.of("mace", "maceBreach", "axe", "sword", "spear", "wind", "firework", "pearl", "elytraHotbar",
            "chestHotbar", "emptySlot", "elytraInv", "spearInv", "lungeInv", "maceBreachInv", "foodInv", "wearingElytra", "elytraUsable", "windBurst", "density", "breach",
            "lunge", "winds", "fireworks", "pearls", "rocketStock", "fireworkFlight", "fireworkLow", "fireworkLowFlight", "spearReach", "spearMinReach", "heldReach", "fed", "backpackFlex", "inventoryBusy");
    private static final Set<String> PROBE_COLUMN = Set.of("protection", "headroom", "groundY", "column");
    private static final Set<String> IDLE_NO_MATES = Set.of("on", "lookOnly", "spot", "radius", "hotbarUsed", "emptySlot", "hitBy", "hitByLeader", "enemyNear",
            "greetingLeader", "greetingSequence", "greetingAt", "greetingSelected", "greetingSafe");

    private static final List<Group> GROUPS = List.of(
            new Group("self", s -> s.self, null),
            new Group("inv", s -> s.inv, null),
            new Group("probeItems", s -> s.mace, PROBE_ITEMS),
            new Group("probeColumn", s -> s.mace, PROBE_COLUMN),
            new Group("maceOthers", s -> s.mace.others, null),
            new Group("spearAlly", s -> s.mace.spearAllyAhead, null),
            new Group("idle", s -> s.idle, IDLE_NO_MATES),
            new Group("mates", s -> s.idle.mates, null),
            new Group("matesIds", s -> { List<Integer> ids = new ArrayList<>(); for (var m : s.idle.mates) ids.add(m.id); return ids; }, null),
            new Group("mateNear", s -> s.host.mateNear, null),
            new Group("host", s -> s.host, null),
            new Group("wear", s -> s.wear, null),
            new Group("ceremony", s -> s.ceremony, null),
            new Group("restock", s -> s.restock, null),
            new Group("lift", s -> s.lift, null),
            new Group("descend", s -> s.descend, null),
            new Group("web", s -> s.web, null),
            new Group("buff", s -> s.buff, null),
            new Group("mend", s -> s.mend, null),
            new Group("items", s -> s.items, null),
            new Group("crowd", s -> s.crowd, null),
            new Group("threats", s -> List.of(s.threats, s.groundThreats), null),
            new Group("targets", s -> s.targets, null),
            new Group("command", s -> s.command, null),
            new Group("flags", s -> new Object[]{s.combatDefendOnly, s.ringWork, s.commandMove, s.ceasefire, s.stand, s.standAway}, null));

    public static long[] fresh() {
        return new long[GROUPS.size()];
    }

    /** last：这名兵上一次的各组哈希（第一次全 0，第一次不计） */
    public static void observe(Snapshot s, long[] last, boolean first) {
        if (!ON || !Prof.profile) return;
        String need = s.need == null ? "-" : s.need.name();
        for (int i = 0; i < GROUPS.size(); i++) {
            Group g = GROUPS.get(i);
            long h;
            try {
                h = hash(g.of.apply(s), g.only, new IdentityHashMap<>(), 0);
            } catch (RuntimeException ex) {
                h = -1;
            }
            if (!first) Prof.count("chg:" + g.name + ":" + need, h != last[i] ? 1 : 0);
            last[i] = h;
        }
    }

    private static final Map<Class<?>, Field[]> FIELDS = new java.util.concurrent.ConcurrentHashMap<>();

    private static Field[] fields(Class<?> c) {
        return FIELDS.computeIfAbsent(c, k -> {
            List<Field> out = new ArrayList<>();
            for (Class<?> x = k; x != null && x != Object.class; x = x.getSuperclass())
                for (Field f : x.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) continue;
                    try { f.setAccessible(true); } catch (RuntimeException ex) { continue; }
                    out.add(f);
                }
            return out.toArray(new Field[0]);
        });
    }

    private static long hash(Object o, Set<String> only, IdentityHashMap<Object, Boolean> seen, int depth) {
        if (o == null) return 0;
        if (o instanceof Number || o instanceof Boolean || o instanceof Character || o instanceof String) return o.hashCode() * 0x9E3779B97F4A7C15L + 7;
        if (o instanceof Enum<?> e) return e.name().hashCode();
        if (depth > 6 || seen.put(o, Boolean.TRUE) != null) return 1;
        Class<?> c = o.getClass();
        long h = 17;
        if (c.isArray()) {
            int n = java.lang.reflect.Array.getLength(o);
            for (int i = 0; i < n; i++) h = h * 31 + hash(java.lang.reflect.Array.get(o, i), null, seen, depth + 1);
            return h;
        }
        if (o instanceof Map<?, ?> m) {
            long sum = 0;
            for (var en : m.entrySet()) sum += hash(en.getKey(), null, seen, depth + 1) * 131 ^ hash(en.getValue(), null, seen, depth + 1);
            return sum;
        }
        if (o instanceof Collection<?> col) {
            for (Object x : col) h = h * 31 + hash(x, null, seen, depth + 1);
            return h;
        }
        // 只看本仓库的数据类：匿名类 / lambda（落点检查、按需填法）与游戏对象不进哈希
        if (!c.getName().startsWith("io.github.noncontextual.playerecho.") || c.isAnonymousClass() || c.isSynthetic() || c.getName().contains("$$Lambda")) return 3;
        for (Field f : fields(c)) {
            if (only != null && !only.contains(f.getName())) continue;
            Object v;
            try { v = f.get(o); } catch (IllegalAccessException ex) { continue; }
            h = h * 31 + f.getName().hashCode() + hash(v, null, seen, depth + 1);
        }
        return h;
    }

    private SnapChange() {}
}
