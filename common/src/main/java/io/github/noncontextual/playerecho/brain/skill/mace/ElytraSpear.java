package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.skill.flight.Recovery;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;

import java.util.Locale;
import java.util.Set;

/**
 * 烟花鞘翅 + 矛长按冲锋（docs/design/elytra_spear_1115.md，作者 11-15「不要 spear lunge 要长按右键那种打法」）：穿鞘翅起飞、烟花爬到猎物眼高之上，
 * 朝猎物身体中心的提前点滑过去，离接触 holdEta tick 时选矛按住右键，原版 KineticWeaponComponent 按视线方向上的相对速度出伤害。
 * 越过 / 命中后松开，按习惯再来一趟（最多 MAX_PASSES），然后走本技能自带的落地保护（Recovery：滑下去、落地换回胸甲）。
 * 猎物 = 看得见的鞘翅锤手（threats，作者「矛兵特别克制鞘翅重锤」）或当前目标。只用真物品与按键。
 */
public final class ElytraSpear implements Skill {
    public static final String ID = "elytraSpear";
    static final double MIN_DIST = 10, MAX_DIST = 60;
    /** 下界合金矛 delayTicks（Item.Settings.spear 0.4 s）：按住不满这么久 usageTick 直接 return，所以按住的 ETA 下限 */
    static final int SPEAR_DELAY = 8;
    /** 矛的攻击距离上限（AttackRangeComponent max 4.5）：接触 ETA 按眼睛离瞄点这么远算 */
    static final double CONTACT = 3.5;
    static final int MAX_PASSES = 6, CHARGE_TICKS = 60, TURN_TICKS = 120, TOTAL_TICKS = 1200;

    enum Phase { PREP, EQUIP, JUMP, CLIMB, APPROACH, CHARGE, TURN, RECOVER }

    /** 猎物：当前目标或空中锤手；pos 是看到的那一帧的脚下，age = 那一帧离现在几 tick */
    record Quarry(int id, Vec3 pos, Vec3 vel, double eyeH, boolean visible, double age, boolean threat) {
        Vec3 centre() { return pos.add(new Vec3(0, eyeH * 0.55, 0)); }
    }

    public interface Listener { void event(String e, Snapshot s); }

    private final Recovery recovery;
    private final FireworkRequest request = new FireworkRequest();
    private Listener listener = (e, s) -> {};
    private Phase phase = Phase.EQUIP;
    private int tier, passes, quarryId, lastHurt, holdEta;
    private long started, phaseAt, rocketAt, seenAt;
    private Quarry lastClimb;
    private double above, rocketBelow, leadErr, secondPass, lastDist;
    private boolean jumpHeld, quarryThreat, hit;
    /** PREP 的背包事务：结果出来前每 tick 重交（同 ElytraFlight.prep） */
    private io.github.noncontextual.playerecho.brain.core.InvTxn prepTxn;

    public ElytraSpear(TierTable tiers) {
        this.recovery = new Recovery(tiers).firework(request);
    }

    public ElytraSpear listener(Listener l) {
        listener = l == null ? (e, s) -> {} : l;
        return this;
    }

    boolean canYieldRecovery(Snapshot s) {
        return phase == Phase.RECOVER && s.tick - started <= TOTAL_TICKS && recovery.canYield(s);
    }

    public String phase() {
        return phase.name().toLowerCase(Locale.ROOT);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of(Purpose.APPROACH);
    }

    @Override
    public boolean ready(SkillContext c) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        return !s.combatDefendOnly && m.probed && m.spear >= 0 && m.firework >= 0 && m.fireworks >= 2 && (m.elytraHotbar >= 0 || m.wearingElytra || m.elytraInv >= 0 && m.emptySlot >= 0) && m.elytraUsable
                && s.self.onGround && !s.self.inWater && !s.self.vehicle && !s.self.gliding && !s.self.usingItem && m.headroom >= 8
                && Proficiency.optionTier(c.habit, ID) >= 1;
    }

    @Override
    public double suitability(SkillContext c) {
        Quarry q = quarry(c.snap, -1);
        if (q == null || !q.visible || !inRange(c.snap, q)) return 0;
        double rawBias = c.habit == null ? Double.NaN : c.habit.num("mace.spearBias", Double.NaN);
        double bias = Double.isNaN(rawBias) ? 1.0 : Math.max(0.2, rawBias);
        double threatBonus = q.threat ? 1.35 : 1.0;
        double risk = io.github.noncontextual.playerecho.brain.core.BurstThreat.openRisk(c.snap, 16, 0,
                io.github.noncontextual.playerecho.brain.control.route.Primitives.HURT_TICKS);
        double rocketMod = c.snap.mace.fireworks <= 4 ? 0.8 : 1.0;
        return Math.max(0.2, 1.0 - 0.45 * risk) * threatBonus * rocketMod * bias;
    }

    static boolean inRange(Snapshot s, Quarry q) {
        double d = q.threat ? q.pos.sub(s.self.pos).length() : io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, q.pos);
        return d >= MIN_DIST && d <= MAX_DIST;
    }

    /** 看得见的空中锤手（threats 只收比我高 ≥ 2 格、主手锤或在滑翔的敌人）：不在地上、在滑翔或拿锤，取最近；没有为 null */
    static Snapshot.ThreatView diver(Snapshot s) {
        Snapshot.ThreatView best = null;
        double bd = MAX_DIST;
        for (Snapshot.ThreatView v : s.threats) {
            if (!v.visible || v.onGround || !(v.gliding || "mace".equals(v.mainHandClass))) continue;
            double d = v.pos.sub(s.self.pos).length();
            if (d <= bd) { bd = d; best = v; }
        }
        return best;
    }

    /** 猎物：prefer ≥ 0 时先找这个 id（一趟里不换人）；否则空中锤手优先，再当前目标 */
    static Quarry quarry(Snapshot s, int prefer) {
        Snapshot.EnemyView t = s.target();
        if (prefer >= 0) {
            for (Snapshot.ThreatView v : s.threats) if (v.visible && v.id == prefer) return of(s, v);
            if (t != null && t.visible && t.id == prefer) return of(t);
            return null;
        }
        Snapshot.ThreatView d = diver(s);
        if (d != null) return of(s, d);
        return t == null || !t.visible ? null : of(t);
    }

    static Quarry of(Snapshot s, Snapshot.ThreatView v) {
        return new Quarry(v.id, v.pos, v.vel3, v.eyeHeight, v.visible, Math.max(0, s.tick - v.frame), true);
    }

    static Quarry of(Snapshot.EnemyView t) {
        return new Quarry(t.id, t.pos, t.lead(), Math.max(0.5, t.eye.y() - t.pos.y()), t.visible, Math.max(0, t.viewDelay - Snapshot.EnemyView.CLIENT_LAG), false);
    }

    /** 接触 ETA（tick）：眼睛到瞄点的距离减矛的触及、除以视线方向上的接近速度；接近速度 &lt; 0.2 b/t（不在靠近）为 999 */
    static double eta(Vec3 eye, Vec3 vel, Vec3 at, Vec3 qVel) {
        Vec3 d = at.sub(eye);
        double len = d.length();
        if (len < 1e-6) return 0;
        Vec3 rel = vel.sub(qVel);
        double closing = (rel.x() * d.x() + rel.y() * d.y() + rel.z() * d.z()) / len;
        return closing < 0.2 ? 999 : Math.max(0, len - CONTACT) / closing;
    }

    /** 越过了：猎物已在速度方向的身后（相对位置与相对速度点积 &lt; 0） */
    static boolean passed(Vec3 eye, Vec3 vel, Vec3 at, Vec3 qVel) {
        Vec3 d = at.sub(eye), rel = vel.sub(qVel);
        return d.x() * rel.x() + d.y() * rel.y() + d.z() * rel.z() < 0;
    }

    /** 瞄准角半径用的半宽（格）：档 3 / 2 / 1 = 0.25 / 0.4 / 0.6（矛射线外扩 0.125，尸壳半宽 0.3；AI 助手代定） */
    static double halfWidth(int tier) {
        return tier >= 3 ? 0.25 : tier == 2 ? 0.4 : 0.6;
    }

    /** k tick 后猎物身体中心：档 3 物理外推（目标）/ 匀速（空中锤手按滑翔近似直线），档 2 匀速，档 1 不外推 */
    static Vec3 predict(Snapshot s, Quarry q, double k, int tier) {
        if (tier <= 1 || k <= 0) return q.centre();
        Vec3 feet;
        if (tier >= 3 && !q.threat && s.target() != null && s.target().id == q.id) feet = MaceKit.physics(s, s.target(), k);
        else feet = q.pos.add(q.vel.scale(Math.min(k, 40)));
        return feet.add(new Vec3(0, q.eyeH * 0.55, 0));
    }

    /** 提前点：k = 猎物那一帧的滞后 + 接触 ETA（× (1 + leadErr)），迭代两次；接触前的 ETA 不在靠近时按距离 / 速度 */
    static Vec3 aimPoint(Snapshot s, Quarry q, int tier, double leadErr) {
        Vec3 eye = s.self.eye, vel = s.self.vel;
        double speed = Math.max(0.5, vel.length());
        Vec3 at = q.centre();
        double k = q.age + at.sub(eye).length() / speed;
        for (int i = 0; i < 2; i++) {
            at = predict(s, q, k * (1 + leadErr), tier);
            double e = eta(eye, vel, at, q.vel);
            k = q.age + (e >= 999 ? at.sub(eye).length() / speed : e + CONTACT / speed);
        }
        return at;
    }

    /** 按住的 ETA：习惯 holdEta，截到 [SPEAR_DELAY + 2, 30]；档 1 每趟加 N(0, 3)（会按晚，不满 delay 那一趟扎不出伤害） */
    static int holdEta(HabitView h, int tier, double gauss) {
        double v = h.required("elytraSpear.holdEta") + (tier <= 1 ? 3 * gauss : 0);
        return (int) Math.round(Math.max(tier <= 1 ? 4 : SPEAR_DELAY + 2, Math.min(30, v)));
    }

    @Override
    public SkillRun start(SkillContext c) {
        Snapshot s = c.snap;
        SkillRun r = new SkillRun(this, Purpose.APPROACH, Band.MAIN, c.regOrder, s.tick, s.situation);
        var h = c.habit;
        tier = Proficiency.optionTier(h, ID);
        above = h.required("elytraSpear.above");
        rocketBelow = h.required("elytraSpear.rocketBelow");
        leadErr = tier >= 3 ? 0 : h.required("elytraSpear.leadErr");
        secondPass = h.required("elytraSpear.secondPass");
        holdEta = holdEta(h, tier, c.rng.nextGaussian());
        Quarry q = quarry(s, -1);
        quarryId = q == null ? -1 : q.id;
        quarryThreat = q != null && q.threat;
        lastClimb = null;
        passes = 0;
        hit = false;
        jumpHeld = false;
        rocketAt = Long.MIN_VALUE / 2;
        request.reset();
        prepTxn = null;
        started = s.tick;
        enter(s.mace.elytraHotbar >= 0 || s.mace.wearingElytra ? Phase.EQUIP : Phase.PREP, s);
        listener.event("start " + (quarryThreat ? "intercept" : "target") + " tier=" + tier + " holdEta=" + holdEta, s);
        return r;
    }

    /** 已经在滑翔：不落地，直接朝砸过来的那个人进场（COUNTER1218） */
    public SkillRun beginFromGlide(SkillContext c, int id) {
        SkillRun r = start(c);
        quarryId = id;
        quarryThreat = true;
        enter(Phase.APPROACH, c.snap);
        return r;
    }

    /** 滑翔中迎上去扎中的概率：要在碰上之前按住够久，越正对着越准；没有矛、烟花或看不见他为 0 */
    public static double odds(Snapshot s, HabitView h, int id) {
        MaceView m = s.mace;
        if (!s.self.gliding || m.spear < 0 || m.fireworks < 1 || s.self.usingItem || Proficiency.optionTier(h, ID) < 3) return 0;
        Quarry q = quarry(s, id);
        if (q == null || !q.visible) return 0;
        Vec3 d = q.centre().sub(s.self.eye), v = s.self.vel;
        double len = d.length(), eta = eta(s.self.eye, v, q.centre(), q.vel);
        if (len > MAX_DIST || eta >= 999 || eta < SPEAR_DELAY + 2) return 0;
        double facing = (d.x() * v.x() + d.y() * v.y() + d.z() * v.z()) / Math.max(1e-6, len * v.length());
        return Math.max(0, facing);
    }

    private void enter(Phase p, Snapshot s) {
        phase = p;
        phaseAt = s.tick;
        listener.event(p.name().toLowerCase(Locale.ROOT), s);
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return phase.ordinal() <= Phase.EQUIP.ordinal() ? Interruptibility.ANY : Interruptibility.NEVER;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        request.observe(now, m.rocketStock, ItemIds.ROCKET.equals(s.report.consumed), s.self.fireworkBoostLeft > 0);
        if (request.expired(now)) request.reset();
        if (phase == Phase.RECOVER) return recovery.tick(r, c, out) ? Status.SUCCESS : Status.RUNNING;
        Quarry q = quarry(s, quarryId);
        boolean air = phase.ordinal() >= Phase.CLIMB.ordinal();
        if (air && (now - started > TOTAL_TICKS || s.self.onGround || !s.self.gliding && now - phaseAt > 2)) return recover(r, c, out, "end");
        if (air && q == null) {
            // SPAR13
            if (phase == Phase.CLIMB && s.self.gliding && lastClimb != null && now - seenAt <= Snapshot.EnemyView.CLIENT_LAG
                    && s.target() != null && s.target().id == quarryId) {
                MaceKit.keys(r, out, 0, 0, false, false);
                lookAt(r, out, s, lastClimb.centre(), halfWidth(tier));
                return Status.RUNNING;
            }
            return recover(r, c, out, "end");
        }
        return switch (phase) {
            case PREP -> prep(r, c, out);
            case EQUIP -> equip(r, c, out, q);
            case JUMP -> jump(r, c, out, q);
            case CLIMB -> climb(r, c, out, q);
            case APPROACH -> approach(r, c, out, q);
            case CHARGE -> charge(r, c, out, q);
            case TURN -> turn(r, c, out, q);
            case RECOVER -> Status.RUNNING;
        };
    }

    private Status recover(SkillRun r, SkillContext c, IntentSink out, String why) {
        out.submit(Intent.of(r).put(Channel.MOUSE_R, Button.RELEASE));
        recovery.begin(c, 0);
        listener.event("recover " + why + " passes=" + passes + " hit=" + hit, c.snap);
        enter(Phase.RECOVER, c.snap);
        return Status.RUNNING;
    }

    private void lookAt(SkillRun r, IntentSink out, Snapshot s, Vec3 at, double halfWidth) {
        MaceKit.look(r, out, MaceKit.trackPoint(s, at, halfWidth));
    }

    private void lookYaw(SkillRun r, IntentSink out, Snapshot s, double yaw, double pitch) {
        MaceKit.look(r, out, Aim.steady(MaceKit.along(s, yaw, pitch)));
    }

    private static double yawTo(Snapshot s, Vec3 at) {
        return Ballistics.yawTo(at.x() - s.self.pos.x(), at.z() - s.self.pos.z());
    }

    private boolean rocketDue(Snapshot s, long now) {
        return !request.pending() && s.self.fireworkBoostLeft == 0 && s.mace.firework >= 0 && now - rocketAt >= 4;
    }

    private void fire(SkillRun r, IntentSink out, Snapshot s, String what) {
        MaceKit.use(r, out, s.mace.firework);
        request.submit(s.tick, s.mace.rocketStock, s.mace.fireworkFlight, s.self.fireworkBoostLeft > 0);
        rocketAt = s.tick;
        listener.event(what, s);
    }

    /** 鞘翅只在背包里：取物原子把它换进快捷栏空格（开 → 换 → 关），同 ElytraFlight.prep */
    private Status prep(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        MaceKit.keys(r, out, 0, 0, false, false);
        if (s.tick - phaseAt > 120) return Status.FAILURE;
        if (prepTxn != null) {
            var res = prepTxn.result();
            if (res == null) {
                inv(r, out, prepTxn);
                return Status.RUNNING;
            }
            prepTxn = null;
            if (!res.done()) return Status.RUNNING;
        }
        if (m.elytraHotbar >= 0) {
            enter(Phase.EQUIP, s);
            return Status.RUNNING;
        }
        if (s.descend.screenOpen) {
            inv(r, out, io.github.noncontextual.playerecho.brain.core.InvOp.CLOSE);
            return Status.RUNNING;
        }
        if (m.elytraInv < 0 || m.emptySlot < 0) return Status.FAILURE;
        prepTxn = io.github.noncontextual.playerecho.brain.control.Fetch.of(m.elytraInv, m.emptySlot, io.github.noncontextual.playerecho.brain.control.Fetch.ticks(c.habit), "elytra", null).borrow().txn();
        inv(r, out, prepTxn);
        return Status.RUNNING;
    }

    private static void inv(SkillRun r, IntentSink out, Object op) {
        out.submit(Intent.of(r).put(Channel.HOTBAR, op).put(Channel.MOUSE_R, Button.RELEASE));
    }

    /** 地面穿鞘翅：选鞘翅格右键（胸甲换到这一格），同 ElytraFlight.equip */
    private Status equip(SkillRun r, SkillContext c, IntentSink out, Quarry q) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        MaceKit.keys(r, out, 0, 0, false, false);
        if (q != null) lookYaw(r, out, s, yawTo(s, q.pos), 0);
        if (m.wearingElytra) {
            enter(Phase.JUMP, s);
            return Status.RUNNING;
        }
        if (q == null || s.tick - phaseAt > 20 || m.elytraHotbar < 0) return Status.FAILURE;
        if ((s.tick - phaseAt) % 3 == 0) MaceKit.use(r, out, m.elytraHotbar);
        return Status.RUNNING;
    }

    /** T 按空格起跳、T+1 松、空中再按（边沿 → 展开），同 ElytraFlight.jump；手上换烟花 */
    private Status jump(SkillRun r, SkillContext c, IntentSink out, Quarry q) {
        Snapshot s = c.snap;
        long k = s.tick - phaseAt;
        if (q == null) return recover(r, c, out, "takeoff"); // BF1129 #5
        lookYaw(r, out, s, yawTo(s, q.pos), -20);
        if (s.self.gliding) {
            enter(Phase.CLIMB, s);
            return climb(r, c, out, q);
        }
        if (k > 20) return recover(r, c, out, "takeoff");
        boolean press = k <= 1 || k >= 3 && !s.self.onGround && !jumpHeld && (k == 3 || k % 3 == 0);
        jumpHeld = press;
        MaceKit.keys(r, out, 0, 0, press, false);
        MaceKit.select(r, out, s.mace.firework);
        return Status.RUNNING;
    }

    /** 烟花爬升：朝猎物，俯仰按到目标高度的仰角再抬 10°（夹在 −60 … −25），眼睛到猎物眼高 + above 就转进场 */
    private Status climb(SkillRun r, SkillContext c, IntentSink out, Quarry q) {
        Snapshot s = c.snap;
        MaceKit.keys(r, out, 0, 0, false, false);
        lastClimb = q;
        seenAt = s.tick;
        Vec3 goal = q.centre().add(new Vec3(0, q.eyeH * 0.45 + above, 0));
        if (s.self.eye.y() >= goal.y()) {
            enter(Phase.APPROACH, s);
            return approach(r, c, out, q);
        }
        if (s.tick - phaseAt > 100) return recover(r, c, out, "climb");
        double pitch = Ballistics.pitchTo(goal.x() - s.self.eye.x(), goal.y() - s.self.eye.y(), goal.z() - s.self.eye.z());
        lookYaw(r, out, s, yawTo(s, q.pos), Math.max(-60, Math.min(-25, pitch - 10)));
        if (rocketDue(s, s.tick)) fire(r, out, s, "rocket climb");
        return Status.RUNNING;
    }

    /** 进场：瞄提前点；离接触还远、水平速度低于 rocketBelow 时补烟花；ETA ≤ holdEta 时开始按住 */
    private Status approach(SkillRun r, SkillContext c, IntentSink out, Quarry q) {
        Snapshot s = c.snap;
        MaceKit.keys(r, out, 0, 0, false, false);
        Vec3 at = aimPoint(s, q, tier, leadErr);
        double e = eta(s.self.eye, s.self.vel, at, q.vel);
        lookAt(r, out, s, at, halfWidth(tier));
        if (s.tick - phaseAt > 200) return recover(r, c, out, "approach");
        if (e <= holdEta) {
            lastHurt = hurt(s, q);
            lastDist = at.sub(s.self.eye).length();
            enter(Phase.CHARGE, s);
            return charge(r, c, out, q);
        }
        if (e > holdEta + 6 && s.self.vel.horizontalLength() < rocketBelow && rocketDue(s, s.tick) && s.mace.fireworks > 1) fire(r, out, s, "rocket approach");
        return Status.RUNNING;
    }

    private static int hurt(Snapshot s, Quarry q) {
        Snapshot.EnemyView t = s.target();
        return !q.threat && t != null && t.id == q.id ? t.hurtTime : 0;
    }

    /** 冲锋：选矛按住右键（按住期间右键被矛占着，不放烟花），瞄提前点；命中 / 越过 / CHARGE_TICKS 后松开 */
    private Status charge(SkillRun r, SkillContext c, IntentSink out, Quarry q) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        MaceKit.keys(r, out, 0, 0, false, false);
        Vec3 at = aimPoint(s, q, tier, leadErr);
        lookAt(r, out, s, at, halfWidth(tier));
        double d = at.sub(s.self.eye).length();
        int h = hurt(s, q);
        boolean struck = h > lastHurt && d < 8;
        lastHurt = h;
        boolean gone = passed(s.self.eye, s.self.vel, at, q.vel) || d > lastDist + 0.5 && d < 8;
        lastDist = Math.min(lastDist, d);
        // 队友在矛的射线上：穿刺会扎到他，先松开（AI 助手代定）
        if (struck || gone || m.spearAllyAhead || s.tick - phaseAt > CHARGE_TICKS) {
            if (struck) hit = true;
            passes++;
            out.submit(Intent.of(r).put(Channel.MOUSE_R, Button.RELEASE));
            listener.event(String.format(Locale.ROOT, "release pass=%d struck=%s gone=%s held=%d", passes, struck, gone, s.tick - phaseAt), s);
            double keepP = passes == 1 ? secondPass : Math.max(secondPass, 0.75);
            boolean again = passes < MAX_PASSES && m.fireworks >= 2 && !s.hpLow && c.rng.nextDouble() < keepP && s.tick - started < TOTAL_TICKS - 200;
            if (!again) return recover(r, c, out, "done");
            enter(Phase.TURN, s);
            return Status.RUNNING;
        }
        out.submit(Intent.of(r).put(Channel.HOTBAR, new HotbarSlot(m.spear)).put(Channel.MOUSE_R, Button.HOLD));
        return Status.RUNNING;
    }

    /** 掉头：先拉起 8 tick，离猎物不到 12 格时继续往前飞，够远再转回去，朝向差 &lt; 25° 再进场 */
    private Status turn(SkillRun r, SkillContext c, IntentSink out, Quarry q) {
        Snapshot s = c.snap;
        MaceKit.keys(r, out, 0, 0, false, false);
        long k = s.tick - phaseAt;
        if (k > TURN_TICKS) return recover(r, c, out, "turn");
        double d = q.pos.sub(s.self.pos).length();
        if (k < 8 || d < 12) {
            lookYaw(r, out, s, s.self.yaw, -20);
            return Status.RUNNING;
        }
        double yaw = yawTo(s, q.pos);
        lookYaw(r, out, s, yaw, -10);
        if (s.self.vel.horizontalLength() < rocketBelow * 0.8 && rocketDue(s, s.tick)) fire(r, out, s, "rocket turn");
        if (Math.abs(Angles.signedDiff(s.self.yaw, yaw)) < 25) {
            // 掉头后若高度优势不足且有烟花，先回到 CLIMB 拉升高度再俯冲戳刺，保持持久制空
            Vec3 goal = q.centre().add(new Vec3(0, q.eyeH * 0.45 + above, 0));
            if (s.self.eye.y() < goal.y() - 2.0 && s.mace.firework >= 0 && s.mace.fireworks >= 1) enter(Phase.CLIMB, s);
            else enter(Phase.APPROACH, s);
        }
        return Status.RUNNING;
    }
}
