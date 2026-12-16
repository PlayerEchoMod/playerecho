package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.platform.Hooks;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.github.noncontextual.playerecho.platform.CommandBuilders.argument;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.literal;

/**
 * 珍珠投送队员登记（design/pearl_crew.md §4）：存档 nullCrew {uuid: {name, since}}，mod 自存名单。首领在面板邀请在线玩家，
 * 对方在聊天栏点 [加入] 才登记；登记即同意被首领用珍珠炮投送，本人 /playerecho crew leave 或首领在面板移除即退出。
 * 队员不指挥任何东西；登记时进 sr_army（兵不打他），退出时若在 sr_army 就移出。
 * 作者 11-06 夜：队员只能是管理员。邀请非管理员当场拒；名单里不是管理员的行（例如已撤销 op）在启动、读名单、发射前校验时删掉并存盘。
 */
public final class NullCrew {
    public static final String KEY = "nullCrew";
    public static final int INVITE_TICKS = 1200;
    public static final String OPS_ONLY = "珍珠队员只能是管理员";
    public record Invite(UUID leader, UUID target, long expires) {}
    public record Entry(UUID id, String name, ServerPlayer online) {}
    static final Map<String, Invite> INVITES = new HashMap<>();

    private NullCrew() {}

    public static void register() {
        // WorldState 也在 SERVER_STARTED 读档，且先注册（PlayerEcho.onInitialize），这里读到的是本存档的名单
        Hooks.STARTED.register(NullCrew::dropNonOps);
    }

    // ---------------- 名单（纯数据，单测直接用） ----------------

    private static JsonObject roster(JsonObject root) {
        if (!(root.get(KEY) instanceof JsonObject)) root.add(KEY, new JsonObject());
        return root.getAsJsonObject(KEY);
    }

    public static boolean has(JsonObject root, UUID id) {
        return root.get(KEY) instanceof JsonObject all && all.get(id.toString()) instanceof JsonObject;
    }

    /** 已登记返回 false，不改 since */
    public static boolean add(JsonObject root, UUID id, String name, long since) {
        if (has(root, id)) return false;
        JsonObject row = new JsonObject();
        row.addProperty("name", name);
        row.addProperty("since", since);
        roster(root).add(id.toString(), row);
        return true;
    }

    public static boolean remove(JsonObject root, UUID id) {
        return root.get(KEY) instanceof JsonObject all && all.remove(id.toString()) != null;
    }

    /** 本存档登记的队员（别的类经这里读，AG1128 R9 S-T6） */
    public static List<UUID> ids() {
        return ids(WorldState.root());
    }

    public static String name(UUID id) {
        return name(WorldState.root(), id);
    }

    public static List<UUID> ids(JsonObject root) {
        List<UUID> out = new ArrayList<>();
        if (root.get(KEY) instanceof JsonObject all) for (var e : all.entrySet()) {
            if (!(e.getValue() instanceof JsonObject)) continue;
            try {
                UUID id = UUID.fromString(e.getKey());
                if (id.toString().equals(e.getKey())) out.add(id);
            } catch (IllegalArgumentException malformed) {
                ModLog.dataFailure(KEY, malformed);
            }
        }
        return out;
    }

    public static String name(JsonObject root, UUID id) {
        return root.get(KEY) instanceof JsonObject all && all.get(id.toString()) instanceof JsonObject row
                && row.get("name") instanceof JsonPrimitive p && p.isString() ? p.getAsString() : id.toString().substring(0, 8);
    }

    // ---------------- 邀请（内存，60 秒过期，不落盘） ----------------

    /** 同一名玩家只留最新一条邀请 */
    public static String invite(UUID leader, UUID target, long now) {
        INVITES.values().removeIf(i -> i.target().equals(target) || i.expires() <= now);
        String token = UUID.randomUUID().toString().substring(0, 8);
        INVITES.put(token, new Invite(leader, target, now + INVITE_TICKS));
        return token;
    }

    /** 取走邀请；不存在、过期或不是发给 player 的返回 null（发给别人的不取走） */
    public static Invite take(String token, UUID player, long now) {
        Invite i = INVITES.get(token);
        if (i == null || !i.target().equals(player)) return null;
        INVITES.remove(token);
        return i.expires() <= now ? null : i;
    }

    // ---------------- 游戏内 ----------------

    /** 登记且是管理员；登记了但不是管理员的行当场删掉 */
    public static boolean has(UUID id) {
        JsonObject root = WorldState.root();
        if (!has(root, id)) return false;
        MinecraftServer server = WorldState.server();
        if (server == null || Perm.op(server, id, name(root, id))) return true;
        drop(server, id);
        return false;
    }

    /** 删掉名单里不是管理员的行，返回删掉的行数 */
    static int dropNonOps(MinecraftServer server) {
        JsonObject root = WorldState.root();
        int n = 0;
        for (UUID id : ids(root)) if (!Perm.op(server, id, name(root, id)) && drop(server, id)) n++;
        if (n > 0) ModLog.LOG.info("[NULL] 珍珠队员名单删掉 {} 名非管理员（队员只能是管理员）", n);
        return n;
    }

    /** mod 自己的兵（含人物、正在上线的）不能登记 */
    public static boolean bot(ServerPlayer p) {
        return p.getTags().contains(NullArmy.TAG) || p.getTags().contains(NullArmy.FIGHTER_TAG) || NullArmy.present(p.getGameProfile().name());
    }

    /** 登记的全部队员，在线的带实体；viewer 本人不列 */
    public static List<Entry> entries(MinecraftServer server, UUID viewer) {
        dropNonOps(server);
        List<Entry> out = new ArrayList<>();
        JsonObject root = WorldState.root();
        for (UUID id : ids(root)) if (!id.equals(viewer))
            out.add(new Entry(id, name(root, id), server.getPlayerList().getPlayer(id)));
        return out;
    }

    public static void invite(ServerPlayer leader, ServerPlayer target) {
        MinecraftServer server = leader.level().getServer();
        if (!Tokens.carries(leader, LeaderArmy.ROOT_KEYED)) { LeaderNotify.actionBar(leader, "需要 NULL 信物"); return; }
        if (target == leader || bot(target)) return;
        if (!Perm.op(target)) { LeaderNotify.actionBar(leader, OPS_ONLY); return; }
        if (has(target.getUUID())) { LeaderNotify.actionBar(leader, target.getName().getString() + " 已是队员"); return; }
        String token = invite(leader.getUUID(), target.getUUID(), server.getTickCount());
        String cmd = "/" + io.github.noncontextual.playerecho.platform.CommandBuilders.ROOT + " crew ";
        target.displayClientMessage(Component.literal("[NULL] " + leader.getName().getString() + " 邀请你登记为珍珠投送队员：登记即同意被首领用珍珠炮投送，随时可用 "
                        + cmd + "leave 退出（60 秒内有效） ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal("[加入]").withStyle(st -> st.withColor(ChatFormatting.AQUA)
                        .withClickEvent(new ClickEvent.RunCommand(cmd + "accept " + token))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("登记为队员")))))
                .append(Component.literal(" "))
                .append(Component.literal("[拒绝]").withStyle(st -> st.withColor(ChatFormatting.YELLOW)
                        .withClickEvent(new ClickEvent.RunCommand(cmd + "deny " + token)))), false);
        LeaderNotify.actionBar(leader, "已邀请 " + target.getName().getString() + "，60 秒内有效");
    }

    static String accept(ServerPlayer p, String token) {
        MinecraftServer server = p.level().getServer();
        Invite i = take(token, p.getUUID(), server.getTickCount());
        if (i == null) return "邀请不存在或已过期";
        // 任何一支军队的首领都不能当队员（design/army_model.md §5.2）
        if (!Tokens.heldArmies(p).isEmpty()) return "首领不能登记为队员";
        if (bot(p)) return "Bot 不能登记为队员";
        if (!Perm.op(p)) return OPS_ONLY;
        JsonObject root = WorldState.root();
        if (!add(root, p.getUUID(), p.getGameProfile().name(), System.currentTimeMillis())) return "你已是队员";
        if (!WorldState.save()) { remove(root, p.getUUID()); return "保存失败，未登记"; }
        // 进邀请他的首领的队伍（首领没有队伍时进 NULL 军的）
        ArmyTeams.joinOwnerTeam(server, p.getScoreboardName(), i.leader());
        tell(server, i.leader(), p.getName().getString() + " 已登记为队员");
        return "已登记为珍珠投送队员（只限管理员）；退出用 /" + io.github.noncontextual.playerecho.platform.CommandBuilders.ROOT + " crew leave";
    }

    static String deny(ServerPlayer p, String token) {
        MinecraftServer server = p.level().getServer();
        Invite i = take(token, p.getUUID(), server.getTickCount());
        if (i == null) return "邀请不存在或已过期";
        tell(server, i.leader(), p.getName().getString() + " 拒绝了队员邀请");
        return "已拒绝";
    }

    static String leave(ServerPlayer p) {
        MinecraftServer server = p.level().getServer();
        if (!drop(server, p.getUUID())) return "你不是队员";
        UUID leader = NullArmy.leader();
        if (leader != null) tell(server, leader, p.getName().getString() + " 退出了队员登记");
        return "已退出队员登记";
    }

    /** 首领在面板移除；返回动作栏回执 */
    public static String removeBy(ServerPlayer leader, UUID id) {
        MinecraftServer server = leader.level().getServer();
        String name = name(WorldState.root(), id);
        if (!Tokens.carries(leader, LeaderArmy.ROOT_KEYED)) return "需要 NULL 信物";
        if (!drop(server, id)) return name + " 不是队员";
        ServerPlayer p = server.getPlayerList().getPlayer(id);
        if (p != null) LeaderNotify.actionBar(p, "首领已把你移出队员登记");
        return "已移除队员 " + name;
    }

    /** T4 换首领：新首领若在名单里就移出（首领不是队员）；首领留在 sr_army，不动队伍 */
    static void leaderChanged(MinecraftServer server, UUID leader) {
        JsonObject root = WorldState.root();
        if (leader == null || !has(root, leader)) return;
        remove(root, leader);
        WorldState.markDirty();
    }

    private static boolean drop(MinecraftServer server, UUID id) {
        JsonObject root = WorldState.root();
        JsonObject before = root.get(KEY) instanceof JsonObject all ? all.deepCopy() : null;
        String name = name(root, id);
        if (!remove(root, id)) return false;
        if (!WorldState.save()) { if (before != null) root.add(KEY, before); return false; }
        ServerPlayer p = server.getPlayerList().getPlayer(id);
        var scoreboard = server.getScoreboard();
        String holder = p != null ? p.getScoreboardName() : name;
        var team = scoreboard.getPlayersTeam(holder);
        if (team != null && ArmyTeams.TEAM.equals(team.getName())) scoreboard.removePlayerFromTeam(holder, team);
        return true;
    }

    private static void tell(MinecraftServer server, UUID id, String text) {
        ServerPlayer p = id == null ? null : server.getPlayerList().getPlayer(id);
        if (p != null) LeaderNotify.actionBar(p, text);
    }

    // ---------------- 命令 /playerecho crew ----------------

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return literal("crew")
                .then(literal("accept").then(argument("token", StringArgumentType.word())
                        .executes(ctx -> reply(ctx, accept(ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "token"))))))
                .then(literal("deny").then(argument("token", StringArgumentType.word())
                        .executes(ctx -> reply(ctx, deny(ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "token"))))))
                .then(literal("leave").executes(ctx -> reply(ctx, leave(ctx.getSource().getPlayerOrException()))));
    }

    private static int reply(CommandContext<CommandSourceStack> ctx, String text) {
        ctx.getSource().sendSuccess(() -> Component.literal("[PlayerEcho] " + text), false);
        return 1;
    }

    /** 停服后（STOPPED），RuntimeState 按登记顺序调（AG1128 R6 S-T1） */
    public static void runtimeStopped(net.minecraft.server.MinecraftServer server) {
        INVITES.clear();
    }
}
