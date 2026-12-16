package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.world.TargetKind;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.world.EntityLookup;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** 地狱门行动与各军队的投送设置（docs/NULL_STRIKE.md）。 */
public final class NullStrike {
    /** 每名玩家对每支军队各一份设置（design/army_model.md §4.5、S4.1）：玩家 → 军队 id → 设置；NULL 军那一份就是原来按玩家存的那一份 */
    private static final Map<UUID, Map<String, StrikeSettings>> SETTINGS = new HashMap<>();
    private static final Rng RNG = GlobalRng.INSTANCE;
    /** 「当前」那一批门：最近开的手动批次（GateBatches）；未指定批次的命令使用它 */
    public static StrikeJob job;

    private NullStrike() {}

    public interface GateRoster {
        GateArmy root();
        /** 按军队 id 找现有的军队（GateSave 开服重建用）；没有为 null */
        GateArmy army(String id);
        boolean declares(GateArmy army, StrikeSettings.Transport transport);
        int joining();
        void ensureTeam(MinecraftServer server, ServerPlayer player, GateArmy army);
        int pending(GateArmy army, java.util.Set<Integer> squads);
        boolean vanguard(String name);
        boolean soldier(String name);
        BotUnit unit(ServerPlayer player);
        boolean canDeploy(BotUnit unit, GateArmy army);
        boolean inSquads(BotUnit unit, String name, java.util.Set<Integer> squads);
        boolean release(MinecraftServer server, String name, ServerLevel world, net.minecraft.world.phys.Vec3 portal, float yaw, UUID hunt);
        void notify(ServerPlayer player, String text);
    }

    static GateRoster gateRoster;

    public static void register(GateRoster roster, Consumer<MinecraftServer> protect,
                                Consumer<MinecraftServer> automation,
                                Consumer<MinecraftServer> presentation) {
        gateRoster = roster;
        Hooks.TICK_END.register(server -> tick(server, protect, automation, presentation));
    }

    public static void reloadSettings() {
        SETTINGS.clear();
    }

    /** 没有军队在手的入口（现在只开给 NULL 军首领的那几样：珍珠、凋零炮、存档槽）用 NULL 军的那一份 */
    public static StrikeSettings settings(ServerPlayer p) {
        return settings(p, gateRoster.root());
    }

    public static StrikeSettings settings(ServerPlayer p, GateArmy army) {
        StrikeSettings s = SETTINGS.computeIfAbsent(p.getUUID(), id -> new HashMap<>())
                .computeIfAbsent(army.faction(), f -> {
                    StrikeSettings r = StrikeStore.read(WorldState.root(), p.getUUID(), f);
                    // 从没存过这支军队的设置：地狱门节奏用阵营的缺省（下界王国缺省成对，NULL 缺省分批）
                    if (!StrikeStore.stored(WorldState.root(), p.getUUID(), f)) r.deploy = army.gateRules().def();
                    return r;
                });
        // 投送方式的缺省是地狱门；这个阵营哪个时期都没有现在这一种时（LAW 只有号角）换成它有的第一种，出兵页才不会画出它没有的那几格
        if (!gateRoster.declares(army, s.transport)) for (StrikeSettings.Transport t : StrikeSettings.Transport.values())
            if (gateRoster.declares(army, t)) {
                s.transport = t;
                break;
            }
        return s;
    }

    static StrikeSettings peekSettings(UUID player) {
        return peekSettings(player, ContentRegistry.NULL);
    }

    static StrikeSettings peekSettings(UUID player, String army) {
        Map<String, StrikeSettings> mine = SETTINGS.get(player);
        return mine == null ? null : mine.get(army);
    }

    public static boolean editSettings(ServerPlayer p, StrikeSettings s, List<String> relatedKeys, Runnable apply, Runnable restore) {
        s.clamp();
        UUID id = p.getUUID();
        StrikeSettings previous = peekSettings(id);
        var keys = new ArrayList<>(relatedKeys);
        keys.add(StrikeStore.KEY);
        return WorldState.saveEdit(keys, () -> {
            SETTINGS.computeIfAbsent(id, ignored -> new HashMap<>()).put(ContentRegistry.NULL, s);
            writeSettings(id);
            apply.run();
        }, () -> {
            var mine = SETTINGS.get(id);
            if (previous == null) {
                mine.remove(ContentRegistry.NULL);
                if (mine.isEmpty()) SETTINGS.remove(id);
            } else mine.put(ContentRegistry.NULL, previous);
            restore.run();
        });
    }

    /** 设置改过后写进 playerecho.json（内容没变不写盘）：这名玩家读过的每支军队的那一份都比一遍 */
    public static void saveSettings(ServerPlayer p) {
        if (writeSettings(p.getUUID())) WorldState.save();
    }

    private static boolean writeSettings(UUID player) {
        Map<String, StrikeSettings> mine = SETTINGS.get(player);
        if (mine == null) return false;
        boolean changed = false;
        for (var e : mine.entrySet()) changed |= StrikeStore.write(WorldState.root(), player, e.getKey(), e.getValue());
        return changed;
    }

    /** A cannon or TNT edit belongs to precisely this player and this army. */
    public static boolean saveArmySettings(ServerPlayer p, GateArmy army) {
        var root = WorldState.root();
        var key = p.getUUID().toString();
        var previousTable = root.get(StrikeStore.KEY);
        var previous = previousTable instanceof com.google.gson.JsonObject table && table.has(key) ? table.get(key).deepCopy() : null;
        if (!StrikeStore.write(root, p.getUUID(), army.faction(), settings(p, army)) || WorldState.save()) return true;
        if (previousTable == null) root.remove(StrikeStore.KEY);
        else if (previousTable instanceof com.google.gson.JsonObject table) {
            if (previous == null) table.remove(key); else table.add(key, previous);
        } else root.add(StrikeStore.KEY, previousTable);
        return false;
    }

    private static void tick(MinecraftServer server, Consumer<MinecraftServer> protect,
                             Consumer<MinecraftServer> automation,
                             Consumer<MinecraftServer> presentation) {
        protect.accept(server);
        // MSPT 保护只停新生成（作者 11-07，ux_package_design §3.4）：开门、出兵波次照常推进
        GateBatches.tick(server);
        automation.accept(server);
        GateWave.tick(server);
        presentation.accept(server);
    }

    // ---------------- 操作（面板与指令共用），返回给操作者看的消息 ----------------

    /**
     * army = 这座门属于哪支军队。地狱门行动全服只有一个；别的军队的门开着时（design/army_model.md S2.9，替作者定的）：它这一轮已经出完兵或还没开始出，
     * 或它的军队此刻没有在线首领 → 按现有流程关掉它、通知它的首领，再开新的；它正在出兵（含停在半路）→ 拒绝，写明是谁的门。
     * 不让出的话，一座出完兵没关的门能把另一支军队整场锁死
     */
    public static String start(ServerPlayer op, GateArmy army) {
        return start(op, army, List.of());
    }

    /** 这支军队正在出兵的那一批手动门（优先正在发送的批次，供 pause 使用，CMDR2 ②）；没有正在发的再退回 jobOf */
    public static StrikeJob sendingJobOf(GateArmy army) {
        StrikeJob with = null;
        List<GateBatches.Batch> all = GateBatches.all();
        for (int i = all.size() - 1; i >= 0; i--) {
            GateBatches.Batch b = all.get(i);
            if (b.auto() || b.job.finished || b.job.closing || !b.job.send) continue;
            if (b.job.army == army) return b.job;
            if (with == null && b.job.has(army)) with = b.job;
        }
        return with != null ? with : jobOf(army);
    }

    /**
     * 这支军队出兵用的那一批手动门：「当前」那一批有它就是它，否则最近开的、它是主军队的那一批，再否则最近开的、它一起出兵的那一批；没有为 null。
     * 自动批次（boss / 自动化）不算，玩家的命令碰不到它们
     */
    public static StrikeJob jobOf(GateArmy army) {
        if (job != null && job.has(army) && !job.finished && !job.closing) return job;
        StrikeJob with = null;
        List<GateBatches.Batch> all = GateBatches.all();
        for (int i = all.size() - 1; i >= 0; i--) {
            GateBatches.Batch b = all.get(i);
            if (b.auto() || b.job.finished || b.job.closing) continue;
            if (b.job.army == army) return b.job;
            if (with == null && b.job.has(army)) with = b.job;
        }
        return with;
    }

    public static String start(ServerPlayer op, GateArmy army, List<? extends GateArmy> also) {
        return start(op, army, also, 0);
    }

    /**
     * also = 同一批门一起出兵的别的军队（面板上身上几件信物都有地狱门时，panel_tidy_1115）；slot = 开在第几批（1–9，0 = 第一个空着的）。
     * 开新的一批不关旧的（作者 11-15「最多允许九批，每一批都相当于原来能做到的」）
     */
    public static String start(ServerPlayer op, GateArmy army, List<? extends GateArmy> also, int slot) {
        if (!gateRoster.declares(army, StrikeSettings.Transport.GATE)) return army.label() + " 没有地狱门出兵";
        String cap = GateBatches.capProblem(op.getUUID(), army, slot);
        if (cap != null) return cap;
        if (gateRoster.joining() > 0) return "还有 " + gateRoster.joining() + " 名在上线，稍等一下再出兵";
        StrikeSettings s = settings(op, army);
        s.clamp();
        ServerLevel world = op.level();
        StrikeJob made;
        BlockPos center;
        UUID hunt = null;
        String targetName;
        float targetYaw = Float.NaN;
        // Centre is an explicit preference; attack orders never change it.
        TargetKind kind = s.kind;
        switch (kind) {
            case PLAYER -> {
                ServerPlayer t = s.targetPlayer == null ? null : op.level().getServer().getPlayerList().getPlayer(s.targetPlayer);
                if (t == null) return "目标玩家不在线，换个目标";
                world = t.level();
                center = t.blockPosition();
                targetName = t.getName().getString();
                targetYaw = t.getYRot();
            }
            case ENTITY -> {
                net.minecraft.world.entity.Entity t = EntityLookup.find(op.level().getServer(), s.targetEntity);
                if (!(t instanceof net.minecraft.world.entity.LivingEntity le) || !le.isAlive()) return "锁定的实体不在了，换个目标";
                world = (ServerLevel) t.level();
                center = t.blockPosition();
                targetName = t.getName().getString();
            }
            case CROSSHAIR -> {
                HitResult hit = op.pick(256, 0f, false);
                if (!(hit instanceof BlockHitResult bhr) || hit.getType() != HitResult.Type.BLOCK) return "准星 256 格内没有方块";
                center = bhr.getBlockPos().relative(bhr.getDirection());
                targetName = center.toShortString();
            }
            default -> {
                center = op.blockPosition();
                targetName = op.getName().getString() + " 的位置";
            }
        }
        try {
            made = StrikeJob.create(world, center, s, op.getUUID(), hunt, targetName, RNG,
                    kind == TargetKind.CROSSHAIR ? op.blockPosition() : null, targetYaw);
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
        if (kind == TargetKind.PLAYER) made.targetPlayer = s.targetPlayer;
        made.army = army;
        made.also = also.stream().filter(a -> a != army && gateRoster.declares(a, StrikeSettings.Transport.GATE))
                .map(a -> (GateArmy) a).distinct().toList();
        job = made;
        GateBatches.Batch b = GateBatches.addManual(world.getServer(), made, op.getUUID(), slot);
        gateRoster.ensureTeam(world.getServer(), op, army);
        return "第 " + b.slot + " 批开门：" + targetName + "，" + shapeLabel(s.shape) + " " + s.gates + " 座 × " + s.layers + " 层";
    }

    public static String deploy(MinecraftServer server) {
        return deploy(server, null);
    }

    /** 地狱门出兵；squads 不为 null = 只送这些编队的待命兵（design/panel_rules.md 守则 5） */
    public static String deploy(MinecraftServer server, java.util.Set<Integer> squads) {
        return deploy(server, squads, job);
    }

    /** 从 gate 这一批出兵（这支军队的门见 jobOf） */
    public static String deploy(MinecraftServer server, java.util.Set<Integer> squads, StrikeJob gate) {
        return deploy(server, squads, gate, gate == null ? null : gate.army);
    }

    /** 从 gate 这一批为指定军队出兵（CMDR2 ①：附属军队也按所选编队筛） */
    public static String deploy(MinecraftServer server, java.util.Set<Integer> squads, StrikeJob gate, GateArmy forArmy) {
        if (gate == null) return "先开启地狱门";
        if (gate.opened == 0) return "地狱门尚未就绪";
        for (GateArmy army : gate.armies()) {
            String busy = DeployBusy.problem(army.faction());
            if (busy != null) return busy;
        }
        return gate.deploy(server, squads, forArmy);
    }

    /** 关这一批（没出完的兵留在待命，见 GateBatches.close） */
    public static String close(StrikeJob gate) {
        GateBatches.Batch b = GateBatches.of(gate);
        if (b != null) GateBatches.close(b);
        else gate.abort();
        return b != null ? "第 " + b.slot + " 批：已关门" : "已关门";
    }

    /** 这支军队的门全关（军队解散）：它是主军队的那几批关掉，一起出兵的那几批把它去掉 */
    public static void closeArmy(GateArmy army) {
        for (GateBatches.Batch b : GateBatches.all()) {
            if (b.job.army == army) {
                b.job.demolish = true;
                close(b.job);
            }
            else if (b.job.has(army)) b.job.also = b.job.also.stream().filter(a -> a != army).toList();
        }
    }

    /** 面板上显示的当前目标 */
    public static String status() {
        return job == null ? "空闲" : job.status() + " · 目标 " + job.targetName;
    }

    /** 按军队查询门状态（CMDR2 ③） */
    public static String status(GateArmy army) {
        StrikeJob j = army == null ? job : jobOf(army);
        return j == null ? "空闲" : j.status() + " · 目标 " + j.targetName;
    }

    /** 这一批门是否就绪且空闲可出兵（供 UxOps 演示按批次判断，CMDR2 ④） */
    public static boolean readyToDeploy(StrikeJob g) {
        return g != null && !g.send && g.opened > 0 && !g.finished && !g.closing;
    }

    public static String targetLabel(MinecraftServer server, StrikeSettings s) {
        return switch (s.kind) {
            case PLAYER -> {
                ServerPlayer t = s.targetPlayer == null ? null : server.getPlayerList().getPlayer(s.targetPlayer);
                yield t == null ? (s.targetName == null ? "玩家" : s.targetName) + "（离线）" : t.getName().getString();
            }
            case SELF -> "我的位置";
            case CROSSHAIR -> "准星方块";
            case ENTITY -> {
                net.minecraft.world.entity.Entity t = EntityLookup.find(server, s.targetEntity);
                yield t == null ? "（锁定的实体已不在）" : t.getName().getString();
            }
        };
    }

    static final int LOCK_GLOW_TICKS = 60;

    public static final double LOCK_RANGE = 256;

    public static String shapeLabel(int shape) {
        return switch (StrikeLayouts.SHAPES[shape]) {
            case "square" -> "方形";
            case "circle" -> "圆形";
            case "square2" -> "双层方形";
            case "circle2" -> "双层圆形";
            case "spiral" -> "螺旋";
            default -> "随机";
        };
    }

    /**
     * 让玩家用快捷栏里的长矛做一次真刺击（1.21.11 长矛刺击本来由客户端的专门动作触发，Carpet bot触发不了；
     * lunge 附魔的突进随刺击生效，靠物理推动，撞墙会停下）。供地图命令方块替换「瞬移冒充突刺」用。
     */
    public static String stab(ServerPlayer p) {
        var inv = p.getInventory();
        int slot = -1;
        if (p.getMainHandItem().get(DataComponents.PIERCING_WEAPON) != null) slot = inv.getSelectedSlot();
        for (int i = 0; i < 9 && slot < 0; i++) if (inv.getItem(i).get(DataComponents.PIERCING_WEAPON) != null) slot = i;
        if (slot < 0) return p.getName().getString() + " 快捷栏里没有长矛";
        BotInput.selectSlot(p, slot);
        BotInput.click(p);
        return null;
    }

    /** 停服前（STOPPING），RuntimeState 按登记顺序调（AG1128 R6 S-T1） */
    public static void runtimeStopping(MinecraftServer server, Runnable clearAutomation) {
        GateSave.stopping(server);
        GateBatches.closeAll();
        clearAutomation.run();
        GateWave.clear();
        SETTINGS.clear();
    }
}
