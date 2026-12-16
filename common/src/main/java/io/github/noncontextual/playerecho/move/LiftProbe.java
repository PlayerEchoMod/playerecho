package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.control.route.Reservations;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.DiveCut;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;

/**
 * 飞上高处的落点（docs/MACE.md §4.11b）：首领站立格所在台面的连通区域（同一脚高、四邻相连）里，离首领 2–5 格、脚下实地、头顶 2 格空、
 * 没人站的格；多名锤兵按已选的落点分散（离别人选的落点越远越好）。各兵选中的格记在 M7 预约表（LIFT，每兵一格、STALE tick 不续即失效）里，不飞了就放掉
 */
public final class LiftProbe {
    /** 连通区域只搜首领周围这么远（切比雪夫距离，格） */
    public static final int RADIUS = 6;
    static final double NEAR = 2, FAR = 5, INSET = 0.3;
    private static final int STALE = 600;

    private static final Reservations R = Reservations.get();

    private LiftProbe() {}

    /** W4-E：起飞头顶条件按的爬升目标余量（FollowLift.climbAbove 的上限） */
    static final double CLIMB_ABOVE = io.github.noncontextual.playerecho.brain.control.route.RouteParams.CLIMB_ABOVE_MIN + io.github.noncontextual.playerecho.brain.control.route.RouteParams.CLIMB_ABOVE_SPAN;

    /** 起跳开翼要的头顶空（格，脚上那 2 格的余量） */
    static final double OPEN_ROOM = 1.5;

    /** W4-E：起跳开翼的头顶没有碰撞（起飞唯一的硬条件；s.lift.clear 与起飞格同一判据） */
    public static boolean openable(ServerPlayer p, AABB body) {
        return p.level().noCollision(p, body.expandTowards(0, OPEN_ROOM, 0));
    }

    /**
     * W4-E：框 body 往上那一柱，脚能升到离脚底多高（滑翔碰撞箱顶碰到第一块碰撞）；最多查 max 格，都空返回 ∞。
     * 漂移余量由调用方的框带（起飞格 = 身体外扩 TAKEOFF_SLACK）；身旁的墙只挡横漂、不挡上升，不再外扩 1 格（follow_combat_1208 §8，C1）。
     * 二分 8 次 isSpaceEmpty，只在打分验证 / 起飞格挑选时问
     */
    static double room(ServerPlayer p, AABB body, double max) {
        AABB col = body;
        double h = body.getYsize(), wings = io.github.noncontextual.playerecho.brain.control.route.Primitives.FALL_FLYING_HEIGHT, span = Math.max(0, max + wings - h);
        if (p.level().noCollision(p, col.expandTowards(0, span, 0))) return Double.POSITIVE_INFINITY;
        double lo = 0, hi = span;
        for (int i = 0; i < 8; i++) {
            double mid = (lo + hi) / 2;
            if (p.level().noCollision(p, col.expandTowards(0, mid, 0))) lo = mid; else hi = mid;
        }
        return lo + h - wings;
    }

    /** W4-E：从 body 竖直爬向脚上方 rise 格的代价（Primitives.climbCost） */
    static io.github.noncontextual.playerecho.brain.control.route.Primitives.ClimbCost climbCost(ServerPlayer p, AABB body, double rise, int flight) {
        return io.github.noncontextual.playerecho.brain.control.route.Primitives.climbCost(rise, flight, room(p, body, io.github.noncontextual.playerecho.brain.control.route.Primitives.climbApex(rise, flight)));
    }

    static final double TAKEOFF_SLACK = 0.3;
    /** W4-E：离打分验过的起飞格水平这么近算站在起飞格上（FollowLift.walkOut 走到 0.25 格内） */
    public static final double TAKEOFF_REACHED = 0.6;

    /** B3-2b / W4-E / wemmbu_1207 §6：脚在 (x + 0.5, feetY, z + 0.5) 能站、开得了翼、头顶那一柱让脚升到 need 格的脚位；不行为 null（Goals.Takeoff） */
    static Vec3 takeoffAt(ServerPlayer p, int x, double feetY, int z, double need) {
        AABB body = p.getDimensions(p.getPose()).makeBoundingBox(x + 0.5, feetY, z + 0.5);
        ServerLevel w = p.level();
        if (w.noCollision(p, new AABB(body.minX, feetY - 0.05, body.minZ, body.maxX, feetY, body.maxZ))) return null;
        // 走到格心只到 ±0.25 格（FollowLift.walkOut），这一圈余量让到了的位置也起飞得开
        AABB slack = body.inflate(TAKEOFF_SLACK, 0, TAKEOFF_SLACK);
        return openable(p, slack) && room(p, slack, need) >= need ? new Vec3(x + 0.5, feetY, z + 0.5) : null;
    }

    /** wemmbu_1207 §6：起飞格查询的共享缓存（每世界）：同一起点格 / need 档 / 半径 SITE_TTL tick 内共用，单格判定按 (格, need 档) CELL_TTL 内共用；不跟方块变化，到了起飞格由每 tick 的柱扫描兜底 */
    static final int SITE_TTL = 20, CELL_TTL = 100, CACHE_LIMIT = 8192;
    /** 起飞格的步数最多比曼哈顿距离多这么多（ElytraFlight 直走过去，不绕） */
    static final int STRAIGHT_SLACK = 2;

    private record SiteKey(long cell, int need, int reach) {}

    private record Hit<T>(long at, T value) {}

    private static final Map<Object, Map<SiteKey, Hit<io.github.noncontextual.playerecho.brain.core.MaceView.Spot>>> SITES = new java.util.WeakHashMap<>();
    private static final Map<Object, Map<SiteKey, Hit<Vec3>>> CELLS = new java.util.WeakHashMap<>();
    /** 测量：起飞格搜索次数、单格判定次数（世界读取）、命中 */
    public static long siteSearches, cellProbes, siteHits;

    /** wemmbu_1207 §6：MaceView.TakeoffSites 的宿主实现：p 脚下格起 reach 格内、和脚下相连（ReachCache）且近直线、能起飞到 need 的最近一格 */
    public static io.github.noncontextual.playerecho.brain.core.MaceView.Spot takeoffSpot(ServerPlayer p, io.github.noncontextual.playerecho.brain.data.NavParams nav, double need, int reach) {
        ServerLevel w = p.level();
        long tick = w.getGameTime();
        int n = (int) Math.ceil(need), fx = Mth.floor(p.getX()), fy = Mth.floor(p.getY() + 1e-3), fz = Mth.floor(p.getZ());
        var sites = SITES.computeIfAbsent(w, k -> new HashMap<>());
        SiteKey key = new SiteKey(io.github.noncontextual.playerecho.brain.control.nav.Moves.pack(fx, fy, fz), n, reach);
        var hit = sites.get(key);
        if (hit != null && tick >= hit.at() && tick - hit.at() <= SITE_TTL) {
            siteHits++;
            return hit.value();
        }
        siteSearches++;
        var g = new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(p, pos -> false, false);
        var steps = g.readOnly(() -> io.github.noncontextual.playerecho.brain.control.nav.ReachCache.steps(g, nav, fx, fy, fz, reach, 1));
        double frac = p.getY() - Math.floor(p.getY());
        var cells = CELLS.computeIfAbsent(w, k -> new HashMap<>());
        if (cells.size() >= CACHE_LIMIT) cells.clear();
        Vec3 at = io.github.noncontextual.playerecho.brain.control.route.Goals.takeoffNear(new Vec3(p.getX(), p.getY(), p.getZ()), reach, (x, y, z) -> {
            int st = steps.getOrDefault(io.github.noncontextual.playerecho.brain.control.nav.Moves.pack(x, y, z), -1);
            if (st < 0 || st > Math.abs(x - fx) + Math.abs(y - fy) + Math.abs(z - fz) + STRAIGHT_SLACK) return null;
            SiteKey ck = new SiteKey(io.github.noncontextual.playerecho.brain.control.nav.Moves.pack(x, y, z), n, 0);
            var c = cells.get(ck);
            if (c != null && tick >= c.at() && tick - c.at() <= CELL_TTL) return c.value();
            cellProbes++;
            Vec3 v = takeoffAt(p, x, y + frac, z, n);
            cells.put(ck, new Hit<>(tick, v));
            return v;
        });
        var spot = at == null ? null : new io.github.noncontextual.playerecho.brain.core.MaceView.Spot(at,
                steps.getOrDefault(io.github.noncontextual.playerecho.brain.control.nav.Moves.pack(Mth.floor(at.x()), Mth.floor(at.y() + 1e-3), Mth.floor(at.z())), -1));
        if (sites.size() >= CACHE_LIMIT) sites.clear();
        sites.put(key, new Hit<>(tick, spot));
        return spot;
    }

    /** 这名兵的落点（站立格脚底中心）；首领脚下不是能站的格、或台面上没有合适的格为 null */
    public static Vec3 goal(ServerPlayer p, Vec3 leader, long tick) {
        ServerLevel w = p.level();
        String dim = WorldScope.id(w);
        Map<BlockPos, DiveCut.Support> observed = new HashMap<>();
        BlockPos lc = BlockPos.containing(leader.x(), leader.y() + 0.01, leader.z());
        if (!standable(w, lc, observed)) lc = lc.below();
        if (!standable(w, lc, observed)) return null;
        UUID self = p.getUUID();
        Set<BlockPos> others = new HashSet<>();
        for (long c : R.heldByOthers(Reservations.Kind.LIFT, dim, self, tick))
            others.add(new BlockPos(Reservations.unpackX(c), Reservations.unpackY(c), Reservations.unpackZ(c)));
        Reservations.Hold held = R.holdOf(self, Reservations.Kind.LIFT, tick);
        BlockPos mine = held == null || !held.res.world().equals(dim) ? null
                : new BlockPos(Reservations.unpackX(held.res.cell()), Reservations.unpackY(held.res.cell()), Reservations.unpackZ(held.res.cell()));
        // 有人站着的格：每次调用遍历一次玩家（原来每个候选格各扫一遍全服玩家，140 人 × 169 格）
        Set<BlockPos> taken = new HashSet<>();
        for (ServerPlayer q : w.players()) {
            if (q == p || !q.isAlive() || q.isSpectator()) continue;
            AABB b = q.getBoundingBox();
            if (Math.abs(b.minX - lc.getX()) > RADIUS + 2 || Math.abs(b.minZ - lc.getZ()) > RADIUS + 2) continue;
            for (BlockPos c : BlockPos.betweenClosed(Mth.floor(b.minX), Mth.floor(b.minY), Mth.floor(b.minZ),
                    Mth.floor(b.maxX - 1e-7), Mth.floor(b.maxY - 1e-7), Mth.floor(b.maxZ - 1e-7))) taken.add(c.immutable());
        }
        BlockPos best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        // P4 L1：分散项只看得到 4 格内的登记，先筛掉对所有候选格都 ≥ 4 格的（others.contains 仍用全集）
        Collection<BlockPos> spreadFrom = nearClaims ? near(others, lc) : others;
        for (Cand cand : platform(w, lc, tick, observed)) {
            BlockPos c = cand.cell();
            double dist = Math.hypot(c.getX() + 0.5 - leader.x(), c.getZ() + 0.5 - leader.z());
            if (dist < 1 || taken.contains(c)) continue;
            int exposed = cand.exposed();
            double score = (dist < NEAR || dist > FAR ? 10 : 0) + Math.abs(dist - 3.5) * 0.5 - cappedSpread(spreadFrom, c)
                    + exposed * 20 + (others.contains(c) ? 20 : 0) - (c.equals(mine) ? 1.5 : 0);
            if (score < bestScore) {
                bestScore = score;
                best = c;
            }
        }
        if (best == null) {
            release(self);
            return null;
        }
        R.claim(Reservations.Resource.of(Reservations.Kind.LIFT, dim, best.getX(), best.getY(), best.getZ()), self, Reservations.NO_CELL, tick, STALE);
        // 瞄格中心往首领那边挪 INSET 格：台边的格滑过头一点就掉下去，往里偏一点仍在这一格里
        double cx = best.getX() + 0.5, cz = best.getZ() + 0.5, dx = leader.x() - cx, dz = leader.z() - cz, d = Math.hypot(dx, dz);
        Vec3 goal = d < 1e-6 ? new Vec3(cx, best.getY(), cz) : new Vec3(cx + dx / d * INSET, best.getY(), cz + dz / d * INSET);
        List<DiveCut.Top> tops = new ArrayList<>();
        for (DiveCut.Support s : observed.values()) tops.addAll(s.in(dim).tops());
        FlightRoutes.rememberLanding(p, goal, tick, new DiveCut.Support(dim, tops));
        return goal;
    }

    /**
     * P4 L1（perf_p4.md §3.12）：-Dplayerecho.perfLiftNear（默认开）。记分只用 min(离别人落点的最近距离, 4)；离候选格 ≥ 4 格的登记不改变它
     * （全部 ≥ 4 时原式 = min(某值 ≥ 4, 4) = 4，筛掉后 = min(∞, 4) = 4）。候选格都在首领格切比雪夫 RADIUS 内（platform 只收这些），
     * 所以某一轴离首领格超过 RADIUS + 4 的登记对每个候选格水平距离都 > 4，可以先筛掉。false = 每个候选格遍历全部登记（改前）
     */
    static boolean nearClaims = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.perfLiftNear"));

    /** 两轴离首领格都 ≤ RADIUS + 4 的登记 */
    public static List<BlockPos> near(Collection<BlockPos> others, BlockPos lc) {
        List<BlockPos> out = new ArrayList<>();
        for (BlockPos o : others)
            if (Math.abs(o.getX() - lc.getX()) <= RADIUS + 4 && Math.abs(o.getZ() - lc.getZ()) <= RADIUS + 4) out.add(o);
        return out;
    }

    /** min(c 离 others 的最近水平距离, 4)；others 空为 4 */
    public static double cappedSpread(Collection<BlockPos> others, BlockPos c) {
        double spread = Double.POSITIVE_INFINITY;
        // P4c #1（Hypot.on）：整数平方和 > 16 的登记 hypot ≥ √17 > 4（hypot 与精确值差不到 1 ulp），min(·, 4) 不受它影响，不算 hypot
        for (BlockPos o : others) {
            int dx = o.getX() - c.getX(), dz = o.getZ() - c.getZ();
            if (io.github.noncontextual.playerecho.brain.core.Hypot.on && (Math.abs(dx) > 4 || Math.abs(dz) > 4 || dx * dx + dz * dz > 16)) continue;
            spread = Math.min(spread, Math.hypot(dx, dz));
        }
        return Math.min(spread, 4);
    }

    private record Cand(BlockPos cell, int exposed) {}
    private record Platform(ServerLevel world, BlockPos at, long tick, List<Cand> cells, Map<BlockPos, DiveCut.Support> support) {}
    public static void clearCache() { cached = null; }

    private static Platform cached;
    /** 平台格搜索结果的有效期（tick）：同一首领格的所有跟随者共用（各兵按相位每 LIFT_REGOAL = 10 tick 来问一次） */
    private static final int PLATFORM_TTL = 10;

    /** 首领所在格起、RADIUS 内相连的可站格（宽度优先）与各格四周不可站的面数；同一首领格 PLATFORM_TTL 内共用 */
    private static List<Cand> platform(ServerLevel w, BlockPos lc, long tick, Map<BlockPos, DiveCut.Support> observed) {
        Platform c = cached;
        if (c != null && c.world() == w && c.at().equals(lc) && tick - c.tick() >= 0 && tick - c.tick() < PLATFORM_TTL) {
            c.support().forEach(observed::putIfAbsent);
            return c.cells();
        }
        List<Cand> out = new ArrayList<>();
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        queue.add(lc);
        seen.add(lc);
        while (!queue.isEmpty()) {
            BlockPos q = queue.poll();
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos n = q.relative(d);
                if (Math.max(Math.abs(n.getX() - lc.getX()), Math.abs(n.getZ() - lc.getZ())) > RADIUS || !seen.add(n) || !standable(w, n, observed)) continue;
                queue.add(n);
            }
            int exposed = 0;
            for (Direction direction : Direction.Plane.HORIZONTAL) if (!standable(w, q.relative(direction), observed)) exposed++;
            out.add(new Cand(q, exposed));
        }
        cached = new Platform(w, lc.immutable(), tick, out, Map.copyOf(observed));
        return out;
    }

    public static void release(UUID id) {
        R.release(id, Reservations.Kind.LIFT);
    }

    /** 脚下实地（顶面完整）、这一格与头顶一格没有碰撞、没有液体 */
    static boolean standable(ServerLevel w, BlockPos c) {
        return standable(w, c, null);
    }

    private static boolean standable(ServerLevel w, BlockPos c, Map<BlockPos, DiveCut.Support> observed) {
        // 首领位置可能是记下的旧位置、那片区块已卸：不读（同步加载），当站不了
        if (!w.hasChunkAt(c)) return false;
        BlockPos below = c.below();
        var support = w.getBlockState(below);
        boolean safe = io.github.noncontextual.playerecho.brain.mech.StandShape.fullFace(w, c);
        if (safe && observed != null) observed.put(c.immutable(), io.github.noncontextual.playerecho.brain.mech.LandingSupport.observed(
                WorldScope.id(w), below.getX(), below.getY(), below.getZ(), support.getCollisionShape(w, below).toAabbs()));
        return safe;
    }
}
