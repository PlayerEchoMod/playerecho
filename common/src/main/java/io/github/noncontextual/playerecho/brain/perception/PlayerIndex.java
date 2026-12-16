package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.core.MtGuard;
import io.github.noncontextual.playerecho.brain.core.SpatialGrid;
import io.github.noncontextual.playerecho.brain.mt.BrainWorker;
import io.github.noncontextual.playerecho.brain.mt.DecisionPool;
import io.github.noncontextual.playerecho.brain.mt.PlayerProximity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 全服玩家的每 tick 网格索引（docs/SKILLS.md §3.9）：兵的目标几乎都是玩家（NULL、law、角色都是 Carpet 假人或真人），
 * 每 tick 第一次被查时按维度把在线、活着、非旁观的玩家放进 16 格的列格子（O(玩家数)），之后各兵只查自己半径覆盖到的格子。
 * 敌对生物不在这里，宿主另用小半径的实体查询。只在服务端线程读写。
 */
public final class PlayerIndex {
    private static final Map<ServerLevel, SpatialGrid> GRIDS = new IdentityHashMap<>();
    private static long builtTick = Long.MIN_VALUE;
    private static MinecraftServer builtFor;

    /** 本 tick 建索引时的收录次序（每维度），S6 的分队索引按它重放，条目（位置）与主索引是同一批对象 */
    private static final Map<ServerLevel, java.util.List<SpatialGrid.Entry<LivingEntity>>> ORDER = new IdentityHashMap<>();
    /** S6：本 tick、本队伍代号下「不是某队队员」的玩家索引，键 = 维度 → 队伍对象 */
    private static final Map<ServerLevel, Map<Object, SpatialGrid>> OTHERS = new IdentityHashMap<>();
    private static long othersTick = Long.MIN_VALUE;
    private static int othersEpoch;
    private static MinecraftServer othersFor;
    private static final PlayerDecisionIndex DECISIONS = new PlayerDecisionIndex();

    private PlayerIndex() {}

    /**
     * S6（docs/design/snapshot_on_demand.md）：同 query，但只给 teamOf(e) 不是 team 的玩家（team 非空）。结果 = query 的结果按原次序去掉 team 的队员：
     * 分队索引由本 tick 主索引的条目按收录次序重放建成，SpatialGrid 的查询次序只由格子坐标与格内收录次序决定。
     * teamEpoch 变了（TeamCache：每 tick 开头、记分板改队伍）就重建
     */
    public static void queryOthers(ServerLevel w, double x, double y, double z, double r, Object team, int teamEpoch,
                                   Function<LivingEntity, Object> teamOf, Consumer<LivingEntity> out) {
        MinecraftServer s = w.getServer();
        ensure(s);
        var view = DECISIONS.view();
        if (view != null && view.teamOf() == teamOf && view.stamp().configuration() == teamEpoch
                && view.query(w, x, y, z, r, team, out)) return;
        if (othersTick != builtTick || othersFor != s || othersEpoch != teamEpoch) {
            OTHERS.clear();
            othersTick = builtTick;
            othersFor = s;
            othersEpoch = teamEpoch;
        }
        Map<Object, SpatialGrid> byTeam = OTHERS.computeIfAbsent(w, k -> new IdentityHashMap<>());
        SpatialGrid g = byTeam.get(team);
        if (g == null) {
            var grid = new SpatialGrid();
            java.util.List<SpatialGrid.Entry<LivingEntity>> order = ORDER.get(w);
            if (order != null) for (SpatialGrid.Entry<LivingEntity> e : order) {
                if (teamOf.apply(e.ref()) == team) continue;
                grid.add(e.id(), e.x(), e.y(), e.z(), e.ref());
            }
            g = grid;
            byTeam.put(team, g);
        }
        g.<LivingEntity>query(x, y, z, r, e -> out.accept(e.ref()));
    }

    /** w 里 (x, y, z) 半径 r 内的玩家（三维距离；位置取本 tick 建索引时的） */
    public static void query(ServerLevel w, double x, double y, double z, double r, Consumer<LivingEntity> out) {
        ensure(w.getServer());
        var view = DECISIONS.view();
        if (view != null && view.query(w, x, y, z, r, null, out)) return;
        SpatialGrid g = GRIDS.get(w);
        if (g != null) g.<LivingEntity>query(x, y, z, r, e -> out.accept(e.ref()));
    }

    /** 5b：同一份网格，水平半径加高差；条目坐标固定在本 tick 建索引时。 */
    public static void queryHorizontal(ServerLevel w, double x, double y, double z, double r, double height,
                                       Consumer<SpatialGrid.Entry<LivingEntity>> out) {
        ensure(w.getServer());
        SpatialGrid g = GRIDS.get(w);
        if (g != null) g.queryHorizontal(x, y, z, r, height, out);
    }

    static boolean querySnapshotThreats(ServerLevel w, double x, double y, double z, double radius, long tick,
                                        Object team, Function<LivingEntity, Object> teamOf, Consumer<LivingEntity> out) {
        ensure(w.getServer());
        var candidates = WorldTape.threatCandidates(w, tick, ORDER.getOrDefault(w, List.of()));
        if (candidates == null) return false;
        double r2 = radius * radius;
        for (var entry : candidates) {
            double dx = entry.x() - x, dy = entry.y() - y, dz = entry.z() - z;
            if (dx * dx + dz * dz + dy * dy <= r2 && (team == null || teamOf.apply(entry.ref()) != team)) out.accept(entry.ref());
        }
        return true;
    }

    @FunctionalInterface
    public interface SnapshotQuery {
        void collect(Consumer<LivingEntity> out);
    }

    /** The frame queries these columns only until all snapshot tasks have exited. */
    public static SnapshotQuery snapshotMates(ServerLevel w, double x, double y, double z) {
        ensure(w.getServer());
        var view = DECISIONS.view();
        SpatialGrid grid = GRIDS.get(w);
        if (grid != null) grid.prepareReadOnly();
        return out -> {
            if (view != null && view.query(w, x, y, z, PlayerProximity.MATES, null, out)) return;
            if (grid != null) grid.<LivingEntity>query(x, y, z, PlayerProximity.MATES, e -> out.accept(e.ref()));
        };
    }

    public static void clear() {
        MtGuard.check("PlayerIndex.clear");
        DECISIONS.clear();
        GRIDS.clear();
        ORDER.clear();
        OTHERS.clear();
        othersFor = null;
        builtTick = Long.MIN_VALUE;
        builtFor = null;
    }

    private static void ensure(MinecraftServer s) {
        MtGuard.check("PlayerIndex.ensure");
        long t = s.getTickCount();
        if (t == builtTick && s == builtFor) {
            DECISIONS.publish(s, t, ORDER);
            return;
        }
        builtTick = t;
        builtFor = s;
        for (SpatialGrid g : GRIDS.values()) g.clear();
        ORDER.clear();
        for (ServerPlayer p : s.getPlayerList().getPlayers()) {
            if (!p.isAlive() || p.isSpectator() || p.isRemoved()) continue;
            GRIDS.computeIfAbsent(p.level(), k -> new SpatialGrid()).add(p.getId(), p.getX(), p.getY(), p.getZ(), p);
            ORDER.computeIfAbsent(p.level(), k -> new java.util.ArrayList<>()).add(new SpatialGrid.Entry<>(p.getId(), p.getX(), p.getY(), p.getZ(), p));
        }
        // MT-0：预备阶段提前建网格会不会与懒建不同（大脑阶段中途有没有玩家死 / 换维度 / 挪位置）；只计不改
        if (predictedTick == t && predictedFor == s) {
            predictedTick = Long.MIN_VALUE;
            io.github.noncontextual.playerecho.brain.mt.Mt.outcome(io.github.noncontextual.playerecho.brain.mt.MtKernel.INDEX, signature(s) == predicted ? null : "players");
        }
        DECISIONS.publish(s, t, ORDER);
    }

    public static void beginDecisions(MinecraftServer server, List<UUID> registrationOrder, int teamEpoch, int threads,
                                      Function<LivingEntity, Object> teamOf, Consumer<BrainWorker> drain) {
        MtGuard.check("PlayerIndex.beginDecisions");
        DECISIONS.begin(server, registrationOrder, teamEpoch, threads, teamOf, drain);
    }

    public static void endDecisions() {
        MtGuard.check("PlayerIndex.endDecisions");
        DECISIONS.end();
    }

    public static DecisionPool decisionPool() {
        MtGuard.check("PlayerIndex.decisionPool");
        return DECISIONS.pool();
    }

    private static long predicted, predictedTick = Long.MIN_VALUE;
    private static MinecraftServer predictedFor;

    /** MT-0 预备阶段（BrainSystem.tick 之前）：记下此刻按 ensure 的规则会建出的网格签名；本 tick 第一次真正建时比对 */
    public static void predict(MinecraftServer s) {
        predicted = signature(s);
        predictedTick = s.getTickCount();
        predictedFor = s;
    }

    /** ensure 会收进网格的玩家（按列表顺序）：维度、编号、位置原始位 */
    static long signature(MinecraftServer s) {
        long h = 1;
        for (ServerPlayer p : s.getPlayerList().getPlayers()) {
            if (!p.isAlive() || p.isSpectator() || p.isRemoved()) continue;
            h = h * 31 + System.identityHashCode(p.level());
            h = h * 31 + p.getId();
            h = h * 31 + Double.doubleToRawLongBits(p.getX());
            h = h * 31 + Double.doubleToRawLongBits(p.getY());
            h = h * 31 + Double.doubleToRawLongBits(p.getZ());
        }
        return h;
    }
}
