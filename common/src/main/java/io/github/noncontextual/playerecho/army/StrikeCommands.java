package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.deploy.TntDeployment;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.weapons.TntPlan;
import io.github.noncontextual.playerecho.weapons.WitherCannon;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import io.github.noncontextual.playerecho.world.TargetKind;
import io.github.noncontextual.playerecho.world.EntityLookup;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.world.SettingKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 炮与 TNT 打击命令 */
public final class StrikeCommands {
    private StrikeCommands() {}

    /** 批次号 1–9；不是返回 −1 */
    static int batchNo(String t) {
        try {
            int n = Integer.parseInt(t);
            return n >= 1 && n <= GateBatches.MANUAL ? n : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** 凋灵炮（design/wither_cannon.md §5）：开火与每名玩家的设置 */
    static CommandResult cannon(LeaderDispatcher.Issuer is, List<String> args, LeaderArmy army) {
        String use = LeaderCommands.use("cannon") + "；设置用 /pecho config cannon.<pattern|count|height|diameter|tracking> …（图样 " + String.join("|", cannonIds())
                + "，弹头数 " + WitherCannonPattern.MIN_COUNT + "–" + WitherCannonPattern.MAX_COUNT + "）";
        if (args.isEmpty()) return CommandResult.no(use);
        if (is.player() == null) return CommandResult.no("凋零轨道炮要在游戏里执行（按你的设置）");
        ServerPlayer p = is.player();
        WitherCannonPattern.Settings c = NullStrike.settings(p, army).cannon;
        if (args.getFirst().equals("fire")) return args.size() == 1 ? WitherCannon.fire(p, NullStrike.settings(p, army).cannon) : CommandResult.no(use);
        if (args.getFirst().equals("stop")) {
            if (args.size() != 1) return CommandResult.no(use);
            // WCSTOP1213
            WitherCannon.Running n = WitherCannon.stop(p.getUUID());
            return n.any() ? CommandResult.ok("已停止凋零轨道炮打击（中止连发 " + n.salvos() + " 组，清除在飞弹头 " + n.skulls() + " 发）")
                    : CommandResult.ok("当前没有进行中的凋零轨道炮打击");
        }
        var before = StrikeStore.cannonJson(c);
        CommandResult r = switch (args.get(0)) {
            case "template" -> {
                if (args.size() != 2) yield CommandResult.no(LeaderCommands.use("cannon", "template"));
                var tpl = WitherCannonPattern.builtinTemplate(args.get(1));
                if (tpl == null) yield CommandResult.no("未知凋零炮模板：" + args.get(1));
                c.applyTemplate(tpl);
                yield CommandResult.ok("凋零轨道炮模板：" + tpl.name() + "（" + tpl.waves().size() + " 波）");
            }
            case "set" -> {
                if (args.size() == 3 && args.get(1).equals(SettingKey.CANNON_PATTERN.command)) {
                    WitherCannonPattern.Pattern pt = WitherCannonPattern.Pattern.byId(args.get(2));
                    if (pt == null) yield CommandResult.no(use);
                    boolean same = c.pattern == pt;
                    c.pattern = pt;
                    yield CommandResult.ok((same ? "已经是 " : "") + "凋零轨道炮图样：" + pt.label);
                }
                if (args.size() == 4 && args.get(1).equals(SettingKey.CANNON_COUNT.command)) {
                    WitherCannonPattern.Pattern pt = WitherCannonPattern.Pattern.byId(args.get(2));
                    int n;
                    try { n = Integer.parseInt(args.get(3)); } catch (NumberFormatException ex) { yield CommandResult.no(use); }
                    if (pt == null) yield CommandResult.no(use);
                    int v = Math.clamp(n, WitherCannonPattern.MIN_COUNT, WitherCannonPattern.MAX_COUNT);
                    boolean same = c.count(pt) == v;
                    c.counts.put(pt, v);
                    yield CommandResult.ok((same ? "已经是 " : "") + pt.label + "弹头数：" + v);
                }
                if (args.size() == 4 && args.get(1).equals(SettingKey.CANNON_HEIGHT.command)) {
                    WitherCannonPattern.Pattern pt = WitherCannonPattern.Pattern.byId(args.get(2));
                    int n;
                    try { n = Integer.parseInt(args.get(3)); } catch (NumberFormatException ex) { yield CommandResult.no(use); }
                    if (pt == null) yield CommandResult.no(use);
                    int v = Math.clamp(n, WitherCannonPattern.MIN_HEIGHT_OFFSET, WitherCannonPattern.MAX_HEIGHT_OFFSET);
                    c.heightOffsets.put(pt, v);
                    yield CommandResult.ok(pt.label + "高度抬升：+" + v + " 格");
                }
                if (args.size() == 4 && args.get(1).equals(SettingKey.CANNON_DIAMETER.command)) {
                    WitherCannonPattern.Pattern pt = WitherCannonPattern.Pattern.byId(args.get(2));
                    int n;
                    try { n = Integer.parseInt(args.get(3)); } catch (NumberFormatException ex) { yield CommandResult.no(use); }
                    if (pt == null || !pt.hasDiameter()) yield CommandResult.no("当前图样不支持调节圆盘直径");
                    int v = Math.clamp(n, WitherCannonPattern.MIN_DIAMETER, WitherCannonPattern.MAX_DIAMETER);
                    c.diameters.put(pt, v);
                    yield CommandResult.ok(pt.label + "圆盘直径：" + v + " 格");
                }
                if (args.size() == 3 && args.get(1).equals(SettingKey.CANNON_TRACKING.command)) {
                    c.tracking = WitherCannonPattern.Tracking.byId(args.get(2));
                    yield CommandResult.ok("凋零轨道炮追踪模式：" + c.tracking.label);
                }
                if (args.size() == 3 && args.get(1).equals("blocks")) yield CommandResult.no("凋零轨道炮破坏地形由开发者面板统一控制");
                yield CommandResult.no(use);
            }
            case "centre" -> cannonCentre(is, c, args.subList(1, args.size()));
            default -> CommandResult.no(use);
        };
        if (r.ok() && !NullStrike.saveArmySettings(p, army)) {
            StrikeStore.readCannon(before, c);
            return CommandResult.no("凋零轨道炮设置保存失败，已恢复原设置");
        }
        return r;
    }

    public static final List<String> TNT_KEYS = SettingKey.commands(SettingKey.Group.TNT);
    /** TNT 矿车轰炸（design/tnt_minecart.md §2）：开始 / 停止与每名玩家的设置；超范围按上下限收紧，回执写收紧后的值 */
    static CommandResult tnt(LeaderDispatcher.Issuer is, List<String> args, LeaderArmy army) {
        String eraNo = army.token().refusal(Abilities.TNT_MINECART);
        if (eraNo != null && !args.equals(List.of("stop"))) return CommandResult.no(eraNo);
        String use = LeaderCommands.use("tnt") + "；设置用 /pecho config tnt.<键> <值>（" + String.join("、", SettingKey.of(SettingKey.Group.TNT).stream().map(k -> k.config() + " " + k.value).toList()) + "）";
        if (args.isEmpty()) return CommandResult.no(use);
        if (args.size() == 1 && args.get(0).equals("stop")) return TntBombard.stop(is.server(), is.player() == null ? null : is.player().getUUID());
        if (is.player() == null) return CommandResult.no("TNT 矿车轰炸要在游戏里执行（按你的设置）");
        ServerPlayer p = is.player();
        if (args.size() == 1 && args.get(0).equals("fire")) return TntDeployment.fire(p, army);
        if (args.size() == 3 && args.get(0).equals("set") && args.get(1).equals("blocks"))
            return CommandResult.no("TNT 矿车破坏地形由开发者面板统一控制，不再提供局部设置");
        SettingKey key = args.size() == 3 && args.get(0).equals("set") ? SettingKey.in(SettingKey.Group.TNT, args.get(1)) : null;
        if (key == null) return CommandResult.no(use);
        TntPlan.Settings t = NullStrike.settings(p, army).tnt;
        String v = args.get(2);
        var before = StrikeStore.tntJson(t);
        try {
            switch (key) {
                case TNT_WAVES -> t.waves = Integer.parseInt(v);
                case TNT_GAP -> t.gap = Integer.parseInt(v);
                case TNT_GATES -> t.gates = v.equals("half") ? TntPlan.GATES_HALF : Math.max(1, Integer.parseInt(v));
                case TNT_CARTS -> t.carts = Integer.parseInt(v);
                case TNT_SPEED -> t.speed = v.equals("auto") ? TntPlan.SPEED_AUTO : (int) Math.round(Math.clamp(Double.parseDouble(v), 0, 1) * 100);
                case TNT_BATCH -> t.batch = v.equals("auto") ? TntPlan.BATCH_AUTO : Integer.parseInt(v);
                default -> t.spread = Integer.parseInt(v);
            }
        } catch (NumberFormatException ex) {
            return CommandResult.no(use);
        }
        t.clamp();
        boolean same = before.equals(StrikeStore.tntJson(t));
        if (!NullStrike.saveArmySettings(p, army)) {
            StrikeStore.readTnt(before, t);
            return CommandResult.no("TNT 矿车设置保存失败，已恢复原设置");
        }
        String value = switch (key) {
            case TNT_WAVES -> t.waves + " 波";
            case TNT_GAP -> t.gap + " tick";
            case TNT_GATES -> TntPlan.gatesLabel(t.gates);
            case TNT_CARTS -> t.carts + " 辆";
            case TNT_SPEED -> TntPlan.speedLabel(t.speed);
            case TNT_BATCH -> TntPlan.batchLabel(t.batch);
            default -> t.spread + "°";
        };
        return CommandResult.ok((same ? "已经是 " : "") + "TNT 矿车轰炸 " + tntLabel(key) + "：" + value);
    }

    static String tntLabel(SettingKey key) {
        return switch (key) {
            case TNT_WAVES -> "波数";
            case TNT_GAP -> "波间隔";
            case TNT_GATES -> "每波门数";
            case TNT_CARTS -> "每门辆数";
            case TNT_SPEED -> "水平初速度";
            case TNT_BATCH -> "使用门批次";
            default -> "散布";
        };
    }

    static List<String> cannonIds() {
        List<String> l = new ArrayList<>();
        for (WitherCannonPattern.Pattern pt : WitherCannonPattern.Pattern.values()) l.add(pt.id);
        return l;
    }

    static CommandResult cannonCentre(LeaderDispatcher.Issuer is, WitherCannonPattern.Settings c, List<String> args) {
        MinecraftServer server = is.server();
        TargetKind kind;
        UUID player = null, entity = null;
        String label;
        if (args.size() == 1 && args.get(0).equals("self")) { kind = TargetKind.SELF; label = "我的位置"; }
        else if (args.size() == 1 && args.get(0).equals("crosshair")) { kind = TargetKind.CROSSHAIR; label = "准星方块"; }
        else if (args.size() == 2 && (args.get(0).equals("player") || args.get(0).equals("entity"))) {
            UUID id;
            try { id = UUID.fromString(args.get(1)); } catch (IllegalArgumentException ex) { return CommandResult.no("标识无效"); }
            if (args.get(0).equals("player")) {
                ServerPlayer t = server.getPlayerList().getPlayer(id);
                if (t == null || NullArmy.unitOf(t) != null || t.getTags().contains(NullArmy.FIGHTER_TAG)) return CommandResult.no("选择在线真实玩家");
                kind = TargetKind.PLAYER; player = id; label = t.getName().getString();
            } else {
                Entity t = EntityLookup.find(server, id);
                if (!(t instanceof LivingEntity le) || !le.isAlive()) return CommandResult.no("选择活着的实体");
                kind = TargetKind.ENTITY; entity = id; label = t.getName().getString();
            }
        } else return CommandResult.no("选择我的位置、准星方块、准星实体或指定玩家");
        boolean same = c.kind == kind && java.util.Objects.equals(c.targetPlayer, player) && java.util.Objects.equals(c.targetEntity, entity);
        c.kind = kind;
        c.targetPlayer = player;
        c.targetEntity = entity;
        c.targetName = kind == TargetKind.PLAYER || kind == TargetKind.ENTITY ? label : null;
        return CommandResult.ok((same ? "已经是 " : "") + "凋零轨道炮中心：" + label);
    }

    /**
     * 开门中心设置（§6、C10）：我的位置 / 准星，每名玩家一份；记下设置的时刻，开门时与这支军队最近一次下达的攻击比先后。不结束任何攻击（§11 ⑯）
     */
    static CommandResult centre(LeaderDispatcher.Issuer is, List<String> args, LeaderArmy army) {
        boolean playerTarget = args.size() == 2 && args.get(0).equals("player");
        if (!playerTarget && (args.size() != 1 || !(args.get(0).equals("self") || args.get(0).equals("crosshair")))) return CommandResult.no("选择我的位置、准星方块或指定玩家");
        if (is.player() == null) return CommandResult.no("开门中心要在游戏里设置");
        StrikeSettings s = NullStrike.settings(is.player(), army);
        UUID target = null;
        if (playerTarget) {
            try { target = UUID.fromString(args.get(1)); } catch (IllegalArgumentException ex) { return CommandResult.no("玩家标识无效"); }
            ServerPlayer p = is.server().getPlayerList().getPlayer(target);
            if (p == null || NullArmy.unitOf(p) != null || p.getTags().contains(NullArmy.FIGHTER_TAG)) return CommandResult.no("选择在线真实玩家");
        }
        TargetKind kind = playerTarget ? TargetKind.PLAYER : args.get(0).equals("self") ? TargetKind.SELF : TargetKind.CROSSHAIR;
        String label = kind == TargetKind.PLAYER ? is.server().getPlayerList().getPlayer(target).getName().getString() : kind == TargetKind.SELF ? "我的位置" : "准星方块";
        if (s.kind == kind && java.util.Objects.equals(s.targetPlayer, target)) return CommandResult.ok("已经是 开门中心：" + label);
        s.kind = kind;
        s.targetEntity = null;
        s.targetPlayer = target;
        s.targetName = playerTarget ? label : null;
        army.centreTick = is.server().getTickCount();
        NullStrike.saveSettings(is.player());
        return CommandResult.ok("开门中心：" + label);
    }
}
