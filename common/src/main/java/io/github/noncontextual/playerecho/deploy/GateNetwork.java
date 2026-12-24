package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.brain.control.route.GateAccess;
import io.github.noncontextual.playerecho.brain.control.route.GateExitChoice;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.PortalFollow;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;
import it.unimi.dsi.fastutil.longs.LongSet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 全服门网（gate_network_1210 §12，GN1210-v2）：开着网络功能的门全服互通，不按阵营隔离；出口按进门的是谁定（GateAccess）：
 * 有 NETHER_GATE 的 Bot / Boss 按自己此刻的目标点、真人首领按个人目的地，用 GateExitChoice 的效用分散选；其余随机一扇。
 * 没有可达的门：不传送、不冒粒子，只给玩家物品栏上方一行提示
 */
public final class GateNetwork {
    /** 按目标点选时取离目标最近的几扇（§2 K） */
    static final int K = 8;
    /** 出口排队：这么多 tick 内从这扇门出去的人数 */
    static final int QUEUE_WINDOW = 200;
    static final int NOTICE_GAP = 40;
    private static final Rng RNG = GlobalRng.INSTANCE;
    private static final Map<StrikeJob, Map<Integer, ArrayDeque<Integer>>> EXITED = new IdentityHashMap<>();
    private static final Map<UUID, Integer> NOTICED = new HashMap<>();
    /** 兵把门当路线时的目标点（offers 时记下）：它进门时出口按这个点选 */
    private record Aim(Vec3 at, int tick) {}
    private static final Map<UUID, Aim> GOALS = new HashMap<>();
    /** 兵看得上的入口：这么远以内、最近的几扇 */
    static final double ENTRY_RANGE = 64;
    static final int ENTRIES = 4, PLAYER_WAIT = 80, GOAL_TTL = 200;
    /** 进门的是谁（boot 注入：军队有没有 NETHER_GATE、是不是真人首领；deploy 不直接依赖 army） */
    public static java.util.function.Function<Entity, GateAccess.Entrant> entrant = e -> GateAccess.Entrant.OTHER;
    /** 真人首领的个人目的地（boot 注入，存在 LeaderArmy.gateDest）；null = 没设 */
    public static java.util.function.Function<ServerPlayer, GateRoute> personal = p -> null;

    private GateNetwork() {}

    /** handled = 这是网络门（transition 为 null = 没有可达的门，不传送）；否则交回原版 */
    public record Decision(boolean handled, TeleportTransition transition) {
        static final Decision PASS = new Decision(false, null);
    }

    private record Ref(StrikeJob job, int gate) {}

    /** 按目标点选出口：at 目标点，world 目标所在世界（null = 不限），pool 候选门 */
    private record Wish(Vec3 at, net.minecraft.world.level.Level world, List<Ref> pool) {}

    public static Decision decide(ServerLevel world, Entity e, BlockPos pos) {
        Ref in = at(world, pos);
        if (in == null || !in.job.network) return Decision.PASS;
        int now = world.getServer().getTickCount();
        List<Ref> all = network(in);
        GateAccess.Entrant who = entrant.apply(e);
        Wish goal = all.isEmpty() ? null : wish(e, who, now, all);
        GateAccess.Outcome how = GateAccess.decide(true, all.size(), who, goal != null);
        if (how == GateAccess.Outcome.BLOCKED) return blocked(e, now);
        // 目标那一侧一扇都没有（目标在没有网络门的维度）时也退回随机
        Ref out = how == GateAccess.Outcome.GOAL ? byUtility(goal, now) : null;
        if (out == null) {
            // GATEVIEW1212（gate_network_1210.md §13）：随机只落在已有玩家视距里的出口
            List<Ref> seen = new ArrayList<>();
            for (Ref x : all) if (watched(x)) seen.add(x);
            if (seen.isEmpty()) return blocked(e, now);
            out = seen.get(GateAccess.random(seen.size(), RNG.nextDouble()));
        }
        Vec3 to = out.job.exitPos(out.gate);
        io.github.noncontextual.playerecho.brain.core.ModLog.LOG.info("[gate] {} {} {} -> {} ({} 格)", e.getName().getString(), how,
                pos.toShortString(), BlockPos.containing(to).toShortString(), Math.round(to.distanceTo(e.position())));
        EXITED.computeIfAbsent(out.job, k -> new HashMap<>()).computeIfAbsent(out.gate, k -> new ArrayDeque<>()).addLast(now);
        GateBatches.used(in.job, now, who);
        GateBatches.used(out.job, now, who);
        BlockPos entry = pos.immutable();
        var cells = in.job.portalCellsOf(in.gate);
        return new Decision(true, out.job.exitTransition(out.gate, e, arrived -> {
            // 首领穿门：跟随的兵从同一扇入口跟进去（PortalFollow 的随身门同一套），出口各自按效用选在首领附近；
            // 兵自己穿过也记一笔，出口落在旧入口半径内时不再被拉回去（12-10 审阅 #6）
            if (arrived instanceof ServerPlayer p) PortalFollow.crossedCompanion(p, world, entry, cells);
        }));
    }

    /** 这名进门者想去哪：有门技能的 Bot = 跟随的首领此刻位置或选路时记下的目标；真人首领 = 个人目的地；其余没有（随机） */
    private static Wish wish(Entity e, GateAccess.Entrant who, int now, List<Ref> all) {
        if (who == GateAccess.Entrant.GATE_BOT && e instanceof ServerPlayer p) {
            ServerPlayer lead = followTarget(p);
            if (lead != null) return new Wish(lead.position(), lead.level(), all);
            Aim g = GOALS.get(p.getUUID());
            return g != null && now - g.tick <= GOAL_TTL ? new Wish(g.at, p.level(), all) : null;
        }
        if (who != GateAccess.Entrant.LEADER || !(e instanceof ServerPlayer p)) return null;
        GateRoute r = personal.apply(p);
        if (r == null) return null;
        return switch (r.kind()) {
            case RANDOM -> null;
            case TRACK -> {
                Entity t = tracked(p.level().getServer(), r.track());
                yield t == null ? null : new Wish(t.position(), t.level(), all);
            }
            case GROUP -> {
                List<Ref> pool = new ArrayList<>();
                for (Ref x : all) {
                    GateBatches.Batch b = GateBatches.of(x.job);
                    if (b != null && !b.auto() && p.getUUID().equals(b.owner) && r.slots().contains(b.slot)) pool.add(x);
                }
                yield pool.isEmpty() ? null : new Wish(centre(pool), null, pool);
            }
        };
    }

    /** 按效用从目标那一侧的候选里选；目标世界里一扇都没有 = null（改随机） */
    private static Ref byUtility(Wish g, int now) {
        List<Ref> pool = new ArrayList<>();
        for (Ref x : g.pool) if (g.world == null || x.job.world == g.world) pool.add(x);
        if (pool.isEmpty()) return null;
        var t = new io.github.noncontextual.playerecho.brain.core.Vec3(g.at.x, g.at.y, g.at.z);
        List<GateExitChoice.Exit> cands = new ArrayList<>(pool.size());
        for (int i = 0; i < pool.size(); i++) cands.add(exit(i, pool.get(i), now));
        cands = GateExitChoice.nearest(GateExitChoice.grounded(cands, t), t, K);
        double[] eps = new double[cands.size()];
        for (int i = 0; i < eps.length; i++) eps[i] = RNG.nextDouble() * 2 - 1;
        var pick = GateExitChoice.choose(cands, t, GateExitChoice.Weights.DEFAULT, eps);
        return pick == null ? null : pool.get((int) pick.id());
    }

    private static GateExitChoice.Exit exit(int id, Ref x, int now) {
        Vec3 p = x.job.exitPos(x.gate);
        return new GateExitChoice.Exit(id, new io.github.noncontextual.playerecho.brain.core.Vec3(p.x, p.y, p.z), queue(x, now), 0);
    }

    /** 一个世界里此刻能进、能出的网络门：每 tick 查一次方块，这一 tick 里问的兵共用 */
    private record Open(int tick, List<Ref> entries, List<Ref> exits) {}

    private static final Map<ServerLevel, Open> OPEN = new java.util.WeakHashMap<>();

    private static Open open(ServerLevel world, int now) {
        Open known = OPEN.get(world);
        if (known != null && known.tick == now) return known;
        Open fresh = new Open(now, new ArrayList<>(), new ArrayList<>());
        for (GateBatches.Batch b : GateBatches.all()) {
            StrikeJob j = b.job;
            if (!j.network || j.finished || j.closingDown.closing || !io.github.noncontextual.playerecho.brain.mt.WorldScope.is(j.world, world.dimension())) continue;
            for (int i = 0; i < j.gateCount(); i++) {
                if (j.intact(i)) fresh.entries.add(new Ref(j, i));
                if (j.exitUsable(i) && loaded(j, i)) fresh.exits.add(new Ref(j, i));
            }
        }
        OPEN.put(world, fresh);
        return fresh;
    }

    /**
     * §12.1 #3：有门技能的兵（GateAccess.plans）够得着的入口门（全服任意军队的网络门），最近 ENTRIES 扇；预估出口 = 同维度里离 goal 最近（含高差惩罚、先剔过高浮空门）的另一扇。
     * 只在选路节拍上调（TravelIntent.decide），不按 tick。有传送冷却时一扇也传不了：站在门格里冷却每 tick 续满，得先走出门框
     */
    public static List<io.github.noncontextual.playerecho.brain.control.route.GateOffer> offers(ServerPlayer p, io.github.noncontextual.playerecho.brain.core.Vec3 goal) {
        if (goal == null || p.isOnPortalCooldown() || !GateAccess.plans(entrant.apply(p))) return List.of();
        int now = p.level().getServer().getTickCount();
        GOALS.put(p.getUUID(), new Aim(new Vec3(goal.x(), goal.y(), goal.z()), now));
        Open open = open(p.level(), now);
        List<Ref> entries = new ArrayList<>(), exits = open.exits;
        for (Ref x : open.entries) if (x.job.exitPos(x.gate).distanceTo(p.position()) <= ENTRY_RANGE) entries.add(x);
        if (entries.isEmpty() || exits.isEmpty()) return List.of();
        entries.sort(java.util.Comparator.comparingDouble(x -> x.job.exitPos(x.gate).distanceToSqr(p.position())));
        List<GateExitChoice.Exit> ranked = new ArrayList<>(exits.size());
        for (int i = 0; i < exits.size(); i++) ranked.add(exit(i, exits.get(i), now));
        ranked = new ArrayList<>(GateExitChoice.grounded(ranked, goal));
        ranked.sort(java.util.Comparator.comparingDouble(x -> GateExitChoice.reach(x.at(), goal, GateExitChoice.Weights.DEFAULT)));
        List<io.github.noncontextual.playerecho.brain.control.route.GateOffer> out = new ArrayList<>();
        // 先看这扇入口有没有能用的出口，再数够 ENTRIES 扇（12-10 审阅 #9）
        for (Ref in : entries) {
            if (out.size() >= ENTRIES) break;
            Ref best = null;
            for (GateExitChoice.Exit x : ranked) {
                Ref r = exits.get((int) x.id());
                if (r.job != in.job || r.gate != in.gate) { best = r; break; }
            }
            if (best == null) continue;
            LongSet cells = in.job.portalCellsOf(in.gate);
            long low = cells.longIterator().nextLong();
            for (long c : cells) if (BlockPos.of(c).getY() < BlockPos.of(low).getY()) low = c;
            BlockPos lp = BlockPos.of(low);
            Vec3 ex = best.job.exitPos(best.gate);
            out.add(new io.github.noncontextual.playerecho.brain.control.route.GateOffer(((long) System.identityHashCode(in.job) << 8) | in.gate,
                    new io.github.noncontextual.playerecho.brain.core.Vec3(lp.getX() + 0.5, lp.getY(), lp.getZ() + 0.5),
                    new io.github.noncontextual.playerecho.brain.core.Vec3(ex.x, ex.y, ex.z), PLAYER_WAIT + 10 * queue(best, now), cells.toLongArray()));
        }
        return out;
    }

    /** TRACK 的目标：在线玩家名，或实体 UUID（任一维度）；找不到为 null */
    private static final java.util.regex.Pattern UUID_TEXT = java.util.regex.Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    static net.minecraft.world.entity.Entity tracked(net.minecraft.server.MinecraftServer server, String who) {
        ServerPlayer p = server.getPlayerList().getPlayerByName(who);
        if (p != null || !UUID_TEXT.matcher(who).matches()) return p;
        UUID id = UUID.fromString(who);
        for (net.minecraft.server.level.ServerLevel w : server.getAllLevels()) {
            var e = w.getEntity(id);
            if (e != null && e.isAlive()) return e;
        }
        return null;
    }

    /** 全服开着网络功能、没在拆的批次里完好、能站、出口区块已加载的门，除入口本身（§12.1 #1、#5） */
    private static List<Ref> network(Ref in) {
        List<Ref> out = new ArrayList<>();
        for (GateBatches.Batch b : GateBatches.all()) {
            if (!b.job.network || b.job.finished || b.job.closingDown.closing) continue;
            for (int i = 0; i < b.job.gateCount(); i++)
                if (!(b.job == in.job && i == in.gate) && b.job.exitUsable(i) && loaded(b.job, i)) out.add(new Ref(b.job, i));
        }
        return out;
    }

    /** 出口所在区块已加载（12-10 审阅 #8：未加载的出口不算可达，不为一次选门同步加载区块） */
    private static boolean loaded(StrikeJob job, int gate) {
        Vec3 at = job.exitPos(gate);
        return job.world.hasChunk(net.minecraft.util.Mth.floor(at.x) >> 4, net.minecraft.util.Mth.floor(at.z) >> 4);
    }

    /** GATEVIEW1212：出口区块在某名在线玩家（含 Bot）的视距里 */
    private static boolean watched(Ref x) {
        Vec3 at = x.job.exitPos(x.gate);
        var cp = new net.minecraft.world.level.ChunkPos(net.minecraft.util.Mth.floor(at.x) >> 4, net.minecraft.util.Mth.floor(at.z) >> 4);
        return !x.job.world.getChunkSource().chunkMap.getPlayers(cp, false).isEmpty();
    }

    /** 这一格是接入门网的门（进去由 decide 定出口）；关了网络功能或正在关的门按原版走 */
    public static boolean routes(ServerLevel world, BlockPos pos) {
        Ref in = at(world, pos);
        return in != null && in.job.network;
    }

    private static Ref at(ServerLevel world, BlockPos pos) {
        for (GateBatches.Batch b : GateBatches.all()) {
            int i = b.job.gateAt(world, pos);
            if (i >= 0) return new Ref(b.job, i);
        }
        return null;
    }

    private static double queue(Ref x, int now) {
        var m = EXITED.get(x.job);
        ArrayDeque<Integer> q = m == null ? null : m.get(x.gate);
        if (q == null) return 0;
        while (!q.isEmpty() && now - q.peekFirst() > QUEUE_WINDOW) q.pollFirst();
        return q.size();
    }

    /** 跟着首领的兵：出口目标点 = 首领此刻的位置（gate_network_1210 §3） */
    private static ServerPlayer followTarget(ServerPlayer p) {
        BotUnit u = BotUnit.directory.player(p);
        if (u == null || u.view.anchor() != OrderView.Anchor.LEADER) return null;
        UUID lead = BotUnit.directory.leader(u);
        return lead == null ? null : p.level().getServer().getPlayerList().getPlayer(lead);
    }

    private static Vec3 centre(List<Ref> exits) {
        double x = 0, y = 0, z = 0;
        for (Ref r : exits) {
            Vec3 p = r.job.exitPos(r.gate);
            x += p.x; y += p.y; z += p.z;
        }
        return new Vec3(x / exits.size(), y / exits.size(), z / exits.size());
    }

    private static Decision blocked(Entity e, int now) {
        if (e instanceof ServerPlayer p) {
            // 12-10 审阅 #7：原版已给了传送冷却，站在门里每 tick 续上、永远不再试；玩家改为重新等满原版时长再判一次（期间门修好 / 去向变了就能走）
            p.setPortalCooldown(0);
            p.portalProcess = null;
            Integer last = NOTICED.get(p.getUUID());
            if (last == null || now - last >= NOTICE_GAP) {
                NOTICED.put(p.getUUID(), now);
                p.displayClientMessage(Component.literal("没有可达的门"), true);
            }
        }
        return new Decision(true, null);
    }

    public static void clear() {
        GOALS.clear();
        EXITED.clear();
        OPEN.clear();
        NOTICED.clear();
    }

    /** 门关掉时清它的排队记录 */
    static void forget(StrikeJob job) {
        EXITED.remove(job);
    }
}
