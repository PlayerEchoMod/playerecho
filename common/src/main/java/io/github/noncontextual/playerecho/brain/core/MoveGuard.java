package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.List;

/**
 * 输入层的后果检查（design/end_campaign.md §2.0）：一帧移动键写出去之前，按原版玩家运动往后推到落地或 HORIZON tick，
 * 判这一帧会不会让身体掉进虚空、摔超过本兵的安全落差、碰进危险方块；不安全就依次去掉跳、疾跑、前进（及会把身体带出去的侧移），
 * 每去一项重推，直到安全；全去掉还不安全（已经在掉）不干预。纯函数，世界只经 {@link World} 读。
 *
 * <p>一 tick 的顺序照 1.21.11 字节码（build/mg-audit/*.txt，javap）：LivingEntity.tickMovement 先把 |v| &lt; 0.003 的分量清零、
 * 在地上按着跳就 jump（vy = max(0.42, vy)，疾跑再加朝向 0.2）；travelMidAir 取起步时脚下方块滑度 f（空中 1），
 * 加速度 = 地面 移速 × 0.21600002 / f³（移速 0.1，疾跑 × 1.3）/ 空中 0.02（疾跑 0.026），按朝向转进速度；
 * Entity.move 先潜行贴边（PlayerEntity.adjustMovementForSneaking），再方块碰撞（Y 先，X / Z 大的先，Direction.getCollisionOrder）
 * 与上台阶（Entity.adjustMovementForCollisions 的 collectStepHeights，迈步 0.6）；横向撞上的分量速度清零、竖直撞上 vy 清零，
 * onGround = 竖直撞上且这一 tick 往下走；下落距离累加这一 tick 实际下移（含落地那一 tick，Entity.fall）；
 * 最后 vy = (vy − 0.08) × 0.98、水平 × f × 0.91。
 *
 * <p>按键持续：这一帧的键在第 1 tick 按下；之后人在空中时一直按住（真人一次起跳 / 走下边的按键持续，不假设之后会改键），
 * 回到地上就松开滑到停（GROUND_HOLD：地面上下一 tick 会重新决定，等同身体扫掠 BodySweep 的"按 1 tick 再松开"）。
 * 有计划落点的帧离地后松开（技能自己在空中修方向）。
 */
public final class MoveGuard {
    /** 玩家碰撞箱半宽、高、迈步高度 */
    public static final double HALF = 0.3, HEIGHT = 1.8;
    public static final float STEP = 0.6f;
    /** 推演上限（tick） */
    public static final int HORIZON = 20;
    /** 到上限还在空中时，松键接着推的上限（只为分清落点：虚空 / 摔伤 / 水） */
    public static final int TAIL = 100;
    /** 地面上按住这一帧的键几 tick（之后松开滑到停） */
    public static final int GROUND_HOLD = 1;
    /** 计划落点相符的容差：水平、竖直（格，design §2.0） */
    public static final double LAND_XZ = 1.5, LAND_Y = 1.0;
    /** 计划落点格的高差容差（上 / 下半格） */
    public static final double CELL_Y = 0.5;
    /**
     * 寻路走下去（path.down）计划下落至少几格时不核对落点位置、只核对落点能站（v3_fixes_1105 R5-9 修订）：地面推演只按一拍 W、离地后全程按住，
     * 6 格下落的推演落点不是差一列就是冲过头（实测偏 0.6–1.7 格），按落点格核对几乎落不进计划列；1 格台阶照旧按格核对（AC-MOVE-GUARD-1）
     */
    public static final double DROP_LOOSE = 2;
    public static final double JUMP = 0.42, SPRINT_JUMP = 0.2, GRAVITY = 0.08, DRAG_Y = 0.98, DRAG_XZ = 0.91;
    public static final float GROUND_K = 0.21600002f, AIR = 0.02f, AIR_SPRINT = 0.025999999f;
    public static final double SPRINT_MUL = 1.3, SLIP = 0.6;
    private static final double EPS = 1.0E-7;
    /** 落点 / 停点碰撞箱每边缩进多少还要有支撑（执行代理代定，end_campaign §2.0，待 AI 助手审） */
    public static final double RIM = 0.1;

    private MoveGuard() {}

    /** 宿主的世界查询（Minecraft 适配在 mech 包；单元测试用假世界） */
    public interface World {
        /** 与盒 [x0, x1] × [y0, y1] × [z0, z1] 相交（含擦边）的方块碰撞箱，世界坐标 {minX, minY, minZ, maxX, maxY, maxZ}，追加到 out */
        void boxes(double x0, double y0, double z0, double x1, double y1, double z1, List<double[]> out);

        /** 方块滑度（Block.getSlipperiness）；空气按 0.6 */
        default double slip(int x, int y, int z) {
            return SLIP;
        }

        /** 这一格进去会受伤 / 卡住（Moves.danger 同一张表：岩浆、火、营火、仙人掌……） */
        default boolean danger(int x, int y, int z) {
            return false;
        }

        /** 身体碰到水（入水不摔、推演到此为止） */
        default boolean water(int x, int y, int z) {
            return false;
        }

        /** 可攀爬格（梯子 / 藤 / 脚手架）：脚格进去原版就抓住、不再下坠，推演到此为止、算安全（ac_nav_ladder 11-04：从梯子顶迈下去被推演成掉到井底） */
        default boolean climbable(int x, int y, int z) {
            return false;
        }

        /** 跟首领过门时放开的门格（PortalFollow）：身体碰到就传送，推演到此为止、算安全（门下是岩浆也一样，portal_follow_2 §3.3） */
        default boolean portal(int x, int y, int z) {
            return false;
        }

        /** 脚落在 (x, y, z) 这一格时摔落减伤（水、粉雪、蛛网、干草 / 蜂蜜 / 黏液、床） */
        default boolean cushion(int x, int y, int z) {
            return false;
        }

        /** 世界底部（脚低于它 = 虚空；VoidZones.bottom） */
        double bottom();
    }

    /** 一帧的移动键：forward −1/0/1 = S/不按/W，strafe −1/0/1 = D/不按/A；stopSprint = 第 1 tick 松 W（原版只松疾跑键停不下疾跑） */
    public record Keys(int forward, int strafe, boolean jump, boolean sprint, boolean sneak, boolean stopSprint) {
        public Keys(int forward, int strafe, boolean jump, boolean sprint, boolean sneak) {
            this(forward, strafe, jump, sprint, sneak, false);
        }

        public boolean moves() {
            return forward != 0 || strafe != 0 || jump;
        }

        public Keys noJump() {
            return new Keys(forward, strafe, false, sprint, sneak, stopSprint);
        }

        Keys noSprint(boolean sprinting) {
            return new Keys(forward, strafe, jump, false, sneak, sprinting && forward > 0);
        }

        Keys noForward() {
            return new Keys(0, strafe, jump, false, sneak, false);
        }

        Keys noStrafe() {
            return new Keys(forward, 0, jump, false, sneak, false);
        }

        /** 日志用 ASCII：W / S / A / D、J = 跳、R = 疾跑键、N = 潜行、!W = 第 1 tick 松 W 停疾跑 */
        @Override
        public String toString() {
            StringBuilder b = new StringBuilder();
            if (forward > 0) b.append('W');
            if (forward < 0) b.append('S');
            if (strafe > 0) b.append('A');
            if (strafe < 0) b.append('D');
            if (jump) b.append('J');
            if (sprint) b.append('R');
            if (sneak) b.append('N');
            if (stopSprint) b.append("!W");
            return b.length() == 0 ? "-" : b.toString();
        }
    }

    /**
     * 身体此刻：脚的位置、速度（上一 tick 摩擦之后）、着地、已摔距离、朝向（度，原版约定 yaw 0 = +z）、客户端疾跑标志；
     * speed = 移速属性（不含疾跑，默认 0.1）；inputK = 用物品的输入系数（1 = 不减）；sneakK = 潜行系数（默认 0.3）
     */
    public record Body(double x, double y, double z, double vx, double vy, double vz, boolean onGround, double fall, float yaw,
                       boolean sprinting, double speed, double inputK, double sneakK) {
        public Body(double x, double y, double z, double vx, double vy, double vz, boolean onGround, double fall, float yaw, boolean sprinting) {
            this(x, y, z, vx, vy, vz, onGround, fall, yaw, sprinting, 0.1, 1, 0.3);
        }
    }

    /** EDGE = 落 / 停在边上、碰撞箱缩进 RIM 之后脚下就没东西（只靠边挂着，下一步一推就掉；GameTest 实测落在桥头外 0.06 格再起跳掉下去） */
    public enum Kind { SAFE, VOID, FALL, DANGER, EDGE }

    /** 推演结果：落地 / 掉出 / 到上限时的位置、用了几 tick、那时的下落距离 */
    public record Outcome(Kind kind, Vec3 end, int ticks, double fall) {
        public boolean safe() {
            return kind == Kind.SAFE;
        }

        @Override
        public String toString() {
            return String.format(java.util.Locale.ROOT, "%s@(%.1f,%.1f,%.1f) t%d fall%.1f", kind, end.x(), end.y(), end.z(), ticks, fall);
        }
    }

    /**
     * 技能申请里的计划：落点（下高处、跳坑、困住时的跳下），或 land = null 的飞行段（鞘翅、风弹起飞，推演模型管不到）。
     * hold = 离地后照旧按住这一帧的键（寻路走下去 / 跳坑在空中一直朝路点按 W）；下高处离地后由技能自己修方向，推演里松开
     */
    public record Plan(Vec3 land, String why, boolean hold) {
        public static final String ROUTE_YIELD_SOURCE = "routeYieldSource";
        /** 寻路走下去（StepExecutor）的计划名 */
        public static final String PATH_DOWN = "path.down";

        public static Plan land(Vec3 at, String why) {
            return new Plan(at, why, false);
        }

        public static Plan path(Vec3 at, String why) {
            return new Plan(at, why, true);
        }

        public static Plan flight(String why) {
            return new Plan(null, why, true);
        }

        public boolean flight() {
            return land == null;
        }

        /** 推演着地点在计划落点那一格里（同一列、高差 CELL_Y 内） */
        boolean inCell(Outcome o) {
            if (land == null) return true;
            return Math.floor(o.end().x()) == Math.floor(land.x()) && Math.floor(o.end().z()) == Math.floor(land.z()) && Math.abs(o.end().y() - land.y()) <= CELL_Y;
        }

        /** 推演落点与计划落点相符（水平 LAND_XZ、高差 LAND_Y 内） */
        boolean matches(Outcome o) {
            if (land == null) return true;
            return Math.hypot(o.end().x() - land.x(), o.end().z() - land.z()) <= LAND_XZ && Math.abs(o.end().y() - land.y()) <= LAND_Y;
        }
    }

    /** 检查结果：最终用的键、原键的推演、最终键的推演、改没改 */
    public record Verdict(Keys keys, Outcome before, Outcome after, boolean changed) {}

    /**
     * 后果检查：原键安全（或不安全但落点与计划相符）照原样；否则依次去掉跳、疾跑、前进、侧移，第一组安全 / 相符的键就用它；
     * 全去掉还不行不干预（返回原键，changed = false）
     */
    public static Verdict guard(World w, Body b, Keys k, Plan plan, int maxFall) {
        return guard(w, b, k, plan, maxFall, 0);
    }

    /** approvedFall = 寻路本 tick 放行的落差（BotInput.approvedFall，0 = 按 maxFall）：path.down 计划下落 ≥ DROP_LOOSE 时推演下落距离不得超过它 */
    public static Verdict guard(World w, Body b, Keys k, Plan plan, int maxFall, int approvedFall) {
        return guard(w, b, k, plan, maxFall, approvedFall, false);
    }

    /** A real Drop deferred by the short cliff probe must not regain rejected keys when every alternative is unsafe. */
    public static Verdict guardDrop(World w, Body b, Keys k, Plan plan, int maxFall, int approvedFall) {
        return guard(w, b, k, plan, maxFall, approvedFall, true);
    }

    private static Verdict guard(World w, Body b, Keys k, Plan plan, int maxFall, int approvedFall, boolean deferredDrop) {
        boolean holdAir = plan == null || plan.hold();
        boolean loose = plan != null && plan.land() != null && Plan.PATH_DOWN.equals(plan.why()) && b.y() + b.fall() - plan.land().y() >= DROP_LOOSE - 1e-6;
        double cap = loose ? Math.max(maxFall, approvedFall) : 0;
        Outcome o0 = simulate(w, b, k, holdAir, maxFall);
        if (ok(w, o0, plan, loose, cap)) return new Verdict(k, o0, o0, false);
        List<Keys> ladder = new ArrayList<>(4);
        Keys c = k;
        if (c.jump) ladder.add(c = c.noJump());
        if (c.sprint || b.sprinting() && c.forward > 0) ladder.add(c = c.noSprint(b.sprinting()));
        if (c.forward != 0) ladder.add(c = c.noForward());
        if (c.strafe != 0) ladder.add(c = c.noStrafe());
        Keys soft = null;
        Outcome softO = null;
        Outcome last = o0;
        for (Keys t : ladder) {
            Outcome o = simulate(w, b, t, holdAir, maxFall);
            last = o;
            if (ok(w, o, plan, loose, cap)) return new Verdict(t, o0, o, true);
            if (soft == null && o.kind() == Kind.EDGE) {
                soft = t;
                softO = o;
            }
        }
        // These are the same already-simulated alternatives; zero keys cannot undo existing momentum.
        if (deferredDrop) return new Verdict(c, o0, last, !c.equals(k));
        // 没有一组完全安全：原键会掉 / 摔 / 碰危险格，或原键是起跳且只落在边上时，退而用第一组"停在边上"的
        //（挂在桥头潜行着不动，好过朝虚空起跳；落点只压住边的跳，推演与实际差一点就是虚空——GameTest ac_move_guard_1 的掉落都是这样）
        if (soft != null && (o0.kind() != Kind.EDGE || k.jump() && !soft.jump())) return new Verdict(soft, o0, softO, true);
        return new Verdict(k, o0, o0, false);
    }

    /**
     * 带计划的帧本来就要走到边上（下高处走向出口、跳坑跑到起跳点）：停在边上（没离地）不算不安全；真离地以后（跳起、走下去），不论落在边上还是会摔，
     * 推演的着地点都要在计划落点那一格里（高差半格内）才放行（end_campaign §2.0 guard-fix；原来对落在边上的结果不核对落点，b14-fix2 给路径上跳带计划后
     * AC-MOVE-GUARD-1 台阶边的兵因此跳了下去）。虚空、危险格一律拦。loose = path.down 计划下落 ≥ DROP_LOOSE：下落距离不超过 cap、
     * 着地点在计划落点那一格或能站稳（碰撞箱缩进 RIM 后脚下有方块：落地了、不是挂在边上）就放行，不再要求贴近计划格（R5-9 修订）
     */
    private static boolean ok(World w, Outcome o, Plan plan, boolean loose, double cap) {
        if (o.safe()) return true;
        if (plan == null || o.kind() == Kind.VOID || o.kind() == Kind.DANGER) return false;
        if (o.kind() == Kind.EDGE && o.fall() < 1e-6) return true;
        // 下高处的计划落下（它在半空自己扔珍珠 / 放水 / 开鞘翅，落点格由 DescendProbe 核过）：着地点在计划落点附近（plan.matches）就是照计划在落，
        // 不要求正好是那一格——几十格的落差里走下边缘那点水平速度就够漂开一格（作者 11-15 录像回放：离地 150 格的台面，原来按"不在计划格里"拦下前进，
        // 兵在出口边上站到推进契约判卡死，一个也下不去）；推演到头还在半空、正落在那一列上的同样放行。
        if (plan.land() != null && plan.why() != null && plan.why().startsWith("descend.") && o.kind() == Kind.FALL
                && (plan.matches(o) || o.ticks() >= HORIZON + TAIL && o.end().y() > plan.land().y() + CELL_Y
                        && Math.hypot(o.end().x() - plan.land().x(), o.end().z() - plan.land().z()) <= LAND_XZ)) return true;
        if (!loose) return plan.inCell(o);
        return o.fall() <= cap + 1e-6 && (plan.inCell(o) || !rim(w, o.end().x(), o.end().y(), o.end().z()));
    }

    /** 按 k 推演（holdAir = 空中一直按住这一帧的键）；maxFall = 安全落差（格），下落距离 ≥ maxFall + 1 落在不减伤的地方算 FALL（原版 3 格时即"会掉血"） */
    public static Outcome simulate(World w, Body b, Keys k, boolean holdAir, int maxFall) {
        return simulate(w, b, k, holdAir, GROUND_HOLD, maxFall, null);
    }

    /**
     * 起跳包络用（LedgeGuard）：按 k 推演（空中一直按住）到落地或 HORIZON，起点与每 tick 的身体中心水平位置写进 xs / zs，返回点数（≤ HORIZON + 1）
     */
    public static int flight(World w, Body b, Keys k, int maxFall, double[] xs, double[] zs) {
        List<double[]> trace = new ArrayList<>(HORIZON);
        simulate(w, b, k, true, GROUND_HOLD, maxFall, trace);
        int n = 0;
        xs[n] = b.x();
        zs[n++] = b.z();
        for (double[] t : trace) {
            if (n >= xs.length) break;
            xs[n] = t[0];
            zs[n++] = t[2];
        }
        return n;
    }

    /** groundHold = 地面上按住几 tick；trace 非 null 时每 tick 追加 {x, y, z, vx, vy, vz, onGround}（单元测试逐 tick 对照） */
    static Outcome simulate(World w, Body b, Keys k, boolean holdAir, int groundHold, int maxFall, List<double[]> trace) {
        double x = b.x(), y = b.y(), z = b.z(), vx = b.vx(), vy = b.vy(), vz = b.vz(), fall = b.fall();
        boolean onGround = b.onGround(), sprinting = b.sprinting(), held = true, airborne = !onGround;
        double bottom = w.bottom();
        boolean dangerStart = touches(w, x, y, z, onGround, true);
        double rad = b.yaw() * 0.017453292f;
        double sin = Math.sin(rad), cos = Math.cos(rad);
        List<double[]> buf = new ArrayList<>();
        for (int t = 1; t <= HORIZON; t++) {
            if (t > 1) held = held && (!onGround ? holdAir : t <= groundHold);
            int fwd = held ? k.forward : 0, str = held ? k.strafe : 0;
            if (t == 1 && k.stopSprint) fwd = 0;
            // 潜行一直按着（靠边潜行是持续的按住，不是这一帧的一下）
            boolean sneak = k.sneak;
            // 疾跑：按着 W 且（按疾跑键或已在疾跑）、不潜行；松 W 即停（ClientPlayerEntity.shouldStopSprinting）
            sprinting = fwd > 0 && !sneak && (held && k.sprint || sprinting);
            // LivingEntity.tickMovement：小速度清零、起跳
            if (Math.abs(vx) < 0.003) vx = 0;
            if (Math.abs(vy) < 0.003) vy = 0;
            if (Math.abs(vz) < 0.003) vz = 0;
            if (held && k.jump && onGround) {
                vy = Math.max(JUMP, vy);
                if (sprinting) {
                    vx += -Math.sin(rad) * SPRINT_JUMP;
                    vz += Math.cos(rad) * SPRINT_JUMP;
                }
            }
            // travelMidAir：起步时脚下的滑度
            float f = onGround ? (float) w.slip(floor(x), floor(y - 0.500001), floor(z)) : 1f;
            double accel = onGround ? (float) (b.speed() * (sprinting ? SPRINT_MUL : 1)) * (GROUND_K / (f * f * f)) : sprinting ? AIR_SPRINT : AIR;
            double[] in = input(fwd, str, sneak, b.inputK(), b.sneakK());
            if (in[0] != 0 || in[1] != 0) {
                double ix = in[0] * accel, iz = in[1] * accel;
                vx += ix * cos - iz * sin;
                vz += iz * cos + ix * sin;
            }
            double mx = vx, my = vy, mz = vz;
            if (sneak && my <= 0 && standing(w, x, y, z, onGround, fall)) {
                double[] c = sneakClip(w, x, y, z, mx, mz);
                mx = c[0];
                mz = c[1];
            }
            double[] r = collide(w, x, y, z, mx, my, mz, onGround, buf);
            x += r[0];
            y += r[1];
            z += r[2];
            boolean hx = mx != r[0], hz = mz != r[2], vert = my != r[1];
            onGround = vert && my < 0;
            if (hx) vx = 0;
            if (hz) vz = 0;
            if (vert) vy = 0;
            if (r[1] < 0) fall -= r[1];
            vy = (vy - GRAVITY) * DRAG_Y;
            double g = f * 0.91f;
            vx *= g;
            vz *= g;
            if (!onGround) airborne = true;
            if (trace != null) trace.add(new double[]{x, y, z, vx, vy, vz, onGround ? 1 : 0});
            if (y < bottom) return new Outcome(Kind.VOID, new Vec3(x, y, z), t, fall);
            if (inWater(w, x, y, z) || inPortal(w, x, y, z) || w.climbable(floor(x), floor(y + 1e-4), floor(z))) return new Outcome(Kind.SAFE, new Vec3(x, y, z), t, 0);
            if (!dangerStart && touches(w, x, y, z, onGround, false)) return new Outcome(Kind.DANGER, new Vec3(x, y, z), t, fall);
            if (onGround && airborne) {
                boolean hurt = fall >= maxFall + 1 && !w.cushion(floor(x), floor(y + 0.01), floor(z));
                return new Outcome(hurt ? Kind.FALL : rim(w, x, y, z) ? Kind.EDGE : Kind.SAFE, new Vec3(x, y, z), t, fall);
            }
            if (onGround && !held && trace == null && Math.abs(vx) < 0.003 && Math.abs(vz) < 0.003)
                return new Outcome(rim(w, x, y, z) ? Kind.EDGE : Kind.SAFE, new Vec3(x, y, z), t, fall);
        }
        if (onGround) return new Outcome(Kind.SAFE, new Vec3(x, y, z), HORIZON, fall);
        // 到上限还在空中：松开所有键接着自由下落到落地 / 掉出（至多 TAIL tick），分清虚空、摔伤与落进水
        for (int t = 1; t <= TAIL; t++) {
            if (Math.abs(vx) < 0.003) vx = 0;
            if (Math.abs(vz) < 0.003) vz = 0;
            double my = vy;
            double[] r = collide(w, x, y, z, vx, vy, vz, false, buf);
            boolean vert = my != r[1];
            x += r[0];
            y += r[1];
            z += r[2];
            if (r[1] < 0) fall -= r[1];
            if (vx != r[0]) vx = 0;
            if (vz != r[2]) vz = 0;
            if (vert) vy = 0;
            vy = (vy - GRAVITY) * DRAG_Y;
            vx *= DRAG_XZ;
            vz *= DRAG_XZ;
            if (y < bottom) return new Outcome(Kind.VOID, new Vec3(x, y, z), HORIZON + t, fall);
            if (inWater(w, x, y, z) || inPortal(w, x, y, z) || w.climbable(floor(x), floor(y + 1e-4), floor(z))) return new Outcome(Kind.SAFE, new Vec3(x, y, z), HORIZON + t, 0);
            if (vert && my < 0) {
                boolean hurt = fall >= maxFall + 1 && !w.cushion(floor(x), floor(y + 0.01), floor(z));
                return new Outcome(hurt ? Kind.FALL : Kind.SAFE, new Vec3(x, y, z), HORIZON + t, fall);
            }
        }
        return new Outcome(fall >= maxFall + 1 ? Kind.FALL : Kind.SAFE, new Vec3(x, y, z), HORIZON + TAIL, fall);
    }

    /**
     * 键 → 移动输入 {sideways, forward}：方向单位化 × 0.98 × 用物品系数 × 潜行系数，再按 applyDirectionalMovementSpeedFactors
     * 乘 min(1, 长度 × sqrt(1 + (短/长)²))（与 InputTick.head 同一段）
     */
    static double[] input(int fwd, int str, boolean sneak, double inputK, double sneakK) {
        float x = str, y = fwd;
        float len = (float) Math.sqrt(x * x + y * y);
        if (len <= 0) return new double[]{0, 0};
        x /= len;
        y /= len;
        float k = 0.98f * (float) inputK;
        if (sneak) k *= (float) sneakK;
        x *= k;
        y *= k;
        float l = (float) Math.sqrt(x * x + y * y);
        if (l <= 1e-6f) return new double[]{0, 0};
        float ax = Math.abs(x / l), ay = Math.abs(y / l);
        float r = ay > ax ? ax / ay : ay / ax;
        float m = Math.min(1f, l * (float) Math.sqrt(1f + r * r)) / l;
        return new double[]{x * m, y * m};
    }

    // ---------------- 碰撞（Entity.adjustMovementForCollisions，方块碰撞箱按 AABB） ----------------

    /** 脚在 (x, y, z) 的碰撞箱按 (mx, my, mz) 移动、含上台阶后的实际位移 */
    static double[] collide(World w, double x, double y, double z, double mx, double my, double mz, boolean onGround, List<double[]> buf) {
        double[] box = {x - HALF, y, z - HALF, x + HALF, y + HEIGHT, z + HALF};
        if (mx == 0 && my == 0 && mz == 0) return new double[]{0, 0, 0};
        buf.clear();
        query(w, stretch(box, mx, my, mz), buf);
        double[] r = clip(mx, my, mz, box, buf);
        boolean hx = mx != r[0], hz = mz != r[2];
        boolean down = my != r[1] && my < 0;
        if ((down || onGround) && (hx || hz)) {
            double[] box2 = down ? offset(box, 0, r[1], 0) : box;
            double[] box3 = stretch(box2, mx, STEP, mz);
            if (!down) box3 = stretch(box3, 0, -9.999999747378752E-6, 0);
            List<double[]> list2 = new ArrayList<>();
            query(w, box3, list2);
            float collided = (float) r[1];
            for (float h : stepHeights(box2, list2, STEP, collided)) {
                double[] r2 = clip(mx, h, mz, box2, list2);
                if (r2[0] * r2[0] + r2[2] * r2[2] > r[0] * r[0] + r[2] * r[2]) {
                    double d = box[1] - box2[1];
                    return new double[]{r2[0], r2[1] - d, r2[2]};
                }
            }
        }
        return r;
    }

    /** collectStepHeights：各碰撞箱的上下面减去 box 底面，落在 [0, step] 内、不等于已撞到的竖直位移，升序 */
    static float[] stepHeights(double[] box, List<double[]> list, float step, float collided) {
        float[] out = new float[list.size() * 2];
        int n = 0;
        for (double[] b : list) {
            for (double p : new double[]{b[1], b[4]}) {
                float g = (float) (p - box[1]);
                if (g < 0 || g == collided || g > step) continue;
                boolean dup = false;
                for (int i = 0; i < n && !dup; i++) dup = out[i] == g;
                if (!dup) out[n++] = g;
            }
        }
        float[] r = java.util.Arrays.copyOf(out, n);
        java.util.Arrays.sort(r);
        return r;
    }

    /** 逐轴裁位移：Y 先，再 |x| &lt; |z| 时 Z、X，否则 X、Z（Direction.getCollisionOrder） */
    static double[] clip(double mx, double my, double mz, double[] box, List<double[]> list) {
        if (list.isEmpty()) return new double[]{mx, my, mz};
        double ox = 0, oy = 0, oz = 0;
        if (my != 0) oy = maxOffset(1, offset(box, ox, oy, oz), list, my);
        if (Math.abs(mx) < Math.abs(mz)) {
            if (mz != 0) oz = maxOffset(2, offset(box, ox, oy, oz), list, mz);
            if (mx != 0) ox = maxOffset(0, offset(box, ox, oy, oz), list, mx);
        } else {
            if (mx != 0) ox = maxOffset(0, offset(box, ox, oy, oz), list, mx);
            if (mz != 0) oz = maxOffset(2, offset(box, ox, oy, oz), list, mz);
        }
        return new double[]{ox, oy, oz};
    }

    /** VoxelShapes.calculateMaxOffset（长方体）：另两轴重叠（各缩 1e-7）的箱，沿 axis 最多走多远 */
    static double maxOffset(int axis, double[] box, List<double[]> list, double d) {
        int a = (axis + 1) % 3, c = (axis + 2) % 3;
        for (double[] s : list) {
            if (Math.abs(d) < EPS) return 0;
            if (!(box[a] + EPS < s[a + 3] && box[a + 3] - EPS > s[a] && box[c] + EPS < s[c + 3] && box[c + 3] - EPS > s[c])) continue;
            if (d > 0 && box[axis + 3] - EPS <= s[axis]) d = Math.min(d, s[axis] - box[axis + 3]);
            else if (d < 0 && box[axis] + EPS >= s[axis + 3]) d = Math.max(d, s[axis + 3] - box[axis]);
        }
        return Math.abs(d) < EPS ? 0 : d;
    }

    // ---------------- 潜行贴边（PlayerEntity.adjustMovementForSneaking） ----------------

    /** isStandingOnSurface：着地，或已摔距离 &lt; 迈步高度且脚下 (迈步 − 已摔) 内有方块 */
    private static boolean standing(World w, double x, double y, double z, boolean onGround, double fall) {
        return onGround || fall < STEP && !spaceAround(w, x, y, z, 0, 0, STEP - fall);
    }

    private static double[] sneakClip(World w, double x, double y, double z, double dx, double dz) {
        double hx = Math.signum(dx) * 0.05, hz = Math.signum(dz) * 0.05;
        while (dx != 0 && spaceAround(w, x, y, z, dx, 0, STEP)) {
            if (Math.abs(dx) <= 0.05) {
                dx = 0;
                break;
            }
            dx -= hx;
        }
        while (dz != 0 && spaceAround(w, x, y, z, 0, dz, STEP)) {
            if (Math.abs(dz) <= 0.05) {
                dz = 0;
                break;
            }
            dz -= hz;
        }
        while (dx != 0 && dz != 0 && spaceAround(w, x, y, z, dx, dz, STEP)) {
            dx = Math.abs(dx) <= 0.05 ? 0 : dx - hx;
            if (Math.abs(dz) <= 0.05) {
                dz = 0;
                break;
            }
            dz -= hz;
        }
        return new double[]{dx, dz};
    }

    /** isSpaceAroundPlayerEmpty：碰撞箱平移 (dx, dz)、往下 h 格（各缩 1e-7）里没有方块 */
    private static boolean spaceAround(World w, double x, double y, double z, double dx, double dz, double h) {
        double[] q = {x - HALF + EPS + dx, y - h - EPS, z - HALF + EPS + dz, x + HALF - EPS + dx, y, z + HALF - EPS + dz};
        List<double[]> list = new ArrayList<>();
        query(w, q, list);
        for (double[] s : list) if (overlap(q, s)) return false;
        return true;
    }

    // ---------------- 格查询 ----------------

    /** 身体（脚到头）碰到的格有危险格；着地时再看脚下那格（岩浆块）；start = 起点（已在里面的不算推演造成的） */
    private static boolean touches(World w, double x, double y, double z, boolean onGround, boolean start) {
        int x0 = floor(x - HALF + 1e-4), x1 = floor(x + HALF - 1e-4), z0 = floor(z - HALF + 1e-4), z1 = floor(z + HALF - 1e-4);
        int y0 = floor(y + 1e-4) - (onGround ? 1 : 0), y1 = floor(y + HEIGHT - 1e-4);
        for (int bx = x0; bx <= x1; bx++) for (int bz = z0; bz <= z1; bz++) for (int by = y0; by <= y1; by++)
            if (w.danger(bx, by, bz)) return true;
        return false;
    }

    /** 碰撞箱每边缩进 RIM 后，脚下 0.5 格内没有方块（只靠边挂着）；起点就在边上的不算推演造成的，由调用方比较 */
    static boolean rim(World w, double x, double y, double z) {
        double[] q = {x - HALF + RIM, y - 0.5, z - HALF + RIM, x + HALF - RIM, y + 1e-4, z + HALF - RIM};
        List<double[]> list = new ArrayList<>();
        query(w, q, list);
        for (double[] s : list) if (overlap(q, s)) return false;
        return true;
    }

    private static boolean inWater(World w, double x, double y, double z) {
        int x0 = floor(x - HALF + 1e-4), x1 = floor(x + HALF - 1e-4), z0 = floor(z - HALF + 1e-4), z1 = floor(z + HALF - 1e-4);
        int y0 = floor(y + 1e-4), y1 = floor(y + 1);
        for (int bx = x0; bx <= x1; bx++) for (int bz = z0; bz <= z1; bz++) for (int by = y0; by <= y1; by++)
            if (w.water(bx, by, bz)) return true;
        return false;
    }

    private static boolean inPortal(World w, double x, double y, double z) {
        int x0 = floor(x - HALF + 1e-4), x1 = floor(x + HALF - 1e-4), z0 = floor(z - HALF + 1e-4), z1 = floor(z + HALF - 1e-4);
        int y0 = floor(y + 1e-4), y1 = floor(y + HEIGHT - 1e-4);
        for (int bx = x0; bx <= x1; bx++) for (int bz = z0; bz <= z1; bz++) for (int by = y0; by <= y1; by++)
            if (w.portal(bx, by, bz)) return true;
        return false;
    }

    private static void query(World w, double[] b, List<double[]> out) {
        w.boxes(b[0], b[1], b[2], b[3], b[4], b[5], out);
    }

    private static boolean overlap(double[] a, double[] b) {
        return a[0] < b[3] && a[3] > b[0] && a[1] < b[4] && a[4] > b[1] && a[2] < b[5] && a[5] > b[2];
    }

    private static double[] offset(double[] b, double dx, double dy, double dz) {
        return new double[]{b[0] + dx, b[1] + dy, b[2] + dz, b[3] + dx, b[4] + dy, b[5] + dz};
    }

    private static double[] stretch(double[] b, double dx, double dy, double dz) {
        return new double[]{b[0] + Math.min(0, dx), b[1] + Math.min(0, dy), b[2] + Math.min(0, dz), b[3] + Math.max(0, dx), b[4] + Math.max(0, dy), b[5] + Math.max(0, dz)};
    }

    static int floor(double v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }
}
