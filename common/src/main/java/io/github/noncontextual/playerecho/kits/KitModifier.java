package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.kits.KitProtocol.Diagnostic;

import java.util.BitSet;
import java.util.Set;
import java.util.regex.Pattern;

import static io.github.noncontextual.playerecho.kits.KitProtocol.*;

final class KitModifier {
    enum Flag {
        lock, clear, coherent, keepLook;

        boolean on(JsonObject step) {
            return step.has(name()) && step.get(name()).getAsBoolean();
        }
    }

    private static final Set<String> FIELDS = Set.of("slots", "match", Flag.lock.name(), Flag.clear.name(), "set", "chance", "count",
            "countFactor", "replace", Flag.coherent.name(), Flag.keepLook.name(), "lootTable", "rolls", "enchant", "durability");
    private static final Set<String> OPTIONS = Set.of("slots", "match", Flag.coherent.name(), Flag.keepLook.name(), "rolls");
    private static final Pattern RANGE = Pattern.compile("(0|[1-9][0-9]?)\\.\\.(0|[1-9][0-9]?)");

    private KitModifier() {}

    /** empty 按执行该条规则时的主背包空位展开，预留位由调用方剔除。 */
    static BitSet slots(JsonElement selection, BitSet empty, String path) {
        BitSet bits = new BitSet(INV_SLOTS);
        if (selection instanceof JsonArray a) {
            if (a.isEmpty()) throw new Diagnostic("SLOT", path, "格子列表不能为空");
            for (int i = 0; i < a.size(); i++) add(bits, a.get(i), empty, path + "[" + i + "]");
        } else add(bits, selection, empty, path);
        return bits;
    }

    private static void add(BitSet bits, JsonElement e, BitSet empty, String path) {
        if (e instanceof JsonPrimitive p && p.isNumber()) {
            double slot = p.getAsDouble();
            if (slot != Math.rint(slot) || slot < 0 || slot >= INV_SLOTS) throw new Diagnostic("SLOT", path, "无效的格子");
            bits.set((int) slot);
            return;
        }
        if (!(e instanceof JsonPrimitive p) || !p.isString()) throw new Diagnostic("SLOT", path, "非法选格");
        switch (p.getAsString()) {
            case "hotbar" -> bits.set(0, 9);
            case "inventory" -> bits.set(9, 36);
            case "armor" -> bits.set(36, 40);
            case "offhand" -> bits.set(40);
            case "all" -> bits.set(0, INV_SLOTS);
            case "empty" -> { for (int i = 9; i < 36; i++) if (empty.get(i)) bits.set(i); }
            default -> {
                var range = RANGE.matcher(p.getAsString());
                if (!range.matches()) throw new Diagnostic("SLOT", path, "非法选格：" + p);
                int lo = Integer.parseInt(range.group(1)), hi = Integer.parseInt(range.group(2));
                if (lo > hi || hi >= INV_SLOTS) throw new Diagnostic("SLOT", path, "无效的格子范围：" + p);
                bits.set(lo, hi + 1);
            }
        }
    }

    static void check(JsonObject m, String path) {
        checkUnknown(m, FIELDS, path);
        JsonElement s = m.get("slots");
        slots(s, new BitSet(), path + ".slots");
        boolean empty = new JsonPrimitive("empty").equals(s);
        if (m.keySet().stream().allMatch(OPTIONS::contains)) throw new Diagnostic("FORMAT", path, "缺少修正动作");
        if ((empty || s instanceof JsonArray a && a.contains(new JsonPrimitive("empty"))) && m.has("match")
                || m.has("set") && (m.has("replace") || m.has("lootTable"))
                || m.has("replace") && m.has("lootTable")
                || m.has("rolls") && !(empty && m.has("lootTable"))
                || m.has(Flag.keepLook.name()) && !m.has("replace")
                || m.has(Flag.coherent.name()) && !m.has("lootTable") && !m.has("replace"))
            throw new Diagnostic("CONFLICT", path, "修改动作冲突，或缺少配套字段");
        for (Flag flag : Flag.values()) if (m.has(flag.name())) bool(m.get(flag.name()), path + "." + flag.name());
        for (var f : m.entrySet()) {
            String key = f.getKey(), at = path + "." + key;
            JsonElement v = f.getValue();
            switch (key) {
                case "match" -> {
                    if (v instanceof JsonArray matches) {
                        if (matches.isEmpty()) throw new Diagnostic("ITEM", at, "match 不能为空");
                        for (var value : matches) id(value, at, true);
                    } else id(v, at, true);
                }
                case "set" -> decodeItem(v, at, false);
                case "chance" -> number(v, at, 0, 1, false);
                case "lootTable" -> id(v, at, false);
                case "replace" -> replacements(v, at);
                case "rolls" -> dist(v, at, 0, Integer.MAX_VALUE, true);
                case "count" -> dist(v, at, 1, Integer.MAX_VALUE, true);
                case "countFactor" -> dist(v, at, Double.MIN_VALUE, Double.MAX_VALUE, false);
                case "durability" -> dist(v, at, 0, 1, false);
                case "enchant" -> {
                    if (!(v instanceof JsonObject o) || !o.keySet().equals(Set.of("chance", "level")))
                        throw new Diagnostic("FORMAT", at, "附魔需要 chance 和 level");
                    dist(o.get("chance"), at + ".chance", 0, 1, false);
                    dist(o.get("level"), at + ".level", 1, 30, true);
                }
            }
        }
    }

    private static void id(JsonElement value, String path, boolean tag) {
        String id = string(value, path);
        if (tag && id.startsWith("#")) id = id.substring(1);
        if (!NS_PATH.matcher(id).matches()) throw new Diagnostic("ITEM", path, "资源 ID 非法");
    }

    private static void bool(JsonElement value, String path) {
        if (!(value instanceof JsonPrimitive p) || !p.isBoolean()) throw new Diagnostic("FORMAT", path, "须为布尔值");
    }

    private static double number(JsonElement value, String path, double lo, double hi, boolean integer) {
        if (value instanceof JsonPrimitive p && p.isNumber()) {
            double d = p.getAsDouble();
            if (d >= lo && d <= hi && (!integer || d == Math.rint(d))) return d;
        }
        throw new Diagnostic("FORMAT", path, "数值类型或范围不符");
    }

    private static void replacements(JsonElement value, String path) {
        if (!(value instanceof JsonObject o) || !o.keySet().equals(Set.of("dist", "values"))
                || !"categorical".equals(string(o.get("dist"), path))
                || !(o.get("values") instanceof JsonObject choices) || choices.isEmpty())
            throw new Diagnostic("FORMAT", path, "replace 要写 categorical 分布，至少一个选项");
        for (var choice : choices.entrySet()) {
            String label = choice.getKey();
            if (!NS_PATH.matcher(label).matches() && !label.matches("[a-z][a-z0-9_]*"))
                throw new Diagnostic("ITEM", path, "非法替换目标：" + label);
            number(choice.getValue(), path + ".values." + label, Double.MIN_VALUE, Double.MAX_VALUE, false);
        }
    }

    private static void dist(JsonElement value, String path, double lo, double hi, boolean integer) {
        if (!(value instanceof JsonObject o)) {
            number(value, path, lo, hi, integer);
            return;
        }
        switch (string(o.get("dist"), path + ".dist")) {
            case "uniform" -> {
                checkUnknown(o, Set.of("dist", "lo", "hi", "int"), path);
                if (o.has("int")) bool(o.get("int"), path + ".int");
                boolean discrete = o.has("int") && o.get("int").getAsBoolean();
                if (integer && !discrete) throw new Diagnostic("FORMAT", path, "须为整数分布");
                double min = number(o.get("lo"), path + ".lo", lo, hi, discrete);
                number(o.get("hi"), path + ".hi", min, hi, discrete);
            }
            case "beta" -> {
                checkUnknown(o, Set.of("dist", "a", "b"), path);
                if (integer) throw new Diagnostic("FORMAT", path, "须为整数分布");
                number(o.get("a"), path + ".a", Double.MIN_VALUE, Double.MAX_VALUE, false);
                number(o.get("b"), path + ".b", Double.MIN_VALUE, Double.MAX_VALUE, false);
            }
            case "bernoulli" -> {
                checkUnknown(o, Set.of("dist", "p"), path);
                if (lo > 0) throw new Diagnostic("FORMAT", path, "这个分布会得到 0，这里不允许");
                number(o.get("p"), path + ".p", 0, 1, false);
            }
            default -> throw new Diagnostic("FORMAT", path, "非法分布");
        }
    }
}
