package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 从门里送 Bot 出来：挑谁、间隔、走开 */
public final class GateDeploy {
    private final StrikeJob job;

    GateDeploy(StrikeJob job) {
        this.job = job;
    }

    /** squads = 本轮送哪些编队（null = 全部）；只在开新一轮时定下，暂停后继续沿用 */
    public String deploy(MinecraftServer server, java.util.Set<Integer> squads) {
        return deploy(server, squads, job.army);
    }

    public String deploy(MinecraftServer server, java.util.Set<Integer> squads, GateArmy forArmy) {
        if (job.closingDown.closing) return "这一批正在关门";
        if (job.all && !job.gates.isEmpty() && job.intactCount() == 0) return TntBombard.ALL_DESTROYED;
        if (job.roundDone || job.battle < 0) {
            java.util.Set<Integer> copy = squads == null ? null : java.util.Set.copyOf(squads);
            if (forArmy == null || forArmy == job.army) {
                job.squads = copy;
                job.squadMap.clear();
            } else {
                job.squadMap.put(forArmy, copy);
            }
            int n = StrikeJob.deployableCount(server, job);
            if (n == 0 && copy != null) return "所选编队没有待命 Bot";
            if (n == 0) return "没有待命单位：先点「生成」，或给队友加 ns.deploy 标签";
            if (job.roundDone) {
                // 同一圈门再来一轮
                job.roundDone = false;
                job.battle = -1;
            }
            job.requested = n;
            job.spawned = 0;
            StrikeSettings s = job.owner == null ? null : NullStrike.peekSettings(job.owner, job.army.faction());
            if (s == null) s = job.startSettings;
            // 节拍按这支军队的门能用的取（下界王国固定成对，design/army_model.md S6.1）
            job.plan = DeployPlan.of(s, n, job.gates.size()).with(s.cadence(job.army.gateRules()));
            job.gateDef = job.army.gateRules();
            job.pairOut = new UUID[0][];
            job.pairAt = new int[0];
        } else if (squads != null && !java.util.Set.copyOf(squads).equals(job.squads)) {
            return "这一轮还没送完，编队不能改；继续出兵不写编队，或等这一轮送完";
        }
        job.mode = StrikeJob.Mode.ARMY;
        job.send = true;
        job.say(server, "出兵：" + job.requested + " 名" + (job.all ? "" : "（门全开后开始）"),
                ChatFormatting.LIGHT_PURPLE);
        return null;
    }

    public void hold(MinecraftServer server) {
        job.send = false;
        job.say(server, "已暂停出兵，门仍开着", ChatFormatting.GRAY);
    }

    /**
     * 按本轮出兵方式送这一 tick 的兵，返回本轮是否结束。落脚点不安全的门这一 tick 跳过。
     * 分批式：普通波每座门送 plan.wave 名（指挥官和重锤手留到指挥官波），波数按本轮人数定（DeployPlan.waves）；指挥官波先送指挥官和重锤手，
     * 再把剩下的全部送完（只剩本轮开始后上线的和被跳过的门少送的），顺延到安全的门。
     * 单波：每座门送 1 名，指挥官和重锤手排最前；没有可送的、也没有等上线的待命兵就结束（等上线的不算送完）。
     * 成对（作者 11-15）：每座门一次送 2 名、门的两列各一名，顺序同单波；上一对都走开了（DeployPlan.pairDue）才送下一对；结束条件同单波。
     * 第二列的落脚点不安全的门这一次只送 1 名（不因为半边门口不能站就整座门不出兵）
     */
    boolean deployTick(MinecraftServer server) {
        int g = job.gates.size();
        // 门全被破坏：这一轮到此为止（design/tnt_minecart.md §4.3）
        if (job.intactCount() == 0) {
            job.say(server, TntBombard.ALL_DESTROYED, ChatFormatting.RED);
            return true;
        }
        if (job.plan.pairs()) {
            if (job.pairAt.length < g) {
                int had = job.pairAt.length;
                job.pairOut = java.util.Arrays.copyOf(job.pairOut, g);
                job.pairAt = java.util.Arrays.copyOf(job.pairAt, g);
                java.util.Arrays.fill(job.pairAt, had, g, Integer.MIN_VALUE / 2);
            }
            boolean empty = false;
            for (int gi = 0; gi < g && !empty; gi++) {
                StrikeJob.Gate gate = job.gates.get(gi);
                if (!job.intact(gi) || !job.safe(gate.spawn()) || !pairDue(server, gi)) continue;
                UUID[] out = new UUID[2];
                int n = job.safe(StrikeJob.column(gate.spawn(), gate.face(), 1)) ? 2 : 1;
                for (int col = 0; col < n; col++) {
                    Entity e = sendAt(server, gate, true, StrikeJob.column(gate, col), StrikeJob.column(gate.spawn(), gate.face(), col), col);
                    if (e == null) {
                        empty = true;
                        break;
                    }
                    out[col] = e.getUUID();
                }
                if (out[0] != null) {
                    job.pairOut[gi] = out;
                    job.pairAt[gi] = job.battle;
                }
            }
            return empty && stagedPending() == 0;
        }
        if (job.plan.surge()) {
            boolean empty = false;
            for (int gi = 0; gi < g; gi++) {
                StrikeJob.Gate gate = job.gates.get(gi);
                if (job.intact(gi) && job.safe(gate.spawn()) && !sendOne(server, gate, true)) {
                    empty = true;
                    break;
                }
            }
            return empty && stagedPending() == 0;
        }
        int per = job.plan.perGate(job.battle);
        if (per > 0) {
            for (int gi = 0; gi < g; gi++) {
                StrikeJob.Gate gate = job.gates.get(gi);
                if (!job.intact(gi) || !job.safe(gate.spawn())) continue;
                for (int i = 0; i < per; i++) if (!sendOne(server, gate, false)) break;
            }
        } else if (job.battle == job.plan.commandTick()) {
            int unsafe = 0;
            for (int gi = 0; unsafe < g; gi++) {
                StrikeJob.Gate gate = job.gates.get(gi % g);
                if (!job.intact(gi % g) || !job.safe(gate.spawn())) {
                    unsafe++;
                    continue;
                }
                unsafe = 0;
                if (!sendOne(server, gate, true)) break;
            }
        }
        return job.plan.batchOver(job.battle);
    }

    /** 这座门的上一对都走开了、隔够了（DeployPlan.pairDue）。按记下的 UUID 查人，不扫实体：出兵中每 tick 每座门至多 2 次查表 */
    boolean pairDue(MinecraftServer server, int gi) {
        int since = job.battle - job.pairAt[gi];
        boolean cleared = true;
        if (job.pairOut[gi] != null && since < job.gateDef.pairWait()) {
            Vec3 at = job.gates.get(gi).portal();
            for (UUID id : job.pairOut[gi]) {
                ServerPlayer q = id == null ? null : server.getPlayerList().getPlayer(id);
                if (q == null || !WorldScope.same(q, job.world) || !q.isAlive()) continue;
                double dx = q.getX() - at.x, dz = q.getZ() - at.z;
                if (dx * dx + dz * dz < DeployPlan.PAIR_CLEAR * DeployPlan.PAIR_CLEAR) cleared = false;
            }
        }
        return DeployPlan.pairDue(since, cleared, job.gateDef.pairGap(), job.gateDef.pairWait());
    }

    /**
     * 成对出门后先走到哪（作者 11-15「如果是安全地形就往前走两格」）：这一列门前第 1 … step 格都安全才有，否则 null（留在门口照旧）。
     * 安全 = 脚下那格顶面完整且不是岩浆块、两格高的身位没有碰撞也没有流体和火、与出兵点同一高度（低一格就算台边）。
     * 每名兵出门那一刻查一次，3 × step 次方块读取
     */
    Vec3 stepPoint(StrikeJob.Gate gate, int col, int step) {
        if (step <= 0) return null;
        Direction d = StrikeJob.toStand(gate.face());
        BlockPos base = StrikeJob.frameOrigin(gate.stand(), gate.face()).relative(StrikeJob.axis(gate.face()), col == 0 ? 0 : -1);
        base = new BlockPos(base.getX(), gate.spawn().getY(), base.getZ());
        for (int k = 1; k <= step; k++) if (!walkable(base.relative(d, k))) return null;
        return Vec3.atBottomCenterOf(base.relative(d, step));
    }

    boolean walkable(BlockPos feet) {
        BlockState floor = job.world.getBlockState(feet.below());
        if (!floor.isFaceSturdy(job.world, feet.below(), Direction.UP) || floor.is(Blocks.MAGMA_BLOCK)) return false;
        for (BlockPos b : new BlockPos[]{feet, feet.above()}) {
            BlockState s = job.world.getBlockState(b);
            if (!s.getCollisionShape(job.world, b).isEmpty() || !s.getFluidState().isEmpty() || s.is(net.minecraft.tags.BlockTags.FIRE)) return false;
        }
        return true;
    }

    int stagedPending() {
        int n = 0;
        for (GateArmy a : job.armies()) n += a.stagedPending(job.squadsOf(a));
        return n;
    }

    boolean eligible(ServerPlayer p) {
        for (GateArmy a : job.armies()) if (eligible(p, a, job.squadsOf(a))) return true;
        return false;
    }

    /** 带标签、没被别的投送占用的玩家；squads 不为 null 时还要是这些编队的 NULL 兵 */
    public static boolean eligible(ServerPlayer p, GateArmy army, java.util.Set<Integer> squads) {
        String name = p.getName().getString();
        var unit = NullStrike.gateRoster.unit(p);
        if (unit != null && !NullStrike.gateRoster.canDeploy(unit, army)) return false;
        if (!p.getTags().contains(StrikeJob.DEPLOY_TAG) || DeploymentReservations.reserved(name.toLowerCase(java.util.Locale.ROOT))
                || io.github.noncontextual.playerecho.kits.EquipmentEscrow.held(p)) return false;
        return squads == null || unit != null && NullStrike.gateRoster.inSquads(unit, name, squads);
    }

    Entity next(MinecraftServer server, boolean commanderWave) {
        List<ServerPlayer> players = new ArrayList<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) if (eligible(p)) players.add(p);
        if (commanderWave) {
            for (ServerPlayer p : players) if (StrikeJob.commanderClass(p)) return p;
        }
        for (ServerPlayer p : players) if (!StrikeJob.isSoldier(p)) return p;
        for (ServerPlayer p : players) if (StrikeJob.isSoldier(p) && !StrikeJob.commanderClass(p)) return p;
        if (job.squads != null) return null;
        for (ServerLevel w : server.getAllLevels()) {
            for (Entity c : w.getAllEntities()) {
                if (!(c instanceof ServerPlayer) && c.getTags().contains(StrikeJob.DEPLOY_TAG)) return c;
            }
        }
        return null;
    }

    /**
     * 送出一个：NULL 和重锤手传送进传送门内框，恢复行动后自己走出来；玩家和生物落在门前
     * （生物进了传送门内框会被立刻传去下界）。先摘标签，失败挂回。返回是否还有东西可送。
     */
    boolean sendOne(MinecraftServer server, StrikeJob.Gate gate, boolean commanderWave) {
        return sendAt(server, gate, commanderWave, gate.portal(), gate.spawn(), -1) != null;
    }

    /**
     * 送出一个到这座门的 portal（兵）/ spawn（玩家和生物）；返回送出的对象（传送失败、标签挂回的也返回它），没有可送的为 null。
     * col ≥ 0 = 成对节拍的第几列：兵出门后前方安全就先走到 stepPoint（LeaderArmy.stepOut），再听编队命令
     */
    Entity sendAt(MinecraftServer server, StrikeJob.Gate gate, boolean commanderWave, Vec3 portal, BlockPos spawn, int col) {
        Entity e = next(server, commanderWave);
        if (e == null) return null;
        e.removeTag(StrikeJob.DEPLOY_TAG);
        float yaw = StrikeJob.yawFor(gate.face());
        boolean ok;
        if (e instanceof ServerPlayer p && StrikeJob.isSoldier(p)) {
            String name = p.getName().getString();
            ok = NullStrike.gateRoster.release(server, name, job.world, portal, yaw, job.hunt);
            BotUnit u = ok && col >= 0 ? NullStrike.gateRoster.unit(p) : null;
            Vec3 to = u == null || u.standalone() ? null : stepPoint(gate, col, job.gateDef.pairStep());
            if (to != null) u.gateStep = new UnitOrders.GateStep(new UnitOrders.Pt(WorldScope.id(job.world), to.x, to.y, to.z, yaw),
                    server.getTickCount() + UnitOrders.GateStep.TICKS);
        } else {
            Vec3 pos = Vec3.atBottomCenterOf(spawn);
            ok = e.teleportTo(job.world, pos.x, pos.y, pos.z, Set.of(), e instanceof ServerPlayer ? yaw : e.getYRot(), e.getXRot(), false);
        }
        if (ok) job.spawned++;
        else e.addTag(StrikeJob.DEPLOY_TAG);
        return e;
    }
}
