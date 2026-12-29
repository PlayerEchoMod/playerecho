package io.github.noncontextual.playerecho.brain.core;

/**
 * 短程鞘翅跳（作者 2026-11-17「很近的距离鞘翅都不用，滑过来明明很简单」，design/role_travel.md「2026-11-17 短程滑翔」）。
 * 思路借 Baritone 的鞘翅控制（不抄代码，Baritone 是客户端模组、LGPL，只能驱动本机玩家）：每 tick 按原版滑翔 / 烟花物理
 * （{@link Ballistics#glideStep} / {@link Ballistics#fireworkStep}）把身体往前推演 {@link #HORIZON} tick，在一组俯仰角里挑一条不撞的；
 * 碰撞由宿主给（滑翔体 0.6 格见方，四周与上下各留 {@link #MARGIN}）。烟花只在纯滑翔够不着落点、且水平速度 &lt; {@link #ROCKET_SPEED} 时放；
 * 往下滑得到的不放；推演顶点超过 apexCap 的俯仰加罚分，同层短坑因此是低弧线、不是先竖直冲上去。纯 Java，FollowLift 与 FlightRoutes.hop 共用
 */
public final class GlideHop {
    private GlideHop() {}

    /** 宿主给的碰撞：滑翔体（0.6 见方，脚在底面中心）从 from 移到 to 扫过的体积、四周与上下各加 margin，不撞方块、不进危险方块、区块已加载 */
    @FunctionalInterface public interface Clear { boolean clear(Vec3 from, Vec3 to, double margin); }

    /** 每个候选俯仰往前推演的 tick 数 */
    public static final int HORIZON = 20;
    /** 推演里视角每 tick 至多转的俯仰（度）：GameTest 实测平稳视角落后 5–9 tick，按偏慢的取 */
    static final double TURN = 8;
    /** 判「纯滑翔够得着」时推演的 tick 数（同层 / 往下 30 格内够用） */
    public static final int REACH_HORIZON = 90;
    /** 候选俯仰相对正对落点那一角的偏移（度），最大 ±25 */
    static final double[] SPREAD = {0, -5, 5, -10, 10, -15, 15, -25, 25};
    /** 带着烟花推力时另加的爬出候选（贴着栏杆、头顶有檐时往上拔） */
    static final double[] CLIMB_OUT = {-45, -60, -75, -89};
    /** 纯滑翔够不够得着的候选（恒定俯仰；实际控制每 tick 重选，只会更好） */
    static final double[] REACH_PITCH = {-15, -10, -5, 0, 5, 10, 15, 20, 30, 40, 50};
    /** 碰撞体四周与上下的余量（格） */
    public static final double MARGIN = 0.2;
    /** 水平速度低于它才放烟花（格 / tick） */
    public static final double ROCKET_SPEED = 1.2;
    /** 落点水平多近、高出多少算「到了」（格）；到达时竖直速度低于 SAFE_VY 会摔伤（原版滑翔中竖直速度 &gt; −0.5 时摔落距离压到 1） */
    public static final double ARRIVE_XZ = 2.5, ARRIVE_ABOVE = 0.8, SAFE_VY = Ballistics.GLIDE_SAFE_VY;
    /** O11-KO-6 */
    public static final double REACH_MISS = 10;
    /** O11-KO-2 */
    public static final double WIND_RISE_PITCH = 0;
    /** 水平撞上东西不掉血的速度上限（格 / tick；原版 10 × 速度差 − 3） */
    public static final double WALL_SPEED = 0.3;
    /** 着地后无输入滑行的距离 / 水平速度（原版地面每 tick 速度 × 0.6 × 0.91：Σ 0.546^k = 1.2） */
    static final double SLIDE = 1.2;
    /** 推演结束时离落点还剩的水平距离按这个坡降算要留的高度（保守，稳定滑翔约 9 : 1） */
    static final double REMAIN_RATIO = 4;

    /** 一条推演：撞了（不在落点附近）、到了落点、结束时低过落点 1 格以上（掉进坑里）、最近时离落点的距离、顶点、到达时竖直速度、结束点 */
    public record Sim(boolean blocked, boolean arrived, boolean low, double miss, double apex, double arriveVy, Vec3 end, int ticks) {}

    /** 选中的俯仰与它的推演；pitch 为 NaN = 所有候选都撞 */
    public record Choice(double pitch, Sim sim, double cost) {}

    /**
     * 恒定朝向 (yaw, pitch) 往前推演至多 horizon tick；boostTicks = 身上那发烟花还推几 tick。clear(from, to) = 这一 tick 身体扫过的体积不撞。
     * 从上往下碰到落点那一层地面才算到达（贴地飞过落点上方不算：原版要真碰到地面才收翅）；miss = 着地后滑停的位置离落点多远
     */
    public static Sim simulate(Vec3 pos, Vec3 vel, double yaw, double pitch, int boostTicks, Vec3 goal, int horizon, Clear clear) {
        return simulate(pos, vel, yaw, pitch, pitch, boostTicks, goal, horizon, clear);
    }

    /** from = 现在的俯仰：每 tick 至多转 TURN 度转到 pitch（视角经 AimModel，转不到位的那几 tick 照转到一半的俯仰飞） */
    public static Sim simulate(Vec3 pos, Vec3 vel, double yaw, double from, double pitch, int boostTicks, Vec3 goal, int horizon, Clear clear) {
        return simulate(pos, vel, yaw, from, at -> pitch, boostTicks, goal, horizon, clear);
    }

    /** 每 tick 要的俯仰随身体位置变 */
    @FunctionalInterface public interface PitchAt { double at(Vec3 at); }

    public static Sim simulate(Vec3 pos, Vec3 vel, double yaw, double from, PitchAt pitchAt, int boostTicks, Vec3 goal, int horizon, Clear clear) {
        return simulate(pos, vel, yaw, from, pitchAt, boostTicks, 0, goal, horizon, clear);
    }

    private static Sim simulate(Vec3 pos, Vec3 vel, double yaw, double from, PitchAt pitchAt, int boostTicks, int coast, Vec3 goal, int horizon, Clear clear) {
        double[] v = {vel.x(), vel.y(), vel.z()};
        Vec3 at = pos;
        double apex = pos.y(), miss = Double.POSITIVE_INFINITY;
        // 已经贴着东西（起跳时顶着栏杆）：余量按 0 算，不然一开始就算撞
        double m = clear.clear(pos, pos, MARGIN) ? MARGIN : 0;
        double now = from;
        for (int t = 1; t <= horizon; t++) {
            double want = flare(pitchAt.at(at), at.y() - goal.y(), v[1], t > coast && t - coast <= boostTicks);
            now += Math.clamp(want - now, -TURN, TURN);
            Vec3 look = Ballistics.direction(yaw, now);
            Ballistics.glideStep(v, look);
            // 按原版分轴挡：先竖直后水平。往下碰到地面：在落点附近、那一层 = 到了，别处 = 落错地方；往上碰头只截竖直速度；
            // 水平撞上东西速度 < WALL_SPEED 时贴着滑（原版撞墙伤害 10 × 速度差 − 3 不到 0），再快 = 撞墙
            double ny = at.y() + v[1];
            if (!clear.clear(at, new Vec3(at.x(), ny, at.z()), m)) {
                if (v[1] < 0) {
                    // 着地后在地上滑（原版无输入每 tick × 0.546，滑出约 1.2 × 水平速度）：按停下的位置算离落点多远
                    double rx = at.x() + v[0] * SLIDE, rz = at.z() + v[2] * SLIDE;
                    double hd = Math.hypot(at.x() - goal.x(), at.z() - goal.z()), rest = Math.hypot(rx - goal.x(), rz - goal.z()), above = at.y() - goal.y();
                    // 落在落点那一层（同一块台面上冲过头、没到也算落地，按停下的位置离落点多远计代价）；别的高度（坑底、起飞的台沿）= 落错地方
                    boolean layer = above >= -0.3 && above <= ARRIVE_ABOVE;
                    return new Sim(!layer, layer, false, layer ? rest : Math.min(miss, distance(at, goal)), apex, v[1], at, t);
                }
                v[1] = 0; ny = at.y();
            }
            Vec3 mid = new Vec3(at.x(), ny, at.z()), next = new Vec3(at.x() + v[0], ny, at.z() + v[2]);
            if (!clear.clear(mid, next, m)) {
                if (Math.hypot(v[0], v[2]) >= WALL_SPEED) return new Sim(true, false, false, Math.min(miss, distance(next, goal)), apex, v[1], next, t);
                v[0] = 0; v[2] = 0; next = mid;
            }
            apex = Math.max(apex, next.y());
            double hd = Math.hypot(next.x() - goal.x(), next.z() - goal.z()), above = next.y() - goal.y();
            miss = Math.min(miss, distance(next, goal));
            at = next;
            Ballistics.carryFirework(v, look, t - coast, boostTicks);
        }
        // 推演结束时还低过落点那一层 1 格以上、没到落点 = 掉进坑里（中途低下去又被推力拔出来的不算）
        boolean low = at.y() - goal.y() < -1 && Math.hypot(at.x() - goal.x(), at.z() - goal.z()) > ARRIVE_XZ;
        return new Sim(false, false, low, miss, apex, v[1], at, horizon);
    }

    /**
     * 挑俯仰：正对落点那一角 ± SPREAD（带推力时另加 CLIMB_OUT），夹在 [−80, 50]，各推演 HORIZON tick。代价 = 结束时剩下的水平距离
     * + 3 ×（照 REMAIN_RATIO 还缺的高度；推力推完之前不算）+ 4 ×（顶点超过 apexCap 的部分）+ 低过落点 / 到达时摔伤的罚分 + 0.02 × 偏离正对角。
     * 撞的不选；全撞返回 pitch NaN
     */
    public static Choice choose(Vec3 pos, Vec3 vel, double yaw, int boostTicks, Vec3 goal, double apexCap, Clear clear) {
        return choose(pos, vel, yaw, Double.NaN, boostTicks, goal, apexCap, clear);
    }

    /** pitchNow = 现在的俯仰（NaN = 按瞬间转到位推演） */
    public static Choice choose(Vec3 pos, Vec3 vel, double yaw, double pitchNow, int boostTicks, Vec3 goal, double apexCap, Clear clear) {
        return choose(pos, vel, yaw, pitchNow, boostTicks, 0, goal, apexCap, clear);
    }

    private static Choice choose(Vec3 pos, Vec3 vel, double yaw, double pitchNow, int boostTicks, int coast, Vec3 goal, double apexCap, Clear clear) {
        double aim = Ballistics.pitchTo(goal.x() - pos.x(), goal.y() - pos.y(), goal.z() - pos.z());
        Choice best = new Choice(Double.NaN, null, Double.POSITIVE_INFINITY);
        int n = SPREAD.length + (boostTicks > 0 ? CLIMB_OUT.length : 0);
        for (int i = 0; i < n; i++) {
            double pitch = i < SPREAD.length ? Math.clamp(aim + SPREAD[i], -80, 50) : CLIMB_OUT[i - SPREAD.length];
            Sim sim = simulate(pos, vel, yaw, Double.isNaN(pitchNow) ? pitch : pitchNow, at -> pitch, boostTicks, coast, goal, HORIZON, clear);
            if (sim.blocked()) continue;
            double cost = cost(sim, goal, boostTicks + coast, apexCap) + 0.02 * Math.abs(pitch - aim);
            if (cost < best.cost()) best = new Choice(pitch, sim, cost);
        }
        return best;
    }

    static double cost(Sim sim, Vec3 goal, int boostTicks, double apexCap) {
        double cost;
        if (sim.arrived()) cost = sim.miss() + (sim.arriveVy() < SAFE_VY ? 6 + 10 * (SAFE_VY - sim.arriveVy()) : 0) - 5;
        else {
            double remain = Math.hypot(sim.end().x() - goal.x(), sim.end().z() - goal.z());
            double deficit = boostTicks > sim.ticks() ? 0 : Math.max(0, goal.y() + remain / REMAIN_RATIO - sim.end().y());
            cost = remain + 3 * deficit + (sim.low() ? 20 : 0);
        }
        return cost + 4 * Math.max(0, sim.apex() - apexCap);
    }

    /** 从现在的状态起、不放烟花，恒定俯仰里有一条滑得到落点（不撞、到达时不摔伤）：往下滑得到就不放烟花 */
    public static boolean glideReaches(Vec3 pos, Vec3 vel, double yaw, Vec3 goal, Clear clear) {
        return !Double.isNaN(reachPitch(pos, vel, yaw, goal, clear));
    }

    /** 同 glideReaches，返回落得到的那一档恒定俯仰（离落点最近的一条）；没有为 NaN */
    public static double reachPitch(Vec3 pos, Vec3 vel, double yaw, Vec3 goal, Clear clear) {
        double best = Double.NaN, miss = Double.POSITIVE_INFINITY;
        for (double pitch : REACH_PITCH) {
            Sim sim = simulate(pos, vel, yaw, pitch, 0, goal, REACH_HORIZON, clear);
            if (sim.arrived() && sim.arriveVy() >= SAFE_VY && sim.miss() <= REACH_MISS && sim.miss() < miss) { miss = sim.miss(); best = pitch; }
        }
        return best;
    }

    /**
     * 截断推力的短跳在推力期间的俯仰（略抬头）：作者 11-17 录像场景 1 放烟花时俯仰中位 −8，换甲时近平视的三次（第 3、5、6 次）−5…−8，最高点 +1.6–2.1、掉血 0。
     * 推演 PUSH_HORIZON tick 看撞不撞（推力只用到换甲那几 tick）
     */
    public static final double PUSH_PITCH = -6;
    static final int PUSH_HORIZON = 8;

    /**
     * 往下短跳不放烟花时的俯仰（正 = 低头）：剩余水平比例 frac（1 = 起飞点，0 = 落点）从 1 到 0.2 由 DESCENT_TOP 线性降到 DESCENT_LOW，之后保持。
     * 作者 11-17 录像场景 2 两次：前 1/3 低头 15 / 22、中段 7 / 14、后 1/3 5 / 0（中位 18 / 11 / 2），水平速度 0.26 → 0.55；
     * 这条线在 frac 0.83 / 0.5 / 0.17 处是 16 / 9 / 2
     */
    public static final double DESCENT_TOP = 20, DESCENT_LOW = 2;
    /**
     * 照俯仰曲线落地后滑停的位置离落点至多几格（窄台子不照它冲过去）。录像场景 2 着地过对岸沿口 10.6–11.7 格（落点取沿口后约 1.5 格，即冲过落点约 9–10 格），
     * 作者在开阔低地上不在乎冲过头；落差 &gt; 3 的跳另有落脚区换甲收住
     */
    static final double DESCENT_MISS = 10;

    public static double descentPitch(double frac) {
        return DESCENT_LOW + (DESCENT_TOP - DESCENT_LOW) * Math.clamp((frac - 0.2) / 0.8, 0, 1);
    }

    /** 离落点那一层不到 FLARE_ABOVE 格时俯仰压到 FLARE_PITCH 以内（带推力时速度 ≈ 1.5 × 视线，15° 着地竖直速度约 −0.39，不摔） */
    public static final double FLARE_ABOVE = 3, FLARE_PITCH = 15;

    /** 候选俯仰在这一高度实际用的俯仰（推演与控制同一条规则） */
    public static double flare(double pitch, double above) {
        return above < FLARE_ABOVE ? Math.min(pitch, FLARE_PITCH) : pitch;
    }

    // THRUST1228
    private static double flare(double pitch, double above, double vy, boolean powered) {
        return flare(pitch, above + (powered ? Math.min(0, vy) : 0));
    }

    private static boolean alignedAtThrust(double now, double pitch) {
        double remaining = Math.max(0, Math.abs(pitch - now) - TURN * Ballistics.THRUST_DELAY);
        return remaining < 20;
    }

    /** W5R-G1 */
    public static boolean pullUpDue(double h, double hv, double vy, double fd, double pitchNow, double dive) {
        double latest = Ballistics.latestFlare(h, hv, vy, fd, pitchNow, dive);
        return Double.isNaN(latest) || latest > 0 && h <= latest + Ballistics.FLARE_MARGIN;
    }

    /** W5R-G1 */
    public static boolean riseShort(double h, double hv, double vy, double fd, double pitchNow, double remain) {
        Ballistics.GlidePlan p = Ballistics.planGlide(h, hv, vy, fd, pitchNow, 0, Ballistics.FLARE_MARGIN);
        return p == null || p.dist() < remain;
    }

    /** 要放烟花（朝向到位之外）：身上没有正在推的、手边有烟花、水平速度 &lt; ROCKET_SPEED、纯滑翔够不着落点 */
    public static boolean wantRocket(boolean boosted, boolean haveRockets, double speed, boolean glideReaches) {
        return !boosted && haveRockets && speed < ROCKET_SPEED && !glideReaches;
    }

    /** 这一 tick 的输入：俯仰、放不放烟花（已含朝向到位）、选中的推演（全撞为 null） */
    public record Decision(double pitch, boolean fire, Sim sim) {}

    /**
     * span = 往下的短程跳从起飞点到落点的水平距离（不是往下的跳为 NaN）：不放烟花时先按 {@link #descentPitch} 的俯仰曲线推演，落得到就照它飞（作者 11-17 录像场景 2）。
     * cutPush = 这一跳的推力由宿主换胸甲截断（FollowLift 每 tick 判落点，同层 / 往下、快捷栏有胸甲）：放烟花与推力期间按 {@link #PUSH_PITCH} 近平视，
     * 推演 PUSH_HORIZON tick 撞了才回到挑选（栏杆后起飞要往上拔）
     */
    public static Decision decide(Vec3 pos, Vec3 vel, double yaw, double pitchNow, boolean yawAligned, int boostLeft, boolean haveRockets, int boostIfFired,
            double reachPitch, boolean glideReaches, Vec3 goal, double apexCap, double span, boolean cutPush, Clear clear) {
        boolean want = wantRocket(boostLeft > 0, haveRockets, vel.horizontalLength(), glideReaches);
        // 不放烟花这一刻就有一条不撞、不摔地落到落点那一层的线：不放（ac_flight_bridge_1_downhill 实测离落点 2 格、0.8 格高时恒定俯仰判不到，补了一发）
        if (want) {
            Choice glide = choose(pos, vel, yaw, pitchNow, 0, goal, apexCap, clear);
            if (glide.sim() != null && glide.sim().arrived() && glide.sim().arriveVy() >= SAFE_VY) want = false;
        }
        // THRUST1228
        int boost = want ? boostIfFired : boostLeft;
        int coast = want ? Ballistics.THRUST_DELAY - 1 : 0;
        if (cutPush && (want || boostLeft > 0)) {
            Sim push = simulate(pos, vel, yaw, pitchNow, at -> PUSH_PITCH, boost, coast, goal, PUSH_HORIZON, clear);
            if (!push.blocked()) return new Decision(PUSH_PITCH, want && yawAligned && alignedAtThrust(pitchNow, PUSH_PITCH), push);
        }
        if (!want && boostLeft == 0 && span > 0) {
            // 剩余比例按沿飞行方向还差多少算，飞过落点为 0（不因离落点又变远而重新低头）
            Vec3 dir = Ballistics.direction(yaw, 0);
            double ux = dir.x(), uz = dir.z();
            PitchAt curve = at -> descentPitch(Math.max(0, (goal.x() - at.x()) * ux + (goal.z() - at.z()) * uz) / span);
            Sim down = simulate(pos, vel, yaw, pitchNow, curve, 0, goal, REACH_HORIZON, clear);
            if (down.arrived() && down.arriveVy() >= SAFE_VY && down.miss() <= DESCENT_MISS) return new Decision(flare(curve.at(pos), pos.y() - goal.y()), false, down);
        }
        Choice c = choose(pos, vel, yaw, pitchNow, boost, coast, goal, apexCap, clear);
        // 转头途中全撞（贴着栏杆、俯仰还没拔上去）：按转到位来挑要转去的俯仰，到位了再放
        boolean clearTurn = c.sim() != null;
        if (!clearTurn) c = choose(pos, vel, yaw, Double.NaN, boost, coast, goal, apexCap, clear);
        double pick = Double.isNaN(c.pitch())
                ? Math.clamp(Ballistics.pitchTo(goal.x() - pos.x(), goal.y() + 1 - pos.y(), goal.z() - pos.z()), -35, 30) : c.pitch();
        if (!want && boostLeft == 0 && !Double.isNaN(reachPitch) && (c.sim() == null || !c.sim().arrived())) pick = reachPitch;
        double pitch = flare(pick, pos.y() - goal.y(), vel.y(), boostLeft > 0);
        return new Decision(pitch, want && clearTurn && !c.sim().low() && yawAligned && alignedAtThrust(pitchNow, pitch), c.sim());
    }

    /**
     * 起飞时的身体状态（FollowLift：朝落点走下坑沿、在空中开翼）：身体整个出了沿口（中心在沿口外 0.35 格）、脚比沿口低约 0.2、朝前 0.12 格 / tick（GameTest 实测走路速度）、往下 0.15。
     * lip = 沿口离脚的水平距离
     */
    public static Vec3 launchPos(Vec3 feet, double ux, double uz, double lip) {
        return new Vec3(feet.x() + ux * (lip + 0.35), feet.y() - 0.2, feet.z() + uz * (lip + 0.35));
    }

    public static Vec3 launchVel(double ux, double uz) { return new Vec3(ux * 0.12, -0.15, uz * 0.12); }

    /**
     * 疾跑起跳、跳顶开翼（FollowLift 能疾跑时）：作者 11-17 录像 14/14 次疾跑起跳、12/14 次在跳顶开翼，开翼时过沿口中位 0.6 格、高出沿口 +1.1–1.3、
     * 水平 0.25–0.26、竖直约 0。sprint = false 为走下沿口（{@link #launchPos(Vec3, double, double, double)}）
     */
    public static Vec3 launchPos(Vec3 feet, double ux, double uz, double lip, boolean sprint) {
        return sprint ? new Vec3(feet.x() + ux * (lip + 0.6), feet.y() + 1.2, feet.z() + uz * (lip + 0.6)) : launchPos(feet, ux, uz, lip);
    }

    public static Vec3 launchVel(double ux, double uz, boolean sprint) { return sprint ? new Vec3(ux * 0.26, 0, uz * 0.26) : launchVel(ux, uz); }

    // BUILDGLIDE1228
    public static Vec3 plannedOpen(Vec3 feet, double ux, double uz, double lip, boolean sprint) {
        return launchPos(feet, ux, uz, lip, sprint).add(new Vec3(0, -0.5, 0));
    }

    private static final class EdgeStops {
        static final double[][][] REST = stops();

        private static double[][][] stops() {
            double[][][] out = new double[2][REACH_PITCH.length][];
            Clear floor = (a, b, margin) -> b.y() >= margin;
            for (int mode = 0; mode < out.length; mode++) {
                Vec3 vel = launchVel(0, 1, mode == 1), open = plannedOpen(Vec3.ZERO, 0, 1, 0, mode == 1);
                for (int k = 0; k < REACH_PITCH.length; k++) {
                    double pitch = REACH_PITCH[k];
                    Vec3 look = Ballistics.direction(0, pitch);
                    double[] v = {vel.x(), vel.y(), vel.z()};
                    double y = open.y(), low = y;
                    for (int t = 0; t < REACH_HORIZON; t++) {
                        Ballistics.glideStep(v, look);
                        y += v[1];
                        low = Math.min(low, y);
                    }
                    double[] row = out[mode][k] = new double[(int) Math.ceil(FLARE_ABOVE - low) + 1];
                    for (int drop = 0; drop < row.length; drop++) {
                        Vec3 pos = open.add(new Vec3(0, drop, 0));
                        Sim sim = simulate(pos, vel, 0, pitch, 0, Vec3.ZERO, REACH_HORIZON, floor);
                        row[drop] = sim.arrived() && sim.arriveVy() >= SAFE_VY ? sim.miss() : Double.NaN;
                    }
                }
            }
            return out;
        }
    }

    public static boolean edgeFits(int drop, double fromLip, boolean sprint) {
        if (drop < 0) return false;
        for (double[] row : EdgeStops.REST[sprint ? 1 : 0])
            if (drop < row.length && Math.abs(row[drop] - fromLip) <= ARRIVE_XZ) return true;
        return false;
    }

    private static double distance(Vec3 a, Vec3 b) { return a.sub(b).length(); }
}
