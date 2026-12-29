package io.github.noncontextual.playerecho.brain.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
        crossbow, trident, reachWeapon, shulkerBox, longInvisibility, potionContents, chestplate, leggings, helmet, boots, equippable
    }

    public enum Supply { gapple, golden, totem, potion, arrow, pearl, firework, wind, block, reserveBox }

    /** ROSTER1226 */
    public static final int STASH = 17;
    public record Box(int resource, int stacks) {}

    public record Ctx(HabitNumbers habit, Set<String> carried) {
        public static Ctx of(Snapshot s, HabitNumbers habit, String[] kinds) {
            return new Ctx(habit,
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

    public record Row(String id, List<Match> match, List<Hint> hints, boolean armor, String refines, String cat,
                      double start, Predicate<Ctx> when, boolean offhand, boolean weapon,
                      Integer want, List<String> requires, int wantBusy, boolean keepLast,
                      Supply ender, Box box, double supplyOrder, double below, ItemValue.Curve value) {
        /** 没被要过时在快捷栏值几分 */
        public double start(Ctx ctx) { return start > 0 && when.test(ctx) ? start : 0; }
    }

    private static final String FILE = "item_categories.json";
    private static volatile ItemCategories resource;
    private static RuntimeException failure;

    public static ItemCategories get() {
        if (resource == null) synchronized (ItemCategories.class) {
            if (failure != null) throw failure;
            if (resource == null) try {
                resource = parse(bundled(BundledData.root()));
            } catch (IOException | RuntimeException e) {
                ModLog.dataFailure(FILE, e);
                failure = new IllegalStateException(FILE, e);
                throw failure;
            }
        }
        return resource;
    }

    static JsonObject bundled(Path root) throws IOException {
        JsonObject table;
        try (var in = Files.newBufferedReader(root.resolve(FILE), StandardCharsets.UTF_8)) {
            table = JsonParser.parseReader(in).getAsJsonObject();
        }
        var extra = new JsonArray();
        try (var files = Files.list(root.resolve("items"))) {
            for (var file : files.filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
                try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    extra.addAll(JsonParser.parseReader(reader).getAsJsonArray());
                } catch (IOException | RuntimeException e) {
                    ModLog.dataFailure("items/" + file.getFileName(), e);
                    throw e;
                }
            }
        }
        var marker = new JsonObject();
        marker.addProperty("include", "items");
        var rows = new JsonArray();
        boolean included = false;
        for (var row : table.getAsJsonArray("rows")) {
            if (!marker.equals(row)) rows.add(row);
            else {
                if (included) throw new IllegalArgumentException("duplicate items include");
                rows.addAll(extra);
                included = true;
            }
        }
        if (!included) throw new IllegalArgumentException("missing items include");
        table.add("rows", rows);
        return table;
    }

    private final Row[] boxes = new Row[Integer.SIZE];
    private final int reserveFree;
    private final List<Binding> bindings = new ArrayList<>();
    private final ItemValue.Curve empty, other;
    private final List<Row> rows;
    private final Map<String, Row> byId = new LinkedHashMap<>(), aliases = new LinkedHashMap<>();

    public static ItemCategories parse(JsonObject root) { return new ItemCategories(root); }

    private ItemCategories(JsonObject root) {
        reserveFree = integer(root, "reserveFree");
        if (reserveFree < 0 || reserveFree > 36) throw new IllegalArgumentException("reserveFree");
        empty = curve(root.get("valueEmpty"));
        other = curve(root.get("valueOther"));
        var references = new LinkedHashMap<String, Set<String>>();
        var boxItems = new HashSet<String>();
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
                if (row.box != null) {
                    if (boxes[row.box.resource] != null) throw new IllegalArgumentException("duplicate box " + row.box.resource);
                    if (!boxItems.add(row.match.getFirst().item)) throw new IllegalArgumentException("duplicate box item " + row.id);
                    boxes[row.box.resource] = row;
                }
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
                    if (row.box != null) boxes[row.box.resource] = null;
                    aliases.values().removeIf(r -> r == row);
                    it.remove();
                    removed = true;
                    break;
                }
            }
        } while (removed);
        rows = List.copyOf(byId.values());
        for (Row row : rows) for (Hint hint : row.hints) bindings.add(new Binding(hint, row.id, row.refines != null));
    }

    public int reserveFree() { return reserveFree; }
    public List<Row> rows() { return rows; }
    public Row box(int resource) { return resource >= 0 && resource < boxes.length ? boxes[resource] : null; }
    public int stacks(int resource) { return box(resource) == null ? 1 : boxes[resource].box.stacks; }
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
        Supply supply = o.has("ender") ? Supply.valueOf(string(o.get("ender"))) : null;
        Box box = null;
        if (o.has("box")) {
            int resource = integer(o, "box");
            int stacks = o.has("stacks") ? integer(o, "stacks") : 1;
            if (resource != 14 && resource != 15 && (resource <= STASH || resource >= Integer.SIZE)
                    || supply != null || match.size() != 1 || match.getFirst().item == null || stacks < 1 || stacks > 27)
                throw new IllegalArgumentException("box");
            box = new Box(resource, stacks);
        }
        boolean stocked = supply != null || box != null;
        double below = stocked ? number(o, "below") : 0;
        if (below < 0 || below > 1) throw new IllegalArgumentException("below");
        return new Row(id, match, hints, armor, o.has("refines") ? string(o.get("refines")) : null, o.has("cat") ? string(o.get("cat")) : id,
                o.has("start") ? number(o, "start") : 0, o.has("when") ? all(o.get("when"), refs) : c -> true,
                !o.has("offhand") || bool(o, "offhand"), o.has("weapon") && bool(o, "weapon"),
                o.has("want") ? integer(o, "want") : null, requires,
                o.has("wantBusy") ? integer(o, "wantBusy") : 0, o.has("keepLast") && bool(o, "keepLast"),
                supply, box, stocked ? number(o, "supplyOrder") : 0, below, o.has("value") ? curve(o.get("value")) : null);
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
        throw new IllegalArgumentException("condition " + o);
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
