package io.github.noncontextual.playerecho.brain.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/** design/item_categories.md §2–3 */
public final class ItemCategories {
    public interface ItemFacts {
        boolean item(String id);
        boolean tag(String id);
        boolean cap(Capability cap);
    }

    public record Match(String item, String tag, Capability cap) {
        boolean test(ItemFacts facts) {
            return item != null ? facts.item(item) : tag != null ? facts.tag(tag) : facts.cap(cap);
        }
    }

    private interface Slot { int index(MaceView m, Snapshot.InventoryView inv); }

    public enum Hint {
        mace((m, inv) -> m.mace), maceBreach((m, inv) -> m.maceBreach), maceBreachInv((m, inv) -> m.maceBreachInv),
        axe((m, inv) -> m.axe), sword((m, inv) -> m.sword), spear((m, inv) -> m.spear), spearInv((m, inv) -> m.spearInv),
        wind((m, inv) -> m.wind), firework((m, inv) -> m.firework), pearl((m, inv) -> m.pearl),
        elytraHotbar((m, inv) -> m.elytraHotbar), elytraInv((m, inv) -> m.elytraInv), chestHotbar((m, inv) -> m.chestHotbar),
        foodInv((m, inv) -> m.foodInv), food((m, inv) -> inv == null ? -1 : inv.slotOf(ItemIds.FOOD)), totem((m, inv) -> inv == null ? -1 : inv.slotOf(ItemIds.TOTEM)),
        heal((m, inv) -> inv == null ? -1 : inv.slotOf(ItemIds.HEAL)), enchanted((m, inv) -> inv == null ? -1 : inv.slotOf(ItemIds.HEAL_ENCHANTED));

        final Slot slot;
        Hint(Slot slot) { this.slot = slot; }
    }

    private record Binding(Hint hint, String id, boolean mark) {}
    private record Rule<T>(String id, Predicate<T> test) {}

    public <T> Function<T, String> compile(Function<Match, Predicate<T>> bind) {
        var rules = new ArrayList<Rule<T>>();
        for (Row row : rows) for (Match m : row.match) rules.add(new Rule<>(row.id, bind.apply(m)));
        return stack -> {
            for (int i = 0; i < rules.size(); i++) {
                var rule = rules.get(i);
                if (rule.test.test(stack)) return rule.id;
            }
            return "OTHER";
        };
    }

    public void fillHints(MaceView m, Snapshot.InventoryView inv, String[] kinds, String[] marks) {
        for (int i = 0; i < bindings.size(); i++) {
            Binding b = bindings.get(i);
            if (inv == null && !b.mark) continue;
            int at = b.hint.slot.index(m, inv);
            String[] slots = b.mark ? marks : kinds;
            if (at >= 0 && at < slots.length && slots[at] == null) slots[at] = b.id;
        }
    }

    public enum Capability {
        totem, glider, flightFirework, firework, food, block, tool, shield, pearl, windCharge, mace,
        crossbow, trident, shulkerBox, longInvisibility, potionContents, chestplate, leggings, helmet, boots, equippable
    }

    public enum Supply { gapple, golden, totem, potion, tntCart, rail, arrow, pearl, firework, wind, block, reserveBox }

    public record Ctx(HabitNumbers habit, int food, boolean spawn, boolean groundWings, Set<String> carried) {
        public static Ctx of(Snapshot s, HabitNumbers habit, boolean groundWings, String[] kinds) {
            return new Ctx(habit, s.self.food, false, groundWings,
                    carried(kinds, s.inv.offhandKind, s.mace.wearingElytra || ItemIds.ELYTRA.equals(s.self.chestSlot)));
        }

        public static Set<String> carried(String[] kinds, String offhand, boolean wearingWings) {
            Set<String> ids = new HashSet<>();
            for (String k : kinds) if (k != null) ids.add(k);
            if (offhand != null) ids.add(offhand);
            if (wearingWings) ids.add("GLIDER");
            return ids;
        }
    }

    public record Eat(List<String> hold, String fallback, double priority) {
        public boolean holds(String kind) { return kind != null && hold.contains(kind); }
    }

    private record Adjustment(Predicate<Ctx> when, double add) {}

    public record Row(String id, List<Match> match, List<Hint> hints, boolean armor, String refines, String cat,
                      boolean resident, Predicate<Ctx> when, Double priority, List<Adjustment> adjust,
                      int slot, boolean offhand, boolean keep, boolean keepAlways, boolean fill, boolean weapon, double swapCost,
                      Integer want, List<String> requires, int wantBusy, boolean keepLast,
                      Supply ender, double supplyOrder, double below, ItemValue.Curve value) {
        public boolean resident(Ctx ctx) { return resident && when.test(ctx); }

        public double priority(Ctx ctx) {
            double p = priority == null ? 0 : priority;
            for (Adjustment a : adjust) if (a.when.test(ctx)) p += a.add;
            return p;
        }
    }

    private static final String FILE = "item_categories.json";
    private static volatile ItemCategories resource;
    private static RuntimeException failure;

    public static ItemCategories get() {
        if (resource == null) synchronized (ItemCategories.class) {
            if (failure != null) throw failure;
            if (resource == null) try (var in = ItemCategories.class.getResourceAsStream("/fakesoldiers/" + FILE)) {
                resource = parse(JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject());
            } catch (IOException | RuntimeException e) {
                ModLog.dataFailure(FILE, e);
                failure = new IllegalStateException(FILE, e);
                throw failure;
            }
        }
        return resource;
    }

    private final int reserveFree, workSlots, prefetchWaitTicks;
    private final List<Binding> bindings = new ArrayList<>();
    private final boolean spawnFill, runningFill;
    private final Eat eat;
    private final ItemValue.Curve empty, other;
    private final List<Row> rows;
    private final Map<String, Row> byId = new LinkedHashMap<>(), aliases = new LinkedHashMap<>();

    public static ItemCategories parse(JsonObject root) { return new ItemCategories(root); }

    private ItemCategories(JsonObject root) {
        reserveFree = integer(root, "reserveFree");
        workSlots = integer(root, "workSlots");
        prefetchWaitTicks = integer(root, "prefetchWaitTicks");
        if (reserveFree < 0 || reserveFree > 36 || workSlots < 0 || workSlots > 9 || prefetchWaitTicks <= 0)
            throw new IllegalArgumentException("reserveFree/workSlots/prefetchWaitTicks");
        JsonObject fill = root.getAsJsonObject("fill"), meal = root.getAsJsonObject("eat");
        spawnFill = bool(fill, "spawn");
        runningFill = bool(fill, "running");
        var hold = strings(meal.get("hold"));
        String fallback = string(meal.get("fallback"));
        double priority = number(meal, "priority");
        empty = curve(root.get("valueEmpty"));
        other = curve(root.get("valueOther"));
        var references = new LinkedHashMap<String, Set<String>>();
        int index = 0;
        for (var element : root.getAsJsonArray("rows")) {
            index++;
            try {
                JsonObject o = element.getAsJsonObject();
                Set<String> refs = new LinkedHashSet<>();
                Row row = parseRow(o, refs);
                var names = new HashSet<String>();
                names.add(row.id.toLowerCase(Locale.ROOT));
                if (o.has("aliases")) for (String a : strings(o.get("aliases"))) names.add(a.toLowerCase(Locale.ROOT));
                for (String a : names) if (aliases.containsKey(a)) throw new IllegalArgumentException("duplicate alias " + a);
                byId.put(row.id, row);
                references.put(row.id, refs);
                for (String a : names) aliases.put(a, row);
            } catch (RuntimeException e) {
                ModLog.dataFailure(FILE + "#" + index, e);
            }
        }
        boolean removed;
        do {
            removed = false;
            for (var it = references.entrySet().iterator(); it.hasNext();) {
                var entry = it.next();
                Row row = byId.get(entry.getKey());
                for (String ref : entry.getValue()) if (!byId.containsKey(ref)) {
                    ModLog.dataFailure(FILE + "#" + row.id, new IllegalArgumentException("unknown id " + ref));
                    byId.remove(row.id);
                    aliases.values().removeIf(r -> r == row);
                    it.remove();
                    removed = true;
                    break;
                }
            }
        } while (removed);
        rows = List.copyOf(byId.values());
        for (Row row : rows) for (Hint hint : row.hints) bindings.add(new Binding(hint, row.id, row.refines != null));
        eat = new Eat(hold.stream().filter(id -> {
            if (byId.containsKey(id)) return true;
            ModLog.dataFailure(FILE + "#eat.hold." + id, new IllegalArgumentException(id));
            return false;
        }).toList(), fallback, priority);
    }

    public int prefetchWaitTicks() { return prefetchWaitTicks; }
    public int reserveFree() { return reserveFree; }
    public int workSlots() { return workSlots; }
    public boolean fill(boolean spawn) { return spawn ? spawnFill : runningFill; }
    public Eat eat() { return eat; }
    public List<Row> rows() { return rows; }
    public Row row(String id) { return byId.get(id); }
    public boolean armor(String id) { return row(id) != null && row(id).armor; }
    public boolean keepLast(String id) { return row(id) != null && row(id).keepLast; }
    public boolean weapon(String id) { return row(id) != null && row(id).weapon; }

    ItemValue.Curve value(String kind) {
        if (kind == null) return empty;
        Row row = aliases.get(kind.toLowerCase(Locale.ROOT));
        return row == null || row.value == null ? other : row.value;
    }

    public String classify(ItemFacts facts) {
        for (Row row : rows) for (int i = 0; i < row.match.size(); i++)
            if (row.match.get(i).test(facts)) return row.id;
        return "OTHER";
    }

    private static Row parseRow(JsonObject o, Set<String> refs) {
        String id = string(o.get("id"));
        var selectors = strings(o.get("match"));
        var match = selectors.stream().map(ItemCategories::match).toList();
        boolean armor = o.has("armor") && bool(o, "armor");
        List<Hint> hints = o.has("snapshot") ? strings(o.get("snapshot")).stream().map(Hint::valueOf).toList() : List.of();
        List<String> requires = o.has("requires") ? strings(o.get("requires")) : List.of();
        refs.addAll(requires);
        if (o.has("refines")) refs.add(string(o.get("refines")));
        if (o.has("cat")) refs.add(string(o.get("cat")));
        boolean resident = o.has("state") && switch (string(o.get("state"))) {
            case "resident" -> true;
            case "onDemand" -> false;
            default -> throw new IllegalArgumentException("state");
        };
        var adjust = new ArrayList<Adjustment>();
        if (o.has("adjust")) for (var element : o.getAsJsonArray("adjust")) {
            JsonObject a = element.getAsJsonObject();
            adjust.add(new Adjustment(all(a.get("when"), refs), number(a, "add")));
        }
        int slot = o.has("slot") ? integer(o, "slot") : -1;
        if (slot < -1 || slot > 8 || slot == -1 && o.has("slot")) throw new IllegalArgumentException("slot");
        double cost = !o.has("swapCost") ? 0 : "max".equals(o.get("swapCost").getAsString())
                ? Double.POSITIVE_INFINITY : number(o, "swapCost");
        Supply supply = o.has("ender") ? Supply.valueOf(string(o.get("ender"))) : null;
        double below = supply == null ? 0 : number(o, "below");
        if (below < 0 || below > 1) throw new IllegalArgumentException("below");
        return new Row(id, match, hints, armor, o.has("refines") ? string(o.get("refines")) : null, o.has("cat") ? string(o.get("cat")) : id,
                resident, o.has("when") ? all(o.get("when"), refs) : c -> true,
                o.has("priority") ? number(o, "priority") : null, List.copyOf(adjust), slot,
                !o.has("offhand") || bool(o, "offhand"), o.has("keep") && bool(o, "keep") && !o.has("when"),
                o.has("keepAlways") && bool(o, "keepAlways"), !o.has("fill") || bool(o, "fill"), o.has("weapon") && bool(o, "weapon"), cost,
                o.has("want") ? integer(o, "want") : null, requires,
                o.has("wantBusy") ? integer(o, "wantBusy") : 0, o.has("keepLast") && bool(o, "keepLast"),
                supply, supply == null ? 0 : number(o, "supplyOrder"), below, o.has("value") ? curve(o.get("value")) : null);
    }

    private static Match match(String selector) {
        int split = selector.indexOf(':');
        String key = selector.substring(split + 1);
        if (key.isBlank() || split < 1) throw new IllegalArgumentException(selector);
        return switch (selector.substring(0, split)) {
            case "item", "tag" -> {
                boolean tag = selector.startsWith("tag:");
                if (!key.matches("([a-z0-9_.-]+:)?[a-z0-9_./-]+") || !tag && !key.contains(":"))
                    throw new IllegalArgumentException(selector);
                yield tag ? new Match(null, key, null) : new Match(key, null, null);
            }
            case "cap" -> {
                Capability cap = Capability.valueOf(key);
                yield new Match(null, null, cap);
            }
            default -> throw new IllegalArgumentException(selector);
        };
    }

    private static Predicate<Ctx> all(JsonElement array, Set<String> refs) {
        Predicate<Ctx> p = c -> true;
        for (var term : array.getAsJsonArray()) p = p.and(condition(term.getAsJsonObject(), refs));
        return p;
    }

    private static Predicate<Ctx> condition(JsonObject o, Set<String> refs) {
        if (o.has("any")) {
            Predicate<Ctx> p = c -> false;
            for (var group : o.getAsJsonArray("any")) p = p.or(all(group, refs));
            return p;
        }
        if (o.has("has")) {
            String id = string(o.get("has"));
            refs.add(id);
            return c -> c.carried.contains(id);
        }
        if (o.has("food")) {
            double min = number(o, "food");
            return c -> c.food >= min;
        }
        if (o.has("tier")) {
            String key = "tier." + string(o.get("tier"));
            double min = number(o, "min"), fallback = o.has("default") ? number(o, "default") : 0;
            return c -> c.habit != null && Math.clamp(c.habit.num(key, fallback), 0, 3) >= min;
        }
        if (o.has("habit")) {
            String key = string(o.get("habit"));
            double above = number(o, "above");
            if (!o.has("default")) return c -> c.habit != null && c.habit.required(key) > above;
            double fallback = number(o, "default");
            return c -> c.habit != null && c.habit.num(key, fallback) > above;
        }
        return switch (string(o.get("fact"))) {
            case "spawn" -> Ctx::spawn;
            case "groundWings" -> Ctx::groundWings;
            default -> throw new IllegalArgumentException("fact");
        };
    }

    private static String string(JsonElement e) {
        if (!e.getAsJsonPrimitive().isString() || e.getAsString().isBlank()) throw new IllegalArgumentException("string " + e);
        return e.getAsString();
    }

    private static List<String> strings(JsonElement array) {
        List<String> out = new ArrayList<>();
        for (var e : array.getAsJsonArray()) out.add(string(e));
        return List.copyOf(out);
    }

    private static boolean bool(JsonObject o, String key) {
        if (!o.getAsJsonPrimitive(key).isBoolean()) throw new IllegalArgumentException(key);
        return o.get(key).getAsBoolean();
    }

    private static double number(JsonObject o, String key) {
        var n = o.getAsJsonPrimitive(key);
        if (!n.isNumber() || !Double.isFinite(n.getAsDouble())) throw new IllegalArgumentException(key);
        return n.getAsDouble();
    }

    private static int integer(JsonObject o, String key) {
        double n = number(o, key);
        if (n != (int) n) throw new IllegalArgumentException(key);
        return (int) n;
    }

    private static ItemValue.Curve curve(JsonElement element) {
        var a = element.getAsJsonArray();
        if (a.size() != 3 && a.size() != 4) throw new IllegalArgumentException("value");
        for (var n : a) if (!n.getAsJsonPrimitive().isNumber() || !Double.isFinite(n.getAsDouble())) throw new IllegalArgumentException("value");
        return new ItemValue.Curve(a.get(0).getAsDouble(), a.get(1).getAsBigDecimal().intValueExact(),
                a.get(2).getAsDouble(), a.size() == 4 ? a.get(3).getAsDouble() : 0);
    }
}
