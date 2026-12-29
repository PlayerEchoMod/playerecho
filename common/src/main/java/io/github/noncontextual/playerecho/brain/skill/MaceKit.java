package io.github.noncontextual.playerecho.brain.skill;

import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.AttackAtom;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Thrown;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;

/**
 * 锤兵技能共用的读数与按键（docs/MACE.md §4.1）。档位挂在原子动作上：tier.&lt;原子&gt;（每兵抽，MaceDraw）；
 * 各档参数每个原子一个文件 skills/mace/&lt;原子&gt;.json，加载时并回 mace 表同一档、以原子名为前缀的键（descend.json 经 inherit 读同一批键）。物品一律按快照里的格号选（数字键），
 * 右键 = MOUSE_R CLICK（一次按下），左键 = MOUSE_L CLICK；视角只申请 Aim（经 AimModel）。
 */
public final class MaceKit {
    public static final java.util.Set<Skill.Resource> STEERING = java.util.Set.of(Skill.Resource.LEGS, Skill.Resource.LOOK, Skill.Resource.CARRIER);
    /** CATCH1227 */
    public static final java.util.Set<Skill.Resource> PEARL_AWAY = java.util.Set.of(Skill.Resource.LEGS, Skill.Resource.CARRIER);

    /** 等扔的时候手上拿的：锤，没有锤拿斧 / 剑 */
    public static int airWeapon(MaceView m) {
        return m.mace >= 0 ? m.mace : m.axe >= 0 ? m.axe : m.sword;
    }

    private MaceKit() {}

    public static final int RECALL_TICKS = 40;

    public static int retryGap(HabitView h) {
        return Math.max(2, (int) Math.round(h.required("strike.retryGap")));
    }

    /** 直飞份额 = airEscape.glide × airEat.glide（截在 [0, 1]）：与珍珠 / 风弹同层可行时按它分；锤兵空中逃生（escape:maceAir）的偏好同这一条 */
    public static double flightShare(HabitView h) {
        return Math.max(0, Math.min(1, h.required("airEscape.glide") * h.required("airEat.glide")));
    }

    /** 鞘翅飞行逃生的档 = min(滑翔, 烟花)：直飞与锤兵空中逃生共用 */
    public static int flightTier(HabitView h) {
        return Math.min(tier(h, "glide"), tier(h, "firework"));
    }

    public static final int CONTACT_LOOK_AHEAD = 12;

    /** 空中扔风弹的最小俯角（4y，作者 10-28：被击飞后斜着扔）：空中只为缓冲落地往正下方扔，没低头到这个角度就不扔 */
    public static final double AIR_WIND_PITCH = 75;

    /** 这一 tick 能不能扔风弹：在地上照各技能自己的瞄准判；在空中（不是自己起跳的那一下）只在俯角 ≥ AIR_WIND_PITCH 时 */
    public static boolean airWindOk(Snapshot s) {
        return s.self.onGround || s.self.inWater || s.self.pitch >= AIR_WIND_PITCH;
    }

    public static int tier(HabitView h, String atom) {
        return (int) Math.max(0, Math.min(3, h.num("tier." + atom, 0)));
    }

    /** 这名兵在 atom 上的档对应的参数表（档 0 也有，表里不会的做法写 0）；浮点档在相邻两档间插值（AC-FSK-2），门控仍按 {@link #tier} 取整 */
    public static ProfParams params(TierTable t, HabitView h, String atom) {
        return TierLerp.of(t, h, atom, 0, 3);
    }

    /** 每兵的失误倍数 mistake.scale（AC-FSK-4；styles.json _base = 1，手搭习惯缺省 0 = 没有失误） */
    public static double mistakeScale(HabitView h) {
        return Math.max(0, h.required("mistake.scale"));
    }

    /** 快切失误率：档表 quickSwap.&lt;key&gt;（按 tier.quickSwap 插值）× mistake.scale，截到 [0, 1]；倍数为 0 时不读表 */
    public static double clickEarly(TierTable t, HabitView h, String key) {
        double scale = mistakeScale(h);
        return scale <= 0 ? 0 : Math.min(1, Math.max(0, params(t, h, "quickSwap").need(key)) * scale);
    }

    /** 只按左键（不带数字键）：clickEarly 失误的第一 tick，手上还是原来那件 */
    public static void click(IntentOwner o, IntentSink out) {
        out.submit(AttackAtom.click(o));
    }

    /** 从参数表抽一个整数（分布或数），没有该键取 fallback */
    public static int drawInt(ProfParams p, String key, Rng rng, int fallback) {
        if (p == null) return fallback;
        try {
            var d = p.dist(key);
            return d == null ? fallback : (int) Math.round(d.sample(rng));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    /** 习惯里的分布抽一次（没有该叶子取 fallback） */
    /** 地面武器的三个类别，顺序 = 缺货时累积份额的反查顺序（同 mace.groundWeapon 分布的写法顺序） */
    static final String[] GROUND = {"axe", "mace", "sword"};

    /**
     * 地面武器的偏好（I8），只在 Arms 估的血差不多时破平手：本兵 mace.groundWeapon 有货就偏它；缺货时去掉缺货的、剩下的按 mace.groundWeaponP 归一，
     * 用本兵 mace.groundWeaponU 反查（MaceDraw 抽，同一兵同一缺货组合结果固定）。没有这两项（未经 MaceDraw 的档案）按 剑 → 斧 → 锤。都缺货为 null
     */
    public static String groundWeapon(HabitView h, boolean axe, boolean mace, boolean sword) {
        // P-105（作者 11-13「破甲秒切才拿，地面用剑 / 斧」）：身上有剑或斧时不偏爱锤（抽到锤的兵按剩下两样归一）
        if (axe || sword) mace = false;
        String pref = h.str("mace.groundWeapon", "axe");
        boolean[] has = {axe, mace, sword};
        for (int i = 0; i < GROUND.length; i++) if (GROUND[i].equals(pref) && has[i]) return pref;
        double u = h.num("mace.groundWeaponU", Double.NaN), sum = 0;
        double[] w = new double[GROUND.length];
        for (int i = 0; i < GROUND.length; i++) if (has[i]) sum += w[i] = Math.max(0, h.num("mace.groundWeaponP." + GROUND[i], 0));
        if (Double.isNaN(u) || sum <= 0) return sword ? "sword" : axe ? "axe" : mace ? "mace" : null;
        double r = u * sum;
        String last = null;
        for (int i = 0; i < GROUND.length; i++) {
            if (w[i] <= 0) continue;
            last = GROUND[i];
            if ((r -= w[i]) < 0) return last;
        }
        return last;
    }

    public static double habitDraw(HabitView h, String path, Rng rng, double fallback) {
        var d = h.dist(path);
        if (d == null) return h.num(path, fallback);
        return d.sample(rng);
    }

    public static void look(IntentOwner o, IntentSink out, Aim a) {
        out.submit(Intent.of(o).put(Channel.LOOK, a));
    }

    /** 从眼睛朝 (yaw, pitch) 方向 8 格的点：Aim 换算回来就是这组角 */
    public static Vec3 along(Snapshot s, double yaw, double pitch) {
        return s.self.eye.add(Ballistics.direction(yaw, Math.max(-90, Math.min(90, pitch))).scale(8));
    }

    /** 移动键一捆：W/S、A/D、空格、疾跑（潜行恒松） */
    public static void keys(IntentOwner o, IntentSink out, int forward, int strafe, boolean jump, boolean sprint) {
        out.submit(Intent.of(o).put(Channel.MOVE_PLANAR, new Move(forward, strafe)).put(Channel.JUMP, jump).put(Channel.SPRINT, sprint)
                .put(Channel.SNEAK, false));
    }

    /** 只选格（数字键）；slot &lt; 0 不申请 */
    public static void select(IntentOwner o, IntentSink out, int slot) {
        if (slot >= 0) out.submit(Intent.of(o).subPriority(-1).put(Channel.HOTBAR, new HotbarSlot(slot)).put(Channel.MOUSE_R, Button.RELEASE));
    }

    /** 选格 + 右键一下（同一捆、同一 tick） */
    public static Intent use(IntentOwner o, IntentSink out, int slot) {
        if (slot < 0) return null;
        Intent it = io.github.noncontextual.playerecho.brain.core.UseAtom.click(o).select(slot);
        out.submit(it);
        return it;
    }

    /** 选格 + 左键一下（同一捆、同一 tick） */
    public static Intent attack(IntentOwner o, IntentSink out, int slot) {
        if (slot < 0) return null;
        Intent it = AttackAtom.click(o);
        if (slot >= 0) it.put(Channel.HOTBAR, new HotbarSlot(slot));
        out.submit(it);
        return it;
    }

    /** 跟着目标瞄：瞄准点按 B1b 规则（看到的碰撞箱上离眼睛最近的点，外推 lead tick），带角半径 */
    /**
     * 预判（AC-PRED-1，作者 10-29「我觉得预判可能要做」）：e 在看到的那一帧之后 k tick 的脚下位置，只用看得见的信息（延迟视图的位置差分速度、着地 / 腾空）。
     * 档 3：腾空按原版空中阻力 0.91（水平）与重力（vy − 0.08）× 0.98 推，地面匀速，最多 30 / 15 tick；脚不低于自己脚下地面（平地近似）。
     * 档 0–2：匀速，外推长度由调用处按原写法截（多为 10 tick，horizon）
     */
    /** 预判的外推长度：档 3 = 到接触的 tick 数（ahead 内部再截 30 / 15），档 0–2 = 原写法最多 10 tick */
    public static double horizon(Snapshot s, double k) {
        return s.predictTier >= 3 ? k : Math.min(k, 10);
    }

    public static Vec3 ahead(Snapshot s, Snapshot.EnemyView e, double k) {
        Vec3 v = e.lead();
        if (k <= 0) return e.pos;
        if (s.predictTier <= 2) return e.pos.add(v.scale(k));
        return physics(s, e, k);
    }

    /** 档 3 的物理外推（ahead 的档 3 分支；近战 / 长矛按各自原子的档调用，AC-PRED-2） */
    public static Vec3 physics(Snapshot s, Snapshot.EnemyView e, double k) {
        double floor = e == s.target() && Double.isFinite(s.mace.targetGroundY) ? s.mace.targetGroundY : s.mace.groundY;
        return physics(e.pos, e.lead(), e.onGround, e.gliding, floor, k);
    }

    public static Vec3 physics(Vec3 pos, Vec3 v, boolean onGround, boolean gliding, double groundY, double k) {
        if (k <= 0) return pos;
        if (onGround || gliding) return pos.add(new Vec3(v.x(), gliding ? v.y() : 0, v.z()).scale(Math.min(k, 15)));
        TargetPath path = new TargetPath(pos, v, groundY);
        path.advance(k);
        return path.feet();
    }

    // CHOICE1227
    public static final class TargetPath {
        private final Vec3 origin, velocity;
        private final double floor;
        private final int linearLimit;
        private double x, y, z, vx, vy, vz;
        private int tick;
        private TargetPath physical;

        private TargetPath(Vec3 pos, Vec3 v, double groundY) {
            this(pos, v, groundY, 0);
        }

        private TargetPath(Vec3 pos, Vec3 v, double groundY, int linearLimit) {
            this.linearLimit = linearLimit;
            origin = pos;
            velocity = v;
            x = pos.x(); y = pos.y(); z = pos.z();
            vx = v.x(); vy = v.y(); vz = v.z();
            floor = Double.isNaN(groundY) || y < groundY - 0.5 ? Double.NEGATIVE_INFINITY : groundY;
        }

        public static TargetPath of(Snapshot s, Snapshot.EnemyView e) {
            Vec3 v = e.lead();
            if (s.predictTier <= 2) return new TargetPath(e.pos, v, Double.NaN, 10);
            if (e.onGround || e.gliding)
                return new TargetPath(e.pos, e.gliding ? v : new Vec3(v.x(), 0, v.z()), Double.NaN, 15);
            double floor = e == s.target() && Double.isFinite(s.mace.targetGroundY) ? s.mace.targetGroundY : s.mace.groundY;
            return new TargetPath(e.pos, v, floor);
        }

        public double x() { return x; }
        public double y() { return y; }
        public double z() { return z; }

        public Vec3 feet() { return new Vec3(x, y, z); }

        private double distanceSquared(Vec3 eye, double height) {
            return DiveForecast.distanceSquared(eye.x(), eye.y(), eye.z(), x, y, z, height, 0);
        }

        public void advance(double at) {
            if (linearLimit > 0) {
                double dt = Math.min(at, linearLimit);
                x = origin.x() + velocity.x() * dt;
                y = origin.y() + velocity.y() * dt;
                z = origin.z() + velocity.z() * dt;
                return;
            }
            int n = (int) Math.min(30, Math.round(at));
            while (tick < n) {
                x += vx;
                y = Math.max(floor, y + vy);
                z += vz;
                vx *= DiveForecast.DRAG_XZ;
                vz *= DiveForecast.DRAG_XZ;
                vy = y <= floor ? 0 : Ballistics.nextFallVy(vy);
                tick++;
            }
        }
    }

    public static Aim track(Snapshot s, double leadTicks) {
        return track(s, s.target(), leadTicks);
    }

    public static Aim track(Snapshot s, Snapshot.EnemyView t, double leadTicks) {
        double lead = Math.max(0, t.viewDelay - Snapshot.EnemyView.CLIENT_LAG + leadTicks);
        Vec3 center = ahead(s, t, lead).add(new Vec3(0, Math.max(0.5, t.eye.y() - t.pos.y()) * 0.55, 0));
        // 空中只提前自己的水平运动；竖直方向不外推：下落 2 格/tick 时外推 2 tick 会把瞄准点抬到目标头顶 4 格，
        // 落到对手头上时准星朝上（replay_2026-10-27_mace P4）
        double selfLead = s.self.onGround ? 0 : leadTicks > 0 ? 2 : 0;
        Vec3 at = center.sub(new Vec3(s.self.vel.x(), 0, s.self.vel.z()).scale(selfLead));
        return Aim.track(at, Aim.angularRadius(0.3, Math.max(0.5, center.sub(s.self.eye).length())));
    }

    /** COMPOSE1227 */
    public static boolean serverReach(Snapshot s, Snapshot.EnemyView e, double k, Vec3 eye, double reach) {
        return serverReach(s, e, k, eye, reach, null);
    }

    public static boolean serverReach(Snapshot s, Snapshot.EnemyView e, double k, Vec3 eye, double reach, TargetPath shown) {
        if (e.viewDelay <= 0) return true;
        double at = horizon(s, e.viewDelay + k);
        double distance;
        if (shown == null) distance = DiveForecast.distanceSquared(eye, ahead(s, e, at), e.height(), 0);
        else {
            if (shown.physical == null) shown.physical = TargetPath.of(s, e);
            shown.physical.advance(at);
            distance = shown.physical.distanceSquared(eye, e.height());
        }
        double limit = reach + Range.ATTACK_TOLERANCE;
        return distance <= limit * limit;
    }

    /** CONTACT1228 */
    public record Arrival(int tick, Vec3 feet, double floor) {}

    public static Arrival arrival(Snapshot s, int limit) {
        var pearl = s.self.ownPearl;
        var target = s.target();
        if (pearl == null || target == null || !target.visible) return null;
        int age = pearl.flown(s.tick);
        var air = Ballistics.PEARL_AIR;
        if (age < 0 || age >= air.horizon()) return null;
        Vec3 p = air.at(pearl.from(), pearl.speed(), age);
        var body = TargetPath.of(s, target);
        double floor = target.onGround ? target.pos.y() : s.mace.targetGroundY;
        if (!Double.isFinite(floor)) floor = DiveForecast.support(s);
        for (int k = 1; k <= limit && age + k <= air.horizon(); k++) {
            Vec3 next = air.at(pearl.from(), pearl.speed(), age + k);
            body.advance(target.viewDelay + k);
            double t = Thrown.enter(p, next.sub(p), body.feet(), target.height(), age + k);
            if (t > 0 && t <= 1 && p.y() > floor) return new Arrival(k, p, floor);
            if (next.y() <= floor) break;
            p = next;
        }
        return null;
    }

    public static Contact preAim(Snapshot s, Snapshot.EnemyView t, boolean anticipate) {
        if (anticipate && s.self.ownPearl != null) {
            var next = contact(s, t, 1, CONTACT_LOOK_AHEAD, DiveForecast.REACH, e -> e.id == t.id);
            if (next != null) return next;
        }
        double lag = t.displayDelay();
        var path = TargetPath.of(s, t);
        double floor = DiveForecast.support(s), height = t.height();
        double x = s.self.pos.x(), y = s.self.pos.y(), z = s.self.pos.z();
        double vx = s.self.vel.x(), vy = s.self.vel.y(), vz = s.self.vel.z();
        for (int k = 0; k <= 20; k++) {
            if (k > 0 && y <= floor && vy <= 0) break;
            path.advance(lag + (anticipate ? k : 0));
            double ey = y + Ballistics.EYE;
            if (DiveForecast.distanceSquared(x, ey, z, path.x(), path.y(), path.z(), height, 0) <= 2.8 * 2.8) {
                var eye = new Vec3(x, ey, z);
                if (!anticipate || serverReach(s, t, k, eye, DiveForecast.REACH, path))
                    return contactAt(s, t, k, eye, path.feet());
            }
            x += vx;
            y += vy;
            z += vz;
            vx *= DiveForecast.DRAG_XZ;
            vz *= DiveForecast.DRAG_XZ;
            vy = Ballistics.nextFallVy(vy);
        }
        return null;
    }

    /** 预计的第一次接触：哪个敌人、第几 tick、届时该看的点（已减去自己到那时的位移，视角方向与那一刻相同） */
    public record Contact(Snapshot.EnemyView e, int k, Vec3 point, Vec3 feet) {
        public Aim aim(Snapshot s) {
            double radius = Ballistics.BODY_HALF_WIDTH;
            boolean partial = e.exposed != Snapshot.EnemyView.BODY_NONE || e.webFeet != e.webHead;
            return Aim.track(point, Aim.angularRadius(radius, Math.max(0.5, point.sub(s.self.eye).length())),
                    partial ? null : Aim.boxAround(s.self.eye, point, feet, radius, e.height()));
        }
    }

    private static Contact contactAt(Snapshot s, Snapshot.EnemyView e, int tick, Vec3 eye, Vec3 feet) {
        Vec3 offset = eye.sub(s.self.eye);
        return new Contact(e, tick, e.boxPoint(eye, feet).sub(offset), feet.sub(offset));
    }

    /**
     * 按原版自由下落（阻力 0.91、重力，不滑翔）推自己 1..to tick，看得见的敌人（选择器的目标与 MaceView.others）按看到的速度外推（≤ 10 tick），
     * 第一次有人眼睛到碰撞箱 ≤ reach 且届时摔落 &gt; 1.5（重锤加成）的 tick ≥ from 时返回；落地前没有返回 null。
     * 给出锤反射提前转头（触及窗只有 1–3 tick，进了触及再转来不及）与滑翔中换胸甲用
     */
    public static Contact contact(Snapshot s, int from, int to, double reach) {
        return contact(s, from, to, reach, -1);
    }

    /** prefer ≥ 0：空战控制器正按 WASD 往这个敌人身上落（AirStrike.chosen），先只看它；它不会碰到再看别人 */
    public static Contact contact(Snapshot s, int from, int to, double reach, int prefer) {
        if (prefer >= 0) {
            Contact c = contact(s, s.target(), from, to, reach, e -> e.id == prefer, true);
            if (c != null) return c;
        }
        return contact(s, s.target(), from, to, reach, e -> true, false);
    }

    /** 只看 which 选中的敌人（按惯性） */
    public static Contact contact(Snapshot s, int from, int to, double reach, java.util.function.Predicate<Snapshot.EnemyView> which) {
        return contact(s, s.target(), from, to, reach, which, false);
    }

    public static Contact contact(Snapshot s, Snapshot.EnemyView t, int from, int to, double reach, java.util.function.Predicate<Snapshot.EnemyView> which) {
        return contact(s, t, from, to, reach, which, false);
    }

    /** steer：自己按空中 WASD 往那个敌人身上修（原版空中加速度，同 AirStrike 的落点修正），不只按惯性 */
    private static Contact contact(Snapshot s, Snapshot.EnemyView t, int from, int to, double reach, java.util.function.Predicate<Snapshot.EnemyView> which, boolean steer) {
        var all = new Snapshot.EnemyView[s.mace.others.size() + 1];
        int count = 0;
        // 档 3（AC-RNS-2）：记得的人（3 秒内看见过、此刻不在屏幕上，按最后看到的位置）也算，提前转头把他们转进视野
        boolean memory = s.predictTier >= 3;
        if (t != null && (t.visible || memory && t.remembered) && which.test(t)) all[count++] = t;
        for (Snapshot.EnemyView e : s.mace.others) if (e != t && (e.visible || memory && e.remembered) && which.test(e)) all[count++] = e;
        if (count == 0 || to < 1) return null;
        TargetPath steering = steer && count == 1 ? TargetPath.of(s, all[0]) : null;
        TargetPath[] shown = null;
        Vec3 p = s.self.pos, v = s.self.vel;
        double fall = s.self.fallDistance;
        Arrival arrival = arrival(s, to);
        for (int k = 1; k <= to; k++) {
            fall = v.y() > 0 ? 0 : fall - v.y();
            if (steering != null) {
                steering.advance(horizon(s, k));
                double dx = steering.x() - p.x(), dz = steering.z() - p.z(), d = Math.hypot(dx, dz);
                if (d > 0.25) v = v.add(new Vec3(dx / d * Ballistics.AIR_ACCEL, 0, dz / d * Ballistics.AIR_ACCEL));
            }
            p = p.add(v);
            v = new Vec3(v.x() * 0.91, Ballistics.nextFallVy(v.y()), v.z() * 0.91);
            if (arrival != null && k == arrival.tick) {
                p = arrival.feet;
                fall = 0;
            }
            double h = arrival != null && k >= arrival.tick ? p.y() - arrival.floor : s.mace.height(p.y());
            if (h <= 0) return null;
            if (k < from || fall <= Ballistics.SMASH_MIN_FALL) continue;
            Vec3 eye = p.add(new Vec3(0, Ballistics.EYE, 0));
            if (shown == null) {
                shown = new TargetPath[count];
                if (steering != null && all[0].displayDelay() == 0) shown[0] = steering;
                else for (int i = 0; i < count; i++) shown[i] = TargetPath.of(s, all[i]);
            }
            int best = -1;
            double bestD = Double.POSITIVE_INFINITY;
            for (int i = 0; i < count; i++) {
                var e = all[i];
                var path = shown[i];
                if (path != steering) path.advance(horizon(s, e.displayDelay() + k));
                double d = path.distanceSquared(eye, e.height());
                if (d <= reach * reach && d < bestD && serverReach(s, e, k, eye, reach, path)) {
                    bestD = d;
                    best = i;
                }
            }
            if (best >= 0) {
                var path = shown[best];
                return bestLook(s, contactAt(s, all[best], k, eye, path.feet()), p, v, path, reach + REACH_SPARE);
            }
        }
        return null;
    }

    /**
     * 够得着的那几 tick 里往哪看最可能砸中：每一 tick 的最近点当一个候选方向，看这个方向在哪几 tick 打得到他、头到时候转不转得到
     * （{@link Ballistics#turnLeft}），合起来砸中机会最大的赢，一样大看早的。落在人旁边、垂直砸在头顶都由它分出来
     */
    private static Contact bestLook(Snapshot s, Contact first, Vec3 p, Vec3 v, TargetPath path, double reach) {
        Snapshot.EnemyView e = first.e();
        Contact[] at = new Contact[LOOK_SPAN];
        Vec3[] eyes = new Vec3[LOOK_SPAN];
        int n = 0;
        while (true) {
            Vec3 eye = p.add(new Vec3(0, Ballistics.EYE, 0));
            if (n > 0 && (s.mace.height(p.y()) <= 0 || path.distanceSquared(eye, e.height()) > reach * reach
                    || !serverReach(s, e, first.k() + n, eye, reach, path))) break;
            eyes[n] = eye;
            at[n] = n == 0 ? first : contactAt(s, e, first.k() + n, eye, path.feet());
            if (++n == LOOK_SPAN) break;
            p = p.add(v);
            v = new Vec3(v.x() * DiveForecast.DRAG_XZ, Ballistics.nextFallVy(v.y()), v.z() * DiveForecast.DRAG_XZ);
            path.advance(horizon(s, e.displayDelay() + first.k() + n));
        }
        if (n == 1) return first;
        Contact best = first;
        double top = -1;
        for (int i = 0; i < n; i++) {
            Vec3 to = at[i].point().sub(s.self.eye);
            double far = Math.max(1e-6, to.length());
            Vec3 look = to.scale(1 / far);
            double turn = Angles.between(s.self.yaw, s.self.pitch, Ballistics.yawTo(to.x(), to.z()), Ballistics.pitchTo(to.x(), to.y(), to.z()));
            double miss = 1;
            for (int j = 0; j < n; j++) {
                Vec3 feet = at[j].feet().add(eyes[j].sub(s.self.eye));
                if (!crosses(eyes[j], look, feet, e.height(), reach)) continue;
                double left = Ballistics.turnLeft(s.lift.turnLeft, turn, at[j].k());
                double size = Aim.angularRadius(Ballistics.BODY_HALF_WIDTH, at[j].point().sub(s.self.eye).length());
                miss *= left < 1e-6 ? 0 : Math.exp(-size * size / (left * left));
            }
            if (1 - miss > top + 1e-9) {
                top = 1 - miss;
                best = at[i];
            }
        }
        return best;
    }

    /** 从 eye 沿 look 看出去，reach 以内碰不碰得到站在 feet 的人 */
    private static boolean crosses(Vec3 eye, Vec3 look, Vec3 feet, double height, double reach) {
        double half = Ballistics.BODY_HALF_WIDTH, near = 0, far = reach;
        double[] from = {eye.x() - feet.x() + half, eye.y() - feet.y(), eye.z() - feet.z() + half}, dir = {look.x(), look.y(), look.z()},
                size = {2 * half, height, 2 * half};
        for (int a = 0; a < 3; a++) {
            if (Math.abs(dir[a]) < 1e-9) {
                if (from[a] < 0 || from[a] > size[a]) return false;
                continue;
            }
            double one = -from[a] / dir[a], two = (size[a] - from[a]) / dir[a];
            near = Math.max(near, Math.min(one, two));
            far = Math.min(far, Math.max(one, two));
        }
        return near <= far;
    }

    /** 最多看够得着以后这么多 tick：每 tick 掉 1 格以上，触及窗本来就只有几 tick */
    private static final int LOOK_SPAN = 4;
    /** 调用方报来的触及留了这么多余量 */
    private static final double REACH_SPARE = 0.1;

    public static Aim trackBody(Snapshot s, Snapshot.EnemyView e, Vec3 eye, Vec3 feet) {
        return contactAt(s, e, 0, eye, feet).aim(s);
    }

    /** 跟一个世界点（俯冲瞄点等），角半径按 halfWidth */
    public static Aim trackPoint(Snapshot s, Vec3 at, double halfWidth) {
        return Aim.track(at, Aim.angularRadius(halfWidth, Math.max(0.5, at.sub(s.self.eye).length())));
    }

    /**
     * 低头 / 抬头到 (yaw, pitch)：用跟踪式（带视觉修正）而不是 steady，AimModel 的终点误差在 throwDeg 以内也会被看见并修掉
     * （steady 在约 10° 内不修，风弹跳会停在 79° 就扔，replay_2026-10-27_mace P3）。俯仰贴 ±90° 时 AimModel 的过冲被原版俯仰钳住。
     */
    public static Aim flick(Snapshot s, double yaw, double pitch, double tolDeg) {
        return Aim.track(along(s, yaw, pitch), tolDeg);
    }

    /** 当前朝向离 (yaw, pitch) 多远（低头时 yaw 差按 cos(pitch) 缩，同 Descend.aimed） */
    public static double aimError(Snapshot s, double yaw, double pitch) {
        return aimError(s.self.yaw, s.self.pitch, yaw, pitch);
    }

    public static double aimError(double fromYaw, double fromPitch, double yaw, double pitch) {
        double dy = Angles.signedDiff(fromYaw, yaw), dp = fromPitch - Math.clamp(pitch, -90, 90);
        return Math.hypot(dy * Math.cos(Math.toRadians(fromPitch)), dp);
    }

    /** 主手现在拿的是不是这一格 */
    public static boolean holding(Snapshot s, int slot) {
        return slot >= 0 && s.inv.selected == slot;
    }

    /** 往世界方向 (dx, dz) 走要按的前后 / 左右键（按此刻的朝向） */
    public static io.github.noncontextual.playerecho.brain.core.Move toward(Snapshot s, double dx, double dz) {
        double yaw = Math.toRadians(s.self.yaw), fx = -Math.sin(yaw), fz = Math.cos(yaw);
        double f = dx * fx + dz * fz, st = dx * fz - dz * fx;
        return new io.github.noncontextual.playerecho.brain.core.Move(Math.abs(f) < 0.05 ? 0 : f > 0 ? 1 : -1, Math.abs(st) < 0.05 ? 0 : st > 0 ? 1 : -1);
    }

    /** 按血量比着选、每 tick 重想，直到真的动手：最高一档和完全体；maceDef.weighOff 给 GameTest 对照组用 */
    public static boolean weighs(HabitView h) {
        return (io.github.noncontextual.playerecho.brain.data.Perfect.on(h) || TierLerp.x(h, "maceDefence", 2, 3) >= WEIGH_TIER) && h.num("maceDef.weighOff", 0) < 0.5;
    }

    private static final double WEIGH_TIER = 2.5;
}
