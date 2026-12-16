package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.unit.CombatTally;
import io.github.noncontextual.playerecho.brain.core.Dbg;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.army.LeaderCommands;
import io.github.noncontextual.playerecho.army.NullArmy;

import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.MsptGuard;
import io.github.noncontextual.playerecho.world.WorldState;
import com.mojang.brigadier.Command;
import io.github.noncontextual.playerecho.platform.CommandBuilders;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.util.List;

import static io.github.noncontextual.playerecho.platform.CommandBuilders.argument;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.literal;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.say;

public final class DeveloperCommands {
    private DeveloperCommands() {}

    public static LiteralArgumentBuilder<CommandSourceStack> node(Command<CommandSourceStack> panel,
            List<LiteralArgumentBuilder<CommandSourceStack>> controls) {
        var root = literal("dev").executes(panel)
                .then(LeaderCommands.devAs())
                .then(LeaderCommands.stabNode())
                .then(PvpSpar.node())
                .then(literal("panel").executes(panel));
        controls.forEach(root::then);
        return root
                .then(toggle("debug", () -> InputSession.debug, v -> InputSession.debug = v, "[PlayerEcho] debug "))
                .then(toggle("diag", () -> Dbg.diag, v -> Dbg.diag = v, "[PlayerEcho] diag "))
                .then(toggle("stats", () -> InputSession.stats, v -> InputSession.stats = v, "[PlayerEcho] stats "))
                .then(literal("brain").executes(DeveloperCommands::brain)
                        .then(literal("reset").executes(DeveloperCommands::brainReset))
                        .then(toggle("lod", () -> BrainSystem.lod, v -> BrainSystem.lod = v, "[brain] lod ")))
                .then(toggle("seenbox", () -> BotInput.seenHitboxes, v -> {
                    BotInput.seenHitboxes = v;
                    WorldState.save();
                }, "[PlayerEcho] seenbox "))
                .then(literal("tape").then(argument("file", StringArgumentType.word()).executes(DeveloperCommands::tape)))
                .then(literal("human").executes(DeveloperCommands::human))
                // 地图性能跑测（tools/perf/run-mapperf.ps1）
                .then(literal("profile")
                        .then(literal("on").executes(ctx -> {
                            CombatTally.reset(ctx.getSource().getServer().getTickCount());
                            return say(ctx, PerfTicks.profile(true));
                        }))
                        .then(literal("off").executes(ctx -> say(ctx, PerfTicks.profile(false))))
                        .then(literal("dump").executes(ctx -> say(ctx, PerfTicks.dump(ctx.getSource().getServer(), null)))
                                .then(argument("label", StringArgumentType.word())
                                        .executes(ctx -> say(ctx, PerfTicks.dump(ctx.getSource().getServer(), StringArgumentType.getString(ctx, "label")))))))
                .then(literal("ticktimes")
                        .then(literal("start").executes(ctx -> say(ctx, PerfTicks.start())))
                        .then(literal("mark").then(argument("label", StringArgumentType.word())
                                .executes(ctx -> say(ctx, PerfTicks.mark(StringArgumentType.getString(ctx, "label"))))))
                        .then(literal("stop").executes(ctx -> say(ctx, PerfTicks.stop(ctx.getSource().getServer())))))
                // 按士兵状态的耗时画像（design/state_profile.md）：平时按兵数与交战人数自动开关，这里手动
                // 直白寻路（docs/NAVIGATION.md）：0.8.0 之后的协调 / 省算力规则一起关；navcap 单独开关寻路限时
                .then(literal("plainnav")
                        .then(literal("status").executes(ctx -> say(ctx, PlainNav.status())))
                        .then(boolSet(PlainNav::on, PlainNav::set)))
                .then(literal("navcap").then(boolSet(() -> io.github.noncontextual.playerecho.brain.control.nav.NavBudget.capOn, PlainNav::cap)))
                .then(literal("stateprof")
                        .then(literal("on").executes(ctx -> say(ctx, StateProfRecorder.on())))
                        .then(literal("off").executes(ctx -> say(ctx, StateProfRecorder.off())))
                        .then(literal("status").executes(ctx -> say(ctx, StateProfRecorder.status()))))
                .then(literal("mace")
                        .then(literal("list").executes(DeveloperCommands::maceList))
                        .then(literal("dismiss").executes(DeveloperCommands::maceDismiss)))
                // 自对战 A/B（数据目录 20261202_ab）：只给一边（记分板队伍或首领名）打开具名开关，brain/core/AbSide
                .then(literal("ab").executes(ctx -> say(ctx, io.github.noncontextual.playerecho.brain.core.AbSide.status()))
                        .then(literal("off").executes(ctx -> say(ctx, io.github.noncontextual.playerecho.brain.core.AbSide.set(null, null))))
                        .then(literal("set").then(argument("side", StringArgumentType.word()).then(argument("flags", StringArgumentType.word())
                                .executes(ctx -> say(ctx, io.github.noncontextual.playerecho.brain.core.AbSide.set(StringArgumentType.getString(ctx, "side"),
                                        StringArgumentType.getString(ctx, "flags"))))))))
                .then(literal("lag").then(argument("ms", IntegerArgumentType.integer(0, 1000)).executes(ctx -> {
                    MsptGuard.lagMs = IntegerArgumentType.getInteger(ctx, "ms");
                    return say(ctx, "[PlayerEcho] dev lag = " + MsptGuard.lagMs + " ms/tick");
                })))
                .then(literal("endtrial").then(argument("seed", com.mojang.brigadier.arguments.LongArgumentType.longArg())
                        .executes(ctx -> EndTrial.start(ctx.getSource(), com.mojang.brigadier.arguments.LongArgumentType.getLong(ctx, "seed"), 15))
                        .then(argument("minutes", IntegerArgumentType.integer(1, 120))
                                .executes(ctx -> EndTrial.start(ctx.getSource(), com.mojang.brigadier.arguments.LongArgumentType.getLong(ctx, "seed"),
                                        IntegerArgumentType.getInteger(ctx, "minutes"))))));
    }

    /** 开关：不带参数 = 切换（原行为），带布尔 = 设成那样（CMDV2-1213） */
    private static LiteralArgumentBuilder<CommandSourceStack> toggle(String name, java.util.function.BooleanSupplier cur,
                                                                    java.util.function.Consumer<Boolean> set, String label) {
        return literal(name).executes(ctx -> {
            set.accept(!cur.getAsBoolean());
            return say(ctx, label + cur.getAsBoolean());
        }).then(CommandBuilders.boolArg("on").executes(ctx -> {
            Boolean on = CommandBuilders.bool(StringArgumentType.getString(ctx, "on"), cur.getAsBoolean());
            if (on == null) return say(ctx, "[PlayerEcho] 用法：/pecho dev " + name + " [" + CommandBuilders.BOOL_USE + "]");
            set.accept(on);
            return say(ctx, label + cur.getAsBoolean());
        }));
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> boolSet(java.util.function.BooleanSupplier cur,
                                                                                                      java.util.function.Function<Boolean, String> set) {
        return CommandBuilders.boolArg("on").executes(ctx -> {
            Boolean on = CommandBuilders.bool(StringArgumentType.getString(ctx, "on"), cur.getAsBoolean());
            return say(ctx, on == null ? "[PlayerEcho] 用法：" + CommandBuilders.BOOL_USE : set.apply(on));
        });
    }

    private static int brain(CommandContext<CommandSourceStack> ctx) {
        String s = BrainSystem.summary();
        ModLog.LOG.info(s);
        return say(ctx, s);
    }

    private static int brainReset(CommandContext<CommandSourceStack> ctx) {
        BrainSystem.reset();
        HumanStats.reset();
        return say(ctx, "[brain] reset");
    }


    private static int tape(CommandContext<CommandSourceStack> ctx) {
        String f = StringArgumentType.getString(ctx, "file");
        if (f.equals("off") || !InputSession.debug) {
            TapeRecorder.stop();
            return say(ctx, "[tape] off");
        }
        try {
            TapeRecorder.start(java.nio.file.Path.of(f + ".csv"));
        } catch (IOException ex) {
            ctx.getSource().sendFailure(Component.literal("[tape] " + ex.getMessage()));
            return 0;
        }
        return say(ctx, "[tape] " + f + ".csv");
    }

    private static int human(CommandContext<CommandSourceStack> ctx) {
        List<String> lines = HumanStats.report();
        lines.forEach(ModLog.LOG::info);
        String head = lines.stream().filter(l -> l.startsWith("[human] TOTAL units")).findFirst().orElse("[human] no units");
        say(ctx, head);
        return lines.size();
    }

    private static int maceList(CommandContext<CommandSourceStack> ctx) {
        List<String> names = NullArmy.fighterNames();
        say(ctx, "[重锤手] " + names.size() + " 名：" + String.join(", ", names));
        return names.size();
    }

    private static int maceDismiss(CommandContext<CommandSourceStack> ctx) {
        int count = NullArmy.dismissFighters(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal("[重锤手] 已解散 " + count + " 名"), true);
        return count;
    }
}
