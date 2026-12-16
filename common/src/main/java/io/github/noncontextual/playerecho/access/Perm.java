package io.github.noncontextual.playerecho.access;

import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * 权限的唯一入口（AG1128 R8.5，U-G10）：「管理员」= 权限等级 2（COMMANDS.md §1），别处不另判权限等级。
 * 命令树只在根节点 requires（{@link #op()}），子节点不再判；面板对非管理员的拒绝经 PanelMenu.opOnly 一处。
 * 只在谓词真被调用时才碰 Commands（单元测试不引导 Minecraft 也能建命令树，CommandTreeTest）。
 */
public final class Perm {
    private Perm() {}

    public static final String OPS_ONLY = "仅管理员可用";
    /** kit 只给管理员（KitClaim 的语义，COMMANDS.md §1） */
    public static final String KIT_DENIED = "领取 kit 需要管理员权限";

    private static final Predicate<CommandSourceStack> OP = src -> Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(src);

    /** 命令树根节点的要求；同一个实例，CommandTreeTest 按实例认 */
    public static Predicate<CommandSourceStack> op() {
        return OP;
    }

    /** 这名玩家本人是不是管理员（不看命令源被提过的权限） */
    public static boolean op(ServerPlayer p) {
        return OP.test(p.createCommandSourceStack());
    }

    /** 在线按 {@link #op(ServerPlayer)}；离线查 ops 名单 */
    public static boolean op(MinecraftServer server, UUID id, String name) {
        ServerPlayer p = server.getPlayerList().getPlayer(id);
        return p != null ? op(p) : server.getPlayerList().isOp(new net.minecraft.server.players.NameAndId(id, name));
    }

    /** 面板自领看本人，命令看命令源 */
    public static boolean kitClaim(ServerPlayer p) {
        return op(p);
    }
}
