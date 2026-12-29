package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.style.Displacement;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan;

import java.util.Set;

/**
 * 风弹 + 长矛秒切（docs/MACE.md §4.16，TODO 4s②③）：风弹跳离地 → 等 windLunge.spearAt tick → 转向（入场 = 目标方位，逃生 = 敌群重心 → 自己）
 * → 切矛戳一下，原版突进附魔给水平冲量 → 隔 windLunge.backAt tick 切回武器、结束（下落砸交给出锤反射，落地交给落地保护 / 情境层）。
 * 切矛与左键的两种做法同 {@link LungeChase}：sameTick（档 ≥ 2）与 hold（先拿矛等满蓄力）。突进只来自原版附魔结算。
 */
public final class WindLunge implements Displacement.Source, Opener {
    public enum Kind { ENTRY, ESCAPE }

    enum Phase { LIFT, AIR }

    private final Kind kind;
    private final WindLift lift;
    private Phase phase;
    private final LungeInput input = new LungeInput();
    private boolean sameTick;
    private long started, airAt;
    private int spearAt, back, targetId;
    private double pitch;
    /** 最近一次戳矛那一 tick 的视线朝向与想要的方位（GameTest / 日志：AC-WL-3 / 4） */
    private double lastYaw = Double.NaN, lastWant = Double.NaN;

    private final TierTable tiers;
    public WindLunge(TierTable tiers, Kind kind) {
        this.kind = kind;
        this.tiers = tiers;
        this.lift = new WindLift(tiers);
    }

    @Override
    public double preference(io.github.noncontextual.playerecho.brain.data.HabitView h) {
        return h == null ? 1 : kind == Kind.ENTRY ? h.num("windLunge.entry", 0)
                : io.github.noncontextual.playerecho.brain.skill.escape.GapTechnique.windShare(h, true);
    }
    @Override public int tier(io.github.noncontextual.playerecho.brain.data.HabitView h) {
        return h == null ? 3 : io.github.noncontextual.playerecho.brain.skill.Proficiency.optionTier(h, id());
    }

    @Override
    public String id() {
        return kind == Kind.ENTRY ? "windLunge:entry" : "escape:windLunge";
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of(kind == Kind.ENTRY ? Purpose.APPROACH : Purpose.ESCAPE);
    }

    /** 原版突进不触发的情况（饥饿值 ≤ 6、水里、滑翔、骑乘）与物品、档位门 */
    static boolean gate(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        MaceView m = s.mace;
        return m.probed && LungeInput.level(s) > 0 && m.fed && s.self.onGround && !s.self.usingItem && !s.self.inWater && !s.self.gliding
                && !s.self.vehicle && MaceKit.tier(h, "spearStab") >= 2;
    }

    @Override
    public boolean ready(SkillContext c) {
        Snapshot s = c.snap;
        if (!gate(s, c.habit)) return false;
        if (kind == Kind.ESCAPE) return !PearlPlan.knownEnemies(s).isEmpty();
        Snapshot.EnemyView t = s.target();
        if (t == null || !t.visible) return false;
        double d = Vec3.horizontalDistance(s.self.pos, t.pos);
        return !t.inReach && d > io.github.noncontextual.playerecho.brain.core.DiveForecast.REACH
                && (reachable(s, d, false) || windAvailable(c) && reachable(s, d, true));
    }

    private boolean windAvailable(SkillContext c) {
        return c.snap.mace.headroom >= 4 && WindLift.available(c.snap) && MaceKit.tier(c.habit, "windThrow") >= 1
                && (kind == Kind.ESCAPE || !WindLift.knockedUp(c.snap));
    }

    @Override
    public String moveItem(SkillContext c) {
        return LungeInput.packed(c.snap) ? ItemIds.LUNGE : null;
    }

    private static int window(boolean wind) {
        return wind ? LiftReach.WIND_AIR : LungeChase.JUMP_AIR;
    }

    private static double reach(Snapshot s, boolean wind) {
        int air = window(wind);
        return Ballistics.impulseRange(Ballistics.LUNGE_PUSH * LungeInput.level(s), air)
                + Ballistics.airSteer(air, s.self.canSprint);
    }

    private static boolean reachable(Snapshot s, double d, boolean wind) {
        int air = window(wind);
        double away = LiftReach.fleeing(s, s.target());
        return d + away * (air + (wind ? Ballistics.WIND_PREP : 0))
                <= io.github.noncontextual.playerecho.brain.core.DiveForecast.REACH + reach(s, wind);
    }

    @Override
    public double suitability(SkillContext c) {
        if (kind == Kind.ESCAPE) return 1;
        double d = Vec3.horizontalDistance(c.snap.self.pos, c.target().pos);
        double lo = c.habit.required("windLunge.entryMin"), hi = c.habit.required("windLunge.entryMax");
        double outside = Math.max(0, Math.max(lo - d, d - hi));
        return 1 / (1 + outside / Math.max(1, hi - lo));
    }

    /** 比走过去早几 tick 够到他，减去风弹 */
    @Override
    public double value(SkillContext c, double chance) {
        var s = c.snap;
        double away = LiftReach.fleeing(s, s.target()), gap = Vec3.horizontalDistance(s.self.pos, s.target().pos)
                - io.github.noncontextual.playerecho.brain.core.DiveForecast.REACH;
        boolean wind = launch(c, false);
        double early = gap / Math.max(0.02, (s.self.canSprint ? 1 / io.github.noncontextual.playerecho.brain.control.route.Primitives.SPRINT : 1 / io.github.noncontextual.playerecho.brain.control.route.Primitives.WALK) - away)
                - window(wind) - (wind ? Ballistics.WIND_PREP : 0);
        early -= LungeInput.fetch(c);
        return early <= 0 ? Double.NaN : chance * NeedValue.sooner(s, early) - NeedValue.cost(s, wind ? ItemIds.WIND : null);
    }

    private static Displacement impulse(SkillContext c, boolean wind) {
        int delay = wind ? Ballistics.WIND_PREP : JUMP_SPEAR_MAX;
        double gap = Ballistics.impulseRange(Ballistics.LUNGE_PUSH * LungeInput.level(c.snap), window(wind) - delay);
        return new Displacement(delay + LungeInput.fetch(c), gap, wind ? ItemIds.WIND : null);
    }

    @Override
    public Displacement movement(SkillContext c) {
        return impulse(c, launch(c, false));
    }

    private boolean launch(SkillContext c, boolean commit) {
        if (!windAvailable(c)) return false;
        var s = c.snap;
        if (kind == Kind.ENTRY && s.target() != null) {
            double d = Vec3.horizontalDistance(s.self.pos, s.target().pos);
            if (!reachable(s, d, false)) return true;
            if (!reachable(s, d, true)) return false;
        } else {
            var jump = impulse(c, false);
            var lift = impulse(c, true);
            double benefit = NeedValue.separation(s, lift.exposure(), jump.deltaGap(), lift.deltaGap());
            double cost = NeedValue.cost(s, lift.item());
            if (benefit != cost) return benefit > cost;
        }
        return commit ? pickWind(c.habit, true, c.rng)
                : c.habit.required("windLunge.via.wind") > c.habit.required("windLunge.via.jump");
    }

    @Override
    public SkillRun start(SkillContext c) {
        Snapshot s = c.snap;
        useWind = launch(c, true);
        if (useWind) lift.start(c, kind == Kind.ENTRY ? WindLift.Use.APPROACH : WindLift.Use.ELYTRA, kind == Kind.ESCAPE);
        // 作者 36/37 同 tick 切 + 左键（owner_spear_mace_1029 §2.4）：档够就同 tick，不够才先切矛等满蓄力
        sameTick = useWind && MaceKit.tier(c.habit, "quickSwap") >= 2;
        spearAt = (int) Math.max(0, Math.round(MaceKit.habitDraw(c.habit, "windLunge.spearAt", c.rng, 8)));
        if (!useWind) spearAt = Math.min(spearAt, JUMP_SPEAR_MAX);
        back = (int) Math.max(1, Math.round(MaceKit.habitDraw(c.habit, "windLunge.backAt", c.rng, 2)));
        pitch = MaceKit.habitDraw(c.habit, "windLunge.pitch", c.rng, 0);
        targetId = s.target() == null ? -1 : s.target().id;
        phase = Phase.LIFT;
        started = s.tick;
        input.reset();
        return new SkillRun(this, kind == Kind.ENTRY ? Purpose.APPROACH : Purpose.ESCAPE, kind == Kind.ENTRY ? Band.MAIN : Band.ESCAPE,
                c.regOrder, s.tick, s.situation);
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return phase == Phase.LIFT && lift.aiming() ? Interruptibility.ANY : Interruptibility.NEVER;
    }

    /** 想戳的方位：入场 = 自己 → 目标；逃生 = 最近敌 → 自己（作者逃离与最近敌方位差 137–173°，AC-WL-7） */
    double wantYaw(Snapshot s) {
        if (kind == Kind.ENTRY) {
            Snapshot.EnemyView t = s.target();
            return t == null ? s.self.yaw : Ballistics.yawTo(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z());
        }
        Snapshot.EnemyView near = null;
        for (Snapshot.EnemyView e : PearlPlan.knownEnemies(s)) if (near == null || e.dist < near.dist) near = e;
        return near == null ? s.self.yaw : Ballistics.yawTo(s.self.pos.x() - near.pos.x(), s.self.pos.z() - near.pos.z());
    }

    /** 起跳方式（AC-WL-7）：WeightedChoice {风弹跳, 普通跳}，基础权重 windLunge.via.*，缺风弹时去掉 */
    static boolean pickWind(io.github.noncontextual.playerecho.brain.data.HabitView h, boolean windOk, io.github.noncontextual.playerecho.brain.core.Rng rng) {
        double[] w = {h.required("windLunge.via.wind"), h.required("windLunge.via.jump")};
        return io.github.noncontextual.playerecho.brain.core.WeightedChoice.pick(w, new boolean[]{windOk, true}, rng) == 0;
    }

    /** 普通起跳离地后最多等这么多 tick 就戳（跳的顶点约 6 tick） */
    static final int JUMP_SPEAR_MAX = 5;
    private boolean useWind;
    private long jumpAt;

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        if (now - started > 120) return Status.FAILURE;
        if (m.lunge <= 0) return now == started && moveItem(c) != null ? Status.RUNNING : Status.FAILURE;
        boolean directed = kind == Kind.ENTRY;
        if (input.active()) {
            if (input.early()) {
                if (!directed || s.sightedTarget(targetId)) MaceKit.look(r, out, Aim.steady(MaceKit.along(s, wantYaw(s), pitch)));
                MaceKit.keys(r, out, 0, 0, false, false);
            } else if (directed && s.sightedTarget(targetId)) {
                var t = s.target();
                MaceKit.look(r, out, Aim.track(t.eye, Aim.angularRadius(0.3, t.dist)));
            }
            Status done = input.finish(r, s, out, back, AirLunge.light(s));
            if (done != Status.SUCCESS || directed || s.self.onGround || !m.fed || s.self.inWater || s.self.gliding) return done;
            if (!extend(c)) return done;
            airAt = now;
            return Status.RUNNING;
        }
        if (directed && (phase == Phase.AIR || phase == Phase.LIFT && !useWind)
                && (s.combatDefendOnly || !s.sightedTarget(targetId))) return Status.FAILURE;
        switch (phase) {
            case LIFT -> {
                if (!useWind) {
                    // 普通起跳：入场朝目标疾跑跳，逃生原地跳
                    if (!s.self.onGround) {
                        phase = Phase.AIR;
                        airAt = now;
                        return Status.RUNNING;
                    }
                    if (now - started > 50) return Status.FAILURE;
                    // 普通跳的空中段只有几 tick：起跳前先切矛、等长矛蓄满（hold 做法），离地就能戳
                    if (!MaceKit.holding(s, m.spear) || m.attackCharge < 1) {
                        MaceKit.select(r, out, m.spear);
                        MaceKit.keys(r, out, 0, 0, false, false);
                        return Status.RUNNING;
                    }
                    boolean run = kind == Kind.ENTRY;
                    if (run) MaceKit.look(r, out, Aim.steady(MaceKit.along(s, wantYaw(s), 0)));
                    MaceKit.keys(r, out, run ? 1 : 0, 0, s.self.onGround, run && s.self.canSprint);
                    return Status.RUNNING;
                }
                WindLift.Out o = lift.tick(r, c, out);
                if (o == WindLift.Out.FAILED) return Status.FAILURE;
                if (o == WindLift.Out.AIRBORNE) {
                    phase = Phase.AIR;
                    airAt = now;
                }
                return Status.RUNNING;
            }
            case AIR -> {
                // 空中段遇到原版不触发突进的情况（落水、开了鞘翅、饿了）：交回
                if (s.self.inWater || s.self.gliding || !m.fed || s.self.vehicle) return Status.FAILURE;
                if (s.self.onGround && now - airAt > 2) return Status.FAILURE;
                double yaw = wantYaw(s);
                MaceKit.look(r, out, Aim.steady(MaceKit.along(s, yaw, pitch)));
                MaceKit.keys(r, out, 0, 0, false, false);
                if (now - airAt > 40) return Status.FAILURE;
                if (now - airAt < spearAt || io.github.noncontextual.playerecho.brain.core.Prof.read("b2:spearRead:windLunge", m.spearAllyAhead)) {
                    if (!sameTick) MaceKit.select(r, out, m.spear);
                    return Status.RUNNING;
                }
                boolean aimed = Math.abs(Angles.signedDiff(s.self.yaw, yaw)) < 8 && Math.abs(s.self.pitch - pitch) < 15;
                if (input.press(r, c, out, tiers, sameTick, aimed)) {
                    lastYaw = s.self.yaw;
                    lastWant = yaw;
                }
                return Status.RUNNING;
            }
        }
        return Status.RUNNING;
    }

    // CHOICE1227
    private boolean extend(SkillContext c) {
        var s = c.snap;
        double height = s.mace.height(s.self.pos.y());
        if (!Double.isFinite(height) || height <= 0 || s.mace.lunge <= 0 || s.mace.spear < 0) return false;
        int left = Ballistics.ticksToLand(height, s.self.vel.y()) - spearAt;
        if (left <= LungeInput.RTT) return false;
        var dir = Ballistics.direction(wantYaw(s), 0);
        double speed = s.self.vel.x() * dir.x() + s.self.vel.z() * dir.z();
        double prior = Ballistics.impulseRange(Math.max(0, speed), left + spearAt);
        double gain = Ballistics.impulseRange(Ballistics.LUNGE_PUSH * s.mace.lunge, left);
        return NeedValue.separation(s, spearAt, prior, prior + gain) > 0
                && c.rng.nextDouble() < c.habit.num("windLunge.twice", 0.4);
    }

    /** 最近一次戳矛时视线朝向与想要方位之差（度）；没戳过 NaN */
    public double lastYawError() {
        return Double.isNaN(lastYaw) ? Double.NaN : Math.abs(Angles.signedDiff(lastYaw, lastWant));
    }

    /** clickEarly 失误次数 */
    public int mistakes() {
        return input.mistakes();
    }

    public String phase() {
        return input.active() ? input.phase() : phase == null ? "-" : phase.name().toLowerCase(java.util.Locale.ROOT);
    }
}
