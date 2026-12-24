package io.github.noncontextual.playerecho.brain.skill;

import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Aim;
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
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;

/**
 * 锤兵技能共用的读数与按键（docs/MACE.md §4.1）。档位挂在原子动作上：tier.&lt;原子&gt;（每兵抽，MaceDraw）；
 * 各档参数每个原子一个文件 skills/mace/&lt;原子&gt;.json，加载时并回 mace 表同一档、以原子名为前缀的键（descend.json 经 inherit 读同一批键）。物品一律按快照里的格号选（数字键），
 * 右键 = MOUSE_R CLICK（一次按下），左键 = MOUSE_L CLICK；视角只申请 Aim（经 AimModel）。
 */
public final class MaceKit {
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
        out.submit(Intent.of(o).put(Channel.MOUSE_L, Button.CLICK));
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
     * 地面武器（I8）：本兵 mace.groundWeapon 有货就用它；缺货时去掉缺货的、剩下的按 mace.groundWeaponP 归一，用本兵 mace.groundWeaponU 反查
     * （MaceDraw 抽，同一兵同一缺货组合结果固定）。没有这两项（未经 MaceDraw 的档案）照旧固定顺序 剑 → 斧 → 锤。都缺货为 null
     */
    public static String groundWeapon(HabitView h, boolean axe, boolean mace, boolean sword) {
        // P-105（作者 11-13「破甲秒切才拿，地面用剑 / 斧」）：身上有剑或斧时锤不当地面武器（抽到锤的兵按剩下两样归一）；只有锤的兵照旧拿锤砍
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
        Intent it = Intent.of(o).put(Channel.MOUSE_R, Button.CLICK);
        if (slot >= 0) it.put(Channel.HOTBAR, new HotbarSlot(slot));
        out.submit(it);
        return it;
    }

    /** 选格 + 左键一下（同一捆、同一 tick） */
    public static Intent attack(IntentOwner o, IntentSink out, int slot) {
        if (slot < 0) return null;
        Intent it = Intent.of(o).put(Channel.MOUSE_L, Button.CLICK);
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
        return physics(e.pos, e.lead(), e.onGround, e.gliding, s.mace.groundY, k);
    }

    public static Vec3 physics(Vec3 pos, Vec3 v, boolean onGround, boolean gliding, double groundY, double k) {
        if (k <= 0) return pos;
        if (onGround || gliding) return pos.add(new Vec3(v.x(), gliding ? v.y() : 0, v.z()).scale(Math.min(k, 15)));
        double x = pos.x(), y = pos.y(), z = pos.z(), vx = v.x(), vy = v.y(), vz = v.z();
        double floor = Double.isNaN(groundY) || y < groundY - 0.5 ? Double.NEGATIVE_INFINITY : groundY;
        int n = (int) Math.min(30, Math.round(k));
        for (int i = 0; i < n; i++) {
            x += vx;
            y = Math.max(floor, y + vy);
            z += vz;
            vx *= 0.91;
            vz *= 0.91;
            vy = y <= floor ? 0 : Ballistics.nextFallVy(vy);
        }
        return new Vec3(x, y, z);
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

    /**
     * 下落中的预瞄（docs/MACE.md §4.4）：转头有延迟，等进了触及再转就来不及（1.2 格/tick 下落时触及窗只有 2–3 tick，
     * 2026-10-27 GameTest：进触及时准星多半还差 10–20°）。所以瞄"进触及那一刻"目标相对自己的方向：按惯性推自己、
     * 按看到的速度推目标（anticipate = false 时目标不外推），找第一次眼睛到碰撞箱 ≤ 2.8 的 k（≤ 20，过顶点前就开始转），瞄
     * 目标那时的头顶附近（脚 + 0.95 × 眼高：从上往下砸时碰撞箱顶面最先进触及；地图 MinuteTech 看目标 ~1.5）减去自己到那时的位移。还够不着时退回普通跟踪。
     */
    public static Aim preAim(Snapshot s, boolean anticipate) {
        return preAim(s, s.target(), anticipate);
    }

    public static Aim preAim(Snapshot s, Snapshot.EnemyView t, boolean anticipate) {
        double lag = Math.max(0, t.viewDelay - Snapshot.EnemyView.CLIENT_LAG);
        double eyeH = Math.max(0.5, t.eye.y() - t.pos.y());
        Vec3 p = s.self.pos, v = s.self.vel, moved = Vec3.ZERO;
        for (int k = 0; k <= 20; k++) {
            Vec3 at = ahead(s, t, lag + (anticipate ? horizon(s, k) : 0));
            Vec3 eye = p.add(new Vec3(0, Ballistics.EYE, 0));
            double dx = Math.max(0, Math.abs(eye.x() - at.x()) - 0.3), dz = Math.max(0, Math.abs(eye.z() - at.z()) - 0.3);
            double dy = eye.y() < at.y() ? at.y() - eye.y() : Math.max(0, eye.y() - (at.y() + eyeH / 0.9));
            if (dx * dx + dy * dy + dz * dz <= 2.8 * 2.8) {
                Vec3 point = at.add(new Vec3(0, eyeH * 0.95, 0)).sub(moved);
                return trackBody(s, point);
            }
            p = p.add(v);
            moved = moved.add(v);
            v = new Vec3(v.x() * 0.91, Ballistics.nextFallVy(v.y()), v.z() * 0.91);
        }
        return track(s, t, anticipate ? 1.5 : 0);
    }

    /** 预计的第一次接触：哪个敌人、第几 tick、届时该看的点（已减去自己到那时的位移，视角方向与那一刻相同） */
    public record Contact(Snapshot.EnemyView e, int k, Vec3 point) {}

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
        java.util.List<Snapshot.EnemyView> all = new java.util.ArrayList<>(s.mace.others.size() + 1);
        // 档 3（AC-RNS-2）：记得的人（3 秒内看见过、此刻不在屏幕上，按最后看到的位置）也算，提前转头把他们转进视野
        boolean memory = s.predictTier >= 3;
        if (t != null && (t.visible || memory) && which.test(t)) all.add(t);
        for (Snapshot.EnemyView e : s.mace.others) if (e != t && (e.visible || memory) && which.test(e)) all.add(e);
        if (all.isEmpty()) return null;
        Vec3 p = s.self.pos, v = s.self.vel, moved = Vec3.ZERO;
        double fall = s.self.fallDistance;
        for (int k = 1; k <= to; k++) {
            if (v.y() < 0) fall -= v.y();
            if (steer && all.size() == 1) {
                Snapshot.EnemyView e = all.get(0);
                Vec3 at = ahead(s, e, horizon(s, k));
                double dx = at.x() - p.x(), dz = at.z() - p.z(), d = Math.hypot(dx, dz);
                if (d > 0.25) v = v.add(new Vec3(dx / d * Ballistics.AIR_ACCEL, 0, dz / d * Ballistics.AIR_ACCEL));
            }
            p = p.add(v);
            moved = moved.add(v);
            v = new Vec3(v.x() * 0.91, Ballistics.nextFallVy(v.y()), v.z() * 0.91);
            double h = s.mace.height(p.y());
            if (!Double.isNaN(h) && h < 0) return null;
            if (k < from || fall <= Ballistics.SMASH_MIN_FALL + 0.05) continue;
            Vec3 eye = p.add(new Vec3(0, Ballistics.EYE, 0));
            Contact best = null;
            double bestD = Double.POSITIVE_INFINITY;
            for (Snapshot.EnemyView e : all) {
                Vec3 at = ahead(s, e, Math.max(0, e.viewDelay - Snapshot.EnemyView.CLIENT_LAG) + horizon(s, k));
                double eyeH = Math.max(0.5, e.eye.y() - e.pos.y());
                double dx = Math.max(0, Math.abs(eye.x() - at.x()) - 0.3), dz = Math.max(0, Math.abs(eye.z() - at.z()) - 0.3);
                double dy = eye.y() < at.y() ? at.y() - eye.y() : Math.max(0, eye.y() - (at.y() + eyeH / 0.9));
                double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (d <= reach && d < bestD) {
                    bestD = d;
                    // 碰撞箱里面一点（离边 0.1），转头的误差不至于一偏就落到箱外
                    double top = Math.max(at.y() + 0.3, Math.min(eye.y(), at.y() + eyeH / 0.9 - 0.15));
                    best = new Contact(e, k, new Vec3(Math.max(at.x() - 0.2, Math.min(at.x() + 0.2, eye.x())), top,
                            Math.max(at.z() - 0.2, Math.min(at.z() + 0.2, eye.z()))).sub(moved));
                }
            }
            if (best != null) return sideContact(s, best, p, v, moved, fall);
        }
        return null;
    }

    /**
     * 第一次接触之后几 tick 就落地（落在人旁边，不是砸在头顶）：触及窗只剩落地前那 1–2 tick，那时最近点在它身侧、齐眼高，
     * 瞄第一次接触时的头顶会差 40–60°（4k 群战）。这种情况瞄落地前最后一 tick 的最近点；从上往下砸到头上的照旧瞄头顶
     */
    private static Contact sideContact(Snapshot s, Contact c, Vec3 p, Vec3 v, Vec3 moved, double fall) {
        Snapshot.EnemyView e = c.e();
        double eyeH = Math.max(0.5, e.eye.y() - e.pos.y());
        Vec3 lastPoint = null;
        for (int j = 1; j <= SIDE_SPAN; j++) {
            Vec3 np = p.add(v);
            double h = s.mace.height(np.y());
            if (!Double.isNaN(h) && h < 0) return lastPoint == null ? c : new Contact(e, c.k(), lastPoint);
            p = np;
            moved = moved.add(v);
            v = new Vec3(v.x() * 0.91, Ballistics.nextFallVy(v.y()), v.z() * 0.91);
            Vec3 eye = p.add(new Vec3(0, Ballistics.EYE, 0));
            Vec3 at = ahead(s, e, Math.max(0, e.viewDelay - Snapshot.EnemyView.CLIENT_LAG) + horizon(s, c.k() + j));
            double dx = Math.max(0, Math.abs(eye.x() - at.x()) - 0.3), dz = Math.max(0, Math.abs(eye.z() - at.z()) - 0.3);
            double dy = eye.y() < at.y() ? at.y() - eye.y() : Math.max(0, eye.y() - (at.y() + eyeH / 0.9));
            if (dx * dx + dy * dy + dz * dz > 9) return c;
            lastPoint = new Vec3(Math.max(at.x() - 0.2, Math.min(at.x() + 0.2, eye.x())), Math.max(at.y() + 0.3, Math.min(eye.y(), at.y() + eyeH / 0.9 - 0.15)),
                    Math.max(at.z() - 0.2, Math.min(at.z() + 0.2, eye.z()))).sub(moved);
        }
        return c;
    }

    /** 第一次接触后这么多 tick 内落地算"落在人旁边" */
    static final int SIDE_SPAN = 2;

    /** 落锤时跟着人身上靠头顶的一点：带上身体的范围，转头和近战盯人用同一套手法。人在正下方时没有范围，同 {@link #trackPoint} */
    public static Aim trackBody(Snapshot s, Vec3 at) {
        double height = 1.8, below = 1.5;
        return Aim.track(at, Aim.angularRadius(0.3, Math.max(0.5, at.sub(s.self.eye).length())),
                Aim.boxAround(s.self.eye, at, new Vec3(at.x(), at.y() - below, at.z()), 0.3, height));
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
        double dy = Angles.signedDiff(s.self.yaw, yaw), dp = s.self.pitch - Math.max(-90, Math.min(90, pitch));
        return Math.hypot(dy * Math.cos(Math.toRadians(s.self.pitch)), dp);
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
