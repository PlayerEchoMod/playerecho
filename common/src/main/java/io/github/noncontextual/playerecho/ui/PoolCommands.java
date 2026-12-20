package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.kits.KitRandom;
import io.github.noncontextual.playerecho.kits.PlayerNames;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

import static io.github.noncontextual.playerecho.platform.CommandBuilders.argument;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.literal;

/** /playerecho names、/playerecho plan：对应自建名字池的权重页、自建随机方案的编辑页 */
final class PoolCommands {
    private PoolCommands() {}

    private static final String DEFAULT = "default", BASE = "base", SWITCH = ".enabled";

    private static final EntryCommands.Type<JsonObject> NAMES = new EntryCommands.Type<>(EntryStore.RULES, "名字池", null,
            (owner, ref) -> row(owner, EntryStore.RULES, ref), null, PoolCommands::named, null);

    /** 复制方案 = 以它为底的空改动，底变了跟着变 */
    private static final EntryCommands.Type<JsonObject> PLAN = new EntryCommands.Type<>(EntryStore.PLANS, "随机方案", KitRandom.NONE,
            (owner, ref) -> row(owner, EntryStore.PLANS, ref), (owner, ref, name) -> {
                JsonObject row = new JsonObject();
                row.addProperty("name", name);
                row.addProperty(BASE, ref);
                row.add("changes", new JsonObject());
                return row;
            }, PoolCommands::named, null);

    private static JsonObject row(UUID owner, EntryStore.Table<JsonObject> table, String ref) {
        int no = PresetCatalog.customNo(ref);
        for (var row : EntryStore.list(owner, table)) if (row.no() == no) return row.value();
        return null;
    }

    private static JsonObject named(JsonObject row, String name) {
        JsonObject next = row.deepCopy();
        next.addProperty("name", name);
        return next;
    }

    // ---------------- 名字池 ----------------

    static LiteralArgumentBuilder<CommandSourceStack> names() {
        var node = literal("names");
        EntryCommands.attach(node, NAMES);
        var created = argument("names", StringArgumentType.greedyString()).executes(EntryCommands.act((ctx, p) -> {
            UUID owner = p.getUUID();
            String name = EntryCommands.freeName(owner, NAMES, StringArgumentType.getString(ctx, "name"), null);
            JsonObject row = new JsonObject(), rule = new JsonObject();
            rule.addProperty("gen", "pool");
            rule.add("names", EntryCommands.categorical(pool(StringArgumentType.getString(ctx, "names"))));
            row.addProperty("name", name);
            row.add("rule", rule);
            int no = EntryStore.create(owner, EntryStore.RULES, row);
            if (no <= 0) throw EntryCommands.unsaved();
            return "已新建 自建 #" + no + " " + name;
        }));
        var added = argument("names", StringArgumentType.greedyString()).executes(EntryCommands.act(EntryCommands.edit(NAMES, (ctx, p, row) -> {
            JsonObject next = row.deepCopy();
            JsonObject table = table(next);
            for (var e : pool(StringArgumentType.getString(ctx, "names"))) table.add(e.getKey(), DistForm.num(e.getValue()));
            if (table.size() > WeightPage.LIMIT) throw new IllegalArgumentException("最多 " + WeightPage.LIMIT + " 个名字");
            return new EntryCommands.Edit<>(next, "名字：" + String.join("、", table.keySet()));
        })));
        var removed = argument("player", StringArgumentType.word()).executes(EntryCommands.act(EntryCommands.edit(NAMES, (ctx, p, row) -> {
            JsonObject next = row.deepCopy();
            JsonObject table = table(next);
            String name = StringArgumentType.getString(ctx, "player");
            if (table.remove(name) == null) throw new IllegalArgumentException("池里没有 " + name);
            if (table.asMap().values().stream().allMatch(w -> w.getAsDouble() == 0)) throw new IllegalArgumentException("池里至少要留一个权重大于 0 的名字");
            return new EntryCommands.Edit<>(next, "名字：" + String.join("、", table.keySet()));
        })));
        return node.then(literal("new").then(argument("name", StringArgumentType.string()).then(created)))
                .then(literal("add").then(EntryCommands.entry(NAMES, true).then(added)))
                .then(literal("remove").then(EntryCommands.entry(NAMES, true).then(removed)));
    }

    private static JsonObject table(JsonObject row) {
        if (row.getAsJsonObject("rule").get("names") instanceof JsonObject names && names.get("p") instanceof JsonObject table) return table;
        throw new IllegalArgumentException("这条起名规则不是名字池");
    }

    /** 「玩家名=权重,玩家名」，不写权重算 1 */
    private static List<Map.Entry<String, Double>> pool(String text) {
        List<String> parts = new ArrayList<>();
        for (String part : text.split("[,，]")) parts.add(part.indexOf('=') < 0 ? part.strip() + "=1" : part);
        var rows = EntryCommands.weights(String.join(",", parts));
        for (var e : rows) if (!PlayerNames.encodable(e.getKey())) throw new IllegalArgumentException("「" + e.getKey() + "」不能当玩家名：要 1–16 个英文字母、数字或下划线");
        return rows;
    }

    // ---------------- 随机方案 ----------------

    static LiteralArgumentBuilder<CommandSourceStack> plan() {
        var node = literal("plan");
        EntryCommands.attach(node, PLAN);
        var entry = EntryCommands.entry(PLAN, true);
        entry.then(literal(BASE).then(EntryCommands.last(BASE, p -> EntryCommands.names(p, PLAN, false), EntryCommands.edit(PLAN, (ctx, p, row) -> {
            String base = EntryCommands.find(p.getUUID(), PLAN, StringArgumentType.getString(ctx, BASE), false);
            JsonObject next = row.deepCopy();
            next.addProperty(BASE, base);
            return new EntryCommands.Edit<>(next, "基础方案：" + BotFields.name(p.getUUID(), EntryStore.PLANS, base).getString());
        }))));
        for (KitRandom.Step step : KitRandom.Step.values()) entry.then(literal(step.key).then(value(step.key, List.of("on", "off", DEFAULT))));
        for (String path : KitRandom.CHOICES) entry.then(literal(path).then(value(path, List.of("on", "off", DEFAULT))));
        for (String path : KitRandom.FUNCTIONS) entry.then(literal(path).then(value(path, List.of("on", "off", DEFAULT))));
        return node.then(literal("set").then(entry));
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> value(String path, List<String> words) {
        return EntryCommands.last("value", p -> words, EntryCommands.edit(PLAN, (ctx, p, row) -> {
            String text = StringArgumentType.getString(ctx, "value").strip();
            JsonObject next = row.deepCopy();
            JsonObject changes = next.getAsJsonObject("changes");
            switch (text) {
                case "on", "off" -> changes.addProperty(path + SWITCH, text.equals("on"));
                case DEFAULT -> {
                    changes.remove(path);
                    changes.remove(path + SWITCH);
                }
                default -> changes.add(path, read(path, text));
            }
            KitRandom.checkChanges(changes);
            return new EntryCommands.Edit<>(next, "「" + path + "」：" + switch (text) {
                case "on" -> "开";
                case "off" -> "关";
                case DEFAULT -> "跟随基础方案";
                default -> text;
            });
        }));
    }

    private static JsonElement read(String path, String text) {
        if (KitRandom.CHOICES.contains(path)) {
            boolean items = KitRandom.defaults(path).getAsJsonObject().getAsJsonObject("p").keySet().stream().anyMatch(k -> k.indexOf(':') > 0);
            List<Map.Entry<String, Double>> rows = new ArrayList<>();
            for (var e : text.indexOf('=') < 0 ? List.of(Map.entry(text, 1.0)) : EntryCommands.weights(text)) rows.add(Map.entry(items ? item(e.getKey()) : material(path, e.getKey()), e.getValue()));
            return EntryCommands.categorical(rows);
        }
        JsonElement value = KitRandom.FUNCTIONS.contains(path) ? EntryCommands.numeric(KitRandomPage.Detail.field(path), text) : null;
        if (value == null) throw new IllegalArgumentException(KitRandom.FUNCTIONS.contains(path) ? "看不懂「" + text + "」：写数字、范围 2-5 或 2=1,5=3；概率只写一个 0 到 1 的数" : "写 on、off 或 default");
        return value;
    }

    private static String item(String text) {
        Identifier id = Identifier.tryParse(text);
        if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) throw new IllegalArgumentException("没有物品 " + text);
        return id.toString();
    }

    /** 材质：有这种材质的盔甲、剑或工具才收 */
    private static String material(String path, String text) {
        Identifier id = Identifier.tryParse(KitRandom.iconId(path, text));
        if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) throw new IllegalArgumentException("没有材质 " + text);
        return text;
    }

    // ---------------- 帮助 ----------------

    static List<Map.Entry<String, String>> help() {
        return List.of(
                Map.entry("/playerecho names new <名字池> <名字表>", "新建名字池；名字表写 Jack=2,Anne，等号后是权重，不写算 1"),
                Map.entry("/playerecho names add <名字池> <名字表>", "往名字池加名字，已有的改权重"),
                Map.entry("/playerecho names remove <名字池> <玩家名>", "从名字池去掉一个名字"),
                Map.entry("/playerecho names rename <名字池> <名字>", "给名字池改名"),
                Map.entry("/playerecho names delete <名字池>", "删除名字池；还有 Bot 在用时不删"),
                Map.entry("/playerecho plan new <名字>", "新建随机方案，从「不随机」开始，再用 set 改"),
                Map.entry("/playerecho plan copy <方案> <名字>", "以内置或自建的方案为基础，新建一个"),
                Map.entry("/playerecho plan set <方案> junk <开关>", "步骤开关写 on 或 off：replace、junk、enchant、durability、count"),
                Map.entry("/playerecho plan set <方案> junk.pieces <值>", "改一项的值，如 2-5，按 Tab 看全部；default 跟随基础方案"),
                Map.entry("/playerecho plan set <方案> base <方案>", "换基础方案"),
                Map.entry("/playerecho plan rename <方案> <名字>", "给自建方案改名"),
                Map.entry("/playerecho plan delete <方案>", "删除自建方案；还有 Kit 或别的方案在用时不删"));
    }
}
