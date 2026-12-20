package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.data.NavParams;

/**
 * 路径跟随（docs/NAVIGATION.md §5、§6）：每 tick 由兵的真实位置推进路点，给出瞄准点、按键和要做的动作；
 * 不读写 Minecraft，动作由调用方翻译成按键。
 */
public final class PathFollow {
    public enum Action { NONE, OPEN, MINE, BRIDGE, PILLAR }

    /** 本 tick 的结果，对象复用 */
    public static final class Drive implements Cloneable {
        public double aimX, aimY, aimZ;
        public boolean forward, jump, sprint, sneak;
        /** 这一步是跳坑（PARKOUR）：疾跑、走位按键的悬崖判定不拦（要跑到边上起跳） */
        public boolean leap;
        /**
         * 4 格坑助跑不成（SprintJump.gap4 = ABORT：没在疾跑、太近、相位不对）：调用方停在坑边、记失败边重找；
         * 失败边 = 路点 leapFrom → leapFrom + 1（起跳格 → 落点）
         */
        public boolean leapAbort;
        public int leapFrom;
        /** 正退回 4 格坑的起步点（瞄的是身后的点）：调用方不按前面的直路长度走 */
        public boolean backing;
        /** TR1208 F4b：下一步要跳上一级、身上的水平速度偏出这一跳的方向：松开移动键刹住、朝下一格转头，不跳 */
        public boolean brake;
        /** TR1208 F4b：着地、下一步要跳上一级（脚到下一格站立面高于自动迈步） */
        public boolean jumpUp;
        /** 下一步是走下去（DESCEND）：输入层不替兵按靠边潜行 */
        public boolean down;
        /**
         * 这一步是走下去的一段（下一步是 DESCEND，或再下一步是 DESCEND，不看离下一步多远）：输入层每 tick 都带 path.down 计划（R5-9 修订：
         * down 的预下落段按水平 &lt; 0.8 判，兵被拦在 0.8 附近时逐 tick 进出，出的那几 tick 没有计划、退回零容差）
         */
        public boolean dropPlan;
        /** dropPlan 时的计划落点：DESCEND 那一格；预下落段是再下一步的 DESCEND 格（R5-9） */
        public double landX, landY, landZ;
        public boolean climb;
        public Action action;
        /** 动作的方块格 */
        public int ax, ay, az;
        /** 走到了最后一个路点 */
        public boolean done;
        /** 偏离、卡住或下一步在当前世界里不成立：要重找 */
        public boolean replan;
        /** 诊断：要求重找的原因（1 偏离、2 下一步不成立、3 做动作看门狗、4 走不近）；reset 清 */
        public int why;
        /** 诊断（research/airborne）：sprint = false 的原因，BotInput.WHY_NAMES 的编号（2 转弯、3 下落、4 水、5 紧挨危险格、6 攀爬）；reset 清 */
        public int noSprint;
        /** BRIDGE 动作所在的那一串共线、同高的搭路步一共几步（从下一个路点数起）与前进方向（正交单位向量）；连续倒退搭路用（AC-BRIDGE-5） */
        public int runLen, runDx, runDz;

        private Drive copy() {
            try {
                return (Drive) clone();
            } catch (CloneNotSupportedException impossible) {
                throw new AssertionError(impossible);
            }
        }

        void reset() {
            forward = jump = sprint = sneak = brake = jumpUp = leap = leapAbort = backing = down = dropPlan = climb = done = replan = false;
            why = noSprint = 0;
            action = Action.NONE;
            runLen = runDx = runDz = 0;
        }
    }

    private static final int LOOKAHEAD = 4;
    /** 4 格坑往回看几个路点找助跑段（两跳垫跳约 8 格） */
    static final int LEAP4_LOOK = 10;
    /** 宿主每 tick 在 tick 之前给：水平速度（上一 tick 摩擦之后）、客户端疾跑 */
    private double vx, vz;
    private boolean sprinting;
    /** 4 格坑助跑不够、正退回去重新起步：要退到离起跳边多远（格）；NaN = 没在退 */
    private double backTo = Double.NaN;
    private Drive drive = new Drive();
    /** 预测 / 实测记录的本段状态（route/ExecLog，M6） */
    public final io.github.noncontextual.playerecho.brain.control.route.ExecLog.Track exec = new io.github.noncontextual.playerecho.brain.control.route.ExecLog.Track();
    private Path path;
    private int index;
    private long revision;
    private double bestDist;
    private int stuckFor;
    /** 本 tick 只在转头对准（babel_fixes_1105.md §2）：没走近不计卡住；tick 用掉即清 */
    private boolean holding;
    /** 在做动作时的看门狗（AC-STUCK-3）：0.7.8 把"正在做动作"一直当作有进展，垫高原地小跳几千 tick 都不重找 */
    private double busyBest;
    private int busyFor;
    /** 垫高 PILLAR_WATCH tick 脚高没增加、别的动作 BUSY_WATCH tick 离下一个路点没走近，就要求重找 */
    static final int PILLAR_WATCH = 40, BUSY_WATCH = 240;
    /**
     * 搭路 / 阶梯 BRIDGE_WATCH tick 离下一个路点没走近也没放下一块就重找：要放的格被别的兵站着（AC-BRIDGE-14：柱顶朝相邻柱子搭阶梯，那一格有人，
     * 原地一动不动 240 tick 才重找）。正常搭一块最慢档 28 tick（AC-BRIDGE-8）
     */
    static final int BRIDGE_WATCH = 60;

    public void set(Path p) {
        revision++;
        path = p;
        index = 0;
        backTo = Double.NaN;
        bestDist = Double.POSITIVE_INFINITY;
        stuckFor = 0;
        busyFor = 0;
        busyBest = Double.NEGATIVE_INFINITY;
    }

    public static boolean TRACE_CLEAR = false;

    public void clear() {
        if (TRACE_CLEAR && path != null) new Throwable("PathFollow.clear").printStackTrace(System.out);
        path = null;
        revision++;
    }

    /** 下一次 tick 不计"走不近"（兵在原地转头对准路径方向） */
    public void hold() {
        holding = true;
    }

    public Path path() {
        return path;
    }

    public int index() {
        return index;
    }

    /** 当前路点之后还剩几个路点 */
    public int remaining() {
        return path == null ? 0 : path.size() - 1 - index;
    }

    /** 诊断：4 格坑退回重新起步的目标距离（NaN = 没在退） */
    public double backTo() {
        return backTo;
    }

    /** 宿主在 tick 之前给这一 tick 的水平速度与客户端疾跑（4 格坑助跑按它推演） */
    public void motion(double vx, double vz, boolean sprinting) {
        this.vx = vx;
        this.vz = vz;
        this.sprinting = sprinting;
    }

    public record Body(double x, double y, double z, boolean grounded, boolean water, boolean collided,
                       double vx, double vz, boolean sprinting, boolean hold) {}

    private record Cursor(Path path, int index, double backTo, double bestDist, int stuckFor, boolean holding,
                          double busyBest, int busyFor) {}

    private Cursor cursor() {
        return new Cursor(path, index, backTo, bestDist, stuckFor, holding, busyBest, busyFor);
    }

    private void restore(Cursor cursor) {
        path = cursor.path;
        index = cursor.index;
        backTo = cursor.backTo;
        bestDist = cursor.bestDist;
        stuckFor = cursor.stuckFor;
        holding = cursor.holding;
        busyBest = cursor.busyBest;
        busyFor = cursor.busyFor;
    }

    public final class Draft {
        private final Cursor after;
        private final Drive drive;
        private final Body body;
        private final long version;
        private final boolean held;

        private Draft(PathFollow detached, Body body) {
            this.after = detached.cursor();
            this.drive = detached.drive;
            this.body = body;
            this.version = revision;
            this.held = holding;
        }

        public Drive commit(Body actual) {
            if (revision != version || holding != held || !body.equals(actual)) return null;
            restore(after);
            motion(actual.vx, actual.vz, actual.sprinting);
            PathFollow.this.drive = drive;
            revision++;
            return drive;
        }
    }

    public Draft draft(BlockGrid grid, NavParams params, Body body) {
        Cursor before = cursor();
        if (before.path == null) return null;
        PathFollow detached = new PathFollow();
        detached.restore(before);
        detached.drive = drive.copy();
        detached.tick(grid, params, body);
        return new Draft(detached, body);
    }

    public Drive tick(BlockGrid grid, NavParams params, Body body) {
        if (body.hold) hold();
        motion(body.vx, body.vz, body.sprinting);
        return tick(grid, params, body.x, body.y, body.z, body.grounded, body.water, body.collided);
    }

    public Drive advance(BlockGrid grid, NavParams params, Body body, Drive prepared) {
        return prepared == null ? tick(grid, params, body) : prepared;
    }

    public Drive tick(BlockGrid g, NavParams p, double px, double py, double pz, boolean onGround, boolean inWater, boolean collided) {
        revision++;
        Drive d = drive;
        d.reset();
        boolean held = holding;
        holding = false;
        if (path == null) {
            d.done = true;
            return d;
        }
        int was = index;
        // 垫 / 搭的方块还没放出来的那一步不能算到了：垫高时跳到顶点离下一格节点不到 0.6，会被当成已经站上去，
        // 接着要在够不着的高度垫下一块，原地跳到天荒地老（4o①）
        int reach = Math.min(path.size() - 1, index + LOOKAHEAD);
        for (int k = index + 1; k <= reach; k++) {
            if (path.get(k).kind() == Moves.Kind.CLIMB) {
                reach = k;
                break;
            }
            if (pending(g, path.get(k))) {
                reach = k - 1;
                break;
            }
        }
        for (int j = reach; j > index; j--) {
            if (at(g, path.get(j), px, py, pz)) {
                index = j;
                break;
            }
        }
        if (index != was) {
            bestDist = Double.POSITIVE_INFINITY;
            stuckFor = 0;
            busyFor = 0;
            busyBest = Double.NEGATIVE_INFINITY;
        }
        if (index >= path.size() - 1) {
            d.done = true;
            return d;
        }
        if (Double.isNaN(backTo) && offPath(g, path, index, p.deviation(), px, py, pz, onGround)) {
            int k = rejoin(g, p, px, py, pz, onGround);
            if (k < 0) {
                d.replan = true;
                d.why = 1;
                return d;
            }
            if (k - 1 != index) {
                index = k - 1;
                bestDist = Double.POSITIVE_INFINITY;
                stuckFor = 0;
                busyFor = 0;
                busyBest = Double.NEGATIVE_INFINITY;
            }
        }
        Path.Step here = path.get(index), next = path.get(index + 1);
        aim(d, next);
        d.forward = true;
        boolean busy = action(g, p, d, here, next, px, py, pz);
        if (!busy && next.kind() == Moves.Kind.BRIDGE) busy = runAhead(g, d, here, next);
        if (!busy && !valid(g, here, next)) {
            d.replan = true;
            d.why = 2;
            return d;
        }
        if (!busy) {
            pull(g, p, d, px, py, pz);
            d.aimY = g.standY(PathSearch.floor(d.aimX), next.y(), PathSearch.floor(d.aimZ));
            boolean near = Moves.danger(g, next.x(), next.y(), next.z()) || Moves.danger(g, here.x(), here.y(), here.z());
            if (near) hug(d, here, next, px, pz);
            boolean preDrop = next.kind() != Moves.Kind.DESCEND && index + 2 < path.size() && path.get(index + 2).kind() == Moves.Kind.DESCEND;
            // R1126 H8：起点吸附在脚下低一格（站在缺口沿上、身体中心悬在缺口上，Navigator.start）时，按路点是平走的这一步对身体是走下去
            boolean leaves = drops(here, next) || onGround && py - d.aimY > STEP_UP;
            d.down = leaves || preDrop && horizontal(px, pz, next) < 0.8;
            d.dropPlan = leaves || preDrop;
            // 预下落段（下一步平走、再下一步走下去）的落点是再下一步那一格，不是同高的下一步（R5-9：计划高度 -51 vs 实际落到 -57）
            if (preDrop) {
                Path.Step drop = path.get(index + 2);
                d.landX = drop.x() + 0.5;
                d.landY = g.standY(drop.x(), drop.y(), drop.z());
                d.landZ = drop.z() + 0.5;
            } else if (d.dropPlan) {
                d.landX = d.aimX;
                d.landY = d.aimY;
                d.landZ = d.aimZ;
            }
        boolean up = (next.kind() == Moves.Kind.ASCEND || next.kind() == Moves.Kind.BREAK || next.kind() == Moves.Kind.STAIR);
            double hd = horizontal(px, pz, next);
            // 紧挨危险格时走、不疾跑：疾跑转弯甩出去的那点就够身体擦进营火 / 仙人掌那一格（台阶自动迈上 0.6 格，营火 0.44 高）
            int turn = turnsOrDrops(index + 1);
            d.sprint = !inWater && turn == 0 && !near;
            d.noSprint = inWater ? 4 : turn != 0 ? turn : near ? 5 : 0;
            // 上一格要跳，按脚的实际高度判：已经站到下一格的高度（上一跳落到了旁边同高的格上）还跳，空中按着 W 会飞过目标格
            //（0.8.0 part 12 ac_bridge_6：从首领同层的柱顶再跳一次、带着 0.16 格 / tick 飞出去，从 10.4 格摔下）。原版自动迈上 0.6 格。
            // 朝向 / 速度没对上时不跳由输入层的仲裁统一管（KeyArbiter.gate，跳带着朝下一格的方向）
            d.jump = onGround && (up && hd <= 1.3 && g.standY(next.x(), next.y(), next.z()) - py > STEP_UP || collided) || inWater && next.y() >= here.y();
            // 上一级之后要拐（哪怕 45°）：朝这一级走时不疾跑。疾跑跳一跳飞约 2 格，落点在下一格之外 1 格左右；路直着往上时落在更高一级的台阶面上没事，
            // 拐向边列时落到台阶外沿、接着走下侧面（fix/d1-exec，ac_d1_stair3 斜上到边列 t=115–131）。AI 助手 11-20 定的执行规则，待 O11 拟合
            if (up && !straightOn(index + 1)) {
                d.sprint = false;
                d.noSprint = 2;
            }
            // TR1208 F4b（trench_1208.md §8）
            d.jumpUp = onGround && up && g.standY(next.x(), next.y(), next.z()) - py > STEP_UP;
            if (d.jumpUp && slips(px, pz, next)) {
                d.brake = true;
                d.forward = d.jump = d.sprint = false;
                d.noSprint = 2;
            }
            int k4 = gap4Ahead();
            if (k4 >= 0) {
                // 4 格坑（O11 D1）：起跳格前同向同高的助跑段上就按 SprintJump.gap4 走：先垫一跳、落地下一 tick 带着速度再跳
                Path.Step from = path.get(k4 - 1), to = path.get(k4);
                int ux = Integer.signum(to.x() - from.x()), uz = Integer.signum(to.z() - from.z());
                double edge = (from.x() + 0.5 + 0.5 * ux - px) * ux + (from.z() + 0.5 + 0.5 * uz - pz) * uz;
                double along = vx * ux + vz * uz;
                SprintJump.Act a = onGround ? SprintJump.gap4(edge, along, sprinting) : SprintJump.Act.RUN;
                // 助跑不够（直走到坑边才规划这一跳、相位不对）：像人一样退回去重新起步——退到站着起步能过的点（SprintJump.startFrom），站稳了再转身跑
                if (Double.isNaN(backTo) && a == SprintJump.Act.ABORT) {
                    double b = SprintJump.startFrom(runUpRoom(g, from, ux, uz));
                    if (b > edge + 0.3) backTo = b;
                }
                if (!Double.isNaN(backTo) && onGround && Math.abs(along) < 0.05) {
                    // 停下来了：在退点 0.15 格内就转身起跑；退过头了就改用身后（离边更近一侧）最近的起步点
                    if (edge > backTo + 0.15) backTo = SprintJump.startFrom(edge);
                    if (Double.isNaN(backTo) || Math.abs(edge - backTo) < 0.15) {
                        backTo = Double.NaN;
                        a = SprintJump.gap4(edge, along, sprinting);
                    }
                }
                if (!Double.isNaN(backTo)) {
                    double ex = from.x() + 0.5 + 0.5 * ux, ez = from.z() + 0.5 + 0.5 * uz;
                    d.aimX = ux != 0 ? ex - ux * backTo : from.x() + 0.5;
                    d.aimZ = uz != 0 ? ez - uz * backTo : from.z() + 0.5;
                    d.aimY = from.y();
                    d.backing = true;
                    d.sprint = false;
                    d.noSprint = 0;
                    d.jump = false;
                    // 最后一小段放慢（离退点 0.5 格内只在偏差大于 0.12 时按，免得冲过头来回挪）
                    d.forward = Math.abs(edge - backTo) >= 0.15;
                } else {
                    d.leap = true;
                    d.sprint = true;
                    d.noSprint = 0;
                    d.jump = a == SprintJump.Act.JUMP;
                    d.leapAbort = a == SprintJump.Act.ABORT;
                    d.leapFrom = k4 - 1;
                    // 助跑段上瞄起跳格（垫跳的落点在它边上）；到了起跳格瞄落点
                    if (k4 - 1 > index) aimAt(d, from);
                }
            } else if (next.kind() == Moves.Kind.PARKOUR) {
                // 跳坑：疾跑着跑到起跳格的边上（沿跳的方向离格中心 ≥ 0.3）才起跳，起跳点越靠边跳得越远
                int ux = Integer.signum(next.x() - here.x()), uz = Integer.signum(next.z() - here.z());
                double along = (px - (here.x() + 0.5)) * ux + (pz - (here.z() + 0.5)) * uz;
                d.leap = true;
                d.sprint = true;
                d.jump = onGround && along >= 0.3;
            }
            if (next.kind() == Moves.Kind.CLIMB || Cell.has(g.cell(PathSearch.floor(px), PathSearch.floor(py), PathSearch.floor(pz)), Cell.CLIMB)) {
                d.climb = true;
                d.jump = next.y() > py + 0.05;
                d.down = next.y() < py - 0.05;
                d.sprint = d.sneak = false;
                d.noSprint = 6;
                // 从梯子顶往下：脚格还不是梯子格 = 站在梯子贴墙那片碰撞薄片的顶上（离格中心可能只差 0.08），一直往格中心走到掉进梯子格（ac_nav_ladder 11-04）
                boolean onTop = d.down && !Cell.has(g.cell(PathSearch.floor(px), PathSearch.floor(py), PathSearch.floor(pz)), Cell.CLIMB);
                d.forward = onTop || horizontal(px, pz, next) > 0.12;
            }
        }
        // C1b（combat_nav.md §6）：浮在水路步骤那一列上时竖直那一项不算（浮在水面上它永远不缩小，上浮时还在变大）
        double dist = horizontal(px, pz, next) + (next.kind() == Moves.Kind.SWIM && CombatNav.onSwimColumn(g, next.x(), next.y(), next.z(), py) ? 0 : Math.abs(py - g.standY(next.x(), next.y(), next.z())));
        if (busy) {
            // 垫高看脚高（跳起的最高点也算），别的动作看离下一个路点的距离
            boolean pillar = d.action == Action.PILLAR;
            double score = pillar ? Math.floor(py + 0.01) : -dist;
            if (score > busyBest + (pillar ? 0.5 : 0.05)) {
                busyBest = score;
                busyFor = 0;
            } else if (++busyFor >= (pillar ? PILLAR_WATCH : d.action == Action.BRIDGE ? BRIDGE_WATCH : BUSY_WATCH)) {
                busyFor = 0;
                busyBest = Double.NEGATIVE_INFINITY;
                d.replan = true;
                d.why = 3;
            }
            bestDist = Math.min(bestDist, dist);
            stuckFor = 0;
        } else if (dist < bestDist - 0.05) {
            bestDist = dist;
            stuckFor = 0;
        } else if (!Double.isNaN(backTo)) {
            stuckFor = 0;
        } else if (!held && ++stuckFor >= p.stuckTicks()) {
            stuckFor = 0;
            d.replan = true;
            d.why = 4;
        }
        return d;
    }

    /** 这一格还空着：放方块，按搭路的走法过去 */
    private boolean bridgeAt(Drive d, Path.Step here, Path.Step next, int x, int y, int z) {
        d.action = Action.BRIDGE;
        d.sneak = true;
        set(d, x, y, z);
        run(d, here, next);
        return true;
    }

    /**
     * 下一步的搭路块已经放好、人还没走上去（倒退时刚点完那一 tick）：同一串里后面还有没放的块就接着按搭路动作做那一块，不切回逐步走路
     * （否则会转身朝下一个路点走，再转回来，块与块之间停顿，AC-BRIDGE-5）
     */
    private boolean runAhead(BlockGrid g, Drive d, Path.Step here, Path.Step next) {
        int ux = next.x() - here.x(), uz = next.z() - here.z();
        if (Math.abs(ux) + Math.abs(uz) != 1) return false;
        Path.Step a = next;
        for (int i = index + 2; i < path.size(); i++) {
            Path.Step b = path.get(i);
            if (b.kind() != Moves.Kind.BRIDGE || b.y() != a.y() || b.x() - a.x() != ux || b.z() - a.z() != uz) return false;
            long e = b.edits()[0];
            int x = Moves.unpackX(e), y = Moves.unpackY(e), z = Moves.unpackZ(e);
            if (!Cell.floor(g.cell(x, y, z))) {
                return bridgeAt(d, here, next, x, y, z);
            }
            a = b;
        }
        return false;
    }

    /** 朝向 yaw 与目标偏航 want 相差不超过 tol 度（跨 ±180 按最短角；babel_fixes_1105.md §1 / §2） */
    public static boolean aligned(double yaw, double want, double tol) {
        return Angles.absDiff(yaw, want) <= tol;
    }

    /**
     * TR1208 F4b：此刻的水平速度（motion）相对「身体 → 下一格中心」的方向，横向分量或往回的分量不小于 JumpSim.LOOSE_SIDE（起跳时带着这么大的横向速度会漂出一格宽的台阶）
     */
    boolean slips(double px, double pz, Path.Step next) {
        double rx = next.x() + 0.5 - px, rz = next.z() + 0.5 - pz, len = Math.hypot(rx, rz);
        if (len < 1e-6) return false;
        double ux = rx / len, uz = rz / len;
        return Math.abs(vx * uz - vz * ux) >= JumpSim.LOOSE_SIDE || vx * ux + vz * uz <= -JumpSim.LOOSE_SIDE;
    }

    /** 原版玩家的自动迈步高度（LivingEntity.getStepHeight，generic.step_height 默认 0.6） */
    static final double STEP_UP = 0.6;

    /**
     * 连续倒退搭路（AC-BRIDGE-5）：从下一个路点起，同方向（正交）、同高、每步都是 BRIDGE 的一串有几步；方向 = here → next。
     * 已经放好的那几步也算（宏不中断），斜搭或方向一变就停
     */
    private void run(Drive d, Path.Step here, Path.Step next) {
        int ux = next.x() - here.x(), uz = next.z() - here.z();
        if (Math.abs(ux) + Math.abs(uz) != 1) return;
        int n = 0;
        Path.Step a = here;
        for (int i = index + 1; i < path.size(); i++) {
            Path.Step b = path.get(i);
            if (b.kind() != Moves.Kind.BRIDGE || b.y() != a.y() || b.x() - a.x() != ux || b.z() - a.z() != uz) break;
            n++;
            a = b;
        }
        d.runLen = n;
        d.runDx = ux;
        d.runDz = uz;
    }

    /** 下一步带动作时填 d.action；返回 true = 这一 tick 在做动作（不推进、不算卡住） */
    private boolean action(BlockGrid g, NavParams p, Drive d, Path.Step here, Path.Step next, double px, double py, double pz) {
        int door = Cell.has(g.cell(next.x(), next.y(), next.z()), Cell.DOOR) ? next.y() : Cell.has(g.cell(next.x(), next.y() + 1, next.z()), Cell.DOOR) ? next.y() + 1 : Integer.MIN_VALUE;
        if (door != Integer.MIN_VALUE) {
            d.action = Action.OPEN;
            set(d, next.x(), door, next.z());
            d.forward = horizontal(px, pz, next) > 2.0;
            return true;
        }
        switch (next.kind()) {
            case BREAK -> {
                for (long e : next.edits()) {
                    int x = Moves.unpackX(e), y = Moves.unpackY(e), z = Moves.unpackZ(e);
                    int c = g.cell(x, y, z);
                    boolean clear = cleared(c, y == next.y());
                    if (clear) continue;
                    // 先站到前一个路点上再挖（贴着墙站时身体中心离格中心可到 0.8：薄方块（铁栏杆、玻璃板）能把身体挤进它那一列）
                    if (horizontal(px, pz, here) > 1.0) {
                        aimAt(d, here);
                        return true;
                    }
                    d.action = Action.MINE;
                    d.forward = false;
                    set(d, x, y, z);
                    return true;
                }
            }
            case BRIDGE -> {
                long e = next.edits()[0];
                int x = Moves.unpackX(e), y = Moves.unpackY(e), z = Moves.unpackZ(e);
                if (!Cell.floor(g.cell(x, y, z))) {
                    return bridgeAt(d, here, next, x, y, z);
                }
            }
            case STAIR -> {
                // 照真人（作者 11-05 录像 t 175–267，倒退搭阶梯每块 7–9 tick）：下一块按搭路放在前方脚下（倒退到边、放完走上去），
                // 上一块站到那一列上原地起跳垫在脚下（同 PILLAR）。旧做法从原地点上一块的顶面：碰撞箱探在那格里时原版拒放，
                // 走上下一块后又站进了要放的格（ac_bridge_stair 每级卡几十到上百 tick、最后到期丢目标）
                for (long e : next.edits()) {
                    int x = Moves.unpackX(e), y = Moves.unpackY(e), z = Moves.unpackZ(e);
                    if (Cell.floor(g.cell(x, y, z))) continue;
                    boolean upper = y == next.y() - 1;
                    if (upper) {
                        if ((int) Math.floor(px) != x || (int) Math.floor(pz) != z) {
                            // 还没站到那一列：先走上已经放好的下一块
                            aimAt(d, next);
                            d.sneak = true;
                            return true;
                        }
                        d.action = Action.PILLAR;
                        d.forward = horizontal(px, pz, next) > 0.25;
                        aimAt(d, next);
                        set(d, x, y, z);
                        return true;
                    }
                    d.action = Action.BRIDGE;
                    d.sneak = true;
                    set(d, x, y, z);
                    return true;
                }
            }
            case PILLAR -> {
                long e = next.edits()[0];
                int x = Moves.unpackX(e), y = Moves.unpackY(e), z = Moves.unpackZ(e);
                // 头顶挡着起跳的格先挖开（end_campaign §2.1b ①），站在这一列上挖
                for (int i = 1; i < next.edits().length && !Cell.floor(g.cell(x, y, z)); i++) {
                    long b = next.edits()[i];
                    int bx = Moves.unpackX(b), by = Moves.unpackY(b), bz = Moves.unpackZ(b);
                    if (Cell.head(g.cell(bx, by, bz))) continue;
                    d.action = Action.MINE;
                    d.forward = horizontal(px, pz, here) > 0.25;
                    aimAt(d, here);
                    set(d, bx, by, bz);
                    return true;
                }
                if (!Cell.floor(g.cell(x, y, z)) || py < next.y() - 0.01) {
                    d.action = Action.PILLAR;
                    d.forward = horizontal(px, pz, here) > 0.25;
                    aimAt(d, here);
                    set(d, x, y, z);
                    return true;
                }
            }
            default -> {
            }
        }
        return false;
    }

    /**
     * 紧挨危险格的一段：不朝下一个路点直线斜插（0.6 宽的身体会擦进隔壁的浆果丛 / 仙人掌 / 岩浆，4o②），
     * 而是瞄这段路中线上、离自己最近点往前 0.5 格的点，身体收回到格子中线上走
     */
    private static void hug(Drive d, Path.Step here, Path.Step next, double px, double pz) {
        double ax = here.x() + 0.5, az = here.z() + 0.5, bx = next.x() + 0.5, bz = next.z() + 0.5;
        double vx = bx - ax, vz = bz - az, len = Math.hypot(vx, vz);
        if (len < 1e-6) return;
        vx /= len;
        vz /= len;
        double t = Math.max(0, Math.min(len, (px - ax) * vx + (pz - az) * vz) + 0.5);
        d.aimX = ax + vx * Math.min(len, t);
        d.aimZ = az + vz * Math.min(len, t);
        d.aimY = next.y();
    }

    /**
     * BREAK 步里要挖的一格已经挖开：脚那层可容身（不是 LOW）、头那层可过，且不再是不可替换的东西（FIXED：蛛网、竖着的活板门、开着的门板这类
     * 中心柱判不出、身体扫掠挡路的薄墙，Moves.sweepDig；规划只把真挡路的格放进 edits，所以这里看到 FIXED 就是还没挖）
     */
    static boolean cleared(int c, boolean feet) {
        return !Cell.has(c, Cell.WEB | Cell.FIXED) && (feet ? Cell.feet(c) && !Cell.has(c, Cell.LOW) : Cell.head(c));
    }

    /** 这一步要放的方块（垫高 / 搭路）还没在网格里，或要挖的方块还挡着 */
    private static boolean pending(BlockGrid g, Path.Step s) {
        if (s.kind() == Moves.Kind.BREAK && s.edits() != null) {
            // 要挖的格还挡着：薄方块（铁栏杆、玻璃板）能让身体中心进到那一列，不能因此当成已经走到（ac_dig_iron_bars 卡在栏杆里）
            for (long e : s.edits()) {
                int x = Moves.unpackX(e), y = Moves.unpackY(e), z = Moves.unpackZ(e), c = g.cell(x, y, z);
                if (!cleared(c, y == s.y())) return true;
            }
            return false;
        }
        if (Moves.placed(s.kind(), s.edits()) == 0) return false;
        int n = s.kind() == Moves.Kind.PILLAR ? 1 : s.edits().length;
        for (int i = 0; i < n; i++) {
            long e = s.edits()[i];
            if (!Cell.floor(g.cell(Moves.unpackX(e), Moves.unpackY(e), Moves.unpackZ(e)))) return true;
        }
        return false;
    }

    /** 下一步在当前世界里还成立（门被关、路被挖断、有人放了方块时不成立） */
    private static boolean valid(BlockGrid g, Path.Step here, Path.Step next) {
        if (next.kind() == Moves.Kind.PILLAR) return true;
        if (next.kind() == Moves.Kind.CLIMB)
            return Cell.has(g.cell(next.x(), Math.min(here.y(), next.y()), next.z()), Cell.CLIMB)
                    && Moves.standable(g, next.x(), next.y(), next.z()) && g.climbClear(here.x(), here.y(), here.z(), next.y());
        // W1：已到手的 SWIM 步只要那格还是能容身的水（不按水面节点规则判，按水底规划的旧路不因开关被判不成立）
        if (next.kind() == Moves.Kind.SWIM && SwimSurface.waterBody(g, next.x(), next.y(), next.z())) return true;
        // 游泳（swimming.md §B）：潜水者的水路步骤（一格高也算）只要那格还是游泳格
        if (next.kind() == Moves.Kind.SWIM && SwimSurface.diver(g) && SwimSurface.swimCell(g, next.x(), next.y(), next.z())) return true;
        return Moves.standable(g, next.x(), next.y(), next.z()) && (next.kind() != Moves.Kind.WALK
                || here.y() != next.y() || g.walkClear(here.x(), here.y(), here.z(), next.x(), next.z()));
    }

    /** 拉直：后面几个同高的平走路点直线可达就直接瞄最远的那个 */
    private void pull(BlockGrid g, NavParams p, Drive d, double px, double py, double pz) {
        Path.Step next = path.get(index + 1);
        for (int j = Math.min(path.size() - 1, index + LOOKAHEAD); j > index + 1; j--) {
            boolean flat = true;
            for (int k = index + 1; k <= j && flat; k++) {
                Path.Step s = path.get(k);
                flat = s.kind() == Moves.Kind.WALK && s.y() == next.y();
            }
            Path.Step s = path.get(j);
            if (flat && PathSearch.directLine(g, p, px, next.y(), pz, s.x() + 0.5, s.y(), s.z() + 0.5)) {
                aim(d, s);
                return;
            }
        }
    }

    /**
     * 当前路点之后连续几步是同方向的平走（或下 1 格的下落）、不带挖 / 搭（最多数到 max）。疾跑跳的"路直不直"特征（docs/NAVIGATION.md §5.1）
     */
    public int straightRun(int max) {
        if (path == null) return 0;
        Path.Step a = path.get(index);
        int ux = 0, uz = 0, n = 0;
        for (int i = index + 1; i < path.size() && n < max; i++) {
            Path.Step b = path.get(i);
            boolean flat = b.kind() == Moves.Kind.WALK && b.y() == a.y() || b.kind() == Moves.Kind.DESCEND && a.y() - b.y() == 1;
            if (!flat || b.edits() != null && b.edits().length > 0) break;
            int dx = b.x() - a.x(), dz = b.z() - a.z();
            if (n == 0) {
                ux = dx;
                uz = dz;
            } else if (dx != ux || dz != uz) {
                break;
            }
            n++;
            a = b;
        }
        return n;
    }

    /** 当前路点之后第 n 个路点（越界取最后一个） */
    public Path.Step ahead(int n) {
        return path.get(Math.min(path.size() - 1, index + n));
    }

    private static final double COS45 = Math.cos(Math.toRadians(45));

    /** 接下来要转弯超过 45°（返回 2）或下落 ≥ 2 格 / 下水（返回 3）：不疾跑；都不是返回 0 */
    /**
     * 前面 LEAP4_LOOK 个路点内是 4 格坑（PARKOUR，起跳格到落点隔 4 格）、且从当前路点到起跳格都是同高、同方向的平走（助跑段）：返回落点路点的下标；否则 −1
     */
    private int gap4Ahead() {
        Path.Step here = path.get(index);
        for (int k = index + 1; k < path.size() && k <= index + LEAP4_LOOK; k++) {
            Path.Step a = path.get(k - 1), b = path.get(k);
            int dx = b.x() - a.x(), dz = b.z() - a.z();
            if (b.kind() == Moves.Kind.PARKOUR) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) - 1 != SprintJump.MAX_GAP || dx != 0 && dz != 0) return -1;
                int ux = Integer.signum(dx), uz = Integer.signum(dz);
                // 助跑段：当前路点到起跳格同高、在跳的方向那条线上
                if (a.y() != here.y() || (ux == 0 ? here.x() != a.x() : here.z() != a.z())) return -1;
                for (int i = index + 1; i < k; i++) {
                    Path.Step c = path.get(i), e = path.get(i - 1);
                    if (c.kind() != Moves.Kind.WALK || c.y() != here.y() || c.x() - e.x() != ux || c.z() - e.z() != uz) return -1;
                }
                return k;
            }
            if (b.kind() != Moves.Kind.WALK) return -1;
        }
        return -1;
    }

    /** 起跳格后面同高、能站、垫跳头顶空的连续格数（至多 9）折成离起跳边最远能站的距离（格） */
    private static double runUpRoom(BlockGrid g, Path.Step from, int ux, int uz) {
        int n = 0;
        while (n < 9 && Moves.standable(g, from.x() - ux * (n + 1), from.y(), from.z() - uz * (n + 1))
                && Cell.head(g.cell(from.x() - ux * (n + 1), from.y() + 2, from.z() - uz * (n + 1)))) n++;
        return n + 0.6;
    }

    /** 路点 i 之后一步与到 i 的这一步方向相同（同一个水平单位步）；i 是最后一个路点时算直 */
    private boolean straightOn(int i) {
        if (i + 1 >= path.size()) return true;
        Path.Step a = path.get(i - 1), b = path.get(i), c = path.get(i + 1);
        return c.x() - b.x() == b.x() - a.x() && c.z() - b.z() == b.z() - a.z();
    }

    private int turnsOrDrops(int i) {
        Path.Step a = path.get(i - 1), b = path.get(i);
        if (b.kind() == Moves.Kind.DESCEND && a.y() - b.y() >= 2 || b.kind() == Moves.Kind.SWIM) return 3;
        // B14：挖开的坑口只有 1 格宽，疾跑会冲过去
        if (b.kind() == Moves.Kind.BREAK && b.y() < a.y()) return 3;
        if (i + 1 >= path.size()) return 0;
        Path.Step c = path.get(i + 1);
        // 竖直梯段没有水平投影，拐角检测看不见。斜着进梯还需要在上一步松开疾跑。
        if (b.kind() == Moves.Kind.WALK && (c.kind() == Moves.Kind.CLIMB
                || c.kind() == Moves.Kind.WALK && i + 2 < path.size() && path.get(i + 2).kind() == Moves.Kind.CLIMB)) return 6;
        if (c.kind() == Moves.Kind.DESCEND && b.y() - c.y() >= 2) return 3;
        double ux = b.x() - a.x(), uz = b.z() - a.z(), vx = c.x() - b.x(), vz = c.z() - b.z();
        double dot = ux * vx + uz * vz, len = Math.sqrt((ux * ux + uz * uz) * (vx * vx + vz * vz));
        // 留 1e-9 容差：直走接斜走正好 45° 时 √2 × cos45° = 1.0000000000000002 > dot = 1，不加就把 45° 也当成转弯
        return len > 0 && dot < len * COS45 - 1e-9 ? 2 : 0;
    }

    /** a → b 是走下去的一步：下落，或挖开平走 + 下落（B14，终点比起点低的 BREAK） */
    static boolean drops(Path.Step a, Path.Step b) {
        return b.kind() == Moves.Kind.DESCEND || b.kind() == Moves.Kind.BREAK && b.y() < a.y();
    }

    /** 起点格最多吸附到脚下第几格（Navigator.start；offPath 按同一契约认 START，W5 P0-1） */
    public static final int START_DROP = 3;

    /**
     * 偏离判据（PathFollow 与 Retarget.staleHead 共用，W5 P0-1）：路点 from..from + 2 都不在 deviation 内 = 偏离。
     * START 另按 Navigator.start 的吸附契约：兵在它上方 START_DROP 格以内、或在它上方半空中，都算在起点上
     */
    public static boolean offPath(BlockGrid g, Path path, int from, double deviation, double px, double py, double pz, boolean onGround) {
        for (int k = from; k <= Math.min(path.size() - 1, from + 2); k++) {
            Path.Step s = path.get(k);
            if (horizontal(px, pz, s) > deviation) continue;
            if (Math.abs(py - s.y()) <= deviation + 1 || s.kind() == Moves.Kind.START && py > s.y() && (!onGround || PathSearch.floor(py + 0.01) - s.y() <= START_DROP)
                    || swimColumn(g, s, py, k == from && k + 1 < path.size() ? path.get(k + 1) : null)) return false;
        }
        return true;
    }

    /** 已规划的下潜从入水格（也可能是 DESCEND）延伸到出口。只在判偏航时认这段，不能据此跳过路点。 */
    private static boolean swimColumn(BlockGrid g, Path.Step s, double py, Path.Step next) {
        boolean dive = next != null && next.kind() == Moves.Kind.SWIM && next.y() < s.y() - 1 && py < s.y();
        if (s.kind() != Moves.Kind.SWIM && !((s.kind() == Moves.Kind.START || dive) && Cell.has(g.cell(s.x(), s.y(), s.z()), Cell.WATER))) return false;
        int minY = dive ? next.y() : s.y() - CombatNav.SWIM_COLUMN_MAX;
        return CombatNav.onSwimColumn(g, s.x(), s.y(), s.z(), py)
                || SwimSurface.diver(g) && SwimSurface.underNode(g, s.x(), s.y(), s.z(), py, minY);
    }

    /** TR1208 F4：偏离时往前看几个路点找接续点 */
    static final int JOIN_AHEAD = 8;

    /**
     * TR1208 F4：兵偏离了 index..index + 2，路上前 JOIN_AHEAD 个路点里（停在还没放出来的块之前）从兵这里直走接得上的一个（Retarget.joinNode）；
     * 兵所在格在那一层要可站（落地时脚高离那一层站立面 0.6 内，空中时在它上方一跳以内）。没有 = −1
     */
    private int rejoin(BlockGrid g, NavParams p, double px, double py, double pz, boolean onGround) {
        int to = Math.min(path.size() - 1, index + JOIN_AHEAD);
        for (int k = index + 1; k <= to; k++) {
            if (pending(g, path.get(k))) {
                to = k - 1;
                break;
            }
        }
        int fx = PathSearch.floor(px), fz = PathSearch.floor(pz), best = -1;
        for (int k = index + 1; k <= to && best < 0; k++) {
            int y = path.get(k).y();
            if (k > index + 1 && y == path.get(k - 1).y()) continue;
            double up = py - g.standY(fx, y, fz);
            if (!Moves.standable(g, fx, y, fz) || (onGround ? Math.abs(up) > 0.6 : up < -0.01 || up > 1.3)) continue;
            best = Retarget.joinNode(g, p, path, index + 1, to, px, y, pz);
        }
        return best;
    }

    private static boolean at(BlockGrid g, Path.Step s, double px, double py, double pz) {
        if (s.kind() == Moves.Kind.CLIMB) return horizontal(px, pz, s) <= 0.4 && Math.abs(py - s.y()) <= 0.15;
        return horizontal(px, pz, s) <= 0.6 && (Math.abs(py - g.standY(s.x(), s.y(), s.z())) <= (s.kind() == Moves.Kind.SWIM ? 1.0 : 0.6) || swimColumn(g, s, py, null));
    }

    private static void aim(Drive d, Path.Step s) {
        aimAt(d, s);
    }

    private static void aimAt(Drive d, Path.Step s) {
        d.aimX = s.x() + 0.5;
        d.aimY = s.y();
        d.aimZ = s.z() + 0.5;
    }

    private static void set(Drive d, int x, int y, int z) {
        d.ax = x;
        d.ay = y;
        d.az = z;
    }

    static double horizontal(double px, double pz, Path.Step s) {
        double dx = px - (s.x() + 0.5), dz = pz - (s.z() + 0.5);
        return Math.sqrt(dx * dx + dz * dz);
    }
}
