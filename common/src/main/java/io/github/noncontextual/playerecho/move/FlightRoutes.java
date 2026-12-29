package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.mech.StandingSite;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.GlideHop;
import io.github.noncontextual.playerecho.brain.core.DiveCut;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.control.route.Goals;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.control.route.RouteParams;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;

/** Bounded, loaded-terrain flight corridors used by Navigator, independent of role. */
public final class FlightRoutes {
    private FlightRoutes() {}

    private record LandingMemory(java.lang.ref.WeakReference<ServerLevel> world, Vec3 goal, long tick, DiveCut.Support support) {}
    private static final java.util.WeakHashMap<ServerPlayer, LandingMemory> LANDINGS = new java.util.WeakHashMap<>();

    /** 只记录规划本来已读取的落脚几何，不为收翅重扫世界。 */
    static void rememberLanding(ServerPlayer p, Vec3 goal, long tick, DiveCut.Support support) {
        LANDINGS.put(p, new LandingMemory(new java.lang.ref.WeakReference<>(p.level()), goal, tick, support));
    }

    public static DiveCut.Support knownSupport(ServerPlayer p, Vec3 goal, long tick) {
        LandingMemory m = LANDINGS.get(p);
        return m != null && WorldScope.same(p, m.world().get()) && m.goal().equals(goal) && tick >= m.tick()
                && tick - m.tick() <= io.github.noncontextual.playerecho.brain.core.Footholds.AGE ? m.support() : DiveCut.Support.UNKNOWN;
    }

    public static List<Vec3> plan(ServerPlayer player, Vec3 destination) {
        return plan(player.level(), player, new Vec3(player.getX(), player.getY(), player.getZ()), destination, 96);
    }

    /**
     * 航线形状的分界（格），不决定飞不飞（作者 11-20 §9-4：40 格必飞作废，是否飞由选路效用定）：MIN_LEG 以上短程跳规划交给常规航线、跟飞首领的长航线（follow）
     * 从这里起排。跟飞中重排用 {@link #MIN_LEG_WATER}，直飞缩短爬升段见 DIRECTROUTE1228
     */
    public static final int MIN_LEG = RouteParams.LONG_FLIGHT, MIN_LEG_WATER = 16;
    public static final int MIN_LEG_DIRECT = (int) (RouteParams.MIN_RUN / RouteParams.SHORT_RUN);
    /** 搭路改飞（作者 2026-11-17，AC-FLIGHT-BRIDGE-1）：地面路要放块时的最短航线（格），几格宽的坑也飞；航线形状见 {@link #hop} */
    public static final int MIN_LEG_GAP = io.github.noncontextual.playerecho.brain.control.route.RouteParams.GAP_MIN;

    public static List<Vec3> plan(ServerLevel world, ServerPlayer player, Vec3 start, Vec3 destination, int maxLeg) {
        return plan(world, player, start, destination, maxLeg, MIN_LEG);
    }

    /** 最近一次 plan 返回空航线的原因（主线程；DescendHandoff 规划后当场读走；字符串本来就拼了，记下不另花钱） */
    public static void clearRuntime() {
        LANDINGS.clear();
        PROBES.clear();
        lastRefusal = "-";
        lastPlan = null;
        corridorColumns = cellReads = 0;
        picked = null;
    }

    static String lastRefusal = "-";

    /** A refused reroute must not replace the current corridor's observed landing support. */
    static List<Vec3> follow(ServerPlayer player, Vec3 target, int maxLeg, int minLeg, boolean airborneLeader) {
        ServerLevel world = player.level();
        Vec3 from = new Vec3(player.getX(), player.getY(), player.getZ());
        if (io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(from, target) < minLeg) return refuse("nearLeader");
        if (airborneLeader && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(from, target) <= maxLeg) {
            if (!world.hasChunkAt(BlockPos.containing(target.x(), target.y(), target.z()))) return refuse("unloadedLeader");
            double floor = io.github.noncontextual.playerecho.brain.mech.MaceProbe.groundBelow(world, player, new net.minecraft.world.phys.Vec3(target.x(), target.y(), target.z()));
            if (!Double.isFinite(floor)) return refuse("noLandingBelowLeader");
            target = new Vec3(target.x(), floor, target.z());
        }
        var previous = LANDINGS.get(player);
        var fresh = plan(world, player, from, target, maxLeg, minLeg);
        if (fresh.isEmpty()) {
            if (previous == null) LANDINGS.remove(player);
            else LANDINGS.put(player, previous);
        }
        return fresh;
    }

    private static List<Vec3> refuse(String why) {
        lastRefusal = why;
        return List.of();
    }

    /** minLeg = 比这近不规划航线（群 N21：40 格内的河没有任何起飞入口，过水时降到 16） */
    public static List<Vec3> plan(ServerLevel world, ServerPlayer player, Vec3 start, Vec3 destination, int maxLeg, int minLeg) {
        return plan(world, player, start, destination, maxLeg, minLeg, true);
    }

    /** rockets = 手边有能用的推进烟花且过了熟练度门；没有时只排纯滑翔的短程跳（{@link #hop}） */
    public static List<Vec3> plan(ServerLevel world, ServerPlayer player, Vec3 start, Vec3 destination, int maxLeg, int minLeg, boolean rockets) {
        picked = null;
        lastPlan = null;
        List<Vec3> route = route(world, player, start, destination, maxLeg, minLeg, rockets);
        if (!route.isEmpty()) {
            hold(player, route.getLast());
            lastPlan = corridor(world, start, route, world.getServer().getTickCount());
        }
        return route;
    }

    /** W3 I7：最近一次排出的航线计划（主线程，规划方当场读走）；没排出为 null */
    static io.github.noncontextual.playerecho.brain.core.FlightPlan lastPlan;

    /**
     * W3-8 I7：给排好的航线算净空走廊并存进计划（执行时只比偏离，不读世界）。每段按 1 格取样，读样点周围 RouteParams.FLIGHT_CORRIDOR_MAX + 1 格内各列的
     * MOTION_BLOCKING 高度图（每列一次、整条航线去重；不读方块）：脚高以上没有东西的最近距离减滑翔体半宽 = 水平净空，走廊里最高的地面到中线 = 下方净空，
     * 上方不限（高度图之上全空）。样点本身在某列地形高度之下（屋檐下 / 峡谷里）的段，高度图说不清，只记排航线时验过的中线（Clearance.CENTRE）
     */
    static io.github.noncontextual.playerecho.brain.core.FlightPlan corridor(ServerLevel world, Vec3 start, List<Vec3> route, long tick) {
        double max = io.github.noncontextual.playerecho.brain.control.route.RouteParams.FLIGHT_CORRIDOR_MAX;
        int reach = (int) Math.ceil(max) + 1;
        java.util.ArrayList<Vec3> pts = new java.util.ArrayList<>(route.size() + 1);
        pts.add(start);
        pts.addAll(route);
        java.util.HashMap<Long, Integer> tops = new java.util.HashMap<>();
        java.util.ArrayList<io.github.noncontextual.playerecho.brain.core.FlightPlan.Clearance> out = new java.util.ArrayList<>(route.size());
        java.util.ArrayList<double[]> floors = new java.util.ArrayList<>(route.size());
        for (int i = 0; i + 1 < pts.size(); i++) {
            Vec3 a = pts.get(i), b = pts.get(i + 1);
            int n = Math.min(256, Math.max(1, (int) Math.ceil(b.sub(a).length())));
            double lateral = max, below = Double.POSITIVE_INFINITY;
            double[] floor = new double[n + 1];
            java.util.Arrays.fill(floor, Double.POSITIVE_INFINITY);
            for (int k = 0; k <= n && lateral >= 0.3; k++) {
                Vec3 at = a.add(b.sub(a).scale((double) k / n));
                int cx = net.minecraft.util.Mth.floor(at.x()), cz = net.minecraft.util.Mth.floor(at.z());
                double near = max + 0.3;
                int ground = Integer.MIN_VALUE;
                for (int dx = -reach; dx <= reach; dx++) for (int dz = -reach; dz <= reach; dz++) {
                    int x = cx + dx, z = cz + dz;
                    double ex = Math.max(0, Math.max(x - at.x(), at.x() - x - 1)), ez = Math.max(0, Math.max(z - at.z(), at.z() - z - 1)), d = Math.hypot(ex, ez);
                    if (d > max + 0.3) continue;
                    int top = tops.computeIfAbsent(io.github.noncontextual.playerecho.brain.core.CellKey.column(x, z), key -> heightTop(world, x, z));
                    if (top > at.y() + 1e-6) near = Math.min(near, d);
                    else ground = Math.max(ground, top);
                }
                lateral = Math.min(lateral, near - 0.3);
                if (ground != Integer.MIN_VALUE) below = Math.min(below, at.y() - ground);
                floor[k] = ground == Integer.MIN_VALUE ? Double.NEGATIVE_INFINITY : ground;
            }
            out.add(lateral < 0.3 ? io.github.noncontextual.playerecho.brain.core.FlightPlan.Clearance.CENTRE
                    : new io.github.noncontextual.playerecho.brain.core.FlightPlan.Clearance(lateral, Math.max(0, below), Double.POSITIVE_INFINITY));
            floors.add(floor);
        }
        corridorColumns += tops.size();
        return new io.github.noncontextual.playerecho.brain.core.FlightPlan(pts, out, tick, tick + io.github.noncontextual.playerecho.brain.control.route.RouteParams.FLIGHT_PLAN_TTL, floors);
    }

    /**
     * W3 R3 L3：战斗俯冲 / 冲锋的直线计划（自己 → 目标；走廊同 {@link #corridor}）+ 沿线第一处低于地形高度（高度图）的距离。
     * 读数 = 走廊的高度图列（线长 + 9）× 9 + 沿线每格一列（与走廊共用），不读方块
     */
    public static io.github.noncontextual.playerecho.brain.core.DiveLine diveLine(ServerLevel world, Vec3 from, Vec3 target, double yaw, long tick) {
        var plan = corridor(world, from, List.of(target), tick);
        double length = target.sub(from).length(), blocked = Double.POSITIVE_INFINITY, hl = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(from, target);
        int n = Math.min(256, Math.max(1, (int) Math.ceil(length)));
        for (int k = 1; k <= n && blocked == Double.POSITIVE_INFINITY; k++) {
            Vec3 at = from.add(target.sub(from).scale((double) k / n));
            if (heightTop(world, net.minecraft.util.Mth.floor(at.x()), net.minecraft.util.Mth.floor(at.z())) > at.y() + 1e-6) blocked = hl * k / n;
        }
        corridorColumns += n;
        return new io.github.noncontextual.playerecho.brain.core.DiveLine(plan, target, yaw, blocked);
    }

    private static final java.util.WeakHashMap<ServerLevel, long[]> PROBES = new java.util.WeakHashMap<>();

    /** W3 R3 L3：出走廊的存活前视额度（每世界每 tick RouteParams.FLIGHT_PROBES_PER_TICK 次；没轮到的沿用上次结果） */
    public static boolean probeSlot(ServerLevel world, long tick) {
        long[] b = PROBES.computeIfAbsent(world, w -> new long[]{Long.MIN_VALUE, 0});
        if (b[0] != tick) { b[0] = tick; b[1] = 0; }
        return b[1]++ < io.github.noncontextual.playerecho.brain.control.route.RouteParams.FLIGHT_PROBES_PER_TICK;
    }

    /** 诊断：走廊累计读的高度图列数 */
    public static long corridorColumns;
    /** 诊断：clear / glideClear 累计读的方块格数（危险方块遍历一格一次；isSpaceEmpty 再读同一批格，按同数计）（W3 R3 L3 读数口径） */
    public static long cellReads;

    /** 这一列 MOTION_BLOCKING 高度图之上的第一格 y；没载入按无穷高（不能担保） */
    private static int heightTop(ServerLevel world, int x, int z) {
        var chunk = world.getChunkSource().getChunkNow(x >> 4, z >> 4);
        return chunk == null ? Integer.MAX_VALUE : chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) + 1;
    }

    /** B3-1：本次规划选中的落脚格（主线程，plan / approach 当场读走） */
    private static Goals.Landing picked;

    private static void hold(ServerPlayer player, Vec3 at) {
        if (picked != null && picked.goal().at().equals(at)) Goals.holdLanding(player.getUUID(), picked, player.level().getServer().getTickCount());
    }

    private static List<Vec3> route(ServerLevel world, ServerPlayer player, Vec3 start, Vec3 destination, int maxLeg, int minLeg, boolean rockets) {
        if (!Double.isFinite(destination.x()) || !Double.isFinite(destination.y()) || !Double.isFinite(destination.z())
                || !world.getWorldBorder().isWithinBounds(BlockPos.containing(destination.x(), destination.y(), destination.z()))) return refuse("badDestination");
        if (minLeg == WIND_GLIDE_LEG) return windGlide(world, player, start, destination);
        if (minLeg <= MIN_LEG_GAP) return hop(world, player, start, destination, maxLeg, rockets);
        if (!rockets) return refuse("noRockets");
        double distance = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(start, destination);
        if (distance < minLeg) return refuse("short " + Math.round(distance * 10) / 10.0 + "<" + minLeg);
        Vec3 center = destination;
        if (distance > maxLeg) {
            double part = (maxLeg - 16.0) / distance;
            double x = start.x() + (destination.x() - start.x()) * part, z = start.z() + (destination.z() - start.z()) * part;
            double ground = io.github.noncontextual.playerecho.brain.mech.MaceProbe.groundBelow(world, player,
                    new net.minecraft.world.phys.Vec3(x, Math.max(start.y(), destination.y()) + 24, z));
            if (!Double.isFinite(ground)) return refuse("noGroundMidway");
            center = new Vec3(x, ground, z);
        }
        Vec3 goal = landing(world, player, center);
        if (goal == null) return refuse("noLanding");
        if (!clear(world, player, start, start.add(new Vec3(0, 6, 0)))) return refuse("noHeadroom");
        double dx = goal.x() - start.x(), dz = goal.z() - start.z(), length = Math.hypot(dx, dz);
        // DIRECTROUTE1228
        boolean groundLaunch = player.onGround() && !player.isFallFlying();
        java.util.LinkedHashSet<Double> altitudes = new java.util.LinkedHashSet<>();
        if (groundLaunch) altitudes.add(start.y() + Primitives.directRise(goal.y() - start.y()));
        for (double extra : new double[]{APPROACH_ABOVE, 12, 20}) altitudes.add(Math.max(start.y(), goal.y() + extra));
        for (double extra : new double[]{APPROACH_ABOVE, 12, 20}) altitudes.add(Math.max(start.y(), goal.y()) + extra);
        int tried = 0;
        // 过水的短腿（minLeg < MIN_LEG，群 N21）：爬升段 12 格 + 进场段 16 格要 28 格以上，16–28 格的河一条航线都排不出（repro：tooShortToClimb length 28）；
        // 短腿按长度缩：爬升 0.45 × 长度、进场 0.35 × 长度，爬升段不足 6 格才放弃
        boolean shortHop = minLeg < MIN_LEG;
        for (double altitude : altitudes) {
            if (groundLaunch && !Primitives.poweredStart(altitude - start.y())) continue;
            var leg = Primitives.flightLeg(length, altitude - start.y(), shortHop);
            if (leg == null) continue;
            double run = leg.run(), back = leg.back();
            tried++;
            double approachY = goal.y() + Math.min(altitude - goal.y(), APPROACH_ABOVE);
            for (double side : leg.compact() ? new double[]{0} : new double[]{0, 12, -12, 24, -24}) {
                Vec3 climb = new Vec3(start.x() + dx / length * run - dz / length * side, altitude,
                        start.z() + dz / length * run + dx / length * side);
                Vec3 approach = new Vec3(goal.x() - dx / length * back - dz / length * side, approachY,
                        goal.z() - dz / length * back + dx / length * side);
                if (clear(world, player, start, climb) && clear(world, player, climb, approach) && clear(world, player, approach, goal)
                        && brakingRoom(world, player, approach, goal, approachY)) return List.of(climb, approach, goal);
            }
        }
        return refuse((tried == 0 ? "tooShortToClimb" : "noCorridor") + " length=" + Math.round(length * 10) / 10.0 + " goal=" + goal);
    }

    // BUILDGLIDE1228
    static boolean buildGlide(ServerPlayer player, Vec3 base, Vec3 top, Vec3 destination) {
        ServerLevel world = player.level();
        if (!PearlCrossing.safeFootprint(player, base, 0) || !clear(player, base, top.add(new Vec3(0, Primitives.JUMP_PEAK, 0)))) return false;
        BlockPos feet = BlockPos.containing(base.x(), base.y(), base.z());
        for (int i = 0; i < top.y() - base.y(); i++) {
            var state = world.getBlockState(feet.above(i));
            if (!state.canBeReplaced() || !state.getFluidState().isEmpty()) return false;
        }
        var landing = Goals.landingNear(player.getUUID(), WorldScope.id(world), destination, top, footing(world, player), world.getServer().getTickCount());
        if (landing == null) return false;
        Vec3 goal = landing.goal().at();
        double length = Vec3.horizontalDistance(top, goal);
        if (length < MIN_LEG_GAP) return false;
        double ux = (goal.x() - top.x()) / length, uz = (goal.z() - top.z()) / length;
        double lip = 0;
        while (Math.floor(top.x() + ux * lip) == feet.getX() && Math.floor(top.z() + uz * lip) == feet.getZ()) lip += 0.1;
        if (!dropAt(world, top, ux, uz, lip)) return false;
        AABB pillar = new AABB(base.x() - 0.5, base.y(), base.z() - 0.5, base.x() + 0.5, top.y(), base.z() + 0.5);
        return glideReaches(top, ux, uz, lip, goal, (a, b, m) -> glideClear(world, player, a, b, m, pillar), canSprint(player));
    }

    /**
     * 短程跳（作者 2026-11-17「很近的距离鞘翅都不用，滑过来明明很简单」，design/role_travel.md「2026-11-17 短程滑翔」）：搭路改飞、地面无路、抽签选了飞时用。
     * 水平 ≥ MIN_LEG 且有烟花 → 常规航线（平地起飞照旧）；更近的只从坑沿 / 栏杆后起飞（{@link #edge}），落点取首领身边靠这边的一格，
     * 排一条向前的 [出沿点, 进场点, 落点]，由 FollowLift 的短程控制（GlideHop：前推 20 tick、挑不撞的俯仰）飞。从坑沿起跳按原版滑翔物理推演
     * 滑得到（{@link #glideReaches}）就是纯滑翔；滑不到又没有烟花 → 拒（照旧搭路 / 等）。落点、通道、危险面、未加载区块被拒照旧搭路。
     * 取代 11-17 上午的「同层 / 往上的短坑竖直爬升到落点上方再滑」（一发三级烟花冲到约 50 格高）与 1.5 ×（落差 + 1）坡降估计
     */
    static List<Vec3> hop(ServerLevel world, ServerPlayer player, Vec3 start, Vec3 destination, int maxLeg, boolean rockets) {
        double dx = destination.x() - start.x(), dz = destination.z() - start.z(), far = Math.hypot(dx, dz);
        if (far < MIN_LEG_GAP) return refuse("hop short " + Math.round(far * 10) / 10.0 + "<" + MIN_LEG_GAP);
        if (far >= MIN_LEG && rockets) return route(world, player, start, destination, maxLeg, MIN_LEG, true);
        // 先查起飞沿（几格方块查询）再找落点：走在平地上的兵每 5 tick 问一次，不在这里做 121 格的落点搜索
        Edge edge = edge(world, start, dx / far, dz / far);
        if (edge == Edge.NONE) return refuse("hop notAtEdge");
        Vec3 goal = landing(world, player, destination, start);
        if (goal == null) return refuse("hop noLanding");
        dx = goal.x() - start.x(); dz = goal.z() - start.z();
        double length = Math.hypot(dx, dz);
        if (length < MIN_LEG_GAP) return refuse("hop short " + Math.round(length * 10) / 10.0 + "<" + MIN_LEG_GAP);
        double ux = dx / length, uz = dz / length;
        GlideHop.Clear body = (a, b, m) -> glideClear(world, player, a, b, m);
        boolean glide = edge == Edge.DROP && glideReaches(start, ux, uz, lip(world, start, ux, uz), goal, body, canSprint(player));
        if (!glide && !rockets) return refuse("hop needsRocket length=" + Math.round(length * 10) / 10.0 + " drop=" + Math.round((start.y() - goal.y()) * 10) / 10.0);
        // 起跳后头顶要有开翼 / 拔起来的空间：坑沿 2 格、栏杆后 3 格（要从栏杆上方拔过去）
        double lift = edge == Edge.RAILING ? 3 : 2;
        if (!glideClear(world, player, start.add(new Vec3(0, 0.1, 0)), start.add(new Vec3(0, lift, 0)), 0)) return refuse("hop noHeadroom");
        double run = Math.min(4, length * 0.3), back = Math.min(6, length * 0.35);
        double top = Math.max(start.y(), goal.y()) + (edge == Edge.RAILING ? 2 : 1);
        Vec3 out = new Vec3(start.x() + ux * run, glide ? start.y() : top, start.z() + uz * run);
        Vec3 approach = new Vec3(goal.x() - ux * back, goal.y() + Math.min(Math.max(0, out.y() - goal.y()) * 0.5, APPROACH_ABOVE), goal.z() - uz * back);
        // 纯滑翔的那条线推演时已逐 tick 查过碰撞；要烟花的只查起飞拔高那一段（之后由 GlideHop 每 tick 前推挑不撞的俯仰）
        if (glide) return List.of(out, approach, goal);
        Vec3 from = start.add(new Vec3(0, lift, 0));
        if (glideCorridor(world, player, from, out.add(new Vec3(0, 0.5, 0)))) return List.of(out, approach, goal);
        return refuse("hop noGlideCorridor length=" + Math.round(length * 10) / 10.0);
    }

    /** minLeg 取这个值 = 排风弹起跳纯滑翔（{@link #windGlide}）：选路选中 WIND_GLIDE 的风弹做法时宿主给 */
    public static final int WIND_GLIDE_LEG = -1;

    /**
     * 风弹起跳 + 纯滑翔（作者 11-20：风弹起跳、只滑不放烟花是赶路手段；Combos wind+elytra，作者 17 趟）：够不够得着与滑翔线 = Primitives.windGlideLine
     * （选路 WindGlide 同一判断，W4T-L2），这里只查世界：落点、起跳那一柱和滑翔线沿途不撞。
     * 返回 [开翼点, 进场点, 落点]，由 FollowLift 的短程控制（GlideHop 每 tick 挑俯仰）飞，全程不放烟花
     */
    static List<Vec3> windGlide(ServerLevel world, ServerPlayer player, Vec3 start, Vec3 destination) {
        double tier = windTier(player), far = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(start, destination);
        if (!io.github.noncontextual.playerecho.brain.control.route.WindGlide.windFeasible(far, destination.y() - start.y(), tier))
            return refuse("windGlide infeasible far=" + Math.round(far * 10) / 10.0);
        Vec3 goal = landing(world, player, destination, start);
        if (goal == null) return refuse("windGlide noLanding");
        double dx = goal.x() - start.x(), dz = goal.z() - start.z(), length = Math.hypot(dx, dz);

        double[] line = io.github.noncontextual.playerecho.brain.control.route.WindGlide.windLine(length, goal.y() - start.y(), tier);
        if (line == null) return refuse("windGlide noReach length=" + Math.round(length * 10) / 10.0 + " dy=" + Math.round((goal.y() - start.y()) * 10) / 10.0);
        double ux = dx / length, uz = dz / length;
        Vec3 top = start.add(new Vec3(0, line[0], 0));
        // 起跳那一柱（站立体、不加余量：加余量的盒子底面会伸进脚下的地面）
        for (double y = 0.1; y < line[0]; y += 2)
            if (!glideClear(world, player, start.add(new Vec3(0, y, 0)), start.add(new Vec3(0, Math.min(line[0], y + 2), 0)), 0)) return refuse("windGlide noHeadroom");
        int last = Math.min(line.length - 1, (int) Math.floor(length));
        for (int i = 1; i <= last; i++) {
            Vec3 a = new Vec3(start.x() + ux * (i - 1), start.y() + line[i - 1], start.z() + uz * (i - 1)), b = new Vec3(start.x() + ux * i, start.y() + line[i], start.z() + uz * i);
            int n = Math.max(1, (int) Math.ceil(Math.abs(line[i] - line[i - 1]) / 6));
            for (int j = 0; j < n; j++)
                if (!glideClear(world, player, a.add(b.sub(a).scale((double) j / n)), a.add(b.sub(a).scale((double) (j + 1) / n)), 0)) return refuse("windGlide blocked at=" + i + " length=" + Math.round(length * 10) / 10.0);
        }
        double back = Math.min(6, length * 0.35);
        Vec3 approach = new Vec3(goal.x() - ux * back, goal.y() + Math.min(Math.max(0, top.y() - goal.y()) * 0.5, APPROACH_ABOVE), goal.z() - uz * back);
        return List.of(top, approach, goal);
    }

    /** 这名兵的 windThrow 档（RouteShadow 给选路的同一份习惯） */
    static double windTier(ServerPlayer player) {
        return windTier.applyAsDouble(player);
    }

    private static java.util.function.ToDoubleFunction<ServerPlayer> windTier = player -> 0;

    public static void wireWindTier(java.util.function.ToDoubleFunction<ServerPlayer> lookup) {
        windTier = lookup;
    }

    /**
     * 从开翼的状态起按原版物理推演，恒定俯仰里有一条不放烟花落到 goal（GlideHop.glideReaches）；lip = 沿口离脚的水平距离。
     * sprint = 能疾跑（FollowLift 疾跑起跳、跳顶开翼，开翼高出沿口 1.2、水平 0.26），否则走下沿口开翼（脚低 0.2、水平 0.12）
     */
    public static boolean glideReaches(Vec3 start, double ux, double uz, double lip, Vec3 goal, GlideHop.Clear body, boolean sprint) {
        // 规划留 0.5 格高度余量（开翼起点按低 0.5 格推演）：实机视角跟不上，滑翔实际比推演多掉一点（GameTest 坡降 2.2 的坑推演够、实飞差 0.7 格撞在对岸沿下）
        Vec3 pos = GlideHop.plannedOpen(start, ux, uz, lip, sprint), vel = GlideHop.launchVel(ux, uz, sprint);
        double yaw = io.github.noncontextual.playerecho.brain.core.Ballistics.yawTo(ux, uz);
        if (GlideHop.glideReaches(pos, vel, yaw, goal, body)) return true;
        // 恒定俯仰判不到的短跳（低 3 格、5–6 格远）：飞行中每 tick 挑俯仰的那套（20 tick 推演）落得到也算
        var c = GlideHop.choose(pos, vel, yaw, 0, goal, Double.POSITIVE_INFINITY, body);
        return c.sim() != null && c.sim().arrived() && c.sim().arriveVy() >= GlideHop.SAFE_VY && c.sim().miss() <= GlideHop.REACH_MISS;
    }

    /** 原版开始疾跑要饥饿值 &gt; 6（ClientPlayerEntity.canStartSprinting），没在用物品（FollowLift 起飞时同一判据） */
    static boolean canSprint(ServerPlayer player) {
        return player.getFoodData().getFoodLevel() > 6 && !player.isUsingItem();
    }

    /** 站在起飞沿上（{@link #edge}） */
    public static boolean atEdge(ServerPlayer player, Vec3 to) {
        double dx = to.x() - player.getX(), dz = to.z() - player.getZ(), len = Math.hypot(dx, dz);
        return len >= 1 && edge(player.level(), new Vec3(player.getX(), player.getY(), player.getZ()), dx / len, dz / len) != Edge.NONE;
    }

    enum Edge { NONE, DROP, RAILING }

    /**
     * 朝 (ux, uz) 的起飞沿：DROP = 前方 EDGE_REACH 格内有一列脚下 2 格内没有能站的碰撞面（坑沿），走过去那几格是平的；RAILING = 前方 1–2 格是一道矮栏杆（脚那一格有碰撞、顶不超过
     * 1.5 格，上面一格至多一层地毯），栏杆后面那一列脚下 2 格与身体那两格都空（Case A 10_39_30：泥砖墙 + 地毯的栏杆原先算实心、不算沿）
     */
    static Edge edge(ServerLevel world, Vec3 start, double ux, double uz) {
        int y = net.minecraft.util.Mth.floor(start.y() + 0.01);
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        // 坑沿在 EDGE_REACH 格内、走过去那几格是平的（脚下有地、身体两格空）：FollowLift 起飞时朝落点走过去、走下沿口（ac_flight_bridge_2 无烟花例：兵停在离沿 3 格处等珍珠）
        for (double d = 0.5; d <= EDGE_REACH + 1e-9; d += 0.5) {
            if (dropAt(world, start, ux, uz, d)) return Edge.DROP;
            int x = net.minecraft.util.Mth.floor(start.x() + ux * d), z = net.minecraft.util.Mth.floor(start.z() + uz * d);
            at.set(x, y - 1, z);
            if (!world.hasChunkAt(at) || world.getBlockState(at).getCollisionShape(world, at).isEmpty()) break;
            at.set(x, y, z);
            if (!world.getBlockState(at).getCollisionShape(world, at).isEmpty()) break;
            at.set(x, y + 1, z);
            if (!world.getBlockState(at).getCollisionShape(world, at).isEmpty()) break;
        }
        for (double d : new double[]{1.0, 1.5, 2.0}) {
            int x = net.minecraft.util.Mth.floor(start.x() + ux * d), z = net.minecraft.util.Mth.floor(start.z() + uz * d);
            at.set(x, y, z);
            if (!world.hasChunkAt(at)) return Edge.NONE;
            var shape = world.getBlockState(at).getCollisionShape(world, at);
            if (shape.isEmpty()) continue;
            if (shape.max(net.minecraft.core.Direction.Axis.Y) > 1.5 + 1e-6) return Edge.NONE;
            at.set(x, y + 1, z);
            var above = world.getBlockState(at).getCollisionShape(world, at);
            if (!above.isEmpty() && above.max(net.minecraft.core.Direction.Axis.Y) > 0.1) return Edge.NONE;
            for (double beyond = d + 1; beyond <= d + 1.5; beyond += 0.5) {
                int bx = net.minecraft.util.Mth.floor(start.x() + ux * beyond), bz = net.minecraft.util.Mth.floor(start.z() + uz * beyond);
                if (bx == x && bz == z) continue;
                boolean open = true;
                for (int k = -2; k <= 1 && open; k++) {
                    at.set(bx, y + k, bz);
                    open = world.hasChunkAt(at) && world.getBlockState(at).getCollisionShape(world, at).isEmpty();
                }
                if (open) return Edge.RAILING;
            }
            return Edge.NONE;
        }
        return Edge.NONE;
    }

    /** 沿口离脚的水平距离：朝 (ux, uz) 每 0.1 格看一次，第一列脚下 2 格内没有碰撞面的地方（至多 EDGE_REACH） */
    static double lip(ServerLevel world, Vec3 start, double ux, double uz) {
        for (double d = 0; d < EDGE_REACH; d += 0.1) if (dropAt(world, start, ux, uz, d)) return d;
        return EDGE_REACH;
    }

    /** 坑沿离脚最远几格还算「在沿上」（FollowLift 起飞时走过去，HOP_WALK tick 内走得到） */
    static final double EDGE_REACH = 4.5;

    /** 朝 (ux, uz) 前方 d 格那一列，脚下 2 格内没有能站的碰撞面（两格方块查询） */
    private static boolean dropAt(ServerLevel world, Vec3 start, double ux, double uz, double d) {
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        int x = net.minecraft.util.Mth.floor(start.x() + ux * d), z = net.minecraft.util.Mth.floor(start.z() + uz * d);
        int y = net.minecraft.util.Mth.floor(start.y() + 0.01);
        for (int k = 1; k <= 2; k++) {
            at.set(x, y - k, z);
            if (!world.hasChunkAt(at)) return false;
            if (!world.getBlockState(at).getCollisionShape(world, at).isEmpty()) return false;
        }
        return true;
    }

    /**
     * 滑翔体（原版 0.6 见方、脚在底面中心）从 from 到 to 扫过的体积四周与上下加 margin：在世界边界与高度内、区块已加载、不碰危险方块、没有碰撞。
     * GlideHop 每个候选每 tick 问一次（一个盒子），比 {@link #clear} 的站立体逐 0.75 格取样便宜
     */
    public static boolean glideClear(ServerLevel world, ServerPlayer player, Vec3 from, Vec3 to, double margin) {
        return glideClear(world, player, from, to, margin, null);
    }

    private static boolean glideClear(ServerLevel world, ServerPlayer player, Vec3 from, Vec3 to, double margin, AABB pillar) {
        double h = 0.3 + margin;
        AABB box = new AABB(Math.min(from.x(), to.x()) - h, Math.min(from.y(), to.y()) - margin, Math.min(from.z(), to.z()) - h,
                Math.max(from.x(), to.x()) + h, Math.max(from.y(), to.y()) + 0.6 + margin, Math.max(from.z(), to.z()) + h);
        if (pillar != null && pillar.intersects(box)) return false;
        if (box.minY < world.getMinY() || box.maxY > world.getMaxY() || box.getXsize() > 8 || box.getYsize() > 8 || box.getZsize() > 8) return false;
        for (double x : new double[]{box.minX, box.maxX}) for (double z : new double[]{box.minZ, box.maxZ}) {
            BlockPos corner = BlockPos.containing(x, box.minY, z);
            if (!world.getWorldBorder().isWithinBounds(corner) || !world.hasChunkAt(corner)) return false;
        }
        for (BlockPos block : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ), BlockPos.containing(box.maxX, box.maxY, box.maxZ))) {
            cellReads++;
            if (StandingSite.danger(world.getBlockState(block))) return false;
        }
        return world.noCollision(player, box);
    }

    /** 一段直线通道：按 ≤ 2 格一小段逐段 {@link #glideClear}（余量 GlideHop.MARGIN），最多 64 段 */
    static boolean glideCorridor(ServerLevel world, ServerPlayer player, Vec3 from, Vec3 to) {
        int n = Math.max(1, (int) Math.ceil(to.sub(from).length() / 2));
        if (n > 64) return false;
        Vec3 at = from;
        for (int i = 1; i <= n; i++) {
            Vec3 next = from.add(to.sub(from).scale((double) i / n));
            if (!glideClear(world, player, at, next, GlideHop.MARGIN)) return false;
            at = next;
        }
        return true;
    }

    public static boolean glideClear(ServerPlayer player, Vec3 from, Vec3 to, double margin) {
        return glideClear(player.level(), player, from, to, margin);
    }

    /**
     * 脚站在 feet（0.6 见方、脚在底面中心）安不安全：脚下那块（feet.y − 0.5 所在的方块，半砖顶也算它自己）到头顶（feet.y + 1.8）碰到的方块
     * 都不是 {@link StandingSite#danger}（岩浆 / 岩浆块 / 火 / 仙人掌……，流体一律不算落脚处），区块已加载。
     * FollowLift 落脚区判断时问，至多 3 点 × 16 格
     */
    static boolean footSafe(ServerPlayer player, Vec3 feet) {
        return footing(player, feet).safe();
    }

    /** 同一轮危险方块遍历同时保留碰撞顶面；不另开地形扫描。 */
    public static io.github.noncontextual.playerecho.brain.core.DiveCut.Footing footing(ServerPlayer player, Vec3 feet) {
        var unknown = io.github.noncontextual.playerecho.brain.core.DiveCut.Footing.UNKNOWN;
        ServerLevel world = player.level();
        BlockPos lo = BlockPos.containing(feet.x() - 0.3, feet.y() - 0.5, feet.z() - 0.3), hi = BlockPos.containing(feet.x() + 0.3, feet.y() + 1.8, feet.z() + 0.3);
        if (lo.getY() < world.getMinY() || hi.getY() > world.getMaxY()) return unknown;
        String dim = WorldScope.id(world);
        var tops = new java.util.ArrayList<DiveCut.Top>();
        for (BlockPos block : BlockPos.betweenClosed(lo, hi)) {
            if (!world.hasChunkAt(block)) return unknown;
            var state = world.getBlockState(block);
            if (StandingSite.danger(state)) return unknown;
            tops.addAll(io.github.noncontextual.playerecho.brain.mech.LandingSupport.observed(dim,
                    block.getX(), block.getY(), block.getZ(), state.getCollisionShape(world, block).toAabbs()).in(dim).tops());
        }
        return new DiveCut.Footing(true, new DiveCut.Support(dim, tops));
    }

    /** 进场点比落点高的上限（role_travel 11-05） */
    static final double APPROACH_ABOVE = RouteParams.APPROACH_ABOVE;

    private static boolean brakingRoom(ServerLevel world, ServerPlayer player, Vec3 approach, Vec3 goal, double altitude) {
        // Measured flare height is larger than the cruise height; reserve the whole arrival envelope.
        for (int i = 0; i <= 4; i++) {
            Vec3 at = approach.add(goal.sub(approach).scale(i / 4.0));
            if (!clear(world, player, new Vec3(at.x(), altitude, at.z()), new Vec3(at.x(), altitude + 32, at.z()))) return false;
        }
        return true;
    }

    public static boolean clear(ServerPlayer player, Vec3 from, Vec3 to) {
        return clear(player.level(), player, from, to);
    }

    public static boolean clear(ServerLevel world, ServerPlayer player, Vec3 from, Vec3 to) {
        double distance = to.sub(from).length();
        int samples = Math.max(1, (int) Math.ceil(distance / 0.75));
        if (samples > 256) return false;
        for (int i = 0; i <= samples; i++) {
            Vec3 at = from.add(to.sub(from).scale((double) i / samples));
            var cell = BlockPos.containing(at.x(), at.y(), at.z());
            if (!world.getWorldBorder().isWithinBounds(cell) || at.y() < world.getMinY() || at.y() + 2 > world.getMaxY()) return false;
            AABB body = new AABB(at.x() - .6, at.y() + .05, at.z() - .6, at.x() + .6, at.y() + 1.9, at.z() + .6);
            for (double x : new double[]{body.minX, body.maxX}) for (double z : new double[]{body.minZ, body.maxZ})
                if (!world.hasChunkAt(BlockPos.containing(x, body.minY, z))) return false;
            for (BlockPos block : BlockPos.betweenClosed(BlockPos.containing(body.minX, body.minY, body.minZ), BlockPos.containing(body.maxX, body.maxY, body.maxZ))) {
                cellReads++;
                if (StandingSite.danger(world.getBlockState(block))) return false;
            }
            if (!world.noCollision(player, body)) return false;
        }
        return true;
    }

    /** A whole predicted swept body envelope; every intersecting chunk/cell is checked, never loaded. */
    public static boolean clearEnvelope(ServerPlayer player,io.github.noncontextual.playerecho.brain.core.FlightEnvelope.Bounds bounds){
        if(bounds==null||bounds.cells()>io.github.noncontextual.playerecho.brain.core.FlightEnvelope.Budget.MAX_CELLS
                ||bounds.paddedCells()>io.github.noncontextual.playerecho.brain.core.FlightEnvelope.Budget.MAX_PADDED_CELLS)return false;
        var world=player.level();var min=bounds.min();var max=bounds.max();
        if(min.y()<world.getMinY()||max.y()+.1>world.getMaxY())return false;
        for(double x:new double[]{min.x(),max.x()})for(double z:new double[]{min.z(),max.z()})
            if(!world.getWorldBorder().isWithinBounds(BlockPos.containing(x,min.y(),z)))return false;
        int x0=(net.minecraft.util.Mth.floor(min.x())-2)>>4,x1=(net.minecraft.util.Mth.floor(max.x())+2)>>4;
        int z0=(net.minecraft.util.Mth.floor(min.z())-2)>>4,z1=(net.minecraft.util.Mth.floor(max.z())+2)>>4;
        // Native collision iteration includes floor(min-epsilon)-1 through floor(max+epsilon)+1.
        // Preflight its whole halo: getChunkAsView returns null for unknown neighbors, not a safe shape.
        for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)
            if(!world.hasChunkAt(new BlockPos(x<<4,net.minecraft.util.Mth.floor(min.y()),z<<4)))return false;
        for(BlockPos block:BlockPos.betweenClosed(BlockPos.containing(min.x(),min.y(),min.z()),BlockPos.containing(max.x(),max.y(),max.z())))
            if(StandingSite.danger(world.getBlockState(block)))return false;
        return world.noCollision(player,new AABB(min.x(),min.y(),min.z(),max.x(),max.y(),max.z()));
    }

    /** A task anchor is useful only when a supported landing and its current body corridor are loaded and clear. */
    public static Vec3 approach(ServerPlayer player, Vec3 anchor) {
        picked = null;
        Vec3 at = landing(player.level(), player, anchor);
        Vec3 start = new Vec3(player.getX(), player.getY(), player.getZ());
        if (at == null || !clear(player, start, at)) return null;
        hold(player, at);
        return at;
    }

    public static boolean stillSafe(ServerPlayer player, Vec3 from, Vec3 goal) {
        BlockPos floor = BlockPos.containing(goal.x(), goal.y() - .001, goal.z());
        net.minecraft.world.phys.Vec3 feet = StandingSite.stand(player.level(), floor, player, true);
        return feet != null && Math.abs(feet.y - goal.y()) < .001 && clear(player, from, goal);
    }

    public static Vec3 safety(ServerPlayer player) {
        double ground = io.github.noncontextual.playerecho.brain.mech.MaceProbe.groundBelow(player.level(), player, player.position());
        if (!Double.isFinite(ground)) return null;
        ServerLevel world = player.level();
        var ring = Goals.ringLanding(WorldScope.id(world), new Vec3(player.getX(), ground, player.getZ()), null, footing(world, player), java.util.Set.of());
        Vec3 landing = remember(player, ring, world.getServer().getTickCount());
        return landing != null && clear(player, new Vec3(player.getX(), player.getY(), player.getZ()), landing) ? landing : null;
    }

    private static Vec3 landing(ServerLevel world, ServerPlayer player, Vec3 center) {
        return landing(world, player, center, null);
    }

    /** B3-1：Goals.landingNear */
    private static Vec3 landing(ServerLevel world, ServerPlayer player, Vec3 center, Vec3 from) {
        long now = world.getServer().getTickCount();
        picked = Goals.landingNear(player.getUUID(), WorldScope.id(world), center, from, footing(world, player), now);
        return remember(player, picked, now);
    }

    private static Vec3 remember(ServerPlayer player, Goals.Landing landing, long now) {
        if (landing == null) return null;
        rememberLanding(player, landing.goal().at(), now, landing.support());
        return landing.goal().at();
    }

    private static Goals.Footing footing(ServerLevel world, ServerPlayer player) {
        String dim = WorldScope.id(world);
        return (x, y, z) -> {
            var observation = StandingSite.observe(world, new BlockPos(x, y, z), player, true);
            return observation == null ? null : new Goals.Foot(new Vec3(observation.feet().x, observation.feet().y, observation.feet().z), observation.support().in(dim).tops());
        };
    }
}
