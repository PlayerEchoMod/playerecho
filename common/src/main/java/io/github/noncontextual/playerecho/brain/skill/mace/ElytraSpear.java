package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.skill.flight.FlightActions;
import io.github.noncontextual.playerecho.brain.skill.flight.Recovery;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.style.Composition;

import java.util.Locale;
import java.util.Set;

/** COMPOSE1227 */
public final class ElytraSpear implements Opener.Intercept {
    @Override public boolean needsFall() { return false; }
    @Override public boolean watches() { return true; }
    @Override public boolean opening(SkillContext c) { return diver(c.snap) != null; }
    @Override public double preference(io.github.noncontextual.playerecho.brain.data.HabitView h) { return h.required("elytraSpear.use"); }
    public static final String ID = "elytraSpear";
    static final double MIN_DIST = 10, MAX_DIST = 60;
    static final double CONTACT = 3.5;
    static final int MAX_PASSES = 6, TURN_TICKS = 120, TOTAL_TICKS = 1200;

    enum Phase { LAUNCH, CLIMB, APPROACH, TURN, RECOVER }

    /** 猎物：当前目标或空中锤手；pos 是看到的那一帧的脚下，age = 那一帧离现在几 tick */
    record Quarry(int id, Vec3 pos, Vec3 vel, double eyeH, boolean visible, double age, boolean threat) {
        Vec3 centre() { return pos.add(new Vec3(0, eyeH * 0.55, 0)); }
    }

    public interface Listener { void event(String e, Snapshot s); }

    private final Recovery recovery;
    private final FireworkRequest request = new FireworkRequest();
    private Listener listener = (e, s) -> {};
    private Phase phase = Phase.LAUNCH;
    private int tier, passes, quarryId;
    private long started, phaseAt, rocketAt, seenAt;
    private Quarry lastClimb;
    private double above, rocketBelow, leadErr, secondPass, lastDist, repeatDraw;
    private boolean quarryThreat;
    /** PREP 的背包事务：结果出来前每 tick 重交（同 ElytraFlight.prep） */
    private final FlightActions launch = new FlightActions();

    public ElytraSpear(TierTable tiers) {
        this.recovery = new Recovery(tiers).firework(request);
    }

    public ElytraSpear chooser(Recovery.Chooser chooser) {
        recovery.chooser(chooser);
        return this;
    }

    public ElytraSpear listener(Listener l) {
        listener = l == null ? (e, s) -> {} : l;
        return this;
    }

    @Override public boolean canYieldRecovery(Snapshot s) {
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
        return !s.combatDefendOnly && m.probed && m.elytraUsable && FlightActions.propulsionTicks(s) != Integer.MAX_VALUE
                && s.self.onGround && !s.self.inWater && !s.self.vehicle && !s.self.gliding && !s.self.usingItem && m.headroom >= 8
                && Proficiency.optionTier(c.habit, ID) >= 1;
    }

    @Override
    public double suitability(SkillContext c) {
        Quarry q = quarry(c.snap, -1);
        if (q == null || !q.visible || !Composition.hasAirContact(c)) return 0;
        double bias = c.habit.required("mace.spearBias");
        return routeFit(c, q, Proficiency.optionTier(c.habit, ID)) * Math.max(0, bias) * (inRange(c.snap, q) ? 1 : .5);
    }

    @Override
    public double value(SkillContext c, double chance) {
        Quarry q = quarry(c.snap, -1);
        if (q == null || !q.visible || !Composition.hasAirContact(c)) return Double.NaN;
        return chance * Composition.flightNet(c, q.id, predict(c.snap, q, q.age, Proficiency.optionTier(c.habit, ID)), q.vel,
                FlightActions.estimate(c, !c.snap.self.gliding || turnBoost(c.snap), false))
                - io.github.noncontextual.playerecho.brain.skill.style.NeedValue.dealt(c.snap);
    }

    private double routeFit(SkillContext c, Quarry q, int level) {
        return Composition.flightFit(c, q.id, predict(c.snap, q, q.age, level), q.vel,
                FlightActions.estimate(c, !c.snap.self.gliding || turnBoost(c.snap), false));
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

    @Override
    public Set<Resource> held(Set<Resource> declared, Snapshot s) {
        if (!s.self.gliding || phase == Phase.LAUNCH || phase == Phase.RECOVER || request.pending()) return declared;
        if (!boostDue(s)) return MaceKit.STEERING;
        var q = quarry(s, quarryId);
        if (q == null) return declared;
        return switch (phase) {
            case CLIMB -> s.self.eye.y() < q.pos.y() + q.eyeH + above || approachBoost(s, q, aimPoint(s, q, tier, leadErr))
                    ? declared : MaceKit.STEERING;
            case APPROACH -> approachBoost(s, q, aimPoint(s, q, tier, leadErr)) ? declared : MaceKit.STEERING;
            case TURN -> turnReady(s, q) && turnBoost(s) ? declared : MaceKit.STEERING;
            default -> declared;
        };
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
        Quarry q = quarry(s, -1);
        quarryId = q == null ? -1 : q.id;
        quarryThreat = q != null && q.threat;
        lastClimb = null;
        passes = 0;
        rocketAt = Long.MIN_VALUE / 2;
        request.reset();
        launch.reset();
        started = s.tick;
        enter(Phase.LAUNCH, s);
        listener.event("start " + (quarryThreat ? "intercept" : "target") + " tier=" + tier, s);
        return r;
    }

    /** 已经在滑翔：不落地，直接朝砸过来的那个人进场（COUNTER1218） */
    @Override public SkillRun beginFromGlide(SkillContext c, int id) {
        SkillRun r = start(c);
        quarryId = id;
        quarryThreat = true;
        enter(Phase.APPROACH, c.snap);
        return r;
    }

    @Override public boolean sustained(SkillContext c) {
        return c.snap.mace.headroom >= 8 && c.habit.required("elytraSpear.use") > 0
                && Proficiency.optionTier(c.habit, ID) >= 1 && Composition.hasAirContact(c);
    }

    @Override public double interceptGain(SkillContext c, int id) {
        var s = c.snap;
        int level = Proficiency.optionTier(c.habit, ID);
        if (!s.self.gliding || level < 1 || c.habit.required("elytraSpear.use") <= 0) return 0;
        for (int i = 0; i < s.threats.size(); i++) {
            var foe = s.threats.get(i);
            if (foe.id != id || !foe.visible) continue;
            Vec3 toward = aimPoint(s, of(s, foe), level, 0).sub(s.self.eye);
            double length = toward.length();
            if (length < 1e-6) return 0;
            Vec3 look = toward.scale(1 / length);
            double alignment = io.github.noncontextual.playerecho.brain.core.WeaponProfile.forward(s.self.vel, look)
                    / Math.max(1e-6, s.self.vel.length());
            if (alignment <= 0) return 0;
            return alignment * Composition.intercept(c, foe, look);
        }
        return 0;
    }

    private void enter(Phase p, Snapshot s) {
        phase = p;
        phaseAt = s.tick;
        if (p == Phase.APPROACH) {
            lastDist = Double.POSITIVE_INFINITY;
        }
        listener.event(p.name().toLowerCase(Locale.ROOT), s);
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return phase == Phase.LAUNCH && launch.preparing() ? Interruptibility.ANY : Interruptibility.NEVER;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        request.observe(s);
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
            case LAUNCH -> launch(r, c, out, q);
            case CLIMB -> climb(r, c, out, q);
            case APPROACH -> approach(r, c, out, q);
            case TURN -> turn(r, c, out, q);
            case RECOVER -> Status.RUNNING;
        };
    }

    private Status recover(SkillRun r, SkillContext c, IntentSink out, String why) {
        recovery.begin(c);
        listener.event("recover " + why + " passes=" + passes, c.snap);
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

    private boolean boostDue(Snapshot s) {
        return s.tick - rocketAt >= 4 && request.ready(s, s.mace.firework, false);
    }

    private boolean approachBoost(Snapshot s, Quarry q, Vec3 at) {
        return s.mace.fireworks > 0 && s.self.vel.horizontalLength() < rocketBelow
                && eta(s.self.eye, s.self.vel, at, q.vel) > Ballistics.fireworkLifeMin(s.mace.fireworkFlight);
    }

    private boolean turnReady(Snapshot s, Quarry q) {
        return s.tick - phaseAt >= 8 && q.pos.sub(s.self.pos).length() >= 12
                && Math.abs(Angles.signedDiff(s.self.yaw, yawTo(s, q.pos))) < 25;
    }

    private boolean turnBoost(Snapshot s) {
        return s.self.vel.horizontalLength() < rocketBelow * 0.8;
    }

    private void fire(SkillRun r, IntentSink out, Snapshot s, String what) {
        if (s.parallel != null || !boostDue(s)) return;
        var action = request.use(r, s, s.mace.firework, s.mace.fireworkFlight, false);
        if (action == null) return;
        out.submit(action);
        rocketAt = s.tick;
        listener.event(what, s);
    }

    /** 鞘翅只在背包里：取物原子把它换进快捷栏空格（开 → 换 → 关），同 ElytraFlight.prep */
    private Status launch(SkillRun r, SkillContext c, IntentSink out, Quarry q) {
        Snapshot s = c.snap;
        if (q == null || s.tick - phaseAt > 160) return recover(r, c, out, "takeoff");
        var step = launch.advance(r, c, out, FlightActions.Goal.GLIDE);
        if (step == FlightActions.Result.FAILED) return recover(r, c, out, "takeoff");
        if (step == FlightActions.Result.DONE) {
            enter(Phase.CLIMB, s);
            return climb(r, c, out, q);
        }
        lookYaw(r, out, s, yawTo(s, q.pos), launch.preparing() ? 0 : -20);
        MaceKit.keys(r, out, 0, 0, step == FlightActions.Result.JUMP, false);
        if (!launch.preparing()) MaceKit.select(r, out, s.mace.firework);
        return Status.RUNNING;
    }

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
        fire(r, out, s, "rocket climb");
        return Status.RUNNING;
    }

    private Status approach(SkillRun r, SkillContext c, IntentSink out, Quarry q) {
        Snapshot s = c.snap;
        MaceKit.keys(r, out, 0, 0, false, false);
        Vec3 at = aimPoint(s, q, tier, leadErr);
        lookAt(r, out, s, at, halfWidth(tier));
        if (s.tick - phaseAt > 200) return recover(r, c, out, "approach");
        double d = q.centre().sub(s.self.eye).length();
        boolean gone = passed(s.self.eye, s.self.vel, q.centre(), q.vel) || d > lastDist + 0.5 && d < 8;
        lastDist = Math.min(lastDist, d);
        if (!gone) {
            if (approachBoost(s, q, at)) fire(r, out, s, "rocket approach");
            return Status.RUNNING;
        }
        passes++;
        listener.event("pass=" + passes, s);
        if (passes >= MAX_PASSES || s.hpLow || s.tick - started >= TOTAL_TICKS - 200 || !Composition.hasAirContact(c))
            return recover(r, c, out, "done");
        repeatDraw = c.rng.nextDouble();
        if (repeatDraw >= secondPass) return recover(r, c, out, "done");
        enter(Phase.TURN, s);
        return Status.RUNNING;
    }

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
        if (turnReady(s, q)) {
            if (repeatDraw >= secondPass * Math.min(1, routeFit(c, q, tier))) return recover(r, c, out, "risk");
            if (turnBoost(s)) fire(r, out, s, "rocket turn");
            // 掉头后若高度优势不足且有烟花，先回到 CLIMB 拉升高度再俯冲戳刺，保持持久制空
            Vec3 goal = q.centre().add(new Vec3(0, q.eyeH * 0.45 + above, 0));
            if (s.self.eye.y() < goal.y() - 2.0 && s.mace.firework >= 0 && s.mace.fireworks >= 1) enter(Phase.CLIMB, s);
            else enter(Phase.APPROACH, s);
        }
        return Status.RUNNING;
    }
}
