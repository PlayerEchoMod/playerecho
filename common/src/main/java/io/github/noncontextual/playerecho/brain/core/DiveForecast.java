package io.github.noncontextual.playerecho.brain.core;

/**
 * 防锤的落点 / 伤害预报（design/mace_defence_drift_design.md A2，机制核对 §0.1）：纯函数，输入只有看得见的量与自己的装备。
 * 弹道步与 MaceKit.physics 同一公式（先移动、再 vy ← (vy − 0.08)·0.98、水平 × 0.91；单元测试逐位对照）；
 * 滑翔步照 LivingEntity.calcGlidingVelocity（先算速度、再移动）。
 */
public final class DiveForecast {
    public static final double G = 0.08, DRAG_Y = 0.98, DRAG_XZ = 0.91;
    /** 实体交互距离（眼睛到碰撞箱最近点） */
    public static final double REACH = Range.MELEE_REACH;
    /** 锤加成的下落门槛（MaceItem.shouldDealAdditionalDamage：fallDistance > 1.5 且不在滑翔） */
    public static final double MIN_FALL = Ballistics.SMASH_MIN_FALL;
    public static final int HORIZON = 40;
    /** 玩家站立眼高、碰撞箱半宽 / 高 */
    public static final double EYE = Ballistics.EYE, HALF = Ballistics.BODY_HALF_WIDTH, HEIGHT = 2 * Ballistics.BODY_HALF_HEIGHT, GLIDE_HEIGHT = 2 * HALF;
    /** 地面上自己速度的每 tick 衰减（地面滑度 0.6 × 0.91） */
    public static final double GROUND_DECAY = 0.546;

    private DiveForecast() {}

    /** 一个物体：位置、速度（格 / tick） */
    public record Body(double x, double y, double z, double vx, double vy, double vz, double support, boolean linear,
                       double height) {
        public Body(double x, double y, double z, double vx, double vy, double vz, double support, boolean linear) {
            this(x, y, z, vx, vy, vz, support, linear, HEIGHT);
        }

        public Body(double x, double y, double z, double vx, double vy, double vz) {
            this(x, y, z, vx, vy, vz, Double.NEGATIVE_INFINITY, false);
        }

        public static Body moving(Vec3 feet, Vec3 speed, double support, boolean linear, double height) {
            return new Body(feet.x(), feet.y(), feet.z(), speed.x(), speed.y(), speed.z(),
                    support <= feet.y() ? support : Double.NEGATIVE_INFINITY, linear, height);
        }

        public Body withVel(double nvx, double nvy, double nvz) {
            return new Body(x, y, z, nvx, nvy, nvz, support, linear, height);
        }
    }

    /**
     * 看到的位置差 → 下一步要用的速度：非滑翔时原版先移动再更新速度，位置差是更新前的速度，补一次更新；
     * 滑翔时先更新再移动，位置差就是当前速度
     */
    public static Body observed(double x, double y, double z, double dx, double dy, double dz, boolean gliding) {
        return gliding ? new Body(x, y, z, dx, dy, dz) : new Body(x, y, z, dx * DRAG_XZ, (dy - G) * DRAG_Y, dz * DRAG_XZ);
    }

    /** 非滑翔空中一步：先按速度移动，再更新速度 */
    public static Body ballisticStep(Body b) {
        return new Body(b.x + b.vx, b.y + b.vy, b.z + b.vz, b.vx * DRAG_XZ, (b.vy - G) * DRAG_Y, b.vz * DRAG_XZ);
    }

    /** 滑翔一步（calcGlidingVelocity，俯仰 / 偏航保持不变）：先算新速度、再移动 */
    public static Body glideStep(Body b, double yawDeg, double pitchDeg) {
        double[] v = {b.vx, b.vy, b.vz};
        Ballistics.glideStep(v, yawDeg, pitchDeg);
        return new Body(b.x + v[0], b.y + v[1], b.z + v[2], v[0], v[1], v[2]);
    }

    /** 眼睛 (ex, ey, ez) 到脚下在 (x, y, z) 的玩家碰撞箱最近点的距离 */
    public static double eyeToBox(double ex, double ey, double ez, double x, double y, double z) {
        return Math.sqrt(distanceSquared(ex, ey, ez, x, y, z, HEIGHT, 0));
    }

    public static double distanceSquared(Vec3 eye, Vec3 feet, double height, double steer) {
        return distanceSquared(eye.x(), eye.y(), eye.z(), feet.x(), feet.y(), feet.z(), height, steer);
    }

    public static double distanceSquared(double ex, double ey, double ez, double x, double y, double z, double height, double steer) {
        double dx = Math.max(0, Math.abs(ex - x) - HALF), dz = Math.max(0, Math.abs(ez - z) - HALF);
        double dy = Math.max(0, Math.max(y - ey, ey - y - height));
        if (steer <= 0) return dx * dx + dy * dy + dz * dz;
        double horizontal = Math.max(0, Math.hypot(dx, dz) - steer);
        return horizontal * horizontal + dy * dy;
    }

    /** CONTACT1227 */
    private static double span(Body me, boolean onGround, int k) {
        if (onGround) return k >= 0 && k <= HORIZON ? GROUND_SPAN[k] : drift(GROUND_DECAY, k);
        return me.linear ? k : Ballistics.airDrift(k);
    }

    public static double[] selfAt(Body me, boolean onGround, int k) {
        double s = span(me, onGround, k);
        return new double[]{me.x + me.vx * s, onGround ? me.y : altitude(me, k), me.z + me.vz * s};
    }

    // CONTACT1227
    private static double altitude(Body me, int k) {
        return Math.max(me.support, me.linear ? me.y + k * me.vy : freeFall(me, k));
    }

    private static final double TERMINAL = G * DRAG_Y / (1 - DRAG_Y);
    private static final double[] FALL_SPAN = new double[HORIZON + 1];
    private static final double[] GROUND_SPAN = new double[HORIZON + 1];
    private static final double[] STEER_SPAN = new double[HORIZON + 1];
    static {
        for (int i = 0; i <= HORIZON; i++) {
            FALL_SPAN[i] = drift(DRAG_Y, i);
            GROUND_SPAN[i] = drift(GROUND_DECAY, i);
            STEER_SPAN[i] = Ballistics.airSteer(i + 1, true);
        }
    }

    private static double drift(double drag, int k) {
        return (1 - Math.pow(drag, k)) / (1 - drag);
    }

    private static double freeFall(Body b, int k) {
        double drift = k >= 0 && k <= HORIZON ? FALL_SPAN[k] : drift(DRAG_Y, k);
        return b.y + (b.vy + TERMINAL) * drift - k * TERMINAL;
    }

    public static double support(Snapshot s) {
        return s.self.onGround ? s.self.pos.y() : s.mace.groundY <= s.self.pos.y() ? s.mace.groundY : Double.NEGATIVE_INFINITY;
    }

    public static Body defender(Snapshot s) {
        return Body.moving(s.self.pos, s.self.vel, support(s), s.self.gliding || s.self.inWater,
                s.self.gliding ? GLIDE_HEIGHT : HEIGHT);
    }

    public static double floor(Snapshot s, Snapshot.ThreatView v) {
        return floor(s, v.id, v.pos);
    }

    public static double floor(Snapshot s, int id, Vec3 feet) {
        if (s.target() != null && s.target().id == id && Double.isFinite(s.mace.targetGroundY)
                && s.mace.targetGroundY < feet.y()) return s.mace.targetGroundY;
        double base = support(s);
        return base < feet.y() ? base : Double.NEGATIVE_INFINITY;
    }

    public record Incoming(Body body, double fall, double floor) {
        // CONTACT1228
        public double exposure(Snapshot.ThreatView v, Path path, Path still) {
            if (body.y <= floor) return 0;
            var hit = new Search(path, still, path.changed(still) + (int) Snapshot.EnemyView.CLIENT_LAG, null);
            if (!v.gliding) {
                var d = drop(body, fall, floor, 0, false);
                if (d != null) hit.tryDrop(d);
                return hit.result.chance();
            }
            int possible = 0, contacts = 0;
            Body b = body;
            double f = fall;
            for (int k = 0; k < hit.end && b.y > floor; k++) {
                hit.result = Strike.NONE;
                hit.release(b.x, b.y, b.z, b.vx, b.vy, b.vz, f, floor, k);
                possible++;
                if (hit.result.tick() >= 0) contacts++;
                b = glideStep(b, v.yaw, v.pitch);
                f = b.vy > Ballistics.GLIDE_SAFE_VY ? 1 : f - b.vy;
            }
            return possible == 0 ? 0 : (double) contacts / possible;
        }

        public Forecast against(Snapshot.ThreatView v, Body me, boolean ground, boolean glideBranch) {
            if (body.y <= floor) return Forecast.NONE;
            return forecast(body, v.gliding, v.yaw, v.pitch, fall, me, ground, floor, glideBranch);
        }
    }

    public static double fallAfterImpulse(double fall, double vy, boolean gliding) {
        if (gliding && vy > Ballistics.GLIDE_SAFE_VY) return 1;
        return vy > 0 ? 0 : fall;
    }

    public static Incoming incoming(Snapshot s, Snapshot.ThreatView v, double fall) {
        Vec3 speed = MaceWatch.velocity(v);
        Body b = observed(v.pos.x(), v.pos.y(), v.pos.z(), speed.x(), speed.y(), speed.z(), v.gliding);
        double floor = floor(s, v);
        int lag = (int) Math.clamp(s.tick - v.frame, 0, HORIZON);
        for (int i = 0; i < lag && b.y > floor; i++) {
            Body n = v.gliding ? glideStep(b, v.yaw, v.pitch) : ballisticStep(b);
            fall = v.gliding && n.vy > Ballistics.GLIDE_SAFE_VY ? 1 : fall + Math.max(0, b.y - n.y);
            b = n;
        }
        return new Incoming(b, fall, floor);
    }

    /** COMPOSE1227 */
    public interface Path {
        int length();
        double x(int tick);
        double y(int tick);
        double z(int tick);
        double height(int tick);

        default int changed(Path prior) {
            if (prior == null) return 0;
            int end = Math.min(length(), prior.length());
            for (int i = 0; i < end; i++)
                if (x(i) != prior.x(i) || y(i) != prior.y(i) || z(i) != prior.z(i) || height(i) != prior.height(i)) return i;
            return end;
        }
    }

    public static boolean armed(Snapshot.ThreatView v) {
        return v.visible && !v.onGround && (v.mayMace || "mace".equals(v.mainHandClass));
    }

    public static boolean canSmash(double fall, double vy, double distance) {
        return falling(fall, vy) && distance <= REACH;
    }

    private static boolean falling(double fall, double vy) {
        return vy < 0 && fall > MIN_FALL;
    }

    /** 一次推演的结果：接触 tick（没有为 −1）、接触时的下落距离、接触时他的脚下位置与我的预测位置 */
    public record Contact(int tick, double fall, double x, double y, double z, double mx, double mz) {
        public static final Contact NONE = new Contact(-1, 0, 0, 0, 0, 0, 0);

        public boolean hit() {
            return tick >= 0;
        }
    }

    /**
     * 从 b 开始弹道推演 HORIZON − start tick：每 tick 后若下落距离 &gt; 1.5、眼睛到我预测碰撞箱 ≤ REACH 就是接触（返回从 0 起算的 tick），
     * 落到地面（floor）先于接触则无接触。fall0 = 起点已有的下落距离；start = 起点在整段推演里的 tick 偏移
     */
    public static Contact ballistic(Body b, double fall0, Body me, boolean meOnGround, double floor, int start) {
        double fall = fall0, x = b.x, y = b.y, z = b.z, vx = b.vx, vy = b.vy, vz = b.vz;
        for (int k = start + 1; k <= HORIZON; k++) {
            x += vx;
            y += vy;
            z += vz;
            if (y <= floor) return Contact.NONE;
            if (vy < 0) fall -= vy;
            vx *= DRAG_XZ;
            vy = (vy - G) * DRAG_Y;
            vz *= DRAG_XZ;
            if (!falling(fall, vy)) continue;
            double span = span(me, meOnGround, k);
            double mx = me.x + me.vx * span, mz = me.z + me.vz * span;
            double my = meOnGround ? me.y : altitude(me, k);
            if (distanceSquared(x, y + EYE, z, mx, my, mz, me.height, 0) <= REACH * REACH)
                return new Contact(k, fall, x, y, z, mx, mz);
        }
        return Contact.NONE;
    }

    /** 两分支的预报：ETA_min / ETA_max（无接触为 −1）与最早的那次接触 */
    public record Forecast(int etaMin, int etaMax, Contact first, Drop immediate, Drop delayed, Glide chase) {
        public static final Forecast NONE = new Forecast(-1, -1, Contact.NONE);

        public Forecast(int etaMin, int etaMax, Contact first) {
            this(etaMin, etaMax, first, null, null, null);
        }

        public double fallAtMin() {
            return first.fall();
        }

        public boolean threat() {
            return etaMin >= 0;
        }

        public int horizon() {
            return Math.max(Math.max(etaMin, chase == null ? 0 : HORIZON), Math.max(immediate == null ? 0 : immediate.last,
                    delayed == null ? 0 : delayed.last));
        }

        // CONTACT1228
        public double risk(Path path, Path still) {
            if (!threat()) return 0;
            if (immediate == null && delayed == null && chase == null) return 1;
            return strike(path, still).chance();
        }

        public Strike strike(Path path, Path still) {
            return strike(path, still, null);
        }

        public Strike strike(Path path, Path still, ShieldFront.Cover guard) {
            return strike(path, still, guard, HORIZON);
        }

        // LATEGUARD1228
        public Strike strike(Path path, Path still, ShieldFront.Cover guard, int through) {
            int seen = path.changed(still) + (int) Snapshot.EnemyView.CLIENT_LAG;
            var hit = new Search(path, still, seen, guard, through);
            if (immediate != null) hit.tryDrop(immediate);
            if (delayed != null) hit.tryDrop(delayed);
            if (chase != null) chase.search(hit);
            return hit.result;
        }
    }

    /**
     * A2：不在滑翔 → 只算弹道；在滑翔 → 俯仰 / 偏航保持滑翔，任一 tick j 换甲转弹道（换甲到出锤至少 1 tick），
     * 取所有转入点里最早 / 最晚的接触。glideBranch = false（档 2）时把滑翔者也当弹道
     */
    public static Forecast forecast(Body diver, boolean gliding, double yaw, double pitch, double fallEst, Body me, boolean meOnGround,
                                    double floor, boolean glideBranch) {
        if (!gliding && diver.y > floor && canSmash(fallEst, diver.vy,
                Math.sqrt(distanceSquared(diver.x, diver.y + EYE, diver.z, me.x, me.y, me.z, me.height, 0)))) {
            var now = new Contact(0, fallEst, diver.x, diver.y, diver.z, me.x, me.z);
            return new Forecast(0, 0, now, drop(diver, fallEst, floor, 0, false), null, null);
        }
        if (!gliding || !glideBranch) {
            double fall = gliding ? 1 : fallEst;
            Contact c = ballistic(diver, fall, me, meOnGround, floor, 0);
            return c.hit() ? new Forecast(c.tick(), c.tick(), c, drop(diver, fall, floor, 0, gliding), null, null) : Forecast.NONE;
        }
        int lo = -1, hi = -1;
        Contact first = Contact.NONE;
        Body cut = null;
        int cutAt = 0;
        double cutFall = 0;
        double fall = fallEst;
        Body b = diver;
        for (int j = 0; j < HORIZON; j++) {
            // 第 j tick 换甲：从这一 tick 的位置起弹道，第 j + 1 tick 起才可能出锤
            Contact c = ballistic(b, fall, me, meOnGround, floor, j);
            if (c.hit()) {
                if (lo < 0 || c.tick() < lo) {
                    lo = c.tick();
                    first = c;
                    cut = b;
                    cutAt = j;
                    cutFall = fall;
                }
                hi = Math.max(hi, c.tick());
            }
            Body n = glideStep(b, yaw, pitch);
            // 滑翔中 vy > −0.5 时原版把摔落距离压到 1（limitFallDistance）
            fall = n.vy > Ballistics.GLIDE_SAFE_VY ? 1 : fall + Math.max(0, b.y - n.y);
            b = n;
            if (b.y <= floor) break;
        }
        return lo < 0 ? Forecast.NONE : new Forecast(lo, hi, first,
                drop(diver, fallEst, floor, 0, true),
                cutAt == 0 ? null : drop(cut, cutFall, floor, cutAt, true), Glide.of(diver, fallEst, yaw, pitch, floor, 0));
    }

    /** 起手预报的俯冲水平速度上限（格 / tick，覆盖风弹爆发，AI 助手代定）与扫描步长 */
    public static final double SETUP_U_MAX = 1.2, SETUP_U_STEP = 0.02;

    /** 起手预报的结果：最坏的那条俯冲、它的水平速度（朝我）、俯冲起点（顶点，速度已换成俯冲速度）与起点的摔落距离 / tick 偏移 */
    public record Setup(Forecast forecast, double ux, double uz, Body start, double fall0, int startTick) {}

    /**
     * 档 3 读起手（design/mace_defence_drift_design.md part 9 §1）：他还在上升 / 顶点 / 停滑时，先按弹道推到顶点（vy ≤ 0），
     * 再从顶点以朝我预测位置的水平速度 u ∈ [0, SETUP_U_MAX] 俯冲，取最早接触的一条（同 tick 取接触时离我最近的）。
     * 在滑翔时按"现在停滑"：位置差即当前速度，之后走弹道。没有任何 u 能接触时返回 null
     */
    public static Setup setup(Body diver, double fallEst, Body me, boolean meOnGround, double floor) {
        Body b = diver;
        int k = 0;
        while (b.vy > 0 && k < HORIZON) {
            b = ballisticStep(b);
            k++;
        }
        double fall0 = k == 0 ? fallEst : 0;
        double[] m = selfAt(me, meOnGround, k);
        double hx = m[0] - b.x, hz = m[2] - b.z, hl = Math.hypot(hx, hz);
        Contact best = null;
        Body bestStart = null;
        double bux = 0, buz = 0, bestSep = Double.MAX_VALUE;
        for (double u = 0; u <= SETUP_U_MAX + 1e-9; u += SETUP_U_STEP) {
            double ux = hl > 1e-6 ? u * hx / hl : 0, uz = hl > 1e-6 ? u * hz / hl : 0;
            Body start = b.withVel(ux, Math.min(0, b.vy), uz);
            Contact c = ballistic(start, fall0, me, meOnGround, floor, k);
            if (!c.hit()) continue;
            double sep = Math.hypot(c.x() - c.mx(), c.z() - c.mz());
            if (best == null || c.tick() < best.tick() || c.tick() == best.tick() && sep < bestSep) {
                best = c;
                bestStart = start;
                bestSep = sep;
                bux = ux;
                buz = uz;
            }
            if (hl <= 1e-6) break;
        }
        return best == null ? null : new Setup(new Forecast(best.tick(), best.tick(), best,
                drop(bestStart, fall0, floor, k, true), null, null), bux, buz, bestStart, fall0, k);
    }

    /** 疾跑加速度（0.1 × 1.3）：地面每 tick 位移 = v + a，之后 v ← (v + a) × GROUND_DECAY */
    public static final double SPRINT_ACCEL = 0.13;

    // CONTACT1228
    public record Drop(Body origin, int start, int first, int last, double apex) {}

    private static Drop drop(Body b, double fall, double floor, int start, boolean skipStart) {
        int first = -1, last = -1;
        double y = b.y, vy = b.vy, apex = vy > 0 ? y : y + fall;
        for (int k = start; k <= HORIZON && y > floor; k++) {
            if ((!skipStart || k > start) && falling(apex - y, vy)) {
                if (first < 0) first = k;
                last = k;
            }
            y += vy;
            apex = Math.max(apex, y);
            vy = Ballistics.nextFallVy(vy);
        }
        return first < 0 ? null : new Drop(b, start, first, last, apex);
    }

    public record Strike(double chance, double fall, int tick) {
        static final Strike NONE = new Strike(0, 0, -1);
    }

    private static final class Search {
        final Path me, still;
        final int seen, end;
        Strike result = Strike.NONE;

        final ShieldFront.Cover guard;

        Search(Path me, Path still, int seen, ShieldFront.Cover guard) {
            this(me, still, seen, guard, HORIZON);
        }

        Search(Path me, Path still, int seen, ShieldFront.Cover guard, int through) {
            this.guard = guard;
            this.me = me;
            this.still = still;
            this.seen = seen;
            end = Math.min(through, Math.min(me.length() - 1, HORIZON));
        }

        void tryDrop(Drop d) {
            Body b = d.origin;
            for (int k = Math.min(d.last, end); k >= d.first; k--) {
                int t = k - d.start;
                double y = freeFall(b, t);
                if (d.apex - y <= result.fall) break;
                double span = Ballistics.airDrift(t);
                contact(b.x + b.vx * span, y, b.z + b.vz * span, d.apex - y, t, k);
            }
        }

        void contact(double x, double y, double z, double fall, int t, int k) {
            double eye = y + EYE, my = me.y(k), height = me.height(k);
            if (eye > my + height + REACH || eye < my - REACH) return;
            double mx = me.x(k), mz = me.z(k);
            // GUARDSIDE1228
            boolean direct = guard != null && guard.active(k)
                    && distanceSquared(x, eye, z, mx, my, mz, height, 0) <= REACH * REACH;
            int free = Math.clamp(k - seen, 0, t);
            double steer = STEER_SPAN[free];
            if (!direct && still != null && free < t) {
                double dx = still.x(k) - x, dz = still.z(k) - z, gap = Math.hypot(dx, dz);
                if (gap > 0) {
                    double f = Math.min(1, (STEER_SPAN[t] - steer) / gap);
                    x += dx * f;
                    z += dz * f;
                }
            }
            if (guard != null && guard.blocks(x - mx, z - mz, k)) return;
            if (direct || distanceSquared(x, eye, z, mx, my, mz, height, steer) <= REACH * REACH)
                result = new Strike(1, fall, k);
        }

        void release(double x, double y, double z, double vx, double vy, double vz, double fall, double floor, int cut) {
            for (int k = cut + 1; k <= end; k++) {
                x += vx;
                y += vy;
                z += vz;
                if (y <= floor) return;
                fall = vy > 0 ? 0 : fall - vy;
                vx *= DRAG_XZ;
                vy = Ballistics.nextFallVy(vy);
                vz *= DRAG_XZ;
                if (fall > result.fall && falling(fall, vy)) contact(x, y, z, fall, k - cut, k);
            }
        }
    }

    /** CONTACT1228 */
    public record Glide(Body origin, double fall, Vec3 heading, double floor, int start) {
        static Glide of(Body b, double fall, double yaw, double pitch, double floor, int start) {
            return new Glide(b, fall, Ballistics.direction(yaw, pitch), floor, start);
        }

        private void search(Search hit) {
            double x = origin.x, y = origin.y, z = origin.z, f = fall;
            double[] v = {origin.vx, origin.vy, origin.vz};
            for (int k = start + 1; k < hit.end && y > floor; k++) {
                Vec3 aim = heading;
                if (k > hit.seen) {
                    double dx = hit.me.x(k) - x, dz = hit.me.z(k) - z;
                    double gap = Math.hypot(dx, dz);
                    if (gap > 0) aim = new Vec3(dx / gap, 0, dz / gap);
                }
                Ballistics.glideStep(v, aim);
                x += v[0];
                y += v[1];
                z += v[2];
                f = v[1] > Ballistics.GLIDE_SAFE_VY ? 1 : f - v[1];
                if (y > floor) hit.release(x, y, z, v[0], v[1], v[2], f, floor, k);
            }
        }
    }

    // CONTACT1228
    public static Strike again(Body b, double fall, boolean gliding, double yaw, double pitch, Path me, double floor, int start) {
        var hit = new Search(me, null, start + (int) Snapshot.EnemyView.CLIENT_LAG, null);
        var d = drop(b, fall, floor, start, true);
        if (d != null) hit.tryDrop(d);
        if (gliding) Glide.of(b, fall, yaw, pitch, floor, start).search(hit);
        return hit.result;
    }

    // ---------------- 伤害 ----------------

    /** 锤加成（MACE.md §3）：d ≤ 3：4d；3 &lt; d ≤ 8：12 + 2(d − 3)；d &gt; 8：22 + (d − 8)；d ≤ 1.5 为 0 */
    public static double maceBonus(double d) {
        if (d <= MIN_FALL) return 0;
        if (d <= 3) return 4 * d;
        if (d <= 8) return 12 + 2 * (d - 3);
        return 22 + (d - 8);
    }

    /** 锤基础伤害（满冷却） */
    public static final double MACE_BASE = Mechanics.baseDamage("mace");

    /**
     * 打到我身上的伤害：raw 先过护甲（破甲 breachLevel 每级让减伤分数 −0.15）→ 保护 EPF → 抗性提升（等级 resistance，−1 = 无）
     * （DamageUtil.getDamageLeft / getInflictedDamage）
     */
    public static double afterArmor(double raw, double armor, double toughness, int breachLevel, double epf, int resistance) {
        double f = 2 + toughness / 4;
        double g = Math.max(armor * 0.2, Math.min(armor - raw / f, 20));
        double h = Math.max(0, Math.min(1, g / 25 - 0.15 * breachLevel));
        double d = raw * (1 - h);
        d *= 1 - Math.max(0, Math.min(epf, 20)) / 25;
        if (resistance >= 0) d *= Math.max(0, 1 - 0.2 * (resistance + 1));
        return d;
    }

    /**
     * Ê：下落 d 格后出锤，按暴击计（暴击 ×1.5 乘在 基础 + 锤加成 + 密度 之上，§0.1 第 2 行），再过我的护甲。
     * density = 密度等级（每级每格 +0.5），breach = 破甲等级
     */
    public static double received(Snapshot.SelfView me, double fall, boolean glint, int mode) {
        return received(me, fall, glint, mode, Snapshot.Armor.ZERO);
    }

    public static double received(Snapshot.SelfView me, double fall, boolean glint, int mode, Snapshot.Armor change) {
        double armor = Math.max(0, me.armor + change.points());
        double toughness = Math.max(0, me.toughness + change.toughness());
        double epf = me.protEpf + change.protection();
        if (!glint || mode <= 0) return maceDamage(fall, 0, 0, armor, toughness, epf, me.resistance);
        double density = maceDamage(fall, 5, 0, armor, toughness, epf, me.resistance);
        return mode == 1 ? density : Math.max(density, maceDamage(fall, 0, 4, armor, toughness, epf, me.resistance));
    }

    public static double maceDamage(double d, int density, int breach, double armor, double toughness, double epf, int resistance) {
        double raw = Ballistics.smashRaw(d, density, 1, true);
        return afterArmor(raw, armor, toughness, breach, epf, resistance);
    }
}
