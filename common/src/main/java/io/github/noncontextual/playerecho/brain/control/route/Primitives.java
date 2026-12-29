package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DiveCut;
import io.github.noncontextual.playerecho.brain.core.GlideHop;
import io.github.noncontextual.playerecho.brain.core.MoveGuard;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 原语用时表（movement_fit_o11 §2.7 M6：`Primitives.time(kind, ctx)` 是用时的唯一来源；Means 只拼原语、不各自估 T）。
 * 物理量在这里按原版推导（常数本身只在这里定义；Moves / Swim 的同名常数是本类的别名，留着给现有调用点），估值读 skills/routeScore.json 的 means 段。
 * 档并入代价（作者 11-20，§9.5）：每个手段原语按对应原子的档乘 timeFactor（档 3 = 1）；走 / 跑 / 跳 / 游 / 落是物理，不乘档。
 */
public final class Primitives {
    /** 原版玩家移动速度属性基值；SPRINT / WALK / SNEAK 按它推导，实际速度按 RouteContext.speed 换算（B3-2b） */
    public static final double BASE_SPEED = 0.1;
    /** 疾跑：5.612 格 / s = 0.2806 格 / tick（Baritone SPRINT_ONE_BLOCK_COST 3.564 同一口径） */
    public static final double SPRINT = 1 / 0.2806;
    /**
     * 被击飞的竖直速度门（格 / tick，BILI1207 B1′）：站在地上快照 vy = −0.0784（一 tick 重力 0.08 × 0.98）；原版近战击退把 vy 置为
     * min(0.4, vy / 2 + 0.4) 量级，B1 取证（u2 三盐）挨打当 tick 快照 vy 0.20 / 0.40。取两者之间 0.1：着地却 vy 超过它 = 下一 tick 必离地
     */
    public static final double KNOCK_UP_VY = 0.1;
    /**
     * 激流开场到离地的暴露窗口（tick，riptide_1207 A1）：[lift] lift riptideMace → riptide airborne 的实测中位（A0 之后、戟在快捷栏、身上已湿）；
     * RIPTIDE_POUR = 干着时水桶自湿多出来的 tick（换桶、低头、倒水、等身上湿）。取值来源见 docs/design/riptide_1207.md §7 实施记录
     */
    public static final int RIPTIDE_LIFT_EXPOSE = 13, RIPTIDE_POUR = 4;
    /** 原版受伤后 hurtTime 从这个值倒数（LivingEntity.hurtDuration） */
    public static final int WATER_TICK = io.github.noncontextual.playerecho.brain.core.Fluid.WATER.delay;
    public static final int HURT_TICKS = 10;
    /** 同前提失败后重试把握回到 1/2 的半衰期（tick，backoff_audit_1207 §6.2）；挖 / 砍网按那一块的 breakTicks、下限 RETRY_HALF_PLACE */
    public static final int RETRY_HALF_NAV = 40, RETRY_HALF_LEGS = 20, RETRY_HALF_PLACE = 4, RETRY_HALF_PEARL = 20;
    /** 斜走一格（√2 格） */
    public static final double DIAGONAL = SPRINT * Math.sqrt(2);
    /** 行走：4.317 格 / s（Baritone WALK_ONE_BLOCK_COST 4.633） */
    public static final double WALK = 20 / 4.317;
    /** TIMELINE1226 */
    public static final double USING_ITEM = WALK / 0.2;
    /** 潜行 0.3 × 行走 4.317 格/s ≈ 1.3 格/s：搭路时潜行到边（Baritone SNEAK_ONE_BLOCK_COST 同一口径） */
    public static final double SNEAK = 20 / 1.3;
    /** 水里不疾跑每格（0.098 格 / tick） */
    public static final double SWIM = 1 / 0.098;
    /**
     * 疾跑游泳每格 tick：原版 travelInWater 疾跑时 f = 0.9、加速 0.02 × 0.98，稳态每 tick 位移 0.0196 / (1 − 0.9) = 0.196 格（swimming.md §1.3）；
     * 加 10% 给水面换气、转向
     */
    public static final double SPRINT_SWIM_SPEED = 0.196;
    public static final double SPRINT_SWIM = 1 / SPRINT_SWIM_SPEED * 1.1;
    /** 往上游一格要的 tick（不疾跑按跳上浮的稳态 0.135 格 / tick，保守） */
    public static final double SWIM_UP = 1 / 0.135;
    /** 起跳落到高 1 格的面上的 tick（原版竖直运动，9） */
    public static final int JUMP_UP = airTicksToLand(1.0);
    /** 平地原地起跳到落回同高的 tick（12） */
    public static final int JUMP = airTicksToLand(0);
    /** 选方块、对准、右键的耗时（寻路搜索的放块边用；不含罚分）。注：routeScore means.placeBridge 8 是作者实测的整块搭路用时，口径见报告 */
    public static final double PLACE = 10;
    /** ROOM1226 */
    public static final int PLACE_TICKS = 4;
    private static final int[] FALL = new int[64];

    static {
        double y = 0, v = 0;
        for (int t = 1, k = 1; k < FALL.length; t++) {
            v = Ballistics.nextFallVy(v);
            y += v;
            while (k < FALL.length && y <= -k) FALL[k++] = t;
        }
    }

    // ---------------- 疾跑连跳（原在 nav/SprintJump；用时只在这里定义，SprintJump 的距离与跳坑判定读这里） ----------------

    /** 疾跑起跳 tick 的地面输入加速、空中每 tick 输入加速、地面摩擦 × 水平阻力（原版运动学，MoveGuard 的 1.21.11 常数） */
    public static final double RUN_GROUND = MoveGuard.SPRINT_MUL * 0.1 * 0.98, RUN_AIR = MoveGuard.AIR_SPRINT * 0.98, RUN_FRICTION = MoveGuard.SLIP * MoveGuard.DRAG_XZ;
    /** 平地疾跑稳态：每 tick 走的格数、摩擦之后存在实体上的速度（起跳 tick 开头读到的就是它） */
    public static final double RUN = RUN_GROUND / (1 - RUN_FRICTION), RUN_V = RUN * RUN_FRICTION;
    /** 一直连跳（每次落地下一 tick 就跳）的稳态：起跳 tick 开头的速度、一跳的水平距离（≈ 4.27）、tick 数（12） */
    public static final double CHAIN_V, CHAIN;
    public static final int CHAIN_TICKS;
    /** 连跳时每走一格的 tick（SPRINT_JUMP 原语、跳坑的耗时） */
    public static final double SPRINT_JUMP;

    static {
        double v = RUN_V;
        for (int i = 0; i < 50; i++) v = leap(v, 0)[2];
        CHAIN_V = v;
        double[] c = leap(v, 0);
        CHAIN = c[1];
        CHAIN_TICKS = (int) c[3];
        SPRINT_JUMP = CHAIN_TICKS / CHAIN;
    }

    /**
     * 一跳：起跳 tick 开头沿跳的方向的水平速度 v（上一 tick 摩擦之后），落到低 drop 格的平面上。
     * 返回 {竖直碰撞那一 tick 开头的水平距离（碰撞箱这时还在这里，决定落不落在对岸）, 落地 tick 末的水平距离, 落地 tick 末的速度, 用的 tick 数}
     */
    public static double[] leap(double v, double drop) {
        double u = v + 0.2 + RUN_GROUND, x = u, y = MoveGuard.JUMP, vy = (MoveGuard.JUMP - MoveGuard.GRAVITY) * MoveGuard.DRAG_Y;
        v = u * RUN_FRICTION;
        for (int t = 2; t < 200; t++) {
            u = v + RUN_AIR;
            if (vy < 0 && y + vy <= -drop) return new double[]{x, x + u, u * MoveGuard.DRAG_XZ, t};   // BF1127 G2
            y += vy;
            vy = (vy - MoveGuard.GRAVITY) * MoveGuard.DRAG_Y;
            x += u;
            v = u * MoveGuard.DRAG_XZ;
        }
        return new double[]{x, x, v, 200};
    }

    // ---------------- 路的逐步数据（nav/Path 实现；M6 不引 nav 的类型） ----------------

    /** 路的一步对用时有影响的种类（nav 的 Moves.Kind 归到这几类） */
    public enum StepKind { SWIM, PILLAR, BREAK, PARKOUR, OTHER }

    /** 一条路：第 0 步是起点 */
    public interface Steps {
        int size();

        int x(int i);

        int y(int i);

        int z(int i);

        StepKind stepKind(int i);

        /** 第 i 步放的块数 */
        int placed(int i);

        /** 第 i 步挖的格数（BREAK 步的破坏格数） */
        int mined(int i);
    }

    /**
     * 垫高一格的代价：起跳 + 放块 + material（原 RouteParams.pillarStep，11-20 移来：起跳、放块是原语用时）。三处共用，material 各处不同（inventory §3.3 第 2 行）：
     * 搜索（Moves）= 材料罚分 × 稀缺 × 每兵 place × climb；ClimbColumns 的 PROBE 比价 = 0；WaterExit 放块出口 = RouteParams placePenalty（不乘稀缺与每兵倍率）
     */
    public static double pillarStep(double material) {
        return JUMP_UP + PLACE + material;
    }

    public enum Prim {
        /** 疾跑平走 amount 格 */ SPRINT,
        /** 不疾跑平走 amount 格 */ WALK,
        /** 潜行 amount 格 */ SNEAK,
        /** 往上 amount 格，每格按起跳（JUMP_UP − SPRINT） */ RISE,
        /** 疾跑连跳 amount 格（连跳稳态 SPRINT_JUMP，原版运动学） */ SPRINT_JUMP,
        /** 游 amount 格 */ SWIM,
        /** 疾跑游 amount 格 */ SPRINT_SWIM,
        /** 横搭 / 阶梯 amount 块（作者实测 6–9 tick，n = 5） */ PLACE_BRIDGE,
        /** 垫高 amount 块（作者实测 8–12 tick，n = 7） */ PLACE_PILLAR,
        /** 挖 amount 格（不知道方块与工具时的均值；知道时用 {@link #dig}） */ BREAK,
        /** 从 amount 格高落下（自由落体，脚从静止开始） */ FALL,
        /** 一次投掷的瞄准 */ AIM,
        /** 一次风弹起跳到峰 */ WIND_JUMP,
        /** 鞘翅 + 烟花平飞 amount 格（含起飞的固定开销；有高差用 {@link #elytra}） */ ELYTRA,
        /** 风弹起跳开翼后滑翔 amount 格（含固定开销） */ GLIDE,
        /** 从沿口开翼滑翔 amount 格（无固定开销） */ EDGE_GLIDE,
        /** 倒水 / 收水一次 */ BUCKET,
        /** 砍一个网格（pursue.json webCutTicks） */ WEB_CUT
    }

    private Primitives() {}

    /** 原语用时（tick），手段原语已按档放大；地面走 / 跑 / 潜行按 RouteContext.speed 换算 */
    public static double time(Prim p, double amount, RouteContext c) {
        RouteContext.Tiers tr = c == null ? RouteContext.Tiers.TOP : c.tiers;
        double speed = c == null || !(c.speed > 0) ? 1 : c.speed;
        return switch (p) {
            case SPRINT -> amount * SPRINT / speed;
            case WALK -> amount * WALK / speed;
            case SNEAK -> amount * SNEAK / speed;
            case RISE -> Math.max(0, amount) * Math.max(0, JUMP_UP - SPRINT);
            case SPRINT_JUMP -> amount * SPRINT_JUMP;
            case SWIM -> amount * SWIM;
            case SPRINT_SWIM -> amount * SPRINT_SWIM;
            case FALL -> fall(amount);
            default -> {
                Tuning t = Tuning.get();
                yield switch (p) {
                    case PLACE_BRIDGE -> amount * t.m("placeBridge") * t.timeFactor(tr.place());
                    case PLACE_PILLAR -> amount * t.m("placePillar") * t.timeFactor(tr.place());
                    case BREAK -> amount * t.m("breakTicks") * t.timeFactor(tr.dig());
                    case AIM -> amount * t.m("pearlAim") * t.timeFactor(tr.pearl());
                    case WIND_JUMP -> amount * t.m("windJumpTicks") * t.timeFactor(tr.wind());
                    case ELYTRA -> elytra(amount, 0, c);
                    case GLIDE -> (t.m("glideBase") + amount / t.m("glideSpeed")) * t.timeFactor(tr.glide());
                    case EDGE_GLIDE -> amount / t.m("glideSpeed") * t.timeFactor(tr.glide());
                    case BUCKET -> amount * t.m("bucketTicks") * t.timeFactor(tr.place());
                    case WEB_CUT -> amount * RouteParams.get().webCutTicks() * t.timeFactor(tr.dig());
                    default -> throw new IllegalStateException(p.name());
                };
            }
        };
    }

    /**
     * 鞘翅 + 烟花从这里飞到水平 d、高差 dy 的落点：起飞开销 + d / 巡航速度 + 往上每格 elytraClimb（往下不另计）。巡航速度、起飞开销、爬升代价是兵的执行用时
     * （M0 knockout 预测 / 实测，routeScore means 的 status 记出处），不是作者用时
     */
    public static double elytra(double d, double dy, RouteContext c) {
        Tuning t = Tuning.get();
        RouteContext.Tiers tr = c == null ? RouteContext.Tiers.TOP : c.tiers;
        return (t.m("elytraBase") + d / t.m("elytraSpeed") + Math.max(0, dy) * t.m("elytraClimb")) * t.timeFactor(Math.min(tr.glide(), tr.firework()));
    }

    // DIRECTROUTE1228
    public record FlightLeg(double run, double back, double rise, boolean compact) {}

    public static FlightLeg flightLeg(double span, double rise, boolean compact) {
        double run = Math.max(RouteParams.FLIGHT_RUN, rise / Math.tan(Math.toRadians(30)));
        if (run + RouteParams.FLIGHT_BACK < span) return new FlightLeg(run, RouteParams.FLIGHT_BACK, rise, false);
        if (!compact || rise > RouteParams.SHORT_RISE || !(span * RouteParams.SHORT_RUN >= RouteParams.MIN_RUN)) return null;
        return new FlightLeg(span * RouteParams.SHORT_RUN, span * RouteParams.SHORT_BACK, rise, true);
    }

    public static boolean needsClimb(double rise) { return rise > 4; }

    public static boolean poweredStart(double rise) { return needsClimb(rise - JUMP_PEAK); }

    public static double directRise(double dy) {
        double first = Math.max(0, dy + RouteParams.APPROACH_ABOVE);
        return poweredStart(first) ? first : RouteParams.APPROACH_ABOVE;
    }

    public static FlightLeg directLeg(double span, double dy) {
        return flightLeg(span, directRise(dy), span < RouteParams.LONG_FLIGHT);
    }

    public static double routePitch(double dy, double span) {
        return Math.clamp(Ballistics.pitchTo(dy, span), -35, 30);
    }

    public static final double ARRIVAL_ZONE = 4;
    public static final int APPROACH_HORIZON = 96;
    public record Arrival(boolean complete, double miss, double peak, int steps) {}

    public static double directTicks(double span, double dy, RouteContext c) {
        FlightLeg leg = directLeg(span, dy);
        if (leg == null) return Double.POSITIVE_INFINITY;
        Tuning t = Tuning.get();
        var launch = c.launch;
        if (launch != null && launch.ready() == Integer.MAX_VALUE) return Double.POSITIVE_INFINITY;
        double speed = t.m("elytraSpeed"), approach = Math.min(leg.rise() - dy, RouteParams.APPROACH_ABOVE);
        double travel = (span - leg.back()) / speed + Math.max(0, dy) * t.m("elytraClimb");
        double delay = Math.max(t.m("elytraBase"), launch == null ? 0 : launch.ready());
        double pitch = routePitch(approach + dy - leg.rise(), span - leg.back() - leg.run());
        Vec3 start = new Vec3(0, approach, -leg.back()), vel = Ballistics.direction(0, pitch).scale(speed);
        double aim = Ballistics.pitchTo(0, -approach, leg.back());
        int turn = Ballistics.turnTicks(launch == null ? null : launch.turn(), Math.abs(aim - pitch));
        int boost = (int) Math.ceil(Math.max(0, Ballistics.fireworkLifeMean(launch == null ? 1 : launch.flight()) - travel));
        Arrival end = arrival(start, vel, Vec3.ZERO, 0, pitch, 0, aim - pitch, turn, boost, launch != null && launch.chest(), c.hp);
        double last = end.complete() ? end.steps() + end.miss() / speed : leg.back() / speed;
        return (delay + travel + Math.max(leg.back() / speed, last)) * t.timeFactor(Math.min(c.tiers.glide(), c.tiers.firework()));
    }

    public static Arrival arrival(Vec3 start, Vec3 vel, Vec3 goal, double yaw, double pitch, double dyaw, double dpitch,
                                  int turning, int boost, boolean cut, double hp) {
        double[] v = {vel.x(), vel.y(), vel.z()};
        double x = start.x(), y = start.y(), z = start.z(), peak = y;
        boolean above = y > goal.y() + .1;
        double safe = cut ? Tuning.get().m("fallSafe") : 0;
        for (int tick = 1; tick <= APPROACH_HORIZON; tick++) {
            if (cut) {
                var drop = DiveCut.zoneDrop(new Vec3(x, y, z), new Vec3(v[0], v[1], v[2]), goal, hp, safe, false);
                if (drop != null) {
                    double miss = Vec3.horizontalDistance(drop.land(), goal);
                    if (miss <= ARRIVAL_ZONE) return new Arrival(true, miss, peak, tick - 1 + drop.contact().tick());
                }
            }
            double u = Math.min(1, (double) tick / turning), blend = u * u * u * (10 + u * (-15 + 6 * u));
            Vec3 look = Ballistics.direction(yaw + dyaw * blend, pitch + dpitch * blend);
            Ballistics.glideStep(v, look);
            double oldX = x, oldY = y, oldZ = z;
            x += v[0]; y += v[1]; z += v[2]; peak = Math.max(peak, y);
            if (above && y <= goal.y() && v[1] < 0) {
                double f = Math.clamp((oldY - goal.y()) / (oldY - y), 0, 1);
                x = oldX + (x - oldX) * f; z = oldZ + (z - oldZ) * f;
                return new Arrival(true, Math.hypot(x - goal.x(), z - goal.z()), peak, tick);
            }
            above |= y > goal.y() + .1;
            if (tick <= boost) Ballistics.fireworkStep(v, look);
            if (!Double.isFinite(x + y + z + v[0] + v[1] + v[2])) break;
        }
        return new Arrival(false, Math.hypot(x - goal.x(), z - goal.z()), peak, APPROACH_HORIZON);
    }

    /** 一发烟花的推力 tick（Ballistics.boostTicks） */
    public static double boostTicks(int flight) {
        return Ballistics.boostTicks(flight);
    }

    /** 鞘翅竖直上升到顶点还升多少格（Ballistics.boostRise） */
    public static double boostRise(double vy, double boost) {
        return Ballistics.boostRise(vy, boost);
    }

    /** W4-F：MotionFact.glideStalled = 滑翔中横向碰撞、速度（三轴）&lt; GLIDE_STALL_SPEED 连续 GLIDE_STALL_TICKS tick */
    public static final double GLIDE_STALL_SPEED = 0.1;
    public static final int GLIDE_STALL_TICKS = 4;

    /** W4-E：竖直爬升这一 tick 放不放新的一发（Ballistics.climbFires） */
    public static boolean climbFires(double rise, double vy) {
        return Ballistics.climbFires(rise, vy);
    }

    /** W4-E：竖直爬升连续这么多 tick 没再升高算撞顶落空（FollowLift.climb 同一个数） */
    public static final int CLIMB_STALL = 20;
    /** W4-E：滑翔碰撞箱高（原版 EntityPose.GLIDING） */
    public static final double FALL_FLYING_HEIGHT = 0.6;

    /** W4-E：露天时竖直爬到 rise 格的脚最高点（Ballistics.climb） */
    public static double climbApex(double rise, int flight) {
        return Ballistics.climb(rise, MoveGuard.JUMP, flight, Double.POSITIVE_INFINITY, CLIMB_STALL).apex();
    }

    /** W4-E：头顶有顶时竖直爬升比露天多花的：reaches = 还到得了 rise；extraTicks / extraRockets = 多用的 tick（到不了 = 撞顶落空前耗掉的）与多放的烟花 */
    public record ClimbCost(boolean reaches, double extraTicks, int extraRockets) {
        public static final ClimbCost NONE = new ClimbCost(true, 0, 0);
    }

    /** wemmbu_1207 §6：眼睛往上的净空 → 滑翔时脚能升到的高（同 LiftProbe.room 的口径）；扫满（MaceView.HEADROOM_OPEN）= 露天 */
    public static double feetRoom(double eyeHeadroom) {
        return eyeHeadroom >= io.github.noncontextual.playerecho.brain.core.MaceView.HEADROOM_OPEN ? Double.POSITIVE_INFINITY : eyeHeadroom + EYE - FALL_FLYING_HEIGHT;
    }

    /**
     * wemmbu_1207 §6：起飞爬到脚上方 rise 格、不比露天多花 tick 和烟花要的最小 room（二分 climbCost；露天顶点 climbApex 是第一发烟花的余劲，
     * 远高于需要）；flight &lt; 0（只有风弹起飞）= 风弹跳顶点
     */
    public static double takeoffNeed(double rise, int flight) {
        if (flight < 0) return windPeak(1);
        // 下限：起跳开翼时站着的身体顶到起跳顶点也不碰顶
        double lo = Math.max(rise, JUMP_PEAK + HEIGHT - FALL_FLYING_HEIGHT), hi = Math.max(lo, climbApex(rise, flight));
        if (free(rise, flight, lo)) return lo;
        for (int i = 0; i < 12; i++) {
            double mid = (lo + hi) / 2;
            if (free(rise, flight, mid)) hi = mid; else lo = mid;
        }
        return hi;
    }

    private static boolean free(double rise, int flight, double room) {
        ClimbCost c = climbCost(rise, flight, room);
        return c.reaches() && c.extraTicks() <= 0 && c.extraRockets() <= 0;
    }

    /** wemmbu_1207 §6：同 climbCost；只有风弹起飞时顶点低于风弹跳顶点 = 起不来 */
    public static ClimbCost takeoffCost(double rise, int flight, double room) {
        if (flight >= 0) return climbCost(rise, flight, room);
        return room >= windPeak(1) ? ClimbCost.NONE : new ClimbCost(false, 0, 0);
    }

    /** W4-E：room = 脚能升到的最高处（离起飞面，Ballistics.climb） */
    public static ClimbCost climbCost(double rise, int flight, double room) {
        var open = Ballistics.climb(rise, MoveGuard.JUMP, flight, Double.POSITIVE_INFINITY, CLIMB_STALL);
        if (room >= open.apex()) return ClimbCost.NONE;
        var here = Ballistics.climb(rise, MoveGuard.JUMP, flight, room, CLIMB_STALL);
        return new ClimbCost(here.reaches(), Math.max(0, here.reaches() ? here.ticks() - open.ticks() : here.ticks()),
                Math.max(0, here.rockets() - (here.reaches() ? open.rockets() : 0)));
    }

    /** 挖一格：breakTicks = 这名兵用手上 / 能换到的工具挖这一格的原版 tick（BlockGrid.breakTicks，已含工具、水下、悬空倍率） */
    public static double dig(int breakTicks) {
        return breakTicks;
    }

    /** 从 h 格高自由落体到着地的 tick（h 取整到格；非整数向上取） */
    public static double fall(double h) {
        return h <= 0 ? 0 : fallTicks((int) Math.ceil(h - 1e-9));
    }

    // ---------------- 顶头跳（W3 I8 的 M6 部分） ----------------

    /** 站立碰撞箱高 */
    public static final double HEIGHT = 1.8;

    /**
     * 一次原地起跳：airTicks = 起跳到落回同高的 tick；peak = 脚的最高点（离起跳面）；bonked = 头碰到顶；
     * critFrom = 第几 tick 末起再出手算暴击（已在往下走、还没着地，原版 fallDistance &gt; 0），critTicks = 暴击窗口长度（到着地那一 tick 之前）
     */
    public record Jump(int airTicks, double peak, boolean bonked, int critFrom, int critTicks) {}

    /** W3 I8 */
    public static Jump jump(double ceiling) {
        double room = ceiling - HEIGHT;
        if (!(room > 0)) return new Jump(0, 0, true, 0, 0);
        double y = 0, v = MoveGuard.JUMP;
        boolean bonked = false;
        int critFrom = 0;
        for (int t = 1; t < 200; t++) {
            double move = v;
            if (y + move > room) { move = room - y; v = 0; bonked = true; }
            if (y + move <= 0) return new Jump(t, bonked ? room : JUMP_PEAK, bonked, critFrom, critFrom == 0 ? 0 : t - critFrom);
            y += move;
            if (move < 0 && critFrom == 0) critFrom = t;
            v = (v - MoveGuard.GRAVITY) * MoveGuard.DRAG_Y;
        }
        return new Jump(200, room, bonked, critFrom, 0);
    }

    /** 不顶头时脚的最高点（≈1.25） */
    public static final double JUMP_PEAK;

    static {
        double y = 0, v = MoveGuard.JUMP, top = 0;
        while (v > 0) { y += v; top = Math.max(top, y); v = (v - MoveGuard.GRAVITY) * MoveGuard.DRAG_Y; }
        JUMP_PEAK = top;
    }

    /** 原地起跳后落在高 h 的面上要几 tick（h ≤ 跳的峰高 1.25；更高够不着时返回到峰后第一 tick） */
    public static int airTicksToLand(double h) {
        double y = 0, v = 0.42;
        int t = 0;
        do {
            y += v;
            v = Ballistics.nextFallVy(v);
            t++;
        } while (!(v < 0 && y <= h));
        return t;
    }

    /** 自由落体 k 格的 tick 数 */
    public static int fallTicks(int k) {
        return FALL[Math.max(0, Math.min(k, FALL.length - 1))];
    }

    /** 路径上第 i − 1 步到第 i 步走过去的纯用时（不含罚分）：平走疾跑、斜走 √2 倍、上 1 格按起跳（Navigator.remainingWalk 的口径，偏低） */
    public static double walkStep(Steps p, int i) {
        return p.y(i) > p.y(i - 1) ? Math.max(SPRINT, JUMP_UP) : stride(p, i) * SPRINT;
    }

    private static double stride(Steps p, int i) {
        return p.x(i - 1) != p.x(i) && p.z(i - 1) != p.z(i) ? Math.sqrt(2) : 1;
    }

    /** 路径从第 index 步到终点的走路耗时下界（walkStep 累加） */
    public static double walkTicks(Steps path, int index) {
        double t = 0;
        for (int i = Math.max(1, index + 1); i < path.size(); i++) t += walkStep(path, i);
        return t;
    }

    /**
     * 一条路（第 index 步起）的预计用时：走路部分按 walkStep，水路步骤按 swimTicks / 格，加放 / 垫 / 挖的手段原语（同 EditPath.estimate 的口径：
     * 打分时预计的 T 就是这个数，M6 的预测 / 实测记录拿它对实测）
     */
    public static double pathTime(Steps path, int index, double swimTicks, RouteContext c) {
        return pathTime(path, index, swimTicks, c, null);
    }

    // GROUNDROUTE1228 / ROUTEREACH1228
    public static final class PathTimes {
        private int last;
        private double[] run, water;
        private int[] rises, bridged, pillared, mined;

        public double measure(Steps path, double swimTicks, double[] elapsed) {
            int n = path.size();
            last = n - 1;
            if (run == null || run.length < n) {
                run = new double[n];
                water = new double[n];
                rises = new int[n];
                bridged = new int[n];
                pillared = new int[n];
                mined = new int[n];
            }
            return pathTime(path, 0, swimTicks, null, elapsed, this);
        }

        private void add(int i, double stride, double wet, boolean up, int bridge, int pillar, int dig) {
            run[i] = run[i - 1] + stride;
            water[i] = water[i - 1] + wet;
            rises[i] = rises[i - 1] + (up ? 1 : 0);
            bridged[i] = bridged[i - 1] + bridge;
            pillared[i] = pillared[i - 1] + pillar;
            mined[i] = mined[i - 1] + dig;
        }

        public RouteContext.EditPlan remaining(int i, double walked, double swimTicks, double tail, RouteContext c) {
            double flat = Math.max(0, run[last] - run[i] - walked);
            double ticks = movement(flat, rises[last] - rises[i], water[last] - water[i], swimTicks, c) + tail;
            return new RouteContext.EditPlan(ticks, bridged[last] - bridged[i], pillared[last] - pillared[i], mined[last] - mined[i], 0);
        }
    }

    private static double movement(double run, int rises, double water, double swimTicks, RouteContext c) {
        return time(Prim.SPRINT, run, c) + rises * Math.max(time(Prim.SPRINT, 1, c), JUMP_UP) + water * swimTicks;
    }

    public static double edits(int bridge, int pillar, int dig, RouteContext c) {
        return (bridge > 0 ? time(Prim.PLACE_BRIDGE, bridge, c) : 0) + (pillar > 0 ? time(Prim.PLACE_PILLAR, pillar, c) : 0)
                + (dig > 0 ? time(Prim.BREAK, dig, c) : 0);
    }

    public static double pathTime(Steps path, int index, double swimTicks, RouteContext c, double[] elapsed) {
        return pathTime(path, index, swimTicks, c, elapsed, null);
    }

    private static double pathTime(Steps path, int index, double swimTicks, RouteContext c, double[] elapsed, PathTimes cache) {
        double t = 0;
        for (int i = Math.max(1, index + 1); i < path.size(); i++) {
            StepKind k = path.stepKind(i);
            double stride = stride(path, i);
            boolean up = k != StepKind.SWIM && path.y(i) > path.y(i - 1);
            double water = 0;
            if (k == StepKind.SWIM) {
                if (path.x(i - 1) != path.x(i) || path.z(i - 1) != path.z(i)) water = stride;
                water += Math.abs(path.y(i) - path.y(i - 1));
            }
            double run = up || k == StepKind.SWIM ? 0 : stride;
            int placed = path.placed(i), mined = path.mined(i);
            int pillar = k == StepKind.PILLAR ? placed : 0;
            t += movement(run, up ? 1 : 0, water, swimTicks, c) + edits(placed - pillar, pillar, mined, c);
            if (elapsed != null) elapsed[i] = t;
            if (cache != null) cache.add(i, run, water, up, placed - pillar, pillar, mined);
        }
        return t;
    }

    /** 直线走过去（不绕路）：水平疾跑 + 上升按起跳 */
    public static double walk(Vec3 a, Vec3 b, RouteContext c) {
        return time(Prim.SPRINT, a.sub(b).horizontalLength(), c) + time(Prim.RISE, b.y() - a.y(), c);
    }

    // GROUNDROUTE1228
    public static double approach(Vec3 a, Vec3 b, RouteContext c) {
        return Math.max(walkRest(a, b, c), fall(a.y() - b.y()));
    }

    // replay_fix_1121 A2
    public static double walkRest(Vec3 a, Vec3 b, RouteContext c) {
        return walk(a, b, c) * Tuning.get().m("walkDetour");
    }

    /** 落点 a 到目标 b 的剩余代价：walkRest + 比目标高出 fallSafe 以上的格 × hpTicks（W5R-S2；replay_fix_1121 A2 原在 Descents） */
    public static double rest(Vec3 a, Vec3 b, RouteContext c) {
        Tuning t = Tuning.get();
        return walkRest(a, b, c) + Math.max(0, a.y() - b.y() - t.m("fallSafe")) * t.m("hpTicks");
    }

    /** 风弹起跳的峰高（格，脚离起跳面）：Ballistics.windJumpPeak（作者本地标定）；delta = 起跳相对扔的 tick，MIN_VALUE = 只扔不跳 */
    public static double windPeak(int delta) {
        return Ballistics.windJumpPeak(delta);
    }

    // ---------------- 风弹起跳纯滑翔（O11-KO-4，docs/research/o11_ko_fix_1121.md） ----------------

    /**
     * 开翼那一 tick 脚离起跳面的高度、竖直速度、俯仰（[0] = windThrow 档 &lt; 3，[1] = 档 3；兵实测见研究稿），开翼后俯仰每 tick 转的度数；
     * 上升段的俯仰 = GlideHop.WIND_RISE_PITCH
     */
    static final double[] WIND_OPEN_Y = {1.86, 1.89}, WIND_OPEN_VY = {0.78, 1.36}, WIND_OPEN_PITCH = {89, 86};
    // WINDROUTE1228
    private static int windClass(double tier) { return tier >= 3 ? 1 : 0; }

    public static double windJumpTicks(Vec3 from, Vec3 landing, double tier) {
        WindArc arc = windArc(landing.y() - from.y(), tier);
        return arc == null ? Double.POSITIVE_INFINITY : arc.to(from, landing);
    }

    // WINDLEDGE1228 同一台面只推一次下落。
    static WindArc windArc(double rise, double tier) {
        if (!(rise > 0)) return null;
        int i = windClass(tier);
        double y = WIND_OPEN_Y[i], vy = WIND_OPEN_VY[i];
        var hit = DiveCut.contact(new Vec3(0, y, 0), new Vec3(0, vy, 0), rise, 0, Ballistics.ticksToLand(y, vy));
        return hit == null ? null : new WindArc(Ballistics.airSteer(hit.tick(), false), Ballistics.WIND_PREP + hit.tick());
    }

    record WindArc(double before, double ticks) {
        double to(Vec3 from, Vec3 landing) {
            double span = Vec3.horizontalDistance(from, landing);
            double side = Math.max(Math.abs(landing.x() - from.x()), Math.abs(landing.z() - from.z()));
            if (span > before && side * (span - before) >= span * (0.5 + Ballistics.BODY_HALF_WIDTH)) return Double.POSITIVE_INFINITY;
            return ticks;
        }
    }

    public static final double WIND_TURN = 6, WIND_REACH_MARGIN = 1;
    private static final double[] WG_PITCHES = {-20, -16, -12, -10, -8, -6, -4, -2, 0, 2, 4, 6, 8, 10, 14, 18, 24, 30, 40};
    private static final int WG_SPAN = 160;
    /** [起跳档类][俯仰][水平格]：开翼后、过顶按这一档恒定俯仰滑翔，第一次水平到这格的 tick（从开翼起）与那时脚离起跳面的高度 */
    private static final int[][][] WG_T = new int[2][WG_PITCHES.length][WG_SPAN];
    private static final double[][][] WG_Y = new double[2][WG_PITCHES.length][WG_SPAN];
    private record WindStep(double tick, double y, double z, double vy, double vz, double pitch) {
        double crossing(double plane) { return z + (plane - y) / vy * vz; }
        Vec3 pos(double plane) { return new Vec3(0, y - plane, z); }
        Vec3 vel() { return new Vec3(0, vy, vz); }
        WindStep blend(WindStep b, double f) {
            return new WindStep(tick + (b.tick - tick) * f, y + (b.y - y) * f, z + (b.z - z) * f,
                    vy + (b.vy - vy) * f, vz + (b.vz - vz) * f, pitch + (b.pitch - pitch) * f);
        }
    }
    private static final WindStep[][][] WG_DOWN = new WindStep[2][WG_PITCHES.length][];

    static {
        for (int c = 0; c < 2; c++)
            for (int k = 0; k < WG_PITCHES.length; k++) {
                java.util.Arrays.fill(WG_T[c][k], Integer.MAX_VALUE);
                double[] v = {0, WIND_OPEN_VY[c], 0};
                double y = WIND_OPEN_Y[c], z = 0, pitch = WIND_OPEN_PITCH[c];
                int next = 1;
                WG_T[c][k][0] = 0;
                WG_Y[c][k][0] = y;
                List<WindStep> down = new ArrayList<>();
                for (int t = 1; t <= 600; t++) {
                    double want = v[1] > 0 ? GlideHop.WIND_RISE_PITCH : WG_PITCHES[k];
                    pitch += Math.clamp(want - pitch, -WIND_TURN, WIND_TURN);
                    Ballistics.glideStep(v, 0, pitch);
                    y += v[1];
                    z += Math.hypot(v[0], v[2]);
                    while (next < WG_SPAN && z >= next) { WG_T[c][k][next] = t; WG_Y[c][k][next] = y; next++; }
                    if (v[1] < 0) down.add(new WindStep(t, y, z, v[1], v[2], pitch));
                }
                WG_DOWN[c][k] = down.toArray(WindStep[]::new);
            }
    }

    /**
     * 风弹起跳开翼（按 windThrow 档的实测开翼状态）、上升段转向平视、过顶后恒定俯仰滑到水平 span 格、那时还高出落点那一层（dy = 落点 − 起跳面）
     * WIND_REACH_MARGIN 的最少 tick（从开翼起）；够不着为 ∞
     */
    public static double windGlideTicks(double span, double dy, double windTier) {
        int s = (int) Math.ceil(Math.max(0, span)), c = windClass(windTier), k = windGlidePitch(s, dy, c);
        return k < 0 ? Double.POSITIVE_INFINITY : WG_T[c][k][s];
    }

    /** W4T-L2：windGlideTicks 选中那一档的滑翔线，[i] = 水平 i 格处脚离起跳面的高度（i = 0..ceil(span)）；够不着为 null */
    public static double[] windGlideLine(double span, double dy, double windTier) {
        int s = (int) Math.ceil(Math.max(0, span)), c = windClass(windTier), k = windGlidePitch(s, dy, c);
        return k < 0 ? null : java.util.Arrays.copyOf(WG_Y[c][k], s + 1);
    }

    private static int windGlidePitch(int s, double dy, int c) {
        if (s >= WG_SPAN) return -1;
        int best = -1;
        for (int k = 0; k < WG_PITCHES.length; k++)
            if (WG_Y[c][k][s] >= dy + WIND_REACH_MARGIN && WG_T[c][k][s] != Integer.MAX_VALUE && (best < 0 || WG_T[c][k][s] < WG_T[c][best][s])) best = k;
        return best;
    }

    // WINDGLIDE1228
    private static WindStep windStep(WindStep[] down, double height, double plane, double minZ) {
        int lo = 0, hi = down.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            WindStep p = down[mid];
            if (p.y() > height || p.z() < minZ && p.z() + DiveCut.dropDrift(p.vz(), p.vy(), p.y() - plane) < minZ) lo = mid + 1;
            else hi = mid;
        }
        return lo < down.length ? down[lo] : null;
    }

    static double windGlideTravel(double span, RouteContext c) {
        double dy = c.dy();
        int mode = windClass(c.tiers.wind());
        if (windGlidePitch((int) Math.ceil(Math.max(0, span)), dy, mode) < 0) return Double.POSITIVE_INFINITY;
        WindStep[][] rows = WG_DOWN[mode];
        Vec3 goal = new Vec3(0, 0, span);
        int near = -1;
        double shortZ = 0;
        for (int k = rows.length - 1; k >= 0; k--) {
            WindStep hit = windStep(rows[k], dy, dy, 0);
            if (hit == null) continue;
            double z = hit.crossing(dy);
            if (z < span) { near = k; shortZ = z; continue; }
            double f = near < 0 ? 0 : (z - span) / (z - shortZ);
            if (c.launch != null && c.launch.chest()) {
                double hp = Double.isNaN(c.cutHp) ? c.hp : c.cutHp, safe = Tuning.get().m("fallSafe");
                double cap = hp >= DiveCut.DIVE_HP ? DiveCut.DIVE_MAX : safe;
                WindStep cut = windStep(rows[f > 0.5 ? near : k], dy + cap, dy, span - GlideHop.REACH_MISS);
                if (cut != null && cut.y() > dy) {
                    var drop = DiveCut.zoneDrop(cut.pos(dy), cut.vel(), goal, hp, safe, true);
                    if (drop != null && Vec3.horizontalDistance(drop.land(), goal) <= GlideHop.REACH_MISS)
                        return windFinish(c, cut.tick() + drop.contact().tick(), Vec3.horizontalDistance(drop.land(), goal));
                }
            }
            double start = dy + GlideHop.FLARE_ABOVE;
            WindStep at = windStep(rows[k], start, dy, 0);
            if (near >= 0) at = at.blend(windStep(rows[near], start, dy, 0), f);
            var sim = GlideHop.simulate(at.pos(dy), at.vel(), 0, at.pitch(), 0, goal, GlideHop.REACH_HORIZON, (a, b, margin) -> b.y() >= 0);
            if (sim.arrived() && sim.arriveVy() >= GlideHop.SAFE_VY) return windFinish(c, at.tick() + sim.ticks(), sim.miss());
            break;
        }
        return Double.POSITIVE_INFINITY;
    }

    private static double windFinish(RouteContext c, double air, double miss) {
        Tuning t = Tuning.get();
        return time(Prim.WIND_JUMP, 1, c) + air * t.timeFactor(c.tiers.glide()) + time(Prim.SPRINT, miss, c) * t.m("walkDetour");
    }

    // ---------------- 珍珠弹道（W3 I5：打分与执行同一个解） ----------------

    /** 出手那一 tick：眼睛位置、扔的人的移动（站地时竖直分量已按原版记 0） */
    public record Release(Vec3 eye, Vec3 motion) {
        /** 脚在 feet、离脚下 rise 格高（竖直速度≈0）、不动 */
        public static Release standing(Vec3 feet, double rise) {
            return new Release(feet.add(new Vec3(0, rise + EYE, 0)), Vec3.ZERO);
        }
    }

    /** 一条弹道：出手 yaw / pitch、飞到落点那一层的 tick */
    public record PearlArc(double yaw, double pitch, double ticks) {}

    /** 站立眼高 */
    public static final double EYE = 1.62;

    /** W3 I5 */
    public static PearlArc pearlFlight(Release from, Vec3 to, int arc) {
        List<PearlArc> all = pearlArcs(from, to, arc + 1);
        return all.size() > arc ? all.get(arc) : null;
    }

    /** W3 I5 */
    public static List<PearlArc> pearlArcs(Release from, Vec3 to, int max) {
        Vec3 delta = to.sub(from.eye());
        double horizontal = delta.horizontalLength();
        Vec3 forward = horizontal > .01 ? new Vec3(delta.x() / horizontal, 0, delta.z() / horizontal) : Vec3.ZERO;
        Vec3 target = delta.add(forward.scale(Ballistics.PEARL_SPEED * .5));
        Vec3 v = from.motion();
        List<PearlArc> out = new ArrayList<>(max);
        for (double[] a : Ballistics.pearlAims(target.x(), target.y() + Ballistics.PEARL_EYE_DROP, target.z(), v.x(), v.y(), v.z(), max))
            out.add(new PearlArc(a[0], a[1], a[2]));
        return out;
    }

    /**
     * 珍珠飞行 tick（W3 I5 的最平一条，站地不动出手）：脚离起点 rise 格高处扔到 to（脚的位置）。
     * exact = false 时按整格（水平, 高差）查表（排序用）；true 时按原值精确解。够不着为 ∞
     */
    public static double pearlFlight(Vec3 from, double rise, Vec3 to, boolean exact) {
        double d = to.sub(from).horizontalLength();
        double dy = to.y() - from.y();
        if (exact || !(rise >= 0 && rise < 15)) return solve(d, dy, rise);
        long key = (Math.round(d) * 1024 + Math.round(dy) + 512) * 64 + Math.round(rise * 4);
        Double memo = PEARL.get(key);
        if (memo != null) return memo;
        double v = solve(Math.round(d), Math.round(dy), rise);
        synchronized (PEARL) {
            if (PEARL.size() < 16384) PEARL.put(key, v);
        }
        return v;
    }

    private static double solve(double d, double dy, double rise) {
        PearlArc a = pearlFlight(Release.standing(Vec3.ZERO, rise), new Vec3(d, dy, 0), 0);
        return a == null ? Double.POSITIVE_INFINITY : a.ticks();
    }

    private static final Map<Long, Double> PEARL = new HashMap<>();
}
