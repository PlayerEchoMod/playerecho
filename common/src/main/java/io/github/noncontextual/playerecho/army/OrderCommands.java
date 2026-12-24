package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.world.EntityLookup;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import java.util.Optional;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 移动、区域、巡逻、跟随、攻击命令 */
public final class OrderCommands {
    private OrderCommands() {}

    /**
     * 首要目标（stance_v3 §2）：target set &lt;玩家名…&gt; = 这几队的首要目标换成这些玩家（在线名字或 UUID；面板用 UUID，适用于真人和 Bot）；target clear = 清空。
     * 设了一直有效，直到改成别的、清空，或那名玩家真阵亡 / 下线（作者 11-07）
     */
    static CommandResult target(LeaderDispatcher.Issuer is, List<String> args, List<Squad> sqs, String label) {
        String use = LeaderCommands.use("army", "target");
        if (args.isEmpty()) return CommandResult.no(use);
        MinecraftServer server = is.server();
        Map<UUID, String> ids = new java.util.LinkedHashMap<>();
        if (args.get(0).equals("set")) {
            if (args.size() < 2) return CommandResult.no(use);
            var armies = LeaderDispatcher.armiesOf(sqs);
            for (String n : args.subList(1, args.size())) {
                Entity entity = target(server, n).orElse(null);
                if (!(entity instanceof ServerPlayer q) || server.getPlayerList().getPlayer(q.getUUID()) != q)
                    return CommandResult.no("玩家或 Bot 不在线：" + n);
                for (LeaderArmy army : armies)
                    if (!army.primaryPick.canNamePrimary(server, is.player(), q))
                        return CommandResult.no("不能将 " + q.getName().getString() + " 设为首要目标");
                ids.put(q.getUUID(), q.getName().getString());
            }
        } else if (!args.get(0).equals("clear") || args.size() != 1) return CommandResult.no(use);
        int n = 0;
        for (LeaderArmy army : LeaderDispatcher.armiesOf(sqs)) n += army.primaryPick.primary(server, LeaderDispatcher.of(army, sqs), ids);
        String what = ids.isEmpty() ? "清空首要目标" : "首要目标 " + String.join("、", ids.values());
        return n == 0 ? CommandResult.ok("已经是 " + (ids.isEmpty() ? "没有首要目标" : what)) : CommandResult.ok(label + "：" + what);
    }

    /** 坐标可用：三个都是有限数、水平在世界边界 ±3e7 内、高度在 [bottom, top + 1]（审计 #1：NaN 让相邻距离检查失效、粒子循环卡主线程） */
    public static boolean validCoord(double x, double y, double z, int bottom, int topInclusive) {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z) && Math.abs(x) <= 3.0E7 && Math.abs(z) <= 3.0E7 && y >= bottom && y <= topInclusive + 1;
    }

    public static final int MAX_WAYPOINTS = 32;
    static final double MAX_LEG = 256;
    public static final int MAX_RADIUS = 128, ROAM_RADIUS = 8, MIN_FOLLOW_RADIUS = 4;
    static CommandResult order(LeaderDispatcher.Issuer is, List<String> args, List<Squad> sqs, String label) {
        if (args.isEmpty()) return CommandResult.no(LeaderCommands.use("army", "order"));
        return switch (args.get(0)) {
            case "attack" -> attack(is, args, sqs, label);
            case "area" -> area(is, args, sqs, label);
            case "follow" -> follow(is, args, sqs, label);
            case "patrol" -> patrol(is, args, sqs, label);
            default -> CommandResult.no("没有这个指令：" + args.get(0) + "。" + LeaderCommands.use("army", "order"));
        };
    }

    /** 区域的半径 → 内部的站法 */
    public static String areaType(int radius) {
        return radius == 0 ? "stand" : radius < ROAM_RADIUS ? "hold" : "free";
    }

    static CommandResult send(LeaderDispatcher.Issuer is, UnitOrders.Order o, List<Squad> sqs, String label) {
        MinecraftServer server = is.server();
        int changed = 0;
        for (LeaderArmy army : LeaderDispatcher.armiesOf(sqs)) changed += army.order(server, LeaderDispatcher.of(army, sqs), o, server.getTickCount()).size();
        String what = SquadOps.orderLabel(o) + (o.dest() != null ? "，位置 " + o.dest().coords() : "")
                + (o.route() != null ? "（" + o.route().pts().size() + " 个路点，" + (o.route().loop() ? "首尾相连" : "来回走") + "）" : "");
        return CommandResult.ok(changed == 0 ? "已经是 " + what : label + "：" + what);
    }

    /** 半径参数；不是 min–MAX_RADIUS 的整数为 −1 */
    static int radius(String text, int min) {
        try {
            int r = Integer.parseInt(text);
            return r >= min && r <= MAX_RADIUS ? r : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * 区域：order area [x y z] [半径]。不写坐标 = 下令者脚下；半径 0 = 站住不动（不写坐标时各自站在原地），
     * 小于 ROAM_RADIUS = 列队守点，其余 = 在圈里走动；不写半径 = 列队守点、追敌距离按每兵习惯
     */
    static CommandResult area(LeaderDispatcher.Issuer is, List<String> args, List<Squad> sqs, String label) {
        int n = args.size() - 1;
        boolean at = n >= 3, sized = n == 1 || n == 4;
        if (n > 4 || n == 2) return CommandResult.no(LeaderCommands.head("army", "order") + " area [x y z] [半径]");
        int r = sized ? radius(args.get(n), 0) : 0;
        if (r < 0) return CommandResult.no("半径要写 0–" + MAX_RADIUS + " 的整数");
        boolean stand = sized && r == 0;
        UnitOrders.Pt dest = null;
        if (at || !stand) {
            dest = LeaderDispatcher.pt(is, at ? args : List.of("~", "~", "~"), at ? 1 : 0).orElse(null);
            if (dest == null) return CommandResult.no("坐标不合法");
        }
        return send(is, new UnitOrders.Order(sized ? areaType(r) : "hold", dest, null, 0).withRadius(r), sqs, label);
    }

    static CommandResult patrol(LeaderDispatcher.Issuer is, List<String> args, List<Squad> sqs, String label) {
        int r = 0;
        if (args.size() >= 2 && args.get(args.size() - 2).equals("radius")) {
            r = radius(args.getLast(), 1);
            if (r < 0) return CommandResult.no("巡逻半径要写 1–" + MAX_RADIUS + " 的整数");
            args = args.subList(0, args.size() - 2);
        }
        if (args.size() < 2 || !(args.get(1).equals("loop") || args.get(1).equals("line")) || (args.size() - 2) % 3 != 0)
            return CommandResult.no(LeaderCommands.head("army", "order") + " patrol <loop|line> x1 y1 z1 x2 y2 z2 … [radius <半径>]");
        List<UnitOrders.Pt> pts = new ArrayList<>();
        for (int i = 2; i < args.size(); i += 3) {
            UnitOrders.Pt p = LeaderDispatcher.pt(is, args, i).orElse(null);
            if (p == null) return CommandResult.no("坐标不合法");
            pts.add(p);
        }
        if (pts.size() < 2 || pts.size() > MAX_WAYPOINTS) return CommandResult.no("巡逻路线要 2–" + MAX_WAYPOINTS + " 个路点（现在 " + pts.size() + " 个）");
        for (int i = 1; i < pts.size(); i++) {
            if (pts.get(i).vec().sub(pts.get(i - 1).vec()).length() > MAX_LEG)
                return CommandResult.no("相邻路点相距不能超过 " + (int) MAX_LEG + " 格（第 " + i + "–" + (i + 1) + " 个）");
        }
        return send(is, new UnitOrders.Order("patrol", null, new UnitOrders.Route(pts.get(0).world(), args.get(1).equals("loop"), List.copyOf(pts)), 0).withRadius(r), sqs, label);
    }

    /**
     * 跟随：order follow [&lt;1–27&gt;|player &lt;玩家&gt;] [radius &lt;半径&gt;]；不写对象 = 跟随首领。
     * 跟随编队时那一队要有成员，任一所选编队经跟随链会回到自己即成环，整条命令拒绝；跟随玩家时玩家要在线，不能是我方 Bot
     */
    static CommandResult follow(LeaderDispatcher.Issuer is, List<String> args, List<Squad> sqs, String label) {
        List<String> who = args.subList(1, args.size());
        int r = 0;
        if (who.size() >= 2 && who.get(who.size() - 2).equals("radius")) {
            r = radius(who.getLast(), MIN_FOLLOW_RADIUS);
            if (r < 0) return CommandResult.no("跟随半径要写 " + MIN_FOLLOW_RADIUS + "–" + MAX_RADIUS + " 的整数");
            who = who.subList(0, who.size() - 2);
        }
        int n = 0;
        ServerPlayer q = null;
        if (who.size() == 2 && who.get(0).equals("player")) {
            q = BotProfiles.online(is.server(), who.get(1));
            if (q == null) return CommandResult.no("玩家不在线：" + who.get(1));
            if (NullArmy.unitOf(q) != null) return CommandResult.no(who.get(1) + " 是我方 Bot；跟随编队用 /pecho army order follow <1–27>");
        } else if (who.size() == 1) {
            try {
                n = Integer.parseInt(who.get(0));
            } catch (NumberFormatException e) {
                n = -1;
            }
            if (n < 1 || n > Squad.NUMBERED) return CommandResult.no(LeaderCommands.head("army", "order") + " follow [<1–27>|player <玩家>] [radius <半径>]（不写对象 = 跟随我）");
            for (LeaderArmy army : LeaderDispatcher.armiesOf(sqs)) {
                if (!army.hasMembers(n)) return CommandResult.no("第 " + n + " 队是空的，不能跟随");
                int[] f = army.follows();
                for (Squad s : LeaderDispatcher.of(army, sqs)) {
                    if (s.no == n) return CommandResult.no(s.spaced() + "不能跟随自己");
                    if (Squad.cycle(f, s.no, n)) return CommandResult.no("第 " + n + " 队已经（间接）跟随" + s.spaced() + "，不能互相跟随");
                }
            }
        } else if (!who.isEmpty()) return CommandResult.no(LeaderCommands.head("army", "order") + " follow [<1–27>|player <玩家>] [radius <半径>]");
        return send(is, new UnitOrders.Order(UnitOrders.FOLLOW, null, null, 0, n, q == null ? null : q.getUUID(), q == null ? null : q.getName().getString(), r), sqs, label);
    }

    /** 攻击（§4.2）：order attack &lt;玩家 | 实体 UUID&gt;，同一目标 = 刷新；order attack end = 结束攻击、回退 */
    static CommandResult attack(LeaderDispatcher.Issuer is, List<String> args, List<Squad> sqs, String label) {
        MinecraftServer server = is.server();
        if (args.size() != 2) return CommandResult.no(LeaderCommands.head("army", "order") + " attack <玩家|实体 UUID|end>");
        String v = args.get(1);
        if (v.equals("end")) {
            int n = 0;
            String back = null;
            for (LeaderArmy army : LeaderDispatcher.armiesOf(sqs))
                for (Squad s : LeaderDispatcher.of(army, sqs)) {
                    if (s.state.temp() == null) continue;
                    back = LeaderOrderSpec.get().label(s.state.temp().fallback().type());
                    army.revert(server, s);
                    n++;
                }
            return n == 0 ? CommandResult.ok("没有进行中的攻击") : CommandResult.ok(label + "：结束攻击，回到 " + back);
        }
        Entity t = target(server, v).orElse(null);
        if (t == null) return CommandResult.no(v.length() == 36 ? "找不到实体：" + v : "玩家不在线：" + v);
        t = Crosshair.hitOwner(t);
        if (!(t instanceof LivingEntity le) || !le.isAlive()) return CommandResult.no("只能攻击活体：" + t.getName().getString());
        if (t instanceof Player pl && (!Relations.targetablePlayer(pl))) return CommandResult.no("不能攻击 " + t.getName().getString() + "（队友或创造模式）");
        boolean refresh = false;
        for (LeaderArmy army : LeaderDispatcher.armiesOf(sqs)) {
            if (army.friend(server, t)) return CommandResult.no("不能攻击 " + t.getName().getString() + "（自己人）");
            for (Squad s : LeaderDispatcher.of(army, sqs)) refresh |= s.state.temp() != null && s.state.temp().target().equals(t.getUUID());
            army.attack(LeaderDispatcher.of(army, sqs), t, server.getTickCount(), false);
        }
        return CommandResult.ok(label + "：" + (refresh ? "刷新 " + t.getName().getString() + " 的位置" : "攻击 " + t.getName().getString()));
    }

    /** 玩家名或实体 UUID */
    static Optional<Entity> target(MinecraftServer server, String v) {
        if (v.length() == 36 && v.chars().filter(ch -> ch == '-').count() == 4) {
            UUID id;
            try {
                id = UUID.fromString(v);
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
            Entity t = server.getPlayerList().getPlayer(id);
            return Optional.ofNullable(t != null ? t : EntityLookup.find(server, id));
        }
        return Optional.ofNullable(BotProfiles.online(server, v));
    }

    /** 准星方块的上表面（256 格、不穿方块、不算流体，同开门准星），点空返回 null */
    static UnitOrders.Pt crosshairTop(ServerPlayer p) {
        // 本 tick 的朝向（tickDelta 1）：0 会插值到上一 tick 的朝向，同 tick 先转头再点时射线方向不对
        HitResult hit = p.pick(256, 1f, false);
        if (!(hit instanceof BlockHitResult b) || hit.getType() != HitResult.Type.BLOCK) return null;
        var pos = b.getBlockPos();
        return new UnitOrders.Pt(WorldScope.id(p), pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, p.getYRot());
    }

    static CommandResult faction(LeaderDispatcher.Issuer is, List<String> args, List<String> armies) {
        if (args.isEmpty()) return CommandResult.no(LeaderCommands.use("army"));
        String id = args.get(0);
        List<String> rest = args.subList(1, args.size());
        boolean deploy = LeaderDispatcher.DEPLOY_ACTIONS.contains(id), control = LeaderDispatcher.CONTROL_ACTIONS.contains(id);
        boolean ability = LeaderDispatcher.ABILITY_ACTIONS.contains(id);
        if (!deploy && !control && !ability) return CommandResult.no("没有这个阵营行动：" + id);
        if (control) return LeaderDispatcher.exec(is, id, rest, armies);
        List<String> ok = new ArrayList<>(), skipped = new ArrayList<>();
        for (String f : armies) (LeaderDispatcher.declared(f, id) ? ok : skipped).add(f);
        if (ok.isEmpty()) return CommandResult.no(deploy ? "本阵营没有出兵方式" : "本阵营没有这个能力");
        CommandResult r = null;
        for (String f : ok) r = LeaderDispatcher.exec(is, id, rest, List.of(f));
        return skipped.isEmpty() || !r.ok() ? r : CommandResult.ok(r.text() + "（跳过：" + String.join("、", skipped) + "）");
    }
}
