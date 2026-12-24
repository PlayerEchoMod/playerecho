package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.kits.KitIds;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;

import static io.github.noncontextual.playerecho.platform.CommandBuilders.argument;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.literal;

/**
 * 自建条目共用的子命令：copy、new、rename、delete、icon。条目写名字、自建编号或完整引用；新名字写在最后，可以带空格。
 * 看不懂的输入抛 IllegalArgumentException，由 {@link #act} 写成回执
 */
final class EntryCommands {
    private EntryCommands() {}

    /** blank = new 的底；copy = 从引用起一条新的，为 null 时没有 copy、new；rename、icon = 换掉那一项的同一条，没有图标的类型 icon 为 null */
    record Type<T>(EntryStore.Table<T> table, String noun, String blank, BiFunction<UUID, String, T> get, Copy<T> copy,
                   BiFunction<T, String, T> rename, BiFunction<T, String, T> icon) {
        static <T> Copy<T> plain(BiFunction<UUID, String, T> get, BiFunction<T, String, T> rename) {
            return (owner, ref, name) -> {
                T from = get.apply(owner, ref);
                return from == null ? null : rename.apply(from, name);
            };
        }
    }

    interface Copy<T> {
        T of(UUID owner, String ref, String name);
    }

    /** 改完的条目与回执里「… 的」后面的话 */
    record Edit<T>(T value, String text) {}

    interface Change<T> {
        Edit<T> of(CommandContext<CommandSourceStack> ctx, ServerPlayer p, T value);
    }

    interface Act {
        String run(CommandContext<CommandSourceStack> ctx, ServerPlayer p) throws CommandSyntaxException;
    }

    static <T> void attach(LiteralArgumentBuilder<CommandSourceStack> node, Type<T> type) {
        if (type.copy() != null) node.then(literal("copy").then(entry(type, false).then(name((ctx, p) ->
                        create(p, type, find(p.getUUID(), type, StringArgumentType.getString(ctx, "entry"), false), StringArgumentType.getString(ctx, "name"))))))
                .then(literal("new").then(name((ctx, p) -> create(p, type, type.blank(), StringArgumentType.getString(ctx, "name")))));
        node.then(literal("rename").then(entry(type, true).then(name((ctx, p) -> {
                    String ref = find(p.getUUID(), type, StringArgumentType.getString(ctx, "entry"), true);
                    String name = freeName(p.getUUID(), type, StringArgumentType.getString(ctx, "name"), ref);
                    save(p.getUUID(), type, ref, type.rename().apply(value(p, type, ref), name));
                    return BotFields.plain(ref) + " 已改名为 " + name;
                }))))
                .then(literal("delete").then(last(type, (ctx, p) -> {
                    String ref = find(p.getUUID(), type, StringArgumentType.getString(ctx, "entry"), true);
                    return delete(p.getUUID(), type.table(), PresetCatalog.customNo(ref), label(p.getUUID(), type, ref));
                })));
        if (type.icon() != null) node.then(literal("icon").then(last(type, edit(type, (ctx, p, value) -> {
            var held = p.getMainHandItem();
            String id = held.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(held.getItem()).toString();
            return new Edit<>(type.icon().apply(value, id), id == null ? "图标已恢复默认" : "图标已换成 " + held.getItem().getName(held).getString());
        }))));
    }

    /** 写在最后、带候选的词：不用加引号 */
    static RequiredArgumentBuilder<CommandSourceStack, String> last(String name, Function<ServerPlayer, List<String>> words, Act act) {
        return argument(name, StringArgumentType.greedyString()).suggests((ctx, b) -> {
            ServerPlayer p = ctx.getSource().getPlayer();
            if (p != null) for (String n : words.apply(p)) if (n.toLowerCase(java.util.Locale.ROOT).startsWith(b.getRemainingLowerCase())) b.suggest(n);
            return b.buildFuture();
        }).executes(act(act));
    }

    /** 自建条目写在最后 */
    private static RequiredArgumentBuilder<CommandSourceStack, String> last(Type<?> type, Act act) {
        return last("entry", p -> names(p, type, true), act);
    }

    /** 改 entry 参数指的自建条目并写盘 */
    static <T> Act edit(Type<T> type, Change<T> change) {
        return (ctx, p) -> {
            String ref = find(p.getUUID(), type, StringArgumentType.getString(ctx, "entry"), true);
            Edit<T> next = change.of(ctx, p, value(p, type, ref));
            save(p.getUUID(), type, ref, next.value());
            return label(p.getUUID(), type, ref) + " 的" + next.text();
        };
    }

    private static <T> void save(UUID owner, Type<T> type, String ref, T value) {
        int no = PresetCatalog.customNo(ref);
        if (EntryStore.save(owner, type.table(), no, value)) return;
        String why = EntryStore.problem(WorldState.players().read(owner), type.table(), no, value);
        throw why == null ? unsaved() : new IllegalArgumentException("不能这样改：" + why);
    }

    private static final Pattern RANGE = Pattern.compile("(-?[0-9.]+)-(-?[0-9.]+)"), NUMBER = Pattern.compile("-?[0-9.]+");

    /** 数字、范围 lo-hi、按权重 数字=权重,…，按字段的范围检查；都不像为 null */
    static JsonElement numeric(DistForm.Field field, String text) {
        JsonObject dist = new JsonObject();
        boolean chance = field.shapes().equals(List.of(DistForm.Shape.BERNOULLI));
        if (NUMBER.matcher(text).matches()) {
            double v = number(field, text);
            if (!chance) return DistForm.num(v);
            dist.addProperty("dist", "bernoulli");
            dist.addProperty("p", v);
            return dist;
        }
        Matcher range = RANGE.matcher(text);
        if (range.matches() && !chance) {
            double lo = number(field, range.group(1)), hi = number(field, range.group(2));
            if (lo > hi) throw new IllegalArgumentException("范围要从小写到大：" + text);
            dist.addProperty("dist", "uniform");
            dist.add("lo", DistForm.num(lo));
            dist.add("hi", DistForm.num(hi));
            if (field.integer()) dist.addProperty("int", true);
            return dist;
        }
        if (text.indexOf('=') <= 0 || chance) return null;
        var rows = weights(text);
        if (!rows.stream().allMatch(e -> NUMBER.matcher(e.getKey()).matches())) return null;
        for (var e : rows) number(field, e.getKey());
        dist.addProperty("dist", "empirical");
        dist.add("values", table(rows));
        return dist;
    }

    static JsonObject categorical(List<Map.Entry<String, Double>> rows) {
        JsonObject dist = new JsonObject();
        dist.addProperty("dist", "categorical");
        dist.add("p", table(rows));
        return dist;
    }

    private static JsonObject table(List<Map.Entry<String, Double>> rows) {
        JsonObject out = new JsonObject();
        for (var e : rows) {
            if (out.has(e.getKey())) throw new IllegalArgumentException(e.getKey() + " 写了两次");
            out.add(e.getKey(), DistForm.num(e.getValue()));
        }
        return out;
    }

    private static double number(DistForm.Field field, String text) {
        double v;
        try {
            v = Double.parseDouble(text);
        } catch (NumberFormatException bad) {
            throw new IllegalArgumentException("要写数字：" + text);
        }
        if (field.integer() && v != Math.rint(v)) throw new IllegalArgumentException("要写整数：" + text);
        if (!(v >= field.min() && v <= field.max())) throw new IllegalArgumentException(text + " 超出范围：" + (field.max() == Double.POSITIVE_INFINITY ? "不能小于 " + StyleEditor.num(field.min())
                : "要在 " + StyleEditor.num(field.min()) + " 到 " + StyleEditor.num(field.max()) + " 之间"));
        return v;
    }

    /** 「值=权重,值=权重」；权重不小于 0、不全是 0，值可以重复 */
    static List<Map.Entry<String, Double>> weights(String text) {
        List<Map.Entry<String, Double>> out = new ArrayList<>();
        for (String part : text.split("[,，]")) {
            int cut = part.lastIndexOf('=');
            if (cut <= 0) throw new IllegalArgumentException("每一项都要写权重，如 sword=2,axe=1");
            out.add(Map.entry(part.substring(0, cut).strip(), KitCommands.number(part.substring(cut + 1), 0, Double.MAX_VALUE)));
        }
        if (out.stream().allMatch(e -> e.getValue() == 0)) throw new IllegalArgumentException("权重不能全是 0");
        return out;
    }

    static com.mojang.brigadier.Command<CommandSourceStack> act(Act act) {
        return ctx -> {
            ServerPlayer p = ctx.getSource().getPlayerOrException();
            try {
                return StrikeInteractions.reply(ctx.getSource(), act.run(ctx, p));
            } catch (IllegalArgumentException bad) {
                return StrikeInteractions.kitError(ctx.getSource(), bad.getMessage());
            }
        };
    }

    /** 已有的条目，后面还有别的词：带空格或中文的要加引号，补全会自己加 */
    static RequiredArgumentBuilder<CommandSourceStack, String> entry(Type<?> type, boolean customOnly) {
        return argument("entry", StringArgumentType.string()).suggests(KitCommands.suggest(p -> names(p, type, customOnly)));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> name(Act act) {
        return argument("name", StringArgumentType.greedyString()).executes(act(act));
    }

    static List<String> names(ServerPlayer p, Type<?> type, boolean customOnly) {
        List<String> out = new ArrayList<>();
        if (p != null) for (var e : PresetCatalog.catalog(p.getUUID(), type.table())) if (e.custom() || !customOnly) out.add(e.name());
        return out;
    }

    /** 完整引用、自建编号、去掉 preset: 的内置 id，或名字（不分大小写）；重名时要写编号或引用 */
    static String find(UUID owner, Type<?> type, String text, boolean customOnly) {
        return find(owner, type.table(), type.noun(), text, customOnly);
    }

    static String find(UUID owner, EntryStore.Table<?> table, String noun, String text, boolean customOnly) {
        var all = PresetCatalog.catalog(owner, table);
        String wanted = text.strip();
        String found = null;
        for (String written : List.of(wanted, PresetCatalog.CUSTOM + wanted, PresetCatalog.PRESET + wanted)) {
            String ref = current(table, written);
            if (found == null && all.stream().anyMatch(e -> e.key().id().equals(ref))) found = ref;
        }
        if (found == null) {
            var named = all.stream().filter(e -> (e.custom() || !customOnly) && e.name().equalsIgnoreCase(wanted)).map(e -> e.key().id()).toList();
            if (named.size() > 1) throw new IllegalArgumentException("有 " + named.size() + " 个" + noun + "叫「" + wanted + "」，请改写编号或引用：" + String.join("、", named));
            if (named.isEmpty()) throw new IllegalArgumentException("没有" + (customOnly ? "自建的" : "") + noun + "「" + wanted + "」");
            found = named.getFirst();
        }
        if (customOnly && PresetCatalog.customNo(found) == 0) throw new IllegalArgumentException("只能改自建的" + noun + "，内置的请先用 copy 复制");
        return found;
    }

    /** 旧键换成现行键 */
    private static String current(EntryStore.Table<?> table, String ref) {
        KitIds.Type type = table == EntryStore.BOTS ? KitIds.Type.BOT : table == EntryStore.STYLES ? KitIds.Type.STYLE
                : table == EntryStore.PROFICIENCIES ? KitIds.Type.PROFICIENCY : table == EntryStore.RULES ? KitIds.Type.NAMING : null;
        return type == null ? ref : KitIds.ref(type, ref);
    }

    static <T> T value(ServerPlayer p, Type<T> type, String ref) {
        T value = type.get().apply(p.getUUID(), ref);
        if (value == null) throw new IllegalArgumentException("读不出" + type.noun() + " " + BotFields.plain(ref));
        return value;
    }

    static String label(UUID owner, Type<?> type, String ref) {
        String name = BotFields.name(owner, type.table(), ref).getString();
        return PresetCatalog.customNo(ref) > 0 ? "自建 #" + PresetCatalog.customNo(ref) + " " + name : name;
    }

    static IllegalArgumentException unsaved() {
        return new IllegalArgumentException("没有保存成功，请稍后重试");
    }

    private static <T> String create(ServerPlayer p, Type<T> type, String from, String text) {
        UUID owner = p.getUUID();
        String name = freeName(owner, type, text, null);
        T made = type.copy().of(owner, from, name);
        if (made == null) throw new IllegalArgumentException("读不出" + type.noun() + " " + BotFields.plain(from));
        int no = EntryStore.create(owner, type.table(), made);
        if (no <= 0) throw unsaved();
        return "已新建 自建 #" + no + " " + name + "，内容和 " + label(owner, type, from) + " 一样";
    }

    /** 同类自建条目不重名；self = 正在改名的这一条 */
    static String freeName(UUID owner, Type<?> type, String text, String self) {
        String name = NameInputPanel.CATALOG_NAME.apply(text);
        if (name == null) throw new IllegalArgumentException("名字要有 1–50 个字，不能带 § 符号");
        for (var e : PresetCatalog.catalog(owner, type.table()))
            if (e.custom() && e.name().equalsIgnoreCase(name) && !e.key().id().equals(self)) throw new IllegalArgumentException("已经有自建的" + type.noun() + "叫「" + name + "」");
        return name;
    }

    static String delete(UUID owner, EntryStore.Table<?> table, int no, String label) {
        var used = EntryStore.usage(owner, table, no);
        if (used.any()) {
            List<String> where = new ArrayList<>();
            for (var e : List.of(Map.entry(used.bots(), " 个 Bot"), Map.entry(used.kits(), " 套 Kit"), Map.entry(used.positions(), " 处编制"),
                    Map.entry(used.derived(), " 个以它为底的条目"), Map.entry(used.configs(), " 处配置"))) if (e.getKey() > 0) where.add(e.getKey() + e.getValue());
            throw new IllegalArgumentException("还有地方在用 " + label + "：" + String.join("、", where) + "。先把那些地方换掉，再删除");
        }
        String failed = EntryStore.delete(owner, table, no);
        if (failed != null) throw new IllegalArgumentException("没有删除：" + failed);
        return "已删除 " + label;
    }
}
