package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.control.nav.BodySweep;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Ceiling;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Contact;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.GroundSpot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Knockback;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.MoveGuard;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.WeaponProfile;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

/**
 * 一名兵近战走位的共用状态（R4-10，design/v3_fixes_1105.md「近战两种打法的走位」，每兵一份，宿主分给出手技能、Strafe、KeepRange）：
 * <ul>
 * <li>打法：在跑的近战打法（击退流 / 暴击流，s2_design S2b A35：打法每 tick 写）；还没有打法写过（锤打法的地面组）时 = 最近一次被 MainSlot 选中开始的出手技能。</li>
 * <li>击退流控距：SprintHit 判定本 tick 在控距时盖章（判定只在 SprintHit），Strafe 读它只横移、KeepRange 读它让出。</li>
 * <li>暴击流换边：critTiming 起跳那一 tick 按本兵 crit.sideSwitchP 抽一次换不换边（只在这里抽，用本兵自己的一条流），Strafe 同 tick 取走并翻转横移方向。</li>
 * <li>命中后起跳（拟真 R5，design/sword_realism.md）：持剑命中那一 tick 定这一下之后跳不跳、第几 tick 跳（{@link #postHitJump}，判断只在这里）。
 *     跳劈（E3）照跳、只取时刻；疾跑一击之后由 SprintHit 尾段按结果起跳。</li>
 * </ul>
 */
public final class Footwork {
    public static final String KNOCK = "sprintHit", CRIT = "critTiming";
    /** takeJump 的返回：本 tick 没起跳 / 起跳不换边 / 起跳换边 */
    public static final int NO_JUMP = -1, KEEP = 0, SWITCH = 1;

    private final Rng sideRng;
    private final WaitOut wait;
    private IntentOwner waitOwner;
    private String style, current;
    private long knockAt = Long.MIN_VALUE, jumpAt = Long.MIN_VALUE;
    private boolean switchSide;
    private int side;
    /** GameTest / 拟人统计：Strafe 取到的暴击起跳次数、其中换了边的次数 */
    public int jumps, switches;
    /** 出手门的诊断读数（磁带 K 行；只写不读） */
    public final ClickProbe probe = new ClickProbe();

    public Footwork(Rng sideRng) {
        this(sideRng, Rng.seeded(0));
    }

    public Footwork(Rng sideRng, Rng waitRng) {
        this.sideRng = sideRng;
        wait = new WaitOut(waitRng);
    }

    public void observeMelee(SkillContext c, String style) { wait.observe(c.snap,style); }
    public boolean waitForOpening(Snapshot s, HabitView h, boolean committed) { return wait.choose(s,h,committed); }
    public long waitTick() { return wait.tick(); }
    public void releaseWait() { wait.release(); waitOwner = null; }

    public void waitOwner(IntentOwner owner) { waitOwner = owner; }

    /** Other mounts may start a mobility action later in the same decision. */
    public void flushWait(long tick, boolean mobilityCommitted, IntentSink out) {
        if (waitOwner != null && wait.tick() == tick) {
            if (mobilityCommitted) releaseWait();
            else out.submit(Intent.of(waitOwner).put(Channel.MOVE_PLANAR, Move.NONE));
        }
        waitOwner = null;
    }

    private ChaseUtility.Prepared compared;
    private int comparedFoe = -1;
    private long comparedAt;

    /** 主手出手槽刚比过的各招净生命点 */
    void compared(ChaseUtility.Prepared bids, Snapshot s) {
        var t = s.target();
        if (bids == null || t == null) return;
        compared = bids;
        comparedFoe = t.id;
        comparedAt = s.tick;
    }

    /** 走位顺着 id 那种出手，比顺着另一种每下少拿多少净生命点；ChaseUtility 往后看的那段时间里没跟这个人比过为 0 */
    public double behind(String id, Snapshot s) {
        var t = s.target();
        if (compared == null || t == null || t.id != comparedFoe || s.tick - comparedAt > ChaseUtility.SIM) return 0;
        double own = CRIT.equals(id) ? compared.crit() : compared.sprint(), other = CRIT.equals(id) ? compared.sprint() : compared.crit();
        double less = (other - own) * compared.hit();
        return less > 0 && Double.isFinite(less) ? less : 0;
    }

    /** MainSlot 选中开始一次出手（MeleeSkill.start） */
    void started(String id) {
        style = id;
    }

    /** 在跑的近战打法写走位的打法（KNOCK / CRIT），之后一直算它，直到别的打法写 */
    public void style(String id) {
        current = id;
    }

    /** 走位的打法：打法写过的；没有时最近一次开始的出手技能 id（都没有为 null） */
    public String style() {
        return current != null ? current : style;
    }

    /**
     * 正在跑的出手（pvp_092b E3 A2）：最近一次被 MainSlot 选中开始的出手技能 id；没有在跑的出手时就是最近开始的那个（全部出手技能 start 时都写，
     * 运行结束不清）。与 {@link #style()} 不同，不看打法
     */
    public String attack() {
        return style;
    }

    public boolean crit() {
        return CRIT.equals(style());
    }

    /** SprintHit 本 tick 在控距 */
    void knockAt(long tick) {
        knockAt = tick;
    }

    /** 本 tick（或上一 tick，读者先于 SprintHit 尾段 tick 时）在击退流控距 */
    public boolean knock(long tick) {
        return knockAt >= tick - 1;
    }

    /** critTiming 起跳那一 tick：按 crit.sideSwitchP 抽换不换边；没有这条习惯（未经抽签的档案）不记 */
    void jumped(SkillContext c) {
        double p = c.habit.num("crit.sideSwitchP", Double.NaN);
        if (Double.isNaN(p)) return;
        jumpAt = c.snap.tick;
        switchSide = sideRng.nextDouble() < p;
    }

    /** Strafe 每 tick 取一次：本 tick 起跳了没有、换不换边；隔 tick 的请求作废 */
    public int takeJump(long tick) {
        int r = jumpAt == tick ? (switchSide ? SWITCH : KEEP) : NO_JUMP;
        jumpAt = Long.MIN_VALUE;
        return r;
    }

    /** 命中后起跳的延迟截断（E3 原先的 [1, 7]） */
    public static final int J_MIN = 1, J_MAX = 7;
    /** 习惯缺省（未经抽签的档案）时的中心与抖动 = E3 原先的全体值 N(3.5, 1) */
    static final double J_MU = 3.5, J_SD = 1;
    private long decidedAt = Long.MIN_VALUE;
    private boolean knockJump;
    private int delay = -1;

    /** 这一下的起跳延迟：round(本兵 postHitJump.mu + postHitJump.sd × gauss) 截到 [J_MIN, J_MAX] */
    public static int jumpDelay(io.github.noncontextual.playerecho.brain.data.HabitView h, double gauss) {
        return delay(h.num("postHitJump.mu", J_MU), h.num("postHitJump.sd", J_SD), gauss);
    }

    static int delay(double mu, double sd, double gauss) {
        return (int) Math.max(J_MIN, Math.min(J_MAX, Math.round(mu + sd * gauss)));
    }

    /**
     * 疾跑一击之后起跳的概率 q = (p − c) / (1 − c) 截到 [0, 1]：p = 本兵 postHitJump.p（命中后起跳的目标份额），c = 1 − knockShare（跳劈偏好，跳劈每次都跳），
     * 使总份额约为 p。没有 p（未经抽签）为 0 = 改前（疾跑一击之后不跳）；没有 knockShare 按 c = 0
     */
    static double knockJumpP(io.github.noncontextual.playerecho.brain.data.HabitView h) {
        double p = h.required("postHitJump.p"), c = 1 - h.required("knockShare");
        if (!(p > 0) || c >= 1) return 0;
        return Math.max(0, Math.min(1, (p - c) / (1 - c)));
    }

    /**
     * 拟真 R5 的唯一判断处：本兵这一 tick 的命中（回报 hitEntity）之后第几 tick 起跳（同 E3 的 J：挥手后 sinceSwing + 1 ≥ J），不跳为 −1。
     * crit = 调用方是这一下之后开始的跳劈运行（E3：跳劈要跳，只取时刻）；否则是疾跑一击尾段，按 knockJumpP 抽。
     * 同一 tick 只定一次（跳劈与尾段同 tick 问到同一个答案）；随机数用调用方的战斗流，只在需要时抽：q 为 0 或 1 不抽，延迟只在要跳时抽一个正态——
     * 最好的兵（q = 0、mu = 3.5）与改前逐位相同（E3 原先在开始时抽一个正态）
     */
    public int postHitJump(SkillContext c, boolean crit) {
        long t = c.snap.tick;
        if (decidedAt != t) {
            decidedAt = t;
            delay = -1;
            double q = knockJumpP(c.habit);
            knockJump = q >= 1 || q > 0 && c.rng.nextDouble() < q;
        }
        if (!crit && !knockJump) return -1;
        if (delay < 0) delay = jumpDelay(c.habit, c.rng.nextGaussian());
        return delay;
    }

    // ---------------- W3-6：起跳的真实收益（I8） ----------------

    /** 开阔地的一跳：本兵 jumpLead / riseTicks 的口径 */
    public static final Primitives.Jump OPEN = Primitives.jump(Double.POSITIVE_INFINITY);
    /** 原版暴击伤害倍率 */
    static final double CRIT_MULT = 1.5;

    private Ceiling ceiling = Ceiling.OPEN;
    private long jumpTick = Long.MIN_VALUE;
    private Primitives.Jump here = OPEN;
    /** GameTest / 单测：问宿主 Ceiling 的次数 */
    public int ceilingReads;

    /** W3 I8：宿主的惰性回调 */
    public Footwork ceiling(Ceiling c) {
        ceiling = c == null ? Ceiling.OPEN : c;
        return this;
    }

    /** W3-6：在这一格起跳的一跳（只在提议起跳的 tick 调；同 tick 复用） */
    public Primitives.Jump jumpHere(Snapshot s) {
        if (jumpTick == s.tick) return here;
        jumpTick = s.tick;
        if (ceiling == Ceiling.OPEN) return here = OPEN;
        var p = s.self.pos;
        ceilingReads++;
        double top = ceiling.at((int) Math.floor(p.x()), (int) Math.floor(p.y() + 1e-6), (int) Math.floor(p.z()));
        return here = Double.isInfinite(top) ? OPEN : Primitives.jump(top - p.y());
    }

    /** W3-6：本兵的起跳提前量 rise（开阔地口径）换到这一跳的时间轴；开阔地原样 */
    public static int lead(int rise, Primitives.Jump j) {
        if (j.equals(OPEN)) return rise;
        int l = j.critFrom() + (int) Math.round((rise - OPEN.critFrom()) * (double) j.critTicks() / OPEN.critTicks());
        return Math.max(1, Math.min(rise, l));
    }

    /** W3-6：起跳的收益（出手 tick = max(due, 暴击窗口起点)，在窗口里 = CRIT_MULT − 1，否则 −腾空 tick / 开阔地腾空 tick） */
    public static double gain(Primitives.Jump j, int due) {
        int strike = Math.max(due, j.critFrom());
        boolean crit = j.critTicks() > 0 && strike < j.critFrom() + j.critTicks();
        return crit ? CRIT_MULT - 1 : -(double) j.airTicks() / OPEN.airTicks();
    }

    /** W3-6：开阔地照本兵习惯（jumpLead / J 按开阔地录像定）；被顶截短的一跳要 gain &gt; 0 */
    public static boolean pays(Primitives.Jump j, int due) {
        return j.equals(OPEN) || gain(j, due) > 0;
    }

    // SIDESTEP1228
    static Steer lane(SkillContext c, double fx, double fz, double radial, double side, int due, boolean sprint) {
        double dx = fx * radial - fz * side, dz = fz * radial + fx * side;
        if (side != 0) {
            double yaw = Math.toRadians(c.self().yaw), x = -Math.sin(yaw), z = Math.cos(yaw);
            double ax = fx * radial + fz * side, az = fz * radial - fx * side;
            int key = BodySweep.movementToward(dx, dz, x, z), alt = BodySweep.movementToward(ax, az, x, z);
            if (key != alt && better(c, x, z, key, alt, due, sprint)) return new Steer(ax, az);
        }
        return new Steer(dx, dz);
    }

    static int tap(SkillContext c, int side) {
        double yaw = Math.toRadians(c.self().yaw);
        return better(c, -Math.sin(yaw), Math.cos(yaw), BodySweep.pack(1, side), BodySweep.pack(1, -side),
                -1, c.self().sprinting) ? -side : side;
    }

    private static boolean better(SkillContext c, double fx, double fz, int key, int alt, int due, boolean sprint) {
        var s = c.snap;
        var t = c.target();
        int f = BodySweep.forward(key), a = BodySweep.strafe(key), g = BodySweep.forward(alt), b = BodySweep.strafe(alt);
        double u = Math.hypot(f, a), v = Math.hypot(g, b);
        if (u == 0 || v == 0) return false;
        double dx = (f * fx + a * fz) / u, dz = (f * fz - a * fx) / u;
        double ax = (g * fx + b * fz) / v, az = (g * fz - b * fx) / v;
        if (s.wallMask != 0 || !s.host.friends.isEmpty()) {
            double free = GroundSpot.space(s, dx, dz), other = GroundSpot.space(s, ax, az);
            if (free != other || free == 0) return other > free;
        }
        if (t == null || !t.visible || !Double.isFinite(t.reachDist) || Exchange.pending(s, t) || !s.self.onGround
                || s.self.usingItem || s.self.inWater || s.web.trapped) return false;
        var held = s.mace.weapon(s.inv.selected);
        WeaponProfile w = held != null && held.piercing() ? held : null;
        if (due < 0) due = w == null ? TechniqueSkill.ticksTo09(s.self) : Exchange.due(c, w);
        int ready = Math.max(due, t.hurtTime), reply = Exchange.answer(t);
        if (Math.min(ready, reply) > GroundSpot.AHEAD) return false;
        double hit = w == null ? Exchange.hit(s, t, 1) : t.meleeTaken(w.damage(), 0);
        if (!(hit > 0)) return false;
        double counter = Exchange.danger(s, t, hit), reverse = TechniqueSkill.opponentReach(c);
        double base = BodySweep.acceleration(f, sprint, 1), swap = BodySweep.acceleration(g, sprint, 1);
        return outcome(s, t, w, ready, reply, reverse, counter, ax * swap, az * swap)
                > outcome(s, t, w, ready, reply, reverse, counter, dx * base, dz * base);
    }

    private static double outcome(Snapshot s, Snapshot.EnemyView t, WeaponProfile w, int ready, int reply,
                                  double reverse, double counter, double ax, double az) {
        Vec3 from = s.self.pos, drift = t.lead();
        double x = 0, z = 0, vx = s.self.vel.x(), vz = s.self.vel.z();
        double dx = t.pos.x() - from.x(), dz = t.pos.z() - from.z(), before = Math.hypot(dx, dz);
        int open = 0;
        for (int i = 1; i <= GroundSpot.AHEAD; i++) {
            x += vx + ax;
            z += vz + az;
            vx = (vx + ax) * Knockback.GROUND_DRAG;
            vz = (vz + az) * Knockback.GROUND_DRAG;
            double change = Math.hypot(dx + drift.x() * i - x, dz + drift.z() * i - z) - before;
            double gap = t.reachDist + change, back = reverse + change;
            if (i >= reply && Exchange.reaches(t, back)) open++;
            if (i < ready || !(w == null ? gap <= Range.MELEE_REACH : w.reaches(gap))) continue;
            if (clear(s, t, drift, x, 0, z, i)) return 1 - Exchange.risk(open, Exchange.spread(t)) * counter;
        }
        return -Exchange.risk(open, Exchange.spread(t)) * counter;
    }

    // RESETSTEP1228
    public static int compareImpactJump(SkillContext c) {
        var s = c.snap;
        var me = s.self;
        var t = c.target();
        long plan = s.compose.plannedAttack;
        if (!s.fight.engage() || !s.compose.melee || s.compose.moveHigh || s.compose.escape
                || plan <= s.tick || plan - s.tick > GroundSpot.AHEAD || s.handAssigned() || s.steeringOnly
                || !me.onGround || !me.sprinting || !me.canSprint || me.inWater || me.vehicle || me.gliding || me.climbing
                || me.usingItem || me.slowFalling || me.freshHit || me.hurtTime > 0 || s.web.trapped || s.wallMask != 0
                || s.combatDefendOnly || s.ceasefire || s.mainHeld() || !s.handsFree() || !s.mace.column
                || t == null || !t.visible || !t.onGround || !t.inReach || !t.crosshair || t.allyInCrosshair || t.clearTicks > 0
                || !Double.isFinite(t.reachDist) || t.large || t.webFeet || t.webHead || t.raising || t.blocking
                || t.riding || t.eating || t.mainHandClass == null
                || Mechanics.ranged(t.mainHandClass) || t.minReach() > 0 || Exchange.pending(s, t)
                || !Exchange.reaches(t, TechniqueSkill.opponentReach(c))) return 0;
        var arm = Arms.main(s, c.habit);
        if (arm == null || arm.slot() != s.inv.selected || !(arm.hit(t) > 0)) return 0;
        double room = jumpRoom(s);
        double x = me.pos.x() - t.pos.x(), z = me.pos.z() - t.pos.z(), len = Math.hypot(x, z);
        if (!(room > 0 && len > 0)) return 0;
        for (var w : s.mace.strikes) {
            if (w.slot() != arm.slot() || !w.selectable(s) || w.piercing()) continue;
            int ready = Math.max((int) (plan - s.tick), Math.max(t.hurtTime, MeleeSkill.ticksToReady(c)));
            if (ready > GroundSpot.AHEAD) return 0;
            Vec3 ray = Ballistics.direction(me.yaw, me.pitch).scale(w.maxReach());
            Vec3 base = Knockback.groundHit(me.vel, x / len, z / len, ChaseUtility.BASE_KB);
            double turn = Math.toRadians(t.headYaw);
            Vec3 sprint = Knockback.groundHit(base, -Math.sin(turn), Math.cos(turn), ChaseUtility.SPRINT_KB);
            double one = jumpAdvantage(s, t, w, ready, room, base, ray);
            double two = jumpAdvantage(s, t, w, ready, room, sprint, ray);
            if (one <= 0 && two <= 0 && one + two < 0) return -1;
            if (one >= 0 && two >= 0 && one + two > 0) return 1;
            return 0;
        }
        return 0;
    }

    private static double jumpAdvantage(Snapshot s, Snapshot.EnemyView t, WeaponProfile w, int ready,
                                        double room, Vec3 hit, Vec3 ray) {
        return swingWindow(s, t, w, ready, 0, 0, room, true, hit, ray)
                - swingWindow(s, t, w, ready, 0, 0, room, false, hit, ray);
    }

    private static double jumpRoom(Snapshot s) {
        return s.mace.headroom + s.self.eye.y() - s.self.pos.y() - MoveGuard.HEIGHT;
    }

    // BREAKHOP1228
    public static boolean shouldHopAfterHit(SkillContext c) {
        var s = c.snap;
        var t = c.target();
        if (!s.mace.column || s.web.trapped || s.ceasefire || s.mainHeld() || t == null || !t.visible || !t.onGround
                || !Double.isFinite(t.reachDist) || t.large || t.webFeet || t.webHead || Exchange.pending(s, t)) return true;
        double room = jumpRoom(s);
        if (!(room > 0)) return true;
        for (var w : s.mace.strikes) {
            if (w.slot() != s.inv.selected || !w.selectable(s)) continue;
            int ready = Exchange.due(c, w), reply = Math.max(s.self.hurtTime, Exchange.answer(t));
            if (Math.min(ready, reply) > GroundSpot.AHEAD || ready == 0 && w.reaches(t.reachDist)) return true;
            double hit = t.meleeTaken(w.damage(), 0);
            if (!(hit > 0)) return true;
            double counter = Exchange.danger(s, t, hit);
            return swingWindow(s, t, w, ready, reply, counter, room, true, s.self.vel, null)
                    >= swingWindow(s, t, w, ready, reply, counter, 0, false, s.self.vel, null);
        }
        return true;
    }

    private static double swingWindow(Snapshot s, Snapshot.EnemyView t, WeaponProfile w, int ready, int reply,
                                       double counter, double room, boolean jump, Vec3 speed, Vec3 ray) {
        var me = s.self;
        Vec3 drift = t.lead();
        double yaw = Math.toRadians(me.yaw), fx = -Math.sin(yaw), fz = Math.cos(yaw);
        double impulse = jump && me.sprinting ? MoveGuard.SPRINT_JUMP : 0;
        double x = 0, y = 0, z = 0, vx = speed.x() + impulse * fx, vz = speed.z() + impulse * fz;
        double vy = jump ? Math.max(speed.y(), MoveGuard.JUMP) : speed.y();
        int open = 0;
        boolean turn = false;
        for (int i = 1; i <= GroundSpot.AHEAD; i++) {
            boolean air = y > 0;
            double drag = air ? Ballistics.AIR_DRAG : Knockback.GROUND_DRAG;
            double accel = !me.sprinting ? 0 : air ? Ballistics.AIR_ACCEL_SPRINT : BodySweep.acceleration(1, true, 1);
            vx += fx * accel;
            vz += fz * accel;
            x += vx;
            z += vz;
            vx *= drag;
            vz *= drag;
            y += vy;
            if (y > room) { y = room; vy = 0; }
            if (y <= 0) { y = 0; vy = 0; }
            else vy = Ballistics.nextFallVy(vy);
            double dx = x - drift.x() * i, dz = z - drift.z() * i;
            if (ray == null && i >= reply) {
                double back = DiveForecast.eyeToBox(t.eye.x(), t.eye.y(), t.eye.z(), me.pos.x() + dx, me.pos.y() + y, me.pos.z() + dz);
                if (Exchange.reaches(t, back)) open++;
            }
            if (i < ready) continue;
            double gap = Math.sqrt(DiveForecast.distanceSquared(me.eye.x() + dx, me.eye.y() + y, me.eye.z() + dz,
                    t.pos.x(), t.pos.y(), t.pos.z(), t.height(), 0));
            if (!w.reaches(gap) || !clear(s, t, drift, x, y, z, i)) continue;
            if (ray == null) return 1 - Exchange.risk(open, Exchange.spread(t)) * counter;
            if (Double.isFinite(Contact.enter(me.eye.x() + dx - t.pos.x(), me.eye.y() + y - t.pos.y(),
                    me.eye.z() + dz - t.pos.z(), ray.x(), ray.y(), ray.z(), t.height(), w.margin()))) return 1;
            turn = true;
        }
        return turn ? Double.NaN : -Exchange.risk(open, Exchange.spread(t)) * counter;
    }

    private static boolean clear(Snapshot s, Snapshot.EnemyView t, Vec3 drift, double x, double y, double z, int tick) {
        Vec3 from = s.self.pos;
        if ((t.blocking || t.raising && t.raiseTicks + tick >= Mechanics.SHIELD_DELAY)
                && ShieldFront.inFront(t, new Vec3(from.x() + x - drift.x() * tick, from.y() + y, from.z() + z - drift.z() * tick))) return false;
        var mates = s.host.friends;
        Vec3 eye = s.self.eye;
        x += eye.x();
        y += eye.y();
        z += eye.z();
        for (int i = 0; i < mates.size(); i++) {
            var mate = mates.get(i);
            Vec3 p = mate.pos(), v = mate.velocity();
            if (Double.isFinite(Contact.enter(x - p.x() - v.x() * tick, y - p.y() - v.y() * tick, z - p.z() - v.z() * tick,
                    t.eye.x() + drift.x() * tick - x, t.eye.y() + drift.y() * tick - y, t.eye.z() + drift.z() * tick - z,
                    DiveForecast.HEIGHT, 0))) return false;
        }
        return true;
    }

    /** Strafe 当前横移方向（1 / −1，还没开始为 0） */
    public void side(int dir) {
        side = dir;
    }

    public int side() {
        return side;
    }
}
