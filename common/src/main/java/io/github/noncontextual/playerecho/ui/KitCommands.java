package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.army.ArmyKits;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitRandom;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.kits.KitDrafts;
import io.github.noncontextual.playerecho.kits.KitFiles;
import io.github.noncontextual.playerecho.kits.KitPacks;
import io.github.noncontextual.playerecho.world.WorldState;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import static io.github.noncontextual.playerecho.platform.CommandBuilders.argument;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.literal;

/** /playerecho kit 里对应 Kit 编辑页的子命令（delete、icon、archive、plan、cell），以及 give、share、import、export。kit 名可以带空格，所以总写在最后 */
final class KitCommands {
    private static final String DEFAULT = "default";

    private KitCommands() {}

    private interface Act {
        int run(CommandContext<CommandSourceStack> ctx, ServerPlayer p, Kits.Kit kit) throws CommandSyntaxException;
    }

    static void attach(LiteralArgumentBuilder<CommandSourceStack> kit) {
        kit.then(literal("delete").then(custom(KitCommands::delete)))
                .then(literal("icon").then(custom(KitCommands::icon)))
                .then(archive())
                .then(literal("plan").then(argument("plan", StringArgumentType.string()).suggests(suggest(KitCommands::planNames)).then(any(KitCommands::plan))))
                .then(literal("cell").then(cell()))
                .then(literal("share").then(custom(KitCommands::share)))
                .then(literal("export").then(any(KitCommands::export)))
                .then(literal("import").then(literal("vexbot").executes(KitCommands::importVex))
                        .then(argument("code", StringArgumentType.word()).executes(ctx -> importCode(ctx, false))
                                .then(literal("save").executes(ctx -> importCode(ctx, true)))));
    }

    // ---------------- 发放、分享、导入、导出 ----------------

    /** give <kit> [玩家]：整句是一套 Kit 就发给自己；否则最后一个词当在线玩家的名字 */
    static int give(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack src = ctx.getSource();
        ServerPlayer p = src.getPlayerOrException(), to = p;
        if (!Perm.op().test(src)) return StrikeInteractions.kitError(src, Perm.KIT_DENIED);
        String text = StringArgumentType.getString(ctx, "kit").strip();
        var kits = Kits.list(src.getServer(), p.getUUID());
        int cut = text.lastIndexOf(' ');
        if (cut > 0 && Kits.resolve(kits, text).index() < 0 && src.getServer().getPlayerList().getPlayerByName(text.substring(cut + 1)) instanceof ServerPlayer named) {
            to = named;
            text = text.substring(0, cut).strip();
        }
        int i = StrikeInteractions.kitArg(src, kits, text);
        if (i < 0) return 0;
        if (to != p && KitPacks.DEV_LEADER.equals(kits.get(i).builtin())) return StrikeInteractions.kitError(src, "这套 Kit 只能领给自己，不能发给别人");
        String refused = ArmyKits.claim(to, kits.get(i));
        if (refused != null) return StrikeInteractions.kitError(src, refused);
        LeaderNotify.actionBar(to, Kits.claimReceipt(kits, i));
        return to == p ? 1 : StrikeInteractions.reply(src, "已把 " + label(kits.get(i)) + " 发给 " + to.getScoreboardName());
    }

    /** 聊天栏里能点的一段字 */
    private static Component link(String text, ClickEvent click, String hover) {
        return Component.literal(text).withStyle(s -> s.withColor(ChatFormatting.AQUA).withUnderlined(true).withClickEvent(click)
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(hover))));
    }

    private static int say(CommandSourceStack src, String before, Component link, String after) {
        src.sendSuccess(() -> Component.literal("[PlayerEcho] " + before).withStyle(ChatFormatting.GRAY).append(link).append(after), false);
        return 1;
    }

    private static int share(CommandContext<CommandSourceStack> ctx, ServerPlayer p, Kits.Kit kit) {
        String code = KitFiles.share(p.getUUID(), kit.no());
        if (code == null) return failed(ctx);
        return say(ctx.getSource(), label(kit) + " 的分享码：", link(code, new ClickEvent.CopyToClipboard(code), "点击复制"),
                "。在这个服里输入 /pecho kit import " + code + " 就能导入");
    }

    private static int importCode(CommandContext<CommandSourceStack> ctx, boolean save) throws CommandSyntaxException {
        CommandSourceStack src = ctx.getSource();
        ServerPlayer p = src.getPlayerOrException();
        String code = StringArgumentType.getString(ctx, "code").toUpperCase(Locale.ROOT);
        var draft = KitFiles.shared(src.getServer(), code);
        if (draft == null) return StrikeInteractions.kitError(src, "没有分享码 " + code + "，或者那套 Kit 已经删掉了");
        if (!save) {
            String command = "/pecho kit import " + code + " save";
            say(src, "正在预览「" + draft.name() + "」。", link("[存成我的 Kit]", new ClickEvent.RunCommand(command), command), "");
            KitEditor.view(p, draft, p::closeContainer);
            return 1;
        }
        var kits = Kits.list(src.getServer(), p.getUUID());
        String name = draft.name();
        for (int n = 2; Kits.resolve(kits, name).index() >= 0 || !Kits.named(kits, name).isEmpty(); n++) name = draft.name() + " " + n;
        int no = KitDrafts.create(src.getServer(), p.getUUID(), draft.withName(name));
        return no == 0 ? failed(ctx) : StrikeInteractions.reply(src, "已保存 自建 #" + no + " " + name + "，领取：/pecho kit give " + name);
    }

    private static final String VEX_DIR = "vexbot_kits", EXPORT_DIR = "playerecho_export";

    private static int importVex(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        Path dir = src.getServer().getServerDirectory().resolve(VEX_DIR);
        if (!Files.isDirectory(dir)) return StrikeInteractions.kitError(src, "没有找到文件夹 " + dir.toAbsolutePath().normalize());
        try {
            var done = KitFiles.importVex(src.getServer(), dir);
            if (done.saved() == 0) return StrikeInteractions.kitError(src, VEX_DIR + " 里没有能转的 Kit");
            String failed = done.failed().isEmpty() ? "" : "；" + done.failed().size() + " 个文件没转：" + String.join("、", done.failed().stream().limit(10).toList());
            say(src, "转好 " + done.saved() + " 套" + (done.dropped() == 0 ? "" : "，去掉了 " + done.dropped() + " 件用不了的物品") + failed + "。",
                    link("[重新加载数据包]", new ClickEvent.RunCommand("/reload"), "/reload"), " 后出现在 Kit 列表里");
            return done.saved();
        } catch (IOException | RuntimeException bad) {
            return StrikeInteractions.kitError(src, "没有转成：" + bad.getMessage());
        }
    }

    private static int export(CommandContext<CommandSourceStack> ctx, ServerPlayer p, Kits.Kit kit) {
        var server = ctx.getSource().getServer();
        try {
            Path at = KitFiles.export(server, p.getUUID(), kit, server.getServerDirectory().resolve(EXPORT_DIR));
            return StrikeInteractions.reply(ctx.getSource(), "已写出 " + at.toAbsolutePath().normalize() + "。放进数据包的 data/<包名>/playerecho/kits/ 就能用");
        } catch (IOException | RuntimeException bad) {
            return StrikeInteractions.kitError(ctx.getSource(), "没有写出：" + bad.getMessage());
        }
    }

    // ---------------- 自建 kit：删除、图标、归档 ----------------

    private static int delete(CommandContext<CommandSourceStack> ctx, ServerPlayer p, Kits.Kit kit) {
        try {
            return StrikeInteractions.reply(ctx.getSource(), EntryCommands.delete(p.getUUID(), EntryStore.KITS, kit.no(), label(kit)));
        } catch (IllegalArgumentException refused) {
            return StrikeInteractions.kitError(ctx.getSource(), refused.getMessage());
        }
    }

    /** 图标 = 主手物品的种类，空手恢复默认 */
    private static int icon(CommandContext<CommandSourceStack> ctx, ServerPlayer p, Kits.Kit kit) {
        ItemStack held = p.getMainHandItem();
        String id = held.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(held.getItem()).toString();
        return save(ctx, p, kit, d -> d.withIcon(id), label(kit) + (id == null ? " 的图标已恢复默认" : " 的图标已换成 " + held.getItem().getName(held).getString()));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> archive() {
        var node = literal("archive").then(literal("none").then(custom((ctx, p, kit) -> archive(ctx, p, kit, null, factions(p, kit)))));
        for (Kits.Category c : Kits.Category.values())
            if (c != Kits.Category.CUSTOM) node.then(literal(c.name().toLowerCase(Locale.ROOT)).then(custom((ctx, p, kit) -> archive(ctx, p, kit, c, factions(p, kit)))));
        return node.then(literal("faction").then(argument("faction", StringArgumentType.string())
                .suggests(suggest(p -> LeaderDispatcher.factions())).then(custom((ctx, p, kit) -> {
                    String faction = StringArgumentType.getString(ctx, "faction");
                    if (!LeaderDispatcher.factions().contains(faction)) return StrikeInteractions.kitError(ctx.getSource(), "没有阵营 " + faction);
                    List<String> next = new ArrayList<>(factions(p, kit));
                    if (!next.remove(faction)) next.add(faction);
                    KitDrafts.Archive now = saved(p, kit);
                    return archive(ctx, p, kit, now == null ? null : now.category(), next);
                }))));
    }

    private static KitDrafts.Archive saved(ServerPlayer p, Kits.Kit kit) {
        return KitDrafts.archive(WorldState.players().read(p.getUUID()), kit.no());
    }

    private static List<String> factions(ServerPlayer p, Kits.Kit kit) {
        KitDrafts.Archive now = saved(p, kit);
        return now == null ? List.of() : now.factions();
    }

    private static int archive(CommandContext<CommandSourceStack> ctx, ServerPlayer p, Kits.Kit kit, Kits.Category category, List<String> factions) {
        if (!KitDrafts.setArchive(p.getUUID(), kit.no(), category == null && factions.isEmpty() ? null : new KitDrafts.Archive(category, factions))) return failed(ctx);
        return StrikeInteractions.reply(ctx.getSource(), label(kit) + " 归档：" + (category == null ? "未归类" : category.label)
                + "，阵营：" + (factions.isEmpty() ? "无" : String.join("、", factions.stream().map(FactionDefs::name).toList())));
    }

    // ---------------- 随机方案 ----------------

    private static int plan(CommandContext<CommandSourceStack> ctx, ServerPlayer p, Kits.Kit kit) {
        String text = StringArgumentType.getString(ctx, "plan");
        Set<String> found = plans(p, text);
        if (found.size() != 1) return StrikeInteractions.kitError(ctx.getSource(), found.isEmpty() ? "没有随机方案 " + text : "有 " + found.size() + " 个方案叫「" + text + "」，请写编号");
        String ref = found.iterator().next();
        if (!EntryStore.bindPlan(p.getUUID(), Kits.spawnRef(kit), ref)) return failed(ctx);
        return StrikeInteractions.reply(ctx.getSource(), label(kit) + " 的随机方案：" + KitRandomPage.planName(WorldState.players().read(p.getUUID()), ref));
    }

    /** 方案写法：预设键（none、light…）、自建编号、名字，或完整引用 */
    private static Set<String> plans(ServerPlayer p, String text) {
        var rows = EntryStore.list(p.getUUID(), EntryStore.PLANS);
        for (String ref : List.of(text, KitRandom.PRESET + text, PresetCatalog.CUSTOM + text))
            if (KitRandom.presets().containsKey(ref) || rows.stream().anyMatch(r -> r.ref().equals(ref))) return Set.of(ref);
        Set<String> out = new LinkedHashSet<>();
        KitRandom.presets().forEach((ref, plan) -> { if (plan.name().equalsIgnoreCase(text)) out.add(ref); });
        for (var row : rows) if (row.value().get("name").getAsString().equalsIgnoreCase(text)) out.add(row.ref());
        return out;
    }

    private static List<String> planNames(ServerPlayer p) {
        List<String> out = new ArrayList<>(KitRandom.presets().keySet().stream().map(k -> k.substring(KitRandom.PRESET.length())).toList());
        for (var row : EntryStore.list(p.getUUID(), EntryStore.PLANS)) out.add(row.value().get("name").getAsString());
        return out;
    }

    // ---------------- 单格设置 ----------------

    private static RequiredArgumentBuilder<CommandSourceStack, Integer> cell() {
        var slot = argument("slot", IntegerArgumentType.integer(0, Kits.SIZE - 1));
        slot.then(literal("reset").then(any((ctx, p, kit) -> cell(ctx, p, kit, null, null))));
        value(slot, "chance", KitRandom.CHANCE);
        value(slot, "count", KitRandom.AMOUNT);
        value(slot, "replace", KitRandom.SWAP);
        value(slot, "durability", KitRandom.WEAR);
        toggle(slot, "enchant", KitRandom.ENCHANTS);
        toggle(slot, "trim", KitRandom.TRIMS);
        toggle(slot, "swap", KitRandom.SWAP);
        return slot;
    }

    private static void value(RequiredArgumentBuilder<CommandSourceStack, Integer> slot, String name, String key) {
        slot.then(literal(name).then(argument("value", StringArgumentType.string()).suggests(suggest(p -> List.of(DEFAULT)))
                .then(any((ctx, p, kit) -> cell(ctx, p, kit, key, StringArgumentType.getString(ctx, "value"))))));
    }

    private static void toggle(RequiredArgumentBuilder<CommandSourceStack, Integer> slot, String name, String key) {
        for (String state : List.of("on", "off"))
            slot.then(literal(name).then(literal(state).then(any((ctx, p, kit) -> cell(ctx, p, kit, key + ".enabled", state)))));
    }

    /** key 为 null = 清除这一格的全部设置 */
    private static int cell(CommandContext<CommandSourceStack> ctx, ServerPlayer p, Kits.Kit kit, String key, String text) {
        CommandSourceStack src = ctx.getSource();
        if (KitPacks.DEV_LEADER.equals(kit.builtin()) || KitIssue.isTokenOnlyKit(kit.builtin())) return StrikeInteractions.kitError(src, "这套 Kit 没有单格设置");
        int slot = IntegerArgumentType.getInteger(ctx, "slot");
        ItemStack item = kit.items().get(slot);
        if (item.isEmpty()) return StrikeInteractions.kitError(src, "第 " + slot + " 格是空的");
        var draft = KitDrafts.draft(src.getServer(), p.getUUID(), kit);
        if (draft == null) return failed(ctx);
        JsonObject cell = key == null ? new JsonObject() : draft.cell(slot);
        if (key != null) try {
            JsonElement value = parse(key, text, item.getMaxStackSize(), item.isDamageableItem());
            if (value == null) cell.remove(key);
            else cell.add(key, value);
            KitRandom.checkCell(cell);
        } catch (RuntimeException bad) {
            return StrikeInteractions.kitError(src, "看不懂「" + text + "」：" + bad.getMessage());
        }
        return save(ctx, p, kit, d -> d.withCell(slot, cell), label(kit) + " 第 " + slot + " 格（" + item.getHoverName().getString() + "）："
                + (cell.isEmpty() ? "没有单独设置" : cell));
    }

    /** 一项的值：数字、范围 lo-hi、替换表 物品=权重,…，或完整的分布 JSON；null = 恢复默认 */
    static JsonElement parse(String key, String text, int maxStack, boolean damageable) {
        if (text.equals(DEFAULT) || text.equals("on")) return null;
        if (text.equals("off")) return new com.google.gson.JsonPrimitive(false);
        if (key.equals(KitRandom.AMOUNT) && maxStack <= 1) throw new IllegalArgumentException("这件物品不能堆叠");
        if (key.equals(KitRandom.WEAR) && !damageable) throw new IllegalArgumentException("这件物品没有耐久");
        if (text.startsWith("{")) return JsonParser.parseString(text);
        JsonObject out = new JsonObject();
        if (key.equals(KitRandom.SWAP)) {
            JsonObject weights = new JsonObject();
            for (String part : text.split(",")) {
                String[] kv = part.strip().split("=", 2);
                Identifier id = Identifier.tryParse(kv[0].strip());
                if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) throw new IllegalArgumentException("没有物品 " + kv[0].strip());
                weights.addProperty(id.toString(), kv.length == 1 ? 1 : number(kv[1], 0, Double.MAX_VALUE));
            }
            out.addProperty("dist", "categorical");
            out.add("p", weights);
            return out;
        }
        boolean count = key.equals(KitRandom.AMOUNT);
        double min = count ? 1 : 0, max = count ? maxStack : 1;
        if (key.equals(KitRandom.CHANCE)) {
            out.addProperty("dist", "bernoulli");
            out.addProperty("p", number(text, min, max));
            return out;
        }
        String[] range = text.split("-", 2);
        double lo = number(range[0], min, max), hi = range.length == 1 ? lo : number(range[1], min, max);
        if (count && (lo != Math.rint(lo) || hi != Math.rint(hi))) throw new IllegalArgumentException("数量要写整数");
        if (lo > hi) throw new IllegalArgumentException("范围要从小写到大");
        if (lo == hi) return new com.google.gson.JsonPrimitive(lo);
        out.addProperty("dist", "uniform");
        out.addProperty("lo", lo);
        out.addProperty("hi", hi);
        if (count) out.addProperty("int", true);
        return out;
    }

    static double number(String text, double min, double max) {
        double v;
        try {
            v = Double.parseDouble(text.strip());
        } catch (NumberFormatException bad) {
            throw new IllegalArgumentException("要写数字");
        }
        if (!(v >= min && v <= max) || Double.isInfinite(v)) throw new IllegalArgumentException(max == Double.MAX_VALUE ? "权重不能小于 0" : "要在 " + StyleEditor.num(min) + " 到 " + StyleEditor.num(max) + " 之间");
        return v;
    }

    // ---------------- 共用 ----------------

    private static int save(CommandContext<CommandSourceStack> ctx, ServerPlayer p, Kits.Kit kit, Function<KitDrafts.Draft, KitDrafts.Draft> change, String done) {
        var server = ctx.getSource().getServer();
        var draft = KitDrafts.draft(server, p.getUUID(), kit);
        if (draft == null || !KitDrafts.save(server, p.getUUID(), Kits.spawnRef(kit), false, change.apply(draft))) return failed(ctx);
        return StrikeInteractions.reply(ctx.getSource(), done);
    }

    private static int failed(CommandContext<CommandSourceStack> ctx) {
        return StrikeInteractions.kitError(ctx.getSource(), "没有保存成功，请稍后重试");
    }

    private static String label(Kits.Kit kit) {
        return (kit.isBuiltin() ? "" : "自建 #" + kit.no() + " ") + kit.name();
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> any(Act act) {
        return kit(act, false).suggests(StrikeInteractions::suggestKits);
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> custom(Act act) {
        return kit(act, true).suggests((ctx, b) -> {
            ServerPlayer p = ctx.getSource().getPlayer();
            if (p != null) for (var kit : Kits.list(ctx.getSource().getServer(), p.getUUID()))
                if (!kit.isBuiltin() && kit.name().toLowerCase(Locale.ROOT).startsWith(b.getRemainingLowerCase())) b.suggest(kit.name());
            return b.buildFuture();
        });
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> kit(Act act, boolean customOnly) {
        return argument("kit", StringArgumentType.greedyString()).executes(ctx -> {
            ServerPlayer p = ctx.getSource().getPlayerOrException();
            var kits = Kits.list(ctx.getSource().getServer(), p.getUUID());
            int i = StrikeInteractions.kitArg(ctx.getSource(), kits, StringArgumentType.getString(ctx, "kit"));
            if (i < 0) return 0;
            if (customOnly && kits.get(i).isBuiltin()) return StrikeInteractions.kitError(ctx.getSource(), "只能改自建的 Kit");
            return act.run(ctx, p, kits.get(i));
        });
    }

    /** 带空格、中文或冒号的词补全时加引号 */
    static SuggestionProvider<CommandSourceStack> suggest(Function<ServerPlayer, List<String>> words) {
        return (ctx, b) -> {
            ServerPlayer p = ctx.getSource().getPlayer();
            String typed = b.getRemainingLowerCase().replace("\"", "");
            if (p != null) for (String w : words.apply(p))
                if (w.toLowerCase(Locale.ROOT).startsWith(typed)) b.suggest(StringArgumentType.escapeIfRequired(w));
            return b.buildFuture();
        };
    }
}
