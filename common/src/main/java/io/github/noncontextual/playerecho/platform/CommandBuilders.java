package io.github.noncontextual.playerecho.platform;

import net.minecraft.network.chat.Component;

import com.mojang.brigadier.context.CommandContext;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;

/**
 * 命令树的构建助手，代替 CommandManager.literal / argument：CommandManager 的静态初始化要读注册表，
 * 单元测试（不引导 Minecraft）建不了树（CommandTreeTest）。权限谓词在 Perm。
 */
public final class CommandBuilders {
    public static final String ROOT = "playerecho";

    private CommandBuilders() {}

    public static LiteralArgumentBuilder<CommandSourceStack> literal(String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    public static <T> RequiredArgumentBuilder<CommandSourceStack, T> argument(String name, ArgumentType<T> type) {
        return RequiredArgumentBuilder.argument(name, type);
    }

    /** 共享布尔参数收的词（CMDV2-1213） */
    public static final java.util.List<String> BOOLS = java.util.List.of("on", "off", "true", "false", "toggle");
    public static final String BOOL_USE = "<on|off|true|false|toggle>";

    /** 布尔词 → 值：on / true 开，off / false 关，toggle 取反 current；别的词 null（CMDV2-1213） */
    public static Boolean bool(String word, boolean current) {
        return switch (word.toLowerCase(java.util.Locale.ROOT)) {
            case "on", "true" -> true;
            case "off", "false" -> false;
            case "toggle" -> !current;
            default -> null;
        };
    }

    public static RequiredArgumentBuilder<CommandSourceStack, String> boolArg(String name) {
        return argument(name, com.mojang.brigadier.arguments.StringArgumentType.word()).suggests((c, b) -> {
            String rem = b.getRemainingLowerCase();
            for (String w : BOOLS) if (w.startsWith(rem)) b.suggest(w);
            return b.buildFuture();
        });
    }

    public static int say(CommandContext<CommandSourceStack> ctx, String msg) {
        return say(ctx, msg, false);
    }

    public static int say(CommandContext<CommandSourceStack> ctx, String msg, boolean broadcast) {
        ctx.getSource().sendSuccess(() -> Component.literal(msg), broadcast);
        return 1;
    }
}
