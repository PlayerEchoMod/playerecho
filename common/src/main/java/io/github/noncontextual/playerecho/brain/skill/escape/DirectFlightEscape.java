package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.skill.flight.Recovery;
import java.util.Set;
import java.util.function.BiPredicate;

/** A weapon-independent flight escape; ending a meal or an attempt never abandons an airborne owner. */
public final class DirectFlightEscape implements io.github.noncontextual.playerecho.brain.skill.style.Displacement.Source {
    @Override
    public io.github.noncontextual.playerecho.brain.skill.style.Displacement movement(SkillContext c) {
        return flight.planned(c);
    }

    public interface Continuation {
        boolean owns(SkillRun run);
        boolean active();
        boolean steering(Snapshot s);
        Status tick(SkillRun run, SkillContext context, IntentSink out);
        boolean beginDirect(SkillRun run, SkillContext context, long started, long deadline, FireworkRequest firework);
        void releaseDirect();
    }

    private final AirEscape flight;
    private final Recovery recovery;
    private boolean closing, failed;
    private Continuation continuation;
    private Object task, context, life;
    private long started;
    public DirectFlightEscape continuation(Continuation value) { continuation = value; return this; }
    public DirectFlightEscape chooser(Recovery.Chooser chooser) { recovery.chooser(chooser); return this; }
    private final java.util.ArrayList<Intent> frame = new java.util.ArrayList<>();
    public DirectFlightEscape(TierTable tiers, BiPredicate<Vec3, Vec3> clear) {
        flight = AirEscape.flight(clear); recovery = new Recovery(tiers).firework(flight.fireworkRequest());
    }
    public DirectFlightEscape planning(EscapeCoursePlanner planner) { flight.planning(planner); return this; }
    public DirectFlightEscape flightClear(BiPredicate<Vec3, Vec3> clear) { flight.flightClear(clear); return this; }
    public String id() { return "escape:directFlight"; }

    @Override public double preference(io.github.noncontextual.playerecho.brain.data.HabitView h) {
        return h == null ? 1 : MaceKit.flightShare(h);
    }
    @Override public int tier(io.github.noncontextual.playerecho.brain.data.HabitView h) {
        return h == null ? 3 : MaceKit.flightTier(h);
    }
    private static final long TRAPPED = GapTechnique.bit("trapped");
    @Override public double tagWeight(long tags) { return (tags & TRAPPED) == 0 ? 1 : 0; }
    public Set<Purpose> purposes() { return Set.of(Purpose.ESCAPE); }
    /**
     * 可行性（feasible = ready）：资源 + 走廊（AirEscape.flightReady，一处定义；地面起飞按起飞弧线查前方 16 格，封闭场地不可行，R4-7）；
     * 地面起飞（含贴地的一次小跳，fix-designs C2）要看得见的敌人贴近；已在空中的照旧随时可逃
     */
    /** 11-30 self-play: an airborne owner without melee pressure lands and heals instead of starting another flight (owner: 「一直只会用鞘翅逃跑」). */
    public boolean ready(SkillContext c) {
        var s = c.snap;
        if (!flight.flightReady(c)) return false;
        if (flight.fromGround(s)) return AirEscape.pressured(s);
        // airborne: a heal need without melee pressure or void lands and eats instead of starting another flight
        return s.need != Need.HEAL || AirEscape.pressured(s) || s.descend.voidFall || s.descend.glideVoid;
    }
    public Interruptibility interruptibility(SkillRun r) { return Interruptibility.NEVER; }
    /** 胸甲已经脱下、还没飞起来：这几 tick 不换主意，停在地上等于穿着鞘翅挨打；起飞不成由 AirEscape 的时限收场 */
    @Override
    public double commitment(SkillContext c) { return !closing && !flown && !c.snap.self.gliding && c.snap.tick - started <= TAKEOFF ? Double.POSITIVE_INFINITY : 0; }
    private static final int TAKEOFF = 30;
    private boolean flown;
    public SkillRun start(SkillContext c) {
        task = c.snap.lift.taskKey; context = c.snap.lift.contextKey; life = c.snap.lift.lifeKey; started = c.snap.tick;
        closing = !flight.beginFlight(c); failed = closing; flown = c.snap.self.gliding;
        if (closing) recovery.begin(c);
        return new SkillRun(this, Purpose.ESCAPE, Band.ESCAPE, c.regOrder, c.snap.tick, c.snap.situation);
    }
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        flown |= c.snap.self.gliding;
        if (continuation != null && continuation.owns(r)) return continuation.tick(r, c, out);
        if (!closing && (task != c.snap.lift.taskKey || context != c.snap.lift.contextKey || life != c.snap.lift.lifeKey)) {
            closing = failed = true; recovery.begin(c);
        }
        if (!closing) {
            frame.clear();
            AirEscape.Out result = flight.tick(r, c, frame::add);
            if (result == AirEscape.Out.RUNNING) { frame.forEach(out::submit); return Status.RUNNING; }
            // 载体已被别的飞行持有时 begin 拒绝（11-05 实机实例 A 原先在这里抛）：走下面自己的收尾（空中恢复）
            if (result == AirEscape.Out.DONE && continuation != null
                    && continuation.beginDirect(r, c, started, started + 300, flight.fireworkRequest())) {
                frame.forEach(out::submit); return Status.RUNNING;
            }
            failed = result == AirEscape.Out.FAILED;
            closing = true; recovery.begin(c);
        }
        return recovery.tick(r, c, out) ? failed ? Status.FAILURE : Status.SUCCESS : Status.RUNNING;
    }
    @Override public java.util.Set<Resource> held(java.util.Set<Resource> declared, Snapshot s) {
        if (closing || s == null) return declared;
        boolean continued = continuation != null && continuation.active();
        if (!continued && flight.pearlAway(s)) return MaceKit.PEARL_AWAY;
        return (continued ? continuation.steering(s) : flight.steering(s)) ? MaceKit.STEERING : declared;
    }
    public boolean recovering() { return closing; }
    /** 推进契约判卡死（EscapeSlot 转来）：放下自己的接续；收尾状态清掉，下次 start 重抽 */
    @Override
    public void forceEnd(Snapshot s) {
        if (continuation != null) continuation.releaseDirect();
        closing = failed = false;
    }
}
