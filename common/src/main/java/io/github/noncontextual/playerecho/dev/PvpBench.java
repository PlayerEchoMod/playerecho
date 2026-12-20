package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.army.Players;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.BotProfiles;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.deploy.Staging;

import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import java.util.UUID;

/**
 * PvP 评测台（docs/TODO.md「PvP 评测台」，作者 11-05「生成 bot 和我打标准 kit pvp 然后逐步完善」）：兵对兵 GameTest 与陪练命令共用的
 * 出兵、配置、放开。出兵走人物路径（BotSpawning.soloBirth）：熟练度在抽签之后、构造里别的东西读档之前就钉住
 * （反应、视野延迟在构造里按 tier.reaction 算好，出兵后再改档改不到它们）；独立（standalone）——不收姿态 / 指令、没有首领，
 * 敌人只认敌对队伍与锁定的对手（command.hunt）。
 * 本类的静态字段不碰注册表：命令树在单元测试里建（CommandTreeTest），PvpSpar.node() 会加载本类。
 */
public final class PvpBench {
    private PvpBench() {}

    private static Players.Player selection(String name, String kitId, String style, int tier) {
        if (style == null) style = SwitchRegistry.property("playerecho.benchProfile");
        var options = new io.github.noncontextual.playerecho.army.SoloBots.Options(Vec3.ZERO, null, kitId,
                style == null || style.isBlank() ? null : style, Players.DEFAULT_BOT, null, tier, null, null);
        return io.github.noncontextual.playerecho.army.BotSelection.select(null, options, name, Players.DEFAULT_BOT);
    }

    /**
     * 出一名评测 bot：staged（原地无敌待命，release 放开）、无首领。name 须是合法玩家名且不在场；先写离线名字缓存（同 BotSpawning.spawn），
     * 不去查正版档案。返回是否发出了生成命令
     */
    public static boolean spawn(CommandSourceStack feedback, ServerLevel w, Vec3 pos, float yaw, String name, String kitId, int tier) {
        return spawn(feedback, w, pos, yaw, name, kitId, null, tier);
    }

    /** 同上，指定打法（style = null 走 playerecho.benchProfile / 默认） */
    public static boolean spawn(CommandSourceStack feedback, ServerLevel w, Vec3 pos, float yaw, String name, String kitId, String style, int tier) {
        MinecraftServer server = w.getServer();
        if (BotProfiles.online(server, name) != null) return false;
        var owner = feedback.getPlayer() == null ? null : feedback.getPlayer().getUUID();
        var birth = BotSpawning.soloBirth(server, owner, selection(name, kitId, style, tier));
        return birth != null && BotSpawning.enlist(w, pos, yaw, birth,
                new BotSpawning.Enlist(io.github.noncontextual.playerecho.army.LeaderArmy.nul(), -1, owner, true, null));
    }

    /** 已上线、已接管的这名 bot；还没有返回 null */
    public static ServerPlayer online(MinecraftServer server, String name) {
        ServerPlayer p = BotProfiles.online(server, name);
        return p != null && NullArmy.unitOf(p) != null ? p : null;
    }

    /**
     * 接管后调一次（release 之前）：回满状态；进队伍；锁定对手。
     */
    public static void configure(ServerPlayer p, String team, UUID opponent) {
        MinecraftServer server = p.level().getServer();
        BotUnit u = NullArmy.unitOf(p);
        // 同名 playerdata（陪练的名字跨重启会重复）带回来的效果、饥饿、摔落不带进这一局
        p.removeAllEffects();
        p.setHealth(p.getMaxHealth());
        p.setAbsorptionAmount(0);
        p.getFoodData().setFoodLevel(20);
        p.fallDistance = 0;
        InventoryInput.closeInventory(p);
        if (team != null) {
            PlayerTeam t = server.getScoreboard().getPlayerTeam(team);
            if (t != null) server.getScoreboard().addPlayerToTeam(p.getScoreboardName(), t);
        }
        if (u != null && opponent != null) u.command.hunt(opponent);
    }

    /** 放开：解除待命与无敌（同 GameTest 的 held 夹具） */
    public static void release(ServerPlayer p) {
        BotUnit u = NullArmy.unitOf(p);
        if (u != null) u.command.hold(false);
        Staging.clearProtection(p);
        MacePack host = MacePack.LIVE.get(p.getUUID());
        if (host != null) host.bind(p, null);
    }

    /** 遣散这名（在场才有动作） */
    public static void dismiss(MinecraftServer server, String name) {
        if (name == null) return;
        Dismissal.dismissWhere(server, q -> q.getName().getString().equalsIgnoreCase(name));
    }

    /** 记分板队伍：没有就建（颜色只在新建时设） */
    public static PlayerTeam team(MinecraftServer server, String name, ChatFormatting color) {
        var board = server.getScoreboard();
        PlayerTeam t = board.getPlayerTeam(name);
        if (t == null) {
            t = board.addPlayerTeam(name);
            t.setColor(color);
        }
        return t;
    }
}
