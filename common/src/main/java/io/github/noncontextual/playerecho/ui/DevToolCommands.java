package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.BotSelection;
import io.github.noncontextual.playerecho.world.DeploymentRod;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;

import java.util.List;

import static io.github.noncontextual.playerecho.platform.CommandBuilders.argument;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.literal;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.say;

public final class DevToolCommands {
    private DevToolCommands() {}

    /** 打开开发者面板：/playerecho dev 与 /playerecho dev panel 是同一个入口 */
    public static final Command<CommandSourceStack> PANEL = ctx -> {
        StrikePanel.openDev(ctx.getSource().getPlayerOrException());
        return 1;
    };

    /** 领开发者工具：/pecho give devtool（原 dev tool，CMDV2-1213） */
    public static final Command<CommandSourceStack> TOOL = ctx -> {
        var p = ctx.getSource().getPlayerOrException();
        if (!p.getInventory().add(DevTools.tool())) p.drop(DevTools.tool(), false);
        return say(ctx, "[PlayerEcho] 已发开发者工具（主手右键打开）");
    };

    public static List<LiteralArgumentBuilder<CommandSourceStack>> controls() {
        var kind = argument("archetype", StringArgumentType.word()).suggests((c, sb) -> {
            for (DevTools.Archetype a : DevTools.ARCHETYPES) sb.suggest(a.id());
            return sb.buildFuture();
        });
        var full = argument("n", IntegerArgumentType.integer(1, DevTools.MAX_COUNT)).then(argument("tier", StringArgumentType.word())
                .suggests((c, sb) -> {
                    for (String t : DevTools.TIER_IDS) sb.suggest(t);
                    return sb.buildFuture();
                }).then(argument("at", StringArgumentType.word()).suggests((c, sb) -> sb.suggest("self").suggest("crosshair").buildFuture())
                        .executes(ctx -> devSpawn(ctx, true))
                        .then(argument("selection", StringArgumentType.greedyString())
                                .suggests(BotSelection.suggester(BotSelection.OPTIONS.stream().filter(o -> !o.equals(BotSelection.AT) && !o.equals(BotSelection.TAG)).toList()))
                                .executes(ctx -> devSpawn(ctx, true)))));
        return List.of(
                literal("spawn").then(kind.executes(ctx -> devSpawn(ctx, false)).then(full)),
                // 珍珠投送实机跑测（tools/perf/gen_babelpack.py --army）：主手钓竿绑定全部编队，同面板
                literal("pearlbind").executes(ctx -> {
                    var p = ctx.getSource().getPlayerOrException();
                    String no = PearlRodPanel.bindMainHand(p, java.util.stream.IntStream.range(0, Squad.COUNT).boxed().collect(java.util.stream.Collectors.toSet()));
                    String id = DeploymentRod.binding(p.getMainHandItem());
                    return say(ctx, "[PlayerEcho] pearlbind " + (no == null ? "已绑定 " + id : no));
                }));
    }

    /** dev spawn（0.8.1 开发者工具"生成"的等价命令）；full = 带全部参数 */
    private static int devSpawn(CommandContext<CommandSourceStack> ctx, boolean full) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var p = ctx.getSource().getPlayerOrException();
        DevTools.Archetype a = DevTools.archetype(StringArgumentType.getString(ctx, "archetype"));
        if (a == null) return say(ctx, "[PlayerEcho] 没有这个兵种（" + String.join(" / ", DevTools.ARCHETYPES.stream().map(DevTools.Archetype::id).toList()) + "）");
        if (!full) return say(ctx, "[PlayerEcho] " + DevTools.spawn(p, a, 1, 0, false, BotSelection.parse(ctx.getSource(), "").options()));
        int tier = java.util.Arrays.asList(DevTools.TIER_IDS).indexOf(StringArgumentType.getString(ctx, "tier"));
        if (tier < 0) return say(ctx, "[PlayerEcho] 难度写 " + String.join(" / ", DevTools.TIER_IDS));
        String at = StringArgumentType.getString(ctx, "at");
        if (!at.equals("self") && !at.equals("crosshair")) return say(ctx, "[PlayerEcho] 位置写 self 或 crosshair");
        // 选项可以不写（help 与 COMMANDS.md 都把它们列成可选）
        String text = ctx.getNodes().stream().anyMatch(n -> n.getNode().getName().equals("selection")) ? StringArgumentType.getString(ctx, "selection").trim() : "";
        var parsed = BotSelection.parse(ctx.getSource(), text);
        if (parsed.error() != null) return say(ctx, "[PlayerEcho] " + parsed.error());
        if (parsed.options().tag() != null || BotSelection.words(text).stream().anyMatch("at"::equalsIgnoreCase))
            return say(ctx, "[PlayerEcho] dev spawn 不接受 at 或 tag");
        return say(ctx, "[PlayerEcho] " + DevTools.spawn(p, a, IntegerArgumentType.getInteger(ctx, "n"), tier,
                "crosshair".equals(at), parsed.options()));
    }
}
