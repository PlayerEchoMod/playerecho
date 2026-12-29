package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * 跟首领过门（AC-PORTAL-1，作者 10-30「做，跟过门」；第 2 期 AC-PORTAL-3，design/portal_follow_2.md）。首领离开本维度时，上一 tick 碰着（或最后位置 2 格内）的原版下界门 / 末地门 / 末地折跃门记成一次出门；
 * 同维度折跃门由原版传送完成回调登记。当时在跟随、离门不远的兵按每兵出发延迟走进同一扇门，门格只对这一段路放开。接入门网的军队门不算（出口由 GateNetwork 定），军队开的普通地狱门算。
 * 出门记录一直有效到首领再换维度（或下线）；兵离门超过 portalFollow.radius 就放弃这一段。
 */
public final class PortalFollow {
    /** 首领的一次出门：起点维度、整扇门的方块、首领进的那一格、是不是末地门、出门 tick；出发 tick 已被占用的集合（兵两两不同 tick 出发） */
    public record Exit(ResourceKey<Level> from, LongSet blocks, BlockPos at, boolean end, boolean gateway, boolean companion,
                       long tick, Set<Long> taken) {
        // GATEFOLLOW1228
        public Entry entry(boolean leaderHere, Exit crossed) {
            if ((gateway || companion) && crossed != null && crossed.tick >= tick && crossed.from == from
                    && (companion && crossed.companion || blocks.contains(crossed.at.asLong()))) return Entry.DONE;
            return companion && leaderHere ? Entry.TRAVEL : Entry.FOLLOW;
        }
    }

    public enum Entry { FOLLOW, TRAVEL, DONE }

    public record Departure(Exit exit, long earliest) {
        public boolean start(long tick) {
            return tick >= earliest && exit.taken().add(tick);
        }
    }

    /** 一名兵对一次出门的安排：分到的门格；active = 最近一次正在走这一段的 tick */
    static final class Leg {
        final Exit exit;
        final long departAt;
        final BlockPos cell;
        long active = Long.MIN_VALUE / 2;

        Leg(Exit exit, long departAt, BlockPos cell) {
            this.exit = exit;
            this.departAt = departAt;
            this.cell = cell;
        }
    }

    static final int SCAN = 2, MAX_BLOCKS = 64;
    /** 分门格时每名已分到这一格的兵折成几格路（portal_follow_2 §3.2，AI 助手代定：3 × 3 末地门 30 名兵时各入口格人数差 ≤ 约 2） */
    static final double SPREAD = 2;
    private static final Map<UUID, Exit> EXITS = new HashMap<>();
    static final Map<UUID, Leg> LEGS = new HashMap<>();
    private static final Map<UUID, ResourceKey<Level>> lastWorld = new HashMap<>();
    private static final Map<UUID, BlockPos> lastPortal = new HashMap<>();
    private static final Map<UUID, Vec3> lastPos = new HashMap<>();
    /** Own successful accidental crossings are independent of the leader's forward Exit. */
    public record ReturnKey(UUID leader, String life, ResourceKey<Level> from, ResourceKey<Level> to) {
        public boolean matches(UUID actualLeader, String currentLife, ResourceKey<Level> current, ResourceKey<Level> leaderWorld) {
            return leader.equals(actualLeader) && life.equals(currentLife) && current == to && leaderWorld == from;
        }
    }

    static final class ReturnGate {
        final Exit exit;
        final List<AABB> shape;
        long checked = Long.MIN_VALUE;
        boolean valid = true;

        ReturnGate(Exit exit, boolean alongX) {
            this.exit = exit;
            shape = new ArrayList<>();
            for (long k : exit.blocks()) {
                BlockPos p = BlockPos.of(k);
                shape.add(alongX ? new AABB(p.getX(), p.getY(), p.getZ() + 0.375, p.getX() + 1, p.getY() + 1, p.getZ() + 0.625)
                        : new AABB(p.getX() + 0.375, p.getY(), p.getZ(), p.getX() + 0.625, p.getY() + 1, p.getZ() + 1));
            }
        }

        boolean contains(ServerPlayer p) {
            return shape.stream().anyMatch(b -> b.intersects(p.getBoundingBox()));
        }

        boolean valid(ServerLevel world) {
            if (checked != now) {
                checked = now;
                valid = world.hasChunkAt(exit.at()) && world.getBlockState(exit.at()).getBlock() instanceof NetherPortalBlock
                        && !networkGate.test(world, exit.at());
            }
            return valid;
        }
    }

    static final class ReturnTrip {
        final UUID unit;
        final ReturnKey key;
        final Vec3 arrival;
        final Object movementTask;
        ReturnGate gate;
        Leg leg;
        boolean leftGate;

        ReturnTrip(UUID unit, ReturnKey key, Vec3 arrival, Object movementTask) {
            this.unit = unit;
            this.key = key;
            this.arrival = arrival;
            this.movementTask = movementTask;
        }
    }

    private record GateCell(ResourceKey<Level> world, long pos) {}
    static final Map<UUID, ReturnTrip> RETURNS = new HashMap<>();
    static final ArrayDeque<ReturnTrip> ARRIVALS = new ArrayDeque<>();
    private static final Map<GateCell, ReturnGate> RETURN_GATES = new HashMap<>();
    /** Optional test/debug collector; ordinary play never logs return lifecycle events. */
    public static java.util.function.Consumer<String> returnTrace;

    private static void traceReturn(UUID id, String event) {
        if (returnTrace != null) returnTrace.accept("bot=" + id + " tick=" + now + " " + event);
    }

    private static long now;

    /** 接入门网的军队门（boot 注入）：出口由 GateNetwork 定，不当原版门记；军队开的「普通地狱门」走原版去下界，照原版门跟 */
    public static java.util.function.BiPredicate<ServerLevel, BlockPos> networkGate = (w, p) -> false;

    private PortalFollow() {}

    public static void register() {
        Hooks.TICK_END.register(PortalFollow::tick);
        io.github.noncontextual.playerecho.brain.mech.McBlockGrid.portalOk = PortalFollow::allowed;
    }

    public static void clear() {
        RIDES.clear();
        EXITS.clear();
        LEGS.clear();
        lastWorld.clear();
        lastPortal.clear();
        lastPos.clear();
        RETURNS.clear();
        ARRIVALS.clear();
        RETURN_GATES.clear();
        returnTrace = null;
    }

    /** 每 tick 看所有玩家（首领与 NULL 兵；兵的出门记录给跟随第 N 队用，leader_commands §4.1）：换了维度、上一 tick 在门边，就记一次出门 */
    static void tick(MinecraftServer server) {
        now = server.getTickCount();
        Set<UUID> online = new HashSet<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            UUID id = p.getUUID();
            online.add(id);
            ResourceKey<Level> w = p.level().dimension();
            ResourceKey<Level> was = lastWorld.put(id, w);
            if (was != null && was != w) {
                // 再换一次维度，上一次出门就过期了（含 /tp 回来、没走门）：先清掉它和跟着它的安排，免得兵还朝旧门走
                clearExit(id);
                ServerLevel from = server.getLevel(was);
                BlockPos at = lastPortal.get(id);
                if (at == null && from != null && lastPos.get(id) != null) at = near(from, lastPos.get(id));
                if (from != null && at != null) recordExit(id, from, at, now);
            }
            lastPortal.put(id, touching(p));
            lastPos.put(id, p.position());
        }
        // 不再按固定时长作废（portal_follow_2 §3.1：60 秒内排不进门的兵就再也不跟）；首领下线才清
        EXITS.keySet().retainAll(online);
        Set<Exit> live = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        live.addAll(EXITS.values());
        LEGS.values().removeIf(l -> !live.contains(l.exit));
        RETURNS.values().removeIf(r -> {
            ServerPlayer p = server.getPlayerList().getPlayer(r.unit);
            BotUnit unit = p == null ? null : BotUnit.directory.player(p);
            String reason = unit == null ? "unit absent" : !r.key.life().equals(unit.incarnation) ? "body changed"
                    : !WorldScope.is(p, r.key.to()) ? "world changed"
                    : unit.view.anchor() != io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER ? "anchor=" + unit.view.anchor()
                    : unit.movementTask(p) != r.movementTask ? "movement task changed"
                    : !r.key.leader().equals(unit.calloutAnswer.masterId()) ? "master=" + unit.calloutAnswer.masterId()
                    : unit.command.held() ? "held" : unit.command.hunt() != null ? "hunt" : EquipmentEscrow.held(p) ? "escrow" : null;
            if (reason != null) traceReturn(r.unit, "cleanup " + reason);
            return reason != null;
        });
        // Discovery is event-driven and globally bounded, even when an army crosses together.
        for (int budget = 0; budget < 2 && !ARRIVALS.isEmpty(); budget++) {
            ReturnTrip r = ARRIVALS.removeFirst();
            if (RETURNS.get(r.unit) != r) continue;
            ServerLevel world = server.getLevel(r.key.to());
            BlockPos at = world == null ? null : nearNether(world, r.arrival);
            if (at == null) { RETURNS.remove(r.unit, r); traceReturn(r.unit, "arrival: no loaded Nether gate"); continue; }
            GateCell cell = new GateCell(r.key.to(), at.asLong());
            ReturnGate gate = RETURN_GATES.get(cell);
            if (gate == null || !gate.valid(world)) {
                LongSet blocks = connected(world, at);
                Exit exit = new Exit(r.key.to(), blocks, at, false, false, false, now, new HashSet<>());
                gate = new ReturnGate(exit, world.getBlockState(at).getValue(NetherPortalBlock.AXIS) == net.minecraft.core.Direction.Axis.X);
                for (long k : blocks) RETURN_GATES.put(new GateCell(r.key.to(), k), gate);
            }
            r.gate = gate;
            traceReturn(r.unit, "arrival gate=" + at + " key=" + r.key);
        }
        Set<ReturnGate> used = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (ReturnTrip r : RETURNS.values()) if (r.gate != null) used.add(r.gate);
        RETURN_GATES.values().removeIf(g -> !used.contains(g));
    }

    /** A request is not a crossing: only the native post-transition callback may create a return receipt. */
    public static TeleportTransition trackNether(ServerLevel from, Entity entity, BlockPos entry, TeleportTransition target) {
        if (!(entity instanceof ServerPlayer p) || target == null || !(from.getBlockState(entry).getBlock() instanceof NetherPortalBlock)
                || networkGate.test(from, entry)) return target;
        var origin = from.dimension();
        var destination = target.newLevel().dimension();
        if (!(origin == Level.OVERWORLD && destination == Level.NETHER || origin == Level.NETHER && destination == Level.OVERWORLD)) return target;
        BotUnit unit = BotUnit.directory.player(p);
        if (unit == null) { traceReturn(p.getUUID(), "native request: no registered unit"); return target; }
        UUID id = p.getUUID(), leader = unit.view.anchor() == io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER ? unit.portalLead() : null;
        ServerPlayer master = leader == null ? null : from.getServer().getPlayerList().getPlayer(leader);
        String life = unit.incarnation;
        Object movementTask = unit.movementTask(p);
        boolean stayed = master != null && WorldScope.same(master, from);
        traceReturn(id, "native request " + origin.identifier() + "->" + destination.identifier() + " leader=" + leader + " stayed=" + stayed + " life=" + life + " movementTask=" + movementTask);
        return new TeleportTransition(target.newLevel(), target.position(), target.deltaMovement(), target.yRot(), target.xRot(),
                target.missingRespawnBlock(), ((io.github.noncontextual.playerecho.mixin.TeleportTargetAccessor) (Object) target).playerecho$asPassengerFlag(), target.relatives(), target.postTeleportTransition().then(arrived -> {
                    if (!(arrived instanceof ServerPlayer actual) || !actual.getUUID().equals(id) || !WorldScope.same(actual, target.newLevel())) return;
                    BotUnit current = BotUnit.directory.player(actual);
                    if (current == null || !life.equals(current.incarnation)) return;
                    traceReturn(id, "native success " + origin.identifier() + "->" + destination.identifier() + " leader=" + leader + " stayed=" + stayed + " life=" + life + " movementTask=" + movementTask);
                    openReturn(id, leader, stayed, life, origin, destination, actual.position(), movementTask);
                }));
    }

    private static void openReturn(UUID id, UUID leader, boolean stayed, String life, ResourceKey<Level> origin, ResourceKey<Level> destination, Vec3 gateNear, Object movementTask) {
        RETURNS.remove(id);
        if (!stayed) return;
        ReturnTrip trip = new ReturnTrip(id, new ReturnKey(leader, life, origin, destination), gateNear, movementTask);
        RETURNS.put(id, trip);
        ARRIVALS.addLast(trip);
    }

    /**
     * BF1129 #1：珍珠穿下界门、落地把扔的人传过去（人没走门，trackNether 看不到）——开同一张回程单，找门按珍珠在新维度出门的位置 exit。
     * 在原版传送成功之后调；from = 传送前扔的人所在维度
     */
    public static void pearlCrossed(ServerPlayer p, ResourceKey<Level> from, Vec3 exit) {
        var to = p.level().dimension();
        if (exit == null || !(from == Level.OVERWORLD && to == Level.NETHER || from == Level.NETHER && to == Level.OVERWORLD)) return;
        BotUnit unit = BotUnit.directory.player(p);
        if (unit == null) return;
        UUID id = p.getUUID(), leader = unit.view.anchor() == io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER ? unit.portalLead() : null;
        ServerPlayer master = leader == null ? null : p.level().getServer().getPlayerList().getPlayer(leader);
        boolean stayed = master != null && WorldScope.is(master, from);
        traceReturn(id, "pearl crossing " + from.identifier() + "->" + to.identifier() + " leader=" + leader + " stayed=" + stayed + " exit=" + exit);
        openReturn(id, leader, stayed, unit.incarnation, from, to, exit, unit.movementTask(p));
    }

    private static BlockPos nearNether(ServerLevel world, Vec3 arrival) {
        BlockPos center = BlockPos.containing(arrival), best = null;
        double distance = Double.POSITIVE_INFINITY;
        for (BlockPos p : BlockPos.betweenClosed(center.offset(-SCAN, -SCAN, -SCAN), center.offset(SCAN, SCAN, SCAN))) {
            if (!world.hasChunkAt(p) || !(world.getBlockState(p).getBlock() instanceof NetherPortalBlock) || networkGate.test(world, p)) continue;
            double d = Vec3.atCenterOf(p).distanceToSqr(arrival);
            if (d < distance) { distance = d; best = p.immutable(); }
        }
        return best;
    }

    /** 保留原版折跃动作，传送成功后才记入同维度入口。 */
    public static TeleportTransition trackGateway(ServerLevel from, BlockPos at, TeleportTransition target) {
        if (target == null || target.newLevel() != from) return target;
        BlockPos entry = at.immutable();
        // 折跃门给玩家构造的是普通 TeleportTarget，不带重生点或乘客标记。
        return new TeleportTransition(target.newLevel(), target.position(), target.deltaMovement(), target.yRot(), target.xRot(),
                target.relatives(), target.postTeleportTransition().then(entity -> {
                    if (entity instanceof ServerPlayer player) {
                        UUID id = player.getUUID();
                        clearExit(id);
                        LEGS.remove(id);
                        recordExit(id, from, entry, from.getServer().getTickCount());
                    }
                }));
    }

    private static void clearExit(UUID id) {
        Exit old = EXITS.remove(id);
        if (old != null) LEGS.values().removeIf(l -> l.exit == old);
    }

    public static void crossedCompanion(ServerPlayer p, ServerLevel from, BlockPos at, LongSet cells) {
        UUID id = p.getUUID();
        clearExit(id);
        LEGS.remove(id);
        RETURNS.remove(id);
        lastWorld.put(id, p.level().dimension());
        EXITS.put(id, new Exit(from.dimension(), cells, at.immutable(), false, false, true,
                from.getServer().getTickCount(), new HashSet<>()));
    }

    private static boolean companionFollower(ServerPlayer p, UUID leader) {
        BotUnit unit = BotUnit.directory.player(p);
        if (unit == null || unit.command.held() || unit.command.hunt() != null || EquipmentEscrow.held(p)
                || unit.view.anchor() != OrderView.Anchor.LEADER || !leader.equals(unit.calloutAnswer.masterId())
                || !leader.equals(BotUnit.directory.leader(unit))) return false;
        var heard = unit.orderHeard;
        return heard != null && heard.temp() == null && UnitOrders.FOLLOW.equals(heard.order().type());
    }

    /** A staging return is a skill transfer, even when the previous position touched a real portal. */
    public static void returnedToStaging(ServerPlayer player) {
        UUID id = player.getUUID();
        clearExit(id);
        LEGS.remove(id);
        lastWorld.put(id, player.level().dimension());
        lastPos.put(id, player.position());
        lastPortal.remove(id);
        RETURNS.remove(id);
    }

    private static void recordExit(UUID id, ServerLevel from, BlockPos at, long tick) {
        if (!from.hasChunk(at.getX() >> 4, at.getZ() >> 4)) return;
        BlockState state = from.getBlockState(at);
        if (!portal(state) || networkGate.test(from, at)) return;
        EXITS.put(id, new Exit(from.dimension(), connected(from, at), at, !(state.getBlock() instanceof NetherPortalBlock),
                state.is(Blocks.END_GATEWAY), false, tick, new HashSet<>()));
    }

    /** 门已经关了 / 拆了（军队的门出完兵会关）：没有门可走，兵不再朝空地走 */
    private static boolean gone(ServerLevel w, Exit e) {
        return w.hasChunkAt(e.at()) && !portal(w.getBlockState(e.at()));
    }

    static boolean portal(BlockState s) {
        return io.github.noncontextual.playerecho.brain.mech.McBlockGrid.portal(s.getBlock());
    }

    /** 碰撞箱碰着的门方块（脚、头两层）；没有返回 null */
    private static BlockPos touching(ServerPlayer p) {
        AABB b = p.getBoundingBox();
        var w = p.level();
        for (int x = Mth.floor(b.minX); x <= Mth.floor(b.maxX); x++)
            for (int y = Mth.floor(b.minY); y <= Mth.floor(b.maxY); y++)
                for (int z = Mth.floor(b.minZ); z <= Mth.floor(b.maxZ); z++) {
                    // 没加载的区块不读（读了就当场同步加载：一兵复现 1307 ms），那里也不会有原版要传送的门
                    if (!w.hasChunk(x >> 4, z >> 4)) continue;
                    BlockPos q = new BlockPos(x, y, z);
                    BlockState st = w.getBlockState(q);
                    // 按门方块的轮廓判（下界门是 4 / 16 厚的薄片）：贴着门格的边、碰撞箱进了这一格但没碰到薄片时原版不传送（0.8.2 首跑两名兵停在 z 39.7 当成进了门）
                    if (portal(st) && !st.getShape(w, q).isEmpty() && st.getShape(w, q).bounds().move(q).intersects(b)) return q;
                }
        return null;
    }

    /** 末地门这类进去当 tick 就传送的：上一 tick 还没碰着，按最后位置 SCAN 格内最近的门方块 */
    private static BlockPos near(ServerLevel w, Vec3 at) {
        BlockPos best = null;
        double bd = Double.POSITIVE_INFINITY;
        BlockPos c = BlockPos.containing(at);
        for (BlockPos q : BlockPos.betweenClosed(c.offset(-SCAN, -SCAN, -SCAN), c.offset(SCAN, SCAN, SCAN))) {
            if (!w.hasChunk(q.getX() >> 4, q.getZ() >> 4) || !portal(w.getBlockState(q))) continue;
            double d = Vec3.atCenterOf(q).distanceToSqr(at);
            if (d < bd) {
                bd = d;
                best = q.immutable();
            }
        }
        return best;
    }

    /** 与 at 同种、6 邻相连的门方块（最多 MAX_BLOCKS 格），接入门网的军队门方块不收 */
    private static LongSet connected(ServerLevel w, BlockPos at) {
        Block kind = w.getBlockState(at).getBlock();
        LongSet out = new LongOpenHashSet();
        ArrayDeque<BlockPos> q = new ArrayDeque<>();
        q.add(at);
        out.add(at.asLong());
        while (!q.isEmpty() && out.size() < MAX_BLOCKS) {
            BlockPos c = q.poll();
            for (var d : net.minecraft.core.Direction.values()) {
                BlockPos n = c.relative(d);
                if (out.contains(n.asLong()) || w.getBlockState(n).getBlock() != kind || networkGate.test(w, n)) continue;
                out.add(n.asLong());
                q.add(n);
            }
        }
        return out;
    }

    /** 出发延迟（tick）：LogNormal(中位 = 档基值 × 每兵 delayK, σ = 档 σ)；档按 tier.reaction（AC-PORTAL-1，AI 助手代定） */
    public static long delay(double tier, double delayK, Random r) {
        double base = tier >= 3 ? 3 : tier >= 2 ? 6 : 10, sigma = tier >= 3 ? 0.1 : 0.2; // PORTALFAST1213
        return Math.max(1, Math.round(base * delayK * Math.exp(sigma * r.nextGaussian())));
    }

    private static long earliest(Exit e, UUID id, HabitView h) {
        Random r = new Random(id.getMostSignificantBits() ^ id.getLeastSignificantBits() ^ e.tick() * 0x9E3779B97F4A7C15L);
        return e.tick() + delay(h.num("tier.reaction", h.num("tier.base", 1)), h.required("portalFollow.delayK"), r);
    }

    // GATEFOLLOW1228
    static Departure waitForGate(ServerPlayer u, UUID leader, HabitView h, long[] cells, Departure pending) {
        Ride active = ride(u);
        if (active != null && active.cells().contains(cells[0])) return null;
        Exit e = EXITS.get(leader);
        UUID id = u.getUUID();
        if (e == null || !WorldScope.is(u, e.from())
                || e.entry(WorldScope.is(u, lastWorld.get(leader)), EXITS.get(id)) != Entry.TRAVEL
                || !companionFollower(u, leader)
                || Vec3.atCenterOf(e.at()).distanceTo(u.position()) > h.required("portalFollow.radius")) return null;
        if (pending == null || pending.exit() != e) pending = new Departure(e, earliest(e, id, h));
        return pending.start(now) ? null : pending;
    }

    /** 在已占用的出发 tick 里挪到第一个空的（兵两两不同 tick 出发） */
    public static long distinct(Set<Long> taken, long t) {
        while (!taken.add(t)) t++;
        return t;
    }

    /**
     * 这名兵这一 tick 要走进的门格（底面中心）；不跟 / 还没到出发时间 / 不在起点维度 / 离门超过 portalFollow.radius 返回 null。following = 正在跟随首领（FOLLOW / REGROUP）且没有目标。
     * 第一次在 following 时看到这次出门才决定跟不跟，并分一个门格；有了目标就停（安排留着，没目标了接着走）
     */
    public static Vec3 target(ServerPlayer u, UUID leader, HabitView h, boolean following) {
        if (leader == null) return null;
        UUID id = u.getUUID();
        ReturnTrip returning = RETURNS.get(id);
        if (returning != null) {
            ServerPlayer master = u.level().getServer().getPlayerList().getPlayer(leader);
            BotUnit unit = BotUnit.directory.player(u);
            if (unit == null || !returning.key.matches(leader, unit.incarnation, u.level().dimension(),
                    master == null ? null : master.level().dimension())) {
                RETURNS.remove(id);
                traceReturn(id, "target identity mismatch leader=" + leader + " world=" + (master == null ? null : master.level().dimension().identifier()));
            }
            else return returnTarget(u, returning, h, following);
        }
        Exit e = EXITS.get(leader);
        if (e == null || !WorldScope.is(u, e.from())
                || e.entry(WorldScope.is(u, lastWorld.get(leader)), EXITS.get(id)) != Entry.FOLLOW || gone(u.level(), e)
                || e.companion() && !companionFollower(u, leader)
                || Vec3.atCenterOf(e.at()).distanceTo(u.position()) > h.required("portalFollow.radius")) {
            LEGS.remove(id);
            return null;
        }
        Leg leg = LEGS.get(id);
        if (leg == null || leg.exit != e) {
            if (!following) return null;
            BlockPos cell = cell(e, u.position());
            if (cell == null) return null;
            LEGS.put(id, leg = new Leg(e, distinct(e.taken(), earliest(e, id, h)), cell));
        }
        if (!following || now < leg.departAt) return null;
        leg.active = now;
        return Vec3.atBottomCenterOf(leg.cell);
    }

    /** An arrived follower must walk out before native cooldown can expire, even while its absent leader restricts combat. */
    public static boolean canLeaveReturn(ServerPlayer p, BotUnit unit) {
        ReturnTrip trip = RETURNS.get(p.getUUID());
        var order = unit.order();
        if (trip == null || trip.gate == null || !trip.gate.valid || trip.leftGate && !p.isOnPortalCooldown()
                || unit.view.anchor() != OrderView.Anchor.LEADER
                || unit.movementTask(p) != trip.movementTask || !trip.key.leader().equals(unit.calloutAnswer.masterId())
                || unit.command.held() || unit.command.hunt() != null || EquipmentEscrow.held(p)
                || order == null || order.mode() != CommandLayer.Mode.FOLLOW && order.mode() != CommandLayer.Mode.REGROUP) return false;
        UUID leader = unit.portalLead();
        var master = leader == null ? null : p.level().getServer().getPlayerList().getPlayer(leader);
        return trip.key.matches(leader, unit.incarnation, p.level().dimension(),
                master == null ? null : master.level().dimension());
    }

    private static Vec3 returnTarget(ServerPlayer p, ReturnTrip trip, HabitView h, boolean following) {
        ReturnGate gate = trip.gate;
        if (gate == null) return null;
        trip.leftGate |= !gate.contains(p);
        if (!following || !trip.leftGate || p.isOnPortalCooldown()) return null;
        if (!gate.valid(p.level()) || Vec3.atCenterOf(gate.exit.at()).distanceTo(p.position()) > h.required("portalFollow.radius")) {
            RETURNS.remove(p.getUUID());
            return null;
        }
        if (trip.leg == null) {
            Random rng = new Random(p.getUUID().getMostSignificantBits() ^ p.getUUID().getLeastSignificantBits() ^ gate.exit.tick());
            long wait = delay(h.num("tier.reaction", h.num("tier.base", 1)), h.required("portalFollow.delayK"), rng);
            BlockPos cell = cell(gate.exit, p.position());
            if (cell == null) return null;
            trip.leg = new Leg(gate.exit, distinct(gate.exit.taken(), now + wait), cell);
        }
        if (now < trip.leg.departAt) return null;
        trip.leg.active = now;
        return Vec3.atBottomCenterOf(trip.leg.cell);
    }

    /**
     * 分门格（portal_follow_2 §3.2）：门里脚高最低一层、旁边至少有一格不是门的格（从门框那侧走 / 跳得进去；3 × 3 末地门的中心格四面都是门，走不到），
     * 按 水平距离 + SPREAD × 这一格已分到的兵数 取最小
     */
    private static BlockPos cell(Exit e, Vec3 from) {
        int lowY = Integer.MAX_VALUE;
        for (long k : e.blocks()) lowY = Math.min(lowY, BlockPos.getY(k));
        Map<BlockPos, Integer> count = new HashMap<>();
        for (Leg leg : LEGS.values()) countReservation(e, leg, count);
        for (ReturnTrip trip : RETURNS.values()) if (trip.leg != null) countReservation(e, trip.leg, count);
        BlockPos best = null, fallback = null;
        double bc = Double.POSITIVE_INFINITY, fd = Double.POSITIVE_INFINITY;
        for (long k : e.blocks()) {
            BlockPos q = BlockPos.of(k);
            if (q.getY() != lowY) continue;
            double d = Math.hypot(q.getX() + 0.5 - from.x, q.getZ() + 0.5 - from.z);
            if (d < fd) {
                fd = d;
                fallback = q;
            }
            if (!edge(e, q)) continue;
            double c = d + SPREAD * count.getOrDefault(q, 0);
            if (c < bc) {
                bc = c;
                best = q;
            }
        }
        return best != null ? best : fallback;
    }

    // Independent leaders and native returns have different Exit records for the same physical opening.
    private static void countReservation(Exit opening, Leg leg, Map<BlockPos, Integer> count) {
        if (leg.exit.from() == opening.from() && opening.blocks().contains(leg.cell.asLong()))
            count.merge(leg.cell, 1, Integer::sum);
    }

    private static boolean edge(Exit e, BlockPos q) {
        for (var d : net.minecraft.core.Direction.Plane.HORIZONTAL) if (!e.blocks().contains(q.relative(d).asLong())) return true;
        return false;
    }

    /** gate_network_1210 §3：兵选中了一扇自家门（TravelIntent.gate），它的门方块格；没选为不在表里 */
    private static final Map<UUID, Ride> RIDES = new HashMap<>();

    /** 放行要兵的宿主每 tick 续一次，且在同一维度：下线 / 换身体 / 换维度后旧记录自然失效（12-10 审阅 #14） */
    private record Ride(LongSet cells, net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> world, long at, Vec3 entry) {
    }

    /** entry = 入口门格底面中心（GateOffer.entry）：兵按「走进门、进了门框站着等原版传送」走过去（同跟首领过门的 portalFollow 技能） */
    public static void ride(ServerPlayer u, long[] cells, io.github.noncontextual.playerecho.brain.core.Vec3 entry) {
        UUID id = u.getUUID();
        if (cells == null) RIDES.remove(id);
        else {
            Ride old = RIDES.get(id);
            LongSet set = old != null && old.cells().size() == cells.length && old.cells().contains(cells[0]) ? old.cells()
                    : new it.unimi.dsi.fastutil.longs.LongOpenHashSet(cells);
            RIDES.put(id, new Ride(set, u.level().dimension(), now, entry == null ? null : new Vec3(entry.x(), entry.y(), entry.z())));
        }
    }

    /** 宿主续放行的最长间隔：远离首领的兵按决策节拍（实测每 4 tick）续，超过这么久没续才失效（gn3 实机：按 1 tick 失效时站进门框的兵每 4 tick 被当成误入、被出门逻辑推出来） */
    static final int RIDE_TTL = 10;

    private static Ride ride(ServerPlayer u) {
        Ride ride = RIDES.get(u.getUUID());
        if (ride != null && (now - ride.at() > RIDE_TTL || !WorldScope.is(u, ride.world()))) {
            RIDES.remove(u.getUUID());
            ride = null;
        }
        return ride;
    }

    /** 兵自己（M0）选中的自家入口门优先，不被跟首领过门的旧门格抢走（gate_network_1210 §11.2 lkK7）；没有时取跟首领的门格；都没有为 null */
    public static Vec3 orRide(ServerPlayer u, Vec3 leg) {
        Ride ride = ride(u);
        return ride != null ? ride.entry() : leg;
    }

    /**
     * 首领在别的维度时这名兵还有门可走：自己选中的入口门、回程、或首领在本维度 portalFollow.radius 内留下的出门（target 会给它分门格）。
     * 不看命令模式：没有门时兵改为就地自由活动（LeaderArmy.leaderLost），不能因为不在跟随就看不见门
     */
    public static boolean gateAhead(ServerPlayer u, UUID leader, HabitView h) {
        if (ride(u) != null || RETURNS.containsKey(u.getUUID())) return true;
        Exit e = leader == null ? null : EXITS.get(leader);
        return e != null && WorldScope.is(u, e.from()) && !gone(u.level(), e) && Vec3.atCenterOf(e.at()).distanceTo(u.position()) <= h.required("portalFollow.radius");
    }

    public static LongSet allowed(ServerPlayer u) {
        Ride ride = ride(u);
        if (ride != null) return ride.cells();
        ReturnTrip trip = RETURNS.get(u.getUUID());
        if (trip != null) {
            Leg leg = trip.leg;
            return leg != null && now - leg.active <= 1 && !u.isOnPortalCooldown() && trip.leftGate
                    && WorldScope.is(u, leg.exit.from()) ? leg.exit.blocks() : null;
        }
        Leg leg = LEGS.get(u.getUUID());
        return leg != null && now - leg.active <= RIDE_TTL && WorldScope.is(u, leg.exit.from()) ? leg.exit.blocks() : null;
    }

    /** 兵的碰撞箱已经在那扇门里（站着等原版传送，不再按移动键） */
    public static boolean inside(ServerPlayer u) {
        LongSet a = allowed(u);
        BlockPos t = a == null ? null : touching(u);
        return t != null && a.contains(t.asLong());
    }

    /** 这名首领现在记着的出门（没有为 null） */
    public static Exit exit(UUID leader) {
        return EXITS.get(leader);
    }
}
