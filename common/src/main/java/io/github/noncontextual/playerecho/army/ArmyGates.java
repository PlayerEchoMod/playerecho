package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.deploy.GateArmy;
import io.github.noncontextual.playerecho.deploy.GateRules;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeLayouts;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.Formation;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.world.SettingKey;
import io.github.noncontextual.playerecho.world.WorldState;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.Set;
import java.util.UUID;

public final class ArmyGates {
    private ArmyGates() {}

    public static String start(ServerPlayer op) {
        String hand = Tokens.handArmy(op);
        return NullStrike.start(op, hand == null ? LeaderArmy.nul() : LeaderArmy.of(hand));
    }

    public enum DeployAction { DEPLOY, DISMISS, NEED_STAGE, NONE }

    /**
     * 出兵 / 解散同一个按钮：门开着、这一轮没在走、有带 ns.deploy 的单位 → 出兵；场上有假人 → 解散；
     * 门开着但没有带标签的单位 → 提示先生成；门没开 → 提示先开门。
     */
    public static DeployAction deployAction(MinecraftServer server) {
        boolean idle = NullStrike.job != null && (NullStrike.job.mode == StrikeJob.Mode.NONE || NullStrike.job.roundDone);
        if (idle && StrikeJob.deployableCount(server) > 0) return DeployAction.DEPLOY;
        if (NullArmy.count() + NullArmy.personCount() > 0) return DeployAction.DISMISS;
        return NullStrike.job != null ? DeployAction.NEED_STAGE : DeployAction.NONE;
    }

    static String dismissAll(MinecraftServer server, LeaderArmy army) {
        int n = NullArmy.dismissAll(server, army) + (army == LeaderArmy.nul() ? NullArmy.dismissFighters(server) : 0);
        return "已解散 " + n + " 名 Bot";
    }

    /** 不开面板改设置（命令方块用），改的是 p 对 army 的那一份。值：数字、true/false、形状 / 放置方式（surface、mixed、air）/ 阵型的英文名 */
    public static String set(ServerPlayer p, LeaderArmy army, String key, String value) {
        SettingKey k = SettingKey.byCommand(key);
        if (p == null) {
            // 控制台：只有阵型能在此设置，队伍项由军队命令处理，每名玩家的打击设置要在游戏里设
            if (k != SettingKey.FORMATION) return "打击设置是每名玩家的设置，要在游戏里执行";
            try {
                NullArmy.formation = Formation.valueOf(value.toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return "值不合法：" + value;
            }
            saveGlobalSetting(k);
            return key + " = free";
        }
        StrikeSettings s = NullStrike.settings(p, army);
        try {
            if (k == null) {
                String no = unit(s, army, p.getUUID(), key, value);
                if (no != null) return no;
            } else switch (k) {
                case SHAPE -> s.shape = java.util.Arrays.asList(StrikeLayouts.SHAPES).indexOf(value);
                case GATES -> s.gates = Integer.parseInt(value);
                case LAYERS -> s.layers = Integer.parseInt(value);
                case INTERVAL -> s.interval = Integer.parseInt(value);
                case PLACEMENT -> s.placement = StrikeSettings.Placement.valueOf(value.toUpperCase(java.util.Locale.ROOT));
                case DENSITY -> s.density = StrikeSettings.Density.valueOf(value.toUpperCase(java.util.Locale.ROOT));
                case HOVER_HEIGHT -> s.hoverHeight = StrikeSettings.HoverHeight.valueOf(value.toUpperCase(java.util.Locale.ROOT));
                case CLOSE_ORDER -> s.closeOrder = StrikeSettings.CloseOrder.valueOf(value.toUpperCase(java.util.Locale.ROOT));
                case CLOSE_INTERVAL -> s.closeInterval = Integer.parseInt(value);
                case TRANSPORT -> {
                    var transport = StrikeSettings.Transport.valueOf(value.toUpperCase(java.util.Locale.ROOT));
                    String eraNo = StrikeSettings.transportFeature(transport).refusal(army.era());
                    if (eraNo != null) return eraNo;
                    s.switchTransport(transport);
                }
                case CLEAR -> {
                    if (!value.equals(k.value)) return k.command + " 只收 " + k.value;
                    s.clearGeneration();
                }
                case DEPLOY -> {
                    var deploy = StrikeSettings.Deploy.valueOf(value.toUpperCase(java.util.Locale.ROOT));
                    // 成对只有地狱门有；阵营固定了节拍的（下界王国）只收它那一种（design/army_model.md S6.2）
                    if (!s.cadences(GateRules.forFaction(army.faction)).contains(deploy)) return s.transport == StrikeSettings.Transport.PEARL
                            ? "珍珠投送没有「" + deploy.brief + "」节奏" : army.label() + " 的地狱门没有「" + deploy.brief + "」节奏";
                    s.deploy = deploy;
                }
                case DEPLOY_WAVE -> s.deployWave = Integer.parseInt(value);
                case DEPLOY_GAP -> s.deployGap = Integer.parseInt(value);
                case FORMATION -> NullArmy.formation = Formation.valueOf(value.toUpperCase(java.util.Locale.ROOT));
                default -> {
                    String no = unit(s, army, p.getUUID(), key, value);
                    if (no != null) return no;
                }
            }
        } catch (IllegalArgumentException e) {
            return "值不合法：" + value;
        }
        s.clamp();
        NullStrike.saveSettings(p);
        saveGlobalSetting(k);
        // 出兵方式三项回执写收紧后的值（每波每门 1-8、波间隔 5-100）
        return key + " = " + (k == null ? value : switch (k) {
            case FORMATION -> "free";
            case DENSITY -> s.density.id();
            case HOVER_HEIGHT -> s.hoverHeight.id();
            case CLOSE_ORDER -> s.closeOrder.id();
            case CLOSE_INTERVAL -> String.valueOf(s.closeInterval);
            case DEPLOY -> s.deploy.id();
            case DEPLOY_WAVE -> String.valueOf(s.deployWave);
            case DEPLOY_GAP -> String.valueOf(s.deployGap);
            default -> value;
        });
    }

    private static void saveGlobalSetting(SettingKey key) {
        if (key == SettingKey.FORMATION || key == SettingKey.TERRAIN) WorldState.save();
    }

    private static String unit(StrikeSettings s, LeaderArmy army, java.util.UUID owner, String key, String value) {
        var setting = SettingKey.byCommand(key);
        String id = setting == null ? key : switch (setting) {
            case SOLDIERS -> NullArmy.Rank.SOLDIER.key;
            case GENERALS -> NullArmy.Rank.GENERAL.key;
            case COMMANDERS -> NullArmy.Rank.COMMANDER.key;
            default -> key;
        };
        var rank = NullArmy.Rank.byKey(army.faction, id);
        var person = SquadPersons.byId(id);
        if (rank == null && (person == null || !person.faction().equals(army.era().faction()))) return "未知设置项：" + key;
        var base = rank == null ? Positions.named(id) : io.github.noncontextual.playerecho.unit.Position.troop(rank.key, 0);
        var row = io.github.noncontextual.playerecho.unit.Position.editRow(s.positions, base.count(0));
        int n;
        if (rank == null && !value.matches("[0-9]+")) {
            Boolean on = io.github.noncontextual.playerecho.platform.CommandBuilders.bool(value, row.count() > 0);
            if (on == null) return key + " 写数量或 " + io.github.noncontextual.playerecho.platform.CommandBuilders.BOOL_USE;
            n = on ? Math.max(1, row.count()) : 0;
        } else n = Integer.parseInt(value);
        var effective = Positions.effectiveRow(owner, army.era(), row);
        var bot = Players.bot(owner, Positions.ref(effective, army.era()));
        if (n > 1 && bot != null && bot.nick() != null) return "固定名只能生成一人";
        if (rank == null && n == 0 && base.value().bot().equals(row.value().bot())) s.toggle(row, false);
        else s.adjust(row, n);
        return null;
    }

    public static NullStrike.GateRoster roster() {
        return new NullStrike.GateRoster() {
            @Override public GateArmy root() { return LeaderArmy.nul(); }

            @Override public GateArmy army(String id) { return LeaderArmy.byId(id); }

            @Override public boolean declares(GateArmy army, StrikeSettings.Transport transport) {
                return FactionDefs.declares(army.faction(), StrikeSettings.transportFeature(transport));
            }

            @Override public int joining() { return NullArmy.joining(); }

            @Override public void ensureTeam(MinecraftServer server, ServerPlayer player, GateArmy army) {
                Tokens.ensureLeaderTeam(server, player, LeaderArmy.forGate(army));
            }

            @Override public int pending(GateArmy army, Set<Integer> squads) {
                return NullArmy.gatePending(LeaderArmy.forGate(army), squads);
            }

            @Override public boolean vanguard(String name) { return NullArmy.isVanguard(name); }

            @Override public boolean soldier(String name) { return NullArmy.isUnit(name); }

            @Override public BotUnit unit(ServerPlayer player) { return NullArmy.unitOf(player); }

            @Override public boolean canDeploy(BotUnit unit, GateArmy army) {
                return NullArmy.unitRefusal(unit) == null
                        && (army == null || unit.standalone() || LeaderArmy.ofUnit(unit) == army);
            }

            @Override public boolean inSquads(BotUnit unit, String name, Set<Integer> squads) {
                return !unit.standalone() && NullArmy.inSquads(LeaderArmy.ofUnit(unit), name, squads);
            }

            @Override public boolean release(MinecraftServer server, String name, ServerLevel world, Vec3 portal, float yaw, UUID hunt) {
                return NullArmy.release(server, name, world, portal, yaw, hunt);
            }

            @Override public void notify(ServerPlayer player, String text) { LeaderNotify.actionBar(player, text); }
        };
    }
}
