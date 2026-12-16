package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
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
public final class WindLunge implements Skill {
    public enum Kind { ENTRY, ESCAPE }

    enum Phase { LIFT, AIR, DASH, MISTAKE }

    private static final Range ENTRY_RANGE = new Range(6, 18), ESCAPE_RANGE = new Range(0, 6);

    private final Kind kind;
    private final WindLift lift;
    private Phase phase;
    private boolean sameTick, confirmed;
    private long started, airAt, clickAt, backAt;
    private int spearAt, back, targetId;
    private double pitch;
    /** 最近一次戳矛那一 tick 的视线朝向与想要的方位（GameTest / 日志：AC-WL-3 / 4） */
    private double lastYaw = Double.NaN, lastWant = Double.NaN;
    private int lunges;

    private final TierTable tiers;
    /** clickEarly 失误那一 tick（AC-FSK-4）；本兵出过的次数 */
    private long mistakeAt;
    private int mistakes;

    public WindLunge(TierTable tiers, Kind kind) {
        this.kind = kind;
        this.tiers = tiers;
        this.lift = new WindLift(tiers);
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
        // 起跳：有风弹按 WeightedChoice 选风弹跳 / 普通跳，没风弹也能普通跳（AC-WL-7，作者 10-29 更正）
        return m.probed && m.spear >= 0 && m.lunge > 0 && m.fed && s.self.onGround && !s.self.usingItem && !s.self.inWater && !s.self.gliding
                && !s.self.vehicle && MaceKit.tier(h, "spearStab") >= 2;
    }

    @Override
    public boolean ready(SkillContext c) {
        Snapshot s = c.snap;
        if (!gate(s, c.habit)) return false;
        if (kind == Kind.ESCAPE) return !PearlPlan.visibleEnemies(s).isEmpty();
        Snapshot.EnemyView t = s.target();
        if (t == null || !t.visible) return false;
        double d = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos);
        return d >= c.habit.required("windLunge.entryMin") && d <= c.habit.required("windLunge.entryMax") && s.mace.headroom >= 4;
    }

    @Override
    public double suitability(SkillContext c) {
        return 1;   // 熟练度系数由 EngageSlot.weight 乘（Proficiency 的 windLunge:entry / escape:windLunge 原子）
    }

    @Override
    public Range effectiveRange(SkillContext c) {
        return kind == Kind.ENTRY ? ENTRY_RANGE : ESCAPE_RANGE;
    }

    @Override
    public SkillRun start(SkillContext c) {
        Snapshot s = c.snap;
        boolean windOk = WindLift.available(s) && MaceKit.tier(c.habit, "windThrow") >= 1 && (kind == Kind.ESCAPE || !WindLift.knockedUp(s));
        useWind = pickWind(c.habit, windOk, c.rng);
        if (useWind) lift.start(c, kind == Kind.ENTRY ? WindLift.Use.APPROACH : WindLift.Use.ELYTRA, kind == Kind.ESCAPE);
        // 作者 36/37 同 tick 切 + 左键（owner_spear_mace_1029 §2.4）：档够就同 tick，不够才先切矛等满蓄力
        sameTick = useWind && MaceKit.tier(c.habit, "quickSwap") >= 2;
        twice = kind == Kind.ESCAPE && c.rng.nextDouble() < c.habit.num("windLunge.twice", 0.4);
        secondDone = false;
        spearAt = (int) Math.max(0, Math.round(MaceKit.habitDraw(c.habit, "windLunge.spearAt", c.rng, 8)));
        if (!useWind) spearAt = Math.min(spearAt, JUMP_SPEAR_MAX);
        back = (int) Math.max(1, Math.round(MaceKit.habitDraw(c.habit, "windLunge.backAt", c.rng, 2)));
        pitch = MaceKit.habitDraw(c.habit, "windLunge.pitch", c.rng, 0);
        targetId = s.target() == null ? -1 : s.target().id;
        phase = Phase.LIFT;
        started = s.tick;
        confirmed = false;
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
        for (Snapshot.EnemyView e : PearlPlan.visibleEnemies(s)) if (near == null || e.dist < near.dist) near = e;
        return near == null ? s.self.yaw : Ballistics.yawTo(s.self.pos.x() - near.pos.x(), s.self.pos.z() - near.pos.z());
    }

    /** 起跳方式（AC-WL-7）：WeightedChoice {风弹跳, 普通跳}，基础权重 windLunge.via.*，缺风弹时去掉 */
    static boolean pickWind(io.github.noncontextual.playerecho.brain.data.HabitView h, boolean windOk, io.github.noncontextual.playerecho.brain.core.Rng rng) {
        double[] w = {h.required("windLunge.via.wind"), h.required("windLunge.via.jump")};
        return io.github.noncontextual.playerecho.brain.core.WeightedChoice.pick(w, new boolean[]{windOk, true}, rng) == 0;
    }

    /** 普通起跳离地后最多等这么多 tick 就戳（跳的顶点约 6 tick） */
    static final int JUMP_SPEAR_MAX = 5;
    /** 逃生两连发的间隔（作者 4 对都是 8 tick） */
    static final int TWICE_GAP = 8;
    private boolean useWind, twice, secondDone;
    private long jumpAt;

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        if (now - started > 120) return Status.FAILURE;
        boolean directed = kind == Kind.ENTRY;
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
                boolean charged = m.attackCharge >= 1;
                if (!sameTick && !MaceKit.holding(s, m.spear)) {
                    MaceKit.select(r, out, m.spear);
                    return Status.RUNNING;
                }
                if (aimed && charged && sameTick && clickEarlyRoll(c)) {
                    // 失误（AC-FSK-4，作者状态差 13 / 28）：左键早了 1 tick，手上还是风弹，挥空；下一 tick 才切到矛
                    MaceKit.click(r, out);
                    mistakeAt = now;
                    mistakes++;
                    phase = Phase.MISTAKE;
                    return Status.RUNNING;
                }
                if (aimed && charged) {
                    MaceKit.attack(r, out, m.spear);
                    lastYaw = s.self.yaw;
                    lastWant = yaw;
                    clickAt = now;
                    backAt = now + LungeChase.RTT + back;
                    confirmed = false;
                    phase = Phase.DASH;
                }
                return Status.RUNNING;
            }
            case MISTAKE -> {
                // T + 1 只切矛（不点）；再过 windLunge.backAt tick 切回风弹，这一段不再戳，按失败收尾（作者切回风弹在 +2 / +3 tick）
                if (!directed || s.sightedTarget(targetId)) MaceKit.look(r, out, Aim.steady(MaceKit.along(s, wantYaw(s), pitch)));
                MaceKit.keys(r, out, 0, 0, false, false);
                if (now == mistakeAt + 1) {
                    MaceKit.select(r, out, m.spear);
                    return Status.RUNNING;
                }
                if (now >= mistakeAt + 1 + back) {
                    MaceKit.select(r, out, m.wind >= 0 ? m.wind : MaceKit.airWeapon(s.mace));
                    return Status.FAILURE;
                }
                return Status.RUNNING;
            }
            case DASH -> {
                if (!confirmed && now > clickAt) {
                    confirmed = s.report.lungeImpulse > 0;
                    if (!confirmed) {
                        MaceKit.select(r, out, MaceKit.airWeapon(s.mace));
                        return Status.FAILURE;
                    }
                    lunges++;
                }
                if (kind == Kind.ENTRY) {
                    Snapshot.EnemyView t = s.target();
                    if (s.sightedTarget(targetId)) MaceKit.look(r, out, Aim.track(t.eye, Aim.angularRadius(0.3, t.dist)));
                }
                if (now >= backAt) {
                    // 作者戳完 1 tick 切回风弹（风弹拿在手上蓄力快，第二发 / 下一跳都用得上）；没风弹就切回武器
                    MaceKit.select(r, out, m.wind >= 0 ? m.wind : MaceKit.airWeapon(s.mace));
                    if (twice && !secondDone && !s.self.onGround) {
                        // 逃生两连发：第一发后 TWICE_GAP tick 再戳（AC-WL-7）
                        secondDone = true;
                        phase = Phase.AIR;
                        airAt = clickAt + TWICE_GAP - spearAt;
                        return Status.RUNNING;
                    }
                    return Status.SUCCESS;
                }
                return Status.RUNNING;
            }
        }
        return Status.RUNNING;
    }

    /** 最近一次戳矛时视线朝向与想要方位之差（度）；没戳过 NaN */
    public double lastYawError() {
        return Double.isNaN(lastYaw) ? Double.NaN : Math.abs(Angles.signedDiff(lastYaw, lastWant));
    }

    /** 这一下切矛 + 左键会不会左键早了 1 tick（失误率 0 时不抽随机数，AC-FSK-3） */
    private boolean clickEarlyRoll(SkillContext c) {
        double p = MaceKit.clickEarly(tiers, c.habit, "quickSwap.lungeClickEarly");
        return p > 0 && (p >= 1 || c.rng.nextDouble() < p);
    }

    /** clickEarly 失误次数 */
    public int mistakes() {
        return mistakes;
    }

    public String phase() {
        return phase == null ? "-" : phase.name().toLowerCase();
    }
}
