package io.github.noncontextual.playerecho.ui;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.context.ParsedCommandNode;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.SoloBots;
import io.github.noncontextual.playerecho.kits.KitRefs;
import io.github.noncontextual.playerecho.platform.CommandResult;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;

import static io.github.noncontextual.playerecho.army.BotSelection.*;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.argument;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.literal;

/**
 * /pecho bot（BOT1213，design/bot_command_1213.md §1）：bot &lt;名字&gt; spawn [选项…]、bot &lt;Bot&gt; &lt;动作&gt;、bot list、bot batch。
 * &lt;Bot&gt; = 名字或选择器，只认独立 Bot（SoloBots.is）；生成选项的读法与补全都在这里
 */
public final class BotCommands {
    private BotCommands() {}

    public static final String NOUN = "bot";
    static final String TIER_USAGE = TIER + " <" + SoloBots.MIN_TIER + "-" + SoloBots.MAX_TIER + ">";
    public static final List<String> STANCES = List.of("active", "passive", "ceasefire");

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return literal(NOUN)
                .then(literal("list").executes(ctx -> list(ctx.getSource())))
                .then(literal("batch").then(argument("prefix", StringArgumentType.word())
                        .then(argument("n", IntegerArgumentType.integer(1, SoloBots.MAX_BATCH))
                                .executes(ctx -> batch(ctx, ""))
                                .then(argument("options", StringArgumentType.greedyString()).suggests(suggester(OPTIONS))
                                        .executes(ctx -> batch(ctx, StringArgumentType.getString(ctx, "options")))))))
                .then(argument("bots", EntityArgument.players())
                        .then(literal("spawn").executes(ctx -> spawn(ctx, ""))
                                .then(argument("options", StringArgumentType.greedyString()).suggests(suggester(OPTIONS))
                                        .executes(ctx -> spawn(ctx, StringArgumentType.getString(ctx, "options")))))
                        .then(literal("attack").then(argument("target", EntityArgument.entity())
                                .executes(ctx -> {
                                    Entity t = EntityArgument.getEntity(ctx, "target");
                                    return each(ctx, (src, b) -> SoloBots.order(src, b, "order", "attack", t.getStringUUID()));
                                })))
                        .then(literal("follow").executes(ctx -> follow(ctx, ctx.getSource().getPlayerOrException()))
                                .then(argument("player", EntityArgument.player()).executes(ctx -> follow(ctx, EntityArgument.getPlayer(ctx, "player")))))
                        .then(literal("goto").then(argument("pos", Vec3Argument.vec3()).executes(ctx -> {
                            Vec3 p = Vec3Argument.getVec3(ctx, "pos");
                            return each(ctx, (src, b) -> SoloBots.order(src, b, "order", "hold", fmt(p.x), fmt(p.y), fmt(p.z)));
                        })))
                        .then(stance(literal("stance")))
                        .then(literal("stop")
                                .executes(ctx -> each(ctx, (src, b) -> {
                                    SoloBots.order(src, b, "order", "attack", "end");
                                    return SoloBots.order(src, b, "order", "stand");
                                }))
                                .then(literal("attack").executes(ctx -> each(ctx, (src, b) -> SoloBots.order(src, b, "order", "attack", "end")))))
                        .then(literal("status").executes(ctx -> each(ctx, (src, b) -> SoloBots.order(src, b, "status"))))
                        .then(literal("tier").then(argument("tier", IntegerArgumentType.integer(SoloBots.MIN_TIER, SoloBots.MAX_TIER)).executes(ctx -> {
                            int tier = IntegerArgumentType.getInteger(ctx, "tier");
                            return eachBot(ctx, p -> {
                                String no = SoloBots.tier(ctx.getSource(), p, tier);
                                return no == null ? CommandResult.ok("熟练度 " + tier) : CommandResult.no(no);
                            });
                        })))
                        .then(literal("kit").then(argument("kit", StringArgumentType.greedyString())
                                .suggests((ctx, b) -> suggestWords(b, KitRefs.suggest(words(b.getRemaining()))))
                                .executes(ctx -> {
                                    var ref = KitRefs.resolve(ctx.getSource(), words(StringArgumentType.getString(ctx, "kit")));
                                    if (ref.error() != null) return fail(ctx.getSource(), ref.error());
                                    String id = ref.id();
                                    return eachBot(ctx, p -> {
                                        String no = SoloBots.kit(ctx.getSource(), p, id);
                                        return no == null ? CommandResult.ok("换上 " + id) : CommandResult.no(no);
                                    });
                                })))
                        .then(literal("kill").executes(ctx -> kill(ctx, false))
                                .then(literal("confirm").executes(ctx -> kill(ctx, true)))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> stance(LiteralArgumentBuilder<CommandSourceStack> b) {
        for (String s : STANCES) b.then(literal(s).executes(ctx -> each(ctx, (src, bot) -> SoloBots.order(src, bot, "stance", s))));
        return b;
    }

    // ---------------- 选中 ----------------

    /** 选中的独立 Bot；一个都没有时回执并返回空 */
    private static List<ServerPlayer> bots(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        List<ServerPlayer> out = new ArrayList<>();
        for (ServerPlayer p : EntityArgument.getPlayers(ctx, "bots")) if (SoloBots.is(p)) out.add(p);
        if (out.isEmpty()) fail(ctx.getSource(), "没有选中独立 Bot（/pecho " + NOUN + " list 看有哪些）：" + raw(ctx, "bots"));
        return out;
    }

    private static int each(CommandContext<CommandSourceStack> ctx, BiFunction<CommandSourceStack, String, CommandResult> act) throws CommandSyntaxException {
        return eachBot(ctx, p -> act.apply(ctx.getSource(), p.getGameProfile().name()));
    }

    private static int eachBot(CommandContext<CommandSourceStack> ctx, java.util.function.Function<ServerPlayer, CommandResult> act) throws CommandSyntaxException {
        int ok = 0;
        for (ServerPlayer p : bots(ctx)) {
            CommandResult r = act.apply(p);
            String line = "[PlayerEcho] " + p.getGameProfile().name() + "：" + r.text();
            if (r.ok()) {
                ok++;
                ctx.getSource().sendSuccess(() -> Component.literal(line).withStyle(ChatFormatting.GRAY), false);
            } else ctx.getSource().sendFailure(Component.literal(line));
        }
        return ok;
    }

    private static int follow(CommandContext<CommandSourceStack> ctx, ServerPlayer leader) throws CommandSyntaxException {
        String name = leader.getGameProfile().name();
        return each(ctx, (src, b) -> SoloBots.order(src, b, "order", "follow", "player", name));
    }

    private static int kill(CommandContext<CommandSourceStack> ctx, boolean confirmed) throws CommandSyntaxException {
        List<ServerPlayer> chosen = bots(ctx);
        if (chosen.size() > 1 && !confirmed)
            return fail(ctx.getSource(), "选中了 " + chosen.size() + " 名独立 Bot；确认移除在命令后加 confirm");
        for (ServerPlayer p : chosen) SoloBots.kill(ctx.getSource().getServer(), p.getGameProfile().name());
        return say(ctx.getSource(), "已移除 " + chosen.size() + " 名独立 Bot");
    }

    // ---------------- 生成 ----------------

    private static int spawn(CommandContext<CommandSourceStack> ctx, String options) {
        CommandSourceStack src = ctx.getSource();
        String name = raw(ctx, "bots");
        Parsed o = parse(src, options);
        if (o.error() != null) return fail(src, o.error());
        String no = SoloBots.spawn(src, name, o.options());
        if (no != null) return no.isEmpty() ? 0 : fail(src, no);
        return say(src, "已生成独立 Bot " + name + receipt(name, o.options()));
    }

    private static int batch(CommandContext<CommandSourceStack> ctx, String options) {
        CommandSourceStack src = ctx.getSource();
        String prefix = StringArgumentType.getString(ctx, "prefix");
        int n = IntegerArgumentType.getInteger(ctx, "n");
        Parsed o = parse(src, options);
        if (o.error() != null) return fail(src, o.error());
        List<String> problems = new ArrayList<>();
        List<String> names = SoloBots.batchNames(src.getServer(), prefix, n, problems);
        if (!problems.isEmpty()) return fail(src, "一个都没生成：" + String.join("；", problems));
        int ok = 0;
        String last = null;
        for (int i = 0; i < n; i++) {
            var one = new SoloBots.Options(SoloBots.ring(o.options().at(), i, n), o.options().skin(), o.options().kit(), o.options().style(), o.options().player(),
                    o.options().proficiency(), o.options().tier(), o.options().tag(), o.options().team());
            String no = SoloBots.spawn(src, names.get(i), one);
            if (no == null) ok++;
            else if (!no.isEmpty() && !no.equals(last)) fail(src, last = no);
        }
        if (ok == 0) return fail(src, "一个都没生成" + (last == null ? "" : "：" + last));
        return say(src, "已生成 " + ok + " 名独立 Bot：" + names.get(0) + " … " + names.get(n - 1) + receipt(null, o.options()));
    }

    private static String receipt(String name, SoloBots.Options o) {
        String kit = o.kit() != null ? o.kit() : "Bot 默认";
        String style = o.style() != null ? o.style() : "Bot 默认";
        String proficiency = (o.proficiency() == null ? "Bot 默认" : o.proficiency()) + (o.pin() > 0 ? " 等级 " + o.pin() : "");
        return "（kit " + kit + "，打法 " + style + "，熟练度 " + proficiency + (o.tag() != null ? "，标签 " + o.tag() : "") + (o.team() != null ? "，队伍 " + o.team() : "")
                + "；无军队、无人物专属技能；本地皮肤只有装了本模组的客户端看得到）";
    }

    // ---------------- list ----------------

    private static int list(CommandSourceStack src) {
        List<ServerPlayer> all = SoloBots.all(src.getServer());
        if (all.isEmpty()) return say(src, "没有独立 Bot；生成：/pecho " + NOUN + " <名字> spawn");
        MutableComponent line = Component.literal("[PlayerEcho] 独立 Bot " + all.size() + " 名（点名字填入命令）：").withStyle(ChatFormatting.GRAY);
        for (ServerPlayer p : all) {
            String name = p.getGameProfile().name();
            line.append(Component.literal(" " + name).withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA)
                    .withClickEvent(new ClickEvent.SuggestCommand("/pecho " + NOUN + " " + name + " "))));
        }
        src.sendSuccess(() -> line, false);
        return all.size();
    }

    // ---------------- 小工具 ----------------

    /** 某个参数节点在输入里的原文 */
    static String raw(CommandContext<CommandSourceStack> ctx, String node) {
        for (ParsedCommandNode<CommandSourceStack> n : ctx.getNodes())
            if (n.getNode().getName().equals(node)) return n.getRange().get(ctx.getInput());
        return "";
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static int say(CommandSourceStack src, String msg) {
        src.sendSuccess(() -> Component.literal("[PlayerEcho] " + msg).withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    private static int fail(CommandSourceStack src, String msg) {
        src.sendFailure(Component.literal("[PlayerEcho] " + msg));
        return 0;
    }

    /** help 条目（PlayerEchoCommands.HELP 收这一组） */
    public static List<Map.Entry<String, String>> help() {
        return List.of(
                Map.entry("/playerecho " + NOUN + " <名字> spawn", "生成独立 Bot：at <x y z>、player <Bot>、kit <kit>、style <打法>、proficiency <熟练度>、skin <皮肤>、" + TIER_USAGE + "、tag <标签>、team <队伍>。默认使用 NULL 普通 Bot。player、style、proficiency 可填 preset:<id> 或 custom:<编号>。tier 只设基础等级，1 最强。"),
                Map.entry("/playerecho " + NOUN + " batch <前缀> <数量>", "批量生成 前缀1 … 前缀N（围成一圈），选项同 spawn；名字有冲突时一个都不生成"),
                Map.entry("/playerecho " + NOUN + " list", "列出独立 Bot，点名字填入命令"),
                Map.entry("/playerecho " + NOUN + " <Bot> attack <目标>", "追击目标（<Bot> 可写名字或选择器，如 @a[tag=red]）"),
                Map.entry("/playerecho " + NOUN + " <Bot> follow", "跟随你（可接玩家名）"),
                Map.entry("/playerecho " + NOUN + " <Bot> goto <坐标>", "走到 x y z 并在那里驻扎（可用 ~）"),
                Map.entry("/playerecho " + NOUN + " <Bot> stance active", "交战姿态（另有 passive / ceasefire）"),
                Map.entry("/playerecho " + NOUN + " <Bot> stop", "停手并原地站住（stop attack 只结束攻击、回到原来的移动命令）"),
                Map.entry("/playerecho " + NOUN + " <Bot> kit <kit>", "换装（写法同 kit give，另有 eras <家族> <时期>、mctiers <类>）"),
                Map.entry("/playerecho " + NOUN + " <Bot> " + TIER_USAGE, "熟练度等级（1 最强）"),
                Map.entry("/playerecho " + NOUN + " <Bot> status", "状态"),
                Map.entry("/playerecho " + NOUN + " <Bot> kill", "移除（选中多名时要加 confirm）"));
    }
}
